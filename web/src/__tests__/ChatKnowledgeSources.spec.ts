import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ChatResults from '@/components/shop/ChatResults.vue'

describe('knowledge source cards', () => {
  it('shows citation number, version, filename and PDF page with escaped source text', () => {
    const wrapper = mount(ChatResults, {
      props: {
        knowledge: [
          {
            documentId: 7,
            version: 2,
            title: '退款规则',
            source: '商城售后',
            fileName: 'policy.pdf',
            chunkId: 'doc-7-v2-c1',
            chunkIndex: 1,
            pageStart: 2,
            pageEnd: 3,
            excerpt: '<script>alert(1)</script>退款需审核',
            reference: 1,
          },
        ],
      },
    })
    expect(wrapper.text()).toContain('[1] 退款规则')
    expect(wrapper.text()).toContain('v2 · policy.pdf')
    expect(wrapper.text()).toContain('第 2 页')
    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.findAll('a')).toHaveLength(0)
    expect(wrapper.get('details').text()).toContain('退款需审核')
  })
})
