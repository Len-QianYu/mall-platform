import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import AdminOrderPreview from '@/components/admin/AdminOrderPreview.vue'
import { useAdminOrderPreviewStore } from '@/stores/adminOrderPreview'
import { useUserStore } from '@/stores/user'
import { setLocale } from '@/i18n'

const { get } = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post: vi.fn() } }))
enableAutoUnmount(afterEach)
let pinia: Pinia
const response = (id: number) => ({
  data: {
    status: true,
    payload: {
      order: {
        id,
        orderNo: `ORDER-${id}`,
        userId: 7,
        status: 'PENDING_PAYMENT',
        totalAmount: 168,
        receiverName: '买家',
        receiverPhone: '13800138000',
        receiverAddress: '测试地址',
        createdAt: '2026-12-08T12:00:00',
      },
      items: [],
    },
  },
})
beforeEach(() => {
  setLocale('zh-CN')
  pinia = createPinia()
  setActivePinia(pinia)
  useUserStore().login({ token: 'staff', user: { id: 10, username: 'staff', role: 'admin' } })
  get.mockReset().mockImplementation(async (url: string) => response(Number(url.split('/').pop())))
})
afterEach(() => {
  disposePinia(pinia)
  localStorage.clear()
})
async function page() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/admin/support', component: { template: '<p />' } }],
  })
  await router.push('/admin/support?ticketId=selected-ticket')
  const wrapper = mount(AdminOrderPreview, {
    global: {
      plugins: [pinia, router],
      stubs: {
        ElDrawer: {
          props: ['modelValue'],
          template: '<section v-if="modelValue"><slot /></section>',
        },
        ElDialog: true,
      },
    },
  })
  return { wrapper, router, preview: useAdminOrderPreviewStore() }
}
describe('admin order preview', () => {
  it('opens and closes an order while preserving the current page and query', async () => {
    const { wrapper, router, preview } = await page()
    preview.open(42)
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/order/42')
    expect(wrapper.get('.detail-order-number').text()).toBe('ORDER-42')
    expect(router.currentRoute.value.fullPath).toBe('/admin/support?ticketId=selected-ticket')
    preview.close()
    await flushPromises()
    expect(wrapper.find('.detail-order-number').exists()).toBe(false)
    expect(router.currentRoute.value.fullPath).toBe('/admin/support?ticketId=selected-ticket')
  })
  it('discards late responses after switching orders or signing out', async () => {
    let complete!: (value: ReturnType<typeof response>) => void
    get.mockImplementation((url: string) =>
      url === '/admin/order/42'
        ? new Promise((resolve) => {
            complete = resolve
          })
        : Promise.resolve(response(43)),
    )
    const { wrapper, preview } = await page()
    preview.open(42)
    await flushPromises()
    preview.open(43)
    await flushPromises()
    complete(response(42))
    await flushPromises()
    expect(wrapper.get('.detail-order-number').text()).toBe('ORDER-43')
    useUserStore().logout()
    await flushPromises()
    expect(preview.visible).toBe(false)
    expect(wrapper.find('.detail-order-number').exists()).toBe(false)
  })
  it('retries a failed detail request in the same page', async () => {
    get.mockResolvedValueOnce({ data: { status: false, payload: { message: '订单暂不可用' } } })
    const { wrapper, router, preview } = await page()
    preview.open(42)
    await flushPromises()
    expect(wrapper.text()).toContain('订单暂不可用')
    await wrapper.get('.order-detail-error button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.detail-order-number').text()).toBe('ORDER-42')
    expect(router.currentRoute.value.path).toBe('/admin/support')
  })
  it('does not open private admin details for a normal user or an invalid ID', () => {
    const preview = useAdminOrderPreviewStore()
    expect(preview.open(0)).toBe(false)
    expect(preview.open(Number.NaN)).toBe(false)
    useUserStore().login({ token: 'buyer', user: { id: 7, username: 'buyer', role: 'user' } })
    expect(preview.open(42)).toBe(false)
    expect(get).not.toHaveBeenCalled()
  })
})
