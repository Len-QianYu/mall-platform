import request from '@/utils/request'
import type { ApiResult } from '@/types/api'
import type { SupportCreate, SupportDetail, SupportList, SupportTicket } from '@/types/support'

const endpoint = (admin: boolean) => (admin ? '/admin/support/tickets' : '/support/tickets')
export const OPEN_HUMAN_SUPPORT = 'mall:open-human-support'
export function openHumanSupportConversation(ticketId: string) {
  if (/^[0-9a-f-]{36}$/i.test(ticketId))
    window.dispatchEvent(new CustomEvent(OPEN_HUMAN_SUPPORT, { detail: { ticketId } }))
}
async function payload<T extends object>(
  operation: Promise<{ data: ApiResult & { payload: T } }>,
): Promise<T> {
  const { data } = await operation
  if (!data.status) throw new Error(data.payload.message || '工单请求失败，请重试')
  return data.payload
}
export const listSupportTickets = (
  admin: boolean,
  params: { page?: number; status?: string; mine?: boolean },
) => payload<SupportList>(request.get(endpoint(admin), { params }))
export const loadSupportTicket = (admin: boolean, id: string, before?: number) =>
  payload<SupportDetail>(request.get(`${endpoint(admin)}/${id}`, { params: { before } }))
export const createSupportTicket = async (fields: SupportCreate) =>
  (await payload<{ ticket: SupportTicket }>(request.post(endpoint(false), fields))).ticket
export const replySupportTicket = (
  admin: boolean,
  id: string,
  requestId: string,
  content: string,
) => payload(request.post(`${endpoint(admin)}/${id}/reply`, { requestId, content }))
export const updateSupportTicket = (admin: boolean, id: string, action: 'claim' | 'resolve') =>
  payload(request.post(`${endpoint(admin)}/${id}/${action}`))
export const deleteResolvedSupportTicket = (id: string) =>
  payload(request.post(`${endpoint(true)}/${id}/delete`))
