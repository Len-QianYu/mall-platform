import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises } from '@vue/test-utils'
import { sendChat, recentChatHistory, chatErrorMessage, ChatRequestError } from '@/utils/chat'
import type { ChatMessage } from '@/utils/chat'

const fetchMock = vi.fn<typeof fetch>()
const encoder = new TextEncoder()
const delta = (content: string) => `event: delta\ndata: ${JSON.stringify({ content })}\n\n`
const done = 'event: done\ndata: {"status":"success"}\n\n'

function response(parts: (string | Uint8Array)[]) {
  return new Response(
    new ReadableStream<Uint8Array>({
      start(controller) {
        for (const part of parts)
          controller.enqueue(typeof part === 'string' ? encoder.encode(part) : part)
        controller.close()
      },
    }),
    { headers: { 'Content-Type': 'text/event-stream' } },
  )
}

describe('chat requests', () => {
  it('replaces failed model text while retaining completed source cards', async () => {
    const sources = {
      kind: 'products',
      products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
    }
    fetchMock.mockResolvedValueOnce(
      response([
        `event: sources\ndata: ${JSON.stringify(sources)}\n\n`,
        delta('未完成的主模型文本'),
        'event: reset\ndata: {"reason":"model_fallback"}\n\n',
        delta('备用模型完整回复'),
        done,
      ]),
    )
    let shown = ''
    const onSources = vi.fn()
    const onReset = vi.fn(() => {
      shown = ''
    })
    const reply = await sendChat(
      '查商品',
      [],
      new AbortController().signal,
      (part) => {
        shown += part
      },
      { onReset, onSources },
    )
    expect(reply).toBe('备用模型完整回复')
    expect(shown).toBe('备用模型完整回复')
    expect(onReset).toHaveBeenCalledTimes(1)
    expect(onSources).toHaveBeenCalledWith(sources)
  })

  it('validates and forwards shopping context for guest follow-ups and product sources', async () => {
    const shopping = {
      filters: {
        keyword: null,
        category: 'GPT',
        minPrice: null,
        maxPrice: 200,
        sort: 'price_asc',
        page: 1,
        pageSize: 5,
      },
      candidateIds: [7, 8],
      selectedProductId: null,
    }
    const sources = {
      kind: 'products',
      products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
      shopping,
    }
    fetchMock.mockResolvedValueOnce(
      response([`event: sources\ndata: ${JSON.stringify(sources)}\n\n`, delta('查询完成'), done]),
    )
    const onSources = vi.fn()
    await sendChat('再便宜一点', [], new AbortController().signal, vi.fn(), {
      shoppingContext: { ...shopping, filters: { ...shopping.filters, sort: 'price_asc' } },
      onSources,
    })
    expect(JSON.parse(fetchMock.mock.calls[0]![1]!.body as string).shopping_context).toEqual(
      shopping,
    )
    expect(onSources).toHaveBeenCalledWith(sources)
  })

  it('rejects invalid shopping references before rendering product sources', async () => {
    fetchMock.mockResolvedValueOnce(
      response([
        `event: sources\ndata: ${JSON.stringify({
          kind: 'products',
          products: [],
          shopping: {
            filters: {
              keyword: null,
              category: 'GPT',
              minPrice: null,
              maxPrice: 200,
              sort: 'price_asc',
              page: 1,
              pageSize: 5,
            },
            candidateIds: [7, 7],
            selectedProductId: null,
          },
        })}\n\n`,
        delta('查询完成'),
        done,
      ]),
    )
    await expect(
      sendChat('查商品', [], new AbortController().signal, vi.fn()),
    ).rejects.toBeInstanceOf(ChatRequestError)
  })
  it('preserves refund-only order results so restored cards use the same filter', async () => {
    const sources = {
      kind: 'orders',
      refundableOnly: true,
      orders: [
        { id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID', refundRequestedAt: null },
      ],
    }
    fetchMock.mockResolvedValueOnce(
      response([`event: sources\ndata: ${JSON.stringify(sources)}\n\n`, delta('请选择订单'), done]),
    )
    const onSources = vi.fn()
    await sendChat('我要退款', [], new AbortController().signal, vi.fn(), { onSources })
    expect(onSources).toHaveBeenCalledWith(sources)
  })
  it('sends only the confirmation identifier and decision and reads confirmation state', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const confirmation = {
      confirmation_id: '20000000-0000-0000-0000-000000000001',
      conversation_id: id,
      order_id: 20,
      order_no: 'ORDER-20',
      total_amount: 129,
      product_summary: 'GPT 玩偶 × 1',
      reason: 'NO_LONGER_NEEDED',
      expires_at: '2099-01-01T12:00:00+08:00',
      status: 'SUBMITTED',
    }
    fetchMock.mockResolvedValueOnce(
      response([
        `event: confirmation\ndata: ${JSON.stringify({ confirmation })}\n\n`,
        delta('申请已提交'),
        done,
      ]),
    )
    const actionResponse = {
      confirmation_id: confirmation.confirmation_id,
      decision: 'confirm' as const,
    }
    const onConfirmation = vi.fn()
    await sendChat('确认退款申请', [], new AbortController().signal, vi.fn(), {
      token: 'owner-token',
      conversationId: id,
      requestId: 'request-0000000001',
      actionResponse,
      onConfirmation,
    })
    expect(JSON.parse(fetchMock.mock.calls[0]![1]!.body as string).action_response).toEqual(
      actionResponse,
    )
    expect(onConfirmation).toHaveBeenCalledWith(confirmation)
  })

  it('rejects refund confirmations belonging to a different conversation', async () => {
    fetchMock.mockResolvedValueOnce(
      response([
        `event: confirmation\ndata: ${JSON.stringify({
          confirmation: {
            confirmation_id: '20000000-0000-0000-0000-000000000001',
            conversation_id: '10000000-0000-0000-0000-000000000002',
            order_id: 20,
            order_no: 'ORDER-20',
            total_amount: 129,
            product_summary: '',
            reason: 'OTHER',
            expires_at: '2099-01-01T12:00:00+08:00',
            status: 'PENDING',
          },
        })}\n\n`,
        delta('请确认'),
        done,
      ]),
    )
    await expect(
      sendChat('申请退款', [], new AbortController().signal, vi.fn(), {
        conversationId: '10000000-0000-0000-0000-000000000001',
      }),
    ).rejects.toBeInstanceOf(ChatRequestError)
  })
  it('posts a persistent request without client history and consumes safe meta identifiers', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const requestId = 'request-0000000001'
    const meta = {
      conversation_id: id,
      request_id: requestId,
      turn_id: 2,
      user_message_id: '2:user',
      assistant_message_id: '2:assistant',
    }
    fetchMock.mockResolvedValueOnce(
      response([`event: meta\ndata: ${JSON.stringify(meta)}\n\n`, delta('小明'), done]),
    )
    const onMeta = vi.fn()
    await sendChat(
      '我是谁',
      [{ role: 'user', content: '客户端旧历史' }],
      new AbortController().signal,
      vi.fn(),
      { token: 'owner-token', conversationId: id, requestId, onMeta },
    )
    expect(JSON.parse(fetchMock.mock.calls[0]![1]!.body as string)).toEqual({
      message: '我是谁',
      conversation_id: id,
      request_id: requestId,
    })
    expect(onMeta).toHaveBeenCalledWith(meta)
  })
  it('receives validated knowledge citations without exposing admin file URLs', async () => {
    const onSources = vi.fn()
    const citation = {
      documentId: 7,
      version: 2,
      title: '退款规则',
      source: '商城',
      fileName: 'policy.pdf',
      chunkId: 'doc-7-v2-c1',
      chunkIndex: 1,
      pageStart: 2,
      pageEnd: 2,
      excerpt: '退款需审核',
      reference: 1,
    }
    fetchMock.mockResolvedValueOnce(
      response([
        `event: sources\ndata: ${JSON.stringify({ kind: 'knowledge', knowledge: [citation] })}\n\n`,
        delta('需审核。[1]'),
        done,
      ]),
    )
    await sendChat('退款规则', [], new AbortController().signal, vi.fn(), { onSources })
    expect(onSources).toHaveBeenCalledWith({ kind: 'knowledge', knowledge: [citation] })
  })

  it('rejects citations with mismatched versions or invalid source pages', async () => {
    const citation = {
      documentId: 7,
      version: 2,
      title: '退款规则',
      source: '商城',
      fileName: 'policy.pdf',
      chunkId: 'doc-7-v1-c1',
      chunkIndex: 1,
      pageStart: 0,
      pageEnd: 2,
      excerpt: '退款需审核',
      reference: 1,
    }
    fetchMock.mockResolvedValueOnce(
      response([
        `event: sources\ndata: ${JSON.stringify({ kind: 'knowledge', knowledge: [citation] })}\n\n`,
        delta('需审核'),
        done,
      ]),
    )
    await expect(
      sendChat('退款规则', [], new AbortController().signal, vi.fn()),
    ).rejects.toBeInstanceOf(ChatRequestError)
  })
  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    fetchMock.mockReset()
    fetchMock.mockResolvedValue(response([delta(' 回复 '), done]))
  })
  afterEach(() => {
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  it('posts history through the AI proxy without credentials or Authorization', async () => {
    const controller = new AbortController()
    const history: ChatMessage[] = [
      { role: 'user', content: '你好' },
      { role: 'assistant', content: '你好！' },
    ]
    const onDelta = vi.fn()
    expect(await sendChat('继续', history, controller.signal, onDelta)).toBe('回复')
    const [url, config] = fetchMock.mock.calls[0]!
    expect(url).toBe('/ai-api/chat/stream')
    expect(config?.method).toBe('POST')
    expect(config?.credentials).toBe('omit')
    expect(new Headers(config?.headers).get('Authorization')).toBeNull()
    expect(new Headers(config?.headers).get('Accept')).toBe('text/event-stream')
    expect(JSON.parse(config?.body as string)).toEqual({ message: '继续', history })
    expect(onDelta).toHaveBeenCalledWith(' 回复 ')
  })

  it('decodes split UTF-8, CRLF, multiline data, comments and multiple events in a chunk', async () => {
    const text =
      ': heartbeat\r\n\r\nevent: delta\r\ndata: {"content":\r\ndata: "你😀\\n"}\r\n\r\n' +
      delta('**好**') +
      done
    const bytes = encoder.encode(text)
    fetchMock.mockResolvedValueOnce(response(Array.from(bytes, (byte) => new Uint8Array([byte]))))
    const onDelta = vi.fn()
    expect(await sendChat('你好', [], new AbortController().signal, onDelta)).toBe('你😀\n**好**')
    expect(onDelta.mock.calls).toEqual([['你😀\n'], ['**好**']])
  })

  it('forwards the token only in the request header', async () => {
    await sendChat('查订单', [], new AbortController().signal, vi.fn(), { token: 'private-jwt' })
    const config = fetchMock.mock.calls[0]![1]!
    expect(new Headers(config.headers).get('Authorization')).toBe('Bearer private-jwt')
    expect(config.body).not.toContain('private-jwt')
    expect(config.credentials).toBe('omit')
  })

  it('parses status and structured results without mixing them into the answer', async () => {
    const onStatus = vi.fn()
    const onSources = vi.fn()
    fetchMock.mockResolvedValueOnce(
      response([
        'event: status\ndata: {"message":"正在查询本人订单…"}\n\n',
        'event: sources\ndata: {"kind":"orders","orders":[{"id":20,"orderNo":"ORDER-20","totalAmount":129,"status":"PAID","receiverPhone":"private-phone","receiverAddress":"private-address"}]}\n\n',
        delta('正在等待发货。'),
        done,
      ]),
    )
    expect(
      await sendChat('查订单', [], new AbortController().signal, vi.fn(), { onStatus, onSources }),
    ).toBe('正在等待发货。')
    expect(onStatus).toHaveBeenCalledWith('正在查询本人订单…')
    expect(onSources).toHaveBeenCalledWith({
      kind: 'orders',
      orders: [
        { id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID', refundRequestedAt: null },
      ],
    })
    expect(JSON.stringify(onSources.mock.calls)).not.toContain('private-')
  })

  it('rejects structured results with an unsafe ID', async () => {
    fetchMock.mockResolvedValueOnce(
      response([
        'event: sources\ndata: {"kind":"products","products":[{"id":"../../admin","name":"玩偶","price":129,"stock":5}]}\n\n',
        delta('回答'),
        done,
      ]),
    )
    await expect(
      sendChat('查商品', [], new AbortController().signal, vi.fn(), { onSources: vi.fn() }),
    ).rejects.toBeInstanceOf(ChatRequestError)
  })

  it('delivers text before completion and cancels the reader on done without waiting for EOF', async () => {
    let stream!: ReadableStreamDefaultController<Uint8Array>
    const cancel = vi.fn()
    fetchMock.mockResolvedValueOnce(
      new Response(
        new ReadableStream<Uint8Array>({
          start(controller) {
            stream = controller
          },
          cancel,
        }),
        { headers: { 'Content-Type': 'text/event-stream' } },
      ),
    )
    const onDelta = vi.fn()
    let finished = false
    const request = sendChat('你好', [], new AbortController().signal, onDelta).then((reply) => {
      finished = true
      return reply
    })
    stream.enqueue(encoder.encode(delta('第一段')))
    await flushPromises()
    expect(onDelta).toHaveBeenCalledWith('第一段')
    expect(finished).toBe(false)
    stream.enqueue(encoder.encode(delta('第二段') + done))
    expect(await request).toBe('第一段第二段')
    expect(cancel).toHaveBeenCalledOnce()
  })

  it.each([
    delta('半段回答'),
    done,
    'event: delta\ndata: {"content":123}\n\n' + done,
    'event: delta\ndata: invalid json\n\n',
    delta('回答') + 'event: done\ndata: {"status":"error"}\n\n',
  ])('rejects incomplete, empty or malformed streams', async (text) => {
    fetchMock.mockResolvedValueOnce(response([text]))
    await expect(sendChat('你好', [], new AbortController().signal, vi.fn())).rejects.toThrow()
  })

  it('rejects a buffered JSON response instead of treating it as a stream', async () => {
    fetchMock.mockResolvedValueOnce(
      new Response('{"reply":"回答"}', { headers: { 'Content-Type': 'application/json' } }),
    )
    await expect(
      sendChat('你好', [], new AbortController().signal, vi.fn()),
    ).rejects.toBeInstanceOf(ChatRequestError)
  })

  it.each([
    [503, '智能客服正在忙，请稍后重试'],
    [504, '回复等待超时，请重试'],
    [502, '智能客服暂时无法连接，请稍后重试'],
  ])('sanitizes HTTP and SSE errors with code %i', async (code, message) => {
    for (const result of [
      new Response('private model configuration', { status: code }),
      response([
        delta('部分回答'),
        `event: error\ndata: {"code":${code},"message":"private model configuration"}\n\n`,
      ]),
    ]) {
      fetchMock.mockResolvedValueOnce(result)
      const error = await sendChat('你好', [], new AbortController().signal, vi.fn()).catch(
        (error) => error,
      )
      expect(chatErrorMessage(error)).toBe(message)
      expect(String(error)).not.toContain('private model')
    }
  })

  it('forwards cancellation while reading and releases the stream', async () => {
    const controller = new AbortController()
    fetchMock.mockImplementationOnce(
      async (_url, config) =>
        new Response(
          new ReadableStream<Uint8Array>({
            start(stream) {
              stream.enqueue(encoder.encode(delta('部分回答')))
              config?.signal?.addEventListener('abort', () => stream.error(config.signal?.reason), {
                once: true,
              })
            },
          }),
          { headers: { 'Content-Type': 'text/event-stream' } },
        ),
    )
    const onDelta = vi.fn()
    const request = sendChat('你好', [], controller.signal, onDelta)
    await flushPromises()
    expect(onDelta).toHaveBeenCalledWith('部分回答')
    const rejected = expect(request).rejects.toMatchObject({ name: 'AbortError' })
    controller.abort()
    await rejected
    expect(fetchMock.mock.calls[0]?.[1]?.signal?.aborted).toBe(true)
  })

  it('fails a connection that never responds, even if fetch ignores cancellation', async () => {
    vi.useFakeTimers()
    fetchMock.mockImplementationOnce(() => new Promise(() => {}))
    const request = sendChat('你好', [], new AbortController().signal, vi.fn()).catch(
      (error) => error,
    )
    await vi.advanceTimersByTimeAsync(15000)
    expect(chatErrorMessage(await request)).toBe('智能客服暂时无法连接，请稍后重试')
  })

  it('ends waiting when a connected stream stalls and its cancellation never completes', async () => {
    vi.useFakeTimers()
    const cancel = vi.fn(() => new Promise<void>(() => {}))
    fetchMock.mockResolvedValueOnce(
      new Response(new ReadableStream({ cancel }), {
        headers: { 'Content-Type': 'text/event-stream' },
      }),
    )
    const request = sendChat('你好', [], new AbortController().signal, vi.fn()).catch(
      (error) => error,
    )
    await vi.advanceTimersByTimeAsync(70000)
    expect(chatErrorMessage(await request)).toBe('回复等待超时，请重试')
    expect(cancel).toHaveBeenCalledOnce()
  })

  it('retains ten complete turns and removes older pairs to fit the character budget', () => {
    const messages: ChatMessage[] = Array.from({ length: 24 }, (_, index) => ({
      role: index % 2 ? 'assistant' : 'user',
      content: String(index),
    }))
    expect(recentChatHistory(messages, '新消息')).toEqual(messages.slice(-20))
    const longMessages: ChatMessage[] = Array.from({ length: 6 }, (_, index) => ({
      role: index % 2 ? 'assistant' : 'user',
      content: String(index).repeat(4000),
    }))
    expect(recentChatHistory(longMessages, '新消息')).toEqual(longMessages.slice(-2))
    expect(messages).toHaveLength(24)
  })
})
