import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import PaymentsView from '@/views/admin/PaymentsView.vue'
import { setLocale } from '@/i18n'
import type { AdminPayment, ApiResult, Pagination } from '@/types/api'

type PaymentResponse = { data: ApiResult<{ payments: AdminPayment[]; pagination: Pagination }> }
const { get } = vi.hoisted(() => ({
  get: vi.fn<(url: string, config?: { params: object }) => Promise<PaymentResponse>>(),
}))
vi.mock('@/utils/request', () => ({ default: { get } }))
enableAutoUnmount(afterEach)

const payment = (changes: Partial<AdminPayment> = {}): AdminPayment => ({
  id: 99,
  paymentNo: 'TEST-PAYMENT-99',
  tradeNo: 'PROVIDER-99',
  orderId: 42,
  userId: 7,
  orderNo: 'TEST-ORDER-42',
  buyerName: '购买者张三',
  buyerUsername: 'buyer_zhang',
  amount: 33.6,
  method: 'ALIPAY',
  status: 'SUCCESS',
  paidAt: '2026-12-05T10:20:00',
  createdAt: '2026-12-05T10:19:00',
  updatedAt: '2026-12-05T10:20:00',
  ...changes,
})

const page = async (rows = [payment()]) => {
  get.mockResolvedValue({
    data: {
      status: true,
      payload: {
        payments: rows,
        pagination: { total: rows.length, pageSize: 10, pageCount: 1, currentPage: 1 },
      },
    },
  })
  const wrapper = mount(PaymentsView, {
    global: { stubs: { ElTooltip: { template: '<slot />' } } },
  })
  await flushPromises()
  return wrapper
}

describe('admin payment buyer information', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset()
  })
  afterEach(() => setLocale('zh-CN'))

  it('shows the buyer and order number as plain text', async () => {
    const wrapper = await page()
    const headers = wrapper.findAll('thead th').map((node) => node.text())
    expect(headers).toContain('买家')
    expect(headers).toContain('订单号')
    expect(headers).not.toContain('订单 ID')
    expect(headers).not.toContain('用户 ID')
    const table = wrapper.get('.payments-table')
    expect(table.text()).toContain('购买者张三')
    expect(table.text()).toContain('@buyer_zhang')
    expect(table.text()).toContain('TEST-ORDER-42')
    expect(table.text()).toContain('PROVIDER-99')
    expect(table.find('a').exists()).toBe(false)
    await table.get('.payment-buyer-name').trigger('click')
    expect(get).toHaveBeenCalledTimes(1)
  })

  it('falls back to the account when the buyer has no name and keeps incomplete records visible', async () => {
    const wrapper = await page([
      payment({ buyerName: '  ' }),
      payment({ id: 100, buyerName: null, buyerUsername: null, orderNo: null }),
    ])
    expect(wrapper.findAll('.payment-buyer-name').map((node) => node.text())).toEqual([
      'buyer_zhang',
      '—',
    ])
    expect(wrapper.findAll('.el-table__body tbody tr')).toHaveLength(2)
    expect(wrapper.text()).not.toContain('undefined')
  })

  it('translates labels without changing buyer identity or order numbers', async () => {
    const wrapper = await page()
    setLocale('en')
    await flushPromises()
    const headers = wrapper.findAll('thead th').map((node) => node.text())
    expect(headers).toContain('Buyer')
    expect(headers).toContain('Order number')
    expect(wrapper.text()).toContain('购买者张三')
    expect(wrapper.text()).toContain('@buyer_zhang')
    expect(wrapper.text()).toContain('TEST-ORDER-42')
  })
})
