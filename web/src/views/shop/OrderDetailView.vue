<template>
  <div class="shop-container">
    <div class="detail-heading">
      <h1 class="section-title">
        <AppIcon name="receipt" weight="duotone" aria-hidden="true" />{{ t('订单详情') }}
      </h1>
      <ElButton
        :class="{ 'back-to-notifications': fromNotifications }"
        link
        @click="router.push(backTarget)"
      >
        <AppIcon name="arrow-left" class="back-icon" aria-hidden="true" />
        {{
          t(
            fromNotifications
              ? '返回通知页面'
              : route.query.from === 'logistics'
                ? '返回物流查询'
                : '返回我的订单',
          )
        }}
      </ElButton>
    </div>
    <div v-loading="loading" class="detail-body">
      <template v-if="detail">
        <!-- 进度：已取消、已退款的订单没有后续步骤，改为提示条（已退款的订单不会再变，updatedAt 即退款时间） -->
        <ElCard shadow="never" class="detail-card status-card">
          <div class="status-heading">
            <h2>{{ t(buyerOrderStatusLabel(order)) }}</h2>
            <span class="text-secondary">{{ t('订单号：') }}{{ order.orderNo }}</span>
          </div>
          <ElAlert
            v-if="order.status === 'CANCELLED'"
            type="info"
            :title="t('订单已于 {date} 取消', { date: formatDateTime(order.cancelledAt) })"
            :closable="false"
            show-icon
          />
          <ElAlert
            v-else-if="order.status === 'REFUNDED'"
            type="info"
            :title="
              t('订单已于 {date} 退款，{amount} 已原路退回', {
                date: formatDateTime(order.updatedAt),
                amount: formatMoney(order.totalAmount),
              })
            "
            :closable="false"
            show-icon
          />
          <ElAlert
            v-else-if="isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)"
            type="warning"
            :title="t('退款申请已提交，请等待管理员审核')"
            :closable="false"
            show-icon
          />
          <ElAlert
            v-else-if="order.refundStatus === 'REJECTED'"
            type="warning"
            :title="t('退款申请已驳回')"
            :description="order.refundRejectionReason ?? ''"
            :closable="false"
            show-icon
          />
          <ElAlert
            v-else-if="order.refundStatus === 'WITHDRAWN'"
            type="info"
            :title="t('退款申请已撤回')"
            :closable="false"
            show-icon
          />
          <ElSteps v-else :active="activeStep" finish-status="success" align-center>
            <ElStep :title="t('提交订单')" />
            <ElStep :title="t('付款')" />
            <ElStep :title="t('发货')" />
            <ElStep :title="t('确认收货')" />
          </ElSteps>

          <div v-if="hasActions" class="detail-actions">
            <template v-if="order.status === 'PENDING_PAYMENT'">
              <ElPopconfirm :title="t('确定取消该订单吗？')" @confirm="changeStatus('cancel')">
                <template #reference>
                  <ElButton>{{ t('取消订单') }}</ElButton>
                </template>
              </ElPopconfirm>
              <ElButton
                type="primary"
                @click="
                  router.push({ name: 'order_pay', params: { id: order.id }, query: orderQuery })
                "
              >
                {{ t('去支付') }}
              </ElButton>
            </template>
            <ElPopconfirm
              v-if="order.status === 'SHIPPED'"
              :title="t('确认已收到商品吗？')"
              @confirm="changeStatus('confirm')"
            >
              <template #reference>
                <ElButton type="primary">{{ t('确认收货') }}</ElButton>
              </template>
            </ElPopconfirm>
          </div>
        </ElCard>

        <ElCard shadow="never" class="detail-card products-card">
          <template #header
            ><span class="card-title">{{ t('商品与金额') }}</span></template
          >
          <div class="detail-products">
            <RouterLink
              v-for="item in detail.items"
              :key="item.id"
              class="product-cell"
              :to="{ name: 'product_detail', params: { id: item.productId } }"
            >
              <ElImage
                v-if="item.productImage"
                class="product-image"
                :src="assetUrl(item.productImage)"
                fit="cover"
              />
              <div v-else class="product-image image-placeholder">
                <AppIcon name="image" aria-hidden="true" />
              </div>
              <span class="product-name">{{ item.productName }}</span>
              <span class="product-price"
                >{{ formatMoney(item.unitPrice) }} × {{ item.quantity }}</span
              >
            </RouterLink>
          </div>
          <div class="amount-line">
            {{
              t(
                order.status === 'PENDING_PAYMENT'
                  ? '应付金额'
                  : order.status === 'CANCELLED'
                    ? '订单金额'
                    : order.status === 'REFUNDED'
                      ? '退款金额'
                      : '实付',
              )
            }}
            <span class="price total-amount">{{ formatMoney(order.totalAmount) }}</span>
          </div>
        </ElCard>

        <ElCard shadow="never" class="detail-card shipping-card">
          <template #header
            ><span class="card-title">{{ t('发货与收货') }}</span></template
          >
          <div class="shipping-overview">
            <div>
              <p class="shipping-status">
                {{ t(tracking?.statusLabel ?? buyerOrderStatusLabel(order)) }}
              </p>
              <p v-if="tracking" class="text-secondary">{{ t(tracking.summary) }}</p>
              <p v-else-if="order.status === 'PAID'" class="text-secondary">
                {{
                  t(
                    isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)
                      ? '退款申请待审核，订单暂不发货'
                      : '订单已付款，等待商家发货',
                  )
                }}
              </p>
              <p v-if="tracking?.trackingNo" class="text-secondary">
                {{ t('模拟运单号') }}：{{ tracking.trackingNo }}
              </p>
              <p v-if="tracking?.trackingNo" class="text-secondary simulation-hint">
                {{ t('物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺') }}
              </p>
            </div>
            <ElButton
              v-if="order.status === 'SHIPPED' || order.status === 'COMPLETED'"
              class="view-waybill"
              type="primary"
              plain
              @click="
                router.push({ name: 'order_tracking', params: { id: order.id }, query: orderQuery })
              "
            >
              <AppIcon name="truck" aria-hidden="true" />{{ t('查看物流') }}
            </ElButton>
          </div>
          <div class="receiver-info">
            <span class="receiver-label">{{ t('收货信息') }}</span>
            <div>
              <p class="receiver-contact">
                {{ order.receiverName }} <span>{{ order.receiverPhone }}</span>
              </p>
              <p>{{ order.receiverAddress }}</p>
              <p v-if="order.remark" class="text-secondary">
                {{ t('买家备注') }}：{{ order.remark }}
              </p>
            </div>
          </div>
          <details v-if="tracking" class="extra-details" :open="route.hash === '#order-tracking'">
            <summary>{{ t('查看物流轨迹') }}</summary>
            <OrderTrackingCard
              :tracking="tracking"
              :loading="refreshing"
              :error="trackingError"
              @refresh="refreshTracking"
            />
          </details>
        </ElCard>

        <ElCard
          v-if="canRequestRefund(order) || order.refundRequestedAt"
          shadow="never"
          class="detail-card aftersales-card"
        >
          <template #header
            ><span class="card-title">{{ t('售后信息') }}</span></template
          >
          <ElDescriptions v-if="order.refundRequestedAt" :column="1">
            <ElDescriptionsItem v-if="order.refundRequestedAt" :label="t('退款理由')">
              {{ t(refundReasonLabel(order.refundReason)) }}
            </ElDescriptionsItem>
            <ElDescriptionsItem v-if="order.refundRequestedAt" :label="t('申请时间')">
              {{ formatDateTime(order.refundRequestedAt) }}
            </ElDescriptionsItem>
            <ElDescriptionsItem v-if="order.refundRequestedAt" :label="t('退款申请状态')">
              {{ t(refundStatusLabel(order)) }}
            </ElDescriptionsItem>
            <ElDescriptionsItem v-if="order.refundRejectionReason" :label="t('驳回理由')" :span="2">
              {{ order.refundRejectionReason }}
            </ElDescriptionsItem>
            <ElDescriptionsItem v-if="order.refundHandledAt" :label="t('处理时间')">
              {{ formatDateTime(order.refundHandledAt) }}
            </ElDescriptionsItem>
          </ElDescriptions>
          <div
            v-if="
              canRequestRefund(order) ||
              isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)
            "
            class="detail-actions"
          >
            <ElButton v-if="canRequestRefund(order)" type="danger" @click="refundVisible = true">
              {{ t('申请退款') }}
            </ElButton>
            <ElPopconfirm
              v-else
              :title="t('撤回退款申请后，订单将恢复正常发货。确定撤回吗？')"
              @confirm="withdrawRefund"
            >
              <template #reference>
                <ElButton :loading="withdrawing" :disabled="withdrawing">{{
                  t('撤回退款申请')
                }}</ElButton>
              </template>
            </ElPopconfirm>
          </div>
        </ElCard>

        <ElCard shadow="never" class="detail-card records-card">
          <details class="extra-details order-records">
            <summary>{{ t('订单记录') }}</summary>
            <dl class="order-times">
              <template v-for="record in timeRecords" :key="record.label">
                <dt>{{ t(record.label) }}</dt>
                <dd>{{ formatDateTime(record.value) }}</dd>
              </template>
            </dl>
          </details>
        </ElCard>
      </template>

      <ElResult v-else-if="!loading" icon="warning" :title="t('订单不存在')">
        <template #extra>
          <ElButton type="primary" @click="router.push(backTarget)">{{
            t(fromNotifications ? '返回通知页面' : '我的订单')
          }}</ElButton>
        </template>
      </ElResult>
    </div>
    <RefundRequestDialog
      v-model="refundVisible"
      :order="detail?.order ?? null"
      @submitted="fetchDetail"
    />
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { t } from '@/i18n'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDescriptions,
  ElDescriptionsItem,
  ElImage,
  ElMessage,
  ElPopconfirm,
  ElResult,
  ElStep,
  ElSteps,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, Order, OrderItem, OrderStatus, OrderTracking } from '@/types/api'
import { assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import {
  buyerOrderStatusLabel,
  canRequestRefund,
  changeOrderStatus,
  isRefundPending,
  refundStatusLabel,
  withdrawOrderRefund,
  type UserOrderAction,
} from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'
import RefundRequestDialog from '@/components/shop/RefundRequestDialog.vue'
import OrderTrackingCard from '@/components/shop/OrderTrackingCard.vue'

// 各状态已完成的步骤数（ElSteps 的 active）：已完成时 4 步全部打勾
const STEP_BY_STATUS: Record<OrderStatus, number> = {
  PENDING_PAYMENT: 1,
  PAID: 2,
  SHIPPED: 3,
  COMPLETED: 4,
  CANCELLED: 0,
  REFUNDED: 0,
}

const route = useRoute()
const router = useRouter()
const fromNotifications = computed(() => route.query.from === 'notifications')
const orderQuery = computed(() => ({
  ...(typeof route.query.from === 'string' ? { from: route.query.from } : {}),
  ...(typeof route.query.status === 'string' ? { status: route.query.status } : {}),
}))
const backTarget = computed(() => ({
  name: fromNotifications.value
    ? 'notifications'
    : route.query.from === 'logistics'
      ? 'logistics'
      : 'orders',
  query:
    !fromNotifications.value && orderQuery.value.status ? { status: orderQuery.value.status } : {},
}))

const loading = ref(false)
const detail = ref<{ order: Order; items: OrderItem[] } | null>(null)
const tracking = ref<OrderTracking | null>(null)
const refreshing = ref(false)
const trackingError = ref(false)
let requestVersion = 0
let refreshTimer: ReturnType<typeof setInterval> | undefined
const refundVisible = ref(false)
const withdrawing = ref(false)
const withdrawRefund = async () => {
  if (withdrawing.value) return
  withdrawing.value = true
  try {
    if (await withdrawOrderRefund(order.value)) await fetchDetail()
  } finally {
    withdrawing.value = false
  }
}

// 模板里只在 detail 存在时使用
const order = computed(() => detail.value!.order)
const activeStep = computed(() => STEP_BY_STATUS[order.value.status] ?? 0)
// 常用操作在状态卡片，退款操作在独立售后区。
const hasActions = computed(() => ['PENDING_PAYMENT', 'SHIPPED'].includes(order.value.status))

const timeRecords = computed(() =>
  [
    { label: '下单时间', value: order.value.createdAt },
    { label: '付款时间', value: order.value.paidAt },
    { label: '发货时间', value: order.value.shippedAt },
    { label: '完成时间', value: order.value.completedAt },
    { label: '取消时间', value: order.value.cancelledAt },
  ].filter((record) => record.value),
)

const fetchDetail = async (silent = false) => {
  const version = ++requestVersion
  if (silent) refreshing.value = true
  else loading.value = true
  trackingError.value = false
  try {
    const { data } = await request.get<
      ApiResult<{ order: Order; items: OrderItem[]; tracking?: OrderTracking }>
    >(`/order/${route.params.id}`)
    if (version !== requestVersion) return
    if (data.status) {
      detail.value = { order: data.payload.order, items: data.payload.items }
      tracking.value = data.payload.tracking ?? null
      if (!silent && route.hash === '#order-tracking') {
        await nextTick()
        if (version === requestVersion)
          document.getElementById('order-tracking')?.scrollIntoView?.({ block: 'start' })
      }
    } else {
      detail.value = null
      tracking.value = null
    }
  } catch {
    if (version !== requestVersion) return
    if (silent) trackingError.value = true
    else ElMessage.error(t('加载订单失败'))
  } finally {
    if (version === requestVersion) {
      loading.value = false
      refreshing.value = false
    }
  }
}

const refreshTracking = () => {
  if (!loading.value && !refreshing.value) void fetchDetail(true)
}

const changeStatus = async (action: UserOrderAction) => {
  if (await changeOrderStatus(order.value.id, action)) {
    fetchDetail()
  }
}

watch(
  () => route.params.id,
  () => {
    detail.value = null
    tracking.value = null
    void fetchDetail()
  },
  { immediate: true },
)

onMounted(() => {
  refreshTimer = setInterval(() => {
    if (tracking.value?.nextUpdateAt && document.visibilityState === 'visible') refreshTracking()
  }, 60_000)
})
onUnmounted(() => {
  requestVersion++
  if (refreshTimer) clearInterval(refreshTimer)
})
</script>

<style lang="scss" scoped>
.shop-container {
  max-width: 960px;
}
.detail-body {
  min-height: 300px;
}

.status-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.5rem;
  margin-bottom: 1.25rem;
  h2 {
    margin: 0;
    font-size: 1.25rem;
    color: var(--el-text-color-primary);
  }
  > span {
    font-size: 0.8125rem;
    overflow-wrap: anywhere;
  }
}

