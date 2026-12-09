import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import KnowledgeView from '@/views/admin/KnowledgeView.vue'
import { setLocale } from '@/i18n'
import {
  ElDialog,
  ElDrawer,
  ElDropdownItem,
  ElMessage,
  ElMessageBox,
  ElPagination,
} from 'element-plus'
import { AxiosError, AxiosHeaders } from 'axios'
import type { KnowledgeDetail, KnowledgeVersion } from '@/types/knowledge'

type MockResult = { data: { status: boolean; payload: object } | Blob }
const { get, post } = vi.hoisted(() => ({
  get: vi.fn<(url: string, options?: { params: Record<string, unknown> }) => Promise<MockResult>>(),
  post: vi.fn<(url: string, body: object, options?: object) => Promise<MockResult>>(),
}))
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
  createdByUsername: 'knowledge_admin',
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
          template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>',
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
  expect(button).toBeDefined()
  await button!.trigger('click')
  await flushPromises()
}
const chooseFile = async (wrapper: ReturnType<typeof page>, file: File) => {
  const input = wrapper.get('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
}
const selectPreview = async (wrapper: ReturnType<typeof page>, label: string) => {
  await wrapper.get('.detail-preview-menu-button').trigger('click')
  await flushPromises()
  const item = wrapper.findAllComponents(ElDropdownItem).find((item) => item.text() === label)
  expect(item).toBeDefined()
  await item!.get('[role="menuitem"]').trigger('click')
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
    vi.restoreAllMocks()
    setLocale('zh-CN')
    vi.unstubAllGlobals()
  })

  const allowDeletion = () =>
    vi
      .spyOn(ElMessageBox, 'confirm')
      .mockResolvedValue(
        Object.assign('confirm' as const, { value: '', action: 'confirm' as const }),
      )

  it('shows the uploader username in the document list', async () => {
    const wrapper = page()
    await flushPromises()
    expect(wrapper.get('.el-table__body').text()).toContain('knowledge_admin')
    expect(wrapper.get('.el-table__body').text()).not.toContain('#3')
  })

  it('offers whole-document deletion from the list and cancels without a request', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '删除')
    expect(confirm).toHaveBeenCalledWith(
      expect.stringContaining('全部版本'),
      '删除知识：退款规则',
      expect.objectContaining({ confirmButtonType: 'danger' }),
    )
    expect(post).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('退款规则')
  })

  it('deletes from version details, closes the drawer and refreshes the list', async () => {
    allowDeletion()
    const success = vi.spyOn(ElMessage, 'success')
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    post.mockResolvedValueOnce(result({}))
    get.mockImplementation(async (url) =>
      url.endsWith('/documents')
        ? result({ documents: [], pagination: { ...pagination, total: 0 } })
        : result(details()),
    )
    const drawer = wrapper.findComponent(ElDrawer)
    await drawer
      .findAll('button')
      .find((button) => button.text() === '删除')!
      .trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/ai/knowledge/documents/7/delete', undefined, {
      timeout: 110000,
    })
    expect(drawer.props('modelValue')).toBe(false)
    expect(wrapper.text()).not.toContain('退款规则')
    expect(success).toHaveBeenCalledWith('知识已删除')
  })

  it('uses the server page correction after the last document on a page is deleted', async () => {
    allowDeletion()
    const wrapper = page()
    await flushPromises()
    wrapper.findComponent(ElPagination).vm.$emit('update:current-page', 2)
    await flushPromises()
    post.mockResolvedValueOnce(result({}))
    get.mockResolvedValue(
      result({ documents: [], pagination: { ...pagination, currentPage: 1, total: 0 } }),
    )
    await click(wrapper, '删除')
    expect(wrapper.findComponent(ElPagination).props('currentPage')).toBe(1)
  })

  it.each([false, true])(
    'keeps a retry entry after deletion failure (HTTP error: %s)',
    async (httpError) => {
      allowDeletion()
      const error = vi.spyOn(ElMessage, 'error')
      const wrapper = page()
      await flushPromises()
      await click(wrapper, '查看详情')
      const message = '知识删除未完成，请重试删除'
      const failure = { status: false, payload: { message } }
      if (httpError) {
        post.mockRejectedValueOnce(
          new AxiosError('Request failed', 'ERR_BAD_RESPONSE', undefined, undefined, {
            status: 503,
            statusText: 'Service Unavailable',
            data: failure,
            headers: {},
            config: { headers: new AxiosHeaders() },
          }),
        )
      } else post.mockResolvedValueOnce({ data: failure })
      await click(wrapper, '删除')
      expect(error).toHaveBeenCalledWith(message)
      expect(wrapper.findComponent(ElDrawer).props('modelValue')).toBe(true)
      const retry = wrapper.findAll('button').find((button) => button.text() === '删除')!
      expect(retry.attributes('disabled')).toBeUndefined()
    },
  )

  it('prevents duplicate deletion and editing while cleanup is pending', async () => {
    allowDeletion()
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    let complete!: (response: MockResult) => void
    post.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          complete = resolve
        }),
    )
    await click(wrapper, '删除')
    const deleteButton = wrapper.findAll('button').find((button) => button.text() === '删除')!
    expect(deleteButton.attributes('disabled')).toBeDefined()
    expect(
      wrapper
        .findAll('button')
        .find((button) => button.text() === '编辑为新版本')!
        .attributes('disabled'),
    ).toBeDefined()
    await deleteButton.trigger('click')
    expect(post).toHaveBeenCalledOnce()
    complete(result({}))
    await flushPromises()
  })

  it('translates deletion confirmation and retains the knowledge title', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    const wrapper = page()
    await flushPromises()
    setLocale('en')
    await flushPromises()
    await click(wrapper, 'Remove')
    expect(confirm).toHaveBeenCalledWith(
      expect.stringContaining('all versions'),
      'Delete knowledge: 退款规则',
      expect.objectContaining({ confirmButtonText: 'Delete knowledge' }),
    )
  })

  it('uses the mine filter without supplying an owner ID', async () => {
    const wrapper = page()
    await flushPromises()
    const checkbox = wrapper.findAll('.el-checkbox').find((node) => node.text() === '我上传的')!
    await checkbox.get('input').setValue(true)
    await click(wrapper, '搜索')
    const calls = get.mock.calls.filter((call) => call[0].endsWith('/documents'))
    const params = calls[calls.length - 1]![1]!.params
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

  it('creates manual knowledge without requiring a source', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '新增知识')
    await wrapper.get('input[maxlength="200"]').setValue('售后申请说明')
    await wrapper.get('textarea').setValue('已支付且未发货的本人订单可以申请退款。')
    post.mockResolvedValue(result({ version: version({ fileType: 'TEXT' }), reused: false }))
    await click(wrapper, '保存草稿并解析')
    expect(post).toHaveBeenCalledWith(
      '/admin/ai/knowledge/documents',
      expect.objectContaining({
        title: '售后申请说明',
        text: '已支付且未发货的本人订单可以申请退款。',
        source: '手工文本',
      }),
      expect.any(Object),
    )
  })

  it.each([
    ['PDF', 'application/pdf', 'file-pdf'],
    ['TXT', 'text/plain', 'file-text'],
  ])('imports a local %s without requiring a source', async (extension, type, icon) => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '导入文档')
    const file = new File(['document contents'], `商城规则.${extension}`, { type })
    await chooseFile(wrapper, file)
    expect(wrapper.get('.selected-file').text()).toContain(file.name)
    expect(wrapper.find(`.selected-file [data-icon="${icon}"]`).exists()).toBe(true)
    expect(wrapper.findAll('button').some((button) => button.text() === '选择文件')).toBe(false)

    await click(wrapper, '移除')
    expect(wrapper.find('.selected-file').exists()).toBe(false)
    expect(wrapper.findAll('button').some((button) => button.text() === '选择文件')).toBe(true)
    await click(wrapper, '保存草稿并解析')
    expect(post).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请填写标题并选择本地文件')

    await chooseFile(wrapper, file)
    post.mockResolvedValue(result({ version: version(), reused: false }))
    await click(wrapper, '保存草稿并解析')
    const [url, body] = post.mock.calls[0]!
    const upload = body as FormData
    expect(url).toBe('/admin/ai/knowledge/import')
    expect(upload).toBeInstanceOf(FormData)
    expect(upload.get('file')).toBe(file)
    expect(upload.get('title')).toBe('商城规则')
    expect(upload.get('source')).toBe('本地文件')
  })

  it('preserves the existing source when importing a replacement file', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    await click(wrapper, '导入新版本')
    const file = new File(['updated rules'], 'rules.pdf', { type: 'application/pdf' })
    await chooseFile(wrapper, file)
    post.mockResolvedValue(result({ version: version({ version: 2 }), reused: false }))
    await click(wrapper, '保存草稿并解析')
    const [url, body] = post.mock.calls[0]!
    const upload = body as FormData
    expect(url).toBe('/admin/ai/knowledge/import')
    expect(upload.get('documentId')).toBe('7')
    expect(upload.get('source')).toBe('商城售后')
    expect(upload.get('file')).toBe(file)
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

  it('previews a selected PDF without uploading and releases its URL on close', async () => {
    const createObjectURL = vi.fn(() => 'blob:local-pdf')
    const revokeObjectURL = vi.fn()
    vi.stubGlobal('URL', { createObjectURL, revokeObjectURL })
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '导入文档')
    const file = new File(['%PDF-1.4'], '准备导入的规则.pdf', { type: 'application/pdf' })
    await chooseFile(wrapper, file)
    await wrapper.get('.selected-file .pdf-file-link').trigger('click')
    await flushPromises()
    expect(createObjectURL).toHaveBeenCalledWith(file)
    expect(wrapper.get('.document-pdf-preview').attributes('src')).toBe('blob:local-pdf')
    expect(post).not.toHaveBeenCalled()
    expect(get).toHaveBeenCalledTimes(1)
    const dialog = wrapper
      .findAllComponents(ElDialog)
      .find((component) => component.classes().includes('knowledge-pdf-dialog'))!
    dialog.vm.$emit('update:modelValue', false)
    await flushPromises()
    dialog.vm.$emit('closed')
    await flushPromises()
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:local-pdf')
    expect(wrapper.find('.document-pdf-preview').exists()).toBe(false)
    expect(wrapper.get('.selected-file').text()).toContain(file.name)
    await wrapper.get('.selected-file .file-kind-icon').trigger('click')
    await flushPromises()
    expect(wrapper.get('.document-pdf-preview').attributes('src')).toBe('blob:local-pdf')
    expect(createObjectURL).toHaveBeenCalledTimes(2)
    expect(post).not.toHaveBeenCalled()
  })

  it('loads an uploaded PDF directly when its filename is clicked', async () => {
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:uploaded-pdf'),
      revokeObjectURL: vi.fn(),
    })
    const pdf = version({ fileType: 'PDF', fileName: '已上传规则.pdf', pageCount: 1 })
    get.mockImplementation(async (url) => {
      if (url.endsWith('/documents')) return result({ documents: [pdf], pagination })
      if (url.endsWith('/chunks'))
        return result({ chunks: [], pagination: { ...pagination, total: 0 } })
      if (url.endsWith('/file'))
        return { data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) }
      return result(details(pdf))
    })
    const wrapper = page()
    await flushPromises()
    await wrapper.get('.pdf-file-link').trigger('click')
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/ai/knowledge/documents/7/versions/1/file', {
      responseType: 'blob',
      signal: expect.any(AbortSignal),
    })
    expect(wrapper.get('.document-pdf-preview').attributes('src')).toBe('blob:uploaded-pdf')
    expect(wrapper.getComponent(ElDrawer).props('modelValue')).toBe(false)
    expect(get.mock.calls.map((call) => call[0])).toEqual([
      '/admin/ai/knowledge/documents',
      '/admin/ai/knowledge/documents/7/versions/1/file',
    ])
  })

  it('also previews a PDF from version metadata while retaining the open version', async () => {
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:version-pdf'),
      revokeObjectURL: vi.fn(),
    })
    const pdf = version({ fileType: 'PDF', fileName: '版本原文件.pdf' })
    get.mockImplementation(async (url) => {
      if (url.endsWith('/documents')) return result({ documents: [pdf], pagination })
      if (url.endsWith('/chunks')) return result({ chunks: [], pagination })
      if (url.endsWith('/file'))
        return { data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) }
      return result(details(pdf))
    })
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    await click(wrapper, '显示版本信息')
    await wrapper.get('.version-information .pdf-file-link').trigger('click')
    await flushPromises()
    expect(wrapper.get('.document-pdf-preview').attributes('src')).toBe('blob:version-pdf')
    expect(wrapper.getComponent(ElDrawer).props('modelValue')).toBe(true)
    expect(wrapper.get('.detail-heading').text()).toContain(pdf.title)
  })

  it('opens the matching version and page from a chunk when the region service is offline', async () => {
    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:chunk-original'),
      revokeObjectURL: vi.fn(),
    })
    const pdf = version({ version: 2, fileType: 'PDF', fileName: '规则第二版.pdf', pageCount: 2 })
    get.mockImplementation(async (url) => {
      if (url.endsWith('/documents')) return result({ documents: [pdf], pagination })
      if (url.endsWith('/chunks'))
        return result({
          chunks: [
            {
              id: 'doc-7-v2-c42',
              documentId: 7,
              version: 2,
              chunkIndex: 42,
              text: '退款须审核',
              pageStart: 2,
              pageEnd: 2,
              charStart: 0,
              charEnd: 6,
              metadataJson: JSON.stringify({ regions: [{ page: 2, bbox: [0.1, 0.2, 0.8, 0.6] }] }),
            },
          ],
          pagination,
        })
      if (url.endsWith('/regions'))
        return result({ metadata: { regions: [{ page: 2, bbox: [0.1, 0.2, 0.8, 0.6] }] } })
      if (url.endsWith('/region')) throw new Error('Python is offline')
      if (url.endsWith('/file'))
        return { data: new Blob(['%PDF-1.4'], { type: 'application/pdf' }) }
      return result(details(pdf))
    })
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    await selectPreview(wrapper, '切片预览')
    await click(wrapper, '查看原文区域')
    expect(get).toHaveBeenCalledWith(
      '/admin/ai/knowledge/documents/7/versions/2/chunks/42/regions',
      expect.any(Object),
    )
    expect(get).toHaveBeenLastCalledWith(
      '/admin/ai/knowledge/documents/7/versions/2/file',
      expect.objectContaining({ responseType: 'blob' }),
    )
    expect(wrapper.get('.region-pdf').attributes('src')).toBe(
      'blob:chunk-original#page=2&zoom=page-width',
    )
  })

  it('opens version information from the preview toolbar in a dialog and resets it when reopening details', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    expect(wrapper.find('.version-information').exists()).toBe(false)
    expect(wrapper.get('.version-information-toggle').attributes('aria-expanded')).toBe('false')
    expect(wrapper.find('.detail-secondary-actions .version-information-toggle').exists()).toBe(
      false,
    )
    expect(
      wrapper
        .get('.detail-preview-toolbar .version-information-toggle')
        .attributes('aria-haspopup'),
    ).toBe('dialog')
    await click(wrapper, '显示版本信息')
    expect(
      wrapper.find('.knowledge-version-information-dialog .version-information').exists(),
    ).toBe(true)
    expect(wrapper.get('.version-information').text()).toContain('商城售后')
    expect(wrapper.findAll('.version-information .version-field')).toHaveLength(8)
    expect(wrapper.get('.version-information-toggle').attributes('aria-expanded')).toBe('true')
    await click(wrapper, '关闭')
    expect(wrapper.find('.version-information').exists()).toBe(false)
    await click(wrapper, '显示版本信息')
    wrapper.getComponent(ElDrawer).vm.$emit('update:modelValue', false)
    await flushPromises()
    await click(wrapper, '查看详情')
    expect(wrapper.find('.version-information').exists()).toBe(false)
  })

  it('switches the right-hand preview dropdown between original, chunks and version history', async () => {
    const wrapper = page()
    await flushPromises()
    await click(wrapper, '查看详情')
    expect(wrapper.get('.detail-preview-menu-button').text()).toBe('原文预览')
    expect(wrapper.get('.original-preview').isVisible()).toBe(true)
    expect(wrapper.get('.chunks-preview').isVisible()).toBe(false)
    expect(wrapper.find('[role="tablist"]').exists()).toBe(false)
    await selectPreview(wrapper, '切片预览')
    expect(wrapper.get('.detail-preview-menu-button').text()).toBe('切片预览')
    expect(wrapper.get('.chunks-preview').isVisible()).toBe(true)
    expect(wrapper.get('.original-preview').isVisible()).toBe(false)
    expect(wrapper.get('.chunks-preview').text()).toContain('退款须审核')
    await selectPreview(wrapper, '版本记录')
    expect(wrapper.get('.versions-preview').isVisible()).toBe(true)
    expect(wrapper.get('.chunks-preview').isVisible()).toBe(false)
    await selectPreview(wrapper, '原文预览')
    expect(wrapper.get('.original-preview').isVisible()).toBe(true)
    expect(wrapper.get('.original-preview').text()).toContain('须管理员审核')
    setLocale('en')
    await flushPromises()
    expect(wrapper.get('.detail-preview-menu-button').text()).toBe('Source preview')
    expect(wrapper.get('.version-information-toggle').text()).toBe('Show version information')
  })
})
