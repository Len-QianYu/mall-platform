import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import CustomerChat from '@/components/shop/CustomerChat.vue'
import ShopLayout from '@/layouts/ShopLayout.vue'
import { useUserStore } from '@/stores/user'
import { setLocale } from '@/i18n'
import type { ChatMessage, ChatRequestOptions, ChatShoppingContext } from '@/utils/chat'
import type { Conversation } from '@/utils/conversation'

const { sendChat } = vi.hoisted(() => ({
  sendChat:
    vi.fn<
      (
        message: string,
        history: ChatMessage[],
        signal: AbortSignal,
        onDelta: (content: string) => void,
        options?: ChatRequestOptions,
      ) => Promise<string>
    >(),
}))
const { listConversations, loadConversation, deleteConversation } = vi.hoisted(() => ({
  listConversations: vi.fn(),
  loadConversation: vi.fn(),
  deleteConversation: vi.fn(),
}))
vi.mock('@/utils/conversation', () => ({ listConversations, loadConversation, deleteConversation }))
vi.mock('@/utils/chat', async (original) => ({
  ...(await original<typeof import('@/utils/chat')>()),
  sendChat,
}))
vi.mock('@/stores/notifications', () => ({
  useNotificationsStore: () => ({
    start: vi.fn<() => void>(),
    stop: vi.fn<() => void>(),
    latestNotification: null,
  }),
}))
vi.mock('@/stores/cart', () => ({
  useCartStore: () => ({ count: 0, refresh: vi.fn<() => void>(), reset: vi.fn<() => void>() }),
}))

enableAutoUnmount(afterEach)
let pinia: Pinia
const CHAT_ENABLED_STORAGE_KEY = 'prompt-pals-customer-chat-enabled'
const confirmed = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>

async function mountChat() {
  const wrapper = mount(CustomerChat, {
    attachTo: document.body,
    global: {
      plugins: [pinia],
      stubs: { RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' } },
    },
  })
  await wrapper.get('.chat-launcher').trigger('click')
  await flushPromises()
  return wrapper
}

async function mountShop() {
  const page = { template: '<p>page</p>' }
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      {
        path: '/',
        component: ShopLayout,
        children: [
          { path: '', name: 'index', component: page },
          { path: 'products', name: 'products', component: page },
          { path: 'seckill', name: 'seckill', component: page },
          { path: 'about', name: 'about', component: page },
          { path: 'cart', name: 'cart', component: page },
        ],
      },
      { path: '/admin', component: page },
      { path: '/login', component: page },
    ],
  })
  await router.push('/')
  const wrapper = mount(
    { template: '<RouterView />' },
    {
      attachTo: document.body,
      global: {
        plugins: [pinia, router],
        stubs: { NotificationDropdown: { template: '<div><slot :open="false" /></div>' } },
      },
    },
  )
  return { wrapper, router }
}

async function send(wrapper: Pick<Awaited<ReturnType<typeof mountChat>>, 'get'>, message: string) {
  await wrapper.get('textarea').setValue(message)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
}

function deferred() {
  let resolve!: (reply: string) => void
  const promise = new Promise<string>((complete) => {
    resolve = complete
  })
  return { promise, resolve }
}

function mockSavedConversations(count = 3, pageSize = 20) {
  useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
  let saved: Conversation[] = Array.from({ length: count }, (_, index) => ({
    id: `10000000-0000-0000-0000-${String(index + 1).padStart(12, '0')}`,
    title: `会话 ${index + 1}`,
    createdAt: '',
    updatedAt: '',
  }))
  const ids = saved.map((conversation) => conversation.id)
  listConversations.mockImplementation(async (page = 1) => ({
    conversations: saved.slice((page - 1) * pageSize, page * pageSize),
    pagination: { currentPage: page, pageCount: Math.max(1, Math.ceil(saved.length / pageSize)) },
  }))
  loadConversation.mockImplementation(async (id: string) => ({
    conversation: saved.find((conversation) => conversation.id === id),
    busy: false,
    hasMore: false,
    turns: [
      {
        id: 1,
        requestId: 'request-0000000001',
        turnNumber: 1,
        userContent: '保留我的问题',
        assistantContent: '保留当前回答',
        status: 'COMPLETED',
        errorMessage: null,
        sources: [],
      },
    ],
  }))
  deleteConversation.mockImplementation(async (id: string) => {
    saved = saved.filter((conversation) => conversation.id !== id)
  })
  return ids
}

