import type { RefundReason, RefundStatus } from '@/types/api'
import { REFUND_REASONS } from '@/constants/refundReasons'

export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
}

export interface ChatProduct {
  id: number
  name: string
  price: number
  stock: number
}

export interface ChatOrder {
  id: number
  orderNo: string
  totalAmount: number
  status: string
  refundRequestedAt?: string | null
  refundStatus?: RefundStatus | null
}

export interface ChatSources {
  kind: 'products' | 'product' | 'orders' | 'order' | 'knowledge'
  products?: ChatProduct[]
  orders?: ChatOrder[]
  refundableOnly?: boolean
  shopping?: ChatShoppingContext
  knowledge?: ChatKnowledge[]
}

export interface ChatProductFilters {
  keyword: string | null
  category: string | null
  minPrice: number | null
  maxPrice: number | null
  sort: 'default' | 'sales' | 'newest' | 'price_asc' | 'price_desc'
  page: number
  pageSize: number
}
export interface ChatShoppingContext {
  filters: ChatProductFilters
  candidateIds: number[]
  selectedProductId: number | null
}
export function readShoppingContext(value: unknown): ChatShoppingContext {
  if (!value || typeof value !== 'object') throw new ChatRequestError(502)
  const state = value as Record<string, unknown>
  if (!state.filters || typeof state.filters !== 'object') throw new ChatRequestError(502)
  const filters = state.filters as Record<string, unknown>
  const validId = (id: unknown): id is number =>
    typeof id === 'number' && Number.isSafeInteger(id) && id > 0
  const price = (amount: unknown) =>
    amount === null ||
    (typeof amount === 'number' && Number.isFinite(amount) && amount >= 0 && amount <= 99999999.99)
  if (
    !Array.isArray(state.candidateIds) ||
    state.candidateIds.length > 8 ||
    !state.candidateIds.every(validId) ||
    new Set(state.candidateIds).size !== state.candidateIds.length ||
    (state.selectedProductId !== null && !validId(state.selectedProductId)) ||
    (filters.keyword !== null &&
      (typeof filters.keyword !== 'string' || !filters.keyword || filters.keyword.length > 128)) ||
    (filters.category !== null &&
      (typeof filters.category !== 'string' ||
        !filters.category ||
        filters.category.length > 32)) ||
    !price(filters.minPrice) ||
    !price(filters.maxPrice) ||
    (typeof filters.minPrice === 'number' &&
      typeof filters.maxPrice === 'number' &&
      filters.minPrice > filters.maxPrice) ||
    typeof filters.sort !== 'string' ||
    !['default', 'sales', 'newest', 'price_asc', 'price_desc'].includes(filters.sort) ||
    !validId(filters.page) ||
    filters.page > 100 ||
    !validId(filters.pageSize) ||
    filters.pageSize > 8
  )
    throw new ChatRequestError(502)
  return {
    filters: {
      keyword: filters.keyword as string | null,
      category: filters.category as string | null,
      minPrice: filters.minPrice as number | null,
      maxPrice: filters.maxPrice as number | null,
      sort: filters.sort as ChatProductFilters['sort'],
      page: filters.page,
      pageSize: filters.pageSize,
    },
    candidateIds: state.candidateIds,
    selectedProductId: state.selectedProductId as number | null,
  }
}

export interface ChatKnowledge {
  documentId: number
  version: number
  title: string
  source: string
  fileName: string
  chunkId: string
  chunkIndex: number
  pageStart: number | null
  pageEnd: number | null
  excerpt: string
  reference: number
}

export interface ChatRequestOptions {
  token?: string
  conversationId?: string
  requestId?: string
  actionResponse?: ChatRefundAction
  shoppingContext?: ChatShoppingContext
  onMeta?: (meta: ChatMeta) => void
  onStatus?: (message: string) => void
  onSources?: (sources: ChatSources) => void
  onConfirmation?: (confirmation: ChatRefundConfirmation | null) => void
  onReset?: () => void
}

export interface ChatRefundAction {
  confirmation_id: string
  decision: 'confirm' | 'cancel'
}

