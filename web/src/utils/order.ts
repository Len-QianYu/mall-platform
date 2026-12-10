import { ElMessage } from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, Order, OrderStatus, RefundReason, RefundStatus } from '@/types/api'
import { t } from '@/i18n'
import { ORDER_STATUS } from '@/utils/format'

// 退款申请单独提交理由，不通过订单状态变更直接执行退款。
export type UserOrderAction = 'cancel' | 'confirm'

const SUCCESS_MESSAGE: Record<UserOrderAction, string> = {
  cancel: '订单已取消',
  confirm: '已确认收货',
}

export const isRefundPending = (
  status: OrderStatus,
  requestedAt?: string | null,
  refundStatus?: RefundStatus | null,
): boolean => status === 'PAID' && !!requestedAt && (!refundStatus || refundStatus === 'PENDING')

export const buyerOrderStatusLabel = (order: Order): string => {
  if (isRefundPending(order.status, order.refundRequestedAt, order.refundStatus))
    return '退款待审核'
  if (order.status === 'PAID') return '待发货'
  if (order.status === 'SHIPPED') return '待收货'
  return ORDER_STATUS[order.status]?.label ?? order.status
}

export const canRequestRefund = (order: Order): boolean =>
  order.status === 'PAID' &&
  !isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)

export const refundStatusLabel = (order: Order): string => {
  if (isRefundPending(order.status, order.refundRequestedAt, order.refundStatus))
    return '退款待审核'
  return {
    PENDING: '退款待审核',
    APPROVED: '已退款',
    REJECTED: '退款申请已驳回',
    WITHDRAWN: '退款申请已撤回',
  }[order.refundStatus ?? 'APPROVED']
}

export const withdrawOrderRefund = async (order: Order): Promise<boolean> => {
  try {
    const { data } = await request.post<ApiResult>('/order/refund/withdraw', {
      id: order.id,
      refundRequestId: order.refundRequestId,
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '撤回退款申请失败'))
      return false
    }
    ElMessage.success(t('退款申请已撤回'))
    return true
  } catch {
    ElMessage.error(t('撤回退款申请失败'))
    return false
  }
}

export const requestOrderRefund = async (id: number, reason: RefundReason): Promise<boolean> => {
  try {
    const { data } = await request.post<ApiResult>('/order/refund', { id, reason })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '提交退款申请失败'))
      return false
    }
    ElMessage.success(t('退款申请已提交，请等待管理员审核'))
    return true
  } catch {
    ElMessage.error(t('提交退款申请失败'))
    return false
  }
}

// 订单列表和订单详情共用；返回是否成功，调用方据此刷新数据
export const changeOrderStatus = async (id: number, action: UserOrderAction): Promise<boolean> => {
  try {
    const { data } = await request.post<ApiResult>(`/order/${action}`, { id })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '操作失败'))
      return false
    }
    ElMessage.success(t(SUCCESS_MESSAGE[action]))
    return true
  } catch {
    ElMessage.error(t('操作失败'))
    return false
  }
}
