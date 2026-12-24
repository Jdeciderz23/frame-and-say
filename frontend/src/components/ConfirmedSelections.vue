<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { albumError, type AlbumPhoto } from '../api/album'
import { listSelections, type ConfirmedSelection } from '../api/confirmedSelections'
import { purposes } from '../api/consent'
import { useSelectionExport } from './useSelectionExport'

const props = defineProps<{ eventId: string; token: string; photos: AlbumPhoto[]; revision: number; organizer: boolean }>()
const refresh = ref(0)
const selections = ref<ConfirmedSelection[]>([])
const loading = ref(false)
const error = ref('')
const album = computed(() => new Map(props.photos.map((photo, index) => [photo.photoId, { photo, number: index + 1 }])))
const { downloadingId, noticeFor, download, abort, reset: resetExport } = useSelectionExport(
  () => props.eventId,
  () => props.token,
)

onBeforeUnmount(abort)

watch(() => props.organizer, () => {
  resetExport()
})

watch([() => props.eventId, () => props.token, () => props.revision, refresh], async (_, __, cleanup) => {
  const controller = new AbortController()
  cleanup(() => controller.abort())
  resetExport()
  selections.value = []
  loading.value = true
  error.value = ''
  try {
    const result = await listSelections(props.eventId, props.token, controller.signal)
    if (!controller.signal.aborted) selections.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = albumError(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

</script>

<template>
  <section aria-labelledby="confirmed-heading" class="confirmed">
    <h3 id="confirmed-heading">已确认清单</h3>
    <button class="button secondary" type="button" :disabled="loading" @click="refresh++">刷新清单</button>
    <p v-if="loading" role="status">正在读取清单…</p>
    <p v-else-if="error" class="error-message" role="alert">{{ error }}</p>
    <p v-else-if="!selections.length">当前没有可核对的清单。</p>
    <template v-else>
      <p v-if="!organizer" class="muted">仅显示当前用途下仍获准核对的版本。</p>
      <details v-for="selection in selections" :key="selection.selectionId">
        <summary>
          {{ purposes.find(item => item.value === selection.purpose)?.label }} · {{ selection.items.length }} 张
          · 清单 {{ selection.selectionId }}
        </summary>
        <ol>
          <li v-for="item in selection.items" :key="item.photoVersionId">
            <RouterLink v-if="album.has(item.photoId)"
              :to="{ path: '/album', query: { event: eventId, photo: item.photoId, version: item.photoVersionId } }">
              照片 {{ album.get(item.photoId)?.number }} · 版本 {{ item.photoVersionId }}
            </RouterLink>
            <span v-else>版本 {{ item.photoVersionId }}（当前相册中不可用）</span>
            · 确认时的名单修订 {{ item.subjectRevision }}
            <span v-if="organizer && album.has(item.photoId) && album.get(item.photoId)?.photo.photoVersionId !== item.photoVersionId">
              · 已有新版，交付前需重新确认
            </span>
          </li>
        </ol>
        <div v-if="organizer" class="selection-export">
          <div class="export-actions">
            <button
              class="button secondary"
              type="button"
              :disabled="Boolean(downloadingId)"
              :aria-busy="downloadingId === selection.selectionId"
              @click="download(selection.selectionId)"
            >
              {{ downloadingId === selection.selectionId ? '正在准备 ZIP…' : '下载 ZIP' }}
            </button>
            <button
              v-if="noticeFor(selection.selectionId)?.retryable && !downloadingId"
              class="button secondary"
              type="button"
              @click="download(selection.selectionId)"
            >
              重试下载
            </button>
            <button
              v-if="noticeFor(selection.selectionId)?.refreshable && !downloadingId"
              class="button secondary"
              type="button"
              @click="refresh++"
            >
              刷新清单
            </button>
          </div>
          <p
            v-if="downloadingId === selection.selectionId"
            class="export-status muted"
            role="status"
            aria-live="polite"
          >
            正在准备 ZIP，请稍候…
          </p>
          <p
            v-else-if="noticeFor(selection.selectionId)"
            class="export-status"
            :class="noticeFor(selection.selectionId)?.kind === 'error' ? 'error-message' : 'muted'"
            :role="noticeFor(selection.selectionId)?.kind === 'error' ? 'alert' : 'status'"
          >
            {{ noticeFor(selection.selectionId)?.message }}
          </p>
        </div>
      </details>
    </template>
  </section>
</template>

<style scoped>
.confirmed { display: grid; gap: 8px; margin-bottom: 18px; }
.confirmed > button { justify-self: start; }
.confirmed details { border-top: 1px solid var(--line); }
.confirmed summary { padding-block: 12px; cursor: pointer; overflow-wrap: anywhere; }
.confirmed li { margin-bottom: 8px; overflow-wrap: anywhere; }
.selection-export { display: grid; gap: 8px; padding-bottom: 12px; }
.export-actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.export-status { margin: 0; line-height: 1.5; overflow-wrap: anywhere; }
</style>
