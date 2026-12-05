<script setup lang="ts">
import { computed, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { albumError, listEvents, listPhotos, localTokenKey, type AlbumEvent, type AlbumPhoto } from '../api/album'
import type { Purpose } from '../api/consent'
import { resolveVersion } from '../api/photoVersions'
import PhotoThumbnail from '../components/PhotoThumbnail.vue'
import PhotoVersions from '../components/PhotoVersions.vue'
import PhotoSubjects from '../components/PhotoSubjects.vue'
import { selectionTargetEditor } from '../components/selectionTargetEditor'
import SelectionTarget from '../components/SelectionTarget.vue'
import PhotoPreference from '../components/PhotoPreference.vue'
import PhotoConsent from '../components/PhotoConsent.vue'
import EventShareProgress from '../components/EventShareProgress.vue'
import ConfirmedSelections from '../components/ConfirmedSelections.vue'
import PhotoUploadForm from '../components/PhotoUploadForm.vue'
import PhotoRecommendation from '../components/PhotoRecommendation.vue'

const route = useRoute()
const router = useRouter()
const token = ref(sessionStorage.getItem(localTokenKey) ?? '')
const enteredToken = ref('')
const events = ref<AlbumEvent[]>([])
const photos = ref<AlbumPhoto[]>([])
const eventsLoading = ref(false)
const photosLoading = ref(false)
const eventsError = ref('')
const photosError = ref('')
const eventsRetry = ref(0)
const targetEditors = new Map<string, ReturnType<typeof selectionTargetEditor>>()
let targetSession = new AbortController()
function editorFor(item: AlbumEvent) {
  let editor = targetEditors.get(item.id)
  if (!editor) {
    editor = selectionTargetEditor(item, token.value, targetSession.signal)
    targetEditors.set(item.id, editor)
  }
  return editor
}

const progressPurpose = ref<Purpose>('INTERNAL_SHARE')
const selectionsRevision = ref(0)
const resolvingVersion = ref(false)
const versionLinkError = ref('')
const versionLinkRetry = ref(0)
let photosRequest: AbortController | undefined
let consentRefreshPath: string | undefined
const eventId = computed(() => typeof route.query.event === 'string' ? route.query.event : '')
const event = computed(() => events.value.find(item => item.id === eventId.value))
const photoKey = computed(() => typeof route.query.photo === 'string' ? route.query.photo : '')
const versionKey = computed(() => typeof route.query.version === 'string' ? route.query.version : '')
const activePhoto = computed(() => photos.value.find(item =>
  item.photoId === photoKey.value || (!versionKey.value && item.photoVersionId === photoKey.value)))
const selectedVersionId = computed(() => versionKey.value
  || (activePhoto.value && photoKey.value !== activePhoto.value.photoId ? photoKey.value : ''))
const activePhotoNumber = computed(() => activePhoto.value ? photos.value.indexOf(activePhoto.value) + 1 : 0)
const lastViewed = new Map<string, { photo: string; version: string }>()
const photoHeading = useTemplateRef<HTMLHeadingElement>('photoHeading')
const albumHeading = useTemplateRef<HTMLHeadingElement>('albumHeading')
const viewerStrip = useTemplateRef<HTMLUListElement>('viewerStrip')

watch([() => route.fullPath, token], () => {
  consentRefreshPath = undefined
}, { flush: 'sync' })

watch(token, () => lastViewed.clear(), { flush: 'sync' })
watch([activePhoto, selectedVersionId], ([photo, version]) => {
  if (photo) lastViewed.set(eventId.value, { photo: photo.photoId, version: version || photo.photoVersionId })
}, { flush: 'post' })

watch([photoHeading, photoKey], ([heading, key], [previous, oldKey]) => {
  if (heading && (heading !== previous || key !== oldKey)) {
    heading.focus({ preventScroll: true })
    const strip = viewerStrip.value
    const current = strip?.querySelector('[aria-current]')
    if (strip && current) {
      const track = strip.getBoundingClientRect()
      const item = current.getBoundingClientRect()
      strip.scrollLeft += Math.min(0, item.left - track.left - 4) + Math.max(0, item.right - track.right + 4)
    }
  } else if (!key && oldKey) {
    albumHeading.value?.focus({ preventScroll: true })
  }
}, { flush: 'post' })

function connect() {
  const nextToken = enteredToken.value.trim()
  if (!nextToken) return
  sessionStorage.setItem(localTokenKey, nextToken)
  token.value = nextToken
  enteredToken.value = ''
  eventsRetry.value++
}

function disconnect() {
  sessionStorage.removeItem(localTokenKey)
  token.value = ''
  enteredToken.value = ''
}

function chooseEvent(eventId: string) {
  void router.push({ query: eventId ? { event: eventId } : {} })
}

function openPhoto(photo?: AlbumPhoto) {
  if (photo && activePhoto.value?.photoId === photo.photoId) return
  void router.push({ query: { event: eventId.value, photo: photo?.photoId, version: photo?.photoVersionId } })
}

function startViewing() {
  const saved = lastViewed.get(eventId.value)
  if (saved && photos.value.some(photo => photo.photoId === saved.photo)) {
    void router.push({ query: { event: eventId.value, ...saved } })
  } else {
    openPhoto(photos.value[0])
  }
}

function selectVersion(versionId: string) {
  if (activePhoto.value) {
    void router.push({ query: { ...route.query, photo: activePhoto.value.photoId, version: versionId } })
  }
}

function updatePhotoVersion(photo: AlbumPhoto) {
  if (activePhoto.value?.photoId === photo.photoId) {
    photos.value = photos.value.map(item => item.photoId === photo.photoId ? photo : item)
  }
}

watch([event, token, photosLoading, photosError, photoKey, versionKey, activePhoto, versionLinkRetry],
  async ([currentEvent, currentToken, loading, loadError, id, explicitVersion, matched], _, cleanup) => {
    const controller = new AbortController()
    cleanup(() => controller.abort())
    resolvingVersion.value = false
    versionLinkError.value = ''
    if (!currentEvent || !currentToken || loading || loadError || !id || explicitVersion || matched?.photoId === id) return

    // Older album links put a version ID in "photo". Resolve historical IDs within this event.
    resolvingVersion.value = true
    try {
      const photo = matched ?? (await resolveVersion(currentEvent.id, id, currentToken, controller.signal)).photo
      if (!controller.signal.aborted) {
        await router.replace({ query: { ...route.query, photo: photo.photoId, version: id } })
      }
    } catch (error) {
      if (!controller.signal.aborted) versionLinkError.value = albumError(error)
    } finally {
      if (!controller.signal.aborted) resolvingVersion.value = false
    }
  }, { immediate: true })

watch([token, eventsRetry], async ([currentToken], _, cleanup) => {
  const controller = new AbortController()
  targetSession = controller
  targetEditors.clear()
  cleanup(() => controller.abort())
  events.value = []
  eventsError.value = ''
  eventsLoading.value = Boolean(currentToken)
  if (!currentToken) return

  try {
    const result = await listEvents(currentToken, controller.signal)
    if (!controller.signal.aborted) events.value = result
  } catch (error) {
    if (!controller.signal.aborted) eventsError.value = albumError(error)
  } finally {
    if (!controller.signal.aborted) eventsLoading.value = false
  }
}, { immediate: true })

async function refreshPhotos() {
  photosRequest?.abort()
  const currentToken = token.value
  const currentEvent = event.value
  photosError.value = ''
  photosLoading.value = Boolean(currentToken && currentEvent)
  if (!currentToken || !currentEvent) return false
  const controller = new AbortController()
  photosRequest = controller

  try {
    const result = await listPhotos(currentEvent.id, currentToken, controller.signal)
    if (controller.signal.aborted) return false
    photos.value = result
    if (consentRefreshPath === route.fullPath) {
      consentRefreshPath = undefined
      const current = activePhoto.value
      const viewedVersion = selectedVersionId.value
      if (current && viewedVersion && viewedVersion !== current.photoVersionId) {
        await router.replace({ query: { ...route.query, photo: current.photoId, version: current.photoVersionId } })
      }
    }
    return true
  } catch (error) {
    if (!controller.signal.aborted) photosError.value = albumError(error)
    return false
  } finally {
    if (photosRequest === controller) {
      photosRequest = undefined
      photosLoading.value = false
    }
  }
}

function refreshConsentPhoto() {
  consentRefreshPath = route.fullPath
  return refreshPhotos()
}

watch([token, event], (_, __, cleanup) => {
  cleanup(() => photosRequest?.abort())
  photos.value = []
  progressPurpose.value = 'INTERNAL_SHARE'
  void refreshPhotos()
}, { immediate: true })
</script>

<template>
  <section class="album-page" :class="{ 'is-viewing': activePhoto && !photosLoading && !photosError }">
    <h1>活动相册</h1>
    <div class="album-connection">
      <form v-if="!token || eventsError" @submit.prevent="connect">
        <label for="album-token">本机联调令牌</label>
        <p class="muted">仅用于合成数据联调。关闭标签页后需重新连接。</p>
        <div class="album-actions">
          <input id="album-token" v-model="enteredToken" type="password" autocomplete="off" required />
          <button class="button primary" type="submit">连接相册</button>
        </div>
      </form>
      <div v-if="token" class="album-actions">
        <button type="button" class="button secondary" @click="disconnect">断开联调身份</button>
      </div>
    </div>

    <p v-if="eventsLoading" role="status">正在加载活动…</p>
    <div v-else-if="eventsError">
      <p class="error-message" role="alert">{{ eventsError }}</p>
      <button class="button secondary" type="button" @click="eventsRetry++">重试活动列表</button>
    </div>
    <p v-else-if="token && !events.length">当前身份没有可访问的活动。</p>
    <div v-else-if="events.length" class="album-picker">
      <label for="album-event">活动</label>
      <select id="album-event" :value="event?.id ?? ''" @change="chooseEvent(($event.target as HTMLSelectElement).value)">
        <option value="">请选择活动</option>
        <option v-for="item in events" :key="item.id" :value="item.id">{{ item.name }}</option>
      </select>
      <p v-if="eventId && !event" role="status">当前身份无法访问链接中的活动。</p>
    </div>

    <section v-if="event" class="event-album" :aria-label="event.name">
      <p v-if="photosLoading" role="status">正在加载照片…</p>
      <div v-else-if="photosError">
        <p class="error-message" role="alert">{{ photosError }}</p>
        <button class="button secondary" type="button" @click="refreshPhotos">重试照片列表</button>
      </div>
      <template v-else>
        <p v-if="resolvingVersion && !activePhoto" role="status">正在定位照片版本…</p>
        <div v-if="versionLinkError && !activePhoto">
          <p class="error-message" role="alert">{{ versionLinkError }}</p>
          <button class="button secondary" type="button" @click="versionLinkRetry++">重试打开照片</button>
        </div>
        <p v-else-if="photoKey && !activePhoto && !resolvingVersion" role="status">链接中的照片版本不可用。</p>
        <section v-if="activePhoto" class="photo-detail" aria-labelledby="photo-heading">
          <header class="viewer-header">
            <button type="button" class="button viewer-back" aria-label="返回照片列表" @click="openPhoto()">
              <span aria-hidden="true">‹</span>
            </button>
            <span class="viewer-event-name">{{ event.name }}</span>
            <span class="viewer-counter" aria-hidden="true">{{ activePhotoNumber }} / {{ photos.length }}</span>
          </header>
          <PhotoVersions :event-id="event.id" :photo="activePhoto" :token="token" :selected-version-id="selectedVersionId"
            :alt="`照片 ${activePhotoNumber} 预览`" @current-version="updatePhotoVersion" @select-version="selectVersion">
            <template #navigation>
              <div class="viewer-navigation">
                <h2 id="photo-heading" ref="photoHeading" tabindex="-1">照片 {{ activePhotoNumber }}</h2>
                <ul ref="viewerStrip" class="filmstrip" aria-label="切换照片">
                  <li v-for="(photo, index) in photos" :key="photo.photoId">
                    <button type="button" :aria-label="`打开照片 ${index + 1}`"
                      :aria-current="photo.photoId === activePhoto.photoId ? 'true' : undefined" @click="openPhoto(photo)">
                      <PhotoThumbnail :event-id="event.id" :photo="photo" :token="token" alt="" variant="strip" />
                    </button>
                  </li>
                </ul>
              </div>
            </template>
            <template #default="{ photo }">
              <div class="viewer-actions">
                <PhotoPreference :key="`preference-${photo.photoVersionId}`" :event-id="event.id" :photo="photo" :token="token" @refresh="refreshConsentPhoto" />
                <PhotoConsent :key="`consent-${photo.photoVersionId}-${photo.subjectRevision}`"
                  :event-id="event.id" :photo="photo" :token="token" @refresh="refreshConsentPhoto" />
              </div>
              <PhotoSubjects :key="`subjects-${photo.photoVersionId}`" :event-id="event.id" :photo="photo" :token="token"
                :organizer="event.memberRole === 'ORGANIZER'" @refresh="refreshConsentPhoto" @saved="updatePhotoVersion" />
            </template>
          </PhotoVersions>
        </section>
        <template v-else>
          <section class="album-cover" aria-labelledby="album-heading">
            <div class="cover-media">
              <PhotoThumbnail v-if="photos[0]" :event-id="event.id" :photo="photos[0]" :token="token" alt="" variant="cover" />
              <h2 id="album-heading" ref="albumHeading" tabindex="-1">{{ event.name }}</h2>
            </div>
            <div class="cover-content">
              <p v-if="!photos.length">这个活动还没有照片。</p>
              <template v-else>
                <p class="muted">相册 · {{ photos.length }} 张</p>
                <ul class="filmstrip" aria-label="相册照片">
                  <li v-for="(photo, index) in photos" :key="photo.photoId">
                    <button type="button" :aria-label="`打开照片 ${index + 1}`" @click="openPhoto(photo)">
                      <PhotoThumbnail :event-id="event.id" :photo="photo" :token="token" alt="" variant="strip" />
                    </button>
                  </li>
                </ul>
                <button class="button primary start-viewing" type="button" @click="startViewing">开始选片</button>
              </template>
            </div>
          </section>
        </template>
      </template>
      <div v-show="!activePhoto" class="album-tools">
        <SelectionTarget :key="'target-' + event.id" :event="event" :editor="editorFor(event)" />
        <PhotoRecommendation v-if="event.memberRole === 'ORGANIZER'" :key="'recommendation-' + event.id"
          :event="event" :token="token" :photos="photos" />
        <PhotoUploadForm :key="event.id" :event-id="event.id" :token="token"
          :refresh-photos="refreshPhotos" @uploaded="refreshPhotos" />
        <template v-if="!photosLoading && !photosError && !activePhoto">
          <EventShareProgress v-if="event.memberRole === 'ORGANIZER'" v-model:purpose="progressPurpose" :key="event.id"
            :event-id="event.id" :photos="photos" :token="token" @refresh="refreshPhotos"
            @selections-changed="selectionsRevision++" />
          <ConfirmedSelections :event-id="event.id" :token="token" :photos="photos" :revision="selectionsRevision"
            :organizer="event.memberRole === 'ORGANIZER'" />
        </template>
      </div>
    </section>
  </section>
</template>

<style scoped>
.album-page {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  max-width: 900px;
  padding: 36px clamp(16px, 5vw, 40px) 48px;
  margin: 0 auto;
  overflow-wrap: anywhere;
}

.album-page h1 { font-size: 2rem; }
.album-page h2 { margin-bottom: 16px; font-size: 1.375rem; }
.album-page label { display: block; font-weight: 650; }
.album-connection { display: grid; gap: 8px; }
.album-picker { display: grid; gap: 8px; }
.album-picker select { justify-self: start; }
.album-connection p { margin: 6px 0 10px; font-size: .875rem; }
.album-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.album-actions input { flex: 1 1 16rem; min-width: 0; }

.album-page input,
.album-page :deep(select) {
  min-height: 44px;
  max-width: 100%;
  padding: 8px 12px;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: inherit;
  background: #fcfcf9;
  font: inherit;
}

.album-page :deep(.secondary) { color: var(--accent); background: #e8eddc; }
.album-page :deep(.secondary:hover) { background: #dce6ce; }
.event-album, .album-tools { display: grid; min-width: 0; gap: 16px; }
.album-page.is-viewing { max-width: 760px; padding: 0; }
.is-viewing > :not(.event-album) { display: none; }
.album-cover,
.photo-detail {
  --viewer-surface: #1c222a;
  --viewer-control: #2a323c;
  --line: #404a55;
  --muted: #c1c4cc;
  --accent: #fae6cb;
  color: #f8f0e6;
  background: #12171e;
  min-width: 0;
  color-scheme: dark;
}

.album-cover { border-radius: 12px; overflow: hidden; }
.cover-media { display: grid; align-items: end; min-height: 82px; }
.cover-media > * { grid-area: 1 / 1; }
.cover-media h2 {
  z-index: 1;
  padding: 24px 20px 12px;
  margin: 0;
  font-size: 1.625rem;
  background: linear-gradient(transparent, #12171e);
  pointer-events: none;
}
.cover-content { display: grid; gap: 12px; padding: 12px 20px 20px; }
.cover-content p { font-size: .875rem; }
.album-cover .start-viewing { min-height: 44px; color: #12171e; background: #fae6cb; }
.album-cover .start-viewing:hover { background: #fff0df; }

.photo-detail {
  display: grid;
  align-content: start;
  min-height: 100svh;
  padding: 0 16px 20px;
}
.viewer-header { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: 12px; }
.viewer-back { min-width: 44px; min-height: 44px; padding: 0; color: inherit; background: transparent; font-size: 1.75rem; }
.viewer-back:hover { background: var(--viewer-control); }
.viewer-event-name { font-weight: 650; }
.viewer-counter { color: var(--muted); font-size: .875rem; font-variant-numeric: tabular-nums; }
.viewer-navigation {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  gap: 12px;
}
.viewer-navigation h2 { font-size: 1rem; margin: 0; }
.filmstrip {
  display: flex;
  gap: 8px;
  margin: 0;
  padding: 4px;
  overflow-x: auto;
  list-style: none;
}
.filmstrip li { flex: 0 0 64px; }
.filmstrip button {
  display: block;
  width: 100%;
  border: 2px solid transparent;
  border-radius: 7px;
  padding: 0;
  overflow: hidden;
  background: var(--viewer-surface);
  cursor: pointer;
}
.filmstrip button:focus-visible { outline-offset: 1px; }
.filmstrip button[aria-current] { border-color: #a9c3ff; }
.viewer-actions { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.viewer-actions :deep(:is(.preference, .consent)) { display: contents; }
.viewer-actions :deep(.preference > button) { grid-area: 1 / 1; }
.viewer-actions :deep(.consent > button) { grid-area: 1 / 2; }
.viewer-actions :deep(.preference > p) { grid-area: 2 / 1 / auto / -1; }
.viewer-actions :deep(:is(.preference-panel, .consent-panel)) { grid-column: 1 / -1; }
.photo-detail:has(.consent.action-panel-open) { --viewer-preview-height: clamp(136px, 25svh, 260px); }
.photo-detail :deep(.button.secondary),
.photo-detail :deep(select) { background: var(--viewer-control); color: inherit; }
.photo-detail :deep(.button.secondary:hover) { background: #35404c; }
.photo-detail :deep(.button.primary) { background: #fae6cb; color: #12171e; }
.photo-detail :deep(.button.primary:hover) { background: #fff0df; }

@media (max-width: 420px) {
  .album-page { padding-block: 24px 36px; }
  .album-page:not(.is-viewing) { gap: 16px; }
  .album-page:not(.is-viewing) :deep(select) { width: 100%; }
}
</style>
