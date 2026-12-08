<template>
  <div
    v-show="enabled"
    id="customer-chat"
    class="customer-chat"
    :class="{ 'is-left': windowOnLeft }"
  >
    <section
      v-show="open"
      id="customer-chat-panel"
      class="chat-panel"
      :class="{ 'has-history': user.logged && !humanMode, 'is-human': humanMode }"
      role="dialog"
      aria-labelledby="customer-chat-title"
      @keydown.esc.stop.prevent="closeChat"
    >
      <button
        v-if="user.logged && !humanMode && historyOpen"
        type="button"
        class="chat-history-backdrop"
        :aria-label="t('收起历史会话')"
        @click="historyOpen = false"
      ></button>
      <aside
        v-if="user.logged && !humanMode"
        id="chat-conversation-sidebar"
        class="chat-sidebar"
        :class="{ 'is-open': historyOpen }"
        :aria-label="t('历史会话')"
      >
        <div class="chat-sidebar-heading">
          <h3>{{ t('历史会话') }}</h3>
          <button
            type="button"
            class="chat-icon-button chat-history-toggle"
            :aria-label="t('收起历史会话')"
            @click="historyOpen = false"
          >
            <AppIcon name="x" aria-hidden="true" />
          </button>
        </div>
        <button
          type="button"
          class="chat-new-conversation"
          :class="{ 'is-active': !conversationId }"
          :disabled="deleting"
          @click="newChat"
        >
          <AppIcon name="plus" aria-hidden="true" /> {{ t('新对话') }}
        </button>
        <nav class="chat-conversation-list" :aria-label="t('历史会话')">
          <p v-if="!conversations.length && !restoring" class="chat-history-empty">
            {{ t('暂无历史会话') }}
          </p>
          <ul>
            <li
              v-for="conversation in conversations"
              :key="conversation.id"
              class="chat-conversation-row"
            >
              <button
                type="button"
                class="chat-conversation"
                :class="{ 'is-active': conversationId === conversation.id }"
                :aria-current="conversationId === conversation.id ? 'true' : undefined"
                :title="conversation.title"
                :disabled="deleting"
                @click="chooseConversation(conversation.id)"
              >
                <AppIcon name="chat-text" aria-hidden="true" />
                <span>{{ conversation.title }}</span>
              </button>
              <button
                type="button"
                class="chat-icon-button chat-delete-conversation"
                :aria-label="t('删除会话：{title}', { title: conversation.title })"
                :title="t('删除会话')"
                :disabled="restoring || sending || deleting"
                @click="removeConversation(conversation.id)"
              >
                <AppIcon name="minus" aria-hidden="true" />
              </button>
            </li>
          </ul>
          <button
            v-if="moreConversations"
            type="button"
            class="chat-history-more"
            :disabled="deleting"
            @click="loadMoreConversations"
          >
            {{ t('更多会话') }}
          </button>
        </nav>
      </aside>

      <div class="chat-main">
        <header class="chat-header">
          <button
            v-if="user.logged && !humanMode"
            type="button"
            class="chat-icon-button chat-history-toggle"
            :aria-label="t('历史会话')"
            :title="t('历史会话')"
            :aria-expanded="historyOpen"
            aria-controls="chat-conversation-sidebar"
            @click="historyOpen = !historyOpen"
          >
            <AppIcon name="sidebar-simple" aria-hidden="true" />
          </button>
          <span class="chat-header-avatar">
            <AppIcon
              :name="humanMode ? 'headset' : 'robot'"
              weight="duotone"
              :class="humanMode ? 'icon-tone-info' : 'icon-tone-ai'"
              aria-hidden="true"
            />
          </span>
          <div class="chat-heading">
            <h2 id="customer-chat-title">{{ t(humanMode ? '人工客服' : '智能客服') }}</h2>
            <p>{{ t(humanMode ? '在这里与人工客服交流' : '聊聊你的想法，我随时在这里') }}</p>
          </div>
          <button
            v-if="!humanMode"
            type="button"
            class="chat-icon-button chat-contact-human"
            :aria-label="t('联系人工客服')"
            :title="t('联系人工客服')"
            @click="contactHuman()"
          >
            <AppIcon name="hand-waving" aria-hidden="true" />
          </button>
          <button
            v-if="!user.logged"
            type="button"
            class="chat-icon-button chat-clear-conversation"
            :aria-label="t('清空对话')"
            :title="t('清空对话')"
            :disabled="messages.length === 0"
            @click="newChat"
          >
            <AppIcon name="trash" aria-hidden="true" />
          </button>
          <button
            type="button"
            class="chat-icon-button chat-move-window"
            :aria-label="t(windowOnLeft ? '窗口右移' : '窗口左移')"
            :title="t(windowOnLeft ? '窗口右移' : '窗口左移')"
            @click="windowOnLeft = !windowOnLeft"
          >
            <AppIcon :name="windowOnLeft ? 'arrow-right' : 'arrow-left'" aria-hidden="true" />
          </button>
          <button
            type="button"
            class="chat-icon-button chat-minimize-window"
            :aria-label="t(humanMode ? '收起人工客服' : '收起智能客服')"
            :title="t(humanMode ? '收起人工客服' : '收起智能客服')"
            @click="closeChat"
          >
            <AppIcon name="minus" aria-hidden="true" />
          </button>
        </header>

        <template v-if="!humanMode">
          <p v-if="memoryError" role="alert" class="chat-memory-notice">{{ t(memoryError) }}</p>
          <p v-else-if="restoring" role="status" class="chat-memory-notice">
            {{ t('正在恢复会话…') }}
          </p>
          <p v-else-if="remoteBusy && !sending" role="status" class="chat-memory-notice">
            {{ t('此会话正在回复，请等待或新建对话') }}
          </p>

          <div
            ref="messageList"
            class="chat-messages"
            role="log"
            :aria-label="t('聊天记录')"
            aria-live="polite"
            aria-relevant="additions text"
            :aria-busy="sending || restoring || remoteBusy"
          >
            <button
              v-if="moreMessages"
              type="button"
              class="chat-history-more"
              :disabled="restoring || sending || deleting"
              @click="loadEarlier"
            >
              {{ t('加载更早消息') }}
            </button>
            <div v-if="messages.length === 0" class="chat-welcome">
              <span class="chat-welcome-icon"
                ><AppIcon
                  name="chat-circle-dots"
                  weight="duotone"
                  class="icon-tone-ai"
                  aria-hidden="true"
              /></span>
              <h3>{{ t('你好，很高兴见到你') }}</h3>
              <p>{{ t('我可以帮你找商品、查库存和本人订单') }}</p>
              <div class="chat-suggestions">
                <button
                  v-for="prompt in prompts"
                  :key="prompt"
                  type="button"
                  @click="submitMessage(t(prompt))"
                >
                  {{ t(prompt) }} <AppIcon name="arrow-up-right" aria-hidden="true" />
                </button>
              </div>
            </div>

            <article
              v-for="message in messages"
              :key="message.id"
              class="chat-message"
              :class="`is-${message.role}`"
              :aria-label="t(message.role === 'user' ? '我' : '智能客服')"
            >
              <span v-if="message.role === 'assistant'" class="chat-message-avatar">
                <AppIcon name="robot" weight="duotone" class="icon-tone-ai" aria-hidden="true" />
              </span>
              <div class="chat-bubble" :class="{ 'is-error': message.state === 'failed' }">
                <div
                  v-if="message.role === 'assistant' && message.content"
                  class="chat-reply-text"
                  :class="{
                    'has-human-link': offersHumanSupport(message) && message.state !== 'failed',
                  }"
                >
                  <ChatMarkdown
                    :content="message.content"
                    :streaming="message.state === 'pending'"
                    :orders="message.orders"
                  />
                  <a
                    v-if="offersHumanSupport(message) && message.state !== 'failed'"
                    href="#human-support-request"
                    class="chat-human-link"
                    aria-haspopup="dialog"
                    @click.prevent="contactHuman()"
                    >{{ t('转人工客服') }}</a
                  >
                </div>
                <span
                  v-if="message.state === 'pending' && !message.content"
                  class="chat-pending"
                  role="status"
                >
                  <span class="chat-loading-dots" aria-hidden="true"><i></i><i></i><i></i></span>
                  {{ t(message.status || '正在回复…') }}
                </span>
                <template v-else-if="message.state === 'failed'">
                  <p role="alert">
                    {{ t(message.error) }}
                    <a
                      href="#human-support-request"
                      class="chat-human-link"
                      aria-haspopup="dialog"
                      @click.prevent="contactHuman()"
                      >{{ t('转人工客服') }}</a
                    >
                  </p>
                  <button
                    v-if="message.id === messages[messages.length - 1]?.id"
                    type="button"
                    class="chat-retry"
                    :disabled="sending || deleting"
                    @click="retryMessage(message)"
                  >
                    <AppIcon name="arrow-clockwise" aria-hidden="true" /> {{ t('重新发送') }}
                  </button>
                </template>
                <p v-else-if="message.state === 'stopped'" class="chat-stopped">
                  {{ t('已停止回复') }}
                  <button
                    v-if="message.id === messages[messages.length - 1]?.id"
                    type="button"
                    class="chat-retry"
                    :disabled="sending || restoring || remoteBusy || deleting"
                    @click="retryMessage(message)"
                  >
                    {{ t('重新生成') }}
                  </button>
                </p>
                <p v-else-if="message.role === 'user'">{{ message.content }}</p>
                <ChatResults
                  v-if="message.role === 'assistant'"
                  :products="message.products"
                  :shopping="message.shopping"
                  :orders="message.orders"
                  :content="message.content"
                  :knowledge="message.knowledge"
                  :refund-enabled="user.logged && message.refundableOnly === true"
                  :refundable-only="message.refundableOnly"
                  :submitted-refund-order-id="
                    confirmation?.status === 'SUBMITTED' ? confirmation.order_id : undefined
                  "
                  :disabled="sending || restoring || remoteBusy || deleting"
                  @refund="selectRefundOrder"
                  @refine="submitMessage"
                />
              </div>
            </article>
            <ChatRefundRequest
              v-if="refundOrder"
              :order="refundOrder"
              :disabled="sending || restoring || remoteBusy || deleting"
              @prepare="prepareRefundOrder"
              @cancel="refundOrder = null"
            />
            <ChatRefundConfirmation
              v-if="confirmation && !refundOrder"
              :confirmation="confirmation"
              :disabled="sending || restoring || remoteBusy || deleting"
              @respond="respondToRefund"
            />
          </div>

          <form class="chat-composer" @submit.prevent="submitMessage(draft)">
            <label class="chat-input-label" for="customer-chat-input">{{ t('输入消息') }}</label>
            <div class="chat-input-box">
              <textarea
                id="customer-chat-input"
                ref="messageInput"
                v-model="draft"
                :disabled="restoring || remoteBusy || deleting"
                rows="2"
                maxlength="4000"
                :placeholder="t('输入消息，和我聊聊吧…')"
                @keydown="handleInputKeydown"
              ></textarea>
              <button v-if="sending" type="button" class="chat-send" @click="stopReply">
                <AppIcon name="stop-circle" aria-hidden="true" /> {{ t('停止回复') }}
              </button>
              <button
                v-else
                type="submit"
                class="chat-send"
                :disabled="!draft.trim() || restoring || remoteBusy || deleting"
              >
                {{ t('发送') }} <AppIcon name="paper-plane-tilt" aria-hidden="true" />
              </button>
            </div>
            <div class="chat-composer-footer">
              <span>{{ t('Enter 发送，Shift + Enter 换行') }}</span>
            </div>
          </form>
        </template>
        <HumanSupportChat
          v-else-if="supportTicketId"
          :ticket-id="supportTicketId"
          :active="enabled && open"
          @return="returnToAi"
          @new="contactHuman(undefined, true)"
        />
      </div>
    </section>

    <SupportTicketRequest
      v-model="supportOpen"
      handoff
      :conversation-id="humanMode ? undefined : conversationId"
      :initial-content="supportQuestion"
      :initial-order-id="supportOrderId"
      @created="supportCreated"
    />
    <button
      v-show="!open"
      ref="launcher"
      type="button"
      class="chat-launcher"
      :aria-label="
        t(
          humanMode
            ? open
              ? '收起人工客服'
              : '打开人工客服'
            : open
              ? '收起智能客服'
              : '打开智能客服',
        )
      "
      :aria-expanded="open"
      aria-controls="customer-chat-panel"
      aria-haspopup="dialog"
      @click="toggleChat"
    >
      <AppIcon
        :name="open ? 'chat-circle-dots' : humanMode ? 'headset' : 'robot'"
        :weight="open ? 'fill' : 'duotone'"
        aria-hidden="true"
      />
      <span>{{ t(humanMode ? '人工客服' : '智能客服') }}</span>
    </button>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { t } from '@/i18n'
import { ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  chatErrorMessage,
  recentChatHistory,
  sendChat,
  type ChatMessage,
  type ChatProduct,
  type ChatOrder,
  type ChatKnowledge,
  type ChatSources,
  type ChatRefundAction,
  type ChatShoppingContext,
  type ChatRefundConfirmation as RefundConfirmation,
} from '@/utils/chat'
import {
  listConversations,
  loadConversation,
  deleteConversation,
  type Conversation,
  type ConversationTurn,
} from '@/utils/conversation'
import { apiErrorMessage } from '@/utils/apiError'
import ChatMarkdown from './ChatMarkdown.vue'
import ChatResults from './ChatResults.vue'
import ChatRefundConfirmation from './ChatRefundConfirmation.vue'
import ChatRefundRequest from './ChatRefundRequest.vue'
import SupportTicketRequest from './SupportTicketRequest.vue'
import HumanSupportChat from './HumanSupportChat.vue'
import { OPEN_HUMAN_SUPPORT } from '@/utils/support'
import type { SupportTicket } from '@/types/support'
import { refundReasonLabel } from '@/constants/refundReasons'
import type { RefundReason } from '@/types/api'

const props = withDefaults(defineProps<{ enabled?: boolean }>(), { enabled: true })

interface ChatEntry extends ChatMessage {
  id: number
  state: 'done' | 'pending' | 'failed' | 'stopped'
  error?: string
  status?: string
  products?: ChatProduct[]
  shopping?: ChatShoppingContext
  orders?: ChatOrder[]
  refundableOnly?: boolean
  knowledge?: ChatKnowledge[]
  requestId?: string
  actionResponse?: ChatRefundAction
  needsHuman?: boolean
}

