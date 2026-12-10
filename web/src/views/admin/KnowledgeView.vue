<template>
  <div class="knowledge-page">
    <div class="page-heading">
      <div>
        <h2>{{ t('知识库管理') }}</h2>
        <p class="subtitle">{{ t('维护客服使用的商城规则，核对原文与切片后发布') }}</p>
      </div>
      <div class="heading-actions">
        <ElButton @click="openEditor('file')"
          ><AppIcon name="upload-simple" aria-hidden="true" />{{ t('导入文档') }}</ElButton
        >
        <ElButton type="primary" @click="openEditor('text')"
          ><AppIcon name="plus" aria-hidden="true" />{{ t('新增知识') }}</ElButton
        >
      </div>
    </div>
    <ElCard shadow="never">
      <div class="filters">
        <ElInput
          v-model="filters.keyword"
          :placeholder="t('搜索标题或文件名')"
          clearable
          @keyup.enter="search"
        />
        <ElSelect v-model="filters.type" :placeholder="t('全部类型')" clearable>
          <ElOption
            v-for="key in ['TEXT', 'TXT', 'PDF']"
            :key="key"
            :value="key"
            :label="label(key)"
          />
        </ElSelect>
        <ElSelect v-model="filters.status" :placeholder="t('全部发布状态')" clearable>
          <ElOption
            v-for="key in ['DRAFT', 'PUBLISHED', 'DISABLED']"
            :key="key"
            :value="key"
            :label="label(key)"
          />
        </ElSelect>
        <ElSelect v-model="filters.parseStatus" :placeholder="t('全部解析状态')" clearable>
          <ElOption
            v-for="key in ['PENDING', 'PROCESSING', 'READY', 'FAILED']"
            :key="key"
            :value="key"
            :label="label(key)"
          />
        </ElSelect>
        <ElSelect v-model="filters.indexStatus" :placeholder="t('全部索引状态')" clearable>
          <ElOption
            v-for="key in ['NOT_INDEXED', 'PROCESSING', 'READY', 'FAILED']"
            :key="key"
            :value="key"
            :label="label(key)"
          />
        </ElSelect>
        <ElCheckbox v-model="filters.mine">{{ t('我上传的') }}</ElCheckbox>
        <ElButton type="primary" @click="search">{{ t('搜索') }}</ElButton>
        <ElButton :loading="loading" @click="loadList">{{ t('刷新') }}</ElButton>
      </div>
      <ElAlert v-if="listError" :title="t(listError)" type="error" :closable="false" show-icon />
      <ElTable v-loading="loading" :data="rows" :empty-text="t('暂无知识文档')">
        <ElTableColumn :label="t('知识标题')" min-width="220" align="center">
          <template #default="{ row }">
            <div class="document-heading">
              <ElButton
                link
                type="primary"
                class="document-title-link"
                @click="openDetail(row.documentId, row.version)"
                >{{ row.title }}</ElButton
              >
              <ElButton
                v-if="row.fileType === 'PDF'"
                link
                type="primary"
                class="file-name pdf-file-link"
                :disabled="working"
                @click="openPdf(row.documentId, row.version, row.fileName)"
                >{{ row.fileName }}</ElButton
              >
              <div v-else class="file-name">{{ row.fileName }}</div>
            </div>
          </template>
        </ElTableColumn>
        <ElTableColumn :label="t('类型')" width="90" align="center"
          ><template #default="{ row }">{{ label(row.fileType) }}</template></ElTableColumn
        >
        <ElTableColumn :label="t('版本')" width="75" align="center"
          ><template #default="{ row }">v{{ row.version }}</template></ElTableColumn
        >
        <ElTableColumn :label="t('发布状态')" width="100" align="center"
          ><template #default="{ row }"
            ><ElTag :type="tagType(row.status)">{{ label(row.status) }}</ElTag></template
          ></ElTableColumn
        >
        <ElTableColumn :label="t('解析 / 索引')" min-width="150" align="center"
          ><template #default="{ row }">
            <div class="document-processing">
              <ElTag :type="tagType(row.parseStatus)">{{ label(row.parseStatus) }}</ElTag>
              <span>/</span>
              <ElTag :type="tagType(row.indexStatus)">{{ label(row.indexStatus) }}</ElTag>
            </div></template
          ></ElTableColumn
        >
        <ElTableColumn :label="t('切片数量')" width="90" prop="chunkCount" align="center" />
        <ElTableColumn :label="t('上传人')" min-width="130" align="center"
          ><template #default="{ row }">{{ row.createdByUsername || '—' }}</template></ElTableColumn
        >
        <ElTableColumn :label="t('上传时间')" width="165" align="center"
          ><template #default="{ row }">{{
            formatDateTime(row.createdAt)
          }}</template></ElTableColumn
        >
        <ElTableColumn :label="t('操作')" width="185" fixed="right" align="center"
          ><template #default="{ row }"
            ><ElButton
              link
              type="primary"
              :disabled="working || saving"
              @click="openDetail(row.documentId, row.version)"
              >{{ t('查看详情') }}</ElButton
            >
            <ElButton
              link
              type="danger"
              :loading="deletingId === row.documentId"
              :disabled="working || saving"
              @click="deleteDocument(row as KnowledgeVersion)"
              >{{ t('删除') }}</ElButton
            ></template
          ></ElTableColumn
        >
      </ElTable>
      <ElPagination
        v-model:current-page="pagination.currentPage"
        v-model:page-size="pagination.pageSize"
        :total="pagination.total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        class="pagination"
      />
    </ElCard>

    <ElDrawer
      v-model="detailVisible"
      class="knowledge-version-drawer"
      :title="t('知识版本详情')"
      size="min(860px, 100%)"
      :close-on-click-modal="!working"
      :close-on-press-escape="!working"
      :show-close="!working"
      @closed="clearDetail"
    >
      <template #header="{ titleId, titleClass }">
        <AdminFormLabel
          :id="titleId"
          :class="titleClass"
          icon="book-open"
          :label="t('知识版本详情')"
        />
      </template>
      <div v-loading="detailLoading" class="knowledge-version-detail">
        <ElAlert
          v-if="detailError"
          :title="t(detailError)"
          type="error"
          :closable="false"
          show-icon
        />
        <template v-if="detail">
          <div class="detail-heading">
            <h3>{{ detail.version.title }}</h3>
            <ElSelect
              v-model="selectedVersion"
              :aria-label="t('版本')"
              :disabled="working"
              @change="loadDetail"
            >
              <ElOption
                v-for="v in detail.versions"
                :key="v.version"
                :value="v.version"
                :label="`v${v.version} · ${label(v.status)}`"
              />
            </ElSelect>
          </div>
          <div class="detail-preview-toolbar">
            <ElButton
              class="version-information-toggle"
              aria-haspopup="dialog"
              :aria-expanded="versionInformationVisible"
              aria-controls="knowledge-version-information"
              :disabled="working"
              @click="versionInformationVisible = true"
            >
              <AdminFormLabel icon="info" :label="t('显示版本信息')" />
            </ElButton>
            <ElDropdown class="detail-preview-menu" trigger="click" @command="selectPreview">
              <ElButton class="detail-preview-menu-button" :aria-label="t('切换预览页面')">
                {{ t(previewLabels[detailTab]) }}
                <AppIcon name="caret-down" aria-hidden="true" />
              </ElButton>
              <template #dropdown>
                <ElDropdownMenu>
                  <ElDropdownItem
                    v-for="(previewLabel, value) in previewLabels"
                    :key="value"
                    :command="value"
                    :disabled="detailTab === value"
                    >{{ t(previewLabel) }}</ElDropdownItem
                  >
                </ElDropdownMenu>
              </template>
            </ElDropdown>
          </div>
          <div class="detail-preview-panel">
            <div v-show="detailTab === 'original'" class="detail-preview-content original-preview">
              <template v-if="detail.version.fileType === 'PDF'">
                <ElButton
                  :loading="fileLoading"
                  :aria-expanded="Boolean(pdfUrl)"
                  @click="togglePdf"
                  >{{ t(pdfUrl ? '关闭 PDF 原文件' : '加载 PDF 原文件') }}</ElButton
                >
                <ElAlert
                  v-if="fileError"
                  :title="t(fileError)"
                  type="error"
                  :closable="false"
                  class="notice"
                />
                <iframe
                  v-if="pdfUrl"
                  :src="`${pdfUrl}#page=${pdfPage}`"
                  :title="t('PDF 原文预览')"
                  class="pdf-preview"
                ></iframe>
                <div v-if="analysis" class="layout-analysis">
                  <h3>{{ t('结构化解析结果') }}</h3>
                  <ElAlert
                    v-if="analysis.warnings.length"
                    type="warning"
                    :closable="false"
                    :title="
                      t('有 {count} 项解析提示，请核对后发布', { count: analysis.warnings.length })
                    "
                    class="notice"
                  />
                  <details v-if="analysis.warnings.length">
                    <summary>{{ t('解析提示') }}</summary>
                    <p v-for="warning in analysis.warnings" :key="warning">{{ warning }}</p>
                  </details>
                  <details v-if="analysis.removedNoise.length">
                    <summary>{{ t('页眉页脚与水印清理记录') }}</summary>
                    <p v-for="(noise, index) in analysis.removedNoise" :key="index">
                      {{ t('原文第 {page} 页', { page: noise.region.page }) }} · {{ noise.text }}
                    </p>
                  </details>
                  <details
                    v-for="block in [
                      ...(analysis.tableGroups ||
                        analysis.blocks.filter((b) => b.type === 'table')),
                      ...analysis.blocks.filter((b) => b.type !== 'text' && b.type !== 'table'),
                    ]"
                    :key="block.id"
                  >
                    <summary>
                      {{ block.title || t('图表与图片') }} ·
                      {{ t('原文第 {page} 页', { page: block.regions[0]?.page }) }}
                    </summary>
                    <div v-if="block.headers && block.rows" class="structured-table">
                      <table>
                        <thead>
                          <tr>
                            <th v-for="(header, index) in block.headers" :key="index">
                              {{ header }}
                            </th>
                            <th v-if="block.rowSources">{{ t('原文页码') }}</th>
                          </tr>
                        </thead>
                        <tbody>
                          <tr v-for="(row, index) in block.rows" :key="index">
                            <td v-for="(cell, column) in row" :key="column">{{ cell ?? '—' }}</td>
                            <td v-if="block.rowSources">{{ block.rowSources[index] }}</td>
                          </tr>
                        </tbody>
                      </table>
                    </div>
                    <pre v-if="block.ocrText">{{ block.ocrText }}</pre>
                    <p v-if="block.understanding">{{ block.understanding.description }}</p>
                    <ul v-if="block.understanding?.facts?.length">
                      <li v-for="(fact, index) in block.understanding.facts" :key="index">
                        {{ fact.label }}：{{ fact.value }} {{ fact.unit }}
                        <span v-if="fact.evidence !== 'visible_label'">
                          · {{ t('待核对，未用于检索') }}</span
                        >
                      </li>
                    </ul>
                    <p v-if="block.understanding?.nodes?.length">
                      {{ t('流程节点') }}：{{ block.understanding.nodes.join('、') }}
                    </p>
                    <ul v-if="block.understanding?.edges?.length">
                      <li v-for="(edge, index) in block.understanding.edges" :key="index">
                        {{ edge.from }} → {{ edge.to
                        }}<template v-if="edge.condition"> · {{ edge.condition }}</template>
                      </li>
                    </ul>
                    <p v-for="warning in block.warnings || []" :key="warning">{{ warning }}</p>
                  </details>
                </div>
              </template>
              <pre v-else class="original-text">{{
                detail.version.originalText || t('暂无解析文本')
              }}</pre>
            </div>
            <div v-show="detailTab === 'chunks'" class="detail-preview-content chunks-preview">
              <ElAlert
                v-if="chunkError"
                :title="t(chunkError)"
                type="error"
                :closable="false"
                class="notice"
              />
              <div v-loading="chunksLoading">
                <ElEmpty v-if="!chunkRows.length" :description="t('暂无切片，请先完成解析')" />
                <article v-for="chunk in chunkRows" :key="chunk.id" class="chunk-card">
                  <div class="chunk-heading">
                    <strong
                      >{{ t('切片 {index}', { index: chunk.chunkIndex }) }} · v{{
                        chunk.version
                      }}</strong
                    >
                    <ElButton
                      v-if="chunk.pageStart"
                      link
                      type="primary"
                      @click="locatePage(chunk.pageStart)"
                      >{{ t('原文第 {page} 页', { page: chunk.pageStart }) }}</ElButton
                    >
                    <span v-else class="file-name">{{
                      t('字符 {start}–{end}', { start: chunk.charStart, end: chunk.charEnd })
                    }}</span>
                  </div>
                  <pre>{{ chunk.text }}</pre>
                  <KnowledgeRegionPreview
                    v-if="chunk.metadataJson && chunk.pageStart"
                    :endpoint="`${base}/documents/${chunk.documentId}/versions/${chunk.version}/chunks/${chunk.chunkIndex}`"
                    :original-file-endpoint="`${base}/documents/${chunk.documentId}/versions/${chunk.version}/file`"
                    :original-page="chunk.pageStart"
                  />
                  <small>{{ chunk.id }}</small>
                </article>
              </div>
              <ElPagination
                v-model:current-page="chunkPagination.currentPage"
                :page-size="chunkPagination.pageSize"
                :total="chunkPagination.total"
                layout="total, prev, pager, next"
              />
            </div>
            <div v-show="detailTab === 'versions'" class="detail-preview-content versions-preview">
              <ElTable :data="detail.versions">
                <ElTableColumn :label="t('版本')" width="80"
                  ><template #default="{ row }"
                    ><ElButton link type="primary" @click="selectVersion(row.version)"
                      >v{{ row.version }}</ElButton
                    ></template
                  ></ElTableColumn
                >
                <ElTableColumn :label="t('知识标题')" prop="title" />
                <ElTableColumn :label="t('发布状态')"
                  ><template #default="{ row }">{{ label(row.status) }}</template></ElTableColumn
                >
                <ElTableColumn :label="t('上传时间')"
                  ><template #default="{ row }">{{
                    formatDateTime(row.createdAt)
                  }}</template></ElTableColumn
                >
              </ElTable>
            </div>
          </div>
          <ElAlert
            v-if="detail.version.errorMessage"
            :title="t(detail.version.errorMessage)"
            type="error"
            :closable="false"
            show-icon
            class="notice"
          />
          <ElDialog
            v-model="versionInformationVisible"
            class="knowledge-version-information-dialog"
            :title="t('版本信息')"
            width="min(640px, calc(100vw - 32px))"
            append-to-body
            destroy-on-close
          >
            <template #header="{ titleId, titleClass }">
              <AdminFormLabel
                :id="titleId"
                :class="titleClass"
                icon="info"
                :label="t('版本信息')"
              />
            </template>
            <section id="knowledge-version-information" class="version-information">
              <dl class="version-descriptions">
                <div class="version-field">
                  <dt>{{ t('来源') }}</dt>
                  <dd>{{ detail.version.source || '—' }}</dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('原文件') }}</dt>
                  <dd>
                    <ElButton
                      v-if="detail.version.fileType === 'PDF'"
                      link
                      type="primary"
                      class="pdf-file-link"
                      @click="
                        openPdf(
                          detail.version.documentId,
                          detail.version.version,
                          detail.version.fileName,
                        )
                      "
                      >{{ detail.version.fileName }}</ElButton
                    >
                    <span v-else>{{ detail.version.fileName || '—' }}</span>
                  </dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('发布状态') }}</dt>
                  <dd>
                    <ElTag :type="tagType(detail.version.status)">{{
                      label(detail.version.status)
                    }}</ElTag>
                  </dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('当前生效版本') }}</dt>
                  <dd>
                    {{ detail.activeVersion ? `v${detail.activeVersion}` : t('暂无生效版本') }}
                  </dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('解析 / 索引') }}</dt>
                  <dd>
                    {{ label(detail.version.parseStatus) }} /
                    {{ label(detail.version.indexStatus) }}
                  </dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('切片数量') }}</dt>
                  <dd>{{ detail.version.chunkCount }}</dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('生效时间') }}</dt>
                  <dd>
                    {{
                      detail.version.effectiveAt ? formatDateTime(detail.version.effectiveAt) : '—'
                    }}
                  </dd>
                </div>
                <div class="version-field">
                  <dt>{{ t('页数 / 大小') }}</dt>
                  <dd>
                    {{ detail.version.pageCount ?? '—' }} /
                    {{ (detail.version.fileSize / 1024).toFixed(1) }} KB
                  </dd>
                </div>
              </dl>
            </section>
            <template #footer>
              <ElButton @click="versionInformationVisible = false">{{ t('关闭') }}</ElButton>
            </template>
          </ElDialog>
          <section
            v-if="detail.version.status === 'DRAFT' && detail.version.parseStatus === 'READY'"
            class="publish-panel"
          >
            <h4><AdminFormLabel icon="calendar-check" :label="t('发布设置')" /></h4>
            <ElForm label-position="top" @submit.prevent>
              <div class="publish-fields">
                <ElFormItem :label="t('生效时间')">
                  <ElDatePicker
                    v-model="effectiveAt"
                    type="datetime"
                    value-format="YYYY-MM-DDTHH:mm:ss"
                    :placeholder="t('选择生效时间')"
                    :disabled="working"
                  />
                </ElFormItem>
                <ElCheckbox v-model="reviewed" :disabled="working" class="publish-confirmation">{{
                  t('已核对原文、切片和生效时间')
                }}</ElCheckbox>
              </div>
              <p>{{ t('发布成功并到达生效时间后可供检索；发布失败会保留旧版本') }}</p>
            </ElForm>
          </section>
        </template>
      </div>
      <template #footer>
        <div v-if="detail" class="detail-actions">
          <div class="detail-secondary-actions">
            <ElButton
              class="detail-edit-button"
              :disabled="working"
              @click="openEditor('text', detail.version)"
            >
              <AdminFormLabel icon="pencil-simple-line" :label="t('编辑为新版本')" />
            </ElButton>
            <ElButton
              class="detail-import-button"
              :disabled="working"
              @click="openEditor('file', detail.version)"
            >
              <AdminFormLabel icon="file-arrow-up" :label="t('导入新版本')" />
            </ElButton>
            <ElButton
              v-if="detail.version.status === 'DRAFT' && detail.version.parseStatus !== 'READY'"
              :loading="working"
              @click="retryParse"
              ><AdminFormLabel icon="arrow-clockwise" :label="t('重新解析')"
            /></ElButton>
            <ElButton
              class="detail-download-button"
              :loading="fileLoading"
              :disabled="working"
              @click="downloadFile"
            >
              <AdminFormLabel icon="download-simple" :label="t('下载原文件')" />
            </ElButton>
          </div>
          <div class="detail-primary-actions">
            <ElButton
              type="danger"
              plain
              :loading="deletingId === detail.version.documentId"
              :disabled="working || saving"
              @click="deleteDocument(detail.version)"
              ><AdminFormLabel icon="trash" :label="t('删除')"
            /></ElButton>
            <ElButton
              v-if="detail.document.publishedVersion"
              type="danger"
              plain
              :disabled="working"
              @click="disableDocument"
              ><AdminFormLabel icon="prohibit" :label="t('停用知识')"
            /></ElButton>
            <ElButton
              v-if="detail.version.status === 'DRAFT' && detail.version.parseStatus === 'READY'"
              type="primary"
              :loading="working"
              :disabled="!reviewed || !effectiveAt"
              @click="publishVersion"
              ><AdminFormLabel
                :icon="detail.version.indexStatus === 'FAILED' ? 'arrow-clockwise' : 'check-circle'"
                :label="t(detail.version.indexStatus === 'FAILED' ? '重试发布' : '确认发布')"
            /></ElButton>
          </div>
        </div>
      </template>
    </ElDrawer>

    <ElDialog
      v-model="editorVisible"
      class="admin-form-dialog knowledge-editor-dialog"
      :title="t(form.documentId ? '新增知识版本' : mode === 'file' ? '导入文档' : '新增知识')"
      width="min(640px, 95vw)"
      top="1rem"
      :close-on-click-modal="!saving"
      :show-close="!saving"
      :close-on-press-escape="!saving"
    >
      <template #header="{ titleId, titleClass }">
        <AdminFormLabel
          :id="titleId"
          :class="titleClass"
          :icon="mode === 'file' ? 'file-arrow-up' : 'book-open'"
          :label="t(form.documentId ? '新增知识版本' : mode === 'file' ? '导入文档' : '新增知识')"
        />
      </template>
      <ElAlert
        v-if="form.documentId"
        :title="t('保存将创建新版本，保留历史内容与原文件；文本编辑后的版本不沿用 PDF 页码')"
        type="info"
        :closable="false"
        class="notice"
      />
      <ElForm label-position="top" class="knowledge-editor-form" @submit.prevent="saveDraft">
        <ElFormItem :label="t('知识标题')" required>
          <template #label><AdminFormLabel icon="text-t" :label="t('知识标题')" /></template>
          <ElInput
            v-model="form.title"
            :maxlength="titleMaxLength"
            show-word-limit
            :disabled="saving"
            class="form-text-input"
            :class="{ 'form-title-input': mode === 'file' }"
          />
        </ElFormItem>
        <ElFormItem v-if="mode === 'text'" :label="t('知识内容')" required>
          <template #label><AdminFormLabel icon="file-text" :label="t('知识内容')" /></template>
          <ElInput
            v-model="form.text"
            type="textarea"
            :rows="12"
            maxlength="500000"
            show-word-limit
            :disabled="saving"
            class="form-content-input"
          />
        </ElFormItem>
        <ElFormItem v-else :label="t('本地文件')" required>
          <template #label><AdminFormLabel icon="upload-simple" :label="t('本地文件')" /></template>
          <div class="form-file-upload">
            <input
              ref="fileInput"
              type="file"
              accept=".txt,.pdf"
              :disabled="saving"
              hidden
              @change="chooseFile"
            />
            <ElButton v-if="!selectedFile" :disabled="saving" @click="fileInput?.click()">
              <AdminFormLabel icon="folder-open" :label="t('选择文件')" />
            </ElButton>
            <div v-else class="selected-file" aria-live="polite">
              <component
                :is="selectedFileType === 'PDF' ? 'button' : 'div'"
                :type="selectedFileType === 'PDF' ? 'button' : undefined"
                class="selected-file-main"
                :class="{ 'pdf-file-link': selectedFileType === 'PDF' }"
                @click="previewSelectedPdf"
              >
                <span class="file-kind-icon" :class="{ 'is-pdf': selectedFileType === 'PDF' }">
                  <AppIcon
                    :name="
                      selectedFileType === 'PDF'
                        ? 'file-pdf'
                        : selectedFileType === 'TXT'
                          ? 'file-text'
                          : 'file'
                    "
                    weight="duotone"
                    aria-hidden="true"
                  />
                </span>
                <span class="selected-file-info">
                  <span class="selected-file-name" :title="selectedFile.name">{{
                    selectedFile.name
                  }}</span>
                  <span class="selected-file-meta">
                    {{ selectedFileType || t('文件') }} · {{ selectedFileSize }}
                  </span>
                </span>
              </component>
              <ElButton
                size="small"
                :disabled="saving"
                :aria-label="t('移除文件')"
                @click="removeFile"
              >
                {{ t('移除') }}
              </ElButton>
            </div>
            <p class="file-name">
              {{ t('TXT 需为 UTF-8，最大 5 MB；PDF 最大 10 MB，支持文字提取及扫描页 OCR') }}
            </p>
          </div>
        </ElFormItem>
        <div class="knowledge-chunk-row">
          <ElFormItem :label="t('切片长度')">
            <template #label><AdminFormLabel icon="scissors" :label="t('切片长度')" /></template>
            <ElInputNumber
              v-model="form.chunkSize"
              :step="50"
              :min="200"
              :max="2000"
              :disabled="saving"
              class="form-number-input"
            />
          </ElFormItem>
          <ElFormItem :label="t('重叠长度')">
            <template #label><AdminFormLabel icon="stack" :label="t('重叠长度')" /></template>
            <ElInputNumber
              v-model="form.chunkOverlap"
              :step="20"
              :min="0"
              :max="Math.min(500, form.chunkSize - 1)"
              :disabled="saving"
              class="form-number-input"
            />
          </ElFormItem>
        </div>
      </ElForm>
      <ElAlert v-if="saveError" :title="t(saveError)" type="error" :closable="false" show-icon />
      <template #footer>
        <ElButton v-if="mode === 'text'" :disabled="saving" @click="editorVisible = false">
          <AdminFormLabel icon="x" :label="t('取消')" />
        </ElButton>
        <ElButton type="primary" :loading="saving" @click="saveDraft">
          <AdminFormLabel icon="check" :label="t(saving ? '正在保存并解析…' : '保存草稿并解析')" />
        </ElButton>
      </template>
    </ElDialog>
    <PdfPreviewDialog
      v-model="pdfPreviewVisible"
      :file-name="pdfPreviewName"
      :file="pdfPreviewFile"
      :endpoint="pdfPreviewEndpoint"
    />
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import KnowledgeRegionPreview from '@/components/KnowledgeRegionPreview.vue'
import PdfPreviewDialog from '@/components/PdfPreviewDialog.vue'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElCheckbox,
  ElDatePicker,
  ElDialog,
  ElDrawer,
  ElDropdown,
  ElDropdownItem,
  ElDropdownMenu,
  ElEmpty,
  ElForm,
  ElFormItem,
  ElInput,
  ElInputNumber,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
} from 'element-plus'
import { t } from '@/i18n'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import { formatDateTime } from '@/utils/format'
import type { ApiResult, Pagination } from '@/types/api'
import {
  knowledgeLabels,
  type KnowledgeChunk,
  type KnowledgeDetail,
  type KnowledgeList,
  type KnowledgeVersion,
  type KnowledgeAnalysis,
} from '@/types/knowledge'

