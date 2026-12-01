<template>
  <div v-show="enabled" id="customer-chat" class="customer-chat">
    <section
      v-show="open"
      id="customer-chat-panel"
      class="chat-panel"
      role="dialog"
      aria-labelledby="customer-chat-title"
      @keydown.esc.stop.prevent="closeChat"
    >
      <header class="chat-header">
        <span class="chat-header-avatar"><i class="bi bi-headset" aria-hidden="true"></i></span>
        <div class="chat-heading">
          <h2 id="customer-chat-title">{{ t('智能客服') }}</h2>
          <p>{{ t('聊聊你的想法，我随时在这里') }}</p>
        </div>
        <button
          type="button"
          class="chat-icon-button"
          :aria-label="t('清空对话')"
          :title="t('清空对话')"
          :disabled="messages.length === 0"
          @click="clearChat"
        >
          <i class="bi bi-trash3" aria-hidden="true"></i>
        </button>
        <button
          type="button"
          class="chat-icon-button"
          :aria-label="t('收起智能客服')"
          :title="t('收起智能客服')"
          @click="closeChat"
        >
          <i class="bi bi-dash-lg" aria-hidden="true"></i>
        </button>
      </header>

      <div
        ref="messageList"
        class="chat-messages"
        role="log"
        :aria-label="t('聊天记录')"
        aria-live="polite"
        aria-relevant="additions text"
        :aria-busy="sending"
      >
        <div v-if="messages.length === 0" class="chat-welcome">
          <span class="chat-welcome-icon"><i class="bi bi-chat-heart" aria-hidden="true"></i></span>
          <h3>{{ t('你好，很高兴见到你') }}</h3>
          <p>{{ t('我可以帮你找商品、查库存和本人订单') }}</p>
          <div class="chat-suggestions">
            <button
              v-for="prompt in prompts"
              :key="prompt"
              type="button"
              @click="submitMessage(t(prompt))"
            >
              {{ t(prompt) }} <i class="bi bi-arrow-up-right" aria-hidden="true"></i>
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
            <i class="bi bi-headset" aria-hidden="true"></i>
          </span>
          <div class="chat-bubble" :class="{ 'is-error': message.state === 'failed' }">
            <ChatMarkdown
              v-if="message.role === 'assistant' && message.content"
              :content="message.content"
              :streaming="message.state === 'pending'"
            />
            <span
              v-if="message.state === 'pending' && !message.content"
              class="chat-pending"
              role="status"
            >
              <span class="chat-loading-dots" aria-hidden="true"><i></i><i></i><i></i></span>
              {{ t(message.status || '正在回复…') }}
            </span>
            <template v-else-if="message.state === 'failed'">
              <p role="alert">{{ t(message.error) }}</p>
              <button
                v-if="message.id === messages[messages.length - 1]?.id"
                type="button"
                class="chat-retry"
                :disabled="sending"
                @click="retryMessage(message)"
              >
                <i class="bi bi-arrow-clockwise" aria-hidden="true"></i> {{ t('重新发送') }}
              </button>
            </template>
            <p v-else-if="message.state === 'stopped'" class="chat-stopped">
              {{ t('已停止回复') }}
            </p>
            <p v-else-if="message.role === 'user'">{{ message.content }}</p>
            <ChatResults
              v-if="message.role === 'assistant'"
              :products="message.products"
              :orders="message.orders"
              :knowledge="message.knowledge"
            />
          </div>
        </article>
      </div>

      <form class="chat-composer" @submit.prevent="submitMessage(draft)">
        <label class="chat-input-label" for="customer-chat-input">{{ t('输入消息') }}</label>
        <textarea
          id="customer-chat-input"
          ref="messageInput"
          v-model="draft"
          rows="2"
          maxlength="4000"
          :placeholder="t('输入消息，和我聊聊吧…')"
          @keydown="handleInputKeydown"
        ></textarea>
        <div class="chat-composer-footer">
          <span>{{ t('Enter 发送，Shift + Enter 换行') }}</span>
          <button v-if="sending" type="button" class="chat-send" @click="stopReply">
            <i class="bi bi-stop-circle" aria-hidden="true"></i> {{ t('停止回复') }}
          </button>
          <button v-else type="submit" class="chat-send" :disabled="!draft.trim()">
            {{ t('发送') }} <i class="bi bi-send" aria-hidden="true"></i>
          </button>
        </div>
      </form>
    </section>

    <button
      ref="launcher"
      type="button"
      class="chat-launcher"
      :aria-label="t(open ? '收起智能客服' : '打开智能客服')"
      :aria-expanded="open"
      aria-controls="customer-chat-panel"
      aria-haspopup="dialog"
      @click="toggleChat"
    >
      <i :class="open ? 'bi bi-chat-dots-fill' : 'bi bi-headset'" aria-hidden="true"></i>
      <span>{{ t('智能客服') }}</span>
    </button>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import {
  chatErrorMessage,
  recentChatHistory,
  sendChat,
  type ChatMessage,
  type ChatProduct,
  type ChatOrder,
  type ChatKnowledge,
} from '@/utils/chat'
import ChatMarkdown from './ChatMarkdown.vue'
import ChatResults from './ChatResults.vue'

const props = withDefaults(defineProps<{ enabled?: boolean }>(), { enabled: true })

interface ChatEntry extends ChatMessage {
  id: number
  state: 'done' | 'pending' | 'failed' | 'stopped'
  error?: string
  status?: string
  products?: ChatProduct[]
  orders?: ChatOrder[]
  knowledge?: ChatKnowledge[]
}

