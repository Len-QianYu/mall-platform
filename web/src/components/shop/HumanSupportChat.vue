<template>
  <div class="human-conversation">
    <div class="human-status" role="status">
      <div class="human-status-label">
        <AppIcon
          :name="
            detail?.ticket.status === 'IN_PROGRESS'
              ? 'plugs-connected'
              : detail?.ticket.status === 'RESOLVED'
                ? 'check-circle'
                : 'plugs'
          "
          weight="duotone"
          class="human-connection-icon"
          :class="{
            'is-waiting': detail?.ticket.status === 'WAITING',
            'is-connected': detail?.ticket.status === 'IN_PROGRESS',
          }"
          aria-hidden="true"
        />
        <span v-if="detail?.ticket.status === 'WAITING'">{{ t('等待人工接单中') }}</span>
        <span v-else-if="detail?.ticket.status === 'IN_PROGRESS'">{{
          t('正在与 {name} 对话', { name: detail.ticket.assigneeName || t('人工客服') })
        }}</span>
        <span v-else-if="detail?.ticket.status === 'RESOLVED'">{{ t('本次人工对话已结束') }}</span>
        <span v-else>{{ t('正在加载人工对话…') }}</span>
      </div>
      <button type="button" :disabled="loading" :aria-label="t('刷新')" @click="refresh()">
        <AppIcon name="arrow-clockwise" aria-hidden="true" />
      </button>
    </div>
    <div v-if="detail" class="human-topic">
      <strong>{{ detail.ticket.subject }}</strong
      ><small>{{ t(supportStatusLabel[detail.ticket.status]) }}</small>
    </div>
    <p v-if="error" class="human-error" role="alert">{{ t(error) }}</p>
    <div
      ref="messageList"
      class="human-messages"
      role="log"
      :aria-label="t('人工客服对话')"
      aria-live="polite"
    >
      <button
        v-if="detail?.hasMore"
        class="human-earlier"
        type="button"
        :disabled="earlierLoading"
        @click="loadEarlier"
      >
        {{ t('加载更早消息') }}
      </button>
      <article
        v-for="message in detail?.messages"
        :key="message.id"
        class="human-message"
        :class="{ customer: message.senderType === 'USER' }"
      >
        <div class="human-message-label">
          {{ t(message.senderType === 'STAFF' ? '人工客服' : '我')
          }}<template v-if="message.senderType === 'STAFF'"> · {{ message.senderName }}</template
          ><time>{{ formatDateTime(message.createdAt) }}</time>
        </div>
        <p>{{ message.content }}</p>
      </article>
    </div>
    <form
      v-if="detail && detail.ticket.status !== 'RESOLVED'"
      class="human-composer"
      @submit.prevent="send"
    >
      <div class="human-input-box">
        <textarea
          id="human-support-input"
          v-model="draft"
          rows="2"
          maxlength="4000"
          :disabled="saving || !!pending"
          :placeholder="t('输入消息，与人工客服交流…')"
          :aria-label="t('输入消息')"
          @keydown="handleKeydown"
        ></textarea>
        <button
          type="submit"
          class="human-send"
          :disabled="saving || !draft.trim()"
          :aria-busy="saving"
        >
          {{ t('发送') }}
          <AppIcon
            :name="saving ? 'spinner-gap' : 'paper-plane-tilt'"
            :class="{ 'is-spinning': saving }"
            aria-hidden="true"
          />
        </button>
      </div>
      <p v-if="pending && !saving">{{ t('回复结果暂未确认，重试会沿用原请求号。') }}</p>
      <div class="human-composer-actions">
        <span>{{ t('Enter 发送，Shift + Enter 换行') }}</span>
      </div>
    </form>
    <div class="human-footer">
      <button type="button" class="human-return" @click="emit('return')">
        {{ t('返回智能客服') }}
      </button>
      <button
        v-if="detail?.ticket.status === 'RESOLVED'"
        type="button"
        class="human-new"
        @click="emit('new')"
      >
        {{ t('发起新的人工对话') }}
      </button>
      <button
        v-else-if="detail"
        type="button"
        class="human-end"
        :disabled="saving || !!pending"
        @click="endConversation"
      >
        {{ t('结束人工对话') }}
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { isAxiosError } from 'axios'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import { apiErrorMessage } from '@/utils/apiError'
import { formatDateTime } from '@/utils/format'
import { loadSupportTicket, replySupportTicket, updateSupportTicket } from '@/utils/support'
import { supportStatusLabel, type SupportDetail } from '@/types/support'

const props = defineProps<{ ticketId: string; active: boolean }>()
const emit = defineEmits<{ return: []; new: [] }>()
const user = useUserStore(),
  notifications = useNotificationsStore()
const detail = ref<SupportDetail>(),
  draft = ref(''),
  error = ref('')
