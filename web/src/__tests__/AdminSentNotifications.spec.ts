import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElInput } from 'element-plus'
import { setLocale } from '@/i18n'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import SentNotificationsView from '@/views/admin/SentNotificationsView.vue'
import NotificationsView from '@/views/shop/NotificationsView.vue'
import type { SentAnnouncementNotification } from '@/types/api'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
enableAutoUnmount(afterEach)
let pinia: Pinia
let items: SentAnnouncementNotification[]
const response = (payload: object) => ({ data: { status: true, payload } })
const publication = (audience: 'GROUP' | 'INDIVIDUAL'): SentAnnouncementNotification => ({
  batchId: audience,
  title: audience === 'GROUP' ? '群发维护公告' : '指定账号通知',
  content: '第一行\n第二行',
  audience,
  senderUsername: 'admin_raw',
  senderName: '管理员张三',
  recipientCount: audience === 'GROUP' ? 12 : 2,
  recipients:
    audience === 'GROUP'
      ? []
      : [
          { id: 8, username: 'buyer_one', name: '李四' },
          { id: 9, username: 'buyer_two', name: '王五' },
        ],
  createdAt: '2026-12-06T12:00:00',
})
const listResponse = (selected: SentAnnouncementNotification[]) =>
  response({
    notifications: selected,
    pagination: { total: selected.length, pageSize: 20, currentPage: 1, pageCount: 1 },
  })

beforeEach(() => {
  localStorage.clear()
  setLocale('zh-CN')
  pinia = createPinia()
  setActivePinia(pinia)
  useUserStore().login({
    token: 'admin-token',
    user: { id: 7, username: 'admin_raw', role: 'admin' },
  })
  items = [publication('GROUP'), publication('INDIVIDUAL')]
  get
    .mockReset()
    .mockImplementation(async (url: string, options?: { params?: { audience?: string } }) => {
      if (url === '/admin/notification/sent')
        return listResponse(
          items.filter(
            (item) => !options?.params?.audience || item.audience === options.params.audience,
          ),
        )
      if (url.endsWith('/unread-count')) return response({ unreadCount: 0 })
      return response({
        notifications: [],
        unreadCount: 0,
        pagination: { total: 0, pageSize: 20, currentPage: 1, pageCount: 1 },
      })
    })
  post.mockReset().mockResolvedValue(response({ recipientCount: 12 }))
})
afterEach(() => {
  useNotificationsStore().stop()
  disposePinia(pinia)
  document.body.innerHTML = ''
})

const mountPage = async (path = '/admin/notifications/sent') => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      {
        path: '/admin/notifications',
        name: 'admin_notifications',
        component: NotificationsView,
        props: { admin: true },
      },
      {
        path: '/admin/notifications/sent',
        name: 'admin_sent_notifications',
        component: SentNotificationsView,
      },
      { path: '/admin/orders', name: 'admin_orders', component: { template: '<p />' } },
    ],
  })
  await router.push(path)
  const wrapper = mount(
    { template: '<RouterView />' },
    {
      attachTo: document.body,
      global: { plugins: [pinia, router], stubs: { ElPagination: true } },
    },
  )
  await flushPromises()
  return { wrapper, router }
}

