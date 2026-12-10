import MarkdownIt from 'markdown-it'
import Token from 'markdown-it/lib/token.mjs'
import type { ChatOrder } from './chat'

interface OrderLinks {
  orders: Map<string, number>
  pattern?: RegExp
  linkedOrderIds: Set<number>
}

const markdown = new MarkdownIt({ html: false, breaks: true })
markdown.renderer.rules.image = (tokens, index) =>
  markdown.utils.escapeHtml(tokens[index]?.content ?? '')

function orderLink(id: number): Token {
  const token = new Token('link_open', 'a', 1)
  token.attrSet('href', `/orders/${id}`)
  token.attrSet('data-chat-order-id', String(id))
  return token
}

markdown.core.ruler.after('inline', 'chat_order_numbers', (state) => {
  const { orders, pattern, linkedOrderIds } = state.env as OrderLinks
  if (!pattern) return
  for (const block of state.tokens) {
    if (!block.children) continue
    const result: Token[] = []
    let insideLink = false
    for (const [index, token] of block.children.entries()) {
      if (token.type === 'link_open') {
        insideLink = true
        const end = block.children.findIndex(
          (item, position) => position > index && item.type === 'link_close',
        )
        const text = block.children
          .slice(index + 1, end)
          .map((item) => item.content)
          .join('')
        const ids = new Set([...text.matchAll(pattern)].map((match) => orders.get(match[0])!))
        if (ids.size === 1) {
          const id = [...ids][0]!
          token.attrSet('href', `/orders/${id}`)
          token.attrSet('data-chat-order-id', String(id))
          linkedOrderIds.add(id)
        }
      } else if (token.type === 'link_close') {
        insideLink = false
      }
      if (insideLink || !['text', 'code_inline'].includes(token.type)) {
        result.push(token)
        continue
      }
      let offset = 0
      const textToken = (content: string) => {
        const part = new Token(token.type, token.tag, 0)
        part.content = content
        return part
      }
      for (const match of token.content.matchAll(pattern)) {
        if (match.index > offset) result.push(textToken(token.content.slice(offset, match.index)))
        const id = orders.get(match[0])!
        result.push(orderLink(id), textToken(match[0]), new Token('link_close', 'a', -1))
        linkedOrderIds.add(id)
        offset = match.index + match[0].length
      }
      if (offset < token.content.length) result.push(textToken(token.content.slice(offset)))
    }
    block.children = result
  }
})

export function renderChatMarkdown(content: string, references: ChatOrder[] = []) {
  const orders = new Map<string, number>()
  const ambiguous = new Set<string>()
  for (const order of references) {
    if (!Number.isSafeInteger(order.id) || order.id <= 0 || !order.orderNo?.trim()) continue
    const existing = orders.get(order.orderNo)
    if (existing !== undefined && existing !== order.id) ambiguous.add(order.orderNo)
    orders.set(order.orderNo, order.id)
  }
  for (const number of ambiguous) orders.delete(number)
  const numbers = [...orders.keys()].sort((left, right) => right.length - left.length)
  const pattern = numbers.length
    ? new RegExp(
        `(?<![A-Za-z0-9_-])(?:${numbers.map((number) => number.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|')})(?![A-Za-z0-9_-])`,
        'g',
      )
    : undefined
  const environment: OrderLinks = { orders, pattern, linkedOrderIds: new Set() }
  return { html: markdown.render(content, environment), linkedOrderIds: environment.linkedOrderIds }
}
