import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import KnowledgeRegionPreview from '@/components/KnowledgeRegionPreview.vue'
import { ElSelect } from 'element-plus'

const { get, publicGet, create, revoke } = vi.hoisted(() => ({
  get: vi.fn<(url: string, options?: object) => Promise<{ data: unknown }>>(),
  publicGet: vi.fn<(url: string, options?: object) => Promise<{ data: unknown }>>(),
  create: vi.fn<(blob: Blob) => string>(() => 'blob:source-region'),
  revoke: vi.fn<(url: string) => void>(),
}))
vi.mock('@/utils/request', () => ({ default: { get } }))
vi.mock('axios', async (importOriginal) => {
  const actual = await importOriginal<typeof import('axios')>()
  return { ...actual, default: { ...actual.default, create: () => ({ get: publicGet }) } }
})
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
    expect(publicGet).toHaveBeenCalledWith(`${endpoint}/regions`, {
      signal: expect.any(AbortSignal),
    })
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

  it('opens the saved PDF page when administrator region rendering is unavailable', async () => {
    const endpoint = '/admin/ai/knowledge/documents/7/versions/2/chunks/1'
    const originalFileEndpoint = '/admin/ai/knowledge/documents/7/versions/2/file'
    get
      .mockResolvedValueOnce(metadata([{ page: 2, bbox: [0.1, 0.2, 0.8, 0.6] }]))
      .mockRejectedValueOnce(new Error('Python is offline'))
      .mockResolvedValueOnce({ data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) })
    const wrapper = mount(KnowledgeRegionPreview, { props: { endpoint, originalFileEndpoint } })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(get).toHaveBeenLastCalledWith(originalFileEndpoint, {
      responseType: 'blob',
      signal: expect.any(AbortSignal),
      timeout: 30000,
    })
    expect(wrapper.get('iframe').attributes('src')).toBe(
      'blob:source-region#page=2&zoom=page-width',
    )
    expect(wrapper.get('iframe').attributes('title')).toBe('原文第 2 页')
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(publicGet).not.toHaveBeenCalled()
    await wrapper.setProps({ endpoint: '/admin/ai/knowledge/documents/8/versions/1/chunks/1' })
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(revoke).toHaveBeenCalledWith('blob:source-region')
  })

  it('uses the saved chunk page for historical administrator chunks without region metadata', async () => {
    get
      .mockResolvedValueOnce(metadata([]))
      .mockResolvedValueOnce({ data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) })
    const wrapper = mount(KnowledgeRegionPreview, {
      props: {
        endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/1',
        originalFileEndpoint: '/admin/ai/knowledge/documents/7/versions/2/file',
        originalPage: 2,
      },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('iframe').attributes('src')).toContain('#page=2&')
    expect(get).toHaveBeenCalledTimes(2)
    wrapper.unmount()
    expect(revoke).toHaveBeenCalledWith('blob:source-region')
  })

  it('keeps full original files unavailable to public previews even if a file endpoint is provided', async () => {
    publicGet.mockResolvedValueOnce(metadata()).mockRejectedValueOnce(new Error('Unavailable'))
    const wrapper = mount(KnowledgeRegionPreview, {
      props: {
        endpoint: '/ai/knowledge/documents/7/versions/2/chunks/1',
        publicOnly: true,
        originalFileEndpoint: '/admin/ai/knowledge/documents/7/versions/2/file',
        originalPage: 1,
      },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(get).not.toHaveBeenCalled()
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(wrapper.get('[role="alert"]').text()).toContain('原文区域暂不可用')
  })

  it('shows the original file error from a JSON blob and allows a successful retry', async () => {
    const message = '原文件服务暂不可用，请稍后重试'
    const failure = new Blob([JSON.stringify({ status: false, payload: { message } })], {
      type: 'application/json',
    })
    // jsdom's Blob does not implement text().
    Object.assign(failure, {
      text: async () => JSON.stringify({ status: false, payload: { message } }),
    })
    get
      .mockResolvedValueOnce(metadata())
      .mockRejectedValueOnce(new Error('Python is offline'))
      .mockRejectedValueOnce({ isAxiosError: true, response: { data: failure } })
    const wrapper = mount(KnowledgeRegionPreview, {
      props: {
        endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/1',
        originalFileEndpoint: '/admin/ai/knowledge/documents/7/versions/2/file',
      },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toBe(message)
    expect(wrapper.get('button').attributes('disabled')).toBeUndefined()
    get
      .mockResolvedValueOnce(metadata())
      .mockResolvedValueOnce({ data: new Blob(['png'], { type: 'image/png' }) })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.find('img').exists()).toBe(true)
  })

  it('changes source pages and reuses the authenticated PDF without duplicate region requests', async () => {
    const regions = [1, 2].map((page) => ({ page, bbox: [0.1, 0.2, 0.8, 0.6] }))
    get
      .mockResolvedValueOnce(metadata(regions))
      .mockRejectedValueOnce(new Error('Python is offline'))
      .mockResolvedValueOnce({ data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) })
    const wrapper = mount(KnowledgeRegionPreview, {
      props: {
        endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/1',
        originalFileEndpoint: '/admin/ai/knowledge/documents/7/versions/2/file',
      },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    get.mockRejectedValueOnce(new Error('Python is offline'))
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', 1)
    wrapper.getComponent(ElSelect).vm.$emit('change', 1)
    await flushPromises()
    expect(wrapper.get('iframe').attributes('src')).toContain('#page=2&')
    get
      .mockResolvedValueOnce(metadata(regions))
      .mockRejectedValueOnce(new Error('Python is offline'))
    await wrapper.get('button').trigger('click')
    await flushPromises()
    expect(wrapper.get('iframe').attributes('src')).toContain('#page=1&')
    expect(get.mock.calls.filter(([url]) => url.endsWith('/region'))).toHaveLength(3)
    expect(get.mock.calls.filter(([url]) => url.endsWith('/file'))).toHaveLength(1)
  })

  it('cancels pending region requests and ignores late responses after switching the chunk', async () => {
    let resolveImage!: (value: { data: Blob }) => void
    get.mockResolvedValueOnce(metadata()).mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          resolveImage = resolve
        }),
    )
    const wrapper = mount(KnowledgeRegionPreview, {
      props: { endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/1' },
    })
    await wrapper.get('button').trigger('click')
    await flushPromises()
    const options = get.mock.calls[1]![1] as { signal: AbortSignal }
    await wrapper.setProps({ endpoint: '/admin/ai/knowledge/documents/7/versions/2/chunks/2' })
    expect(options.signal.aborted).toBe(true)
    resolveImage({ data: new Blob(['png'], { type: 'image/png' }) })
    await flushPromises()
    expect(create).not.toHaveBeenCalled()
    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.find('.region-content').exists()).toBe(false)
  })
})
