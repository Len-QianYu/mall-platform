import axios from 'axios'

export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
}

// 聊天服务使用独立客户端，不经过商城 JWT 与登录跳转拦截器。
const chatRequest = axios.create({
  baseURL: import.meta.env.APP_AI_BASE_URL || '/ai-api',
  timeout: 70000,
})

export async function sendChat(
  message: string,
  history: ChatMessage[],
  signal: AbortSignal,
): Promise<string> {
  const { data } = await chatRequest.post<{ reply?: unknown }>(
    '/chat',
    { message, history },
    { signal },
  )
  if (typeof data?.reply !== 'string' || !data.reply.trim()) {
    throw new Error('智能客服未返回回复，请重试')
  }
  return data.reply.trim()
}

export function chatErrorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) {
    if (error.code === 'ECONNABORTED' || error.response?.status === 504) {
      return '回复等待超时，请重试'
    }
    if (error.response?.status === 503 || error.response?.status === 429) {
      return '智能客服正在忙，请稍后重试'
    }
  }
  return '智能客服暂时无法连接，请稍后重试'
}

export function recentChatHistory(messages: ChatMessage[], currentMessage: string): ChatMessage[] {
  const history = messages.slice(-20)
  let length =
    [...currentMessage].length + history.reduce((sum, item) => sum + [...item.content].length, 0)
  while (length > 16000 && history.length >= 2) {
    length -= [...history.shift()!.content].length + [...history.shift()!.content].length
  }
  return history
}
