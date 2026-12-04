import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import KnowledgeView from '@/views/admin/KnowledgeView.vue'
import { setLocale } from '@/i18n'
import type { KnowledgeDetail, KnowledgeVersion } from '@/types/knowledge'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
enableAutoUnmount(afterEach)

const version = (changes: Partial<KnowledgeVersion> = {}): KnowledgeVersion => ({
  documentId: 7,
  version: 1,
  title: '退款规则',
  source: '商城售后',
  fileName: 'rules.txt',
  fileType: 'TXT',
  fileSize: 100,
  originalText: '已支付且未发货可申请退款，须管理员审核。',
  pageCount: null,
  chunkCount: 1,
  chunkSize: 800,
  chunkOverlap: 120,
  parseStatus: 'READY',
  indexStatus: 'NOT_INDEXED',
  status: 'DRAFT',
  errorMessage: null,
  effectiveAt: null,
  publishedAt: null,
  createdBy: 3,
  createdAt: '2026-12-02T12:00:00',
  ...changes,
})
const result = (payload: object) => ({ data: { status: true, payload } })
const pagination = { total: 1, currentPage: 1, pageCount: 1, pageSize: 10 }
const details = (v = version()): KnowledgeDetail => ({
  document: { id: v.documentId, latestVersion: v.version, publishedVersion: null },
  activeVersion: null,
  version: v,
  versions: [v],
})
const page = () =>
  mount(KnowledgeView, {
    global: {
      stubs: {
        ElDrawer: {
          props: ['modelValue'],
          template: '<section v-if="modelValue"><slot /></section>',
        },
        ElDialog: {
          props: ['modelValue'],
          template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>',
        },
      },
    },
  })
const click = async (wrapper: ReturnType<typeof page>, text: string) => {
  const button = wrapper.findAll('button').find((button) => button.text().trim() === text)
  expect(button, text).toBeDefined()
  await button!.trigger('click')
  await flushPromises()
}

describe('knowledge management', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset()
    post.mockReset()
    get.mockImplementation((url: string) => {
      if (url.endsWith('/documents'))
        return Promise.resolve(result({ documents: [version()], pagination }))
      if (url.endsWith('/chunks'))
        return Promise.resolve(
          result({
            chunks: [
              {
                id: 'doc-7-v1-c1',
                documentId: 7,
                version: 1,
                chunkIndex: 1,
                text: '退款须审核',
                pageStart: null,
                pageEnd: null,
                charStart: 0,
                charEnd: 6,
              },
            ],
            pagination,
          }),
        )
      return Promise.resolve(result(details()))
    })
  })
  afterEach(() => {
    setLocale('zh-CN')
  })

  it('uses the mine filter without supplying an owner ID', async () => {
    const wrapper = page()
    await flushPromises()
    const checkbox = wrapper.findAll('.el-checkbox').find((node) => node.text() === '我上传的')!
    await checkbox.get('input').setValue(true)
    await click(wrapper, '搜索')
    const calls = get.mock.calls.filter((call) => call[0].endsWith('/documents'))
    const params = calls[calls.length - 1]![1].params
    expect(params.mine).toBe(true)
    expect(params).not.toHaveProperty('userId')
  })

  it('requires review before publishing a parsed draft', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    const publish = wrapper.findAll('button').find((node) => node.text() === '确认发布')!
    expect(publish.attributes('disabled')).toBeDefined()
    const review = wrapper
      .findAll('.el-checkbox')
      .find((node) => node.text().includes('已核对原文'))!
    await review.get('input').setValue(true)
    post.mockResolvedValue(
      result({ version: version({ status: 'PUBLISHED', indexStatus: 'READY' }) }),
    )
    await click(wrapper, '确认发布')
    expect(post).toHaveBeenCalledWith(
      '/admin/ai/knowledge/documents/7/versions/1/publish',
      expect.objectContaining({ effectiveAt: expect.any(String) }),
      expect.any(Object),
    )
  })

  it('retains source text and offers parsing retry after a failure', async () => {
    get.mockImplementation((url: string) =>
      Promise.resolve(
        result(
          url.endsWith('/documents')
            ? { documents: [version({ parseStatus: 'FAILED' })], pagination }
            : url.endsWith('/chunks')
              ? { chunks: [], pagination: { ...pagination, total: 0 } }
              : details(
                  version({
                    parseStatus: 'FAILED',
                    errorMessage: '解析服务暂不可用',
                    chunkCount: 0,
                  }),
                ),
        ),
      ),
    )
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    expect(wrapper.text()).toContain('解析服务暂不可用')
    expect(wrapper.text()).toContain('已支付且未发货可申请退款')
    expect(wrapper.findAll('button').some((node) => node.text() === '重新解析')).toBe(true)
    expect(wrapper.findAll('button').some((node) => node.text() === '确认发布')).toBe(false)
  })

  it('creates a new version instead of overwriting an existing document', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    await click(wrapper, '编辑为新版本')
    post.mockResolvedValue(result({ version: version({ version: 2 }), reused: false }))
    await click(wrapper, '保存草稿并解析')
    expect(post).toHaveBeenCalledWith(
      '/admin/ai/knowledge/documents/7/versions',
      expect.objectContaining({ title: '退款规则', text: expect.stringContaining('管理员审核') }),
      expect.any(Object),
    )
  })

  it('keeps document content while switching the interface to English', async () => {
    const wrapper = page()
    await flushPromises()
    setLocale('en')
    await flushPromises()
    expect(wrapper.text()).toContain('Knowledge base')
    expect(wrapper.text()).toContain('退款规则')
    expect(wrapper.text()).toContain('My uploads')
  })
})
