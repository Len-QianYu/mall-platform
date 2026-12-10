<template>
  <ElButton
    v-if="user.logged && user.isAdmin"
    class="publish-notification"
    type="primary"
    @click="open"
  >
    <AppIcon name="paper-plane-tilt" aria-hidden="true" /><span>{{ t('发布通知') }}</span>
  </ElButton>
  <ElDialog
    v-model="visible"
    :title="t('发布通知')"
    width="min(540px, calc(100vw - 32px))"
    class="admin-form-dialog notification-publish-dialog"
    :close-on-click-modal="!publishing"
    :close-on-press-escape="!publishing"
    :show-close="!publishing"
  >
    <ElForm :model="form" label-position="top" @submit.prevent="publish">
      <ElFormItem :label="t('通知标题')" required>
        <ElInput
          v-model="form.title"
          :placeholder="t('请输入通知标题')"
          :maxlength="100"
          show-word-limit
          :disabled="publishing"
        />
      </ElFormItem>
      <ElFormItem :label="t('通知内容')" required>
        <ElInput
          v-model="form.content"
          type="textarea"
          :rows="5"
          :placeholder="t('请输入通知内容')"
          :maxlength="2000"
          show-word-limit
          :disabled="publishing"
        />
      </ElFormItem>
      <ElFormItem :label="t('发送对象')" required>
        <ElRadioGroup v-model="form.audience" :disabled="publishing" @change="clearRecipient">
          <ElRadio value="GROUP">{{ t('群发') }}</ElRadio>
          <ElRadio value="INDIVIDUAL">{{ t('具体接收人') }}</ElRadio>
        </ElRadioGroup>
        <p v-if="form.audience === 'GROUP'" class="audience-hint">
          {{ t('发送给所有启用的账号') }}
        </p>
      </ElFormItem>
      <ElFormItem v-if="form.audience === 'INDIVIDUAL'" :label="t('接收人')" required>
        <ElSelect
          v-model="form.recipientIds"
          multiple
          :multiple-limit="100"
          collapse-tags
          collapse-tags-tooltip
          :max-collapse-tags="3"
          filterable
          remote
          :remote-method="searchRecipients"
          :loading="searching"
          :placeholder="t('搜索用户名、姓名或账号 ID')"
          :disabled="publishing"
          clearable
          style="width: 100%"
          @visible-change="loadRecipients"
        >
          <ElOption
            v-for="recipient in recipients"
            :key="recipient.id"
            class="notification-recipient-option"
            :class="{
              'is-super-admin': recipient.role === 'super_admin',
              'is-admin': recipient.role === 'admin',
            }"
            :value="recipient.id"
            :label="notificationPerson(recipient.username, recipient.name)"
          />
        </ElSelect>
        <p class="audience-hint">{{ t('可选择一个或多个接收人') }}</p>
      </ElFormItem>
      <p v-if="error" class="publish-error" role="alert">{{ error }}</p>
    </ElForm>
    <template #footer>
      <ElButton :disabled="publishing" @click="visible = false">{{ t('取消') }}</ElButton>
      <ElButton class="confirm-publish" type="primary" :loading="publishing" @click="publish">{{
        t('发布通知')
      }}</ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
  ElButton,
  ElDialog,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElOption,
  ElRadio,
  ElRadioGroup,
  ElSelect,
} from 'element-plus'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import request from '@/utils/request'
import type { ApiResult, NotificationRecipient } from '@/types/api'
import { notificationPerson } from '@/utils/notifications'

const emit = defineEmits<{ published: [] }>()
const user = useUserStore()
const visible = ref(false)
const publishing = ref(false)
const searching = ref(false)
const error = ref('')
const recipients = ref<NotificationRecipient[]>([])
const form = reactive({
  title: '',
  content: '',
  audience: 'GROUP' as 'GROUP' | 'INDIVIDUAL',
  recipientIds: [] as number[],
})
let searchSequence = 0
let publishSequence = 0

const open = () => {
  searchSequence++
  searching.value = false
  Object.assign(form, { title: '', content: '', audience: 'GROUP', recipientIds: [] })
  error.value = ''
  recipients.value = []
  visible.value = true
}
const clearRecipient = () => {
  form.recipientIds = []
  error.value = ''
}
const searchRecipients = async (keyword: string) => {
  if (!user.logged || !user.isAdmin) return
  const current = ++searchSequence
  const token = user.user?.token
  searching.value = true
  error.value = ''
  try {
    const { data } = await request.get<ApiResult<{ recipients: NotificationRecipient[] }>>(
      '/admin/notification/recipients',
      { params: { keyword } },
    )
    if (current !== searchSequence || token !== user.user?.token) return
    if (!data.status) throw new Error(data.payload.message || '加载接收人失败')
    recipients.value = data.payload.recipients
  } catch (failure) {
    if (current === searchSequence && token === user.user?.token) {
      recipients.value = []
      error.value = t(failure instanceof Error ? failure.message : '加载接收人失败')
    }
  } finally {
    if (current === searchSequence) searching.value = false
  }
}
const loadRecipients = (opened: boolean) => {
  if (opened) void searchRecipients('')
}
const publish = async () => {
  if (publishing.value || !user.logged || !user.isAdmin) return
  if (!form.title.trim() || !form.content.trim()) {
    error.value = t('请填写通知标题和内容')
    return
  }
  if (form.audience === 'INDIVIDUAL' && form.recipientIds.length === 0) {
    error.value = t('请选择具体接收人')
    return
  }
  const current = ++publishSequence
  const token = user.user?.token
  publishing.value = true
  error.value = ''
  try {
    const { data } = await request.post<ApiResult<{ recipientCount: number }>>(
      '/admin/notification/publish',
      {
        title: form.title.trim(),
        content: form.content.trim(),
        audience: form.audience,
        ...(form.audience === 'INDIVIDUAL' ? { recipientIds: [...form.recipientIds] } : {}),
      },
    )
    if (current !== publishSequence || token !== user.user?.token) return
    if (!data.status) throw new Error(data.payload.message || '发布通知失败')
    visible.value = false
    ElMessage.success(t('通知已发布，共 {count} 个接收人', { count: data.payload.recipientCount }))
    emit('published')
  } catch (failure) {
    if (current === publishSequence && token === user.user?.token)
      error.value = t(failure instanceof Error ? failure.message : '发布通知失败')
  } finally {
    if (current === publishSequence) publishing.value = false
  }
}
watch([() => user.user?.token, () => user.role], () => {
  visible.value = false
  searchSequence++
  publishSequence++
  searching.value = false
  publishing.value = false
  recipients.value = []
})
onBeforeUnmount(() => {
  searchSequence++
  publishSequence++
})
</script>

<style scoped>
.publish-notification {
  gap: 0.5rem;
}
.audience-hint {
  width: 100%;
  margin: 0.25rem 0 0;
  color: var(--el-text-color-secondary);
  font-size: 0.8125rem;
}
.publish-error {
  color: var(--el-color-danger);
}
.notification-recipient-option.is-super-admin {
  background-color: #c396ed;
  color: #303133;
}
.notification-recipient-option.is-admin {
  background-color: #fdf4bf;
  color: #303133;
}
</style>
