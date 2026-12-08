import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import ChatMarkdown from '@/components/shop/ChatMarkdown.vue'
import { renderChatMarkdown } from '@/utils/chatMarkdown'
import type { ChatOrder } from '@/utils/chat'

enableAutoUnmount(afterEach)
const orders: ChatOrder[] = [
  { id: 20, orderNo: 'ORDER-20261208', totalAmount: 129, status: 'PAID' },
]

describe('order numbers in support replies', () => {
  it('links known numbers in text, bold, tables and inline code to the source order ID', () => {
    const { html, linkedOrderIds } = renderChatMarkdown(
      '订单 ORDER-20261208。\n\n**ORDER-20261208**，`ORDER-20261208`\n\n| 订单 |\n| --- |\n| ORDER-20261208 |',
      orders,
    )
    const element = document.createElement('div')
    element.innerHTML = html
    expect([...element.querySelectorAll('a')].map((link) => link.getAttribute('href'))).toEqual([
      '/orders/20',
      '/orders/20',
      '/orders/20',
      '/orders/20',
    ])
    expect(element.querySelector('strong a')).not.toBeNull()
    expect(element.querySelector('a code')).not.toBeNull()
    expect(element.querySelector('td a')).not.toBeNull()
    expect([...linkedOrderIds]).toEqual([20])
  })

  it('uses the verified order ID for existing Markdown links without nesting anchors', () => {
    const { html } = renderChatMarkdown('[ORDER-20261208](/orders/999)', orders)
    const element = document.createElement('div')
    element.innerHTML = html
    expect(element.querySelectorAll('a')).toHaveLength(1)
    expect(element.querySelector('a')?.getAttribute('href')).toBe('/orders/20')
    expect(element.querySelector('a a')).toBeNull()
  })

  it('leaves unknown numbers, longer numbers and code blocks unlinked', () => {
    const { html, linkedOrderIds } = renderChatMarkdown(
      'ORDER-999，ORDER-202612080，XORDER-20261208\n\n```text\nORDER-20261208\n```',
      orders,
    )
    expect(html).not.toContain('<a ')
    expect(linkedOrderIds.size).toBe(0)
    expect(html).toContain('<pre>')
  })

  it('does not invent links for ambiguous references or turn raw HTML into executable markup', () => {
    const { html } = renderChatMarkdown('<img src=x onerror=alert(1)> ORDER-20261208', [
      ...orders,
      { ...orders[0]!, id: 21 },
    ])
    expect(html).not.toContain('<img')
    expect(html).not.toContain('<a ')
  })

  it('updates as text and sources arrive and navigates through Vue Router on click', async () => {
    const page = { template: '<p>page</p>' }
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: page },
        { path: '/orders/:id', component: page },
      ],
    })
    await router.push('/')
    const wrapper = mount(ChatMarkdown, {
      props: { content: '订单 ORDER-2026', streaming: true },
      global: { plugins: [router] },
    })
    await wrapper.setProps({ orders })
    expect(wrapper.find('a').exists()).toBe(false)
    await wrapper.setProps({ content: '订单 ORDER-20261208 已支付。' })
    expect(wrapper.get('a').attributes('href')).toBe('/orders/20')
    await wrapper.get('a').trigger('click', { button: 0 })
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/orders/20')
  })
})
