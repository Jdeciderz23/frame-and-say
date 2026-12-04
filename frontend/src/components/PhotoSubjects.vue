<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { AlbumRequestError, albumError, listEventMembers, type AlbumPhoto, type EventMember } from '../api/album'
import { confirmRoster, readCorrections, readRoster, reportCorrection, type Correction } from '../api/photoSubjects'

const props = defineProps<{ eventId: string; photo: AlbumPhoto; token: string; organizer: boolean }>()
const emit = defineEmits<{ refresh: []; saved: [photo: AlbumPhoto & { rosterConfirmed: boolean }] }>()
const open = ref(false)
const busy = ref(false)
const ready = ref(false)
const stale = ref(false)
const error = ref('')
const feedback = ref('')
const members = ref<EventMember[]>([])
const corrections = ref<Correction[]>([])
const selectedUsers = ref<string[]>([])
const revision = ref(0)
const reportUser = ref('')
const reportAction = ref('include')
const requests = new AbortController()
onBeforeUnmount(() => requests.abort())

function memberName(userId: string) {
  return members.value.find(member => member.userId === userId)?.displayName ?? userId
}

function showError(cause: unknown) {
  stale.value = cause instanceof AlbumRequestError && cause.status === 409
  error.value = stale.value ? '照片版本或名单已更新。请刷新照片，重新核对后再提交。' : albumError(cause)
}

async function load() {
  open.value = true
  busy.value = true
  error.value = ''
  const { eventId, photo, token, organizer } = props
  const { signal } = requests
  try {
    const memberList = listEventMembers(eventId, token, signal)
    if (organizer) {
      const [eventMembers, roster, review] = await Promise.all([
        memberList, readRoster(eventId, photo, token, signal), readCorrections(eventId, photo, token, signal),
      ])
      if (roster.subjectRevision !== review.subjectRevision) throw new AlbumRequestError(409)
      members.value = eventMembers
      revision.value = roster.subjectRevision
      selectedUsers.value = roster.userIds
      corrections.value = review.corrections
    } else {
      members.value = await memberList
    }
    ready.value = true
  } catch (cause) {
    if (!signal.aborted) showError(cause)
  } finally {
    busy.value = false
  }
}

async function submit() {
  if (busy.value || stale.value || !ready.value) return
  const { eventId, photo, token, organizer } = props
  const { signal } = requests
  busy.value = true
  error.value = ''
  feedback.value = ''
  try {
    if (organizer) {
      const saved = await confirmRoster(eventId, photo, revision.value, selectedUsers.value, token, signal)
      const changed = revision.value !== saved.subjectRevision
      if (changed) corrections.value = []
      revision.value = saved.subjectRevision
      feedback.value = changed ? '名单已确认。出镜成员需要重新确认分享许可。' : '名单保持原修订。'
      if (!signal.aborted) emit('saved', saved)
    } else {
      await reportCorrection(eventId, photo, reportUser.value, reportAction.value === 'include', token, signal)
      feedback.value = '已提交给发起人核对。'
    }
  } catch (cause) {
    if (!signal.aborted) showError(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="subjects" aria-label="出镜名单">
    <button v-if="!open" class="button secondary" type="button" @click="load">
      {{ organizer ? '核对出镜名单' : '报告名单错误' }}
    </button>
    <template v-else>
      <h4>{{ organizer ? '核对出镜名单' : '报告名单错误' }}</h4>
      <p v-if="busy && !ready" role="status">正在读取名单相关信息…</p>
      <p v-if="error" class="error-message" role="alert">{{ error }}</p>
      <button v-if="stale" class="button secondary" type="button" @click="emit('refresh')">刷新照片和名单</button>
      <button v-else-if="error && !ready" class="button secondary" type="button" @click="load">重新读取</button>
      <form v-if="ready && !stale" @submit.prevent="submit">
        <template v-if="organizer">
          <p>按照片核对成员后保存。保存空名单表示无人出镜。</p>
          <ul v-if="corrections.length" aria-label="成员纠错建议">
            <li v-for="item in corrections" :key="JSON.stringify([item.reporterId, item.userId])">
              {{ memberName(item.reporterId) }} 建议{{ item.includeSubject ? '加入' : '移除' }} {{ memberName(item.userId) }}
            </li>
          </ul>
          <p v-else>当前修订没有成员纠错建议。</p>
          <fieldset :disabled="busy">
            <legend>出镜成员</legend>
            <label v-for="member in members" :key="member.userId">
              <input v-model="selectedUsers" type="checkbox" :value="member.userId" />
              {{ member.displayName }}
            </label>
          </fieldset>
        </template>
        <template v-else>
          <label for="correction-member">建议核对的成员</label>
          <select id="correction-member" v-model="reportUser" required :disabled="busy">
            <option value="" disabled>选择成员</option>
            <option v-for="member in members" :key="member.userId" :value="member.userId">{{ member.displayName }}</option>
          </select>
          <label for="correction-action">问题</label>
          <select id="correction-action" v-model="reportAction" :disabled="busy">
            <option value="include">漏标，建议加入</option>
            <option value="remove">错标，建议移除</option>
          </select>
        </template>
        <button class="button primary" :disabled="busy">{{ organizer ? '保存正式名单' : '提交纠错建议' }}</button>
      </form>
      <p v-if="feedback" role="status">{{ feedback }}</p>
    </template>
  </section>
</template>

<style scoped>
.subjects, form { display: grid; gap: 8px; justify-items: start; }
.subjects select { min-height: 44px; max-width: 100%; font: inherit; }
fieldset { display: grid; gap: 4px; }
fieldset label { display: flex; align-items: center; gap: 8px; min-height: 44px; }
fieldset input { min-height: 0; width: 18px; height: 18px; }
</style>