export function readRefundAction(value: unknown): ChatRefundAction | undefined {
  if (value === null || value === undefined) return undefined
  if (typeof value !== 'object') throw new ChatRequestError(502)
  const item = value as Record<string, unknown>
  if (
    typeof item.confirmation_id !== 'string' ||
    !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(item.confirmation_id) ||
    (item.decision !== 'confirm' && item.decision !== 'cancel')
  )
    throw new ChatRequestError(502)
  return { confirmation_id: item.confirmation_id, decision: item.decision }
}

export interface ChatRefundConfirmation {
  confirmation_id: string
  conversation_id: string
  order_id: number
  order_no: string
  total_amount: number
  product_summary: string
  reason: RefundReason
  expires_at: string
  status: 'PENDING' | 'SUBMITTED' | 'CANCELLED' | 'EXPIRED'
}

export function readConfirmation(value: unknown): ChatRefundConfirmation | null {
  if (value === null || value === undefined) return null
  if (!value || typeof value !== 'object') throw new ChatRequestError(502)
  const item = value as Record<string, unknown>
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
  if (
    typeof item.confirmation_id !== 'string' ||
    !uuid.test(item.confirmation_id) ||
    typeof item.conversation_id !== 'string' ||
    !uuid.test(item.conversation_id) ||
    typeof item.order_id !== 'number' ||
    !Number.isSafeInteger(item.order_id) ||
    item.order_id <= 0 ||
    typeof item.order_no !== 'string' ||
    !item.order_no ||
    item.order_no.length > 64 ||
    typeof item.total_amount !== 'number' ||
    !Number.isFinite(item.total_amount) ||
    item.total_amount < 0 ||
    typeof item.product_summary !== 'string' ||
    item.product_summary.length > 1000 ||
    typeof item.reason !== 'string' ||
    !Object.prototype.hasOwnProperty.call(REFUND_REASONS, item.reason) ||
    typeof item.expires_at !== 'string' ||
    !Number.isFinite(Date.parse(item.expires_at)) ||
    typeof item.status !== 'string' ||
    !['PENDING', 'SUBMITTED', 'CANCELLED', 'EXPIRED'].includes(item.status)
  )
    throw new ChatRequestError(502)
  return {
    confirmation_id: item.confirmation_id,
    conversation_id: item.conversation_id,
    order_id: item.order_id,
    order_no: item.order_no,
    total_amount: item.total_amount,
    product_summary: item.product_summary,
    reason: item.reason as RefundReason,
    expires_at: item.expires_at,
    status: item.status as ChatRefundConfirmation['status'],
  }
}

export interface ChatMeta {
  conversation_id: string
  request_id: string
  turn_id: number
  user_message_id: string
  assistant_message_id: string
}

export function readSources(payload: object): ChatSources {
  const value = payload as Record<string, unknown>
  if (value.kind === 'knowledge') return readKnowledge(value)
  const products = value.kind === 'products' || value.kind === 'product'
  if (!products && value.kind !== 'orders' && value.kind !== 'order')
    throw new ChatRequestError(502)
  const items = value[products ? 'products' : 'orders']
  if (!Array.isArray(items) || items.length > 8) throw new ChatRequestError(502)
  const validId = (id: unknown) => typeof id === 'number' && Number.isSafeInteger(id) && id > 0
  const validAmount = (amount: unknown) =>
    typeof amount === 'number' && Number.isFinite(amount) && amount >= 0
  const orders: ChatOrder[] = []
  const shopping = value.shopping === undefined ? undefined : readShoppingContext(value.shopping)
  if (shopping && !products) throw new ChatRequestError(502)
  if (value.refundableOnly !== undefined && (products || typeof value.refundableOnly !== 'boolean'))
    throw new ChatRequestError(502)
  const catalog: ChatProduct[] = []
  for (const item of items) {
    if (!item || typeof item !== 'object' || !validId(item.id)) throw new ChatRequestError(502)
    if (products) {
      if (
        typeof item.name !== 'string' ||
        !validAmount(item.price) ||
        !Number.isInteger(item.stock) ||
        item.stock < 0
      )
        throw new ChatRequestError(502)
      catalog.push({ id: item.id, name: item.name, price: item.price, stock: item.stock })
    } else {
      if (
        typeof item.orderNo !== 'string' ||
        !validAmount(item.totalAmount) ||
        typeof item.status !== 'string'
      )
        throw new ChatRequestError(502)
      orders.push({
        id: item.id,
        orderNo: item.orderNo,
        totalAmount: item.totalAmount,
        status: item.status,
        refundRequestedAt:
          typeof item.refundRequestedAt === 'string' ? item.refundRequestedAt : null,
        refundStatus: ['PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN'].includes(
          String(item.refundStatus),
        )
          ? (item.refundStatus as RefundStatus)
          : null,
      })
    }
  }
  return products
    ? {
        kind: value.kind as ChatSources['kind'],
        products: catalog,
        ...(shopping ? { shopping } : {}),
      }
    : {
        kind: value.kind as ChatSources['kind'],
        orders,
        ...(value.refundableOnly ? { refundableOnly: true } : {}),
      }
}

