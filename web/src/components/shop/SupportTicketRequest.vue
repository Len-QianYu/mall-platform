<template>
  <ElDialog
    :model-value="modelValue"
    :title="t(handoff ? '转人工客服' : '联系人工客服')"
    :class="{ 'support-handoff-dialog': handoff }"
    :id="handoff ? 'human-support-request' : undefined"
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
        {{ t('发起后可在客服窗口继续发送消息，人工接单后会在这里回复你。') }}
      </p>
      <template v-if="handoff">
        <label for="support-handoff-question">{{ t('提问问题') }}</label>
        <ElInput
          id="support-handoff-question"
          v-model="content"
          type="textarea"
          :rows="4"
          maxlength="4000"
          show-word-limit
          :placeholder="t('请输入你想咨询的问题')"
          :disabled="!!pending"
        />
        <p v-if="conversationId" class="request-intro">
          {{
            t(
              '确认转人工后，会自动附上当前会话最近10轮对话，帮助客服了解问题；登录凭据等敏感内容会隐藏。',
            )
          }}
        </p>
        <p v-if="relatedOrderId" class="request-intro">
          {{ t('已关联本次咨询的订单，无需重新选择。') }}
        </p>
      </template>
      <template v-else>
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
            :label="orderLabel(order)"
            :value="order.id"
            class="support-order-option"
          >
            <div class="order-choice">
              <img
                v-if="order.items?.[0]?.productImage"
                :src="assetUrl(order.items[0].productImage)"
                alt=""
              />
              <span v-else class="order-image-placeholder"
                ><AppIcon name="package" aria-hidden="true"
              /></span>
              <div class="order-choice-content">
                <strong>{{ productNames(order) }}</strong>
                <span
                  >{{ formatMoney(order.totalAmount) }} ·
                  {{ t(ORDER_STATUS[order.status]?.label || order.status) }} ·
                  {{ t('共 {count} 件', { count: quantity(order) }) }}</span
                >
                <small>{{ order.orderNo }} · {{ formatDateTime(order.createdAt) }}</small>
              </div>
            </div>
          </ElOption>
        </ElSelect>
        <div v-if="selectedOrder" class="selected-order">
          <span class="request-intro">{{ t('已选订单') }}</span>
          <div v-for="item in selectedOrder.items" :key="item.id" class="order-choice">
            <img v-if="item.productImage" :src="assetUrl(item.productImage)" alt="" />
            <span v-else class="order-image-placeholder"
              ><AppIcon name="package" aria-hidden="true"
            /></span>
            <div class="order-choice-content">
              <strong>{{ item.productName }}</strong
              ><span>× {{ item.quantity }} · {{ formatMoney(item.unitPrice) }}</span>
            </div>
          </div>
          <p>
            {{ t(ORDER_STATUS[selectedOrder.status]?.label || selectedOrder.status) }} ·
            {{ formatMoney(selectedOrder.totalAmount) }}
          </p>
        </div>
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
      </template>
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
          :disabled="!ticketSubject || !content.trim()"
          >{{ t(handoff ? '确认转人工' : '提交工单') }}</ElButton
        >
      </div>
    </form>
  </ElDialog>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { isAxiosError } from 'axios'
import { ElButton, ElCheckbox, ElDialog, ElInput, ElOption, ElSelect } from 'element-plus'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import { createSupportTicket } from '@/utils/support'
import type { ApiResult, Pagination, OrderWithItems } from '@/types/api'
import { assetUrl, formatMoney, formatDateTime, ORDER_STATUS } from '@/utils/format'
import type { SupportCreate, SupportTicket } from '@/types/support'

const props = defineProps<{
  modelValue: boolean
  conversationId?: string
  initialContent?: string
  initialOrderId?: number
  handoff?: boolean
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
const orders = ref<OrderWithItems[]>([]),
  ordersLoading = ref(false),
  moreOrders = ref(false),
  ordersError = ref('')
const saving = ref(false),
  error = ref(''),
  pending = ref<SupportCreate>()
let ordersPage = 0,
  generation = 0
const selectedOrder = computed(() => orders.value.find((order) => order.id === orderId.value))
const ticketSubject = computed(() =>
  props.handoff ? content.value.trim().split(/\r?\n/)[0]!.slice(0, 120) : subject.value.trim(),
)
const relatedOrderId = computed(() =>
  props.handoff && content.value.trim() !== props.initialContent?.trim()
    ? undefined
    : orderId.value,
)
function productNames(order: OrderWithItems) {
  return (
    order.items?.map((item) => item.productName).join('、') ||
    t('订单 {orderNo}', { orderNo: order.orderNo })
  )
}
function quantity(order: OrderWithItems) {
  return order.items?.reduce((sum, item) => sum + item.quantity, 0) || 0
}
function orderLabel(order: OrderWithItems) {
  return `${productNames(order)} · ${order.orderNo}`
}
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
  if (saving.value || !user.logged || !ticketSubject.value || !content.value.trim()) return
  const current = generation,
    token = user.user?.token
  pending.value ??= {
    requestId: crypto.randomUUID(),
    subject: ticketSubject.value,
    content: content.value.trim(),
    orderId: relatedOrderId.value,
    conversationId: props.handoff || attachContext.value ? props.conversationId : undefined,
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
    content.value = props.handoff ? '' : props.initialContent || ''
    subject.value = ''
    orderId.value = props.handoff ? props.initialOrderId : undefined
    attachContext.value = false
    error.value = ''
    orders.value = []
    ordersPage = 0
    moreOrders.value = false
    if (!props.handoff) void loadOrders()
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
:global(.el-dialog.support-handoff-dialog) {
  --el-dialog-bg-color: #89e9e0;
  --el-text-color-primary: #1d4b45;
  --el-text-color-regular: #285e56;
  --el-text-color-secondary: #426d67;
  --el-fill-color-blank: #f2fffc;
}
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
.support-order-option {
  height: auto;
  padding-top: 0.75rem;
  padding-bottom: 0.75rem;
}
.order-choice {
  display: flex;
  gap: 0.75rem;
  align-items: center;
  min-width: 0;
}
.order-choice img,
.order-image-placeholder {
  width: 44px;
  height: 44px;
  object-fit: cover;
  border-radius: 6px;
  flex-shrink: 0;
}
.order-image-placeholder {
  display: grid;
  place-items: center;
  background: var(--el-fill-color-light);
}
.order-choice-content {
  display: grid;
  gap: 0.25rem;
  min-width: 0;
}
.order-choice-content strong {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.order-choice-content span,
.order-choice-content small {
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.selected-order {
  display: grid;
  gap: 0.75rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  padding: 0.75rem;
}
.selected-order p {
  margin: 0;
}
</style>
