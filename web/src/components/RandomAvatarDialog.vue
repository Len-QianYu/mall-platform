<template>
  <ElDialog
    v-model="visible"
    class="random-avatar-dialog"
    :title="t('随机头像')"
    width="min(420px, 94vw)"
    :close-on-click-modal="!uploading"
    :close-on-press-escape="!uploading"
    :show-close="!uploading"
  >
    <div class="random-avatar-content">
      <div class="random-avatar-preview" v-loading="uploading">
        <img
          v-if="selected"
          :key="selected.url"
          :src="selected.url"
          :alt="t('随机头像预览')"
          @load="imageReady = true"
          @error="imageFailed"
        />
      </div>
      <p>{{ t('喜欢这张头像就确认，也可以再随机一次') }}</p>
      <ElAlert v-if="error" :title="t(error)" type="error" :closable="false" show-icon />
    </div>
    <template #footer>
      <ElButton :disabled="uploading" @click="visible = false">{{ t('取消') }}</ElButton>
      <ElButton :disabled="uploading" @click="randomize">
        <AppIcon name="shuffle" class="random-avatar-shuffle-icon" aria-hidden="true" />{{
          t('再随机一次')
        }}
      </ElButton>
      <ElButton
        type="primary"
        :loading="uploading"
        :disabled="!selected || !imageReady"
        @click="confirm"
        >{{ t('确认使用') }}</ElButton
      >
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { ElAlert, ElButton, ElDialog, vLoading } from 'element-plus'
import AppIcon from '@/components/AppIcon.vue'
import { t } from '@/i18n'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import type { ApiResult } from '@/types/api'

const visible = defineModel<boolean>({ required: true })
const uploading = defineModel<boolean>('uploading', { default: false })
const emit = defineEmits<{ uploaded: [url: string] }>()

const avatars = Object.entries(
  import.meta.glob<string>('/src/assets/random/*.{jpg,jpeg,png,gif,webp}', {
    eager: true,
    query: '?url',
    import: 'default',
  }),
).map(([path, url]) => ({ fileName: path.split('/').pop()!, url }))
const selected = ref<(typeof avatars)[number]>()
const imageReady = ref(false)
const error = ref('')
let controller: AbortController | undefined

function randomize() {
  if (uploading.value) return
  const alternatives = avatars.filter((avatar) => avatar.url !== selected.value?.url)
  const choices = alternatives.length ? alternatives : avatars
  selected.value = choices[Math.floor(Math.random() * choices.length)]
  imageReady.value = false
  error.value = selected.value ? '' : '暂无可用的随机头像'
}

function imageFailed() {
  imageReady.value = false
  error.value = '随机头像加载失败，请再随机一次'
}

watch(
  visible,
  (open) => {
    if (open) randomize()
  },
  { immediate: true },
)

async function confirm() {
  const avatar = selected.value
  if (!avatar || !imageReady.value || uploading.value) return
  uploading.value = true
  error.value = ''
  controller = new AbortController()
  const signal = controller.signal
  try {
    const response = await fetch(avatar.url, { signal })
    if (!response.ok) throw new Error('Avatar unavailable')
    const blob = await response.blob()
    if (signal.aborted) return
    const file = new File([blob], avatar.fileName, { type: blob.type })
    const formData = new FormData()
    formData.append('file', file)
    const { data } = await request.post<ApiResult<{ url: string }>>('/upload/avatars', formData, {
      signal,
    })
    if (signal.aborted) return
    if (!data.status || !data.payload.url) {
      error.value = data.payload.message || '随机头像保存失败，请重试'
      return
    }
    emit('uploaded', data.payload.url)
    visible.value = false
  } catch (cause) {
    if (!signal.aborted) error.value = apiErrorMessage(cause, '随机头像保存失败，请重试')
  } finally {
    uploading.value = false
  }
}

onBeforeUnmount(() => controller?.abort())
</script>

<style scoped>
:global(.random-avatar-dialog) {
  --el-dialog-bg-color: var(--admin-panel-bg, var(--el-bg-color));
}
.random-avatar-content {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1rem;
}
.random-avatar-preview {
  width: 160px;
  height: 160px;
  overflow: hidden;
  border: 4px solid var(--el-fill-color-blank);
  border-radius: 50%;
  background: var(--el-fill-color-blank);
  box-shadow: 0 0 0 1px var(--el-border-color-light);
}
.random-avatar-preview img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.random-avatar-content p {
  margin: 0;
  color: var(--el-text-color-secondary);
  text-align: center;
  line-height: 1.6;
}
.random-avatar-content :deep(.el-alert) {
  width: 100%;
}
.random-avatar-shuffle-icon {
  margin-right: 0.375rem;
}
</style>
