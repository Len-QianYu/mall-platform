<template>
  <div
    class="support-conversation"
    :class="{ 'admin-conversation': admin, 'customer-conversation': !admin }"
  >
    <ElAlert
      v-if="error"
      class="conversation-error"
      :title="t(error)"
      type="error"
      :closable="false"
      show-icon
    />
    <template v-if="detail">
      <div
        class="conversation-body"
        :class="{ 'has-history': admin && detail.context.length && historyOpen }"
      >
        <aside
          v-if="admin && detail.context.length"
          v-show="historyOpen"
          :id="`support-history-${detail.ticket.id}`"
          class="conversation-history"
          :aria-label="t('转接前消息记录')"
        >
          <div class="conversation-history-heading">
            <h4><AppIcon name="chat-text" aria-hidden="true" />{{ t('消息记录') }}</h4>
            <p>{{ t('转接前与智能客服的对话') }}</p>
          </div>
          <div class="context-content">
            <div v-for="(turn, index) in detail.context" :key="index" class="history-turn">
              <div class="history-message history-user">
                <span class="history-speaker">{{ t('用户') }}</span>
                <p>{{ turn.userContent }}</p>
              </div>
              <div class="history-message">
                <span class="history-speaker">{{ t('智能客服') }}</span>
                <p>{{ turn.assistantContent }}</p>
              </div>
            </div>
          </div>
        </aside>
        <div class="conversation-live">
          <header class="conversation-header">
            <div class="conversation-person">
              <ElAvatar
                class="conversation-avatar"
                shape="square"
                :size="40"
                :src="
                  assetUrl(
                    admin ? detail.ticket.requesterAvatarUrl : detail.ticket.assigneeAvatarUrl,
                  )
                "
                :alt="requesterName"
                >{{ requesterName.slice(0, 1) }}</ElAvatar
              >
              <div>
                <h3>{{ detail.ticket.subject }}</h3>
                <p>{{ requesterName }}</p>
              </div>
            </div>
            <div class="conversation-controls">
              <ElButton
                v-if="admin && detail.context.length"
                class="conversation-history-toggle"
                size="small"
                :aria-label="t(historyOpen ? '收起消息记录' : '展开消息记录')"
                :title="t(historyOpen ? '收起消息记录' : '展开消息记录')"
                :aria-expanded="historyOpen"
                :aria-controls="`support-history-${detail.ticket.id}`"
                @click="historyOpen = !historyOpen"
              >
                <span class="history-toggle-glyph" aria-hidden="true">{{
                  historyOpen ? '》' : '《'
                }}</span>
              </ElButton>
              <ElTag :type="statusType" size="small" effect="light">{{
                t(supportStatusLabel[detail.ticket.status])
              }}</ElTag>
              <ElButton v-if="!admin" size="small" @click="emit('open')">{{
                t('在客服窗口交流')
              }}</ElButton>
              <ElButton
                v-if="admin && detail.ticket.status !== 'RESOLVED' && !canReply"
                type="primary"
                size="small"
                :loading="saving"
                @click="emit('claim')"
                >{{ t('接单') }}</ElButton
              >
              <ElButton
                v-else-if="canReply && detail.ticket.status !== 'RESOLVED'"
                class="conversation-resolve"
                size="small"
                :disabled="saving || pending"
                :aria-label="t('标记为已解决')"
                :title="t('标记为已解决')"
                @click="emit('resolve')"
              >
                <AppIcon v-if="admin" name="check-circle" weight="duotone" aria-hidden="true" />
                <template v-else>{{ t('标记为已解决') }}</template>
              </ElButton>
            </div>
          </header>

          <div class="conversation-meta">
            <span class="conversation-ticket" :title="detail.ticket.id"
              >{{ t('工单号') }}：{{ detail.ticket.id }}</span
            >
            <span v-if="detail.ticket.assigneeName"
              >{{ t('接单客服') }}：{{ detail.ticket.assigneeName }}</span
            >
            <ElButton
              v-if="admin && detail.ticket.orderId"
              link
              type="primary"
              @click="openAdminOrder(detail.ticket.orderId)"
              ><AppIcon name="receipt" aria-hidden="true" />{{ t('关联订单') }}：{{
                detail.ticket.orderNo
              }}</ElButton
            >
            <RouterLink
              v-else-if="detail.ticket.orderId"
              :to="{ name: 'order_detail', params: { id: detail.ticket.orderId } }"
              ><AppIcon name="receipt" aria-hidden="true" />{{ t('关联订单') }}：{{
                detail.ticket.orderNo
              }}</RouterLink
            >
          </div>

          <details v-if="!admin && detail.context.length" class="conversation-context">
            <summary>
              <AppIcon name="chat-text" aria-hidden="true" />{{ t('用户附上的最近对话') }}
            </summary>
            <div class="context-content">
              <div v-for="(turn, index) in detail.context" :key="index">
                <p>
                  <b>{{ t('用户') }}：</b>{{ turn.userContent }}
                </p>
                <p>
                  <b>{{ t('智能客服') }}：</b>{{ turn.assistantContent }}
                </p>
              </div>
            </div>
          </details>

          <div
            ref="messageList"
            class="support-messages conversation-messages"
            role="log"
            aria-live="polite"
            :aria-label="t('工单消息')"
          >
            <ElButton
              v-if="detail.hasMore"
              class="earlier-messages"
              text
              size="small"
              :loading="earlierLoading"
              @click="emit('earlier')"
              >{{ t('加载更早消息') }}</ElButton
            >
            <article
              v-for="message in detail.messages"
              :key="message.id"
              class="conversation-message"
              :class="{
                staff: message.senderType === 'STAFF',
                outgoing: admin ? message.senderType === 'STAFF' : message.senderType === 'USER',
              }"
            >
              <ElAvatar
                class="message-avatar"
                shape="square"
                :src="assetUrl(message.senderAvatarUrl)"
                :alt="message.senderName"
                >{{ message.senderName.slice(0, 1) }}</ElAvatar
              >
              <div class="message-content">
                <div class="message-label">
                  <strong
                    >{{ t(message.senderType === 'STAFF' ? '人工客服' : '用户') }} ·
                    {{ message.senderName }}</strong
                  >
                </div>
                <p class="message-bubble">{{ message.content }}</p>
                <time :datetime="message.createdAt">{{ formatDateTime(message.createdAt) }}</time>
              </div>
            </article>
          </div>

          <form
            v-if="canReply && detail.ticket.status !== 'RESOLVED'"
            class="support-reply conversation-composer"
            @submit.prevent="send"
          >
            <label class="composer-label" for="support-reply">{{
              t(admin ? '回复用户' : '发送消息')
            }}</label>
            <ElInput
              id="support-reply"
              v-model="draft"
              type="textarea"
              :autosize="admin ? { minRows: 2, maxRows: 3 } : { minRows: 3, maxRows: 5 }"
              maxlength="4000"
              show-word-limit
              :disabled="saving || pending"
              :placeholder="t(admin ? '输入消息，回复用户…' : '输入消息，与人工客服交流…')"
              resize="none"
              @keydown="handleKeydown"
            />
            <p v-if="pending && !saving" class="pending-reply">
              {{ t('回复结果暂未确认，重试会沿用原请求号。') }}
            </p>
            <div class="composer-footer">
              <span>{{ t('Enter 发送，Shift + Enter 换行') }}</span>
              <ElButton
                native-type="submit"
                type="primary"
                size="small"
                :loading="saving"
                :disabled="!draft.trim()"
                ><AppIcon name="paper-plane-tilt" aria-hidden="true" />{{ t('发送') }}</ElButton
              >
            </div>
          </form>
          <div
            v-else
            class="conversation-footer"
            :class="{
              'is-resolved': detail.ticket.status === 'RESOLVED',
              'is-waiting': detail.ticket.status === 'WAITING',
            }"
            role="status"
          >
            <AppIcon
              :name="detail.ticket.status === 'RESOLVED' ? 'check-circle' : 'headset'"
              weight="duotone"
              aria-hidden="true"
            />
            {{
              t(
                detail.ticket.status === 'RESOLVED'
                  ? '该工单已解决'
                  : detail.ticket.status === 'WAITING'
                    ? '接单后即可回复用户'
                    : '该工单已由其他管理员接单',
              )
            }}
          </div>
        </div>
      </div>
    </template>
    <div v-else-if="loading" class="conversation-loading"><ElSkeleton :rows="6" animated /></div>
    <div v-else-if="error" class="conversation-retry">
      <ElButton size="small" @click="emit('retry')">{{ t('重试') }}</ElButton>
    </div>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed, nextTick, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { ElAlert, ElAvatar, ElButton, ElInput, ElSkeleton, ElTag } from 'element-plus'