function offersHumanSupport(message: ChatEntry) {
  return (
    message.role === 'assistant' &&
    (message.state === 'failed' ||
      (message.state === 'done' &&
        (message.needsHuman ||
          /(?:无法|不能|没法)(?:准确)?(?:回答|解答)|(?:请|建议).{0,20}(?:联系|转接|转).{0,8}人工客服|\b(?:cannot|can't|unable to)\s+answer\b/i.test(
            message.content,
          ))))
  )
}

const user = useUserStore()
const supportOpen = ref(false)
const supportQuestion = ref('')
const supportOrderId = ref<number>()
const humanMode = ref(false)
const supportTicketId = ref<string>()
function isHumanTransferRequest(content: string) {
  return /^(?:请|帮我|我要|我想|能否|可以)?\s*(?:转人工|找人工客服|联系人工客服|人工客服|转接人工|找真人客服)[！!。.?？\s]*$/.test(
    content.trim(),
  )
}
function contactHuman(question?: string, newConversation = false) {
  if (user.logged && supportTicketId.value && !newConversation) {
    enterHumanConversation(supportTicketId.value)
    return
  }
  const recent = messages.value.slice().reverse()
  const lastQuestion = recent.find(
    (message) => message.role === 'user' && !isHumanTransferRequest(message.content),
  )
  supportQuestion.value =
    (newConversation ? [question] : [question, draft.value, lastQuestion?.content])
      .find((value) => value?.trim() && !isHumanTransferRequest(value))
      ?.trim() || ''
  const lastAnswer = recent.find((message) => message.role === 'assistant')
  supportOrderId.value =
    !newConversation && supportQuestion.value === lastQuestion?.content.trim()
      ? refundOrder.value?.id ||
        confirmation.value?.order_id ||
        (lastAnswer?.orders?.length === 1 ? lastAnswer.orders[0]?.id : undefined)
      : undefined
  supportOpen.value = true
}
function supportCreated(ticket: SupportTicket) {
  supportOpen.value = false
  enterHumanConversation(ticket.id)
}
function humanStorageKey() {
  return `mall.chat.support.${user.user?.user.id ?? user.user?.user.username}`
}
function rememberHumanConversation() {
  if (!user.logged) return
  try {
    localStorage.setItem(
      humanStorageKey(),
      JSON.stringify({ ticketId: supportTicketId.value, humanMode: humanMode.value }),
    )
  } catch {
    /* 消息仍由服务器保存 */
  }
}
function enterHumanConversation(id: string) {
  if (!user.logged || !/^[0-9a-f-]{36}$/i.test(id)) return
  stopReply()
  historyOpen.value = false
  supportTicketId.value = id
  humanMode.value = true
  open.value = true
  rememberHumanConversation()
}
function returnToAi() {
  humanMode.value = false
  rememberHumanConversation()
  if (user.logged && !historyLoaded) void fetchHistory(true)
}
function onOpenHumanSupport(event: Event) {
  if (event instanceof CustomEvent && typeof event.detail?.ticketId === 'string')
    enterHumanConversation(event.detail.ticketId)
}
window.addEventListener(OPEN_HUMAN_SUPPORT, onOpenHumanSupport)
onBeforeUnmount(() => window.removeEventListener(OPEN_HUMAN_SUPPORT, onOpenHumanSupport))
const open = ref(false)
const windowOnLeft = ref(false)
const historyOpen = ref(false)
const draft = ref('')
const messages = ref<ChatEntry[]>([])
const confirmation = ref<RefundConfirmation | null>(null)
const refundOrder = ref<ChatOrder | null>(null)
const sending = ref(false)
const launcher = ref<HTMLButtonElement>()
const messageInput = ref<HTMLTextAreaElement>()
const messageList = ref<HTMLDivElement>()
const prompts = ['你能帮我做什么？', '给我一些送礼灵感']
let nextId = 0
let activeRequest: AbortController | undefined
const conversations = ref<Conversation[]>([])
const deleting = ref(false)
const conversationId = ref<string>()
const restoring = ref(false)
const remoteBusy = ref(false)
const memoryError = ref('')
const moreConversations = ref(false)
const moreMessages = ref(false)
let historyLoaded = false
let historyPage = 1
let beforeTurn: number | undefined
let selectionSequence = 0
let ownerSequence = 0
let listSequence = 0

