<template>
  <ElDrawer
    :model-value="preview.visible"
    :title="t('订单详情')"
    size="min(760px, 100vw)"
    :close-on-click-modal="!reviewVisible"
    :close-on-press-escape="!reviewVisible"
    :show-close="!reviewVisible"
    @update:model-value="!$event && preview.close()"
  >
    <template #header="{ titleId, titleClass }">
      <AdminFormLabel :id="titleId" :class="titleClass" icon="receipt" :label="t('订单详情')" />
    </template>
    <AdminOrderDetails
      :detail="detail"
      :loading="loading"
      :error="error"
      @refresh="loadDetail"
      @review="openReview"
      @tracking="openTracking"
    />
  </ElDrawer>
  <RefundReviewDialog v-model="reviewVisible" :order="reviewOrder" @reviewed="loadDetail" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElDrawer } from 'element-plus'
import { t } from '@/i18n'
import request from '@/utils/request'
import { useAdminOrderPreviewStore } from '@/stores/adminOrderPreview'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import type { ApiResult, Order } from '@/types/api'
import type { AdminOrderDetail } from '@/types/adminOrder'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import AdminOrderDetails from '@/components/admin/AdminOrderDetails.vue'
import RefundReviewDialog from '@/components/admin/RefundReviewDialog.vue'

const preview = useAdminOrderPreviewStore()
const user = useUserStore()
const notifications = useNotificationsStore()
const route = useRoute()
const router = useRouter()
const detail = ref<AdminOrderDetail | null>(null)
const loading = ref(false)
const error = ref('')
const reviewVisible = ref(false)
const reviewOrder = ref<Order | null>(null)
let sequence = 0

const loadDetail = async () => {
  const id = preview.orderId
  if (!preview.visible || id === null || !user.logged || !user.isAdmin) return
  const current = ++sequence
  const token = user.user?.token
  detail.value = null
  error.value = ''
  loading.value = true
  try {
    const { data } = await request.get<ApiResult<AdminOrderDetail>>(`/admin/order/${id}`)
    if (
      current !== sequence ||
      !preview.visible ||
      id !== preview.orderId ||
      token !== user.user?.token
    )
      return
    if (!data.status) {
      error.value = data.payload.message || '加载订单详情失败'
      return
    }
    detail.value = data.payload
  } catch {
    if (current === sequence && token === user.user?.token) error.value = '加载订单详情失败'
  } finally {
    if (current === sequence) loading.value = false
  }
}
const openReview = (order: Order) => {
  reviewOrder.value = { ...order }
  reviewVisible.value = true
}
const openTracking = (id: number) => {
  preview.close()
  void router.push({ name: 'admin_order_tracking', params: { id } })
}
watch(
  [() => preview.visible, () => preview.orderId],
  () => {
    sequence++
    detail.value = null
    error.value = ''
    loading.value = false
    reviewVisible.value = false
    reviewOrder.value = null
    if (preview.visible) void loadDetail()
  },
  { immediate: true },
)
watch(
  () => notifications.orderRevision,
  () => {
    if (preview.visible) void loadDetail()
  },
)
watch(
  () => route.fullPath,
  () => preview.close(),
)
onBeforeUnmount(() => {
  sequence++
  preview.close()
})
</script>
