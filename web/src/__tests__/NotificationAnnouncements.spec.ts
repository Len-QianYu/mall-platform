import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElInput, ElRadioGroup, ElSelect } from 'element-plus'
import { setLocale } from '@/i18n'
import { useUserStore, type UserRole } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import NotificationPublisher from '@/components/shop/NotificationPublisher.vue'
import NotificationsView from '@/views/shop/NotificationsView.vue'
import type { AnnouncementNotification } from '@/types/api'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
enableAutoUnmount(afterEach)
let pinia: Pinia
const response = (payload: object) => ({ data: { status: true, payload } })
const announcement: AnnouncementNotification = {
  id: 42,
  type: 'ANNOUNCEMENT',
  title: '维护公告',
  content: '第一行\n第二行',
  readAt: null,
  createdAt: '2026-12-06T12:00:00',
  senderId: 7,
  senderUsername: 'admin_raw',
  senderName: '管理员张三',
  audience: 'INDIVIDUAL',
  recipientUsername: 'buyer_raw',
  recipientName: '接收人李四',
}
const login = (role: UserRole) =>
  useUserStore().login({ token: `${role}-token`, user: { id: 7, username: 'account', role } })

beforeEach(() => {
  localStorage.clear()
  setLocale('zh-CN')
  pinia = createPinia()
  setActivePinia(pinia)
  login('admin')
  get.mockReset().mockImplementation(async (url: string) => {
    if (url.endsWith('/recipients'))
      return response({
        recipients: [{ id: 8, username: 'buyer_raw', name: '接收人李四', role: 'user' }],
      })
    if (url.endsWith('/unread-count')) return response({ unreadCount: 1 })
    return response({
      notifications: [announcement],
      unreadCount: 1,
      pagination: { total: 1, pageSize: 20, pageCount: 1, currentPage: 1 },
    })
  })
  post.mockReset().mockResolvedValue(response({ recipientCount: 3 }))
})
afterEach(() => {
  useNotificationsStore().stop()
  disposePinia(pinia)
  document.body.innerHTML = ''
})

const mountPublisher = () =>
  mount(NotificationPublisher, { attachTo: document.body, global: { plugins: [pinia] } })
const fillPublication = async (wrapper: ReturnType<typeof mountPublisher>) => {
  await wrapper.get('.publish-notification').trigger('click')
  await flushPromises()
  const inputs = wrapper.findAllComponents(ElInput)
  await inputs[0]!.setValue('  维护公告  ')
  await inputs[1]!.setValue('  今晚维护\n请提前保存  ')
}
const confirmPublication = async () => {
  await new DOMWrapper(document.body).get('.confirm-publish').trigger('click')
  await flushPromises()
}