const label = (key: string) => t(knowledgeLabels[key] ?? key)
const tagType = (key: string) =>
  key === 'FAILED' || key === 'DISABLED'
    ? 'danger'
    : key === 'READY' || key === 'PUBLISHED'
      ? 'success'
      : 'info'
const base = '/admin/ai/knowledge'
const rows = ref<KnowledgeVersion[]>([])
const loading = ref(false)
const listError = ref('')
const filters = reactive({
  keyword: '',
  type: '',
  status: '',
  parseStatus: '',
  indexStatus: '',
  mine: false,
})
const pagination = reactive<Pagination>({ total: 0, currentPage: 1, pageCount: 1, pageSize: 10 })
let listSequence = 0
const loadList = async () => {
  const sequence = ++listSequence
  loading.value = true
  try {
    const { data } = await request.get<ApiResult<KnowledgeList>>(`${base}/documents`, {
      params: { ...filters, page: pagination.currentPage, pageSize: pagination.pageSize },
    })
    if (sequence !== listSequence) return
    if (!data.status) {
      listError.value = data.payload.message || '加载知识文档失败'
      return
    }
    rows.value = data.payload.documents
    Object.assign(pagination, data.payload.pagination)
    listError.value = ''
  } catch (error) {
    if (sequence === listSequence)
      listError.value = apiErrorMessage(error, '加载知识文档失败，请重试')
  } finally {
    if (sequence === listSequence) loading.value = false
  }
}
const search = () => {
  pagination.currentPage = 1
  void loadList()
}
watch(() => [pagination.currentPage, pagination.pageSize], loadList, { immediate: true })

