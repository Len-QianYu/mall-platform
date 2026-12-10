import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { ElSwitch } from 'element-plus'
import ObservabilityView from '@/views/admin/ObservabilityView.vue'
import { setLocale } from '@/i18n'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
enableAutoUnmount(afterEach)
const response = (tracingEnabled = false, prechangeEvaluationEnabled = false) => ({
  data: {
    status: true,
    payload: { observabilityConfig: { tracingEnabled, prechangeEvaluationEnabled } },
  },
})
const page = () =>
  mount(ObservabilityView, { global: { stubs: { ElTooltip: { template: '<slot />' } } } })
beforeEach(() => {
  setLocale('zh-CN')
  get.mockReset().mockResolvedValue(response())
  post.mockReset()
})
afterEach(() => setLocale('zh-CN'))

describe('observability switches', () => {
  it('shows saved settings and explains token costs without starting an evaluation', async () => {
    const wrapper = page()
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/ai/observability/config')
    expect(wrapper.findAllComponents(ElSwitch).map((item) => item.props('modelValue'))).toEqual([
      false,
      false,
    ])
    expect(wrapper.text()).toContain('不额外调用模型')
    expect(wrapper.text()).toContain('开启开关不会立即启动测评')
    expect(post).not.toHaveBeenCalled()
  })

  it('saves switches independently and prevents overlapping writes', async () => {
    let finish!: (value: ReturnType<typeof response>) => void
    post.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const wrapper = page()
    await flushPromises()
    const switches = wrapper.findAllComponents(ElSwitch)
    switches[0]!.vm.$emit('change', true)
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/ai/observability/config', { tracingEnabled: true })
    expect(switches[1]!.props('disabled')).toBe(true)
    switches[1]!.vm.$emit('change', true)
    expect(post).toHaveBeenCalledTimes(1)
    finish(response(true, false))
    await flushPromises()
    expect(switches.map((item) => item.props('modelValue'))).toEqual([true, false])
    post.mockResolvedValueOnce(response(true, true))
    switches[1]!.vm.$emit('change', true)
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith('/admin/ai/observability/config', {
      prechangeEvaluationEnabled: true,
    })
    expect(switches.map((item) => item.props('modelValue'))).toEqual([true, true])
  })

  it('keeps the previous setting on failed save and refreshes the server state', async () => {
    get.mockResolvedValueOnce(response(true, false))
    post.mockRejectedValue(new Error('private detail'))
    const wrapper = page()
    await flushPromises()
    wrapper.findAllComponents(ElSwitch)[0]!.vm.$emit('change', false)
    await flushPromises()
    expect(wrapper.text()).toContain('保存未确认，请刷新后重试')
    expect(wrapper.text()).not.toContain('private detail')
    expect(wrapper.findAllComponents(ElSwitch)[0]!.props('modelValue')).toBe(true)
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.findAllComponents(ElSwitch)[0]!.props('modelValue')).toBe(false)
  })

  it('disables editing when configuration cannot be loaded', async () => {
    get.mockRejectedValue(new Error('private detail'))
    const wrapper = page()
    await flushPromises()
    expect(wrapper.text()).toContain('加载可观测性设置失败')
    expect(wrapper.findAllComponents(ElSwitch).every((item) => item.props('disabled'))).toBe(true)
    wrapper.findAllComponents(ElSwitch)[0]!.vm.$emit('change', true)
    expect(post).not.toHaveBeenCalled()
  })

  it('translates the setting descriptions into English', async () => {
    const wrapper = page()
    await flushPromises()
    setLocale('en')
    await flushPromises()
    expect(wrapper.text()).toContain('Request tracing')
    expect(wrapper.text()).toContain('No extra model calls')
  })
})
