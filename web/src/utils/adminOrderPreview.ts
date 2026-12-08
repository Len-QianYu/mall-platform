import type { NotificationItem } from '@/types/api'
import { useAdminOrderPreviewStore } from '@/stores/adminOrderPreview'

export const openAdminOrder = (orderId: number): boolean =>
  useAdminOrderPreviewStore().open(orderId)

export const previewOrderNotification = (item: NotificationItem, admin: boolean): boolean =>
  admin && item.type === 'NEW_ORDER' && openAdminOrder(item.orderId)