const detailVisible = ref(false)
const detail = ref<KnowledgeDetail>()
const analysis = computed<KnowledgeAnalysis | null>(() => {
  const value = detail.value?.version.analysisJson
  if (!value) return null
  try {
    const parsed = JSON.parse(value) as KnowledgeAnalysis
    return Array.isArray(parsed.blocks) &&
      Array.isArray(parsed.warnings) &&
      Array.isArray(parsed.removedNoise)
      ? parsed
      : null
  } catch {
    return null
  }
})
const detailLoading = ref(false)
const detailError = ref('')
const selectedId = ref(0)
const selectedVersion = ref(1)
const previewLabels = { original: '原文预览', chunks: '切片预览', versions: '版本记录' } as const
const detailTab = ref<keyof typeof previewLabels>('original')
const versionInformationVisible = ref(false)
const selectPreview = (value: keyof typeof previewLabels) => {
  detailTab.value = value
}
const working = ref(false)
const deletingId = ref<number>()
const effectiveAt = ref('')
const reviewed = ref(false)
const versionUrl = computed(
  () => `${base}/documents/${selectedId.value}/versions/${selectedVersion.value}`,
)
const chunkRows = ref<KnowledgeChunk[]>([])
const chunksLoading = ref(false)
const chunkError = ref('')
const chunkPagination = reactive<Pagination>({
  total: 0,
  currentPage: 1,
  pageCount: 1,
  pageSize: 10,
})
let detailSequence = 0
let chunkSequence = 0
let fileSequence = 0
const pdfUrl = ref('')
const pdfPage = ref(1)
const fileLoading = ref(false)
const fileError = ref('')
const revokePdf = () => {
  if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value)
  pdfUrl.value = ''
}
const clearDetail = () => {
  ++detailSequence
  ++chunkSequence
  ++fileSequence
  revokePdf()
  detail.value = undefined
  chunkRows.value = []
  fileLoading.value = false
  versionInformationVisible.value = false
}
const loadChunks = async () => {
  const sequence = ++chunkSequence
  chunksLoading.value = true
  try {
    const { data } = await request.get<
      ApiResult<{ chunks: KnowledgeChunk[]; pagination: Pagination }>
    >(`${versionUrl.value}/chunks`, { params: { page: chunkPagination.currentPage, pageSize: 10 } })
    if (sequence !== chunkSequence) return
    if (!data.status) {
      chunkError.value = data.payload.message || '加载切片失败'
      return
    }
    chunkRows.value = data.payload.chunks
    Object.assign(chunkPagination, data.payload.pagination)
    chunkError.value = ''
  } catch (error) {
    if (sequence === chunkSequence)
      chunkError.value = apiErrorMessage(error, '加载切片失败，请重试')
  } finally {
    if (sequence === chunkSequence) chunksLoading.value = false
  }
}
watch(
  () => chunkPagination.currentPage,
  () => {
    if (detailVisible.value) void loadChunks()
  },
)
const localNow = () =>
  new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })
    .format(new Date())
    .replace(' ', 'T')