describe('customer chat', () => {
  it('discards incomplete provider text on failover and keeps existing product cards', async () => {
    sendChat.mockImplementationOnce(async (_message, _history, _signal, onDelta, options) => {
      options?.onSources?.({
        kind: 'products',
        products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
      })
      onDelta('未完成主模型文本')
      await flushPromises()
      options?.onReset?.()
      onDelta('千问完整回答')
      return '千问完整回答'
    })
    const wrapper = await mountChat()
    await send(wrapper, '查商品')
    expect(wrapper.text()).toContain('千问完整回答')
    expect(wrapper.text()).not.toContain('未完成主模型文本')
    expect(wrapper.text()).toContain('GPT 玩偶')
  })

  it('carries guest shopping filters and candidate order, and waits for an explicit empty-result adjustment', async () => {
    const shopping: ChatShoppingContext = {
      filters: {
        keyword: null,
        category: 'DeepSeek',
        minPrice: null,
        maxPrice: 200,
        sort: 'price_asc',
        page: 1,
        pageSize: 5,
      },
      candidateIds: [7, 8],
      selectedProductId: null,
    }
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onSources?.({
        kind: 'products',
        shopping,
        products: [
          { id: 7, name: 'DeepSeek 玩偶 A', price: 129, stock: 5 },
          { id: 8, name: 'DeepSeek 玩偶 B', price: 169, stock: 0 },
        ],
      })
      return '这两款符合预算和分类。'
    })
    const wrapper = await mountChat()
    await send(wrapper, '找200元以内的DeepSeek玩偶')
    expect(wrapper.get('.chat-product-filters').text()).toContain('≤ ¥200.00')
    expect(wrapper.findAll('.result-name')[1]!.text()).toContain('2. DeepSeek 玩偶 B')
    expect(wrapper.get('.result-unavailable').text()).toBe('暂无库存')
    const empty = {
      ...shopping,
      filters: { ...shopping.filters, category: 'GPT' },
      candidateIds: [],
    }
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onSources?.({ kind: 'products', shopping: empty, products: [] })
      return '当前没有匹配商品，是否调整预算？'
    })
    await send(wrapper, '换成GPT')
    expect(sendChat.mock.calls[1]![4]!.shoppingContext).toEqual(shopping)
    expect(wrapper.get('.chat-no-products').text()).toContain('当前条件下没有匹配商品')
    expect(sendChat).toHaveBeenCalledTimes(2)
    await wrapper.get('.chat-no-products button').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[2]![0]).toBe('取消预算限制')
    expect(sendChat.mock.calls[2]![4]!.shoppingContext).toEqual(empty)
  })

  it('retries guest shopping from the last completed state and restores persisted filter chips', async () => {
    const shopping: ChatShoppingContext = {
      filters: {
        keyword: null,
        category: 'GPT',
        minPrice: null,
        maxPrice: 200,
        sort: 'sales',
        page: 1,
        pageSize: 5,
      },
      candidateIds: [7],
      selectedProductId: null,
    }
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onSources?.({
        kind: 'products',
        shopping,
        products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
      })
      return '找到一款商品。'
    })
    const wrapper = await mountChat()
    await send(wrapper, '找GPT玩偶')
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onSources?.({
        kind: 'products',
        shopping: { ...shopping, filters: { ...shopping.filters, maxPrice: 80 } },
        products: [],
      })
      throw new Error('connection failed')
    })
    await send(wrapper, '预算改成80元')
    await wrapper.get('.chat-retry').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[2]![4]!.shoppingContext).toEqual(shopping)
    const id = '10000000-0000-0000-0000-000000000001'
    listConversations.mockResolvedValue({
      conversations: [{ id, title: '导购' }],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValue({
      conversation: { id, title: '导购' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 1,
          requestId: 'request-0000000001',
          turnNumber: 1,
          userContent: '找GPT玩偶',
          assistantContent: '找到一款商品',
          status: 'COMPLETED',
          errorMessage: null,
          sources: [
            {
              kind: 'products',
              shopping,
              products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
            },
          ],
        },
      ],
    })
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    await flushPromises()
    expect(wrapper.get('.chat-product-filters').text()).toContain('分类：GPT')
    expect(wrapper.get('.chat-product-filters').text()).toContain('按销量排序')
  })
  it('selects an eligible own order, requires a reason, and submits only after card confirmation', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const card = {
      confirmation_id: '20000000-0000-0000-0000-000000000001',
      conversation_id: id,
      order_id: 20,
      order_no: 'ORDER-20',
      total_amount: 129,
      product_summary: 'GPT 玩偶 × 1',
      reason: 'ORDERED_BY_MISTAKE' as const,
      expires_at: '2099-01-01T12:00:00+08:00',
      status: 'PENDING' as const,
    }
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onMeta?.({
        conversation_id: id,
        request_id: options.requestId!,
        turn_id: 1,
        user_message_id: '1:user',
        assistant_message_id: '1:assistant',
      })
      options?.onSources?.({
        kind: 'orders',
        refundableOnly: true,
        orders: [
          { id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID' },
          { id: 21, orderNo: 'ORDER-21', totalAmount: 129, status: 'SHIPPED' },
          { id: 22, orderNo: 'ORDER-22', totalAmount: 129, status: 'PENDING_PAYMENT' },
          {
            id: 23,
            orderNo: 'ORDER-23',
            totalAmount: 129,
            status: 'PAID',
            refundRequestedAt: '2026-12-02T12:00:00',
          },
        ],
      })
      return '请选择需要退款的订单。'
    })
    const wrapper = await mountChat()
    await send(wrapper, '我要申请退款')
    expect(wrapper.findAll('.chat-order-result')).toHaveLength(1)
    expect(wrapper.get('.chat-order-result').text()).toContain('ORDER-20')
    expect(
      wrapper.findAll('.chat-order-result').some((item) => item.text().includes('ORDER-23')),
    ).toBe(false)
    expect(wrapper.findAll('.chat-refund-select')).toHaveLength(1)
    await wrapper.get('.chat-refund-select').trigger('click')
    expect(sendChat).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.refund-prepare').attributes('disabled')).toBeDefined()
    await wrapper.get('#chat-refund-reason').setValue('ORDERED_BY_MISTAKE')
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onConfirmation?.(card)
      return '请核对并确认，申请尚未提交。'
    })
    await wrapper.get('.refund-prepare').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[1]![0]).toBe('我要申请订单 ORDER-20 退款，理由：拍错、重复下单')
    expect(sendChat.mock.calls[1]![4]!.actionResponse).toBeUndefined()
    expect(wrapper.get('.chat-refund-confirmation').text()).toContain('拍错、重复下单')
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    await wrapper.get('.refund-confirm').trigger('click')
    await wrapper.get('.refund-confirm').trigger('click')
    expect(sendChat).toHaveBeenCalledTimes(3)
    expect(sendChat.mock.calls[2]![4]!.actionResponse).toEqual({
      confirmation_id: card.confirmation_id,
      decision: 'confirm',
    })
    sendChat.mock.calls[2]![4]!.onConfirmation?.({ ...card, status: 'SUBMITTED' })
    pending.resolve('退款申请已提交，请等待管理员审核。')
    await flushPromises()
    expect(wrapper.find('.refund-confirm').exists()).toBe(false)
    expect(wrapper.find('.chat-order-result').exists()).toBe(false)
  })

  it('restores the original confirmation action for a failed submission after refresh', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const action = { confirmation_id: '20000000-0000-0000-0000-000000000001', decision: 'confirm' }
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    listConversations.mockResolvedValue({
      conversations: [{ id, title: '申请退款' }],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValue({
      conversation: { id, title: '申请退款' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 2,
          requestId: 'request-0000000002',
          turnNumber: 2,
          userContent: '确认退款申请',
          assistantContent: '',
          sources: [],
          status: 'FAILED',
          errorMessage: '提交结果暂时无法确认',
          actionResponse: action,
        },
      ],
    })
    const wrapper = await mountChat()
    await wrapper.get('.chat-retry').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[0]![4]).toMatchObject({
      requestId: 'request-0000000002',
      actionResponse: action,
    })
  })

  it('clears a previous refund card as soon as another conversation is selected, including load failure', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const otherId = '10000000-0000-0000-0000-000000000002'
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    listConversations.mockResolvedValue({
      conversations: [
        { id, title: '申请退款' },
        { id: otherId, title: '其他对话' },
      ],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValueOnce({
      conversation: { id, title: '申请退款' },
      busy: false,
      hasMore: false,
      turns: [],
      confirmation: {
        confirmation_id: '20000000-0000-0000-0000-000000000001',
        conversation_id: id,
        order_id: 20,
        order_no: 'ORDER-20',
        total_amount: 129,
        product_summary: 'GPT 玩偶 × 1',
        reason: 'OTHER',
        expires_at: '2099-01-01T12:00:00+08:00',
        status: 'PENDING',
      },
    })
    loadConversation.mockRejectedValueOnce(new Error('load failed'))
    const wrapper = await mountChat()
    expect(wrapper.find('.refund-confirm').exists()).toBe(true)
    await wrapper.findAll('.chat-conversation')[1]!.trigger('click')
    await flushPromises()
    expect(wrapper.find('.chat-refund-confirmation').exists()).toBe(false)
    expect(sendChat).not.toHaveBeenCalled()
  })

  it('restores a refund card and preserves the same user action when retrying submission', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const confirmation = {
      confirmation_id: '20000000-0000-0000-0000-000000000001',
      conversation_id: id,
      order_id: 20,
      order_no: 'ORDER-20',
      total_amount: 129,
      product_summary: 'GPT 玩偶 × 1',
      reason: 'NO_LONGER_NEEDED',
      expires_at: '2099-01-01T12:00:00+08:00',
      status: 'PENDING',
    }
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    listConversations.mockResolvedValue({
      conversations: [{ id, title: '申请退款' }],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValue({
      conversation: { id, title: '申请退款' },
      turns: [],
      busy: false,
      hasMore: false,
      confirmation,
    })
    sendChat.mockRejectedValueOnce(new Error('connection failed'))
    const wrapper = await mountChat()
    expect(wrapper.get('.chat-refund-confirmation').text()).toContain('GPT 玩偶 × 1')
    await wrapper.get('.refund-confirm').trigger('click')
    await flushPromises()
    const options = sendChat.mock.calls[0]![4]!
    expect(options.actionResponse).toEqual({
      confirmation_id: confirmation.confirmation_id,
      decision: 'confirm',
    })
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, retryOptions) => {
      retryOptions?.onConfirmation?.({
        ...confirmation,
        reason: 'NO_LONGER_NEEDED',
        status: 'SUBMITTED',
      })
      return '退款申请已提交，请等待管理员审核。'
    })
    await wrapper.get('.chat-retry').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[1]![4]!.requestId).toBe(options.requestId)
    expect(sendChat.mock.calls[1]![4]!.actionResponse).toEqual(options.actionResponse)
    expect(wrapper.find('.refund-confirm').exists()).toBe(false)
    expect(wrapper.get('.chat-refund-confirmation').text()).toContain('请查看订单进度')
    useUserStore().logout()
    await flushPromises()
    expect(wrapper.find('.chat-refund-confirmation').exists()).toBe(false)
  })
  beforeEach(() => {
    localStorage.clear()
    setLocale('zh-CN')
    pinia = createPinia()
    setActivePinia(pinia)
    sendChat.mockReset()
    sendChat.mockResolvedValue('你好，很高兴认识你。')
    listConversations
      .mockReset()
      .mockResolvedValue({ conversations: [], pagination: { currentPage: 1, pageCount: 1 } })
    loadConversation.mockReset()
    deleteConversation.mockReset().mockResolvedValue(undefined)
  })

  afterEach(() => {
    vi.restoreAllMocks()
    disposePinia(pinia)
    setLocale('zh-CN')
  })

  it('deletes from the row minus button and preserves other conversations and the draft', async () => {
    const ids = mockSavedConversations()
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    const wrapper = await mountChat()
    expect(wrapper.find('input[type="checkbox"]').exists()).toBe(false)
    expect(wrapper.find('.chat-sidebar-footer').exists()).toBe(false)
    expect(wrapper.findAll('.chat-conversation-row .chat-delete-conversation')).toHaveLength(3)
    expect(wrapper.find('.chat-delete-conversation [data-icon="minus"]').exists()).toBe(true)
    await wrapper.get('textarea').setValue('尚未发送的内容')
    await wrapper.findAll('.chat-delete-conversation')[1]!.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalledWith(
      '删除后此会话将不再用于后续聊天，确定删除吗？',
      '删除会话',
      expect.objectContaining({ confirmButtonText: '删除', cancelButtonText: '取消' }),
    )
    expect(deleteConversation).toHaveBeenCalledExactlyOnceWith(ids[1])
    expect(loadConversation).toHaveBeenCalledTimes(1)
    expect(wrapper.findAll('.chat-conversation').map((item) => item.text())).toEqual([
      '会话 1',
      '会话 3',
    ])
    expect(wrapper.get('.chat-conversation[aria-current="true"]').text()).toBe('会话 1')
    expect(wrapper.get('.chat-messages').text()).toContain('保留当前回答')
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe('尚未发送的内容')
  })

  it('resets only the deleted current conversation and starts the next chat without its ID', async () => {
    const ids = mockSavedConversations()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    const wrapper = await mountChat()
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await flushPromises()

    expect(deleteConversation).toHaveBeenCalledExactlyOnceWith(ids[0])
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
    expect(wrapper.findAll('.chat-conversation')).toHaveLength(2)
    expect(localStorage.getItem('mall.chat.conversation.7')).toBe('new')
    await send(wrapper, '开始新会话')
    expect(sendChat.mock.calls[0]![4]?.conversationId).toBeUndefined()
  })

  it('preserves the conversation when deletion is cancelled', async () => {
    mockSavedConversations()
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const wrapper = await mountChat()
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await flushPromises()

    expect(deleteConversation).not.toHaveBeenCalled()
    expect(wrapper.findAll('.chat-conversation')).toHaveLength(3)
    expect(wrapper.get('.chat-messages').text()).toContain('保留当前回答')
    expect(wrapper.get('.chat-delete-conversation').attributes('disabled')).toBeUndefined()
  })

  it('preserves failed deletions and allows retrying from the same row', async () => {
    const ids = mockSavedConversations()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    deleteConversation.mockRejectedValueOnce(new Error('删除会话失败，请重试'))
    const wrapper = await mountChat()
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toBe('删除会话失败，请重试')
    expect(wrapper.findAll('.chat-conversation')).toHaveLength(3)
    expect(wrapper.get('.chat-messages').text()).toContain('保留当前回答')
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await flushPromises()
    expect(deleteConversation.mock.calls.map(([id]) => id)).toEqual([ids[0], ids[0]])
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
  })

  it('reloads listed pages after deletion so shifted conversations are not skipped', async () => {
    const ids = mockSavedConversations(5, 2)
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    const wrapper = await mountChat()
    await wrapper.get('.chat-conversation-list .chat-history-more').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.chat-conversation')).toHaveLength(4)
    await wrapper.findAll('.chat-delete-conversation')[1]!.trigger('click')
    await flushPromises()

    expect(deleteConversation).toHaveBeenCalledExactlyOnceWith(ids[1])
    expect(wrapper.findAll('.chat-conversation').map((item) => item.text())).toEqual([
      '会话 1',
      '会话 3',
      '会话 4',
      '会话 5',
    ])
    expect(wrapper.find('.chat-conversation-list .chat-history-more').exists()).toBe(false)
  })

  it('prevents duplicate confirmations and ignores confirmation after changing accounts', async () => {
    mockSavedConversations()
    let accept!: () => void
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockReturnValue(
      new Promise((resolve) => {
        accept = () => resolve(confirmed)
      }),
    )
    const wrapper = await mountChat()
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    expect(confirm).toHaveBeenCalledTimes(1)
    expect(deleteConversation).not.toHaveBeenCalled()
    useUserStore().logout()
    await flushPromises()
    accept()
    await flushPromises()
    expect(deleteConversation).not.toHaveBeenCalled()
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
  })

  it('ignores a late deletion response after changing accounts', async () => {
    const ids = mockSavedConversations()
    vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
    let complete!: () => void
    deleteConversation.mockReturnValueOnce(
      new Promise<void>((resolve) => {
        complete = resolve
      }),
    )
    const wrapper = await mountChat()
    await wrapper.findAll('.chat-delete-conversation')[0]!.trigger('click')
    await flushPromises()
    expect(deleteConversation).toHaveBeenCalledExactlyOnceWith(ids[0])
    listConversations.mockResolvedValue({
      conversations: [],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    useUserStore().login({ token: 'other-token', user: { id: 8, username: 'other', role: 'user' } })
    await flushPromises()
    complete()
    await flushPromises()
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
    expect(wrapper.findAll('.chat-conversation')).toHaveLength(0)
    expect(localStorage.getItem('mall.chat.conversation.8')).toBeNull()
  })

  it('moves left and returns right while preserving messages and the composer draft', async () => {
    const wrapper = await mountChat()
    await send(wrapper, '你好')
    await wrapper.get('textarea').setValue('继续聊天')
    await wrapper.get('[aria-label="窗口左移"]').trigger('click')
    expect(wrapper.get('.customer-chat').classes()).toContain('is-left')
    expect(wrapper.find('[aria-label="窗口右移"]').exists()).toBe(true)
    expect(wrapper.get('.chat-messages').text()).toContain('你好，很高兴认识你。')
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe('继续聊天')
    setLocale('en')
    await flushPromises()
    await wrapper.get('[aria-label="Move window right"]').trigger('click')
    expect(wrapper.get('.customer-chat').classes()).not.toContain('is-left')
    expect(wrapper.find('[aria-label="Move window left"]').exists()).toBe(true)
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe('继续聊天')
  })

  it('restores and switches conversations from the sidebar, then starts a new conversation', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    const otherId = '10000000-0000-0000-0000-000000000003'
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    listConversations.mockResolvedValue({
      conversations: [
        { id, title: '我的名字', createdAt: '', updatedAt: '' },
        { id: otherId, title: '我的预算', createdAt: '', updatedAt: '' },
      ],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValue({
      conversation: { id, title: '我的名字' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 1,
          requestId: 'request-0000000001',
          turnNumber: 1,
          userContent: '我叫小明',
          assistantContent: '你好，小明',
          status: 'COMPLETED',
          errorMessage: null,
          sources: [],
        },
      ],
    })
    const wrapper = await mountChat()
    expect(wrapper.text()).toContain('我叫小明')
    expect(wrapper.text()).toContain('你好，小明')
    await send(wrapper, '我叫什么名字？')
    expect(sendChat.mock.calls[0]![1]).toEqual([])
    expect(sendChat.mock.calls[0]![4]).toMatchObject({
      token: 'owner-token',
      conversationId: id,
      requestId: expect.any(String),
    })
    expect(localStorage.getItem('mall.chat.conversation.7')).toBe(id)
    expect(wrapper.get('.chat-conversation[aria-current="true"]').text()).toBe('我的名字')

    loadConversation.mockResolvedValueOnce({
      conversation: { id: otherId, title: '我的预算' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 2,
          requestId: 'request-0000000002',
          turnNumber: 1,
          userContent: '预算是200元',
          assistantContent: '我会按这个预算找商品',
          status: 'COMPLETED',
          errorMessage: null,
          sources: [],
        },
      ],
    })
    const historyToggle = wrapper.get('.chat-header .chat-history-toggle')
    await historyToggle.trigger('click')
    expect(historyToggle.attributes('aria-expanded')).toBe('true')
    await wrapper.findAll('.chat-conversation')[1]!.trigger('click')
    await flushPromises()
    expect(loadConversation).toHaveBeenLastCalledWith(otherId)
    expect(wrapper.get('.chat-conversation[aria-current="true"]').text()).toBe('我的预算')
    expect(wrapper.get('.chat-messages').text()).toContain('预算是200元')
    expect(wrapper.get('.chat-messages').text()).not.toContain('我叫小明')
    expect(historyToggle.attributes('aria-expanded')).toBe('false')
    await send(wrapper, '按这个预算找玩偶')
    expect(sendChat.mock.calls[1]![4]?.conversationId).toBe(otherId)

    await wrapper.get('.chat-new-conversation').trigger('click')
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
    expect(wrapper.find('.chat-conversation[aria-current="true"]').exists()).toBe(false)
    await send(wrapper, '开始新的话题')
    expect(sendChat.mock.calls[2]![4]?.conversationId).toBeUndefined()
    expect(localStorage.getItem('mall.chat.conversation.7')).toBe('new')
  })

  it('ignores a late history load after logout', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    listConversations.mockResolvedValue({
      conversations: [{ id, title: '旧账号会话' }],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    let complete!: (result: object) => void
    loadConversation.mockReturnValueOnce(
      new Promise((resolve) => {
        complete = resolve
      }),
    )
    const wrapper = await mountChat()
    useUserStore().logout()
    complete({
      conversation: { id, title: '旧账号会话' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 1,
          requestId: 'request-0000000001',
          userContent: '不应出现的旧记录',
          assistantContent: '旧账号回答',
          status: 'COMPLETED',
          sources: [],
        },
      ],
    })
    await flushPromises()
    expect(wrapper.text()).not.toContain('不应出现的旧记录')
    expect(wrapper.text()).not.toContain('旧账号回答')
  })

  it('reuses the request ID when retrying a persisted failed turn', async () => {
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    sendChat.mockRejectedValueOnce(new Error('network failed'))
    const wrapper = await mountChat()
    await send(wrapper, '记住我的预算')
    const requestId = sendChat.mock.calls[0]![4]!.requestId
    await wrapper.get('.chat-retry').trigger('click')
    await flushPromises()
    expect(sendChat.mock.calls[1]![4]!.requestId).toBe(requestId)
    expect(wrapper.findAll('.chat-message')).toHaveLength(2)
  })

  it('opens from the launcher, focuses the composer, and restores the launcher after minimizing or Escape', async () => {
    const wrapper = await mountChat()
    expect(wrapper.find('.chat-sidebar').exists()).toBe(false)
    expect(wrapper.get('.chat-panel').isVisible()).toBe(true)
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(false)
    expect(document.activeElement).toBe(wrapper.get('textarea').element)
    expect(wrapper.get('.chat-launcher').attributes('aria-expanded')).toBe('true')
    await wrapper.get('[aria-label="收起智能客服"]').trigger('click')
    expect(wrapper.get('.chat-panel').isVisible()).toBe(false)
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    expect(wrapper.get('.chat-launcher').attributes('aria-expanded')).toBe('false')
    expect(document.activeElement).toBe(wrapper.get('.chat-launcher').element)
    await wrapper.get('.chat-launcher').trigger('click')
    expect(wrapper.get('.chat-panel').isVisible()).toBe(true)
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(false)
    expect(document.activeElement).toBe(wrapper.get('textarea').element)
    await wrapper.get('textarea').trigger('keydown', { key: 'Escape' })
    expect(wrapper.get('.chat-panel').isVisible()).toBe(false)
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    expect(document.activeElement).toBe(wrapper.get('.chat-launcher').element)
  })

  it('sends a trimmed message and includes completed turns on the next request', async () => {
    const wrapper = await mountChat()
    await send(wrapper, '  我叫小明  ')
    expect(sendChat).toHaveBeenNthCalledWith(
      1,
      '我叫小明',
      [],
      expect.any(AbortSignal),
      expect.any(Function),
      expect.any(Object),
    )
    expect(wrapper.get('.is-user').text()).toBe('我叫小明')
    expect(wrapper.get('.is-assistant').text()).toBe('你好，很高兴认识你。')
    await send(wrapper, '我叫什么？')
    expect(sendChat).toHaveBeenNthCalledWith(
      2,
      '我叫什么？',
      [
        { role: 'user', content: '我叫小明' },
        { role: 'assistant', content: '你好，很高兴认识你。' },
      ],
      expect.any(AbortSignal),
      expect.any(Function),
      expect.any(Object),
    )
    expect(localStorage.getItem('chat')).toBeNull()
  })

  it('prevents blank messages and duplicate submissions while waiting', async () => {
    const pending = deferred()
    sendChat.mockReturnValue(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '   ')
    expect(sendChat).not.toHaveBeenCalled()
    await send(wrapper, '你好')
    await send(wrapper, '重复发送')
    expect(sendChat).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('正在回复…')
    pending.resolve('回复')
    await flushPromises()
  })

  it('sends on Enter and leaves Shift+Enter and IME composition to the textarea', async () => {
    const wrapper = await mountChat()
    const input = wrapper.get('textarea')
    await input.setValue('你好')
    await input.trigger('keydown', { key: 'Enter', isComposing: true })
    await input.trigger('keydown', { key: 'Enter', shiftKey: true })
    expect(sendChat).not.toHaveBeenCalled()
    await input.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    expect(sendChat).toHaveBeenCalledTimes(1)
  })

  it('retries a failed turn without duplicating messages or including the failed turn as history', async () => {
    sendChat.mockRejectedValueOnce(new Error('private upstream detail'))
    const wrapper = await mountChat()
    await send(wrapper, '你好')
    expect(wrapper.text()).toContain('智能客服暂时无法连接，请稍后重试')
    expect(wrapper.text()).not.toContain('private upstream')
    await wrapper.get('.chat-retry').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.chat-message')).toHaveLength(2)
    expect(wrapper.get('.is-assistant').text()).toBe('你好，很高兴认识你。')
    expect(sendChat).toHaveBeenLastCalledWith(
      '你好',
      [],
      expect.any(AbortSignal),
      expect.any(Function),
      expect.any(Object),
    )
  })

  it('renders deltas before completion and preserves partial text when stopped', async () => {
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '第一轮')
    const onDelta = sendChat.mock.calls[0]![3]
    onDelta('你好，**欢迎**')
    await flushPromises()
    expect(wrapper.get('.is-assistant strong').text()).toBe('欢迎')
    expect(wrapper.find('.chat-markdown.is-streaming').exists()).toBe(true)
    expect(wrapper.get('.chat-send').text()).toContain('停止回复')
    await wrapper.get('.chat-send').trigger('click')
    expect(wrapper.get('.is-assistant').text()).toContain('你好，欢迎')
    expect(wrapper.text()).toContain('已停止回复')
    expect(wrapper.find('.chat-markdown.is-streaming').exists()).toBe(false)
    onDelta('过期增量')
    pending.resolve('过期完整回复')
    await flushPromises()
    expect(wrapper.text()).not.toContain('过期')
    await send(wrapper, '第二轮')
    expect(sendChat.mock.calls[1]![1]).toEqual([])
  })

  it('keeps partial text on a stream failure and clears it before retrying', async () => {
    sendChat.mockImplementationOnce(async (_message, _history, _signal, onDelta) => {
      onDelta('未完成的回答')
      throw new Error('private upstream details')
    })
    const wrapper = await mountChat()
    await send(wrapper, '你好')
    expect(wrapper.get('.is-assistant').text()).toContain('未完成的回答')
    expect(wrapper.text()).toContain('智能客服暂时无法连接，请稍后重试')
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    await wrapper.get('.chat-retry').trigger('click')
    expect(wrapper.text()).not.toContain('未完成的回答')
    sendChat.mock.calls[1]![3]('重新生成')
    await flushPromises()
    expect(wrapper.get('.is-assistant').text()).toBe('重新生成')
    pending.resolve('重新生成的完整回复')
    await flushPromises()
    expect(wrapper.get('.is-assistant').text()).toBe('重新生成的完整回复')
    expect(wrapper.findAll('.chat-message')).toHaveLength(2)
  })

  it('stops an outstanding reply and discards its late response', async () => {
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '第一轮')
    const signal = sendChat.mock.calls[0]![2]
    await wrapper.get('.chat-send').trigger('click')
    expect(signal.aborted).toBe(true)
    expect(wrapper.text()).toContain('已停止回复')
    await send(wrapper, '第二轮')
    pending.resolve('不应该出现的旧回复')
    await flushPromises()
    expect(wrapper.text()).not.toContain('不应该出现的旧回复')
    expect(sendChat).toHaveBeenLastCalledWith(
      '第二轮',
      [],
      expect.any(AbortSignal),
      expect.any(Function),
      expect.any(Object),
    )
  })

  it('shows query progress and product links, and carries candidate references into follow-ups', async () => {
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '找 200 元以内的玩偶')
    const options = sendChat.mock.calls[0]![4]!
    options.onStatus?.('正在查询商品…')
    await flushPromises()
    expect(wrapper.text()).toContain('正在查询商品…')
    options.onSources?.({
      kind: 'products',
      products: [{ id: 7, name: 'GPT 玩偶', price: 129, stock: 5 }],
    })
    await flushPromises()
    expect(wrapper.get('.chat-result').attributes('href')).toBe('/products/7')
    expect(wrapper.get('.chat-result').text()).toContain('¥129.00')
    pending.resolve('找到一款合适的玩偶。')
    await flushPromises()
    await send(wrapper, '它还有货吗？')
    expect(sendChat.mock.calls[1]![1][1]!.content).toContain('GPT 玩偶 /products/7')
  })

  it('forwards the logged-in token, shows own-order links and drops late results after logout', async () => {
    useUserStore().login({
      token: 'own-user-token',
      user: { id: 11, username: 'user', role: 'user' },
    })
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '查我的订单')
    const options = sendChat.mock.calls[0]![4]!
    expect(options.token).toBe('own-user-token')
    options.onSources?.({
      kind: 'orders',
      orders: [{ id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID' }],
    })
    await flushPromises()
    expect(wrapper.get('.chat-order-number').attributes('href')).toBe('/orders/20')
    expect(wrapper.find('.chat-order-result .chat-result').exists()).toBe(false)
    expect(wrapper.text()).toContain('ORDER-20')
    useUserStore().logout()
    await flushPromises()
    options.onSources?.({
      kind: 'orders',
      orders: [{ id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID' }],
    })
    pending.resolve('过期订单回复')
    await flushPromises()
    expect(wrapper.find('.chat-order-number').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('ORDER-20')
  })

  it('links order numbers in the reply without repeating the queried orders below it', async () => {
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    sendChat.mockImplementationOnce(async (_message, _history, _signal, _onDelta, options) => {
      options?.onSources?.({
        kind: 'orders',
        orders: [
          { id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID' },
          { id: 21, orderNo: 'ORDER-21', totalAmount: 99, status: 'SHIPPED' },
        ],
      })
      return '最近的订单是 **ORDER-20** 和 ORDER-21。'
    })
    const wrapper = await mountChat()
    await send(wrapper, '查最近买的商品')
    const answer = wrapper.get('.is-assistant')
    expect(answer.findAll('.chat-markdown a').map((link) => link.attributes('href'))).toEqual([
      '/orders/20',
      '/orders/21',
    ])
    expect(answer.find('.chat-order-result').exists()).toBe(false)
    expect(answer.find('.chat-refund-select').exists()).toBe(false)
  })

  it('restores clickable order numbers from saved replies and source snapshots', async () => {
    const id = '10000000-0000-0000-0000-000000000001'
    listConversations.mockResolvedValue({
      conversations: [{ id, title: '查最近买的商品' }],
      pagination: { currentPage: 1, pageCount: 1 },
    })
    loadConversation.mockResolvedValue({
      conversation: { id, title: '查最近买的商品' },
      busy: false,
      hasMore: false,
      turns: [
        {
          id: 1,
          requestId: 'request-0000000001',
          turnNumber: 1,
          userContent: '查最近买的商品',
          assistantContent: '您的订单号是 ORDER-20。',
          status: 'COMPLETED',
          errorMessage: null,
          sources: [
            {
              kind: 'orders',
              orders: [{ id: 20, orderNo: 'ORDER-20', totalAmount: 129, status: 'PAID' }],
            },
          ],
        },
      ],
    })
    useUserStore().login({ token: 'owner-token', user: { id: 7, username: 'owner', role: 'user' } })
    const wrapper = await mountChat()
    expect(wrapper.get('.chat-markdown a').attributes('href')).toBe('/orders/20')
    expect(wrapper.find('.chat-order-result').exists()).toBe(false)
    expect(sendChat).not.toHaveBeenCalled()
  })

  it('clears a conversation and aborts a pending request without restoring late replies', async () => {
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '你好')
    const signal = sendChat.mock.calls[0]![2]
    await wrapper.get('[aria-label="清空对话"]').trigger('click')
    expect(signal.aborted).toBe(true)
    pending.resolve('过期回复')
    await flushPromises()
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
    expect(wrapper.find('.chat-welcome').exists()).toBe(true)
  })

  it('discards an old accounts late reply when the account changes', async () => {
    const store = useUserStore()
    store.login({ token: 'first-token', user: { id: 1, username: 'first', role: 'user' } })
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    const wrapper = await mountChat()
    await send(wrapper, '账号一的消息')
    store.login({ token: 'second-token', user: { id: 2, username: 'second', role: 'user' } })
    await flushPromises()
    expect(sendChat.mock.calls[0]![2].aborted).toBe(true)
    pending.resolve('账号一的回复')
    await flushPromises()
    expect(wrapper.findAll('.chat-message')).toHaveLength(0)
  })

  it('renders gift suggestions as formatted Markdown and keeps the original reply in history', async () => {
    const reply = [
      '没问题！可以给您一些通用的**灵感方向**。',
      '',
      '🎁 **给注重生活品质的朋友/长辈**',
      '* **香氛类**：香薰蜡烛、无火扩香或小众香水。',
      '* **家居好物**：舒适的真丝眼罩或精致的咖啡杯。',
      '',
      '💌 **万能不出错的选择**',
      '* **绿植盆栽**：绿萝、多肉或鲜花束。',
      '',
      '*(温馨提示：确定好礼物后，建议您直接在商城页面搜索选购~)*',
    ].join('\n')
    sendChat.mockResolvedValueOnce(reply)
    const wrapper = await mountChat()
    await send(wrapper, '给我一些送礼灵感')
    const answer = wrapper.get('.is-assistant')
    expect(answer.findAll('strong').map((item) => item.text())).toEqual([
      '灵感方向',
      '给注重生活品质的朋友/长辈',
      '香氛类',
      '家居好物',
      '万能不出错的选择',
      '绿植盆栽',
    ])
    expect(answer.findAll('ul')).toHaveLength(2)
    expect(answer.findAll('li')).toHaveLength(3)
    expect(answer.get('em').text()).toContain('温馨提示')
    expect(answer.text()).not.toContain('*')
    await send(wrapper, '预算 200 元')
    expect(sendChat).toHaveBeenLastCalledWith(
      '预算 200 元',
      [
        { role: 'user', content: '给我一些送礼灵感' },
        { role: 'assistant', content: reply },
      ],
      expect.any(AbortSignal),
      expect.any(Function),
      expect.any(Object),
    )
  })

  it('keeps user Markdown and HTML as literal text', async () => {
    const message = '**我的预算** <b>200 元</b>\n不要香水'
    const wrapper = await mountChat()
    await send(wrapper, message)
    const question = wrapper.get('.is-user')
    expect(question.text()).toBe(message)
    expect(question.find('strong, b, br').exists()).toBe(false)
  })

  it('allows safe Markdown links without rendering unsafe URLs or remote images', async () => {
    sendChat.mockResolvedValueOnce(
      [
        '[查看商品](/products)',
        '[执行脚本](javascript:alert%281%29)',
        '[编码脚本](jav&#x61;script:alert%281%29)',
        '[数据链接](data:text/html;base64,PHNjcmlwdD4=)',
        '![图片](https://example.com/image.png)',
      ].join('\n'),
    )
    const wrapper = await mountChat()
    await send(wrapper, '看看商品')
    const answer = wrapper.get('.is-assistant')
    expect(answer.findAll('a')).toHaveLength(1)
    expect(answer.get('a').attributes('href')).toBe('/products')
    expect(answer.find('img').exists()).toBe(false)
  })

  it('escapes raw model HTML and translates controls without changing messages', async () => {
    const reply = '<img src=x onerror=alert(1)>\n原文回复'
    sendChat.mockResolvedValueOnce(reply)
    const wrapper = await mountChat()
    await send(wrapper, '中文输入')
    setLocale('en')
    await flushPromises()
    expect(wrapper.get('.is-assistant').text()).toBe(reply)
    expect(wrapper.find('.is-assistant img').exists()).toBe(false)
    expect(wrapper.get('.chat-heading h2').text()).toBe('AI assistant')
    expect(wrapper.get('.is-user').text()).toBe('中文输入')
  })

  it('toggles the launcher from the AI button after the cart and restores both saved choices', async () => {
    const { wrapper } = await mountShop()
    const button = wrapper.get('.ai-toggle')
    expect(wrapper.get('.cart-link').element.nextElementSibling).toBe(button.element)
    expect(button.attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(false)
    await button.trigger('click')
    expect(button.attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    expect(wrapper.get('.chat-panel').isVisible()).toBe(false)
    expect(localStorage.getItem(CHAT_ENABLED_STORAGE_KEY)).toBe('true')
    setLocale('en')
    await flushPromises()
    expect(button.attributes('aria-label')).toBe('Hide AI assistant')

    wrapper.unmount()
    const restored = (await mountShop()).wrapper
    expect(restored.get('.ai-toggle').attributes('aria-pressed')).toBe('true')
    expect(restored.get('.chat-launcher').isVisible()).toBe(true)
    await restored.get('.ai-toggle').trigger('click')
    expect(restored.get('.chat-launcher').isVisible()).toBe(false)
    expect(localStorage.getItem(CHAT_ENABLED_STORAGE_KEY)).toBe('false')

    restored.unmount()
    const hidden = (await mountShop()).wrapper
    expect(hidden.get('.ai-toggle').attributes('aria-pressed')).toBe('false')
    expect(hidden.get('.chat-launcher').isVisible()).toBe(false)
  })

  it('hides the open panel, stops a pending reply, and keeps completed messages when enabled again', async () => {
    const wrapper = await mountChat()
    await send(wrapper, '第一轮')
    const pending = deferred()
    sendChat.mockReturnValueOnce(pending.promise)
    await send(wrapper, '第二轮')
    const signal = sendChat.mock.calls[1]![2]
    await wrapper.setProps({ enabled: false })
    expect(wrapper.isVisible()).toBe(false)
    expect(signal.aborted).toBe(true)
    pending.resolve('不应该出现的旧回复')
    await flushPromises()
    await wrapper.setProps({ enabled: true })
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    expect(wrapper.get('.chat-panel').isVisible()).toBe(false)
    await wrapper.get('.chat-launcher').trigger('click')
    expect(wrapper.get('.chat-panel').isVisible()).toBe(true)
    expect(wrapper.text()).toContain('你好，很高兴认识你。')
    expect(wrapper.text()).toContain('已停止回复')
    expect(wrapper.text()).not.toContain('不应该出现的旧回复')
  })

  it('keeps chat across shop routes for all roles and hides it on admin or login pages', async () => {
    const { wrapper, router } = await mountShop()
    await wrapper.get('.ai-toggle').trigger('click')
    await wrapper.get('.chat-launcher').trigger('click')
    const widget = wrapper.getComponent(CustomerChat)
    await send(widget, '你好')
    await router.push('/products')
    expect(wrapper.get('.ai-toggle').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(false)
    expect(wrapper.get('.chat-panel').isVisible()).toBe(true)
    expect(wrapper.text()).toContain('你好，很高兴认识你。')
    await router.push('/admin')
    expect(wrapper.find('.chat-launcher').exists()).toBe(false)
    await router.push('/login')
    expect(wrapper.find('.chat-launcher').exists()).toBe(false)
    await router.push('/')
    expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    for (const role of ['admin', 'super_admin'] as const) {
      useUserStore().login({
        token: `${role}-token`,
        user: { id: role === 'admin' ? 3 : 4, username: role, role },
      })
      await flushPromises()
      expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
      expect(wrapper.get('.ai-toggle').isVisible()).toBe(true)
      expect(wrapper.getComponent(CustomerChat).find('.chat-sidebar').exists()).toBe(true)
      await wrapper.get('.ai-toggle').trigger('click')
      expect(wrapper.get('.chat-launcher').isVisible()).toBe(false)
      await wrapper.get('.ai-toggle').trigger('click')
      expect(wrapper.get('.chat-launcher').isVisible()).toBe(true)
    }
  })
})