const user = useUserStore()
const open = ref(false)
const draft = ref('')
const messages = ref<ChatEntry[]>([])
const sending = ref(false)
const launcher = ref<HTMLButtonElement>()
const messageInput = ref<HTMLTextAreaElement>()
const messageList = ref<HTMLDivElement>()
const prompts = ['你能帮我做什么？', '给我一些送礼灵感']
let nextId = 0
let activeRequest: AbortController | undefined

async function scrollToLatest() {
  await nextTick()
  if (messageList.value) messageList.value.scrollTop = messageList.value.scrollHeight
}

async function toggleChat() {
  if (open.value) return closeChat()
  open.value = true
  await nextTick()
  messageInput.value?.focus()
  await scrollToLatest()
}

function closeChat() {
  open.value = false
  launcher.value?.focus()
}

function stopReply() {
  activeRequest?.abort()
  activeRequest = undefined
  sending.value = false
  const pending = messages.value.find((message) => message.state === 'pending')
  if (pending) pending.state = 'stopped'
}

function clearChat() {
  stopReply()
  messages.value = []
  draft.value = ''
  if (open.value) void nextTick(() => messageInput.value?.focus())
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

async function submitMessage(text: string, retry?: ChatEntry) {
  const content = text.trim()
  if (!content || sending.value || [...content].length > 4000) return
  const before = retry ? messages.value.length - 2 : messages.value.length
  const history = recentChatHistory(completedHistory(before), content)
  let answer: ChatEntry
  if (retry) {
    answer = retry
    answer.state = 'pending'
    answer.content = ''
    answer.status = undefined
    answer.products = []
    answer.orders = []
    answer.knowledge = []
    answer.error = undefined
  } else {
    messages.value.push({ id: ++nextId, role: 'user', content, state: 'done' })
    messages.value.push({ id: ++nextId, role: 'assistant', content: '', state: 'pending' })
    answer = messages.value[messages.value.length - 1]!
    draft.value = ''
  }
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
        onStatus: (status) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          answer.status = status
        },
        onSources: (sources) => {
          if (activeRequest !== controller || controller.signal.aborted) return
          if (sources.knowledge) answer.knowledge = sources.knowledge
          if (sources.products) {
            answer.products =
              sources.kind === 'product'
                ? [
                    ...new Map(
                      [...(answer.products || []), ...sources.products].map((item) => [
                        item.id,
                        item,
                      ]),
                    ).values(),
                  ]
                : sources.products
          }
          if (sources.orders) {
            answer.orders =
              sources.kind === 'order'
                ? [
                    ...new Map(
                      [...(answer.orders || []), ...sources.orders].map((item) => [item.id, item]),
                    ).values(),
                  ]
                : sources.orders
          }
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
      await scrollToLatest()
    }
  }
}

function retryMessage(answer: ChatEntry) {
  const question = messages.value[messages.value.length - 2]
  if (question?.role === 'user') void submitMessage(question.content, answer)
}

function handleInputKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault()
    void submitMessage(draft.value)
  }
}

// 会话只保存在当前商城页面内存中，登录、退出或切换账号时清空。
watch(() => user.user?.user.id ?? user.user?.user.username ?? null, clearChat)
watch(
  () => props.enabled,
  (enabled) => {
    if (!enabled) {
      open.value = false
      stopReply()
    }
  },
)
onBeforeUnmount(stopReply)
</script>

<style scoped lang="scss">
.customer-chat {
  position: fixed;
  right: max(24px, env(safe-area-inset-right));
  bottom: max(24px, env(safe-area-inset-bottom));
  z-index: 1100;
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
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 28px;
  background: var(--el-color-primary);
  box-shadow: 0 6px 24px rgb(13 165 170 / 24%);
  color: white;
  font-weight: 600;

  i {
    font-size: 23px;
  }

  &:hover {
    background: var(--el-color-primary-dark-2);
  }
}

.chat-panel {
  position: absolute;
  right: 0;
  bottom: calc(100% + 14px);
  display: flex;
  flex-direction: column;
  width: 390px;
  max-width: calc(100vw - 32px);
  height: 550px;
  max-height: calc(100dvh - 120px);
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 18px;
  background: var(--el-bg-color);
  box-shadow: var(--el-box-shadow);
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

.chat-stopped {
  color: var(--el-text-color-secondary);
}

.chat-composer {
  flex-shrink: 0;
  padding: 14px 16px;
  border-top: 1px solid var(--el-border-color-lighter);

  textarea {
    width: 100%;
    min-height: 48px;
    max-height: 120px;
    padding: 0;
    box-sizing: border-box;
    resize: none;
    border: 0;
    background: transparent;
    color: var(--el-text-color-primary);
    font-size: 13px;
    line-height: 1.8;

    &:focus-visible {
      outline: none;
      box-shadow: 0 2px 0 var(--el-color-primary-light-5);
    }

    &::placeholder {
      color: var(--el-text-color-placeholder);
    }
  }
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
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 10px;

  > span {
    color: var(--el-text-color-placeholder);
    font-size: 10px;
  }
}

.chat-send {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 6px 12px;
  border: 0;
  border-radius: 8px;
  background: var(--el-color-primary);
  color: white;
  font-size: 12px;
  white-space: nowrap;
}

@keyframes chat-pulse {
  50% {
    opacity: 0.3;
  }
}

@media (max-width: 480px) {
  .customer-chat {
    right: max(16px, env(safe-area-inset-right));
    bottom: max(16px, env(safe-area-inset-bottom));
  }
}

@media (prefers-reduced-motion: reduce) {
  .chat-loading-dots i {
    animation: none;
  }
}
</style>