const loadDetail = async () => {
  const sequence = ++detailSequence
  ++chunkSequence
  ++fileSequence
  revokePdf()
  fileLoading.value = false
  fileError.value = ''
  detail.value = undefined
  detailLoading.value = true
  reviewed.value = false
  chunkRows.value = []
  try {
    const { data } = await request.get<ApiResult<KnowledgeDetail>>(versionUrl.value)
    if (sequence !== detailSequence) return
    if (!data.status) {
      detailError.value = data.payload.message || '加载知识详情失败'
      return
    }
    detail.value = data.payload
    detailError.value = ''
    effectiveAt.value = data.payload.version.effectiveAt || localNow()
    chunkPagination.currentPage = 1
    await loadChunks()
  } catch (error) {
    if (sequence === detailSequence)
      detailError.value = apiErrorMessage(error, '加载知识详情失败，请重试')
  } finally {
    if (sequence === detailSequence) detailLoading.value = false
  }
}
const openDetail = async (documentId: number, version: number) => {
  if (working.value) return
  selectedId.value = documentId
  selectedVersion.value = version
  detailTab.value = 'original'
  versionInformationVisible.value = false
  detailVisible.value = true
  await loadDetail()
}
const selectVersion = (version: number) => {
  selectedVersion.value = version
  void loadDetail()
}
const previewFile = async () => {
  const sequence = ++fileSequence
  fileLoading.value = true
  try {
    const { data } = await request.get<Blob>(`${versionUrl.value}/file`, { responseType: 'blob' })
    if (sequence !== fileSequence) return
    revokePdf()
    pdfUrl.value = URL.createObjectURL(new Blob([data], { type: 'application/pdf' }))
    fileError.value = ''
  } catch {
    if (sequence === fileSequence) fileError.value = '加载原文件失败，请重试'
  } finally {
    if (sequence === fileSequence) fileLoading.value = false
  }
}
const togglePdf = () => {
  if (fileLoading.value) return
  if (pdfUrl.value) revokePdf()
  else void previewFile()
}
const downloadFile = async () => {
  if (fileLoading.value || !detail.value) return
  const filename = detail.value.version.fileName
  const sequence = ++fileSequence
  fileLoading.value = true
  try {
    const { data } = await request.get<Blob>(`${versionUrl.value}/file`, {
      params: { download: true },
      responseType: 'blob',
    })
    if (sequence !== fileSequence) return
    const url = URL.createObjectURL(data)
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch {
    ElMessage.error(t('下载原文件失败，请重试'))
  } finally {
    if (sequence === fileSequence) fileLoading.value = false
  }
}
const pdfPreviewVisible = ref(false)
const pdfPreviewName = ref('')
const pdfPreviewFile = ref<File>()
const pdfPreviewEndpoint = ref<string>()
const openPdf = (documentId: number, version: number, fileName: string) => {
  if (working.value) return
  pdfPreviewFile.value = undefined
  pdfPreviewEndpoint.value = `${base}/documents/${documentId}/versions/${version}/file`
  pdfPreviewName.value = fileName
  pdfPreviewVisible.value = true
}
const locatePage = async (page: number) => {
  pdfPage.value = page
  detailTab.value = 'original'
  if (!pdfUrl.value) await previewFile()
}
const runAction = async (action: string, body?: object) => {
  if (working.value) return
  working.value = true
  try {
    const { data } = await request.post<ApiResult<{ version: KnowledgeVersion }>>(
      `${versionUrl.value}/${action}`,
      body,
      { timeout: 110000 },
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '操作失败'))
      return
    }
    if (data.payload.version.errorMessage) ElMessage.error(t(data.payload.version.errorMessage))
    else ElMessage.success(t(action === 'publish' ? '知识版本已发布' : '解析已完成，请核对切片'))
    await loadDetail()
    await loadList()
  } catch (error) {
    ElMessage.error(t(apiErrorMessage(error, '请求未完成，请刷新文档列表确认状态后重试')))
    await loadDetail()
    await loadList()
  } finally {
    working.value = false
  }
}
const retryParse = () => runAction('parse')
const publishVersion = () => {
  if (reviewed.value && effectiveAt.value)
    void runAction('publish', { effectiveAt: effectiveAt.value })
}
const disableDocument = async () => {
  if (working.value) return
  try {
    await ElMessageBox.confirm(
      t('停用后该知识的所有已发布版本都将停止供检索使用，历史原文件和切片会保留。'),
      t('停用知识'),
      { type: 'warning', confirmButtonText: t('确认停用'), cancelButtonText: t('取消') },
    )
  } catch {
    return
  }
  working.value = true
  try {
    const { data } = await request.post<ApiResult>(`${base}/documents/${selectedId.value}/disable`)
    if (data.status) ElMessage.success(t('知识已停用'))
    else ElMessage.error(t(data.payload.message || '操作失败'))
    await loadDetail()
    await loadList()
  } catch (error) {
    ElMessage.error(t(apiErrorMessage(error, '停用失败，请刷新后确认状态')))
  } finally {
    working.value = false
  }
}

