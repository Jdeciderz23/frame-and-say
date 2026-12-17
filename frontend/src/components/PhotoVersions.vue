<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, useTemplateRef, watch } from 'vue'
import { AlbumRequestError, albumError, photoUploadOutcomeUnknown, type AlbumPhoto } from '../api/album'
import { listVersions, newestRosterSnapshot, saveVersion, type PhotoVersionHistory } from '../api/photoVersions'
import PhotoThumbnail from './PhotoThumbnail.vue'
import WorkspaceIcon from './WorkspaceIcon.vue'

const props = defineProps<{ eventId: string; photo: AlbumPhoto; token: string; alt: string; selectedVersionId: string }>()
const emit = defineEmits<{ currentVersion: [photo: AlbumPhoto]; selectVersion: [versionId: string] }>()
const history = shallowRef<PhotoVersionHistory>()
const latest = computed(() => history.value?.versions[0])
const selected = computed(() => props.selectedVersionId
  ? history.value?.versions.find(item => item.photo.photoVersionId === props.selectedVersionId)
  : latest.value)
const currentPhoto = computed(() => {
  const current = latest.value?.photo
  return current && newestRosterSnapshot(current, props.photo)
})
const input = ref<HTMLInputElement>()
const retry = ref(0)
const loading = ref(false)
const historyError = ref('')
const saving = ref(false)
const saveError = ref('')
const saved = ref('')
const refreshNeeded = ref(false)
let pending: AbortController | undefined
const panels = [{ id: 'review', label: '评片' }, { id: 'versions', label: '版本' }] as const
type ViewerPanel = typeof panels[number]['id']
const panel = ref<ViewerPanel>('review')
const inspectorTabs = useTemplateRef<HTMLButtonElement[]>('inspectorTabs')
const viewport = useTemplateRef<HTMLDivElement>('viewport')
const zoomLevels = [1, 1.25, 1.5, 2, 2.5]
const zoomIndex = ref(0)
const zoom = computed(() => zoomLevels[zoomIndex.value] ?? 1)
const previewPhoto = computed(() => selected.value?.photo
  ?? (!props.selectedVersionId || props.selectedVersionId === props.photo.photoVersionId ? props.photo : undefined))
const photoRatio = ref(1.5)

watch(() => previewPhoto.value?.photoVersionId, () => { photoRatio.value = 1.5 })

function fitPhoto(width: number, height: number) {
  if (width > 0 && height > 0) photoRatio.value = width / height
}

watch([() => props.photo.photoId, () => props.selectedVersionId], () => {
  zoomIndex.value = 0
})

watch(() => props.photo.photoId, () => {
  panel.value = 'review'
})

watch(zoom, async (scale, previous) => {
  const view = viewport.value
  if (!view) return
  const x = (view.scrollLeft + view.clientWidth / 2) / previous
  const y = (view.scrollTop + view.clientHeight / 2) / previous
  await nextTick()
  view.scrollTo(x * scale - view.clientWidth / 2, y * scale - view.clientHeight / 2)
})

async function openPanel(id: ViewerPanel) {
  panel.value = id
  await nextTick()
  inspectorTabs.value?.find(button => button.id === `viewer-tab-${id}`)?.focus()
}

function navigatePanels(event: KeyboardEvent) {
  if (event.key === 'Home') void openPanel('review')
  else if (event.key === 'End') void openPanel('versions')
  else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
    void openPanel(panel.value === 'review' ? 'versions' : 'review')
  } else return
  event.preventDefault()
}

watch([() => props.eventId, () => props.photo.photoId, () => props.token, retry],
  async ([eventId, photoId, token], [previousEvent, previousPhoto, previousToken], cleanup) => {
    const controller = new AbortController()
    cleanup(() => { controller.abort(); pending?.abort() })
    if (eventId !== previousEvent || photoId !== previousPhoto || token !== previousToken) {
      saved.value = ''
      saveError.value = ''
      refreshNeeded.value = false
    }
    history.value = undefined
    historyError.value = ''
    loading.value = true
    try {
      const result = await listVersions(eventId, photoId, token, controller.signal)
      if (controller.signal.aborted) return
      history.value = result
      const current = result.versions[0]
      if (refreshNeeded.value && current) {
        emit('selectVersion', current.photo.photoVersionId)
        saveError.value = ''
        saved.value = '版本列表已刷新。请核对当前照片。'
      }
      refreshNeeded.value = false
      if (current && current.photo.photoVersionId !== props.photo.photoVersionId) {
        emit('currentVersion', current.photo)
      }
    } catch (error) {
      if (!controller.signal.aborted) historyError.value = albumError(error)
    } finally {
      if (!controller.signal.aborted) loading.value = false
    }
  }, { immediate: true })

