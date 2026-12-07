import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { setLocale } from '@/i18n'
import { useUserStore } from '@/stores/user'
import SupportTicketRequest from '@/components/shop/SupportTicketRequest.vue'
import CustomerChat from '@/components/shop/CustomerChat.vue'
import SupportTicketsView from '@/views/shop/SupportTicketsView.vue'
import HumanSupportChat from '@/components/shop/HumanSupportChat.vue'
import { ElSelect } from 'element-plus'
import { useNotificationsStore } from '@/stores/notifications'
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
vi.mock('@/stores/notifications', async () => {
  const { reactive } = await import('vue')
  const state = reactive({
    revision: 0,
    orderRevision: 0,
    supportRevision: 0,
    latestSupportTicketId: '',
    connected: true,
  })
  return { useNotificationsStore: () => state }
})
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
  Object.assign(useNotificationsStore(), {
    revision: 0,
    orderRevision: 0,
    supportRevision: 0,
    latestSupportTicketId: '',
    connected: true,
  })
  get.mockImplementation(async (url: string) => {
    if (url === '/order')
      return response({
        orders: [
          {
            id: 99,
            orderNo: 'ORDER99',
            status: 'PAID',
            totalAmount: 258,
            createdAt: ticket.createdAt,
            items: [
              {
                id: 1,
                productName: 'DeepSeek 玩偶',
                productImage: '/images/deepseek.png',
                quantity: 2,
                unitPrice: 129,
              },
            ],
          },
        ],
        pagination,
      })
    if (url.endsWith('/tickets')) return response({ tickets: [detail.ticket], pagination })
    return response(structuredClone(detail))
  })
  post.mockResolvedValue(response({ ticket, message: {} }))
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllEnvs()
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
  it('shows order products, quantity, amount and status when linking an order', async () => {
    const wrapper = await requestForm()
    expect(
      wrapper.getComponent(ElSelect).findAllComponents({ name: 'ElOption' })[0]?.props('label'),
    ).toContain('DeepSeek 玩偶')
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', 99)
    await flushPromises()
    expect(wrapper.get('.selected-order').text()).toContain('DeepSeek 玩偶')
    expect(wrapper.get('.selected-order').text()).toContain('× 2')
    expect(wrapper.get('.selected-order').text()).toContain('¥258.00')
    expect(wrapper.get('.selected-order').text()).toContain('已支付')
    expect(wrapper.get('.selected-order img').attributes('src')).toContain('/images/deepseek.png')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({ orderId: 99 })
  })
  it('starts human chat in the current window and sends messages without calling the model', async () => {
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="联系人工客服"]').trigger('click')
    await flushPromises()
    await wrapper.get('#support-subject').setValue('人工帮助')
    await wrapper.get('#support-question').setValue('请帮我处理')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(router.currentRoute.value.query.ticketId).toBeUndefined()
    expect(wrapper.get('#customer-chat-title').text()).toBe('人工客服')
    expect(wrapper.find('.chat-composer').exists()).toBe(false)
    post.mockImplementation(async (url: string, fields: { content: string }) => {
      detail.messages.push({
        id: 2,
        ticketId: ticket.id,
        senderType: 'USER',
        senderName: 'buyer',
        content: fields.content,
        createdAt: ticket.createdAt,
      })
      return response({ message: {} })
    })
    await wrapper.get('#human-support-input').setValue('我想确认发货时间')
    await wrapper.get('.human-composer').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith(
      `/support/tickets/${ticket.id}/reply`,
      expect.objectContaining({ content: '我想确认发货时间' }),
    )
    expect(wrapper.get('.human-messages').text()).toContain('我想确认发货时间')
    expect(sendChat).not.toHaveBeenCalled()
  })
  it('renders incoming staff replies immediately and receives customer messages in the staff page', async () => {
    const router = await routing()
    const wrapper = mount(HumanSupportChat, {
      props: { ticketId: ticket.id, active: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    detail.ticket.status = 'IN_PROGRESS'
    detail.ticket.assigneeName = 'agent'
    detail.ticket.assigneeId = 10
    detail.messages.push({
      id: 2,
      ticketId: ticket.id,
      senderType: 'STAFF',
      senderName: 'agent',
      content: '您好，我正在为您处理',
      createdAt: ticket.createdAt,
    })
    const notifications = useNotificationsStore()
    notifications.latestSupportTicketId = ticket.id
    notifications.supportRevision += 1
    await flushPromises()
    expect(wrapper.get('.human-messages').text()).toContain('您好，我正在为您处理')
    expect(wrapper.get('.human-status').text()).toContain('agent')
    wrapper.unmount()
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    const staffRouter = await routing(true)
    const staffView = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, staffRouter] },
    })
    await flushPromises()
    detail.messages.push({
      id: 3,
      ticketId: ticket.id,
      senderType: 'USER',
      senderName: 'buyer',
      content: '谢谢，还有一个问题',
      createdAt: ticket.createdAt,
    })
    notifications.supportRevision += 1
    await flushPromises()
    expect(staffView.get('.support-messages').text()).toContain('谢谢，还有一个问题')
  })
  it('stops an AI generation when switching to human chat and restores the human conversation after reload', async () => {
    const router = await routing(false, false)
    let finish!: (text: string) => void
    sendChat.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('咨询问题')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    const signal = sendChat.mock.calls[0]?.[2] as AbortSignal
    wrapper.getComponent(SupportTicketRequest).vm.$emit('created', ticket)
    await flushPromises()
    expect(signal.aborted).toBe(true)
    finish('不应混入人工对话的 AI 回复')
    await flushPromises()
    expect(wrapper.get('.human-conversation').text()).not.toContain('不应混入人工对话')
    wrapper.unmount()
    const restored = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await restored.get('.chat-launcher').trigger('click')
    await flushPromises()
    expect(restored.get('#customer-chat-title').text()).toBe('人工客服')
    expect(restored.get('.human-messages').text()).toContain('请帮我处理发货问题')
  })
  it('synchronizes replies while the realtime connection is recovering', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    useNotificationsStore().connected = false
    const router = await routing()
    const wrapper = mount(HumanSupportChat, {
      props: { ticketId: ticket.id, active: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    detail.messages.push({
      id: 2,
      ticketId: ticket.id,
      senderType: 'STAFF',
      senderName: 'agent',
      content: '断线期间的回复',
      createdAt: ticket.createdAt,
    })
    await vi.advanceTimersByTimeAsync(5000)
    await flushPromises()
    expect(wrapper.get('.human-messages').text()).toContain('断线期间的回复')
    await wrapper.setProps({ active: false })
    get.mockClear()
    await vi.advanceTimersByTimeAsync(5000)
    expect(get).not.toHaveBeenCalled()
  })
  it('ignores a delayed human conversation response after an account change', async () => {
    let finish!: (data: ReturnType<typeof response>) => void
    get.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const router = await routing()
    const wrapper = mount(HumanSupportChat, {
      props: { ticketId: ticket.id, active: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    useUserStore().logout()
    await flushPromises()
    finish(response(detail))
    await flushPromises()
    expect(wrapper.get('.human-messages').text()).not.toContain('请帮我处理发货问题')
  })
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
  it.each([false, true])(
    'shows the ticket participants and each sender avatar (admin=%s)',
    async (admin) => {
      vi.stubEnv('APP_BASE_URL', 'https://mall.example')
      if (admin)
        useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
      Object.assign(detail.ticket, {
        requesterUsername: 'buyer',
        requesterAvatarUrl: '/avatars/buyer.png',
        assigneeId: 10,
        assigneeName: 'agent',
        assigneeAvatarUrl: '/avatars/agent.png',
        status: 'IN_PROGRESS',
      })
      detail.messages[0]!.senderAvatarUrl = '/avatars/buyer.png'
      detail.messages.push(
        {
          id: 2,
          ticketId: ticket.id,
          senderType: 'STAFF',
          senderName: 'agent',
          senderAvatarUrl: '/avatars/agent.png',
          content: '正在处理',
          createdAt: ticket.createdAt,
        },
        {
          id: 3,
          ticketId: ticket.id,
          senderType: 'STAFF',
          senderName: 'former',
          senderAvatarUrl: '/avatars/former.png',
          content: '之前的回复',
          createdAt: ticket.createdAt,
        },
      )
      const router = await routing(admin)
      const wrapper = mount(SupportTicketsView, {
        props: { admin },
        global: { plugins: [pinia, router] },
      })
      await flushPromises()
      expect(wrapper.get('.conversation-avatar img').attributes('src')).toBe(
        `https://mall.example/avatars/${admin ? 'buyer' : 'agent'}.png`,
      )
      expect(
        wrapper.findAll('.message-avatar img').map((avatar) => avatar.attributes('src')),
      ).toEqual([
        'https://mall.example/avatars/buyer.png',
        'https://mall.example/avatars/agent.png',
        'https://mall.example/avatars/former.png',
      ])
      await wrapper.get('.conversation-avatar img').trigger('error')
      await wrapper.get('.message-avatar img').trigger('error')
      expect(wrapper.get('.conversation-avatar').text()).toBe(admin ? 'b' : 'a')
      expect(wrapper.get('.message-avatar').text()).toBe('b')
    },
  )
  it('updates the requester avatar when staff switches to another ticket without an avatar', async () => {
    vi.stubEnv('APP_BASE_URL', 'https://mall.example')
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    detail.ticket.requesterUsername = 'buyer'
    detail.ticket.requesterAvatarUrl = '/avatars/buyer.png'
    detail.messages[0]!.senderAvatarUrl = '/avatars/buyer.png'
    const router = await routing(true)
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    expect(wrapper.get('.conversation-avatar img').attributes('src')).toContain(
      '/avatars/buyer.png',
    )
    detail.ticket.id = '10000000-0000-0000-0000-000000000002'
    detail.ticket.userId = 8
    detail.ticket.requesterUsername = 'customer'
    detail.ticket.requesterAvatarUrl = null
    detail.messages[0]!.ticketId = detail.ticket.id
    detail.messages[0]!.senderName = 'customer'
    detail.messages[0]!.senderAvatarUrl = null
    await router.replace({ query: { ticketId: detail.ticket.id } })
    await flushPromises()
    expect(wrapper.find('.conversation-avatar img').exists()).toBe(false)
    expect(wrapper.find('.message-avatar img').exists()).toBe(false)
    expect(wrapper.get('.conversation-avatar').text()).toBe('c')
    expect(wrapper.get('.message-avatar').text()).toBe('c')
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
  it.each([false, true])(
    'sends chat with Enter, preserves composition and retries without duplication (admin=%s)',
    async (admin) => {
      if (admin)
        useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
      const content = admin ? '您好，正在为您查询发货进度' : '谢谢，请帮我查一下发货进度'
      detail.ticket.status = 'IN_PROGRESS'
      detail.ticket.assigneeId = 10
      detail.ticket.assigneeName = 'agent'
      const router = await routing(admin)
      const wrapper = mount(SupportTicketsView, {
        props: { admin },
        global: { plugins: [pinia, router] },
      })
      await flushPromises()
      const input = wrapper.get('#support-reply')
      await input.setValue(content)
      await input.trigger('keydown', { key: 'Enter', shiftKey: true })
      await input.trigger('keydown', { key: 'Enter', isComposing: true })
      await input.trigger('keydown', { key: 'Enter', keyCode: 229 })
      expect(post).not.toHaveBeenCalled()

      let rejectReply!: (error: Error) => void
      post.mockImplementationOnce(
        () =>
          new Promise((_resolve, reject) => {
            rejectReply = reject
          }),
      )
      await input.trigger('keydown', { key: 'Enter' })
      await input.trigger('keydown', { key: 'Enter' })
      expect(post).toHaveBeenCalledTimes(1)
      rejectReply(new Error('timeout'))
      await flushPromises()
      expect(input.attributes('disabled')).toBeDefined()

      post.mockImplementationOnce(async () => {
        detail.messages.push({
          id: 2,
          ticketId: ticket.id,
          senderType: admin ? 'STAFF' : 'USER',
          senderName: admin ? 'agent' : 'buyer',
          content,
          createdAt: ticket.createdAt,
        })
        return response({ message: detail.messages[1] })
      })
      await wrapper.get('.support-reply').trigger('submit')
      await flushPromises()
      expect(post.mock.calls[0]).toEqual(post.mock.calls[1])
      expect(post).toHaveBeenLastCalledWith(
        `${admin ? '/admin' : ''}/support/tickets/${ticket.id}/reply`,
        expect.objectContaining({ content }),
      )
      const ownMessages = wrapper.findAll('.conversation-message.outgoing .message-bubble')
      expect(ownMessages[ownMessages.length - 1]!.text()).toBe(content)
      expect(wrapper.get('#support-reply').element).toHaveProperty('value', '')
    },
  )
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