function storageKey() {
  return `mall.chat.conversation.${user.user?.user.id ?? user.user?.user.username}`
}
function rememberConversation(value: string) {
  try {
    localStorage.setItem(storageKey(), value)
  } catch {
    /* 会话仍由服务器保存 */
  }
}
function rememberedConversation(): string | null {
  try {
    return localStorage.getItem(storageKey())
  } catch {
    return null
  }
}

function applySources(answer: ChatEntry, sources: ChatSources) {
  if (sources.kind === 'knowledge' && sources.knowledge?.length === 0) answer.needsHuman = true
  if (sources.shopping) answer.shopping = sources.shopping
  if (sources.orders && sources.kind === 'orders')
    answer.refundableOnly = sources.refundableOnly === true
  if (sources.knowledge) answer.knowledge = sources.knowledge
  if (sources.products)
    answer.products =
      sources.kind === 'product'
        ? [
            ...new Map(
              [...(answer.products || []), ...sources.products].map((item) => [item.id, item]),
            ).values(),
          ]
        : sources.products
  if (sources.orders)
    answer.orders =
      sources.kind === 'order'
        ? [
            ...new Map(
              [...(answer.orders || []), ...sources.orders].map((item) => [item.id, item]),
            ).values(),
          ]
        : sources.orders
}
function entries(turns: ConversationTurn[]): ChatEntry[] {
  return turns.flatMap((turn) => {
    const answer: ChatEntry = {
      id: ++nextId,
      role: 'assistant',
      content: turn.assistantContent,
      requestId: turn.requestId,
      actionResponse: turn.actionResponse,
      state:
        turn.status === 'COMPLETED'
          ? 'done'
          : turn.status === 'STOPPED'
            ? 'stopped'
            : turn.status === 'FAILED'
              ? 'failed'
              : 'pending',
      error: turn.errorMessage || undefined,
    }
    for (const source of turn.sources) applySources(answer, source)
    return [
      { id: ++nextId, role: 'user', content: turn.userContent, state: 'done' as const },
      answer,
    ]
  })
}
async function fetchHistory(restore = false, append = false, reloadLoadedPages = false) {
  if (!user.logged) return
  if (restore) restoring.value = true
  const owner = ownerSequence,
    sequence = ++listSequence,
    selection = selectionSequence
  try {
    const firstPage = append ? historyPage + 1 : 1
    const lastPage = reloadLoadedPages ? historyPage : firstPage
    let result = await listConversations(firstPage)
    if (owner !== ownerSequence || sequence !== listSequence) return
    const loaded = [...result.conversations]
    for (
      let page = firstPage + 1;
      page <= Math.min(lastPage, result.pagination.pageCount);
      page++
    ) {
      result = await listConversations(page)
      if (owner !== ownerSequence || sequence !== listSequence) return
      loaded.push(...result.conversations)
    }
    historyPage = result.pagination.currentPage
    conversations.value = append
      ? [...new Map([...conversations.value, ...loaded].map((c) => [c.id, c])).values()]
      : loaded
    moreConversations.value = result.pagination.currentPage < result.pagination.pageCount
    historyLoaded = true
    memoryError.value = ''
    if (restore && selection === selectionSequence) {
      const saved = rememberedConversation()
      if (saved === 'new') return
      const id = saved && /^[0-9a-f-]{36}$/i.test(saved) ? saved : conversations.value[0]?.id
      if (id) await selectConversation(id)
    }
  } catch (error) {
    if (owner === ownerSequence && sequence === listSequence)
      memoryError.value = apiErrorMessage(error, '加载会话失败，请重试')
  } finally {
    if (restore && owner === ownerSequence && selection === selectionSequence)
      restoring.value = false
  }
}
async function selectConversation(id: string) {
  if (deleting.value) return
  if (!id) {
    newChat()
    return
  }
  stopReply()
  const sequence = ++selectionSequence,
    owner = ownerSequence
  conversationId.value = id
  restoring.value = true
  remoteBusy.value = false
  messages.value = []
  confirmation.value = null
  refundOrder.value = null
  draft.value = ''
  rememberConversation(id)
  try {
    const result = await loadConversation(id)
    if (sequence !== selectionSequence || owner !== ownerSequence) return
    if (!conversations.value.some((c) => c.id === id)) conversations.value.push(result.conversation)
    messages.value = entries(result.turns)
    moreMessages.value = result.hasMore
    beforeTurn = result.turns[0]?.turnNumber
    remoteBusy.value = result.busy
    confirmation.value = result.confirmation || null
    memoryError.value = ''
    await scrollToLatest()
  } catch (error) {
    if (sequence === selectionSequence && owner === ownerSequence)
      memoryError.value = apiErrorMessage(error, '恢复会话失败，请重试')
  } finally {
    if (sequence === selectionSequence) restoring.value = false
  }
}
function chooseConversation(id: string) {
  if (deleting.value) return
  historyOpen.value = false
  if (id !== conversationId.value || memoryError.value) void selectConversation(id)
}
async function loadEarlier() {
  if (!conversationId.value || restoring.value || sending.value || deleting.value || !beforeTurn)
    return
  const id = conversationId.value,
    sequence = selectionSequence,
    owner = ownerSequence
  const height = messageList.value?.scrollHeight || 0
  restoring.value = true
  try {
    const result = await loadConversation(id, beforeTurn)
    if (id !== conversationId.value || sequence !== selectionSequence || owner !== ownerSequence)
      return
    messages.value = [...entries(result.turns), ...messages.value]
    moreMessages.value = result.hasMore
    beforeTurn = result.turns[0]?.turnNumber
    await nextTick()
    if (messageList.value) messageList.value.scrollTop += messageList.value.scrollHeight - height
  } catch (error) {
    if (owner === ownerSequence) memoryError.value = apiErrorMessage(error, '加载会话失败，请重试')
  } finally {
    if (sequence === selectionSequence) restoring.value = false
  }
}
function loadMoreConversations() {
  if (deleting.value) return
  void fetchHistory(false, true)
}
async function removeConversation(id: string) {
  if (!id || restoring.value || sending.value || deleting.value) return
  const owner = ownerSequence
  deleting.value = true
  try {
    try {
      await ElMessageBox.confirm(t('删除后此会话将不再用于后续聊天，确定删除吗？'), t('删除会话'), {
        confirmButtonText: t('删除'),
        cancelButtonText: t('取消'),
        type: 'warning',
      })
    } catch {
      return
    }
    if (owner !== ownerSequence) return
    ++listSequence
    await deleteConversation(id)
    if (owner !== ownerSequence) return
    conversations.value = conversations.value.filter((conversation) => conversation.id !== id)
    if (conversationId.value === id) {
      ++selectionSequence
      conversationId.value = undefined
      rememberConversation('new')
      resetChat()
    }
    await fetchHistory(false, false, true)
  } catch (error) {
    if (owner === ownerSequence) memoryError.value = apiErrorMessage(error, '删除会话失败，请重试')
  } finally {
    if (owner === ownerSequence) deleting.value = false
  }
}