const deleteDocument = async (version: KnowledgeVersion) => {
  if (working.value || saving.value) return
  const id = version.documentId
  working.value = true
  deletingId.value = id
  try {
    try {
      await ElMessageBox.confirm(
        t(
          '删除后将永久清除该知识的全部版本、切片和原文件，并停止用于客服回答。历史对话的原文引用将失效，确定删除吗？',
        ),
        t('删除知识：{title}', { title: version.title }),
        {
          type: 'warning',
          confirmButtonType: 'danger',
          confirmButtonText: t('删除知识'),
          cancelButtonText: t('取消'),
        },
      )
    } catch {
      return
    }
    const { data } = await request.post<ApiResult>(`${base}/documents/${id}/delete`, undefined, {
      timeout: 110000,
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '知识删除未完成，请重试删除'))
      await loadList()
      if (detailVisible.value && selectedId.value === id) await loadDetail()
      return
    }
    ElMessage.success(t('知识已删除'))
    if (selectedId.value === id) {
      detailVisible.value = false
      clearDetail()
    }
    if (form.documentId === id) editorVisible.value = false
    if (pdfPreviewEndpoint.value?.startsWith(`${base}/documents/${id}/`)) {
      pdfPreviewVisible.value = false
      pdfPreviewEndpoint.value = undefined
    }
    await loadList()
  } catch (error) {
    ElMessage.error(t(apiErrorMessage(error, '知识删除未完成，请重试删除')))
    await loadList()
    if (detailVisible.value && selectedId.value === id) await loadDetail()
  } finally {
    working.value = false
    deletingId.value = undefined
  }
}

