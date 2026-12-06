<template>
  <ElDialog
    :model-value="modelValue"
    :title="t('联系人工客服')"
    width="min(560px, 94vw)"
    append-to-body
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-if="!user.logged">
      <p>{{ t('登录后可提交人工客服工单，并随时查看回复') }}</p>
      <RouterLink
        :to="{ name: 'login', query: { redirect: route.fullPath } }"
        @click="emit('update:modelValue', false)"
        >{{ t('去登录') }}</RouterLink
      >
    </template>
    <form v-else class="support-request" @submit.prevent="submit">
      <p class="request-intro">
        {{ t('提交问题后，人工客服会通过工单回复你；有新回复时会收到站内通知。') }}
      </p>
      <label for="support-subject">{{ t('问题标题') }}</label>
      <ElInput id="support-subject" v-model="subject" maxlength="120" :disabled="!!pending" />
      <label for="support-question">{{ t('问题描述') }}</label>
      <ElInput
        id="support-question"
        v-model="content"
        type="textarea"
        :rows="5"
        maxlength="4000"
        show-word-limit
        :disabled="!!pending"
      />
      <label for="support-order">{{ t('关联订单（可选）') }}</label>
      <ElSelect
        id="support-order"
        v-model="orderId"
        clearable
        filterable
        :disabled="!!pending"
        :loading="ordersLoading"
        :placeholder="t('请选择本人订单')"
      >
        <ElOption
          v-for="order in orders"
          :key="order.id"
          :label="order.orderNo"
          :value="order.id"
        />
      </ElSelect>
      <ElButton
        v-if="moreOrders"
        text
        :disabled="ordersLoading || !!pending"
        @click="loadOrders(true)"
        >{{ t('加载更多订单') }}</ElButton
      >
      <p v-if="ordersError" role="alert">
        {{ t(ordersError) }} <ElButton text @click="loadOrders()">{{ t('重试') }}</ElButton>
      </p>
      <ElCheckbox v-if="conversationId" v-model="attachContext" :disabled="!!pending">{{
        t('附上最近对话，帮助人工客服了解问题')
      }}</ElCheckbox>
      <p v-if="attachContext && conversationId" class="request-intro">
        {{ t('将附上当前会话最近10轮对话，登录凭据等敏感内容会隐藏。') }}
      </p>
      <p v-if="error" role="alert" class="request-error">{{ t(error) }}</p>
      <p v-if="pending && !saving" role="status">
        {{ t('提交结果暂未确认，再次提交会沿用原请求号。') }}
      </p>
      <div class="request-actions">
        <ElButton :disabled="saving" @click="emit('update:modelValue', false)">{{
          t('取消')
        }}</ElButton>
        <ElButton
          native-type="submit"
          type="primary"
          :loading="saving"
          :disabled="!subject.trim() || !content.trim()"
          >{{ t('提交工单') }}</ElButton
        >
      </div>
    </form>
  </ElDialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { isAxiosError } from 'axios'
import { ElButton, ElCheckbox, ElDialog, ElInput, ElOption, ElSelect } from 'element-plus'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import { createSupportTicket } from '@/utils/support'
import type { ApiResult, Pagination } from '@/types/api'
import type { SupportCreate, SupportTicket } from '@/types/support'

const props = defineProps<{
  modelValue: boolean
  conversationId?: string
  initialContent?: string
}>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  created: [ticket: SupportTicket]
}>()
const user = useUserStore(),
  route = useRoute()
const subject = ref(''),
  content = ref(''),
  orderId = ref<number>(),
  attachContext = ref(false)
const orders = ref<{ id: number; orderNo: string }[]>([]),
  ordersLoading = ref(false),
  moreOrders = ref(false),
  ordersError = ref('')
const saving = ref(false),
  error = ref(''),
  pending = ref<SupportCreate>()
let ordersPage = 0,
  generation = 0
async function loadOrders(append = false) {
  const current = generation,
    token = user.user?.token
  if (!token) return
  ordersLoading.value = true
  try {
    const { data } = await request.get<
      ApiResult & { payload: { orders: typeof orders.value; pagination: Pagination } }
    >('/order', { params: { page: append ? ordersPage + 1 : 1, pageSize: 20 } })
    if (current !== generation || token !== user.user?.token) return
    if (!data.status) throw new Error('order failure')
    orders.value = append
      ? [
          ...new Map(
            [...orders.value, ...data.payload.orders].map((order) => [order.id, order]),
          ).values(),
        ]
      : data.payload.orders
    ordersPage = data.payload.pagination.currentPage
    moreOrders.value = ordersPage < data.payload.pagination.pageCount
    ordersError.value = ''
  } catch {
    if (current === generation) ordersError.value = '订单加载失败，可不关联订单直接提交'
  } finally {
    if (current === generation) ordersLoading.value = false
  }
}
async function submit() {
  if (saving.value || !user.logged || !subject.value.trim() || !content.value.trim()) return
  const current = generation,
    token = user.user?.token
  pending.value ??= {
    requestId: crypto.randomUUID(),
    subject: subject.value.trim(),
    content: content.value.trim(),
    orderId: orderId.value,
    conversationId: attachContext.value ? props.conversationId : undefined,
  }
  saving.value = true
  error.value = ''
  try {
    const ticket = await createSupportTicket(pending.value)
    if (current !== generation || token !== user.user?.token) return
    pending.value = undefined
    emit('created', ticket)
    emit('update:modelValue', false)
  } catch (cause) {
    if (current !== generation) return
    error.value = apiErrorMessage(cause, '工单提交失败，请重试')
    if (
      isAxiosError(cause) &&
      cause.response &&
      cause.response.status >= 400 &&
      cause.response.status < 500
    )
      pending.value = undefined
  } finally {
    if (current === generation) saving.value = false
  }
}
watch(
  () => props.modelValue,
  (open) => {
    if (!open || pending.value) return
    subject.value = ''
    content.value = props.initialContent || ''
    orderId.value = undefined
    attachContext.value = false
    error.value = ''
    orders.value = []
    ordersPage = 0
    moreOrders.value = false
    void loadOrders()
  },
  { immediate: true },
)
watch(
  () => user.user?.token,
  () => {
    ++generation
    pending.value = undefined
    saving.value = false
    ordersLoading.value = false
    orders.value = []
    subject.value = ''
    content.value = ''
    orderId.value = undefined
    attachContext.value = false
    emit('update:modelValue', false)
  },
)
</script>

<style scoped>
.support-request {
  display: grid;
  gap: 0.75rem;
}
.request-intro {
  color: var(--el-text-color-secondary);
  margin: 0;
  font-size: 0.875rem;
}
.request-actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
}
.request-error {
  color: var(--el-color-danger);
  margin: 0;
}
</style>