function readKnowledge(value: Record<string, unknown>): ChatSources {
  if (!Array.isArray(value.knowledge) || value.knowledge.length > 8) throw new ChatRequestError(502)
  const validId = (id: unknown) => typeof id === 'number' && Number.isSafeInteger(id) && id > 0
  const knowledge: ChatKnowledge[] = []
  const ids = new Set<string>()
  const references = new Set<number>()
  for (const item of value.knowledge) {
    if (
      !item ||
      typeof item !== 'object' ||
      !validId(item.documentId) ||
      !validId(item.version) ||
      !validId(item.chunkIndex) ||
      !validId(item.reference) ||
      item.reference > 8 ||
      typeof item.title !== 'string' ||
      !item.title ||
      item.title.length > 200 ||
      typeof item.source !== 'string' ||
      !item.source ||
      item.source.length > 500 ||
      typeof item.fileName !== 'string' ||
      item.fileName.length > 255 ||
      typeof item.excerpt !== 'string' ||
      !item.excerpt ||
      item.excerpt.length > 2000 ||
      item.chunkId !== `doc-${item.documentId}-v${item.version}-c${item.chunkIndex}` ||
      ids.has(item.chunkId) ||
      references.has(item.reference)
    )
      throw new ChatRequestError(502)
    const start = item.pageStart,
      end = item.pageEnd
    if (
      !(start === null && end === null) &&
      (!validId(start) || !validId(end) || end < start || end > 500)
    )
      throw new ChatRequestError(502)
    ids.add(item.chunkId)
    references.add(item.reference)
    knowledge.push({
      documentId: item.documentId,
      version: item.version,
      title: item.title,
      source: item.source,
      fileName: item.fileName,
      chunkId: item.chunkId,
      chunkIndex: item.chunkIndex,
      pageStart: start,
      pageEnd: end,
      excerpt: item.excerpt,
      reference: item.reference,
    })
  }
  return { kind: 'knowledge', knowledge }
}

// 聊天请求独立于商城 JWT 与登录跳转拦截器。
const chatBaseUrl = (import.meta.env.APP_AI_BASE_URL || '/ai-api').replace(/\/+$/, '')

export class ChatRequestError extends Error {
  constructor(readonly status: number) {
    super('Chat request failed')
  }
}

function abortable<T>(operation: Promise<T>, signal: AbortSignal): Promise<T> {
  return new Promise((resolve, reject) => {
    const onAbort = () => reject(signal.reason)
    signal.addEventListener('abort', onAbort, { once: true })
    operation.then(
      (value) => {
        signal.removeEventListener('abort', onAbort)
        resolve(value)
      },
      (error) => {
        signal.removeEventListener('abort', onAbort)
        reject(error)
      },
    )
    if (signal.aborted) onAbort()
  })
}

