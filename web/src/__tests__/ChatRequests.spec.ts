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

  it('times out a request that never starts responding', async () => {
    vi.useFakeTimers()
    fetchMock.mockImplementationOnce(
      (_url, config) =>
        new Promise((_resolve, reject) => {
          config?.signal?.addEventListener('abort', () => reject(config.signal?.reason), {
            once: true,
          })
        }),
    )
    const request = sendChat('你好', [], new AbortController().signal, vi.fn()).catch(
      (error) => error,
    )
    await vi.advanceTimersByTimeAsync(70000)
    expect(chatErrorMessage(await request)).toBe('回复等待超时，请重试')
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