onBeforeUnmount(() => pending?.abort())

async function submit() {
  const file = input.value?.files?.[0]
  const snapshot = history.value
  const base = latest.value
  if (!file || !snapshot?.canCreateVersion || !base || saving.value || refreshNeeded.value || selected.value !== base) return
  saved.value = ''
  saveError.value = ''
  if (!file.size || file.size > 8 * 1024 * 1024) {
    saveError.value = '请选择非空的 JPEG 或 PNG，单张最多 8 MiB。'
    return
  }
  const controller = new AbortController()
  pending = controller
  saving.value = true
  try {
    const version = await saveVersion(props.eventId, props.photo.photoId, base.photo.photoVersionId,
      file, props.token, controller.signal)
    if (controller.signal.aborted) return
    history.value = { ...snapshot, versions: [version, ...snapshot.versions] }
    emit('selectVersion', version.photo.photoVersionId)
    if (input.value) input.value.value = ''
    saved.value = `已保存版本 ${version.versionNumber}。出镜名单和分享授权需要重新确认。`
    emit('currentVersion', version.photo)
  } catch (error) {
    if (controller.signal.aborted) return
    if (photoUploadOutcomeUnknown(error) || (error instanceof AlbumRequestError && error.status === 409)) {
      refreshNeeded.value = true
      saveError.value = error instanceof AlbumRequestError && error.status === 409
        ? '当前版本已更新。请刷新版本并确认最新照片，再重新选择文件。'
        : '无法确认保存结果。请先刷新版本列表，再决定是否重试。'
    } else if (error instanceof AlbumRequestError && error.status === 415) {
      saveError.value = '所选文件不是可解码的 JPEG 或 PNG。'
    } else if (error instanceof AlbumRequestError && error.status === 413) {
      saveError.value = '照片超出文件大小或像素限制。'
    } else {
      saveError.value = albumError(error)
    }
  } finally {
    if (pending === controller) {
      pending = undefined
      saving.value = false
    }
  }
}
</script>

