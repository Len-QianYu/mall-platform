import type { Pagination } from '@/types/api'

export type SupportStatus = 'WAITING' | 'IN_PROGRESS' | 'RESOLVED'
export interface SupportTicket {
  id: string
  userId: number
  subject: string
  orderId: number | null
  orderNo: string | null
  conversationId: string | null
  status: SupportStatus
  assigneeId: number | null
  assigneeName?: string | null
  assigneeAvatarUrl?: string | null
  requesterUsername?: string
  requesterAvatarUrl?: string | null
  createdAt: string
  updatedAt: string
  resolvedAt: string | null
}
export interface SupportMessage {
  id: number
  ticketId: string
  senderType: 'USER' | 'STAFF'
  senderName: string
  senderAvatarUrl?: string | null
  content: string
  createdAt: string
}
export interface SupportContext {
  userContent: string
  assistantContent: string
  status: string
}
export interface SupportDetail {
  ticket: SupportTicket
  messages: SupportMessage[]
  context: SupportContext[]
  hasMore: boolean
}
export interface SupportList {
  tickets: SupportTicket[]
  pagination: Pagination
}
export interface SupportCreate {
  requestId: string
  subject: string
  content: string
  orderId?: number
  conversationId?: string
}
export const supportStatusLabel: Record<SupportStatus, string> = {
  WAITING: '待处理',
  IN_PROGRESS: '处理中',
  RESOLVED: '已解决',
}