async function scrollToLatest() {
  await nextTick()
  if (messageList.value) messageList.value.scrollTop = messageList.value.scrollHeight
}

async function toggleChat() {
  if (open.value) return closeChat()
  open.value = true
  if (!humanMode.value && user.logged && !historyLoaded) void fetchHistory(true)
  await nextTick()
  messageInput.value?.focus()
  await scrollToLatest()
}

async function closeChat() {
  open.value = false
  historyOpen.value = false
  await nextTick()
  launcher.value?.focus()
}

function stopReply() {
  activeRequest?.abort()
  activeRequest = undefined
  sending.value = false
  const pending = messages.value.find((message) => message.state === 'pending')
  if (pending) pending.state = 'stopped'
}

function resetChat() {
  stopReply()
  historyOpen.value = false
  messages.value = []
  confirmation.value = null
  refundOrder.value = null
  draft.value = ''
  remoteBusy.value = false
  restoring.value = false
  moreMessages.value = false
  if (open.value) void nextTick(() => messageInput.value?.focus())
}
function newChat() {
  if (deleting.value) return
  ++selectionSequence
  conversationId.value = undefined
  memoryError.value = ''
  if (user.logged) rememberConversation('new')
  resetChat()
}

function completedHistory(before: number): ChatMessage[] {
  const history: ChatMessage[] = []
  for (let index = 0; index + 1 < before; index += 2) {
    const question = messages.value[index]!
    const answer = messages.value[index + 1]!
    if (answer.state === 'done') {
      // 只携带结果的名称与入口，保证下一轮能识别“第二个”等指代；价格和状态仍须重查 Java。
      const references = [
        ...(answer.products || []).map(
          (item, position) => `商品${position + 1}：${item.name} /products/${item.id}`,
        ),
        ...(answer.orders || []).map(
          (item, position) => `订单${position + 1}：${item.orderNo} /orders/${item.id}`,
        ),
      ].join('\n')
      const suffix = references ? `\n\n已展示的查询结果（按序）：\n${references}` : ''
      const content =
        [...answer.content].slice(0, Math.max(0, 4000 - [...suffix].length)).join('') + suffix
      history.push({ role: 'user', content: question.content }, { role: 'assistant', content })
    }
  }
  return history
}

