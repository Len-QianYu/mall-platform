import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import KnowledgeRegionPreview from '@/components/KnowledgeRegionPreview.vue'

const { get, publicGet, create, revoke } = vi.hoisted(() => ({
  get: vi.fn<(url: string, options?: object) => Promise<{ data: unknown }>>(),
  publicGet: vi.fn<(url: string, options?: object) => Promise<{ data: unknown }>>(),
  create: vi.fn<(blob: Blob) => string>(() => 'blob:source-region'),
  revoke: vi.fn<(url: string) => void>(),
}))
vi.mock('@/utils/request', () => ({ default: { get } }))
vi.mock('axios', () => ({ default: { create: () => ({ get: publicGet }) } }))
enableAutoUnmount(afterEach)
const metadata = (regions = [{ page: 1, bbox: [0.1, 0.2, 0.8, 0.6] }]) => ({
  data: { status: true, payload: { metadata: { regions } } },
})

describe('knowledge source region preview', () => {
  beforeEach(() => {
    get.mockReset()
    publicGet.mockReset()
    create.mockClear()
    revoke.mockClear()
    const NativeURL = URL
    vi.stubGlobal(
      'URL',
      class extends NativeURL {
        static createObjectURL = create
        static revokeObjectURL = revoke
      },
    )
  })
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('uses the anonymous published endpoint and displays the source crop', async () => {
    publicGet
      .mockResolvedValueOnce(metadata())
      .mockResolvedValueOnce({ data: new Blob(['png'], { type: 'image/png' }) })
    const endpoint = '/ai/knowledge/documents/7/versions/2/chunks/1'
    const wrapper = mount(KnowledgeRegionPreview, { props: { endpoint, publicOnly: true } })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(publicGet).toHaveBeenCalledWith(`${endpoint}/regions`)
    expect(publicGet).toHaveBeenCalledWith(
      `${endpoint}/region`,
      expect.objectContaining({ params: { region: 0 }, responseType: 'blob' }),
    )
    expect(get).not.toHaveBeenCalled()
    expect(wrapper.get('img').attributes('src')).toBe('blob:source-region')
    wrapper.unmount()
    expect(revoke).toHaveBeenCalledWith('blob:source-region')
  })

  it('keeps administrator previews on the authenticated client', async () => {
    get
      .mockResolvedValueOnce(metadata())
      .mockResolvedValueOnce({ data: new Blob(['png'], { type: 'image/png' }) })
    const wrapper = mount(KnowledgeRegionPreview, {
      props: { endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/1' },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.find('img').exists()).toBe(true)
    expect(publicGet).not.toHaveBeenCalled()
  })

  it('does not request an image for missing historical regions or malformed metadata', async () => {
    publicGet.mockResolvedValueOnce(metadata([]))
    const wrapper = mount(KnowledgeRegionPreview, {
      props: { endpoint: '/ai/knowledge/documents/7/versions/2/chunks/1', publicOnly: true },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('该历史切片没有原文区域')
    publicGet.mockResolvedValueOnce(metadata([{ page: 1, bbox: [0, 0, 2, 1] }]))
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.find('img').exists()).toBe(false)
    expect(publicGet).toHaveBeenCalledTimes(2)
  })
})