export async function sendChat(
  message: string,
  history: ChatMessage[],
  signal: AbortSignal,
  onDelta: (content: string) => void,
  options: ChatRequestOptions = {},
): Promise<string> {
  const timeout = new AbortController()
  const connection = new AbortController()
  const timer = setTimeout(
    () => timeout.abort(new DOMException('Chat timed out', 'TimeoutError')),
    options.token && options.requestId ? 100000 : 70000,
  )
  // SSE 应先建立连接；模型生成可继续等待，总时限仍为 70 秒。
  const connectionTimer = setTimeout(
    () => connection.abort(new ChatRequestError(502)),
    options.token && options.requestId ? 30000 : 15000,
  )
  const requestSignal = AbortSignal.any([signal, timeout.signal, connection.signal])
  let reader: ReadableStreamDefaultReader<Uint8Array> | undefined
  try {
    requestSignal.throwIfAborted()
    const response = await abortable(
      fetch(`${chatBaseUrl}/chat/stream`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Accept: 'text/event-stream',
          ...(options.token ? { Authorization: `Bearer ${options.token}` } : {}),
        },
        body: JSON.stringify(
          options.token && options.requestId
            ? {
                message,
                conversation_id: options.conversationId,
                request_id: options.requestId,
                action_response: options.actionResponse,
              }
            : { message, history, shopping_context: options.shoppingContext },
        ),
        credentials: 'omit',
        signal: requestSignal,
      }),
      requestSignal,
    )
    clearTimeout(connectionTimer)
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
        if (
          data.length &&
          ['delta', 'error', 'done', 'status', 'sources', 'meta', 'confirmation', 'reset'].includes(
            event,
          )
        ) {
          const payload: unknown = JSON.parse(data.join('\n'))
          if (!payload || typeof payload !== 'object') throw new ChatRequestError(502)
          if (event === 'meta') {
            const meta = payload as Record<string, unknown>
            if (
              typeof meta.conversation_id !== 'string' ||
              !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(
                meta.conversation_id,
              ) ||
              typeof meta.request_id !== 'string' ||
              !/^[A-Za-z0-9_-]{16,64}$/.test(meta.request_id) ||
              typeof meta.turn_id !== 'number' ||
              !Number.isSafeInteger(meta.turn_id) ||
              meta.turn_id < 1 ||
              meta.user_message_id !== `${meta.turn_id}:user` ||
              meta.assistant_message_id !== `${meta.turn_id}:assistant`
            )
              throw new ChatRequestError(502)
            if (options.requestId && meta.request_id !== options.requestId)
              throw new ChatRequestError(502)
            if (options.conversationId && meta.conversation_id !== options.conversationId)
              throw new ChatRequestError(502)
            options.onMeta?.(meta as unknown as ChatMeta)
          } else if (event === 'delta') {
            if (!('content' in payload) || typeof payload.content !== 'string')
              throw new ChatRequestError(502)
            reply += payload.content
            onDelta(payload.content)
          } else if (event === 'reset') {
            if (!('reason' in payload) || payload.reason !== 'model_fallback')
              throw new ChatRequestError(502)
            reply = ''
            options.onReset?.()
          } else if (event === 'status') {
            if (!('message' in payload) || typeof payload.message !== 'string')
              throw new ChatRequestError(502)
            options.onStatus?.(payload.message)
          } else if (event === 'sources') {
            const sources = readSources(payload)
            options.onSources?.(sources)
          } else if (event === 'confirmation') {
            if (!('confirmation' in payload)) throw new ChatRequestError(502)
            const confirmation = readConfirmation(payload.confirmation)
            if (
              confirmation &&
              options.conversationId &&
              confirmation.conversation_id !== options.conversationId
            )
              throw new ChatRequestError(502)
            options.onConfirmation?.(confirmation)
          } else if (event === 'error') {
            const code = 'code' in payload ? payload.code : 502
            throw new ChatRequestError(
              typeof code === 'number' && [401, 403, 404, 409, 503, 504].includes(code)
                ? code
                : 502,
            )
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
      const { value, done } = await abortable(reader.read(), requestSignal)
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
    clearTimeout(connectionTimer)
    timeout.abort()
    if (reader) {
      // 清理网络不能阻止界面结束等待；某些断线流的 cancel Promise 不会完成。
      void reader.cancel().catch(() => undefined)
      reader.releaseLock()
    }
  }
}

export function chatErrorMessage(error: unknown): string {
  if (error instanceof ChatRequestError && error.status === 404) return '会话不存在或无法访问'
  if (error instanceof ChatRequestError && error.status === 409)
    return '该会话正在回复或已更新，请刷新后重试'
  if (error instanceof ChatRequestError && error.status === 401) return '登录已失效，请重新登录'
  if (error instanceof ChatRequestError && error.status === 403) return '当前账号无权查询这些数据'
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