<template>
  <div class="versions">
    <div class="viewer-canvas">
      <div class="canvas-toolbar">
        <slot name="toolbar" />
        <div class="zoom-tools" role="group" aria-label="预览缩放">
          <button type="button" class="workspace-button fit-button" aria-label="适应" :disabled="zoomIndex === 0" @click="zoomIndex = 0">
            <WorkspaceIcon name="fit" /> <span>适应</span>
          </button>
          <div class="zoom-stepper">
            <button type="button" class="workspace-icon-button" aria-label="缩小" :disabled="zoomIndex === 0" @click="zoomIndex--">
              <WorkspaceIcon name="minusZoom" />
            </button>
            <output aria-live="polite">{{ zoom * 100 }}%</output>
            <button type="button" class="workspace-icon-button" aria-label="放大" :disabled="zoomIndex === zoomLevels.length - 1"
              @click="zoomIndex++"><WorkspaceIcon name="plusZoom" /></button>
          </div>
        </div>
      </div>
      <div class="viewer-stage">
        <slot name="previous" />
        <div class="viewer-viewport" ref="viewport" :class="{ 'is-zoomed': zoom > 1 }"
          :style="{ '--photo-zoom': zoom, '--photo-ratio': photoRatio }"
          :tabindex="zoom > 1 ? 0 : undefined" :role="zoom > 1 ? 'region' : undefined"
          :aria-label="zoom > 1 ? '放大的照片预览' : undefined">
          <div class="viewer-frame" :class="{ 'has-photo': previewPhoto }">
            <PhotoThumbnail v-if="previewPhoto" :event-id="eventId" :photo="previewPhoto" :token="token"
              :alt="selected ? `${alt}，版本 ${selected.versionNumber}` : alt" variant="preview" @dimensions="fitPhoto" />
            <p v-else-if="loading" class="viewer-placeholder" role="status">正在读取照片版本…</p>
            <p v-else-if="history" class="viewer-placeholder" role="status">该照片没有链接中指定的版本。</p>
          </div>
        </div>
        <slot name="next" />
      </div>
      <div v-if="historyError" class="history-error">
        <p class="error-message" role="alert">{{ historyError }}</p>
        <button class="button secondary" type="button" @click="retry++">重试版本列表</button>
      </div>
      <slot name="navigation" />
    </div>

    <aside class="viewer-inspector" aria-label="照片详情">
      <slot name="members" />
      <div class="inspector-tabs" role="tablist" aria-label="照片操作" @keydown="navigatePanels">
        <button v-for="tab in panels" :id="`viewer-tab-${tab.id}`" :key="tab.id" ref="inspectorTabs"
          role="tab" type="button" :aria-selected="tab.id === panel" :tabindex="tab.id === panel ? 0 : -1"
          :aria-controls="`viewer-panel-${tab.id}`" @click="panel = tab.id">{{ tab.label }}</button>
      </div>
      <section id="viewer-panel-review" class="inspector-panel" :class="{ 'is-inactive': panel !== 'review' }"
        role="tabpanel" aria-labelledby="viewer-tab-review">
        <slot v-if="selected && selected === latest && currentPhoto && !refreshNeeded" :photo="currentPhoto" />
        <p v-else-if="selected && selected !== latest" class="muted">正在查看历史版本。评价和分享决定在当前版本中处理。</p>
      </section>
      <section id="viewer-panel-versions" class="inspector-panel" :class="{ 'is-inactive': panel !== 'versions' }"
        role="tabpanel" aria-labelledby="viewer-tab-versions">
        <template v-if="latest">
          <div class="version-control">
            <label for="photo-version">照片版本</label>
            <select id="photo-version" :value="selected?.photo.photoVersionId ?? ''" :disabled="saving"
              @change="emit('selectVersion', ($event.target as HTMLSelectElement).value)">
              <option v-if="!selected" value="" disabled>链接中的版本不可用</option>
              <option v-for="item in history?.versions" :key="item.photo.photoVersionId" :value="item.photo.photoVersionId">
                版本 {{ item.versionNumber }}{{ item === latest ? '（当前）' : '' }}
              </option>
            </select>
          </div>
          <p v-if="selected === latest && !currentPhoto?.rosterConfirmed" class="muted">当前版本的出镜名单尚未确认。</p>
        </template>
        <form v-if="history?.canCreateVersion && latest && selected === latest && !refreshNeeded" class="save-version" @submit.prevent="submit">
          <label for="version-file">修改后的照片</label>
          <p id="version-file-hint" class="muted">选择 JPEG 或 PNG，最多 8 MiB。保存后保留原有版本。</p>
          <input id="version-file" ref="input" type="file" required :disabled="saving"
            accept="image/jpeg,image/png,.jpg,.jpeg,.png" aria-describedby="version-file-hint" />
          <button class="button primary" type="submit" :disabled="saving">
            {{ saving ? '正在保存…' : '保存为新版本' }}
          </button>
        </form>
        <p v-if="saved" role="status">{{ saved }}</p>
        <p v-if="saveError" class="error-message" role="alert">{{ saveError }}</p>
        <button v-if="refreshNeeded && !loading && !historyError" class="button secondary" type="button"
          @click="retry++">刷新版本列表</button>
      </section>
      <button v-if="panel === 'review'" type="button" class="workspace-button inspector-footer" @click="openPanel('versions')">
        <WorkspaceIcon name="layers" /> 查看照片版本 <WorkspaceIcon name="right" />
      </button>
    </aside>
  </div>
</template>

<style scoped>
.versions, .viewer-canvas, .viewer-inspector, .inspector-panel {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-width: 0;
  align-content: start;
  gap: var(--spacing-2);
}
.inspector-panel:empty, .inspector-panel.is-inactive { display: none; }
.canvas-toolbar {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  padding: var(--spacing-3);
}
.zoom-tools, .zoom-stepper { display: flex; align-items: center; gap: var(--spacing-1); }
.zoom-stepper {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-element);
  background: var(--color-background-card);
}
.zoom-stepper output { min-width: 3em; text-align: center; font-size: .8125rem; font-variant-numeric: tabular-nums; }
.zoom-stepper button { border-color: transparent; background: transparent; }
.fit-button:disabled { opacity: 1; color: var(--color-text-secondary); }