const loading = ref(false),
  earlierLoading = ref(false),
  saving = ref(false)
const pending = ref<{ requestId: string; content: string }>()
const messageList = ref<HTMLDivElement>()
let generation = 0,
  inFlight = false,
  queued = false
let polling: ReturnType<typeof setInterval> | undefined
function merge(result: SupportDetail) {
  const previous = detail.value
  const lastMessage = previous?.messages[previous.messages.length - 1]
  // 有重叠时保留已加载历史；断线期间新增超过一页则重新从最新页向前加载，避免漏掉中间消息。
  if (
    previous?.ticket.id === result.ticket.id &&
    lastMessage &&
    result.messages[0] &&
    lastMessage.id >= result.messages[0].id
  ) {
    if (previous.messages[0] && previous.messages[0].id < result.messages[0].id)
      result.hasMore = previous.hasMore
    result.messages = [
      ...new Map(
        [...previous.messages, ...result.messages].map((message) => [message.id, message]),
      ).values(),
    ].sort((a, b) => a.id - b.id)
  }
  detail.value = result
}
async function refresh(scroll = false) {
  if (!props.active || !props.ticketId || !user.logged) return
  if (inFlight) {
    queued = true
    return
  }
  const current = generation,
    id = props.ticketId
  const atBottom =
    !messageList.value ||
    messageList.value.scrollHeight - messageList.value.scrollTop - messageList.value.clientHeight <
      80
  inFlight = true
  loading.value = true
  try {
    const result = await loadSupportTicket(false, id)
    if (current !== generation || id !== props.ticketId) return
    merge(result)
    error.value = ''
    await nextTick()
    if ((scroll || atBottom) && messageList.value)
      messageList.value.scrollTop = messageList.value.scrollHeight
  } catch (cause) {
    if (current !== generation) return
    error.value = apiErrorMessage(cause, '人工对话加载失败，请重试')
    if (isAxiosError(cause) && [403, 404].includes(cause.response?.status || 0))
      detail.value = undefined
  } finally {
    if (current === generation) {
      inFlight = false
      loading.value = false
      if (queued) {
        queued = false
        void refresh()
      }
    }
  }
}
async function loadEarlier() {
  if (!detail.value?.hasMore || earlierLoading.value || inFlight) return
  const current = generation,
    id = props.ticketId,
    height = messageList.value?.scrollHeight || 0
  earlierLoading.value = true
  try {
    const result = await loadSupportTicket(false, id, detail.value.messages[0]?.id)
    if (current !== generation || !detail.value) return
    detail.value.messages = [
      ...new Map(
        [...result.messages, ...detail.value.messages].map((message) => [message.id, message]),
      ).values(),
    ].sort((a, b) => a.id - b.id)
    detail.value.hasMore = result.hasMore
    await nextTick()
    if (messageList.value) messageList.value.scrollTop += messageList.value.scrollHeight - height
  } catch (cause) {
    if (current === generation) error.value = apiErrorMessage(cause, '工单消息加载失败，请重试')
  } finally {
    if (current === generation) earlierLoading.value = false
  }
}
async function send() {
  if (
    saving.value ||
    !detail.value ||
    detail.value.ticket.status === 'RESOLVED' ||
    !draft.value.trim()
  )
    return
  const current = generation,
    id = props.ticketId
  pending.value ??= { requestId: crypto.randomUUID(), content: draft.value.trim() }
  saving.value = true
  error.value = ''
  try {
    await replySupportTicket(false, id, pending.value.requestId, pending.value.content)
    if (current !== generation) return
    pending.value = undefined
    draft.value = ''
    await refresh(true)
  } catch (cause) {
    if (current !== generation) return
    error.value = apiErrorMessage(cause, '回复失败，请重试')
    if (
      isAxiosError(cause) &&
      cause.response &&
      cause.response.status >= 400 &&
      cause.response.status < 500
    )
      pending.value = undefined
  } finally {
    if (current === generation) saving.value = false
  }
}
function handleKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault()
    void send()
  }
}
async function endConversation() {
  const current = generation,
    id = props.ticketId
  try {
    await ElMessageBox.confirm(t('确认结束本次人工对话？'), t('确认操作'), {
      confirmButtonText: t('确认'),
      cancelButtonText: t('取消'),
    })
  } catch {
    return
  }
  if (current !== generation || saving.value || pending.value) return
  saving.value = true
  try {
    await updateSupportTicket(false, id, 'resolve')
    if (current === generation) await refresh()
  } catch (cause) {
    if (current === generation) error.value = apiErrorMessage(cause, '工单更新失败，请刷新后重试')
  } finally {
    if (current === generation) saving.value = false
  }
}
function configurePolling() {
  clearInterval(polling)
  polling = undefined
  if (props.active && user.logged && !notifications.connected)
    polling = setInterval(() => {
      if (document.visibilityState !== 'hidden') void refresh()
    }, 5000)
}
watch(
  () => `${props.ticketId}:${user.user?.token || ''}`,
  () => {
    ++generation
    inFlight = false
    queued = false
    detail.value = undefined
    draft.value = ''
    pending.value = undefined
    loading.value = false
    saving.value = false
    earlierLoading.value = false
    error.value = ''
    configurePolling()
    void refresh(true)
  },
  { immediate: true },
)
watch(
  () => props.active,
  (active) => {
    configurePolling()
    if (active) void refresh(true)
  },
)
watch(
  () => notifications.connected,
  (connected) => {
    configurePolling()
    if (connected && props.active) void refresh()
  },
)
watch(
  () => notifications.supportRevision,
  () => {
    if (notifications.latestSupportTicketId === props.ticketId) void refresh()
  },
)
function onFocus() {
  if (props.active) void refresh()
}
window.addEventListener('focus', onFocus)
onBeforeUnmount(() => {
  ++generation
  clearInterval(polling)
  window.removeEventListener('focus', onFocus)
})
</script>