describe('announcement publication', () => {
  it.each(['admin', 'super_admin'] as const)(
    'defaults to broadcast and publishes for %s',
    async (role) => {
      login(role)
      const wrapper = mountPublisher()
      await fillPublication(wrapper)
      expect(wrapper.getComponent(ElRadioGroup).props('modelValue')).toBe('GROUP')
      expect(wrapper.findComponent(ElSelect).exists()).toBe(false)
      await confirmPublication()
      expect(post).toHaveBeenCalledWith('/admin/notification/publish', {
        title: '维护公告',
        content: '今晚维护\n请提前保存',
        audience: 'GROUP',
      })
      expect(wrapper.emitted('published')).toHaveLength(1)
    },
  )

  it('searches recipients and sends only to the selected account', async () => {
    const wrapper = mountPublisher()
    await fillPublication(wrapper)
    await wrapper.findAll('input[type="radio"]')[1]!.setValue(true)
    await flushPromises()
    const select = wrapper.getComponent(ElSelect)
    await select.props('remoteMethod')!('buyer')
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/notification/recipients', {
      params: { keyword: 'buyer' },
    })
    select.vm.$emit('update:modelValue', [8])
    await flushPromises()
    await confirmPublication()
    expect(post).toHaveBeenCalledWith('/admin/notification/publish', {
      title: '维护公告',
      content: '今晚维护\n请提前保存',
      audience: 'INDIVIDUAL',
      recipientIds: [8],
    })
  })

  it('requires a recipient for individual delivery and keeps form content after a server error', async () => {
    const wrapper = mountPublisher()
    await fillPublication(wrapper)
    await wrapper.findAll('input[type="radio"]')[1]!.setValue(true)
    await confirmPublication()
    expect(post).not.toHaveBeenCalled()
    expect(new DOMWrapper(document.body).get('[role="alert"]').text()).toBe('请选择具体接收人')
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', [8])
    post.mockResolvedValue({ data: { status: false, payload: { message: '接收人已禁用' } } })
    await confirmPublication()
    expect(new DOMWrapper(document.body).get('[role="alert"]').text()).toBe('接收人已禁用')
    expect(wrapper.findAllComponents(ElInput)[0]!.props('modelValue')).toBe('  维护公告  ')
    expect(wrapper.emitted('published')).toBeUndefined()
  })

  it('publishes one notification to several selected recipients', async () => {
    const wrapper = mountPublisher()
    await fillPublication(wrapper)
    await wrapper.findAll('input[type="radio"]')[1]!.setValue(true)
    await flushPromises()
    const select = wrapper.getComponent(ElSelect)
    expect(select.props('multiple')).toBe(true)
    select.vm.$emit('update:modelValue', [8, 9])
    await flushPromises()
    await confirmPublication()
    expect(post).toHaveBeenCalledWith('/admin/notification/publish', {
      title: '维护公告',
      content: '今晚维护\n请提前保存',
      audience: 'INDIVIDUAL',
      recipientIds: [8, 9],
    })
  })

  it('does not submit empty fields or show publication controls for ordinary accounts', async () => {
    const wrapper = mountPublisher()
    await wrapper.get('.publish-notification').trigger('click')
    await flushPromises()
    await confirmPublication()
    expect(post).not.toHaveBeenCalled()
    expect(new DOMWrapper(document.body).get('[role="alert"]').text()).toBe('请填写通知标题和内容')
    login('user')
    await flushPromises()
    expect(wrapper.find('.publish-notification').exists()).toBe(false)
  })
})

describe('announcement inbox', () => {
  it.each(['user', 'admin', 'super_admin'] as const)(
    'renders content and protects sender metadata for %s',
    async (role) => {
      login(role)
      const admin = role !== 'user'
      const router = createRouter({
        history: createMemoryHistory(),
        routes: [{ path: '/', component: { template: '<p />' } }],
      })
      await router.push('/')
      const wrapper = mount(NotificationsView, {
        props: { admin },
        attachTo: document.body,
        global: { plugins: [pinia, router], stubs: { ElPagination: true } },
      })
      await flushPromises()
      expect(wrapper.get('.notification-item').text()).toContain('维护公告')
      expect(wrapper.get('.notification-description').text()).toBe('第一行\n第二行')
      expect(wrapper.find('.notification-prices').exists()).toBe(false)
      expect(wrapper.find('.view-notification').exists()).toBe(false)
      expect(wrapper.find('.refresh-button').exists()).toBe(false)
      expect(wrapper.find('.announcement-delivery').exists()).toBe(admin)
      if (admin) {
        expect(wrapper.get('.announcement-delivery').text()).toContain('管理员张三 (admin_raw)')
        expect(wrapper.get('.announcement-delivery').text()).toContain('接收人李四 (buyer_raw)')
      } else {
        expect(wrapper.text()).not.toContain('admin_raw')
        expect(wrapper.text()).not.toContain('buyer_raw')
      }
      await wrapper.get('.mark-read-button').trigger('click')
      await flushPromises()
      expect(post).toHaveBeenCalledWith(admin ? '/admin/notification/read' : '/notification/read', {
        id: 42,
        type: 'ANNOUNCEMENT',
      })
    },
  )
})
