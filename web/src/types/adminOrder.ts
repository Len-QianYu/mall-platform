import type { Order, OrderItem, OrderTracking } from '@/types/api'

export interface AdminOrderDetail {
  order: Order
  items: OrderItem[]
  tracking?: OrderTracking | null
}