<style scoped lang="scss">
@use '../../styles/shopChatComposer' as chat-composer;

.human-conversation {
  --el-text-color-primary: #573f23;
  --el-text-color-secondary: #806348;
  --el-text-color-placeholder: #967553;
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  background: #bedaff;
  color: var(--el-text-color-primary);

  button,
  textarea {
    font: inherit;
  }

  button {
    cursor: pointer;

    &:disabled {
      cursor: default;
      opacity: 0.5;
    }
  }
}
.human-status,
.human-topic,
.human-composer,
.human-footer {
  flex-shrink: 0;
}
.human-status {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0.65rem 1rem;
  color: var(--el-text-color-secondary);
  background: transparent;
  font-size: 0.8125rem;
  gap: 0.5rem;
}
.human-status-label {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  min-width: 0;
}
.human-connection-icon {
  flex-shrink: 0;
  font-size: 24px;
}
.human-connection-icon.is-waiting {
  color: #3f8d25;
}
.human-connection-icon.is-connected {
  color: #8d4fc4;
}
.human-status button,
.human-footer button,
.human-earlier {
  border: none;
  background: none;
  color: var(--el-color-primary);
  cursor: pointer;
}
.human-topic {
  display: flex;
  justify-content: space-between;
  gap: 0.75rem;
  padding: 0.65rem 1rem;
  font-size: 0.8125rem;
}
.human-topic strong {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.human-topic small {
  white-space: nowrap;
  color: var(--el-text-color-secondary);
}
.human-error {
  color: var(--el-color-danger);
  padding: 0 1rem;
  font-size: 0.8125rem;
}
.human-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 0.85rem;
  padding: 1rem;
}
.human-message {
  max-width: 90%;
  align-self: flex-start;
}
.human-message.customer {
  align-self: flex-end;
}
.human-message-label {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.human-message p {
  margin: 0.35rem 0 0;
  padding: 0.65rem 0.85rem;
  background: #fff4e4;
  border-radius: 10px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.human-message.customer p {
  background: #e8fffb;
}
.human-composer {
  @include chat-composer.composer;
}
.human-input-box {
  @include chat-composer.input-box;
}
.human-composer p {
  font-size: 0.75rem;
  color: var(--el-text-color-secondary);
}
.human-composer-actions {
  @include chat-composer.footer;
}
.human-send {
  @include chat-composer.send-button;
}
.human-send .is-spinning {
  animation: human-send-spin 1s linear infinite;
}
@keyframes human-send-spin {
  to {
    transform: rotate(360deg);
  }
}
@media (prefers-reduced-motion: reduce) {
  .human-send .is-spinning {
    animation: none;
  }
}
.human-footer {
  display: flex;
  justify-content: space-between;
  gap: 0.5rem;
  padding: 0 1rem 0.8rem;
  font-size: 0.8125rem;
}
.human-footer button {
  min-height: 36px;
  padding: 0.5rem 1rem;
  font: inherit;
  font-weight: 500;
}
.human-footer .human-return {
  background: #ddbef6;
  color: #573468;
  border-radius: 0 20px 20px 0;
}
.human-footer .human-end,
.human-footer .human-new {
  background: #bedaff;
  color: #254466;
  border: 1px solid rgb(37 68 102 / 24%);
  border-radius: 20px 0 0 20px;
}
.human-footer .human-end {
  background: #6aa1ff;
  color: #153259;
}
.human-footer button:hover:not(:disabled) {
  box-shadow: inset 0 0 0 1px rgb(62 49 38 / 16%);
}
.human-footer button:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