.viewer-stage { display: grid; min-width: 0; padding-inline: var(--spacing-3); }
.viewer-viewport {
  --preview-inset: 24px;
  display: grid;
  min-width: 0;
  align-items: center;
  padding-block: var(--spacing-1) var(--spacing-2);
  overflow: hidden;
}
.viewer-viewport.is-zoomed { display: block; max-height: var(--viewer-stage-height); overflow: auto; }
.viewer-viewport:focus-visible { outline-offset: -3px; }
.viewer-frame {
  width: calc(min(100%, (var(--viewer-stage-height) - var(--preview-inset)) * var(--photo-ratio)) * var(--photo-zoom));
  min-width: 0;
  margin-inline: auto;
}
.viewer-frame.has-photo {
  position: relative;
  isolation: isolate;
  padding: var(--spacing-1);
  border: 1px solid var(--color-border-control);
  border-radius: var(--radius-element);
  background: var(--photo-preview-background, var(--color-background-card));
  box-shadow: var(--shadow-low);
}
.viewer-placeholder { padding: var(--spacing-4); color: var(--color-text-secondary); text-align: center; }
.history-error { display: grid; gap: var(--spacing-2); justify-items: start; padding: var(--spacing-3); }

.viewer-inspector {
  gap: var(--spacing-3);
  min-width: 0;
  padding: var(--spacing-3) var(--spacing-4) max(var(--spacing-5), env(safe-area-inset-bottom));
  border-block-start: 1px solid var(--color-border);
  background: var(--color-background-surface);
}
.inspector-tabs { display: flex; gap: var(--spacing-4); border-bottom: 1px solid var(--color-border); }
.inspector-tabs button {
  min-height: var(--size-element-md);
  padding: 0 var(--spacing-3);
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--color-text-secondary);
  font-weight: 600;
  cursor: pointer;
}
.inspector-tabs button:hover { color: var(--color-text-primary); }
.inspector-tabs button[aria-selected='true'] { color: var(--color-text-primary); border-color: var(--color-accent); }
.inspector-panel { gap: var(--spacing-3); }
.version-control, .save-version { display: grid; gap: var(--spacing-2); }
.versions label { font-weight: 650; }
.version-control select, .save-version input { width: 100%; }
.save-version {
  justify-items: start;
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-element);
  background: var(--color-background-muted);
}
.inspector-panel > button { justify-self: start; }

@media (max-width: 759px) {
  .viewer-inspector > :deep(.inspector-members) { order: 3; }
  .viewer-inspector .inspector-footer { display: none; }
}

@media (max-width: 540px) {
  .canvas-toolbar { column-gap: var(--spacing-1); }
  .fit-button { width: var(--size-element-md); padding: 0; }
  .fit-button span { display: none; }
}

@media (min-width: 760px) {
  .versions { grid-template-columns: minmax(0, 1fr) var(--inspector-width); gap: 0; }
  .viewer-canvas { gap: 0; }
  .canvas-toolbar { padding: var(--spacing-4) var(--spacing-5); }
  .viewer-stage {
    grid-template-columns: var(--size-element-md) minmax(0, 1fr) var(--size-element-md);
    align-items: center;
    gap: var(--spacing-1);
  }
  .viewer-viewport { --preview-inset: 52px; padding: var(--spacing-3) var(--spacing-2) var(--spacing-5); }
  .viewer-frame.has-photo { padding: var(--spacing-2); }
  .viewer-viewport:not(.is-zoomed) .has-photo::before,
  .viewer-viewport:not(.is-zoomed) .has-photo::after {
    content: '';
    position: absolute;
    inset: 5px 0 -5px;
    z-index: -1;
    border: 1px solid var(--color-border);
    border-radius: inherit;
    background: var(--color-background-card);
    pointer-events: none;
  }
  .viewer-viewport:not(.is-zoomed) .has-photo::before { transform: translate(5px, 7px) rotate(1.2deg); }
  .viewer-viewport:not(.is-zoomed) .has-photo::after { transform: translate(-4px, 4px) rotate(-.8deg); }
  .viewer-inspector {
    grid-template-rows: auto auto minmax(0, 1fr) auto;
    gap: var(--spacing-4);
    min-height: calc(100svh - var(--workspace-header-height));
    padding: var(--spacing-5);
    border-block-start: 0;
    border-inline-start: 1px solid var(--color-border);
  }
  .inspector-footer { grid-row: 4; }
}

@media (min-width: 1080px) {
  .canvas-toolbar { padding-inline: var(--spacing-6); }
  .viewer-viewport { --preview-inset: 74px; padding: var(--spacing-4) var(--spacing-3) var(--spacing-6); }
}
</style>