import { t } from '@/i18n'
import { assetUrl, formatDateTime } from '@/utils/format'
import { openAdminOrder } from '@/utils/adminOrderPreview'
import { supportStatusLabel, type SupportDetail } from '@/types/support'

const props = withDefaults(
  defineProps<{
    admin?: boolean
    detail?: SupportDetail
    loading: boolean
    error: string
    saving: boolean
    pending: boolean
    canReply: boolean
    earlierLoading: boolean
  }>(),
  { admin: false },
)
const draft = defineModel<string>({ required: true })
const emit = defineEmits<{ reply: []; claim: []; resolve: []; earlier: []; retry: []; open: [] }>()
const requesterName = computed(
  () =>
    (!props.admin
      ? props.detail?.ticket.assigneeName || t('人工客服')
      : props.detail?.ticket.requesterUsername) ||
    props.detail?.messages.find((message) => message.senderType === 'USER')?.senderName ||
    t('用户'),
)
const statusType = computed(() =>
  props.detail?.ticket.status === 'RESOLVED'
    ? 'success'
    : props.detail?.ticket.status === 'WAITING'
      ? 'warning'
      : 'primary',
)
const messageList = ref<HTMLDivElement>()
const historyOpen = ref(true)

watch(
  () => props.detail?.ticket.id,
  (current, previous) => {
    if (current && current !== previous) historyOpen.value = true
  },
)

