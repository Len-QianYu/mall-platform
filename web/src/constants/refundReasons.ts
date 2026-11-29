import type { RefundReason } from '@/types/api'

export const REFUND_REASONS: Record<RefundReason, string> = {
  NO_LONGER_NEEDED: '不想要了',
  ORDERED_BY_MISTAKE: '拍错、重复下单',
  FOUND_BETTER_PRICE: '找到更优惠的价格',
  SHIPPING_TOO_SLOW: '发货太慢',
  OTHER: '其他原因',
}

export const refundReasonLabel = (reason: RefundReason | null | undefined): string =>
  reason ? (REFUND_REASONS[reason] ?? reason) : '-'
