import { afterAll, beforeEach, describe, expect, it, vi } from 'vitest'
import axios, { AxiosError, type AxiosAdapter, type AxiosResponse } from 'axios'
import type { ChatMessage } from '@/utils/chat'

const adapter = vi.fn<AxiosAdapter>()
const originalAdapter = axios.defaults.adapter
axios.defaults.adapter = adapter
const { sendChat, recentChatHistory, chatErrorMessage } = await import('@/utils/chat')
axios.defaults.adapter = originalAdapter

describe('chat requests', () => {
  beforeEach(() => {
    adapter.mockReset()
    adapter.mockImplementation(async (config) => ({
      config,
      data: { reply: ' 回复 ' },
      headers: {},
      status: 200,
      statusText: 'OK',
    }))
  })
  afterAll(() => {
    axios.defaults.adapter = originalAdapter
  })

  it('uses the AI proxy, forwards the abort signal and history, and sends no Authorization header', async () => {
    const signal = new AbortController().signal
    const history: ChatMessage[] = [
      { role: 'user', content: '你好' },
      { role: 'assistant', content: '你好！' },
    ]
    expect(await sendChat('继续', history, signal)).toBe('回复')
    const config = adapter.mock.calls[0]![0]
    expect(config.baseURL).toBe('/ai-api')
    expect(config.url).toBe('/chat')
    expect(config.signal).toBe(signal)
    expect(config.headers.Authorization).toBeUndefined()
    expect(JSON.parse(config.data)).toEqual({ message: '继续', history })
  })

  it.each([{}, { reply: '' }, { reply: '  ' }, { reply: 1 }])(
    'rejects an unusable response %j',
    async (data) => {
      adapter.mockImplementationOnce(async (config) => ({
        config,
        data,
        headers: {},
        status: 200,
        statusText: 'OK',
      }))
      await expect(sendChat('你好', [], new AbortController().signal)).rejects.toThrow(
        '智能客服未返回回复',
      )
    },
  )

  it('retains at most ten complete turns and trims older pairs to fit the character budget', () => {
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

  it.each([
    [503, '智能客服正在忙，请稍后重试'],
    [504, '回复等待超时，请重试'],
    [502, '智能客服暂时无法连接，请稍后重试'],
  ])('provides a user-facing error for HTTP %i', (status, message) => {
    const response = { status, data: { detail: 'private model configuration' } } as AxiosResponse
    const error = new AxiosError('upstream error', undefined, undefined, undefined, response)
    expect(chatErrorMessage(error)).toBe(message)
  })
})