describe('admin sent notifications', () => {
  it.each(['admin', 'super_admin'] as const)(
    'shows broadcast counts and every selected recipient for %s',
    async (role) => {
      useUserStore().updateUser({ role })
      const { wrapper } = await mountPage()
      const cards = wrapper.findAll('.sent-notification-item')
      expect(cards).toHaveLength(2)
      expect(cards[0]!.text()).toContain('群发维护公告')
      expect(cards[0]!.get('.sent-recipients').text()).toContain('群发 · 共 12 个接收人')
      expect(cards[1]!.get('.sent-recipients').text()).toContain('李四 (buyer_one)')
      expect(cards[1]!.get('.sent-recipients').text()).toContain('王五 (buyer_two)')
      expect(cards[1]!.get('.sent-recipients').text()).toContain('共 2 个接收人')
      expect(cards[0]!.get('.sent-content').text()).toBe('第一行\n第二行')
      expect(wrapper.get('.sent-notifications-link').attributes('aria-current')).toBe('page')
      expect(wrapper.find('.refresh-button').exists()).toBe(false)
      expect(wrapper.find('.mark-all-button').exists()).toBe(false)
    },
  )

  it('opens sent history from the inbox and returns through the notification navigation', async () => {
    const { wrapper, router } = await mountPage('/admin/notifications')
    await wrapper.get('.sent-notifications-link').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_sent_notifications')
    expect(wrapper.findAll('.sent-notification-item')).toHaveLength(2)
    await wrapper.get('.read-notifications-tab').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_notifications')
  })

  it('filters sent records by broadcast or selected recipients', async () => {
    const { wrapper } = await mountPage()
    const filters = wrapper.findAll('.sent-filters [role="tab"]')
    await filters[1]!.trigger('click')
    await flushPromises()
    expect(get).toHaveBeenLastCalledWith('/admin/notification/sent', {
      params: { page: 1, pageSize: 20, audience: 'GROUP' },
    })
    expect(wrapper.findAll('.sent-notification-item')).toHaveLength(1)
    expect(wrapper.get('.sent-notification-item').text()).toContain('群发维护公告')
    await filters[2]!.trigger('click')
    await flushPromises()
    expect(get).toHaveBeenLastCalledWith('/admin/notification/sent', {
      params: { page: 1, pageSize: 20, audience: 'INDIVIDUAL' },
    })
    expect(wrapper.get('.sent-notification-item').text()).toContain('指定账号通知')
  })

  it('shows the newly published record and returns to all sent notifications', async () => {
    const { wrapper } = await mountPage()
    await wrapper.findAll('.sent-filters [role="tab"]')[2]!.trigger('click')
    await flushPromises()
    await wrapper.get('.publish-notification').trigger('click')
    await flushPromises()
    const inputs = wrapper.findAllComponents(ElInput)
    await inputs[0]!.setValue('最新公告')
    await inputs[1]!.setValue('新内容')
    post.mockImplementation(async () => {
      items.unshift({
        ...publication('GROUP'),
        batchId: 'new-batch',
        title: '最新公告',
        content: '新内容',
      })
      return response({ recipientCount: 12 })
    })
    await new DOMWrapper(document.body).get('.confirm-publish').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.sent-notification-item')).toHaveLength(3)
    expect(wrapper.get('.sent-notification-item').text()).toContain('最新公告')
    expect(wrapper.findAll('.sent-filters [role="tab"]')[0]!.attributes('aria-selected')).toBe(
      'true',
    )
  })

  it('lets a failed list request be retried', async () => {
    const original = get.getMockImplementation()!
    let failed = false
    get.mockImplementation((url, options) => {
      if (url === '/admin/notification/sent' && !failed) {
        failed = true
        return Promise.reject(new Error('offline'))
      }
      return original(url, options)
    })
    const { wrapper } = await mountPage()
    expect(wrapper.get('[role="alert"]').text()).toContain('加载已发送通知失败')
    await wrapper.get('[role="alert"] button').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.sent-notification-item')).toHaveLength(2)
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  })

  it('does not expose the previous account history after switching accounts', async () => {
    let finish!: (value: ReturnType<typeof listResponse>) => void
    const original = get.getMockImplementation()!
    get.mockImplementation((url, options) =>
      url === '/admin/notification/sent'
        ? new Promise((resolve) => {
            finish = resolve
          })
        : original(url, options),
    )
    const { wrapper } = await mountPage()
    get.mockResolvedValue(listResponse([]))
    useUserStore().login({
      token: 'second-token',
      user: { id: 10, username: 'second', role: 'admin' },
    })
    await flushPromises()
    finish(listResponse(items))
    await flushPromises()
    expect(wrapper.find('.sent-notification-item').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('admin_raw')
  })
})