const editorVisible = ref(false)
const mode = ref<'text' | 'file'>('text')
const titleMaxLength = computed(() => (mode.value === 'file' ? 50 : 200))
const saving = ref(false)
const saveError = ref('')
const fileInput = ref<HTMLInputElement>()
const selectedFile = ref<File>()
const selectedFileType = computed(
  () => selectedFile.value?.name.match(/\.(pdf|txt)$/i)?.[1]?.toUpperCase() || '',
)
const selectedFileSize = computed(() => {
  const size = selectedFile.value?.size ?? 0
  return size >= 1024 * 1024
    ? `${(size / (1024 * 1024)).toFixed(1)} MB`
    : `${(size / 1024).toFixed(1)} KB`
})
const previewSelectedPdf = () => {
  if (!selectedFile.value || selectedFileType.value !== 'PDF') return
  pdfPreviewEndpoint.value = undefined
  pdfPreviewFile.value = selectedFile.value
  pdfPreviewName.value = selectedFile.value.name
  pdfPreviewVisible.value = true
}
watch(selectedFile, () => {
  if (pdfPreviewFile.value) pdfPreviewVisible.value = false
})
watch(editorVisible, (visible) => {
  if (!visible && pdfPreviewFile.value) pdfPreviewVisible.value = false
})
const form = reactive({
  documentId: undefined as number | undefined,
  title: '',
  source: '',
  text: '',
  chunkSize: 800,
  chunkOverlap: 120,
})
const openEditor = (kind: 'text' | 'file', version?: KnowledgeVersion) => {
  if (working.value || saving.value) return
  mode.value = kind
  selectedFile.value = undefined
  saveError.value = ''
  Object.assign(form, {
    documentId: version?.documentId,
    title: version?.title || '',
    source: version?.source || '',
    text: version?.originalText || '',
    chunkSize: version?.chunkSize || 800,
    chunkOverlap: version?.chunkOverlap ?? 120,
  })
  if (fileInput.value) fileInput.value.value = ''
  editorVisible.value = true
}
const chooseFile = (event: Event) => {
  selectedFile.value = (event.target as HTMLInputElement).files?.[0]
  saveError.value = ''
  if (!form.title && selectedFile.value)
    form.title = selectedFile.value.name.replace(/\.(txt|pdf)$/i, '').slice(0, titleMaxLength.value)
}
const removeFile = () => {
  selectedFile.value = undefined
  if (fileInput.value) fileInput.value.value = ''
  saveError.value = ''
}
const saveDraft = async () => {
  if (saving.value) return
  if (mode.value === 'file' && form.title.trim().length > titleMaxLength.value) {
    saveError.value = '知识标题不能超过 50 个字'
    return
  }
  if (!form.title.trim() || (mode.value === 'text' ? !form.text.trim() : !selectedFile.value)) {
    saveError.value = mode.value === 'file' ? '请填写标题并选择本地文件' : '请填写标题和知识内容'
    return
  }
  if (form.chunkOverlap >= form.chunkSize) {
    saveError.value = '重叠长度必须小于切片长度'
    return
  }
  if (selectedFile.value && mode.value === 'file') {
    const file = selectedFile.value
    if (
      !/\.(txt|pdf)$/i.test(file.name) ||
      file.size === 0 ||
      file.size > (/\.pdf$/i.test(file.name) ? 10 : 5) * 1024 * 1024
    ) {
      saveError.value = '文件类型、内容或大小不符合要求'
      return
    }
  }
  saving.value = true
  saveError.value = ''
  try {
    const source = form.source.trim() || (mode.value === 'file' ? '本地文件' : '手工文本')
    let url = form.documentId
      ? `${base}/documents/${form.documentId}/versions`
      : `${base}/documents`
    let body: object = {
      title: form.title.trim(),
      source,
      text: form.text,
      chunkSize: form.chunkSize,
      chunkOverlap: form.chunkOverlap,
    }
    if (mode.value === 'file' && selectedFile.value) {
      const upload = new FormData()
      upload.append('file', selectedFile.value)
      upload.append('title', form.title.trim())
      upload.append('source', source)
      upload.append('chunkSize', String(form.chunkSize))
      upload.append('chunkOverlap', String(form.chunkOverlap))
      if (form.documentId) upload.append('documentId', String(form.documentId))
      url = `${base}/import`
      body = upload
    }
    const { data } = await request.post<ApiResult<{ version: KnowledgeVersion; reused: boolean }>>(
      url,
      body,
      { timeout: 110000 },
    )
    if (!data.status) {
      saveError.value = data.payload.message || '保存草稿失败'
      return
    }
    editorVisible.value = false
    ElMessage.success(
      t(data.payload.reused ? '相同内容已存在，已复用已有版本' : '草稿已保存，请核对后发布'),
    )
    openDetail(data.payload.version.documentId, data.payload.version.version)
    await loadList()
  } catch (error) {
    saveError.value = apiErrorMessage(error, '请求未完成，请刷新文档列表确认状态后重试')
  } finally {
    saving.value = false
  }
}
const poll = window.setInterval(() => {
  if (
    !loading.value &&
    rows.value.some((row) => row.parseStatus === 'PROCESSING' || row.indexStatus === 'PROCESSING')
  )
    void loadList()
}, 4000)
onBeforeUnmount(() => {
  window.clearInterval(poll)
  ++listSequence
  clearDetail()
})
</script>

