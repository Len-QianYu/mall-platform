<template>
  <div class="knowledge-region-preview">
    <ElButton size="small" :loading="loading" @click="showRegion">{{ t('查看原文区域') }}</ElButton>
    <div v-if="opened" v-loading="loading" class="region-content">
      <p v-if="error" class="region-error" role="alert">{{ t(error) }}</p>
      <ElSelect
        v-if="regions.length > 1"
        v-model="selected"
        :disabled="loading"
        @change="loadSelected"
      >
        <ElOption
          v-for="(region, index) in regions"
          :key="index"
          :value="index"
          :label="t('原文第 {page} 页', { page: region.page })"
        />
      </ElSelect>
      <p v-if="sourcePage" class="region-caption">
        {{ t('原文第 {page} 页', { page: sourcePage }) }}
      </p>
      <img v-if="imageUrl" :src="imageUrl" :alt="t('原文区域')" />
      <iframe
        v-else-if="pdfVisible && pdfUrl"
        class="region-pdf"
        :src="`${pdfUrl}#page=${sourcePage}&zoom=page-width`"
        :title="t('原文第 {page} 页', { page: sourcePage })"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import axios, { isAxiosError } from 'axios'
import { ElButton, ElOption, ElSelect, vLoading } from 'element-plus'
import request from '@/utils/request'
import { t } from '@/i18n'
import type { ApiResult } from '@/types/api'
import type { KnowledgeRegion } from '@/types/knowledge'

const props = defineProps<{
  endpoint: string
  publicOnly?: boolean
  originalFileEndpoint?: string
  originalPage?: number
}>()
// Published source regions also work for guests and do not trigger account redirects.
const publicRequest = axios.create({ baseURL: import.meta.env.APP_BASE_URL })
const opened = ref(false)
const loading = ref(false)
const error = ref('')
const regions = ref<KnowledgeRegion[]>([])
const selected = ref(0)
const imageUrl = ref('')
const pdfUrl = ref('')
const pdfVisible = ref(false)
const sourcePage = computed(() => regions.value[selected.value]?.page ?? props.originalPage)
const canPreviewFile = computed(
  () =>
    !props.publicOnly &&
    !!props.originalFileEndpoint &&
    Number.isInteger(sourcePage.value) &&
    sourcePage.value! >= 1 &&
    sourcePage.value! <= 500,
)
const unavailable = '原文区域暂不可用，请重试或核对文档状态'
let sequence = 0
let controller: AbortController | undefined
const releaseImage = () => {
  if (imageUrl.value) URL.revokeObjectURL(imageUrl.value)
  imageUrl.value = ''
}
const releasePdf = () => {
  if (pdfUrl.value) URL.revokeObjectURL(pdfUrl.value)
  pdfUrl.value = ''
  pdfVisible.value = false
}
const beginRequest = () => {
  controller?.abort()
  controller = new AbortController()
  const current = ++sequence
  loading.value = true
  error.value = ''
  pdfVisible.value = false
  releaseImage()
  return { current, signal: controller.signal }
}
const errorMessage = async (cause: unknown) => {
  if (isAxiosError<ApiResult>(cause)) {
    let data = cause.response?.data
    // Blob requests also receive JSON error bodies from the Java API.
    if (data instanceof Blob && data.size <= 1024 * 1024) {
      try {
        data = JSON.parse(await data.text()) as ApiResult
      } catch {
        return unavailable
      }
    }
    const message = data?.payload?.message
    if (typeof message === 'string' && message) return message
  }
  return unavailable
}
const loadFile = async (current: number, signal: AbortSignal) => {
  if (!pdfUrl.value) {
    const { data } = await request.get<Blob>(props.originalFileEndpoint!, {
      responseType: 'blob',
      signal,
      timeout: 30000,
    })
    if (current !== sequence) return
    if (!(data instanceof Blob) || !data.type.startsWith('application/pdf'))
      throw new Error('Invalid PDF')
    pdfUrl.value = URL.createObjectURL(data)
  }
  if (current === sequence) pdfVisible.value = true
}
const loadSource = async (current: number, signal: AbortSignal) => {
  try {
    if (!regions.value.length && canPreviewFile.value) {
      await loadFile(current, signal)
      return
    }
    const client = props.publicOnly ? publicRequest : request
    const { data } = await client.get<Blob>(`${props.endpoint}/region`, {
      params: { region: selected.value },
      responseType: 'blob',
      signal,
      timeout: 110000,
    })
    if (current !== sequence) return
    if (!(data instanceof Blob) || !data.type.startsWith('image/png'))
      throw new Error('Invalid image')
    imageUrl.value = URL.createObjectURL(data)
  } catch (cause) {
    if (current !== sequence) return
    if (canPreviewFile.value && regions.value.length) {
      try {
        await loadFile(current, signal)
        return
      } catch (fileCause) {
        cause = fileCause
      }
    }
    const message = await errorMessage(cause)
    if (current === sequence) error.value = message
  } finally {
    if (current === sequence) loading.value = false
  }
}
const loadSelected = async () => {
  const { current, signal } = beginRequest()
  await loadSource(current, signal)
}
const showRegion = async () => {
  if (loading.value) return
  const { current, signal } = beginRequest()
  opened.value = true
  regions.value = []
  selected.value = 0
  try {
    const client = props.publicOnly ? publicRequest : request
    const { data } = await client.get<ApiResult<{ metadata: { regions: KnowledgeRegion[] } }>>(
      `${props.endpoint}/regions`,
      { signal },
    )
    if (current !== sequence) return
    if (!data.status) {
      error.value = data.payload.message || unavailable
      return
    }
    const values = data.payload.metadata?.regions ?? []
    if (
      !Array.isArray(values) ||
      values.length > 32 ||
      values.some(
        (r) =>
          !r ||
          !Number.isInteger(r.page) ||
          r.page < 1 ||
          r.page > 500 ||
          !Array.isArray(r.bbox) ||
          r.bbox.length !== 4 ||
          r.bbox.some((n) => !Number.isFinite(n) || n < 0 || n > 1) ||
          r.bbox[0]! >= r.bbox[2]! ||
          r.bbox[1]! >= r.bbox[3]!,
      )
    )
      throw new Error('Invalid regions')
    regions.value = values
    if (!values.length && !canPreviewFile.value) {
      error.value = '该历史切片没有原文区域，请查看原文件'
      return
    }
    await loadSource(current, signal)
  } catch (cause) {
    const message = await errorMessage(cause)
    if (current === sequence) error.value = message
  } finally {
    if (current === sequence) loading.value = false
  }
}
watch([() => props.endpoint, () => props.originalFileEndpoint, () => props.publicOnly], () => {
  ++sequence
  controller?.abort()
  releaseImage()
  releasePdf()
  opened.value = false
  regions.value = []
  loading.value = false
  error.value = ''
})
onBeforeUnmount(() => {
  ++sequence
  controller?.abort()
  releaseImage()
  releasePdf()
})
</script>

<style scoped>
.knowledge-region-preview {
  margin-top: 0.5rem;
}
.region-content {
  min-height: 2rem;
  margin-top: 0.5rem;
}
.region-pdf {
  display: block;
  box-sizing: border-box;
  width: 100%;
  height: clamp(240px, 40dvh, 420px);
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
}
.region-content img {
  display: block;
  max-width: 100%;
  max-height: 50vh;
  object-fit: contain;
  border: 1px solid var(--el-border-color-light);
}
.region-error {
  color: var(--el-color-danger);
}
.region-caption {
  color: var(--el-text-color-secondary);
  font-size: 0.8rem;
  margin: 0.5rem 0;
}
</style>