function send() {
  if (
    !props.saving &&
    props.canReply &&
    props.detail?.ticket.status !== 'RESOLVED' &&
    draft.value.trim()
  )
    emit('reply')
}
function handleKeydown(event: Event | KeyboardEvent) {
  if (!(event instanceof KeyboardEvent)) return
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault()
    send()
  }
}

watch(
  () =>
    [
      props.detail?.ticket.id,
      props.detail?.messages[0]?.id,
      props.detail?.messages[(props.detail?.messages.length ?? 0) - 1]?.id,
    ] as const,
  async (current, previous) => {
    const [ticketId, firstId, lastId] = current
    const [previousTicket, previousFirst, previousLast] = previous ?? []
    if (
      !ticketId ||
      (ticketId === previousTicket && firstId === previousFirst && lastId === previousLast)
    )
      return
    const list = messageList.value
    const previousHeight = list?.scrollHeight ?? 0
    const previousTop = list?.scrollTop ?? 0
    const atBottom = !list || list.scrollHeight - list.scrollTop - list.clientHeight < 64
    await nextTick()
    if (!messageList.value || ticketId !== props.detail?.ticket.id) return
    if (ticketId !== previousTicket || (lastId !== previousLast && atBottom))
      messageList.value.scrollTop = messageList.value.scrollHeight
    else if (firstId !== previousFirst && lastId === previousLast)
      messageList.value.scrollTop = previousTop + messageList.value.scrollHeight - previousHeight
  },
  { immediate: true },
)
</script>

