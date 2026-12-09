import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { AxiosError, AxiosHeaders } from 'axios'
import { ElPagination } from 'element-plus'
import { setLocale } from '@/i18n'
import type { Product } from '@/types/api'
import ProductsView from '@/views/admin/ProductsView.vue'

const { get, post, confirm, success, error } = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  confirm: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
}))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElMessageBox: { confirm },
  ElMessage: { success, error },
}))

enableAutoUnmount(afterEach)
const response = (payload: object) => ({ data: { status: true, payload } })
const product: Product = {
  id: 11,
  name: 'DeepSeek 玩偶',
  subtitle: null,
  category: 'DeepSeek',
  price: 100,
  stock: 10,
  sales: 0,
  mainImage: '/images/deepseek.png',
  description: null,
  status: 1,
  createdAt: '2026-12-09T10:00:00',
  updatedAt: '2026-12-09T10:00:00',
}
let total: number
const mountProducts = async () => {
  const wrapper = mount(ProductsView, {
    global: {
      stubs: {
        ElDrawer: {
          props: ['modelValue'],
          template:
            '<aside v-if="modelValue" class="drawer-stub"><slot /><slot name="footer" /></aside>',
        },
        ImageUploader: {
          name: 'ImageUploader',
          props: ['disabled', 'uploading'],
          emits: ['update:uploading'],
          template: '<div class="image-uploader-stub" />',
        },
      },
    },
  })
  await flushPromises()
  return wrapper
}
type Wrapper = Awaited<ReturnType<typeof mountProducts>>
const button = (wrapper: Wrapper, text: string) =>
  wrapper.findAll('button').find((candidate) => candidate.text() === text)!
const editProduct = async (wrapper: Wrapper) => {
  await button(wrapper, '编辑').trigger('click')
  await flushPromises()
}

beforeEach(() => {
  setLocale('zh-CN')
  total = 1
  get.mockReset()
  post.mockReset()
  confirm.mockReset()
  success.mockReset()
  error.mockReset()
  get.mockImplementation(async (url: string, config?: { params: { page: number } }) =>
    url.endsWith('/categories')
      ? response({ categories: ['DeepSeek'] })
      : response({
          products: total > 0 ? [product] : [],
          pagination: { total, currentPage: config?.params.page ?? 1, pageSize: 10, pageCount: 1 },
        }),
  )
  confirm.mockResolvedValue('confirm')
  post.mockResolvedValue(response({}))
})
afterEach(() => setLocale('zh-CN'))

describe('admin product deletion', () => {
  it('shows deletion only when editing and cancels without sending a request', async () => {
    const wrapper = await mountProducts()
    await button(wrapper, '新增商品').trigger('click')
    expect(button(wrapper, '删除商品')).toBeUndefined()
    await button(wrapper, '取消').trigger('click')
    await editProduct(wrapper)
    expect(button(wrapper, '删除商品')).toBeDefined()
    confirm.mockRejectedValueOnce('cancel')

    await button(wrapper, '删除商品').trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalledWith(
      '商品信息和不再使用的图片将被永久删除，确定继续吗？',
      '删除商品：DeepSeek 玩偶',
      expect.objectContaining({ confirmButtonType: 'danger' }),
    )
    expect(post).not.toHaveBeenCalled()
    expect(wrapper.find('.drawer-stub').exists()).toBe(true)
    expect(button(wrapper, '删除商品').attributes('disabled')).toBeUndefined()
    expect(error).not.toHaveBeenCalled()
  })

  it('deletes by ID, closes the editor, and refreshes products and categories', async () => {
    const wrapper = await mountProducts()
    await editProduct(wrapper)
    post.mockImplementationOnce(async () => {
      total = 0
      return response({})
    })
    get.mockClear()

    await button(wrapper, '删除商品').trigger('click')
    await flushPromises()

    expect(post).toHaveBeenCalledExactlyOnceWith('/admin/product/delete', { id: 11 })
    expect(wrapper.find('.drawer-stub').exists()).toBe(false)
    expect(success).toHaveBeenCalledWith('商品已删除')
    expect(get).toHaveBeenCalledWith('/admin/product', expect.any(Object))
    expect(get).toHaveBeenCalledWith('/admin/product/categories')
    expect(wrapper.text()).not.toContain('DeepSeek 玩偶')
  })

  it('returns to the preceding page when deleting the last item on a page', async () => {
    total = 11
    const wrapper = await mountProducts()
    wrapper.findComponent(ElPagination).vm.$emit('update:current-page', 2)
    await flushPromises()
    await editProduct(wrapper)
    post.mockImplementationOnce(async () => {
      total = 10
      return response({})
    })
    get.mockClear()

    await button(wrapper, '删除商品').trigger('click')
    await flushPromises()

    expect(wrapper.findComponent(ElPagination).props('currentPage')).toBe(1)
    expect(get).toHaveBeenCalledWith(
      '/admin/product',
      expect.objectContaining({ params: expect.objectContaining({ page: 1 }) }),
    )
  })

  it.each([false, true])(
    'retains the editor and shows backend failures (HTTP error: %s)',
    async (httpError) => {
      const wrapper = await mountProducts()
      await editProduct(wrapper)
      const message = '文件服务暂不可用，请稍后重试'
      const failure = { status: false, payload: { message } }
      if (httpError) {
        post.mockRejectedValueOnce(
          new AxiosError('Request failed', 'ERR_BAD_RESPONSE', undefined, undefined, {
            status: 503,
            statusText: 'Service Unavailable',
            data: failure,
            headers: {},
            config: { headers: new AxiosHeaders() },
          }),
        )
      } else {
        post.mockResolvedValueOnce({ data: failure })
      }

      await button(wrapper, '删除商品').trigger('click')
      await flushPromises()

      expect(wrapper.find('.drawer-stub').exists()).toBe(true)
      expect(error).toHaveBeenCalledWith(message)
      expect(success).not.toHaveBeenCalled()
      expect(button(wrapper, '删除商品').attributes('disabled')).toBeUndefined()
    },
  )

  it('prevents deletion during uploads and duplicate operations during deletion', async () => {
    const wrapper = await mountProducts()
    await editProduct(wrapper)
    const uploader = wrapper.findComponent({ name: 'ImageUploader' })
    uploader.vm.$emit('update:uploading', true)
    await flushPromises()
    expect(button(wrapper, '删除商品').attributes('disabled')).toBeDefined()
    uploader.vm.$emit('update:uploading', false)
    await flushPromises()

    let complete!: (result: ReturnType<typeof response>) => void
    post.mockImplementationOnce(() => new Promise((resolve) => (complete = resolve)))
    await button(wrapper, '删除商品').trigger('click')
    await flushPromises()
    expect(button(wrapper, '保存').attributes('disabled')).toBeDefined()
    expect(button(wrapper, '取消').attributes('disabled')).toBeDefined()
    expect(uploader.props('disabled')).toBe(true)
    await button(wrapper, '删除商品').trigger('click')
    expect(post).toHaveBeenCalledOnce()
    complete(response({}))
    await flushPromises()
  })

  it('translates deletion confirmation while retaining the product name', async () => {
    const wrapper = await mountProducts()
    await editProduct(wrapper)
    setLocale('en')
    await flushPromises()
    confirm.mockRejectedValueOnce('cancel')
    await button(wrapper, 'Delete product').trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledWith(
      'The product and its unused images will be permanently deleted. Continue?',
      'Delete product: DeepSeek 玩偶',
      expect.objectContaining({ confirmButtonText: 'Delete product', cancelButtonText: 'Cancel' }),
    )
  })
})
