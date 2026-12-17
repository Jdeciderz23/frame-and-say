<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { albumError, listEventMembers, listEvents, listPhotos, localTokenKey, type AlbumEvent, type AlbumPhoto, type EventMember } from '../api/album'
import { logoutBrowser, useBrowserSession } from '../api/browserSession'
import type { PhotoProgress, Purpose } from '../api/consent'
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
import type { RecommendationInvalidation, StaleReason } from '../components/usePhotoRecommendation'
import EventInvitations from '../components/EventInvitations.vue'
import WorkspaceIcon from '../components/WorkspaceIcon.vue'
import BrowserLogin from '../components/BrowserLogin.vue'

const route = useRoute()
const router = useRouter()
const browser = useBrowserSession()
const demo = computed(() => browser.value?.oidcEnabled === false)
const enteredDemoToken = ref(sessionStorage.getItem(localTokenKey) ?? '')
const token = computed(() => demo.value ? enteredDemoToken.value : '')
const activeId = computed(() => demo.value ? token.value : browser.value?.userId)
const enteredToken = ref('')
const events = ref<AlbumEvent[]>([])
const photos = ref<AlbumPhoto[]>([])
const members = ref<EventMember[]>([])
const membersLoading = ref(false)
const membersError = ref('')
const membersRetry = ref(0)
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
const recommendationInvalidation = ref<RecommendationInvalidation>()
const latestProgress = ref<{ purpose: Purpose; items: PhotoProgress[] }>()
let recommendationRevision = 0
const pendingConsentPurposes = new Set<Purpose>()

function invalidateRecommendation(purpose?: Purpose, reason: StaleReason = 'updated') {
  recommendationInvalidation.value = { revision: ++recommendationRevision, purpose, reason }
}

function markConsentSaving(purpose: Purpose) {
  pendingConsentPurposes.add(purpose)
}

function markConsentSaved(purpose: Purpose) {
  pendingConsentPurposes.delete(purpose)
  invalidateRecommendation(purpose, 'updated')
}

function markConsentFailed(purpose: Purpose, uncertain: boolean) {
  pendingConsentPurposes.delete(purpose)
  if (uncertain) invalidateRecommendation(purpose, 'uncertain')
}

function flushPendingConsents(specificPurpose?: Purpose) {
  if (specificPurpose) {
    if (!pendingConsentPurposes.delete(specificPurpose)) return
    invalidateRecommendation(specificPurpose, 'uncertain')
    return
  }
  if (!pendingConsentPurposes.size) return
  for (const purpose of pendingConsentPurposes) {
    invalidateRecommendation(purpose, 'uncertain')
  }
  pendingConsentPurposes.clear()
}

function photoListSignature(list: AlbumPhoto[]) {
  return list.map(item => `${item.photoId}:${item.photoVersionId}:${item.subjectRevision ?? ''}`).join('|')
}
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
const inviteDialog = useTemplateRef<HTMLDialogElement>('inviteDialog')
const inviteTrigger = useTemplateRef<HTMLButtonElement>('inviteTrigger')
const inviteOpen = ref(false)
const signingOut = ref(false)
const signOutError = ref('')
const isViewing = computed(() => Boolean(activePhoto.value && !photosLoading.value && !photosError.value))
const photoCounter = computed(() => {
  const digits = Math.max(2, String(photos.value.length).length)
  return `${String(activePhotoNumber.value).padStart(digits, '0')} / ${String(photos.value.length).padStart(digits, '0')}`
})

watch([eventId, activeId], () => {
  inviteDialog.value?.close()
  inviteOpen.value = false
  signOutError.value = ''
})

watch([event, activeId, membersRetry], async ([item, identity], _, cleanup) => {
  const request = new AbortController()
  cleanup(() => request.abort())
  members.value = []
  membersError.value = ''
  membersLoading.value = Boolean(item && identity)
  if (!item || !identity) return
  try {
    const result = await listEventMembers(item.id, token.value, request.signal)
    if (!request.signal.aborted) members.value = result
  } catch (error) {
    if (!request.signal.aborted) membersError.value = albumError(error)
  } finally {
    if (!request.signal.aborted) membersLoading.value = false
  }
}, { immediate: true })

function showInvites() {
  if (event.value?.memberRole !== 'ORGANIZER' || !inviteDialog.value) return
  inviteOpen.value = true
  inviteDialog.value.showModal()
}

function closeInvites() {
  inviteOpen.value = false
  inviteTrigger.value?.focus()
}

function browsePhoto(direction: -1 | 1) {
  const next = photos.value[activePhotoNumber.value - 1 + direction]
  if (next) openPhoto(next)
}

async function openAlbumTool(id: string) {
  if (photoKey.value) await router.push({ query: { event: eventId.value } })
  await nextTick()
  const section = document.getElementById(id)
  section?.focus({ preventScroll: true })
  section?.scrollIntoView({ block: 'start' })
}

