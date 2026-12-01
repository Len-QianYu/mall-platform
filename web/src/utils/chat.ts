export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
}

// 聊天请求独立于商城 JWT 与登录跳转拦截器。
const chatBaseUrl = (import.meta.env.APP_AI_BASE_URL || '/ai-api').replace(/\/+$/, '')

export class ChatRequestError extends Error {
  constructor(readonly status: number) {
    super('Chat request failed')
  }
}

export async function sendChat(
  message: string,
  history: ChatMessage[],
  signal: AbortSignal,
  onDelta: (content: string) => void,
): Promise<string> {
  const timeout = new AbortController()
  const timer = setTimeout(
    () => timeout.abort(new DOMException('Chat timed out', 'TimeoutError')),
    70000,
  )
  const requestSignal = AbortSignal.any([signal, timeout.signal])
  let reader: ReadableStreamDefaultReader<Uint8Array> | undefined
  try {
    requestSignal.throwIfAborted()
    const response = await fetch(`${chatBaseUrl}/chat/stream`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify({ message, history }),
      credentials: 'omit',
      signal: requestSignal,
    })
    reader = response.body?.getReader()
    if (!response.ok) throw new ChatRequestError(response.status)
    if (
      !response.headers.get('content-type')?.toLowerCase().startsWith('text/event-stream') ||
      !reader
    ) {
      throw new ChatRequestError(502)
    }
    const decoder = new TextDecoder('utf-8', { fatal: true })
    let buffer = ''
    let event = ''
    let data: string[] = []
    let reply = ''
    let finished = false

    const line = (value: string) => {
      if (!value) {
        if (data.length && ['delta', 'error', 'done'].includes(event)) {
          const payload: unknown = JSON.parse(data.join('\n'))
          if (!payload || typeof payload !== 'object') throw new ChatRequestError(502)
          if (event === 'delta') {
            if (!('content' in payload) || typeof payload.content !== 'string')
              throw new ChatRequestError(502)
            reply += payload.content
            onDelta(payload.content)
          } else if (event === 'error') {
            const code = 'code' in payload ? payload.code : 502
            throw new ChatRequestError(code === 503 || code === 504 ? code : 502)
          } else {
            if (!('status' in payload) || payload.status !== 'success' || !reply.trim()) {
              throw new ChatRequestError(502)
            }
            finished = true
          }
        }
        event = ''
        data = []
        return
      }
      if (value.startsWith(':')) return // SSE 心跳不参与回答。
      const colon = value.indexOf(':')
      const field = colon < 0 ? value : value.slice(0, colon)
      const content = colon < 0 ? '' : value.slice(colon + 1).replace(/^ /, '')
      if (field === 'event') event = content
      else if (field === 'data') data.push(content)
    }

    while (!finished) {
      const { value, done } = await reader.read()
      requestSignal.throwIfAborted()
      buffer += decoder.decode(value, { stream: !done })
      let boundary: RegExpExecArray | null
      while (!finished && (boundary = /[\r\n]/.exec(buffer))) {
        const index = boundary.index
        // CRLF 也可能跨两个网络块，保留末尾 CR 等待下一块。
        if (buffer[index] === '\r' && index === buffer.length - 1 && !done) break
        const length = buffer[index] === '\r' && buffer[index + 1] === '\n' ? 2 : 1
        const current = buffer.slice(0, index)
        buffer = buffer.slice(index + length)
        line(current)
      }
      if (done && !finished) throw new ChatRequestError(502)
    }
    requestSignal.throwIfAborted()
    return reply.trim()
  } finally {
    clearTimeout(timer)
    if (reader) {
      await reader.cancel().catch(() => undefined)
      reader.releaseLock()
    }
  }
}

export function chatErrorMessage(error: unknown): string {
  if (
    (error instanceof DOMException && error.name === 'TimeoutError') ||
    (error instanceof ChatRequestError && error.status === 504)
  ) {
    return '回复等待超时，请重试'
  }
  if (error instanceof ChatRequestError && (error.status === 503 || error.status === 429)) {
    return '智能客服正在忙，请稍后重试'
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
