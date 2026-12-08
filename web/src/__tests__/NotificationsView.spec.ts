import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { setLocale } from '@/i18n'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import NotificationsView from '@/views/shop/NotificationsView.vue'
import OrderDetailView from '@/views/shop/OrderDetailView.vue'
import ShopHeader from '@/components/shop/ShopHeader.vue'
import ShopLayout from '@/layouts/ShopLayout.vue'
import type {
  Order,
  OrderShipmentNotification,
  ProductNotification,
  UserNotification,
} from '@/types/api'

type MockResponse = { data: { status: boolean; payload: object } }
type ListOptions = {
  params?: { unreadOnly?: boolean; readOnly?: boolean; page?: number; pageSize?: number }
}
type PopupOptions = { title?: string; message?: string; onClick?: () => unknown }

const { get, post, notify } = vi.hoisted(() => ({
  get: vi.fn<(url: string, options?: ListOptions) => Promise<MockResponse>>(),
  post: vi.fn<(url: string, body?: { id?: number; type?: string }) => Promise<MockResponse>>(),
  notify: vi.fn<(options: PopupOptions) => { close: () => void }>(),
}))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElNotification: notify,
}))
enableAutoUnmount(afterEach)

const notification = (id: number, type: ProductNotification['type']): ProductNotification => ({
  id,
  type,
  productId: 11,
  productName: '测试商品',
  productImage: null,
  oldPrice: 100,
  newPrice: type === 'PRICE_DROP' ? 80 : 120,
  readAt: null,
  createdAt: '2026-11-22T12:00:00',
})
const shipmentNotification: OrderShipmentNotification = {
  id: 1,
  type: 'ORDER_SHIPPED',
  orderId: 99,
  orderNo: 'ORDER-99',
  totalAmount: 168.8,
  shippedAt: '2026-11-25T12:30:00',
  readAt: null,
  createdAt: '2026-11-25T12:30:00',
}
const shippedOrder: Order = {
  id: 99,
  orderNo: 'ORDER-99',
  userId: 7,
  totalAmount: 168.8,
  status: 'SHIPPED',
  receiverName: '测试买家',
  receiverPhone: '13900139000',
  receiverAddress: '测试地址',
  remark: null,
  paidAt: '2026-11-25T12:15:00',
  shippedAt: '2026-11-25T12:30:00',
  completedAt: null,
  cancelledAt: null,
  createdAt: '2026-11-25T12:00:00',
  updatedAt: '2026-11-25T12:30:00',
}
const response = (payload: object) => ({ data: { status: true, payload } })
let pinia: Pinia
let items: UserNotification[]

const mountPage = async (header = false, layout = false, navigation = false) => {
  const routes = [
    'index',
    'products',
    'seckill',
    'about',
    'cart',
    'favorites',
    'notifications',
    'orders',
    'profile',
    'admin_dashboard',
    'login',
    'register',
  ].map((name) => ({
    path: name === 'index' ? '/' : `/${name}`,
    name,
    component:
      navigation && name === 'notifications' ? NotificationsView : { template: '<p>page</p>' },
  }))
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      ...routes,
      { path: '/products/:id', name: 'product_detail', component: { template: '<p>product</p>' } },
      {
        path: '/orders/:id',
        name: 'order_detail',
        component: navigation ? OrderDetailView : { template: '<p>order</p>' },
      },
    ],
  })
  await router.push(header ? '/' : '/notifications')
  const component = navigation
    ? { template: '<RouterView />' }
    : layout
      ? ShopLayout
      : header
        ? ShopHeader
        : NotificationsView
  const wrapper = mount(component, {
    attachTo: document.body,
    global: {
      plugins: [pinia, router],
      stubs: { ElImage: true, ElPagination: true },
    },
  })
  await flushPromises()
  return { wrapper: header ? new DOMWrapper(document.body) : wrapper, pageWrapper: wrapper, router }
}