watch([() => route.fullPath, activeId], () => {
  consentRefreshPath = undefined
  flushPendingConsents()
}, { flush: 'sync' })

watch(activeId, () => lastViewed.clear(), { flush: 'sync' })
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
  enteredDemoToken.value = nextToken
  enteredToken.value = ''
  eventsRetry.value++
}

function disconnect() {
  sessionStorage.removeItem(localTokenKey)
  enteredDemoToken.value = ''
  enteredToken.value = ''
}

async function signOut() {
  if (demo.value) {
    disconnect()
    return
  }
  if (signingOut.value) return
  signingOut.value = true
  signOutError.value = ''
  try {
    await logoutBrowser()
  } catch {
    signOutError.value = '无法退出登录，请重试。'
  } finally {
    signingOut.value = false
  }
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
    invalidateRecommendation()
  }
}

watch([event, activeId, photosLoading, photosError, photoKey, versionKey, activePhoto, versionLinkRetry],
  async ([currentEvent, identity, loading, loadError, id, explicitVersion, matched], _, cleanup) => {
    const controller = new AbortController()
    cleanup(() => controller.abort())
    resolvingVersion.value = false
    versionLinkError.value = ''
    if (!currentEvent || !identity || loading || loadError || !id || explicitVersion || matched?.photoId === id) return

    // Older album links put a version ID in "photo". Resolve historical IDs within this event.
    resolvingVersion.value = true
    try {
      const photo = matched ?? (await resolveVersion(currentEvent.id, id, token.value, controller.signal)).photo
      if (!controller.signal.aborted) {
        await router.replace({ query: { ...route.query, photo: photo.photoId, version: id } })
      }
    } catch (error) {
      if (!controller.signal.aborted) versionLinkError.value = albumError(error)
    } finally {
      if (!controller.signal.aborted) resolvingVersion.value = false
    }
  }, { immediate: true })