async function submitMessage(text: string, retry?: ChatEntry, action?: ChatRefundAction) {
  const content = text.trim()
  if (!retry && !action && isHumanTransferRequest(content)) {
    contactHuman(content)
    draft.value = ''
    return
  }
  if (
    !content ||
    sending.value ||
    restoring.value ||
    remoteBusy.value ||
    deleting.value ||
    [...content].length > 4000
  )
    return
  refundOrder.value = null
  const before = retry ? messages.value.length - 2 : messages.value.length
  const history = user.logged ? [] : recentChatHistory(completedHistory(before), content)
  const shoppingContext = user.logged
    ? undefined
    : messages.value
        .slice(0, before)
        .reverse()
        .find((message) => message.state === 'done' && message.shopping)?.shopping
  let answer: ChatEntry
  if (retry) {
    answer = retry
    answer.state = 'pending'
    answer.content = ''
    answer.status = undefined
    answer.products = []
    answer.shopping = undefined
    answer.orders = []
    answer.refundableOnly = false
    answer.knowledge = []
    answer.error = undefined
    answer.needsHuman = false
  } else {
    messages.value.push({ id: ++nextId, role: 'user', content, state: 'done' })
    messages.value.push({ id: ++nextId, role: 'assistant', content: '', state: 'pending' })
    answer = messages.value[messages.value.length - 1]!
    draft.value = ''
  }
  const requestId = user.logged ? retry?.requestId || crypto.randomUUID() : undefined
  answer.requestId = requestId
  answer.actionResponse = retry?.actionResponse || action
  const controller = new AbortController()
  activeRequest = controller
  sending.value = true
  await scrollToLatest()
  try {
    const reply = await sendChat(
      content,
      history,
      controller.signal,
      (delta) => {
        if (activeRequest !== controller || controller.signal.aborted) return
        answer.content += delta
        answer.status = undefined
        void scrollToLatest()
      },
      {
        token: user.user?.token,
        conversationId: user.logged ? conversationId.value : undefined,
        requestId,
        actionResponse: answer.actionResponse,
        shoppingContext,
        onMeta: (meta) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          conversationId.value = meta.conversation_id
          rememberConversation(meta.conversation_id)
          if (!conversations.value.some((c) => c.id === meta.conversation_id))
            conversations.value.unshift({
              id: meta.conversation_id,
              title: content.slice(0, 72),
              createdAt: '',
              updatedAt: '',
            })
        },
        onStatus: (status) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          answer.status = status
        },
        onReset: () => {
          if (activeRequest !== controller || controller.signal.aborted) return
          answer.content = ''
          void scrollToLatest()
        },
        onSources: (sources) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          applySources(answer, sources)
          void scrollToLatest()
        },
        onConfirmation: (value) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          if (value && value.conversation_id !== conversationId.value) return
          confirmation.value = value
          void scrollToLatest()
        },
      },
    )
    if (activeRequest !== controller) return
    answer.content = reply
    answer.state = 'done'
  } catch (error) {
    if (activeRequest !== controller) return
    answer.state = 'failed'
    answer.error = chatErrorMessage(error)
  } finally {
    if (activeRequest === controller) {
      activeRequest = undefined
      sending.value = false
      if (user.logged) void fetchHistory()
      await scrollToLatest()
    }
  }
}

function retryMessage(answer: ChatEntry) {
  const question = messages.value[messages.value.length - 2]
  if (question?.role === 'user') void submitMessage(question.content, answer)
}
function respondToRefund(decision: 'confirm' | 'cancel') {
  if (
    !confirmation.value ||
    confirmation.value.conversation_id !== conversationId.value ||
    !user.logged ||
    sending.value ||
    restoring.value ||
    remoteBusy.value
  )
    return
  void submitMessage(t(decision === 'confirm' ? '确认退款申请' : '取消退款申请'), undefined, {
    confirmation_id: confirmation.value.confirmation_id,
    decision,
  })
}
function selectRefundOrder(order: ChatOrder) {
  if (!user.logged || sending.value || restoring.value || remoteBusy.value || deleting.value) return
  if (
    order.status !== 'PAID' ||
    (order.refundRequestedAt && (!order.refundStatus || order.refundStatus === 'PENDING'))
  )
    return
  refundOrder.value = order
  void scrollToLatest()
}
function prepareRefundOrder(reason: RefundReason) {
  if (!refundOrder.value || sending.value || restoring.value || remoteBusy.value || deleting.value)
    return
  const order = refundOrder.value
  refundOrder.value = null
  void submitMessage(
    t('我要申请订单 {orderNo} 退款，理由：{reason}', {
      orderNo: order.orderNo,
      reason: t(refundReasonLabel(reason)),
    }),
  )
}

function handleInputKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault()
    void submitMessage(draft.value)
  }
}