<style scoped>
.support-conversation {
  display: flex;
  flex-direction: column;
  height: clamp(540px, calc(100dvh - 245px), 820px);
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 14px;
  background: var(--admin-panel-bg, var(--el-bg-color));
  container: support-conversation / inline-size;
}
.support-conversation.admin-conversation {
  height: 100%;
  min-height: 0;
  max-height: none;
  background: #b7f4ec;
}
.admin-conversation .conversation-header,
.admin-conversation .conversation-meta,
.admin-conversation .conversation-history,
.admin-conversation .conversation-composer {
  --el-text-color-primary: #5f421e;
  --el-text-color-regular: #6f4b27;
  --el-text-color-secondary: #76502a;
  --el-text-color-placeholder: #8a633a;
}
.admin-conversation .conversation-header,
.admin-conversation .conversation-meta {
  --el-text-color-primary: #254d47;
  --el-text-color-regular: #365f58;
  --el-text-color-secondary: #476d66;

  background: #b7f4ec;
}
.admin-conversation .conversation-header {
  padding: 0.875rem 1rem;
}
.admin-conversation .conversation-meta {
  padding: 0 1rem 0.75rem;
  border-bottom-color: #93d7ce;
}
.admin-conversation .conversation-history {
  background: #9fd4fd;
}
.admin-conversation .conversation-live .message-label,
.admin-conversation .conversation-live .message-content time,
.admin-conversation .conversation-live .conversation-footer {
  color: #76502a;
}
.admin-conversation .conversation-footer.is-resolved {
  border-top-color: #62ba6d;
  background: #7be188;
  color: #21492b;
}
.admin-conversation .conversation-footer.is-waiting {
  border-top-color: #c5a2e0;
  background: #ddbef6;
  color: #4d3863;
}
.admin-conversation .conversation-messages {
  min-height: 0;
  gap: 1rem;
  padding: 1rem;
}
.admin-conversation .conversation-composer {
  margin: 0.25rem 1rem 0.875rem;
  padding: 0.75rem 0.875rem 0.5rem;
  background: transparent;
}
.conversation-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  flex-shrink: 0;
  gap: 0.75rem;
  padding: 1.125rem 1.25rem;
}
.conversation-person {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  min-width: 0;
  flex: 1;
}
.conversation-person h3 {
  margin: 0;
  font-size: 1rem;
  font-weight: 600;
  color: var(--el-text-color-primary);
  overflow-wrap: anywhere;
}
.conversation-person p {
  margin: 0.25rem 0 0;
  font-size: 0.8125rem;
  color: var(--el-text-color-secondary);
}
.conversation-avatar,
.message-avatar {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  border-radius: 10px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.conversation-avatar {
  width: 40px;
  height: 40px;
  font-size: 1.25rem;
}
.conversation-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.625rem;
}
.conversation-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  flex-shrink: 0;
  gap: 0.35rem 1rem;
  padding: 0 1.25rem 0.875rem;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 0.75rem;
  color: var(--el-text-color-secondary);
}
.conversation-ticket {
  overflow-wrap: anywhere;
}
.conversation-meta a {
  color: var(--el-color-primary);
  text-decoration: none;
}
.conversation-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
}
.conversation-body.has-history {
  grid-template-columns: clamp(220px, 32%, 340px) minmax(0, 1fr);
}
.conversation-live {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}
.conversation-history {
  display: flex;
  flex-direction: column;
  height: 100%;
  box-sizing: border-box;
  min-width: 0;
  min-height: 0;
  border-right: 1px solid var(--el-border-color-light);
}
.conversation-history-heading {
  flex-shrink: 0;
  padding: 0.875rem 1rem;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.conversation-history-heading h4 {
  display: flex;
  align-items: center;
  gap: 0.375rem;
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 0.8125rem;
}
.conversation-history-heading p {
  margin: 0.375rem 0 0;
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.conversation-history .context-content {
  flex: 1;
  min-height: 0;
  max-height: none;
  margin: 0;
  padding: 0.875rem;
  border-radius: 0;
  background: transparent;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}
.history-turn {
  display: grid;
  gap: 0.75rem;
  margin-bottom: 1rem;
}
.history-message {
  min-width: 0;
}
.history-speaker {
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.history-message p {
  margin: 0.375rem 0 0;
  padding: 0.625rem 0.75rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: #ddbef6;
  color: #422954;
  font-size: 0.8125rem;
  line-height: 1.65;
}
.history-user p {
  background: #dcf190;
  color: #374316;
}
.admin-conversation .conversation-history-toggle,
.admin-conversation .conversation-resolve {
  width: 32px;
  height: 32px;
  padding: 0;
  border-radius: 8px;
}
.admin-conversation .conversation-history-toggle {
  background: #9fd4fd;
  border-color: #9fd4fd;
  color: #234762;
}
.history-toggle-glyph {
  font-size: 20px;
  font-weight: 600;
  line-height: 1;
}
.admin-conversation .conversation-resolve {
  background: #9fdb1d;
  border-color: #9fdb1d;
  color: #603416;
  font-size: 20px;
}
.admin-conversation .conversation-history-toggle:hover,
.admin-conversation .conversation-resolve:hover:not(:disabled) {
  box-shadow: inset 0 0 0 1px rgb(23 54 83 / 24%);
}
.admin-conversation .conversation-resolve:disabled {
  opacity: 0.55;
}
.conversation-meta i,
.conversation-context i {
  margin-right: 0.4rem;
}
.conversation-context {
  margin: 0.75rem 1.25rem 0;
  flex-shrink: 0;
  font-size: 0.8125rem;
}
.conversation-context summary {
  width: fit-content;
  color: var(--el-color-primary);
  cursor: pointer;
}
.context-content {
  max-height: 180px;
  overflow-y: auto;
  margin-top: 0.625rem;
  padding: 0.75rem 1rem;
  border-radius: 8px;
  background: var(--el-fill-color-blank);
}
.context-content p {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  margin: 0 0 0.5rem;
}
.conversation-messages {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  flex: 1;
  min-height: 120px;
  overflow-y: auto;
  overscroll-behavior: contain;
  gap: 1.25rem;
  padding: 1.25rem;
  scrollbar-gutter: stable;
}
.earlier-messages {
  align-self: center;
  flex-shrink: 0;
}
.conversation-message {
  display: flex;
  align-items: flex-start;
  max-width: 84%;
  min-width: 0;
  gap: 0.625rem;
}
.message-avatar {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  color: var(--el-text-color-secondary);
  background: var(--el-fill-color-blank);
}
.message-content {
  min-width: 0;
}
.message-label {
  margin-bottom: 0.35rem;
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.message-label strong {
  font-weight: 400;
  overflow-wrap: anywhere;
}
.message-bubble {
  margin: 0;
  padding: 0.75rem 1rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 3px 12px 12px 12px;
  background: var(--el-fill-color-blank);
  color: var(--el-text-color-primary);
  font-size: 0.875rem;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.message-content time {
  display: block;
  margin-top: 0.35rem;
  color: var(--el-text-color-placeholder);
  font-size: 0.6875rem;
}
.conversation-message.outgoing {
  align-self: flex-end;
  flex-direction: row-reverse;
}
.outgoing .message-avatar {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.outgoing .message-label,
.outgoing time {
  text-align: right;
}
.outgoing .message-bubble {
  border-color: var(--el-color-primary-light-8);
  border-radius: 12px 3px 12px 12px;
  background: var(--el-color-primary-light-9);
}
.conversation-composer {
  flex-shrink: 0;
  margin: 0.25rem 1.25rem 1.125rem;
  padding: 0.875rem 1rem 0.625rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  background: var(--el-fill-color-blank);
  transition: border-color 0.15s;
}
.conversation-composer:focus-within {
  border-color: var(--el-color-primary);
}
.composer-label {
  display: block;
  margin-bottom: 0.5rem;
  color: var(--el-text-color-regular);
  font-size: 0.8125rem;
  font-weight: 500;
}
.conversation-composer :deep(.el-textarea__inner) {
  padding: 0 0 1rem;
  box-shadow: none;
  background: transparent;
  font-size: 0.875rem;
}
.conversation-composer :deep(.el-input__count) {
  bottom: 0;
  right: 0;
  background: transparent;
  font-size: 0.6875rem;
}
.composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.5rem;
  margin-top: 0.5rem;
}
.composer-footer span,
.pending-reply {
  color: var(--el-text-color-secondary);
  font-size: 0.6875rem;
}
.composer-footer i {
  margin-right: 0.4rem;
}
.conversation-footer {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0.5rem;
  padding: 1rem;
  border-top: 1px solid var(--el-border-color-lighter);
  font-size: 0.8125rem;
  color: var(--el-text-color-secondary);
}
.conversation-error {
  flex-shrink: 0;
  border-radius: 0;
}
.conversation-loading,
.conversation-retry {
  padding: 1.5rem;
}
@container support-conversation (max-width: 680px) {
  .conversation-body.has-history {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: minmax(0, 0.45fr) minmax(0, 1fr);
  }
  .conversation-history {
    border-right: 0;
    border-bottom: 1px solid var(--el-border-color-light);
  }
  .conversation-history-heading {
    padding: 0.625rem 0.875rem;
  }
}
@media (max-width: 600px) {
  .conversation-person {
    flex-basis: 100%;
  }
  .conversation-controls {
    width: 100%;
    justify-content: flex-end;
  }
  .support-conversation {
    height: 640px;
    max-height: 90dvh;
  }
  .conversation-header,
  .conversation-messages {
    padding: 1rem;
  }
  .conversation-meta {
    padding: 0 1rem 0.75rem;
  }
  .conversation-message {
    max-width: 94%;
  }
  .message-avatar {
    width: 26px;
    height: 26px;
  }
  .conversation-composer {
    margin: 0.25rem 0.75rem 0.75rem;
    padding: 0.75rem;
  }
}
</style>