<style scoped lang="scss">
.knowledge-page {
  width: min(1280px, 100%);
  margin: 0 auto;
}
:global(.knowledge-editor-dialog) {
  --el-dialog-padding-primary: 20px;

  display: flex;
  flex-direction: column;
  max-height: calc(100dvh - 2rem);
  border-radius: 12px;
}
:global(.knowledge-editor-dialog .el-dialog__header),
:global(.knowledge-editor-dialog .el-dialog__footer) {
  flex-shrink: 0;
}
:global(.knowledge-editor-dialog .el-dialog__body) {
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
}
:global(.knowledge-editor-dialog .el-dialog__footer) {
  padding-top: 1rem;
  border-top: 1px solid var(--el-border-color-light);
}
.knowledge-editor-form :deep(.el-form-item),
.knowledge-editor-form :deep(.el-form-item__content) {
  min-width: 0;
}
.knowledge-editor-form :deep(.el-form-item__label) {
  height: auto;
  line-height: 1.5;
}
.form-text-input {
  width: min(320px, 100%);
}
.form-title-input {
  width: min(280px, 100%);
}
.form-file-upload {
  width: min(420px, 100%);
  min-width: 0;
}
.form-file-upload .file-name {
  margin: 0.75rem 0 0;
  line-height: 1.6;
}
.form-content-input {
  width: 100%;
}
.selected-file {
  display: flex;
  align-items: center;
  box-sizing: border-box;
  width: max-content;
  min-width: min(300px, 100%);
  max-width: 100%;
  gap: 0.75rem;
  padding: 0.75rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: var(--el-fill-color-light);
}
.file-kind-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  width: 2.75rem;
  height: 3rem;
  border-radius: 6px;
  font-size: 1.75rem;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.file-kind-icon.is-pdf {
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}
.selected-file-main {
  display: flex;
  align-items: center;
  flex: 1;
  gap: 0.75rem;
  min-width: 0;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  font: inherit;
  text-align: left;
}
button.selected-file-main {
  cursor: pointer;
}
button.selected-file-main:hover .selected-file-name {
  color: var(--el-color-primary);
  text-decoration: underline;
}
button.selected-file-main:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 4px;
}
.selected-file-info {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.2rem;
  min-width: 0;
  line-height: 1.5;
}
.selected-file-name {
  color: var(--el-text-color-primary);
  max-width: 100%;
  white-space: normal;
  overflow-wrap: anywhere;
}
.pdf-file-link {
  height: auto;
  max-width: 100%;
  white-space: normal;
  justify-content: flex-start;
  text-align: left;
}
.pdf-file-link :deep(span) {
  min-width: 0;
  white-space: normal;
  overflow-wrap: anywhere;
}
.selected-file-meta {
  color: var(--el-text-color-secondary);
  font-size: 0.8rem;
}
.selected-file :deep(.el-button) {
  flex-shrink: 0;
}
.form-number-input {
  width: min(160px, 100%);
}
.knowledge-chunk-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 200px), 1fr));
  column-gap: 1rem;
  padding: 1rem 0 0;
  border-top: 1px solid var(--el-border-color-light);
}
.knowledge-chunk-row :deep(.el-form-item__content) {
  min-width: 0;
}
.page-heading,
.heading-actions,
.detail-heading,
.detail-actions,
.chunk-heading {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}
.page-heading {
  justify-content: space-between;
  margin-bottom: 1rem;
  flex-wrap: wrap;
}
h2,
h3 {
  margin: 0;
}
.subtitle {
  color: var(--el-text-color-secondary);
  margin: 0.4rem 0 0;
  font-size: 0.9rem;
}
.heading-actions :deep(.el-button) {
  gap: 0.4rem;
}
.filters {
  display: flex;
  gap: 0.65rem;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 1rem;
}
.filters :deep(.el-input) {
  width: 220px;
}
.filters :deep(.el-select) {
  width: 155px;
}
.file-name,
.chunk-card small {
  color: var(--el-text-color-secondary);
  font-size: 0.8rem;
  overflow-wrap: anywhere;
}
.document-heading {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 0.25rem;
  min-width: 0;
}
.document-heading :deep(.el-button + .el-button) {
  margin-left: 0;
}
.document-title-link {
  height: auto;
  max-width: 100%;
  white-space: normal;
  text-align: center;
}
.document-heading .pdf-file-link {
  justify-content: center;
  text-align: center;
}
.document-title-link :deep(span) {
  min-width: 0;
  overflow-wrap: anywhere;
}
.document-processing {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 0.25rem;
}
.pagination {
  margin-top: 1rem;
  justify-content: flex-end;
}
.detail-heading {
  justify-content: space-between;
  margin-bottom: 0;
}
.detail-heading h3 {
  min-width: 0;
  font-size: 1.125rem;
  font-weight: 600;
  line-height: 1.5;
  overflow-wrap: anywhere;
  color: #89e9e0;
}
.detail-heading :deep(.el-select) {
  width: 190px;
  flex-shrink: 0;
}
.detail-actions {
  justify-content: space-between;
  margin: 0;
  padding-top: 1rem;
  border-top: 1px solid var(--el-border-color-light);
  flex-wrap: wrap;
}
.detail-secondary-actions,
.detail-primary-actions {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  flex-wrap: wrap;
}
.detail-primary-actions {
  margin-left: auto;
}
.detail-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.detail-actions .detail-edit-button {
  --el-button-bg-color: #ede4ff;
  --el-button-border-color: #c6b2ea;
  --el-button-text-color: #68409e;
  --el-button-hover-bg-color: #e0d2f7;
  --el-button-hover-border-color: #af94dc;
  --el-button-hover-text-color: #553180;
  --el-button-active-bg-color: #d4c1ef;
  --el-button-active-border-color: #af94dc;
  --el-button-active-text-color: #553180;
  --el-button-disabled-bg-color: #ede4ff;
  --el-button-disabled-border-color: #d8cbed;
  --el-button-disabled-text-color: #9b87b4;
}
.detail-actions .detail-import-button {
  --el-button-bg-color: #e1f0ff;
  --el-button-border-color: #aacbef;
  --el-button-text-color: #225d95;
  --el-button-hover-bg-color: #cce4fc;
  --el-button-hover-border-color: #83b3e4;
  --el-button-hover-text-color: #184b7c;
  --el-button-active-bg-color: #bad8f5;
  --el-button-active-border-color: #83b3e4;
  --el-button-active-text-color: #184b7c;
  --el-button-disabled-bg-color: #e1f0ff;
  --el-button-disabled-border-color: #c4d9ef;
  --el-button-disabled-text-color: #7d9dbb;
}
.detail-actions .detail-download-button {
  --el-button-bg-color: #def4e8;
  --el-button-border-color: #a8d4b8;
  --el-button-text-color: #286743;
  --el-button-hover-bg-color: #ccebd9;
  --el-button-hover-border-color: #85bf9c;
  --el-button-hover-text-color: #1e5234;
  --el-button-active-bg-color: #bce1cc;
  --el-button-active-border-color: #85bf9c;
  --el-button-active-text-color: #1e5234;
  --el-button-disabled-bg-color: #def4e8;
  --el-button-disabled-border-color: #c2dfcd;
  --el-button-disabled-text-color: #81a38f;
}
:global(.knowledge-version-drawer) {
  --el-drawer-bg-color: #c3e7fe;
  --el-bg-color: #fff8f5;
  --el-fill-color-blank: #fff8f5;
  --el-text-color-primary: #44332f;
  --el-text-color-regular: #54423d;
  --el-text-color-secondary: #75615a;
  --el-text-color-placeholder: #89736c;
  --el-border-color: #dcbcb4;
  --el-border-color-light: #e8ccc5;
  --el-border-color-lighter: #eddbd5;
  --el-color-primary: #087f83;
  --el-color-primary-light-3: #3d9fa0;
  --el-color-primary-light-5: #80bdbc;
  --el-color-primary-light-7: #b1d8d3;
  --el-color-primary-light-8: #cce8e1;
  --el-color-primary-light-9: #e9f7ef;
  --el-color-primary-dark-2: #06676b;

  color: var(--el-text-color-primary);
}
.knowledge-version-detail {
  display: flex;
  flex-direction: column;
  gap: 1.25rem;
  min-width: 0;
}
.detail-preview-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  flex-wrap: wrap;
}
.detail-preview-menu {
  margin-left: auto;
}
.version-information-toggle {
  --el-button-bg-color: #ede4ff;
  --el-button-border-color: #c6b2ea;
  --el-button-text-color: #68409e;
  --el-button-hover-bg-color: #e0d2f7;
  --el-button-hover-border-color: #af94dc;
  --el-button-hover-text-color: #553180;
}
.detail-preview-menu-button {
  --el-button-bg-color: #fff5e8;
  --el-button-border-color: #e5cbb0;
  --el-button-text-color: #54423d;
  --el-button-hover-bg-color: #f5e5cf;
  --el-button-hover-border-color: #d6b591;
  --el-button-hover-text-color: #44332f;
}
.detail-preview-menu-button :deep(.app-icon) {
  margin-left: 0.5rem;
}
.detail-preview-panel {
  min-width: 0;
  border: 1px solid #e5cbb0;
  border-radius: 12px;
  background: #fff5e8;
  overflow: hidden;
}
.detail-preview-panel {
  padding: 1rem;
}
.detail-preview-content {
  min-height: 180px;
  max-height: min(48dvh, 520px);
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}
.detail-preview-panel :deep(.el-table) {
  --el-table-bg-color: #fffaf3;
  --el-table-tr-bg-color: #fffaf3;
  --el-table-header-bg-color: #f5e5cf;
  --el-table-row-hover-bg-color: #f9ecd9;
  --el-table-border-color: #e5cbb0;
  --el-table-text-color: var(--el-text-color-regular);
  --el-table-header-text-color: var(--el-text-color-primary);
}
.version-information {
  min-width: 0;
}
:global(.el-dialog.knowledge-version-information-dialog) {
  --el-dialog-bg-color: #f2edff;
  --el-bg-color: #f2edff;
  --el-fill-color-blank: #f2edff;
  --el-text-color-primary: #44332f;
  --el-text-color-regular: #54423d;
  --el-text-color-secondary: #75615a;
  --el-color-primary: #087f83;

  position: fixed;
  left: 16px;
  bottom: 16px;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  height: min(480px, calc(100dvh - 32px));
  margin: 0;
  padding: 20px;
  border: 1px solid #cbbce1;
  border-radius: 12px;
}
:global(.knowledge-version-information-dialog .el-dialog__header),
:global(.knowledge-version-information-dialog .el-dialog__footer) {
  flex-shrink: 0;
}
:global(.knowledge-version-information-dialog .el-dialog__body) {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
}
.version-information h4,
.publish-panel h4 {
  margin: 0 0 0.75rem;
  font-size: 0.9375rem;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.version-descriptions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1rem 1.5rem;
  margin: 0;
}
.version-field {
  min-width: 0;
  overflow-wrap: anywhere;
}
.version-field dt {
  font-size: 0.8125rem;
  font-weight: 600;
  line-height: 1.5;
}
.version-field dd {
  margin: 0.375rem 0 0;
  line-height: 1.6;
}
.notice {
  margin: 0.75rem 0;
}
.publish-panel {
  padding: 1rem;
  border: 1px solid #b5d5c1;
  border-radius: 12px;
  background: #e9f7ef;
}
.publish-fields {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 0.75rem 1rem;
  margin-bottom: 0.75rem;
}
.publish-fields :deep(.el-form-item) {
  margin-bottom: 0;
  min-width: 0;
}
.publish-fields :deep(.el-form-item__content) {
  min-width: 0;
}
.publish-fields :deep(.el-date-editor) {
  width: min(280px, 100%);
}
.publish-confirmation {
  height: auto;
  min-height: 32px;
  margin-right: 0;
}
.publish-confirmation :deep(.el-checkbox__label) {
  white-space: normal;
  line-height: 1.6;
}
.publish-confirmation :deep(.el-checkbox__input) {
  align-self: flex-start;
  margin-top: 0.3rem;
}
.publish-panel p {
  width: 100%;
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 0.85rem;
  line-height: 1.6;
}
pre {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-family: inherit;
  line-height: 1.8;
  margin: 0.75rem 0;
}
.original-text {
  padding: 1rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  max-height: 65vh;
  overflow: auto;
}
.detail-preview-panel .original-text {
  box-sizing: border-box;
  min-height: 180px;
  max-height: none;
  margin: 0;
  border: none;
  background: #fffaf3;
}
.pdf-preview {
  display: block;
  box-sizing: border-box;
  width: 100%;
  height: clamp(240px, 40dvh, 420px);
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  margin-top: 0.75rem;
}
.chunk-card {
  padding: 1rem;
  border: 1px solid #98c9e6;
  border-radius: 8px;
  margin-bottom: 0.75rem;
  background: #c3e7fe;
  color: #294658;
}
.chunk-card small,
.chunk-card .file-name {
  color: #536d7e;
}
.layout-analysis {
  margin-top: 1rem;
  padding: 1rem;
  border: 1px solid #bcd6e8;
  border-radius: 10px;
  background: #e8f4ff;
}
.layout-analysis h3 {
  margin: 0 0 0.75rem;
  font-size: 0.9375rem;
  font-weight: 600;
}
.layout-analysis details {
  margin-top: 0.75rem;
  padding: 0.75rem;
  border: 1px solid #c5dcea;
  border-radius: 8px;
  background: #f5faff;
}
.layout-analysis summary {
  cursor: pointer;
}
.structured-table {
  overflow-x: auto;
  margin-top: 0.75rem;
}
.structured-table table {
  border-collapse: collapse;
  min-width: 100%;
}
.structured-table th,
.structured-table td {
  border: 1px solid #c5dcea;
  padding: 0.5rem;
  white-space: pre-wrap;
}
.structured-table th {
  background: #dceefa;
}
.chunk-heading {
  justify-content: space-between;
  flex-wrap: wrap;
}
@media (max-width: 600px) {
  .version-descriptions {
    grid-template-columns: minmax(0, 1fr);
  }
  .knowledge-chunk-row {
    grid-template-columns: minmax(0, 1fr);
  }
  .filters :deep(.el-input),
  .filters :deep(.el-select) {
    width: 100%;
  }
  .detail-heading {
    flex-wrap: wrap;
  }
  .detail-heading :deep(.el-select) {
    width: 100%;
  }
  .publish-fields {
    grid-template-columns: minmax(0, 1fr);
  }
  .detail-actions {
    gap: 0.75rem;
  }
}
</style>