.detail-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 0.5rem;
  margin-bottom: 1rem;
  .section-title {
    margin-bottom: 0;
  }
}

.back-icon {
  margin-right: 0.25rem;
}

.detail-card {
  margin-bottom: 1rem;
}

.card-title {
  font-weight: 600;
}

.detail-actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.75rem;
  flex-wrap: wrap;
  margin-top: 1.25rem;

  .el-button {
    margin: 0;
  }
}

.product-cell {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  text-decoration: none;
}
.detail-products {
  display: flex;
  flex-direction: column;
  gap: 1rem;
}
.product-price {
  font-size: 0.875rem;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}

.product-image {
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 6px;
}

.product-name {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
  color: var(--el-text-color-primary);

  &:hover {
    color: var(--el-color-primary);
  }
}

.amount-line {
  padding-top: 1rem;
  border-top: 1px solid var(--el-border-color-lighter);
  margin-top: 1rem;
  color: var(--el-text-color-regular);
  font-size: 0.875rem;
  text-align: right;
}

.total-amount {
  font-size: 1.375rem;
  margin-left: 0.5rem;
}
.shipping-overview {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.75rem;
  > div {
    flex: 1;
    min-width: 220px;
  }
  p {
    margin: 0 0 0.4rem;
    font-size: 0.875rem;
  }
  .shipping-status {
    font-weight: 600;
    color: var(--el-text-color-primary);
  }
  .simulation-hint {
    font-size: 0.75rem;
  }
  i {
    margin-right: 0.4rem;
  }
}
.receiver-info {
  display: flex;
  gap: 1rem;
  margin-top: 1rem;
  padding-top: 1rem;
  border-top: 1px solid var(--el-border-color-lighter);
  font-size: 0.875rem;
  color: var(--el-text-color-regular);
  p {
    margin: 0 0 0.4rem;
    overflow-wrap: anywhere;
  }
}
.receiver-label {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
}
.receiver-contact span {
  margin-left: 0.75rem;
}
.extra-details {
  margin-top: 1rem;
  summary {
    width: fit-content;
    cursor: pointer;
    font-size: 0.875rem;
    color: var(--el-color-primary);
  }
  &[open] summary {
    margin-bottom: 1rem;
  }
}
.order-records {
  margin-top: 0;
}
.order-times {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 0.5rem 1.5rem;
  margin: 0;
  font-size: 0.875rem;
  dt {
    color: var(--el-text-color-secondary);
  }
  dd {
    margin: 0;
    color: var(--el-text-color-regular);
  }
}
@media (max-width: 576px) {
  .product-cell {
    display: grid;
    grid-template-columns: 56px minmax(0, 1fr);
    gap: 0.35rem 0.75rem;
  }
  .product-image {
    grid-row: span 2;
  }
  .product-price {
    grid-column: 2;
  }
  .receiver-info {
    flex-direction: column;
    gap: 0.5rem;
  }
  .status-card :deep(.el-step__title) {
    font-size: 0.8125rem;
  }
}
</style>
