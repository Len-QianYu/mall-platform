<template>
  <div class="knowledge-region-preview">
    <ElButton size="small" :loading="loading" @click="showRegion">{{ t('查看原文区域') }}</ElButton>
    <div v-if="opened" class="region-content">
      <p v-if="error" class="region-error">{{ t(error) }}</p>
      <ElSelect v-if="regions.length > 1" v-model="selected" :disabled="loading">
        <ElOption
          v-for="(region, index) in regions"
          :key="index"
          :value="index"
          :label="t('原文第 {page} 页', { page: region.page })"
        />
      </ElSelect>
      <p v-if="regions[selected]" class="region-caption">
        {{ t('原文第 {page} 页', { page: regions[selected]!.page }) }}
      </p>
      <img v-if="imageUrl" :src="imageUrl" :alt="t('原文区域')" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import axios from 'axios'
import { ElButton, ElOption, ElSelect } from 'element-plus'
import request from '@/utils/request'
import { t } from '@/i18n'
import type { ApiResult } from '@/types/api'
import type { KnowledgeRegion } from '@/types/knowledge'

const props = defineProps<{ endpoint: string; publicOnly?: boolean }>()
// Published source regions also work for guests and do not trigger account redirects.
const publicRequest = axios.create({ baseURL: import.meta.env.APP_BASE_URL })
const opened = ref(false)
const loading = ref(false)
const error = ref('')
const regions = ref<KnowledgeRegion[]>([])
const selected = ref(0)
const imageUrl = ref('')
let sequence = 0
const releaseImage = () => {
  if (imageUrl.value) URL.revokeObjectURL(imageUrl.value)
  imageUrl.value = ''
}
const loadImage = async () => {
  const current = ++sequence
  loading.value = true
  error.value = ''
  releaseImage()
  try {
    const client = props.publicOnly ? publicRequest : request
    const { data } = await client.get<Blob>(`${props.endpoint}/region`, {
      params: { region: selected.value },
      responseType: 'blob',
      timeout: 110000,
    })
    if (current !== sequence) return
    if (!(data instanceof Blob) || !data.type.startsWith('image/png'))
      throw new Error('Invalid image')
    imageUrl.value = URL.createObjectURL(data)
  } catch {
    if (current === sequence) error.value = '原文区域暂不可用，请重试或核对文档状态'
  } finally {
    if (current === sequence) loading.value = false
  }
}
const showRegion = async () => {
  if (loading.value) return
  opened.value = true
  loading.value = true
  error.value = ''
  const current = ++sequence
  try {
    const client = props.publicOnly ? publicRequest : request
    const { data } = await client.get<ApiResult<{ metadata: { regions: KnowledgeRegion[] } }>>(
      `${props.endpoint}/regions`,
    )
    if (current !== sequence) return
    const values = data.status ? data.payload.metadata.regions : []
    if (
      !Array.isArray(values) ||
      values.length > 32 ||
      values.some(
        (r) =>
          !Number.isInteger(r.page) ||
          r.page < 1 ||
          r.page > 500 ||
          !Array.isArray(r.bbox) ||
          r.bbox.length !== 4 ||
          r.bbox.some((n) => !Number.isFinite(n) || n < 0 || n > 1),
      )
    )
      throw new Error('Invalid regions')
    regions.value = values
    if (!values.length) {
      error.value = '该历史切片没有原文区域，请查看原文件'
      return
    }
    selected.value = 0
    await loadImage()
  } catch {
    if (current === sequence) error.value = '原文区域暂不可用，请重试或核对文档状态'
  } finally {
    if (current === sequence) loading.value = false
  }
}
watch(selected, () => {
  if (opened.value && regions.value.length) void loadImage()
})
watch(
  () => props.endpoint,
  () => {
    ++sequence
    releaseImage()
    opened.value = false
    regions.value = []
    loading.value = false
    error.value = ''
  },
)
onBeforeUnmount(() => {
  ++sequence
  releaseImage()
})
</script>

<style scoped>
.knowledge-region-preview {
  margin-top: 0.5rem;
}
.region-content {
  margin-top: 0.5rem;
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
