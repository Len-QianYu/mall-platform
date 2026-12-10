import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ToolControlView from '@/views/admin/ToolControlView.vue'
import { setLocale } from '@/i18n'
import type { ToolControlConfig } from '@/types/toolControl'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
// jsdom 没有画布尺寸；保留真实节点与开关，通过流程插槽验证绑定和连线。
vi.mock('@vue-flow/core', async (importOriginal) => {
  const original = await importOriginal<typeof import('@vue-flow/core')>()
  const { defineComponent, h } = await import('vue')
  return {
    ...original,
    useVueFlow: () => ({ fitView: vi.fn() }),
    Handle: defineComponent({ setup: () => () => h('span') }),
    VueFlow: defineComponent({
      name: 'VueFlow',
      props: ['nodes', 'edges'],
      setup(props, { slots }) {
        return () =>
          h(
            'div',
            (props.nodes as import('@vue-flow/core').Node[]).flatMap(
              (node) => slots['node-control']?.({ data: node.data }) ?? [],
            ),
          )
      },
    }),
  }
})
enableAutoUnmount(afterEach)

const config: ToolControlConfig = {
  enabled: true,
  tools: [
    {
      name: 'search_products',
      label: '商品搜索',
      description: '按关键词、分类、预算和排序查询在售商品',
      enabled: true,
      effectiveEnabled: true,
    },
    {
      name: 'search_knowledge',
      label: '知识检索',
      description: '检索已发布的商城规则、支付、发货和退款知识',
      enabled: false,
      effectiveEnabled: false,
    },
  ],
}
const result = (toolConfig: ToolControlConfig) => ({
  data: { status: true, payload: { toolConfig } },
})

describe('admin tool control', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset().mockResolvedValue(result(config))
    post.mockReset()
  })

  it('loads actual switches and saves only the selected tool', async () => {
    const wrapper = mount(ToolControlView)
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/ai/tools/config')
    expect(wrapper.text()).toContain('商品搜索')
    expect(wrapper.text()).toContain('已停用')
    post.mockResolvedValue(
      result({
        ...config,
        tools: config.tools.map((tool) => ({ ...tool, enabled: false, effectiveEnabled: false })),
      }),
    )
    await wrapper.find('[role="switch"][aria-label="商品搜索"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/ai/tools/config', {
      tools: { search_products: false },
    })
    expect(wrapper.find('[role="switch"][aria-label="商品搜索"]').attributes('aria-checked')).toBe(
      'false',
    )
  })

  it('turns off all tools while preserving their individual choices', async () => {
    const wrapper = mount(ToolControlView)
    await flushPromises()
    post.mockResolvedValue(
      result({
        ...config,
        enabled: false,
        tools: config.tools.map((tool) => ({ ...tool, effectiveEnabled: false })),
      }),
    )
    await wrapper.find('[role="switch"][aria-label="启用工具调用"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/ai/tools/config', { enabled: false })
    expect(wrapper.text()).toContain('工具调用已关闭')
    const product = wrapper.find('[role="switch"][aria-label="商品搜索"]')
    const rag = wrapper.find('[role="switch"][aria-label="知识检索"]')
    expect(product.attributes('aria-disabled')).toBe('true')
    expect(product.attributes('aria-checked')).toBe('true')
    expect(rag.attributes('aria-checked')).toBe('false')
  })

  it('prevents concurrent writes and requires refreshing after an uncertain save', async () => {
    const wrapper = mount(ToolControlView)
    await flushPromises()
    let reject!: (reason: Error) => void
    post.mockReturnValue(
      new Promise((_, rejectPromise) => {
        reject = rejectPromise
      }),
    )
    await wrapper.find('[role="switch"][aria-label="商品搜索"]').trigger('click')
    expect(
      wrapper.find('[role="switch"][aria-label="启用工具调用"]').attributes('aria-disabled'),
    ).toBe('true')
    await wrapper.find('[role="switch"][aria-label="知识检索"]').trigger('click')
    expect(post).toHaveBeenCalledTimes(1)
    reject(new Error('private backend details'))
    await flushPromises()
    expect(wrapper.findAll('[role="switch"]')).toHaveLength(0)
    expect(wrapper.text()).toContain('请刷新确认当前状态后重试')
    expect(wrapper.text()).not.toContain('private backend details')
    await wrapper.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[role="switch"]')).toHaveLength(3)
  })

  it('clears stale settings if refresh fails', async () => {
    const wrapper = mount(ToolControlView)
    await flushPromises()
    get.mockRejectedValueOnce(new Error('private backend details'))
    await wrapper.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('工具配置查询失败')
    expect(wrapper.findAll('[role="switch"]')).toHaveLength(0)
  })

  it('translates tool descriptions and settings', async () => {
    setLocale('en')
    const wrapper = mount(ToolControlView)
    await flushPromises()
    expect(wrapper.text()).toContain('Tool management')
    expect(wrapper.text()).toContain('Product search')
    expect(wrapper.text()).toContain('Knowledge search')
    expect(wrapper.text()).toContain('Disabled')
  })

  it('lays out LangChain, RAG and LangGraph with business branches and reflects RAG changes', async () => {
    const wrapper = mount(ToolControlView)
    await flushPromises()
    const flow = wrapper.findComponent({ name: 'VueFlow' })
    const nodes = flow.props('nodes') as import('@vue-flow/core').Node[]
    expect(nodes.slice(0, 3).map((node) => node.id)).toEqual(['langchain', 'rag', 'langgraph'])
    expect(nodes[0]!.position.x).toBeLessThan(nodes[1]!.position.x)
    expect(nodes[1]!.position.x).toBeLessThan(nodes[2]!.position.x)
    const initialEdges = flow.props('edges') as import('@vue-flow/core').Edge[]
    expect(initialEdges.map((edge) => [edge.source, edge.target])).toEqual([
      ['langchain', 'rag'],
      ['rag', 'langgraph'],
      ['langgraph', 'products'],
      ['langgraph', 'orders'],
      ['langgraph', 'refund'],
    ])
    expect(initialEdges[0]!.style).toMatchObject({ strokeDasharray: '6 5' })
    expect(initialEdges[2]!.style).toMatchObject({ stroke: '#3b82f6' })
    post.mockResolvedValue(
      result({
        ...config,
        tools: config.tools.map((tool) => ({ ...tool, enabled: true, effectiveEnabled: true })),
      }),
    )
    await wrapper.find('[role="switch"][aria-label="知识检索"]').trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/ai/tools/config', {
      tools: { search_knowledge: true },
    })
    expect((flow.props('edges') as import('@vue-flow/core').Edge[])[0]!.style).toMatchObject({
      stroke: '#8b5cf6',
    })
    expect(wrapper.text()).toContain('已启用 2 / 2 个工具')
  })
})
