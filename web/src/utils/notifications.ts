import type { NotificationItem, OrderNotification, ProductNotification } from '@/types/api'
import { t } from '@/i18n'
import { formatMoney } from '@/utils/format'
import {
  notificationDescription as productDescription,
  PRODUCT_NOTIFICATION_LABELS,
} from '@/utils/productNotifications'

export const isProductNotification = (item: NotificationItem): item is ProductNotification =>
  item.type === 'LISTED' || item.type === 'PRICE_DROP' || item.type === 'PRICE_RISE'

export const notificationKey = (item: NotificationItem): string => `${item.type}:${item.id}`
export const isSupportNotification = (
  item: NotificationItem,
): item is import('@/types/api').SupportNotification =>
  item.type === 'SUPPORT_TICKET' || item.type === 'SUPPORT_REPLY'

export const notificationIcon = (item: NotificationItem): string => {
  if (isSupportNotification(item)) return 'headset'
  switch (item.type) {
    case 'ORDER_SHIPPED':
      return 'truck'
    case 'NEW_ORDER':
      return 'receipt'
    case 'ANNOUNCEMENT':
      return 'megaphone'
    case 'PRICE_DROP':
      return 'trend-down'
    case 'PRICE_RISE':
      return 'trend-up'
    default:
      return 'gift'
  }
}

export const notificationIconTone = (item: NotificationItem): string => {
  if (isSupportNotification(item) || item.type === 'ORDER_SHIPPED') return 'info'
  if (item.type === 'PRICE_DROP') return 'success'
  if (item.type === 'PRICE_RISE' || item.type === 'ANNOUNCEMENT') return 'warning'
  return 'primary'
}

export const notificationLabel = (item: NotificationItem): string => {
  if (isSupportNotification(item))
    return item.type === 'SUPPORT_TICKET' ? '客服工单' : '人工客服回复'
  if (item.type === 'ANNOUNCEMENT') return '公告通知'
  if (item.type === 'NEW_ORDER') return '新订单'
  if (item.type === 'ORDER_SHIPPED') return '已发货'
  return PRODUCT_NOTIFICATION_LABELS[item.type]
}

export const notificationName = (item: NotificationItem): string => {
  if (isSupportNotification(item)) return item.title
  if (item.type === 'ANNOUNCEMENT') return item.title
  return isProductNotification(item)
    ? item.productName
    : t('订单 {orderNo}', { orderNo: item.orderNo })
}

export const notificationPerson = (username: string, name?: string | null): string =>
  name?.trim() && name.trim() !== username ? `${name.trim()} (${username})` : username

export const orderBuyer = (item: OrderNotification): string => {
  const name = item.buyerName?.trim()
  return name && name !== item.buyerUsername
    ? `${name} (${item.buyerUsername})`
    : item.buyerUsername
}

export const notificationDescription = (item: NotificationItem): string => {
  if (isSupportNotification(item)) return t(item.content)
  if (item.type === 'ANNOUNCEMENT') return item.content
  if (item.type === 'NEW_ORDER')
    return t('买家：{buyer} · 金额：{amount}', {
      buyer: orderBuyer(item),
      amount: formatMoney(item.totalAmount),
    })
  if (item.type === 'ORDER_SHIPPED')
    return t('你的订单 {orderNo} 已发货，请留意收货', { orderNo: item.orderNo })
  return productDescription(item)
}

export const notificationTarget = (
  item: NotificationItem,
  fromNotifications = false,
  admin = false,
) => {
  if (isSupportNotification(item))
    return {
      name: item.type === 'SUPPORT_TICKET' ? 'admin_support_tickets' : 'support_tickets',
      query: { ticketId: item.ticketId },
    }
  if (item.type === 'ANNOUNCEMENT') return { name: admin ? 'admin_notifications' : 'notifications' }
  const query = fromNotifications ? { from: 'notifications' } : {}
  if (item.type === 'NEW_ORDER')
    return { name: 'admin_orders', query: { orderId: String(item.orderId), ...query } }
  if (item.type === 'ORDER_SHIPPED')
    return { name: 'order_detail', params: { id: item.orderId }, query }
  return { name: 'product_detail', params: { id: item.productId } }
}
