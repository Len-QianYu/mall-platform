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
import { ElMessage, ElMessageBox, ElPagination, ElSelect } from 'element-plus'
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
const confirmationResult = Object.assign('confirm' as const, {
  value: '',
  action: 'confirm' as const,
})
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
  vi.restoreAllMocks()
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
async function handoffForm(
  props: { conversationId?: string; initialContent?: string; initialOrderId?: number } = {},
) {
  const router = await routing(false, false)
  const wrapper = mount(SupportTicketRequest, {
    props: { modelValue: true, handoff: true, ...props },
    global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
  })
  await flushPromises()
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
    expect(wrapper.find('#support-subject').exists()).toBe(false)
    expect(wrapper.find('#support-order').exists()).toBe(false)
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    await wrapper.get('#support-handoff-question').setValue('请帮我处理')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(router.currentRoute.value.query.ticketId).toBeUndefined()
    expect(wrapper.get('#customer-chat-title').text()).toBe('人工客服')
    expect(wrapper.find('.chat-composer').exists()).toBe(false)
    expect(wrapper.find('[aria-label="联系人工客服"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('向人工客服发送消息')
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
    expect(wrapper.get('.human-status').text()).toContain('等待人工接单中')
    expect(wrapper.get('.human-connection-icon').attributes('data-icon')).toBe('plugs')
    expect(wrapper.get('.human-connection-icon').classes()).toContain('is-waiting')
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
    expect(wrapper.get('.human-connection-icon').attributes('data-icon')).toBe('plugs-connected')
    expect(wrapper.get('.human-connection-icon').classes()).toContain('is-connected')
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
    await wrapper.get('[aria-label="联系人工客服"]').trigger('click')
    await flushPromises()
    await wrapper.get('#support-handoff-question').setValue('咨询问题')
    await wrapper.get('.support-request').trigger('submit')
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
    expect(wrapper.get('.chat-bubble .chat-human-link').text()).toBe('转人工客服')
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
  it('requires the customer to enter a question and attaches the conversation on confirmation', async () => {
    const conversationId = '20000000-0000-0000-0000-000000000001'
    const wrapper = await handoffForm({
      conversationId,
      initialContent: '我的订单一直没有发货，想确认发货时间',
      initialOrderId: 99,
    })
    expect(wrapper.text()).toContain('提问问题')
    expect(wrapper.text()).not.toContain('当前问题')
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    expect(wrapper.text()).toContain('自动附上当前会话最近10轮对话')
    expect(wrapper.find('#support-subject').exists()).toBe(false)
    expect(wrapper.find('#support-question').exists()).toBe(false)
    expect(wrapper.findComponent(ElSelect).exists()).toBe(false)
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(get).not.toHaveBeenCalledWith('/order', expect.anything())
    expect(post).not.toHaveBeenCalled()
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    await wrapper.get('#support-handoff-question').setValue('我的订单一直没有发货，想确认发货时间')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenCalledWith(
      '/support/tickets',
      expect.objectContaining({
        subject: '我的订单一直没有发货，想确认发货时间',
        content: '我的订单一直没有发货，想确认发货时间',
        conversationId,
        orderId: 99,
      }),
    )
    expect(wrapper.emitted('created')?.[0]?.[0]).toEqual(ticket)
    expect(sendChat).not.toHaveBeenCalled()
  })
  it.each([1, 2])(
    'links an order only when the latest query identifies one (%i candidates)',
    async (count) => {
      const conversationId = '20000000-0000-0000-0000-000000000001'
      sendChat.mockImplementationOnce(async (_message, _history, _signal, _delta, options) => {
        options.onMeta({ conversation_id: conversationId })
        options.onSources({
          kind: count === 1 ? 'order' : 'orders',
          orders: Array.from({ length: count }, (_, index) => ({
            id: 99 + index,
            orderNo: `ORDER${99 + index}`,
            totalAmount: 258,
            status: 'PAID',
          })),
        })
        return '订单尚未发货'
      })
      const router = await routing(false, false)
      const wrapper = mount(CustomerChat, {
        global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
      })
      await wrapper.get('.chat-launcher').trigger('click')
      await flushPromises()
      await wrapper.get('#customer-chat-input').setValue('订单一直没有发货')
      await wrapper.get('.chat-composer').trigger('submit')
      await flushPromises()
      await wrapper.get('#customer-chat-input').setValue('转人工')
      await wrapper.get('.chat-composer').trigger('submit')
      await flushPromises()
      expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
      await wrapper.get('#support-handoff-question').setValue('订单一直没有发货')
      await wrapper.get('.support-request').trigger('submit')
      await flushPromises()
      expect(post).toHaveBeenCalledWith(
        '/support/tickets',
        expect.objectContaining({
          content: '订单一直没有发货',
          conversationId,
          orderId: count === 1 ? 99 : undefined,
        }),
      )
      expect(sendChat).toHaveBeenCalledTimes(1)
    },
  )
  it('uses the question entered by the customer instead of an earlier conversation topic', async () => {
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _delta, options) => {
      options.onSources({
        kind: 'order',
        orders: [{ id: 99, orderNo: 'ORDER99', totalAmount: 258, status: 'PAID' }],
      })
      return '订单尚未发货'
    })
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('订单一直没有发货')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('我现在需要处理账号登录问题')
    await wrapper.get('[aria-label="联系人工客服"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    await wrapper.get('#support-handoff-question').setValue('我现在需要处理账号登录问题')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({
      content: '我现在需要处理账号登录问题',
      orderId: undefined,
    })
  })
  it('retries an uncertain handoff using the same question, conversation and request ID', async () => {
    post.mockRejectedValueOnce(new Error('timeout'))
    const wrapper = await handoffForm({
      conversationId: '20000000-0000-0000-0000-000000000001',
      initialContent: '订单发货问题',
      initialOrderId: 99,
    })
    await wrapper.get('#support-handoff-question').setValue('订单发货问题')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    await wrapper.setProps({
      initialContent: '另一个问题',
      conversationId: '20000000-0000-0000-0000-000000000002',
      initialOrderId: 100,
    })
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toEqual(post.mock.calls[1]?.[1])
    expect(post.mock.calls[1]?.[1].requestId).toMatch(/^[0-9a-f-]{36}$/)
  })
  it('ignores a delayed handoff result after the customer signs out', async () => {
    let finish!: (data: ReturnType<typeof response>) => void
    post.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    const wrapper = await handoffForm({ initialContent: '订单发货问题' })
    await wrapper.get('#support-handoff-question').setValue('订单发货问题')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    useUserStore().logout()
    await flushPromises()
    finish(response({ ticket }))
    await flushPromises()
    expect(wrapper.emitted('created')).toBeUndefined()
  })
  it.each([false, true])(
    'shows attached context in the staff history panel (admin=%s)',
    async (admin) => {
      detail.context = [
        {
          userContent: '我的订单什么时候发货？',
          assistantContent: '订单还在准备中',
          status: 'COMPLETED',
        },
      ]
      if (admin)
        useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
      const router = await routing(admin)
      const wrapper = mount(SupportTicketsView, {
        props: { admin },
        global: { plugins: [pinia, router] },
      })
      await flushPromises()
      if (admin) {
        expect(wrapper.get('.conversation-history').isVisible()).toBe(true)
        expect(wrapper.get('.conversation-history-toggle').attributes('aria-expanded')).toBe('true')
        expect(wrapper.find('.conversation-context').exists()).toBe(false)
      } else {
        expect(wrapper.get('.conversation-context').attributes('open')).toBeUndefined()
        expect(wrapper.find('.conversation-history-toggle').exists()).toBe(false)
      }
      expect(wrapper.get('.context-content').text()).toContain('我的订单什么时候发货？')
    },
  )
  it('preserves drafts, incoming messages and history position while staff hide the records', async () => {
    detail.ticket.status = 'IN_PROGRESS'
    detail.ticket.assigneeId = 10
    detail.context = [
      {
        userContent: '我的订单什么时候发货？',
        assistantContent: '订单还在准备中',
        status: 'COMPLETED',
      },
    ]
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    const router = await routing(true)
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    const history = wrapper.get('.conversation-history')
    const historyContent = wrapper.get('.conversation-history .context-content').element
    historyContent.scrollTop = 80
    await wrapper.get('#support-reply').setValue('我正在核实发货时间')
    await wrapper.get('.conversation-history-toggle').trigger('click')
    expect(history.isVisible()).toBe(false)
    expect(wrapper.get('.conversation-history-toggle').attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('.conversation-history-toggle').attributes('aria-label')).toBe(
      '展开消息记录',
    )
    expect(wrapper.get('#support-reply').element).toHaveProperty('value', '我正在核实发货时间')
    detail.messages.push({
      id: 2,
      ticketId: ticket.id,
      senderType: 'USER',
      senderName: 'buyer',
      content: '希望明天能发货',
      createdAt: ticket.createdAt,
    })
    Object.assign(useNotificationsStore(), {
      latestSupportTicketId: ticket.id,
      supportRevision: 1,
    })
    await flushPromises()
    expect(wrapper.get('.conversation-history-toggle').attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('.conversation-history').isVisible()).toBe(false)
    expect(wrapper.get('.conversation-live .conversation-messages').text()).toContain(
      '希望明天能发货',
    )
    await wrapper.get('.conversation-history-toggle').trigger('click')
    expect(wrapper.get('.conversation-history-toggle').attributes('aria-expanded')).toBe('true')
    expect((wrapper.get('.conversation-history').element as HTMLElement).style.display).not.toBe(
      'none',
    )
    expect(wrapper.get('.conversation-history .context-content').element.scrollTop).toBe(80)
    expect(wrapper.get('.conversation-history').text()).not.toContain('希望明天能发货')
    await wrapper.get('.support-reply').trigger('submit')
    await flushPromises()
    expect(post).toHaveBeenLastCalledWith(
      `/admin/support/tickets/${ticket.id}/reply`,
      expect.objectContaining({ content: '我正在核实发货时间' }),
    )
  })
  it('opens the message records for a newly selected ticket after hiding the previous ones', async () => {
    detail.context = [{ userContent: '旧问题', assistantContent: '旧答复', status: 'COMPLETED' }]
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    const router = await routing(true)
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    await wrapper.get('.conversation-history-toggle').trigger('click')
    const nextId = '10000000-0000-0000-0000-000000000002'
    detail.ticket.id = nextId
    detail.context = [{ userContent: '新问题', assistantContent: '新答复', status: 'COMPLETED' }]
    await router.replace({ query: { ticketId: nextId } })
    await flushPromises()
    expect(wrapper.get('.conversation-history').isVisible()).toBe(true)
    expect(wrapper.get('.conversation-history').text()).toContain('新问题')
    expect(wrapper.get('.conversation-history').text()).not.toContain('旧问题')
    expect(wrapper.get('.conversation-history-toggle').attributes('aria-controls')).toBe(
      wrapper.get('.conversation-history').attributes('id'),
    )
  })
  it('keeps the live conversation available when no earlier AI messages were attached', async () => {
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    const router = await routing(true)
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    expect(wrapper.find('.conversation-history').exists()).toBe(false)
    expect(wrapper.find('.conversation-history-toggle').exists()).toBe(false)
    expect(wrapper.get('.conversation-live').text()).toContain('请帮我处理发货问题')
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
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    wrapper.getComponent(SupportTicketRequest).vm.$emit('update:modelValue', false)
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('转人工')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    await wrapper.get('#support-handoff-question').setValue('订单出了问题')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({ content: '订单出了问题' })
    expect(sendChat).toHaveBeenCalledTimes(1)
  })
  it('opens the question form from the text link at the end of a failed response', async () => {
    sendChat.mockRejectedValueOnce(new Error('model offline'))
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('帮我确认订单状态')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    const link = wrapper.get('.chat-bubble p[role="alert"] .chat-human-link')
    expect(link.element.tagName).toBe('A')
    await link.trigger('click')
    await flushPromises()
    expect(wrapper.getComponent(SupportTicketRequest).props('modelValue')).toBe(true)
    expect(wrapper.get('#support-handoff-question').element).toHaveProperty('value', '')
    await wrapper.get('#support-handoff-question').setValue('我想请人工确认发货时间')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({
      subject: '我想请人工确认发货时间',
      content: '我想请人工确认发货时间',
    })
    expect(wrapper.get('#customer-chat-title').text()).toBe('人工客服')
    expect(sendChat).toHaveBeenCalledTimes(1)
  })
  it.each([
    ['这个问题我暂时无法回答，请联系人工客服。', true],
    ['我可以帮你查询商品和本人订单。', false],
  ])('offers a text link only for responses that need human help (%s)', async (reply, expected) => {
    sendChat.mockResolvedValueOnce(reply)
    const router = await routing(false, false)
    const wrapper = mount(CustomerChat, {
      global: { plugins: [pinia, router], stubs: { ElDialog: dialogStub } },
    })
    await wrapper.get('.chat-launcher').trigger('click')
    await flushPromises()
    await wrapper.get('#customer-chat-input').setValue('我有一个问题')
    await wrapper.get('.chat-composer').trigger('submit')
    await flushPromises()
    expect(wrapper.find('.chat-reply-text .chat-human-link').exists()).toBe(expected)
  })
  it('does not attach an earlier order after the customer enters a different question', async () => {
    const wrapper = await handoffForm({ initialContent: '订单发货问题', initialOrderId: 99 })
    await wrapper.get('#support-handoff-question').setValue('我想咨询账号登录问题')
    await wrapper.get('.support-request').trigger('submit')
    await flushPromises()
    expect(post.mock.calls[0]?.[1]).toMatchObject({
      subject: '我想咨询账号登录问题',
      content: '我想咨询账号登录问题',
      orderId: undefined,
    })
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
  it.each(['WAITING', 'IN_PROGRESS', 'RESOLVED'] as const)(
    'offers deletion only on resolved admin cards (%s)',
    async (status) => {
      detail.ticket.status = status
      useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
      const router = await routing(true, false)
      const wrapper = mount(SupportTicketsView, {
        props: { admin: true },
        global: { plugins: [pinia, router] },
      })
      await flushPromises()
      expect(wrapper.find('.ticket-delete').exists()).toBe(status === 'RESOLVED')
      if (status === 'RESOLVED') expect(wrapper.get('.ticket-delete').text()).toBe('')
      expect(wrapper.find('.ticket-card button').exists()).toBe(false)
    },
  )
  it('does not let customers delete resolved tickets', async () => {
    detail.ticket.status = 'RESOLVED'
    const router = await routing()
    const wrapper = mount(SupportTicketsView, { global: { plugins: [pinia, router] } })
    await flushPromises()
    expect(wrapper.find('.ticket-delete').exists()).toBe(false)
  })
  it('deletes the selected resolved ticket and returns an empty last page to page one', async () => {
    detail.ticket.status = 'RESOLVED'
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmationResult)
    vi.spyOn(ElMessage, 'success').mockImplementation(() => ({ close: vi.fn() }))
    let deleted = false
    get.mockImplementation(async (url: string, options?: { params?: { page?: number } }) =>
      url.endsWith('/tickets')
        ? response({
            tickets: deleted ? [] : [detail.ticket],
            pagination: {
              total: deleted ? 0 : 21,
              pageSize: 20,
              pageCount: deleted ? 1 : 2,
              currentPage: deleted ? 1 : options?.params?.page || 1,
            },
          })
        : response(structuredClone(detail)),
    )
    post.mockImplementationOnce(async () => {
      deleted = true
      return response({})
    })
    const router = await routing(true)
    await router.replace({ query: { ticketId: ticket.id, keep: 'value' } })
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    wrapper.getComponent(ElPagination).vm.$emit('current-change', 2)
    await flushPromises()
    await wrapper.get('.ticket-delete').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledTimes(1)
    expect(post).toHaveBeenCalledWith(`/admin/support/tickets/${ticket.id}/delete`)
    expect(wrapper.find('.ticket-card').exists()).toBe(false)
    expect(wrapper.find('.ticket-detail').exists()).toBe(false)
    expect(router.currentRoute.value.query).toEqual({ keep: 'value' })
    expect(ElMessage.success).toHaveBeenCalledWith('工单已删除')
    const refresh = wrapper.findAll('button').find((button) => button.text() === '刷新')!
    await refresh.trigger('click')
    await flushPromises()
    expect(get).toHaveBeenLastCalledWith('/admin/support/tickets', {
      params: expect.objectContaining({ page: 1 }),
    })
  })
  it.each(['cancel', 'failure'] as const)(
    'preserves a ticket when deletion ends with %s',
    async (outcome) => {
      detail.ticket.status = 'RESOLVED'
      useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
      const confirm = vi.spyOn(ElMessageBox, 'confirm')
      if (outcome === 'cancel') confirm.mockRejectedValue('cancel')
      else {
        confirm.mockResolvedValue(confirmationResult)
        post.mockRejectedValueOnce(new Error('timeout'))
      }
      const router = await routing(true)
      const wrapper = mount(SupportTicketsView, {
        props: { admin: true },
        global: { plugins: [pinia, router] },
      })
      await flushPromises()
      await wrapper.get('.ticket-delete').trigger('click')
      await flushPromises()
      expect(wrapper.find('.ticket-card').exists()).toBe(true)
      expect(wrapper.get('.ticket-delete').attributes('disabled')).toBeUndefined()
      expect(router.currentRoute.value.query.ticketId).toBe(ticket.id)
      expect(post).toHaveBeenCalledTimes(outcome === 'cancel' ? 0 : 1)
      if (outcome === 'failure') expect(wrapper.text()).toContain('删除工单失败，请重试')
    },
  )
  it('does not delete after the account changes while confirmation is open', async () => {
    detail.ticket.status = 'RESOLVED'
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'agent', role: 'admin' } })
    let confirm!: (value: typeof confirmationResult) => void
    vi.spyOn(ElMessageBox, 'confirm').mockImplementation(
      () =>
        new Promise((resolve) => {
          confirm = resolve
        }),
    )
    const router = await routing(true)
    const wrapper = mount(SupportTicketsView, {
      props: { admin: true },
      global: { plugins: [pinia, router] },
    })
    await flushPromises()
    await wrapper.get('.ticket-delete').trigger('click')
    useUserStore().logout()
    await flushPromises()
    confirm(confirmationResult)
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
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
