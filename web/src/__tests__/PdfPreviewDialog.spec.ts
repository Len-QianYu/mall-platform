import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { ElDialog } from 'element-plus'
import PdfPreviewDialog from '@/components/PdfPreviewDialog.vue'
import { setLocale } from '@/i18n'

const { get } = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get } }))
enableAutoUnmount(afterEach)
const pdf = () => new Blob(['%PDF-1.4'], { type: 'application/pdf' })
const createObjectURL = vi.fn()
const revokeObjectURL = vi.fn()
const page = (
  source: { file?: Blob; endpoint?: string } = { endpoint: '/admin/knowledge/7/file' },
) =>
  mount(PdfPreviewDialog, {
    props: { modelValue: true, fileName: '规则.pdf', ...source },
    global: {
      stubs: {
        ElDialog: {
          props: ['modelValue'],
          template: '<section v-if="modelValue"><slot /></section>',
        },
      },
    },
  })
beforeEach(() => {
  setLocale('zh-CN')
  get.mockReset().mockResolvedValue({ data: pdf() })
  createObjectURL
    .mockReset()
    .mockImplementation(() => `blob:pdf-${createObjectURL.mock.calls.length}`)
  revokeObjectURL.mockReset()
  vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
})
afterEach(() => vi.unstubAllGlobals())

describe('PDF reader resource lifecycle', () => {
  it('opens a local file without a request and releases it after closing', async () => {
    const file = new File(['%PDF-1.4'], '规则.pdf', { type: 'application/pdf' })
    const wrapper = page({ file })
    await flushPromises()
    expect(get).not.toHaveBeenCalled()
    expect(createObjectURL).toHaveBeenCalledWith(file)
    const dialog = wrapper.getComponent(ElDialog)
    dialog.vm.$emit('update:modelValue', false)
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    await wrapper.setProps({ modelValue: false })
    dialog.vm.$emit('closed')
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:pdf-1')
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    wrapper.unmount()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:pdf-2')
  })

  it('loads the requested file and releases the previous URL when switching files', async () => {
    const wrapper = page()
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/knowledge/7/file', {
      responseType: 'blob',
      signal: expect.any(AbortSignal),
    })
    await wrapper.setProps({ endpoint: '/admin/knowledge/8/file', fileName: '新规则.pdf' })
    await flushPromises()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:pdf-1')
    expect(wrapper.get('iframe').attributes('src')).toBe('blob:pdf-2')
  })

  it('cancels superseded downloads and ignores late results after switching and closing', async () => {
    const resolve: Array<(result: { data: Blob }) => void> = []
    get.mockImplementation(() => new Promise((done) => resolve.push(done)))
    const wrapper = page()
    await flushPromises()
    const firstSignal = get.mock.calls[0]![1].signal as AbortSignal
    await wrapper.setProps({ endpoint: '/admin/knowledge/8/file' })
    expect(firstSignal.aborted).toBe(true)
    resolve[0]!({ data: pdf() })
    await flushPromises()
    expect(createObjectURL).not.toHaveBeenCalled()
    const secondSignal = get.mock.calls[1]![1].signal as AbortSignal
    wrapper.getComponent(ElDialog).vm.$emit('update:modelValue', false)
    expect(secondSignal.aborted).toBe(true)
    await wrapper.setProps({ modelValue: false })
    resolve[1]!({ data: pdf() })
    await flushPromises()
    expect(createObjectURL).not.toHaveBeenCalled()
    expect(wrapper.find('iframe').exists()).toBe(false)
  })

  it('does not release the new preview when an old close animation finishes after reopening', async () => {
    const wrapper = page({ file: pdf() })
    await flushPromises()
    await wrapper.setProps({ modelValue: false })
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    wrapper.getComponent(ElDialog).vm.$emit('closed')
    expect(revokeObjectURL.mock.calls).toEqual([['blob:pdf-1']])
    expect(wrapper.get('iframe').attributes('src')).toBe('blob:pdf-2')
  })

  it.each([
    ['request failure', () => Promise.reject(new Error('failed'))],
    [
      'JSON error blob',
      () => Promise.resolve({ data: new Blob(['{"status":false}'], { type: 'application/json' }) }),
    ],
    ['non-blob error', () => Promise.resolve({ data: { status: false } })],
  ])('offers retry after %s', async (_name, result) => {
    get.mockImplementationOnce(result)
    const wrapper = page()
    await flushPromises()
    expect(wrapper.text()).toContain('加载原文件失败，请重试')
    expect(createObjectURL).not.toHaveBeenCalled()
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(get).toHaveBeenCalledTimes(2)
    expect(wrapper.get('iframe').attributes('src')).toBe('blob:pdf-1')
  })

  it.each(['', 'application/octet-stream'])(
    'renders a binary response with MIME %s as PDF',
    async (type) => {
      get.mockResolvedValue({ data: new Blob(['%PDF-1.4'], { type }) })
      const wrapper = page()
      await flushPromises()
      expect((createObjectURL.mock.calls[0]![0] as Blob).type).toBe('application/pdf')
      expect(wrapper.find('iframe').exists()).toBe(true)
    },
  )

  it('cancels an unfinished download on unmount', async () => {
    get.mockImplementation(() => new Promise(() => {}))
    const wrapper = page()
    await flushPromises()
    const signal = get.mock.calls[0]![1].signal as AbortSignal
    wrapper.unmount()
    expect(signal.aborted).toBe(true)
  })
})