watch([activeId, eventsRetry], async ([identity], _, cleanup) => {
  const controller = new AbortController()
  targetSession = controller
  targetEditors.clear()
  cleanup(() => controller.abort())
  events.value = []
  eventsError.value = ''
  eventsLoading.value = Boolean(identity)
  if (!identity) return

  try {
    const result = await listEvents(token.value, controller.signal)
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
  photosLoading.value = Boolean(activeId.value && currentEvent)
  if (!activeId.value || !currentEvent) return false
  const controller = new AbortController()
  photosRequest = controller

  try {
    const previousSignature = photos.value.length ? photoListSignature(photos.value) : ''
    const result = await listPhotos(currentEvent.id, currentToken, controller.signal)
    if (controller.signal.aborted) return false
    photos.value = result
    if (previousSignature && photoListSignature(result) !== previousSignature) {
      invalidateRecommendation()
    }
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

function handlePhotoUploaded() {
  invalidateRecommendation()
  void refreshPhotos()
}

watch([activeId, event], (_, __, cleanup) => {
  cleanup(() => photosRequest?.abort())
  photos.value = []
  latestProgress.value = undefined
  pendingConsentPurposes.clear()
  progressPurpose.value = 'INTERNAL_SHARE'
  void refreshPhotos()
}, { immediate: true })
</script>

<template>
  <section class="album-page" :class="{ 'has-album': event, 'is-viewing': isViewing }">
    <div v-if="!event" class="page-width is-compact">
      <header class="page-heading"><h1>活动相册</h1></header>
      <div class="surface-panel form-stack">
        <BrowserLogin v-if="!demo" />
        <form v-else-if="!token || eventsError" class="form-stack" @submit.prevent="connect">
          <label for="album-token">本机联调令牌</label>
          <p id="album-token-help" class="muted">仅用于合成数据联调。关闭标签页后需重新连接。</p>
          <input id="album-token" v-model="enteredToken" type="password" autocomplete="off" required aria-describedby="album-token-help" />
          <button class="button primary" type="submit">连接相册</button>
        </form>
        <p v-if="eventsLoading" role="status">正在加载活动…</p>
        <template v-else-if="eventsError">
          <p class="error-message" role="alert">{{ eventsError }}</p>
          <button class="button secondary" type="button" @click="eventsRetry++">重试活动列表</button>
        </template>
        <p v-else-if="activeId && !events.length" class="muted">当前身份没有可访问的活动。</p>
        <template v-else-if="events.length">
          <label for="album-event">活动</label>
          <select id="album-event" value="" @change="chooseEvent(($event.target as HTMLSelectElement).value)">
            <option value="">请选择活动</option>
            <option v-for="item in events" :key="item.id" :value="item.id">{{ item.name }}</option>
          </select>
        </template>
        <p v-if="eventId && activeId && !eventsLoading && !eventsError" role="status">当前身份无法访问链接中的活动。</p>
        <button v-if="demo && token" type="button" class="button secondary" @click="disconnect">断开联调身份</button>
      </div>
    </div>

    <header v-if="event" class="workspace-header">
      <div class="workspace-heading">
        <RouterLink to="/" class="workspace-brand" aria-label="Frame &amp; Say 项目首页">
          <span class="workspace-mark" aria-hidden="true"><WorkspaceIcon name="photo" /></span>
          <span>Frame &amp; Say</span>
        </RouterLink>
        <span class="workspace-event">{{ event.name }}</span>
        <span class="workspace-location">{{ isViewing ? '选片工作台' : '活动相册' }}</span>
        <select class="workspace-picker" aria-label="切换活动" :value="event.id"
          @change="chooseEvent(($event.target as HTMLSelectElement).value)">
          <option v-for="item in events" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
      </div>
      <div class="workspace-account">
        <ul v-if="members.length" class="header-avatars" aria-label="活动成员">
          <li v-for="member in members.slice(0, 3)" :key="member.userId" class="member-avatar" :title="member.displayName">
            <span aria-hidden="true">{{ member.displayName.slice(0, 1).toUpperCase() }}</span>
            <span class="visually-hidden">{{ member.displayName }}</span>
          </li>
          <li v-if="members.length > 3" class="member-avatar">+{{ members.length - 3 }}</li>
        </ul>
        <button v-if="event.memberRole === 'ORGANIZER'" ref="inviteTrigger" class="workspace-button workspace-primary invite-trigger"
          aria-label="邀请协作" aria-haspopup="dialog" type="button" @click="showInvites">
          <WorkspaceIcon name="members" /> <span>邀请协作</span>
        </button>
        <button class="workspace-icon-button" :aria-label="demo ? '断开联调身份' : '退出登录'" :title="demo ? '断开联调身份' : '退出登录'"
          :disabled="signingOut" type="button" @click="signOut">
          <WorkspaceIcon name="signOut" />
        </button>
      </div>
      <dialog ref="inviteDialog" class="workspace-dialog" aria-labelledby="invite-heading" @close="closeInvites">
        <header>
          <h2 id="invite-heading">邀请协作</h2>
          <button class="workspace-icon-button" aria-label="关闭邀请" type="button" autofocus @click="inviteDialog?.close()">
            <WorkspaceIcon name="close" />
          </button>
        </header>
        <EventInvitations v-if="inviteOpen" :key="event.id" :event-id="event.id" :token="token" />
      </dialog>
    </header>

    <nav v-if="event" class="workspace-sidebar" aria-label="相册工作区导航">
      <div class="sidebar-heading">
        <h2><WorkspaceIcon name="layers" /> 活动</h2>
        <RouterLink to="/events" class="workspace-icon-button" aria-label="查看或创建活动" title="查看或创建活动">
          <WorkspaceIcon name="plus" />
        </RouterLink>
      </div>
      <ul class="workspace-links">
        <li v-for="item in events" :key="item.id">
          <RouterLink :to="{ query: { event: item.id } }" class="workspace-nav-link" :class="{ 'is-selected': item.id === event.id }"
            :aria-current="item.id === event.id ? 'location' : undefined">
            <WorkspaceIcon name="folder" /> <span>{{ item.name }}</span>
          </RouterLink>
        </li>
      </ul>
      <section class="sidebar-section" aria-labelledby="sidebar-album">
        <h2 id="sidebar-album">{{ event.name }}</h2>
        <ul class="workspace-links">
          <li>
            <button class="workspace-nav-link" type="button" @click="openPhoto()">
              <WorkspaceIcon name="photo" /> <span>全部照片</span><span class="workspace-count">{{ photos.length }}</span>
            </button>
          </li>
          <li v-if="event.memberRole === 'ORGANIZER'">
            <button class="workspace-nav-link" type="button" @click="openAlbumTool('album-recommendation')">
              <WorkspaceIcon name="tune" /> <span>推荐选片</span>
            </button>
          </li>
          <li>
            <button class="workspace-nav-link" type="button" @click="openAlbumTool('album-confirmed')">
              <WorkspaceIcon name="check" /> <span>已确认清单</span>
            </button>
          </li>
          <li>
            <button class="workspace-nav-link" type="button" @click="openAlbumTool('album-upload-section')">
              <WorkspaceIcon name="plus" /> <span>上传照片</span>
            </button>
          </li>
        </ul>
      </section>
    </nav>

    <section v-if="event" class="event-album" :aria-label="event.name">
      <p v-if="signOutError" class="error-message" role="alert">{{ signOutError }}</p>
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
          <PhotoVersions :event-id="event.id" :photo="activePhoto" :token="token" :selected-version-id="selectedVersionId"
            :alt="`照片 ${activePhotoNumber} 预览`" @current-version="updatePhotoVersion" @select-version="selectVersion">
            <template #toolbar>
              <header class="viewer-header">
                <button type="button" class="workspace-icon-button viewer-back" aria-label="返回照片列表" @click="openPhoto()">
                  <WorkspaceIcon name="left" />
                </button>
                <h2 id="photo-heading" ref="photoHeading" tabindex="-1">照片 {{ activePhotoNumber }}</h2>
                <span class="viewer-counter">{{ photoCounter }}</span>
              </header>
            </template>
            <template #previous>
              <button class="workspace-icon-button stage-arrow" aria-label="上一张照片" type="button"
                :disabled="activePhotoNumber <= 1" @click="browsePhoto(-1)"><WorkspaceIcon name="left" /></button>
            </template>
            <template #next>
              <button class="workspace-icon-button stage-arrow" aria-label="下一张照片" type="button"
                :disabled="activePhotoNumber >= photos.length" @click="browsePhoto(1)"><WorkspaceIcon name="right" /></button>
            </template>
            <template #navigation>
              <div class="viewer-navigation">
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
            <template #members>
              <section class="inspector-members" aria-label="活动成员">
                <h3>活动成员 <span v-if="members.length">{{ members.length }} 人</span></h3>
                <p v-if="membersLoading" class="muted" role="status">正在读取成员…</p>
                <div v-else-if="membersError" class="member-retry">
                  <p class="muted" role="status">{{ membersError }}</p>
                  <button class="workspace-button" type="button" @click="membersRetry++">重试成员列表</button>
                </div>
                <ul v-else-if="members.length" class="inspector-avatars">
                  <li v-for="member in members.slice(0, 5)" :key="member.userId" :title="member.displayName">
                    <span class="member-avatar" aria-hidden="true">{{ member.displayName.slice(0, 1).toUpperCase() }}</span>
                    <span class="visually-hidden">{{ member.displayName }}</span>
                  </li>
                  <li v-if="members.length > 5" class="member-avatar">+{{ members.length - 5 }}</li>
                </ul>
              </section>
            </template>
            <template #default="{ photo }">
              <h3 class="inspector-heading">我的评价与分享</h3>
              <div class="viewer-actions">
                <PhotoPreference :key="`preference-${photo.photoVersionId}`" :event-id="event.id" :photo="photo" :token="token"
                  @refresh="refreshConsentPhoto" @saved="invalidateRecommendation()" />
                <PhotoConsent :key="`consent-${photo.photoVersionId}-${photo.subjectRevision}`"
                  :event-id="event.id" :photo="photo" :token="token" @refresh="refreshConsentPhoto"
                  @saving="markConsentSaving" @saved="markConsentSaved" @failed="markConsentFailed"
                  @abandoned="flushPendingConsents">
                  <template #preview>
                    <div class="consent-photo-context">
                      <PhotoThumbnail :event-id="event.id" :photo="photo" :token="token"
                        :alt="`照片 ${activePhotoNumber} 的授权预览`" variant="context" />
                      <strong>照片 {{ activePhotoNumber }}</strong>
                    </div>
                  </template>
                </PhotoConsent>
              </div>
              <div class="inspector-subjects">
                <PhotoSubjects :key="`subjects-${photo.photoVersionId}`" :event-id="event.id" :photo="photo" :token="token"
                  :organizer="event.memberRole === 'ORGANIZER'" @refresh="refreshConsentPhoto" @saved="updatePhotoVersion" />
              </div>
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
        <PhotoRecommendation v-if="event.memberRole === 'ORGANIZER'" id="album-recommendation" tabindex="-1" :key="'recommendation-' + event.id"
          :event="event" :token="token" :photos="photos" :visible="!activePhoto"
          :invalidation="recommendationInvalidation" :progress-snapshot="latestProgress" />
        <PhotoUploadForm id="album-upload-section" tabindex="-1" :key="event.id" :event-id="event.id" :token="token"
          :refresh-photos="refreshPhotos" @uploaded="handlePhotoUploaded" />
        <template v-if="!photosLoading && !photosError && !activePhoto">
          <EventShareProgress v-if="event.memberRole === 'ORGANIZER'" v-model:purpose="progressPurpose" :key="event.id"
            :event-id="event.id" :photos="photos" :token="token" @refresh="refreshPhotos"
            @selections-changed="selectionsRevision++"
            @progress-loaded="(p, items) => latestProgress = { purpose: p, items }" />
          <ConfirmedSelections id="album-confirmed" tabindex="-1" :event-id="event.id" :token="token" :photos="photos" :revision="selectionsRevision"
            :organizer="event.memberRole === 'ORGANIZER'" />
        </template>
      </div>
    </section>
  </section>
</template>

<style scoped src="../styles/album-workspace.css"></style>