watch(
  () => `${user.user?.user.id ?? user.user?.user.username ?? ''}:${user.user?.token ?? ''}`,
  () => {
    ++ownerSequence
    supportOpen.value = false
    humanMode.value = false
    supportTicketId.value = undefined
    if (user.logged) {
      try {
        const saved = JSON.parse(localStorage.getItem(humanStorageKey()) || 'null')
        if (typeof saved?.ticketId === 'string' && /^[0-9a-f-]{36}$/i.test(saved.ticketId)) {
          supportTicketId.value = saved.ticketId
          humanMode.value = saved.humanMode === true
        }
      } catch {
        /* 无有效人工对话时继续使用智能客服 */
      }
    }
    ++selectionSequence
    ++listSequence
    resetChat()
    deleting.value = false
    conversations.value = []
    conversationId.value = undefined
    historyLoaded = false
    memoryError.value = ''
    if (!humanMode.value && open.value && user.logged) void fetchHistory(true)
  },
  { immediate: true },
)
watch(
  () => props.enabled,
  (enabled) => {
    if (!enabled) {
      open.value = false
      historyOpen.value = false
      stopReply()
    }
  },
)
const poll = window.setInterval(() => {
  if (
    open.value &&
    remoteBusy.value &&
    conversationId.value &&
    !activeRequest &&
    !restoring.value &&
    !deleting.value
  )
    void selectConversation(conversationId.value)
}, 4000)
onBeforeUnmount(() => {
  window.clearInterval(poll)
  ++ownerSequence
  ++selectionSequence
  ++listSequence
  stopReply()
})
</script>

<style scoped lang="scss">
@use '../../styles/shopChatComposer' as chat-composer;

.chat-sidebar {
  display: flex;
  flex: 0 0 190px;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  padding: 14px 10px;
  box-sizing: border-box;
  border-right: 1px solid var(--el-border-color-light);
  background: #c396ed;
  font-size: 12px;
}
.chat-sidebar-heading {
  display: flex;
  align-items: center;

  h3 {
    flex: 1;
    margin: 0 0 0 6px;
    font-size: 13px;
    font-weight: 600;
  }
}
.chat-new-conversation,
.chat-conversation {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--el-text-color-regular);
  text-align: left;
  font-size: 12px;

  &:hover {
    background: var(--el-fill-color);
  }

  &.is-active {
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
  }

  i {
    flex-shrink: 0;
  }
}
.chat-new-conversation {
  flex-shrink: 0;
  margin: 12px 0;
  border: 1px solid var(--el-border-color-light);
}
.chat-conversation-row {
  display: flex;
  align-items: center;
  gap: 4px;
  border-radius: 8px;

  .chat-conversation {
    flex: 1;
    min-width: 0;
    width: auto;
  }
}
.chat-conversation-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;

  ul {
    display: flex;
    flex-direction: column;
    gap: 4px;
    margin: 0;
    padding: 0;
    list-style: none;
  }
}
.chat-conversation span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.chat-history-empty {
  margin: 14px 6px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.chat-icon-button.chat-delete-conversation {
  color: var(--el-text-color-secondary);

  &:hover:not(:disabled) {
    color: var(--el-color-danger);
    background: var(--el-color-danger-light-9);
  }
}
.chat-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}
.chat-history-toggle,
.chat-history-backdrop {
  display: none;
}
.chat-memory-notice {
  padding: 6px 12px;
  margin: 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.chat-history-more {
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: 12px;
  padding: 6px;
}
.customer-chat {
  --chat-edge-offset: 24px;

  position: fixed;
  right: max(var(--chat-edge-offset), env(safe-area-inset-right));
  bottom: max(24px, env(safe-area-inset-bottom));
  z-index: 1100;
  color: var(--el-text-color-primary);

  &.is-left {
    right: auto;
    left: max(var(--chat-edge-offset), env(safe-area-inset-left));

    .chat-panel {
      right: auto;
      left: 0;
    }
  }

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

    &:focus-visible {
      outline: 2px solid var(--el-color-primary);
      outline-offset: 3px;
    }
  }
}

.chat-launcher {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 3rem;
  padding: 0 10px;
  border: 1px solid #e1cbf6;
  border-radius: 28px;
  background: #c396ed;
  box-shadow: 0 6px 24px rgb(195 150 237 / 24%);
  color: white;
  font-weight: 600;

  i {
    font-size: 23px;
  }

  &:hover {
    background: #9c78be;
  }
}

.chat-panel {
  position: absolute;
  right: 0;
  bottom: 0;
  display: flex;
  width: 390px;
  max-width: calc(100vw - 32px);
  height: 550px;
  max-height: calc(100dvh - 120px);
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 18px;
  background: var(--el-bg-color);
  box-shadow: var(--el-box-shadow);

  &.has-history,
  &.is-human {
    width: 640px;
    height: 580px;
  }

  &.is-human {
    --el-text-color-primary: #573f23;
    --el-text-color-secondary: #806348;
    background: #bedaff;
    color: var(--el-text-color-primary);

    .chat-header {
      background: transparent;
    }
  }
}

.chat-header {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 10px;
  padding: 18px 16px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: var(--el-color-primary-light-9);
}

.chat-header-avatar,
.chat-welcome-icon,
.chat-message-avatar {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  background: var(--el-color-primary-light-8);
  color: var(--el-color-primary);
}

.chat-header-avatar {
  width: 40px;
  height: 40px;
  border-radius: 12px;
  font-size: 23px;
}