const openDropdown = async (wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper']) => {
  await wrapper.get('.notification-link').trigger('click')
  await vi.waitFor(() => {
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('true')
  })
  await flushPromises()
}

const openDeleteConfirmation = async (
  wrapper: Awaited<ReturnType<typeof mountPage>>['wrapper'],
  index = 0,
) => {
  await wrapper.findAll('.delete-notification')[index]!.trigger('click')
  const body = new DOMWrapper(document.body)
  await vi.waitFor(() => expect(body.find('.el-popconfirm').exists()).toBe(true))
  return body.get('.el-popconfirm')
}

describe('notification center', () => {
  beforeEach(() => {
    localStorage.clear()
    setLocale('zh-CN')
    pinia = createPinia()
    setActivePinia(pinia)
    useUserStore().login({ token: 'test-token', user: { id: 7, username: 'test', role: 'user' } })
    items = [
      notification(1, 'LISTED'),
      notification(2, 'PRICE_DROP'),
      notification(3, 'PRICE_RISE'),
    ]
    get.mockReset()
    post.mockReset()
    notify.mockReset()
    notify.mockReturnValue({ close: vi.fn() })
    get.mockImplementation(async (url: string, options?: ListOptions) => {
      if (url === '/cart') return response({ items: [] })
      if (url === '/order/99') return response({ order: shippedOrder, items: [] })
      const unreadCount = items.filter((item) => item.readAt === null).length
      if (url === '/notification/unread-count') return response({ unreadCount })
      const notifications = options?.params?.unreadOnly
        ? items.filter((item) => item.readAt === null)
        : options?.params?.readOnly
          ? items.filter((item) => item.readAt !== null)
          : items
      const pageSize = options?.params?.pageSize ?? 20
      const pageCount = Math.max(1, Math.ceil(notifications.length / pageSize))
      const currentPage = Math.min(options?.params?.page ?? 1, pageCount)
      return response({
        notifications: notifications
          .slice((currentPage - 1) * pageSize, currentPage * pageSize)
          .map((item) => ({ ...item })),
        unreadCount,
        pagination: { total: notifications.length, pageSize, pageCount, currentPage },
      })
    })
    post.mockImplementation(async (url: string, body?: { id?: number; type?: string }) => {
      if (url === '/notification/read-all')
        items.forEach((item) => {
          item.readAt = '2026-11-22T12:01:00'
        })
      if (url === '/notification/read') {
        const item = items.find(
          (item) =>
            item.id === body?.id &&
            (body?.type === 'ORDER_SHIPPED'
              ? item.type === 'ORDER_SHIPPED'
              : item.type !== 'ORDER_SHIPPED'),
        )
        if (item) item.readAt = '2026-11-22T12:01:00'
      }
      if (url === '/notification/delete')
        items = items.filter((item) => item.id !== body?.id || item.type !== body?.type)
      return response({})
    })
  })
  afterEach(() => {
    useNotificationsStore().stop()
    vi.unstubAllGlobals()
    setLocale('zh-CN')
    disposePinia(pinia)
    document.body.innerHTML = ''
  })

  it('shows relisting, price drop and price rise snapshots', async () => {
    const { wrapper } = await mountPage()
    const cards = wrapper.findAll('.notification-item')
    expect(cards).toHaveLength(3)
    expect(cards[0]?.text()).toContain('商品上架')
    expect(cards[1]?.text()).toContain('降价提醒')
    expect(cards[1]?.get('.notification-prices').text()).toContain('¥100.00')
    expect(cards[1]?.get('.notification-prices').text()).toContain('¥80.00')
    expect(cards[2]?.text()).toContain('涨价提醒')
    expect(cards[2]?.get('.notification-prices').classes()).toContain('price-rise')
  })

  it('puts read notifications first and selects unread using the server count', async () => {
    items[0]!.readAt = '2026-11-22T12:01:00'
    expect(useNotificationsStore().unreadCount).toBe(0)
    const { wrapper } = await mountPage()
    const tabs = wrapper.findAll('.notification-tabs [role="tab"]')
    expect(tabs[0]!.text()).toBe('已读通知')
    expect(tabs[1]!.text()).toContain('未读通知')
    expect(tabs[1]!.attributes('aria-selected')).toBe('true')
    expect(wrapper.findAll('.notification-item')).toHaveLength(2)
    expect(wrapper.findAll('.notification-item.unread')).toHaveLength(2)
    expect(get).toHaveBeenCalledWith('/notification', {
      params: { page: 1, pageSize: 20, unreadOnly: true },
    })
  })

  it('selects read notifications when the server has none unread, even with a stale badge', async () => {
    items.forEach((item) => {
      item.readAt = '2026-11-22T12:01:00'
    })
    useNotificationsStore().unreadCount = 9
    const { wrapper } = await mountPage()
    expect(wrapper.findAll('.notification-tabs [role="tab"]')[0]!.attributes('aria-selected')).toBe(
      'true',
    )
    expect(wrapper.findAll('.notification-item')).toHaveLength(3)
    expect(wrapper.findAll('.notification-item.unread')).toHaveLength(0)
    expect(useNotificationsStore().unreadCount).toBe(0)
  })

  it('preserves a manually selected read filter when new unread notifications arrive', async () => {
    items[0]!.readAt = '2026-11-22T12:01:00'
    const { wrapper } = await mountPage()
    await wrapper.findAll('.notification-tabs [role="tab"]')[0]!.trigger('click')
    await flushPromises()
    items.unshift(notification(4, 'PRICE_DROP'))
    useNotificationsStore().revision += 1
    await flushPromises()
    expect(wrapper.findAll('.notification-tabs [role="tab"]')[0]!.attributes('aria-selected')).toBe(
      'true',
    )
    expect(wrapper.findAll('.notification-item')).toHaveLength(1)
    expect(wrapper.findAll('.notification-item.unread')).toHaveLength(0)
  })

  it.each([false, true])(
    'returns from an order to the appropriate notification tab when lastUnread=%s',
    async (lastUnread) => {
      if (lastUnread) items = [{ ...shipmentNotification }]
      else items.unshift({ ...shipmentNotification })
      const { wrapper, router } = await mountPage(false, false, true)
      await wrapper.get('.view-notification').trigger('click')
      await flushPromises()
      expect(router.currentRoute.value.name).toBe('order_detail')
      expect(router.currentRoute.value.query.from).toBe('notifications')
      expect(wrapper.get('.back-to-notifications').text()).toBe('返回通知页面')
      setLocale('en')
      await flushPromises()
      expect(wrapper.get('.back-to-notifications').text()).toBe('Back to notifications')
      await wrapper.get('.back-to-notifications').trigger('click')
      await flushPromises()
      expect(router.currentRoute.value.name).toBe('notifications')
      const tabs = wrapper.findAll('.notification-tabs [role="tab"]')
      expect(tabs[lastUnread ? 0 : 1]!.attributes('aria-selected')).toBe('true')
      expect(wrapper.findAll('.notification-item')).toHaveLength(lastUnread ? 1 : 3)
    },
  )

  it('keeps the notification return button available when the order cannot be loaded', async () => {
    items = [{ ...shipmentNotification }]
    const original = get.getMockImplementation()!
    get.mockImplementation((url, options) =>
      url === '/order/99'
        ? Promise.resolve({ data: { status: false, payload: { message: '订单不存在' } } })
        : original(url, options),
    )
    const { wrapper, router } = await mountPage(false, false, true)
    await wrapper.get('.view-notification').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('订单不存在')
    await wrapper.get('.back-to-notifications').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('notifications')
  })

  it.each([false, true])(
    'deletes a notification and updates the badge when read=%s',
    async (read) => {
      if (read) items[0]!.readAt = '2026-11-22T12:01:00'
      const { wrapper, router } = await mountPage()
      if (read) {
        await wrapper.findAll('.notification-tabs [role="tab"]')[0]!.trigger('click')
        await flushPromises()
      }
      const confirmation = await openDeleteConfirmation(wrapper)
      expect(confirmation.text()).toContain('确定删除这条通知吗？')
      expect(post).not.toHaveBeenCalled()
      await confirmation.get('.el-button--primary').trigger('click')
      await flushPromises()

      expect(post).toHaveBeenCalledWith('/notification/delete', { id: 1, type: 'LISTED' })
      expect(wrapper.findAll('.notification-item')).toHaveLength(read ? 0 : 2)
      expect(useNotificationsStore().unreadCount).toBe(2)
      expect(router.currentRoute.value.name).toBe('notifications')
    },
  )

  it('leaves notifications intact when deletion is cancelled', async () => {
    const { wrapper } = await mountPage()
    const confirmation = await openDeleteConfirmation(wrapper)
    await confirmation.get('.is-text').trigger('click')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    expect(wrapper.findAll('.notification-item')).toHaveLength(3)
  })

  it('keeps failed deletions visible and shows the failure', async () => {
    const { wrapper } = await mountPage()
    post.mockResolvedValueOnce({ data: { status: false, payload: { message: '删除通知失败' } } })
    const confirmation = await openDeleteConfirmation(wrapper)
    await confirmation.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.notification-item')).toHaveLength(3)
    expect(useNotificationsStore().unreadCount).toBe(3)
    expect(document.body.textContent).toContain('删除通知失败')
    expect(wrapper.get('.delete-notification').attributes('disabled')).toBeUndefined()
  })

  it('deletes only the shipment when product and shipment notification IDs collide', async () => {
    items.unshift({ ...shipmentNotification })
    const { wrapper } = await mountPage()
    await wrapper.findAll('[role="tab"]')[1]!.trigger('click')
    await flushPromises()
    const confirmation = await openDeleteConfirmation(wrapper)
    await confirmation.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/delete', { id: 1, type: 'ORDER_SHIPPED' })
    expect(items.find((item) => item.type === 'LISTED')?.id).toBe(1)
    expect(wrapper.findAll('.notification-item')).toHaveLength(3)
    expect(wrapper.find('[data-icon="truck"]').exists()).toBe(false)
    expect(useNotificationsStore().unreadCount).toBe(3)
  })

  it('returns to the previous page after deleting the last notification on a page', async () => {
    items = Array.from({ length: 21 }, (_, index) => notification(index + 1, 'LISTED'))
    const { wrapper, pageWrapper } = await mountPage()
    pageWrapper.getComponent({ name: 'ElPagination' }).vm.$emit('update:currentPage', 2)
    await flushPromises()
    expect(wrapper.findAll('.notification-item')).toHaveLength(1)
    const confirmation = await openDeleteConfirmation(wrapper)
    await confirmation.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/delete', { id: 21, type: 'LISTED' })
    expect(wrapper.findAll('.notification-item')).toHaveLength(20)
    expect(wrapper.get('el-pagination-stub').attributes('currentpage')).toBe('1')
    expect(wrapper.get('el-pagination-stub').attributes('total')).toBe('20')
  })

  it('translates the deletion confirmation', async () => {
    const { wrapper } = await mountPage()
    setLocale('en')
    await flushPromises()
    const confirmation = await openDeleteConfirmation(wrapper)
    expect(confirmation.text()).toContain('Delete this notification?')
    expect(confirmation.text()).toContain('Cancel')
  })

  it('marks notifications read and updates the unread filter and badge', async () => {
    const { wrapper } = await mountPage()
    await wrapper.findAll('[role="tab"]')[1]?.trigger('click')
    await flushPromises()
    const buttons = wrapper.findAll('.notification-item')[0]!.findAll('button')
    await buttons[1]?.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/read', { id: 1 })
    expect(wrapper.findAll('.notification-item')).toHaveLength(2)
    expect(useNotificationsStore().unreadCount).toBe(2)
    expect(get).toHaveBeenCalledWith('/notification', {
      params: { page: 1, pageSize: 20, unreadOnly: true },
    })
  })

  it('marks all notifications read and keeps their history available', async () => {
    const { wrapper } = await mountPage()
    await wrapper.get('.mark-all-button').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/read-all')
    await wrapper.get('.read-notifications-tab').trigger('click')
    await flushPromises()
    expect(wrapper.find('.mark-all-button').exists()).toBe(false)
    expect(wrapper.findAll('.notification-item')).toHaveLength(3)
    expect(wrapper.findAll('.notification-item.unread')).toHaveLength(0)
    expect(useNotificationsStore().unreadCount).toBe(0)
  })

  it('reads a clicked notification before opening its product', async () => {
    const { wrapper, router } = await mountPage()
    await wrapper.findAll('.notification-item')[1]!.findAll('button')[0]?.trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/read', { id: 2 })
    expect(router.currentRoute.value.name).toBe('product_detail')
    expect(router.currentRoute.value.params.id).toBe('11')
  })

  it('allows retrying failed loads and shows a link to start collecting products', async () => {
    get.mockRejectedValueOnce(new Error('offline'))
    items = []
    const { wrapper } = await mountPage()
    expect(wrapper.get('[role="alert"]').text()).toContain('加载通知失败')
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('暂时没有已读通知')
    expect(wrapper.get('.browse-link').attributes('href')).toBe('/products')
  })

  it.each([false, true])(
    'opens the buyer order and only reads its shipment when header=%s and product IDs collide',
    async (header) => {
      items.unshift({ ...shipmentNotification })
      const { wrapper, router } = await mountPage(header)
      if (header) await openDropdown(wrapper)
      const cards = wrapper.findAll(header ? '.dropdown-notification-item' : '.notification-item')
      expect(cards).toHaveLength(header ? 3 : 4)
      expect(cards[0]!.text()).toContain('已发货')
      expect(cards[0]!.text()).toContain('ORDER-99')
      expect(cards[0]!.find('[data-icon="truck"]').exists()).toBe(true)
      if (header) await cards[0]!.get('.dropdown-product').trigger('click')
      else await cards[0]!.findAll('button')[0]!.trigger('click')
      await flushPromises()
      expect(post).toHaveBeenCalledWith('/notification/read', {
        id: 1,
        type: 'ORDER_SHIPPED',
      })
      expect(router.currentRoute.value.name).toBe('order_detail')
      expect(router.currentRoute.value.params.id).toBe('99')
      expect(items.find((item) => item.type === 'LISTED')?.readAt).toBeNull()
      expect(useNotificationsStore().unreadCount).toBe(3)
    },
  )

  it('marks both shipment and product notifications read and keeps their history', async () => {
    items.unshift({ ...shipmentNotification })
    const { wrapper } = await mountPage()
    await wrapper.get('.mark-all-button').trigger('click')
    await flushPromises()
    await wrapper.get('.read-notifications-tab').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.notification-item')).toHaveLength(4)
    expect(wrapper.findAll('.notification-item.unread')).toHaveLength(0)
    expect(useNotificationsStore().unreadCount).toBe(0)
  })

  it('translates shipment messages and opens the order from its live popup', async () => {
    vi.stubGlobal(
      'WebSocket',
      class {
        static OPEN = 1
        readyState = 0
        close() {}
      },
    )
    items.unshift({ ...shipmentNotification })
    setLocale('en')
    const { router } = await mountPage(false, true)
    useNotificationsStore().latestNotification = { ...shipmentNotification }
    await flushPromises()
    const popup = notify.mock.calls[notify.mock.calls.length - 1]![0]
    expect(popup.title).toBe('Shipped')
    expect(popup.message).toContain('Your order ORDER-99 has shipped')
    await popup.onClick?.()
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/notification/read', { id: 1, type: 'ORDER_SHIPPED' })
    expect(router.currentRoute.value.name).toBe('order_detail')
    expect(router.currentRoute.value.params.id).toBe('99')
  })

  it('opens recent notifications from the aligned toolbar without navigating away', async () => {
    useNotificationsStore().unreadCount = 3
    const { wrapper, router } = await mountPage(true)
    expect(wrapper.find('.language-switch + .notification-link').exists()).toBe(true)
    expect(wrapper.get('.notification-link .el-badge__content').text()).toBe('3')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')
    expect(wrapper.find('.notification-dropdown').exists()).toBe(false)

    await openDropdown(wrapper)

    expect(router.currentRoute.value.name).toBe('index')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('true')
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    expect(wrapper.get('.notification-dropdown').text()).toContain('3 条未读')
    expect(get).toHaveBeenCalledWith('/notification', {
      params: { page: 1, pageSize: 3, unreadOnly: true, readOnly: false },
    })
  })

  it('filters unread notifications and marks one read while keeping the dropdown open', async () => {
    const { wrapper, router } = await mountPage(true)
    await openDropdown(wrapper)
    await wrapper.findAll('.dropdown-tabs [role="tab"]')[1]?.trigger('click')
    await flushPromises()
    await wrapper.get('.dropdown-mark-read').trigger('click')
    await flushPromises()

    expect(post).toHaveBeenCalledWith('/notification/read', { id: 1 })
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(2)
    expect(wrapper.get('.notification-link .el-badge__content').text()).toBe('2')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('true')
    expect(router.currentRoute.value.name).toBe('index')
  })

  it('limits both dropdown tabs to three messages without truncating the unread badge', async () => {
    items = [1, 2, 3, 4, 5].map((id) => notification(id, 'PRICE_DROP'))
    items.push(
      ...[6, 7, 8, 9].map((id) => ({
        ...notification(id, 'LISTED'),
        readAt: '2026-11-22T12:01:00',
      })),
    )
    const { wrapper } = await mountPage(true)
    await openDropdown(wrapper)
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    expect(wrapper.get('.notification-link .el-badge__content').text()).toBe('5')
    expect(wrapper.find('.dropdown-tabs .dropdown-read-all').exists()).toBe(true)
    await wrapper.findAll('.dropdown-tabs [role="tab"]')[0]!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    expect(wrapper.findAll('.dropdown-notification-item.unread')).toHaveLength(0)
    expect(wrapper.find('.dropdown-read-all').exists()).toBe(false)
    expect(get).toHaveBeenCalledWith('/notification', {
      params: { page: 1, pageSize: 3, unreadOnly: false, readOnly: true },
    })
  })

  it('marks all dropdown notifications read and preserves their history', async () => {
    const { wrapper } = await mountPage(true)
    await openDropdown(wrapper)
    await wrapper.get('.dropdown-read-all').trigger('click')
    await flushPromises()

    expect(post).toHaveBeenCalledWith('/notification/read-all')
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(0)
    await wrapper.findAll('.dropdown-tabs [role="tab"]')[0]!.trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    expect(wrapper.findAll('.dropdown-notification-item.unread')).toHaveLength(0)
    expect(useNotificationsStore().unreadCount).toBe(0)
    expect(wrapper.find('.dropdown-read-all').exists()).toBe(false)
  })

  it('marks a dropdown notification read before opening its product and closes the dropdown', async () => {
    const { wrapper, router } = await mountPage(true)
    await openDropdown(wrapper)
    await wrapper.findAll('.dropdown-product')[1]?.trigger('click')
    await flushPromises()

    expect(post).toHaveBeenCalledWith('/notification/read', { id: 2 })
    expect(router.currentRoute.value.name).toBe('product_detail')
    expect(router.currentRoute.value.params.id).toBe('11')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')
  })

  it('keeps a failed read notification visible without opening its product', async () => {
    const { wrapper, router } = await mountPage(true)
    await openDropdown(wrapper)
    post.mockRejectedValueOnce(new Error('标记已读失败'))
    await wrapper.get('.dropdown-product').trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.name).toBe('index')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('true')
    expect(wrapper.findAll('.dropdown-notification-item.unread')).toHaveLength(3)
  })

  it('refreshes the dropdown after a live notification and avoids loading lists while closed', async () => {
    const { wrapper } = await mountPage(true)
    const store = useNotificationsStore()
    get.mockClear()
    store.revision += 1
    await flushPromises()
    expect(get).not.toHaveBeenCalled()

    await openDropdown(wrapper)
    items.unshift({ ...notification(4, 'PRICE_DROP'), productName: '刚降价的玩偶' })
    store.revision += 1
    await flushPromises()

    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    expect(wrapper.get('.notification-dropdown').text()).toContain('刚降价的玩偶')
  })

  it('shows a sign-in prompt without requesting private notifications for guests', async () => {
    useUserStore().logout()
    const { wrapper, router } = await mountPage(true)
    get.mockClear()
    await openDropdown(wrapper)

    expect(wrapper.get('.dropdown-login').text()).toContain('登录后查看消息通知')
    expect(get).not.toHaveBeenCalled()
    await wrapper.get('.dropdown-login a').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.redirect).toBe('/')
  })

  it('discards a delayed notification response after logging out', async () => {
    let complete!: (result: MockResponse) => void
    const original = get.getMockImplementation()!
    get.mockImplementation((url, options) =>
      url === '/notification'
        ? new Promise((resolve) => {
            complete = resolve
          })
        : original(url, options),
    )
    const { wrapper } = await mountPage(true)
    await openDropdown(wrapper)
    expect(wrapper.get('[role="status"]').text()).toContain('正在加载通知')

    useUserStore().logout()
    complete(response({ notifications: items }))
    await flushPromises()
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')
    await openDropdown(wrapper)
    expect(wrapper.find('.dropdown-login').exists()).toBe(true)
    expect(wrapper.find('.dropdown-notification-item').exists()).toBe(false)
  })

  it('retries failed dropdown loads and opens the full notification history from its footer', async () => {
    const original = get.getMockImplementation()!
    let fail = true
    get.mockImplementation(async (url, options) => {
      if (url === '/notification' && fail) {
        fail = false
        throw new Error('offline')
      }
      return original(url, options)
    })
    const { wrapper, router } = await mountPage(true)
    await openDropdown(wrapper)
    expect(wrapper.get('.dropdown-error').text()).toContain('加载通知失败')
    await wrapper.get('.dropdown-error button').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.dropdown-notification-item')).toHaveLength(3)
    await wrapper.get('.dropdown-view-all').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('notifications')
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')
  })

  it('closes the dropdown with Escape or a click outside', async () => {
    const { wrapper } = await mountPage(true)
    await openDropdown(wrapper)
    await wrapper.get('.notification-dropdown').trigger('keydown', { key: 'Escape' })
    await flushPromises()
    expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')

    await openDropdown(wrapper)
    await wrapper.get('.logo-link').trigger('pointerdown')
    await wrapper.get('.logo-link').trigger('click')
    await vi.waitFor(() => {
      expect(wrapper.get('.notification-link').attributes('aria-expanded')).toBe('false')
    })
  })

  it('translates the open notification dropdown without translating product data', async () => {
    const { wrapper } = await mountPage(true)
    await openDropdown(wrapper)
    setLocale('en')
    await flushPromises()

    expect(wrapper.get('.dropdown-heading').text()).toContain('3 unread')
    expect(wrapper.get('.dropdown-read-all').text()).toBe('Mark all as read')
    expect(wrapper.get('.dropdown-view-all').text()).toContain('View all notifications')
    expect(wrapper.get('.dropdown-product-name').text()).toBe('测试商品')
  })
})
