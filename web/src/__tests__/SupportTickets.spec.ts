import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { setLocale } from '@/i18n'
import { useUserStore } from '@/stores/user'
import SupportTicketRequest from '@/components/shop/SupportTicketRequest.vue'
import CustomerChat from '@/components/shop/CustomerChat.vue'
import SupportTicketsView from '@/views/shop/SupportTicketsView.vue'
import { notificationKey, notificationTarget } from '@/utils/notifications'
import type { SupportDetail, SupportTicket } from '@/types/support'
import type { SupportNotification } from '@/types/api'

const { get, post, sendChat } = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  sendChat: vi.fn(),
}))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
vi.mock('@/utils/chat', async (original) => ({
  ...(await original<typeof import('@/utils/chat')>()),
  sendChat,
}))
vi.mock('@/utils/conversation', () => ({
  listConversations: vi.fn(async () => ({
    conversations: [],
    pagination: { currentPage: 1, pageCount: 1 },
  })),
  loadConversation: vi.fn(),
  deleteConversation: vi.fn(),
}))
vi.mock('@/stores/notifications', () => ({
  useNotificationsStore: () => ({ revision: 0, orderRevision: 0 }),
}))
enableAutoUnmount(afterEach)
const response = (payload: object) => ({ data: { status: true, payload } })
const ticket: SupportTicket = {
  id: '10000000-0000-0000-0000-000000000001',
  userId: 7,
  subject: '发货问题',
  orderId: null,
  orderNo: null,
  conversationId: null,
  status: 'WAITING',
  assigneeId: null,
  createdAt: '2026-12-06T12:00:00',
  updatedAt: '2026-12-06T12:00:00',
  resolvedAt: null,
}
const initialDetail: SupportDetail = {
  ticket,
  context: [],
  hasMore: false,
  messages: [
    {
      id: 1,
      ticketId: ticket.id,
      senderType: 'USER',
      senderName: 'buyer',
      content: '请帮我处理发货问题',
      createdAt: ticket.createdAt,
    },
  ],
}
let pinia: Pinia
let detail: SupportDetail
const pagination = { total: 1, currentPage: 1, pageSize: 20, pageCount: 1 }
beforeEach(() => {
  localStorage.clear()
  setLocale('zh-CN')
  pinia = createPinia()
  setActivePinia(pinia)
  useUserStore().login({ token: 'test-user', user: { id: 7, username: 'buyer', role: 'user' } })
  detail = structuredClone(initialDetail)
  get.mockReset()
  post.mockReset()
  sendChat.mockReset()
  get.mockImplementation(async (url: string) => {
    if (url === '/order') return response({ orders: [{ id: 99, orderNo: 'ORDER99' }], pagination })
    if (url.endsWith('/tickets')) return response({ tickets: [detail.ticket], pagination })
    return response(detail)
  })
  post.mockResolvedValue(response({ ticket, message: {} }))
})
afterEach(() => {
  disposePinia(pinia)
  localStorage.clear()
  setLocale('zh-CN')
})
async function routing(admin = false, selected = true) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'index', component: { template: '<p>home</p>' } },
      { path: '/support', name: 'support_tickets', component: SupportTicketsView },
      { path: '/admin/support', name: 'admin_support_tickets', component: SupportTicketsView },
      { path: '/login', name: 'login', component: { template: '<p>login</p>' } },
    ],
  })
  await router.push({
    name: admin ? 'admin_support_tickets' : 'support_tickets',
    query: selected ? { ticketId: ticket.id } : {},
  })
  return router
}
const dialogStub = {
  props: ['modelValue'],
  template: '<section v-if="modelValue"><slot /></section>',
}
async function requestForm(conversationId?: string) {
  const router = await routing(false, false)
  const wrapper = mount(SupportTicketRequest, {
    props: { modelValue: true, conversationId },
    global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
  })
  await flushPromises()
  await wrapper.get('#support-subject').setValue('发货问题')
  await wrapper.get('#support-question').setValue('请人工帮我处理')
  return wrapper
}
describe('human support', () => {
  it('requires guests to sign in before submitting a ticket', async () => {
    useUserStore().logout()
    const router = await routing(false, false)
    const wrapper = mount(SupportTicketRequest, {
      props: { modelValue: true },
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('登录后可提交人工客服工单')
    expect(wrapper.get('a').attributes('href')).toContain('/login')
    expect(post).not.toHaveBeenCalled()
  })
  it('offers human support when a knowledge search returns no valid sources', async () => {
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _delta, options) => {
      options.onSources({ kind: 'knowledge', knowledge: [] })
      return '暂无相关规则依据'
    })
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('咨询商城规则')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    expect(wrapper.get('.chat-bubble .chat-retry').text()).toBe('联系人工客服')
  })
  it('submits directly to Java without using a model and keeps context opt-in', async () => {
    const wrapper = await requestForm('20000000-0000-0000-0000-000000000001')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith(
      '/support/tickets',
      expect.objectContaining({
        subject: '发货问题',
        content: '请人工帮我处理',
        conversationId: undefined,
      }),
    )
    expect(wrapper.emitted('created')?.[0]?.[0]).toEqual(ticket)
    expect(sendChat).not.toHaveBeenCalled()
  })
  it('attaches the selected conversation only after the customer checks the box', async () => {
    const conversationId = '20000000-0000-0000-0000-000000000001',
      wrapper = await requestForm(conversationId)
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({ conversationId })
  })
  it('retries uncertain submissions with the same request and does not allow changing its content', async () => {
    post.mockRejectedValueOnce(new Error('timeout'))
    const wrapper = await requestForm()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('#support-question').attributes('disabled')).toBeDefined()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toEqual(post.mock.calls[1]?.[1])
    expect(post.mock.calls[0]?.[1].requestId).toMatch(/^[0-9a-f-]{36}$/)
  })
  it('opens human support after a model failure and recognizes an explicit transfer request', async () => {
    sendChat.mockRejectedValueOnce(new Error('model offline'))
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('订单出了问题')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    expect(wrapper.find('.chat-bubble .chat-retry').exists()).toBe(true)
    await wrapper.get('[aria-label="联系人工客服"]').trigger('click')
    await flushPromises()
    expect(wrapper.getComponent(SupportTicketRequest).props('modelValue')).toBe(true)
    expect(wrapper.get('#support-question').element).toHaveProperty('value', '订单出了问题')
    wrapper.getComponent(SupportTicketRequest).vm.$emit('update:modelValue', false)
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('转人工')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    expect(sendChat).toHaveBeenCalledTimes(1)
  })
  it('shows human messages distinctly and restores a resolved ticket', async () => {
    detail.ticket.status = 'RESOLVED'
    detail.ticket.assigneeId = 10
    detail.ticket.assigneeName = 'agent'
    detail.messages.push({
      id: 2,
      ticketId: ticket.id,
      senderType: 'STAFF',
      senderName: 'agent',
      content: '我们已经处理好了',
      createdAt: ticket.createdAt,
    })
    const router = await routing(),
      wrapper = mount(SupportTicketsView, { global: { plugins: [pinia, router] } })
    await flushPromises()
    expect(wrapper.text()).toContain('人工客服 · agent')
    expect(wrapper.text()).toContain('我们已经处理好了')
    expect(wrapper.text()).toContain('已解决')
    expect(wrapper.find('.support-reply').exists()).toBe(false)
  })
  it('keeps the same request ID for an uncertain user reply', async () => {
    post.mockRejectedValueOnce(new Error('timeout'))
    const router = await routing(),
      wrapper = mount(SupportTicketsView, { global: { plugins: [pinia, router] } })
    await flushPromises()
    await wrapper.get('#support-reply').setValue('补充信息')
    await wrapper.get('.support-reply').trigger('submit')
    await flushPromises()
    await wrapper.get('.support-reply').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]).toEqual(post.mock.calls[1])
  })
  it('requires claiming before a staff reply and presents a claim conflict', async () => {
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    post.mockRejectedValueOnce({
      isAxiosError: true,
      response: { status: 409, data: { payload: { message: '该工单已由其他管理员接单' } } },
    })
    const router = await routing(true),
      wrapper = mount(SupportTicketsView, {
        props: { admin: true },
        global: { plugins: [pinia, router] },
      })
    await flushPromises()
    expect(wrapper.find('.support-reply').exists()).toBe(false)
    const claim = wrapper.findAll('button').find((button) => button.text() === '接单')!
    await claim.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('该工单已由其他管理员接单')
    expect(post).toHaveBeenCalledWith(`/admin/support/tickets/${ticket.id}/claim`)
  })
  it('discards a late ticket response when the signed-in user changes', async () => {
    let complete!: (value: ReturnType<typeof response>) => void
    get.mockImplementation((url: string) =>
      url.endsWith('/tickets')
        ? Promise.resolve(response({ tickets: [ticket], pagination }))
        : new Promise((resolve) => {
            complete = resolve
          }),
    )
    const router = await routing(),
      wrapper = mount(SupportTicketsView, { global: { plugins: [pinia, router] } })
    await flushPromises()
    useUserStore().logout()
    await flushPromises()
    complete(response(detail))
    await flushPromises()
    expect(wrapper.find('.ticket-card').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('请帮我处理发货问题')
  })
  it('routes user and staff notifications to their ticket without ID collisions', () => {
    const notice: SupportNotification = {
      id: 1,
      type: 'SUPPORT_REPLY',
      ticketId: ticket.id,
      title: '问题',
      content: '人工已回复',
      readAt: null,
      createdAt: ticket.createdAt,
    }
    expect(notificationTarget(notice)).toEqual({
      name: 'support_tickets',
      query: { ticketId: ticket.id },
    })
    expect(notificationTarget({ ...notice, type: 'SUPPORT_TICKET' })).toEqual({
      name: 'admin_support_tickets',
      query: { ticketId: ticket.id },
    })
    expect(notificationKey(notice)).not.toEqual(
      notificationKey({ ...notice, type: 'SUPPORT_TICKET' }),
    )
  })
  it('translates controls while preserving customer messages', async () => {
    setLocale('en')
    const router = await routing(),
      wrapper = mount(SupportTicketsView, { global: { plugins: [pinia, router] } })
    await flushPromises()
    expect(wrapper.text()).toContain('My support tickets')
    expect(wrapper.text()).toContain('请帮我处理发货问题')
  })
})