.chat-heading {
  flex: 1;
  min-width: 0;

  h2 {
    margin: 0 0 5px;
    font-size: 16px;
    font-weight: 600;
  }

  p {
    margin: 0;
    color: var(--el-text-color-secondary);
    font-size: 11px;
    line-height: 1.5;
  }
}

.chat-icon-button {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 28px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--el-text-color-secondary);

  &:hover:not(:disabled) {
    background: var(--el-color-primary-light-8);
    color: var(--el-color-primary);
  }
}

.chat-header .chat-icon-button {
  --chat-action-bg: #ddbef6;
  --chat-action-hover-bg: #cfabef;
  --chat-action-color: #603783;
  width: 32px;
  border-radius: 9px;
  background: var(--chat-action-bg);
  color: var(--chat-action-color);
  transition:
    background-color 0.18s ease,
    box-shadow 0.18s ease;

  &:hover:not(:disabled) {
    background: var(--chat-action-hover-bg);
    color: var(--chat-action-color);
    box-shadow: inset 0 0 0 1px rgb(0 0 0 / 8%);
  }

  &:focus-visible {
    outline: 2px solid var(--chat-action-color);
    outline-offset: 2px;
  }

  &.chat-contact-human {
    --chat-action-bg: #89e9e0;
    --chat-action-hover-bg: #70dcd2;
    --chat-action-color: #155d56;
  }

  &.chat-move-window {
    --chat-action-bg: #9fd4fd;
    --chat-action-hover-bg: #84c6fa;
    --chat-action-color: #205681;
  }

  &.chat-clear-conversation {
    --chat-action-bg: #faac7b;
    --chat-action-hover-bg: #f59a61;
    --chat-action-color: #85421a;
  }
}

.chat-icon-button.chat-history-toggle {
  display: none;
}

.chat-messages {
  flex: 1;
  min-height: 0;
  padding: 20px 16px;
  overflow: auto;
  overscroll-behavior: contain;
  background: var(--el-bg-color-page);
}

.chat-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 24px 12px 12px;
  text-align: center;

  h3 {
    margin: 18px 0 8px;
    font-size: 17px;
  }

  p {
    margin: 0;
    color: var(--el-text-color-secondary);
    font-size: 13px;
    line-height: 1.7;
  }
}

.chat-welcome-icon {
  width: 62px;
  height: 62px;
  border-radius: 20px;
  font-size: 30px;
}

.chat-suggestions {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
  margin-top: 24px;

  button {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 12px 14px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 10px;
    background: var(--el-bg-color);
    color: var(--el-text-color-regular);
    font-size: 13px;
    text-align: left;

    &:hover {
      border-color: var(--el-color-primary-light-5);
      color: var(--el-color-primary);
    }
  }
}

.chat-message {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 18px;

  &.is-user {
    justify-content: flex-end;

    .chat-bubble {
      border: 0;
      border-radius: 14px 4px 14px 14px;
      background: var(--el-color-primary);
      color: white;
    }
  }
}

.chat-message-avatar {
  width: 28px;
  height: 28px;
  border-radius: 9px;
  font-size: 16px;
}

.chat-bubble {
  max-width: 85%;
  min-width: 0;
  padding: 11px 13px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 4px 14px 14px 14px;
  background: var(--el-bg-color);
  font-size: 13px;
  line-height: 1.8;
  overflow-wrap: anywhere;

  > p {
    margin: 0;
    white-space: pre-wrap;
  }

  &.is-error {
    border-color: var(--el-color-danger-light-7);
  }
}

.chat-pending {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--el-text-color-secondary);
}

.chat-loading-dots {
  display: flex;
  gap: 3px;

  i {
    width: 4px;
    height: 4px;
    border-radius: 50%;
    background: var(--el-color-primary);
    animation: chat-pulse 1.2s infinite;

    &:nth-child(2) {
      animation-delay: 0.15s;
    }
    &:nth-child(3) {
      animation-delay: 0.3s;
    }
  }
}

.chat-retry {
  margin-top: 8px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
}
.chat-reply-text.has-human-link {
  :deep(.chat-markdown),
  :deep(.chat-markdown > p:last-child) {
    display: inline;
  }
}
.chat-human-link {
  margin-left: 6px;
  color: var(--el-color-primary);
  text-decoration: underline;
  font-weight: 500;
}

.chat-stopped {
  color: var(--el-text-color-secondary);
}

.chat-composer {
  @include chat-composer.composer;
}
.chat-input-box {
  @include chat-composer.input-box;
}

.chat-input-label {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

.chat-composer-footer {
  @include chat-composer.footer;
}

.chat-send {
  @include chat-composer.send-button;
}

@keyframes chat-pulse {
  50% {
    opacity: 0.3;
  }
}

@media (max-width: 480px) {
  .customer-chat {
    --chat-edge-offset: 16px;

    bottom: max(16px, env(safe-area-inset-bottom));
  }
}

@media (max-width: 640px) {
  .chat-sidebar {
    display: none;
    position: absolute;
    inset: 0 auto 0 0;
    z-index: 2;
    width: min(240px, 80%);
    box-shadow: 4px 0 16px rgb(0 0 0 / 12%);

    &.is-open {
      display: flex;
    }
  }

  .chat-icon-button.chat-history-toggle {
    display: grid;
  }

  .chat-history-backdrop {
    display: block;
    position: absolute;
    inset: 0;
    z-index: 1;
    border: 0;
    background: rgb(0 0 0 / 24%);
  }

  .chat-header {
    gap: 6px;
    padding: 14px 12px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .chat-loading-dots i {
    animation: none;
  }
}
</style>
