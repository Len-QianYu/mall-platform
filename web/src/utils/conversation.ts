import request from './request'
import type { ApiResult, Pagination } from '@/types/api'
import {
  readSources,
  readConfirmation,
  readRefundAction,
  type ChatSources,
  type ChatRefundConfirmation,
  type ChatRefundAction,
} from './chat'

export interface Conversation {
  id: string
  title: string
  createdAt: string
  updatedAt: string
}
export interface ConversationTurn {
  id: number
  requestId: string
  turnNumber: number
  userContent: string
  assistantContent: string
  sources: ChatSources[]
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | 'STOPPED'
  errorMessage: string | null
  actionResponse?: ChatRefundAction
}
export interface ConversationPage {
  conversation: Conversation
  turns: ConversationTurn[]
  hasMore: boolean
  busy: boolean
  confirmation?: ChatRefundConfirmation | null
}
export async function listConversations(page = 1) {
  const { data } = await request.get<
    ApiResult<{ conversations: Conversation[]; pagination: Pagination }>
  >('/ai/conversations', { params: { page, pageSize: 20 } })
  if (!data.status) throw new Error(data.payload.message || '加载会话失败')
  if (!Array.isArray(data.payload.conversations) || !data.payload.pagination)
    throw new Error('加载会话失败')
  return data.payload
}
export async function loadConversation(id: string, before?: number): Promise<ConversationPage> {
  const { data } = await request.get<ApiResult<ConversationPage>>(`/ai/conversations/${id}`, {
    params: { before },
  })
  if (!data.status) throw new Error(data.payload.message || '加载会话失败')
  if (
    !data.payload.conversation ||
    data.payload.conversation.id !== id ||
    !Array.isArray(data.payload.turns)
  )
    throw new Error('加载会话失败')
  const confirmation = readConfirmation(data.payload.confirmation)
  if (confirmation && confirmation.conversation_id !== id) throw new Error('加载会话失败')
  return {
    ...data.payload,
    confirmation,
    turns: data.payload.turns.map((turn) => ({
      ...turn,
      actionResponse: readRefundAction(turn.actionResponse),
      sources: turn.sources.map(readSources),
    })),
  }
}
export async function deleteConversation(id: string) {
  const { data } = await request.post<ApiResult>(`/ai/conversations/${id}/delete`)
  if (!data.status) throw new Error(data.payload.message || '删除会话失败')
}
