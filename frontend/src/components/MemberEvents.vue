<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import EventMembers from './EventMembers.vue'
import EventInvitations from './EventInvitations.vue'
import WorkspaceIcon from './WorkspaceIcon.vue'
import { useMemberEvents } from './useMemberEvents'

const props = defineProps<{ token: string }>()
const session = new AbortController()
const membersEventId = ref<string>()
const invitesEventId = ref<string>()
const {
  events, name, count, loading, saving, listError, formError, confirmation,
  recovery, refresh, submit, finishCheck,
} = useMemberEvents(props.token, session.signal)

function toggleMembers(eventId: string) {
  membersEventId.value = membersEventId.value === eventId ? undefined : eventId
}

onMounted(refresh)
onBeforeUnmount(() => session.abort())
</script>

<template>
  <div class="events-grid">
    <section class="surface-panel" aria-labelledby="member-events-heading">
      <header class="list-heading">
        <h2 id="member-events-heading">已加入的活动</h2>
        <button class="button" type="button" :disabled="loading || saving" @click="refresh">
          {{ recovery === 'needs-list' ? '核对活动列表' : listError ? '重试活动列表' : '刷新列表' }}
        </button>
      </header>
      <p v-if="loading" role="status">正在加载活动…</p>
      <p v-else-if="listError" class="error-message" role="alert">{{ listError }}</p>
      <p v-else-if="!events.length" class="muted">你还没有加入活动。</p>
      <ul v-else class="event-list">
        <li v-for="event in events" :key="event.id">
          <RouterLink class="event-link" :to="{ path: '/album', query: { event: event.id } }">
            <WorkspaceIcon name="folder" />
            <span class="event-label">
              <strong>{{ event.name }}</strong>
              <span class="muted">{{ event.desiredPhotoCount == null ? '未设置选片目标' : '目标 ' + event.desiredPhotoCount + ' 张' }}</span>
            </span>
            <WorkspaceIcon name="right" />
          </RouterLink>
          <div class="form-actions">
            <button class="button secondary" type="button" :aria-expanded="membersEventId === event.id"
              :aria-controls="membersEventId === event.id ? `members-${event.id}` : undefined" @click="toggleMembers(event.id)">
              {{ membersEventId === event.id ? '收起成员' : '查看成员' }}
            </button>
            <button v-if="event.memberRole === 'ORGANIZER'" class="button secondary" type="button"
              :aria-expanded="invitesEventId === event.id" @click="invitesEventId = invitesEventId === event.id ? undefined : event.id">
              {{ invitesEventId === event.id ? '收起邀请' : '管理邀请' }}
            </button>
          </div>
          <EventMembers v-if="membersEventId === event.id" :id="`members-${event.id}`" class="member-details"
            :event-id="event.id" :token="token" />
          <EventInvitations v-if="invitesEventId === event.id && event.memberRole === 'ORGANIZER'" class="member-details"
            :event-id="event.id" :token="token" />
        </li>
      </ul>
    </section>
    <form class="surface-panel form-stack" aria-labelledby="create-event-heading" @submit.prevent="submit">
      <h2 id="create-event-heading">创建活动</h2>
      <label for="event-name">活动名称</label>
      <input id="event-name" v-model="name" required maxlength="80" :disabled="saving || recovery !== 'none'" />
      <label for="event-count">目标选片数（选填）</label>
      <input id="event-count" v-model="count" type="number" min="1" max="100" step="1" placeholder="1–100" :disabled="saving || recovery !== 'none'" />
      <p v-if="recovery === 'needs-list'" class="error-message" role="alert">创建结果待核对。请点击「核对活动列表」查看活动是否已创建。</p>
      <div v-if="recovery === 'needs-choice'" class="recovery-actions">
        <p role="status">列表已刷新，请核对本次活动。</p>
        <button class="button" type="button" @click="finishCheck(true)">已找到该活动</button>
        <button class="button" type="button" @click="finishCheck(false)">未找到，返回表单</button>
      </div>
      <p v-if="formError" class="error-message" role="alert">{{ formError }}</p>
      <p v-if="confirmation" class="success-message" role="status">{{ confirmation }}</p>
      <button class="button primary" type="submit" :disabled="saving || loading || !!listError || recovery !== 'none'">
        {{ saving ? '正在创建…' : '创建活动' }}
      </button>
    </form>
  </div>
</template>

<style scoped>
.events-grid { display: grid; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr); gap: var(--spacing-5); align-items: start; }
.events-grid > * { min-width: 0; }
.list-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--spacing-2); }
.recovery-actions { display: flex; flex-wrap: wrap; gap: var(--spacing-2); }
.recovery-actions p { width: 100%; }
.event-list { list-style: none; margin: 0; padding: 0; }
.event-list > li { display: grid; gap: var(--spacing-2); padding-block: var(--spacing-2) var(--spacing-3); border-top: 1px solid var(--color-border); }
.event-link { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: var(--spacing-3); min-height: 44px; padding: var(--spacing-2); border-radius: var(--radius-element); }
.event-link:hover { color: var(--color-text-selected); background: var(--color-background-selected); }
.event-label { display: grid; gap: var(--spacing-1); min-width: 0; }
.event-label .muted { font-size: .875rem; }
.member-details { padding: var(--spacing-3); border-radius: var(--radius-element); background: var(--color-background-muted); }
@media (max-width: 759px) { .events-grid { grid-template-columns: 1fr; } }
</style>
