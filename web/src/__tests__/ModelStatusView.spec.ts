import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ModelStatusView from '@/views/admin/ModelStatusView.vue'
import { setLocale } from '@/i18n'
import type { ModelStatus } from '@/types/modelStatus'

const { get } = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get } }))
enableAutoUnmount(afterEach)
const status: ModelStatus = {
  preferredProvider: 'deepseek',
  preferredModel: 'deepseek-chat',
  activeProvider: 'modelscope',
  activeModel: 'Qwen/Qwen3.5-27B',
  lastUsedProvider: 'modelscope',
  fallbackReason: 'INSUFFICIENT_BALANCE',
  retryAt: '2026-12-03T12:01:00Z',
  probing: false,
  fallbackUses: 2,
  startedAt: '2026-12-03T12:00:00Z',
  providers: [
    {
      id: 'deepseek',
      label: 'DeepSeek',
      model: 'deepseek-chat',
      configured: true,
      state: 'unavailable',
      failureCode: 'INSUFFICIENT_BALANCE',
      lastAttemptAt: null,
      lastSuccessAt: null,
      lastFailureAt: null,
      lastLatencyMs: 12,
      attempts: 1,
      successes: 0,
      failures: 1,
    },
    {
      id: 'modelscope',
      label: '魔搭 · 千问',
      model: 'Qwen/Qwen3.5-27B',
      configured: true,
      state: 'available',
      failureCode: null,
      lastAttemptAt: null,
      lastSuccessAt: null,
      lastFailureAt: null,
      lastLatencyMs: 300,
      attempts: 2,
      successes: 2,
      failures: 0,
    },
  ],
  recentSwitches: [
    {
      from: 'deepseek',
      to: 'modelscope',
      reason: 'INSUFFICIENT_BALANCE',
      at: '2026-12-03T12:00:00Z',
    },
  ],
}
describe('admin model status', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset()
    get.mockResolvedValue({ data: { status: true, payload: { modelStatus: status } } })
  })
  it('shows the active fallback, balance failure and provider calls', async () => {
    const wrapper = mount(ModelStatusView)
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/ai/models/status')
    expect(wrapper.text()).toContain('Qwen/Qwen3.5-27B')
    expect(wrapper.text()).toContain('使用保底模型')
    expect(wrapper.text()).toContain('余额不足或尚未充值')
    expect(wrapper.text()).toContain('1 / 0 / 1')
    expect(wrapper.text()).toContain('2 / 2 / 0')
  })
  it('refreshes to the recovered primary provider', async () => {
    const wrapper = mount(ModelStatusView)
    await flushPromises()
    get.mockResolvedValueOnce({
      data: {
        status: true,
        payload: {
          modelStatus: {
            ...status,
            activeProvider: 'deepseek',
            activeModel: 'deepseek-chat',
            fallbackReason: null,
            retryAt: null,
          },
        },
      },
    })
    await wrapper.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('使用首选模型')
    expect(get).toHaveBeenCalledTimes(2)
  })
  it('clears stale status when the service becomes unavailable', async () => {
    const wrapper = mount(ModelStatusView)
    await flushPromises()
    get.mockRejectedValueOnce(new Error('private backend details'))
    await wrapper.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('模型状态查询失败')
    expect(wrapper.text()).not.toContain('Qwen/Qwen3.5-27B')
    expect(wrapper.text()).not.toContain('private backend details')
  })
  it('renders translated status labels in English', async () => {
    setLocale('en')
    const wrapper = mount(ModelStatusView)
    await flushPromises()
    expect(wrapper.text()).toContain('Using fallback model')
    expect(wrapper.text()).toContain('Insufficient balance or account not funded')
  })
})
