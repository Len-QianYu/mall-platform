<template>
  <ElDialog
    :model-value="modelValue"
    :title="fileName || t('PDF 原文预览')"
    class="admin-form-dialog knowledge-pdf-dialog"
    width="min(1100px, 95vw)"
    align-center
    append-to-body
    @update:model-value="close"
    @closed="releaseIfClosed"
  >
    <div v-loading="loading" class="document-pdf-reader">
      <ElAlert
        v-if="error"
        :title="t('加载原文件失败，请重试')"
        type="error"
        :closable="false"
        show-icon
      />
      <ElButton v-if="error" class="pdf-retry" @click="load">{{ t('重试') }}</ElButton>
      <iframe
        v-if="url"
        :src="url"
        :title="fileName || t('PDF 原文预览')"
        class="document-pdf-preview"
      ></iframe>
    </div>
  </ElDialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, vLoading } from 'element-plus'
import { t } from '@/i18n'
import request from '@/utils/request'

const props = defineProps<{
  modelValue: boolean
  fileName: string
  file?: Blob
  endpoint?: string
}>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const url = ref('')
const loading = ref(false)
const error = ref(false)
let sequence = 0
let controller: AbortController | undefined

const cancel = () => {
  ++sequence
  controller?.abort()
  controller = undefined
  loading.value = false
}
const release = () => {
  if (url.value) URL.revokeObjectURL(url.value)
  url.value = ''
}
const releaseIfClosed = () => {
  if (!props.modelValue) release()
}
const close = (visible: boolean) => {
  if (!visible) cancel()
  emit('update:modelValue', visible)
}
const load = async () => {
  cancel()
  release()
  error.value = false
  if (!props.modelValue) return
  const current = sequence
  const file = props.file
  const endpoint = props.endpoint
  const pending = new AbortController()
  controller = pending
  loading.value = true
  try {
    const blob =
      file ??
      (endpoint
        ? (await request.get<Blob>(endpoint, { responseType: 'blob', signal: pending.signal })).data
        : undefined)
    if (
      current !== sequence ||
      !props.modelValue ||
      file !== props.file ||
      endpoint !== props.endpoint
    )
      return
    const mime = blob instanceof Blob ? blob.type.split(';')[0]?.toLowerCase() : undefined
    if (
      !(blob instanceof Blob) ||
      !blob.size ||
      !['', 'application/pdf', 'application/octet-stream'].includes(mime ?? 'invalid')
    )
      throw new Error('Invalid PDF response')
    url.value = URL.createObjectURL(
      mime === 'application/pdf' ? blob : new Blob([blob], { type: 'application/pdf' }),
    )
  } catch {
    if (current === sequence && props.modelValue && !pending.signal.aborted) error.value = true
  } finally {
    if (current === sequence) {
      loading.value = false
      controller = undefined
    }
  }
}
watch(
  () => [props.modelValue, props.file, props.endpoint],
  () => {
    if (props.modelValue) void load()
    else cancel()
  },
  { immediate: true },
)
onBeforeUnmount(() => {
  cancel()
  release()
})
</script>

<style scoped lang="scss">
.document-pdf-reader {
  min-height: 220px;
}
.document-pdf-preview {
  display: block;
  box-sizing: border-box;
  width: 100%;
  height: min(70dvh, 720px);
  min-height: 220px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
}
.pdf-retry {
  margin-top: 1rem;
}
</style>
