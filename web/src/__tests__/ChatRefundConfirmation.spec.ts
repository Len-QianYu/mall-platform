import { afterEach, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import ChatRefundConfirmation from '@/components/shop/ChatRefundConfirmation.vue'

afterEach(() => vi.useRealTimers())

it('removes confirmation buttons when the five-minute confirmation expires', async () => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-02T12:00:00+08:00'))
  const wrapper = mount(ChatRefundConfirmation, {
    props: {
      disabled: false,
      confirmation: {
        confirmation_id: '20000000-0000-0000-0000-000000000001',
        conversation_id: '10000000-0000-0000-0000-000000000001',
        order_id: 20,
        order_no: 'ORDER-20',
        total_amount: 129,
        product_summary: 'GPT 玩偶 × 1',
        reason: 'OTHER',
        expires_at: '2026-12-02T12:05:00+08:00',
        status: 'PENDING',
      },
    },
    global: { stubs: { RouterLink: { template: '<a><slot /></a>' } } },
  })
  expect(wrapper.find('.refund-confirm').exists()).toBe(true)
  await vi.advanceTimersByTimeAsync(300000)
  expect(wrapper.find('.refund-confirm').exists()).toBe(false)
  expect(wrapper.text()).toContain('退款确认已过期')
  expect(wrapper.emitted('respond')).toBeUndefined()
  wrapper.unmount()
})
