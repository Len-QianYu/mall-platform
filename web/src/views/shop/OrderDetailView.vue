<template>
  <div class="shop-container">
    <div class="detail-heading">
      <h1 class="section-title"><i class="bi bi-receipt"></i>{{ t('订单详情') }}</h1>
      <ElButton
        :class="{ 'back-to-notifications': fromNotifications }"
        link
        @click="router.push(backTarget)"
      >
        <i class="bi bi-arrow-left back-icon" aria-hidden="true"></i>
        {{ t(fromNotifications ? '返回通知页面' : '返回我的订单') }}
      </ElButton>
    </div>
    <div v-loading="loading" class="detail-body">
      <template v-if="detail">
        <!-- 进度：已取消、已退款的订单没有后续步骤，改为提示条（已退款的订单不会再变，updatedAt 即退款时间） -->
        <ElCard shadow="never" class="detail-card">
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
            <ElStep :title="t('提交订单')" :description="t(formatDateTime(order.createdAt))" />
            <ElStep :title="t('付款')" :description="t(stepTime(order.paidAt))" />
            <ElStep :title="t('发货')" :description="t(stepTime(order.shippedAt))" />
            <ElStep :title="t('确认收货')" :description="t(stepTime(order.completedAt))" />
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
                @click="router.push({ name: 'order_pay', params: { id: order.id } })"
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

        <ElCard shadow="never" class="detail-card">
          <ElDescriptions :column="2" border>
            <ElDescriptionsItem :label="t('订单号')">{{ order.orderNo }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('状态')">
              <ElTag :type="ORDER_STATUS[order.status]?.type ?? 'info'">
                {{
                  isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)
                    ? t('退款待审核')
                    : t(ORDER_STATUS[order.status]?.label ?? order.status)
                }}
              </ElTag>
            </ElDescriptionsItem>
            <ElDescriptionsItem :label="t('收货人')">{{ order.receiverName }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('联系电话')">{{
              order.receiverPhone
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('收货地址')" :span="2">
              {{ order.receiverAddress }}
            </ElDescriptionsItem>
            <ElDescriptionsItem :label="t('买家备注')" :span="2">
              {{ order.remark || '-' }}
            </ElDescriptionsItem>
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

        <ElCard shadow="never" class="detail-card">
          <template #header
            ><span class="card-title">{{ t('商品明细') }}</span></template
          >
          <!-- 商品名、主图、单价是下单时的快照；商品已下架时链接会显示「商品不存在或已下架」 -->
          <ElTable :data="detail.items">
            <ElTableColumn :label="t('商品')" min-width="280">
              <template #default="{ row }">
                <RouterLink
                  class="product-cell"
                  :to="{ name: 'product_detail', params: { id: row.productId } }"
                >
                  <ElImage
                    v-if="row.productImage"
                    class="product-image"
                    :src="assetUrl(row.productImage)"
                    fit="cover"
                  />
                  <div v-else class="product-image image-placeholder">
                    <i class="bi bi-image"></i>
                  </div>
                  <span class="product-name">{{ row.productName }}</span>
                </RouterLink>
              </template>
            </ElTableColumn>
            <ElTableColumn :label="t('单价')" width="120">
              <template #default="{ row }">{{ formatMoney(row.unitPrice) }}</template>
            </ElTableColumn>
            <ElTableColumn prop="quantity" :label="t('数量')" width="80" />
            <ElTableColumn :label="t('小计')" width="120">
              <template #default="{ row }">{{
                formatMoney(row.unitPrice * row.quantity)
              }}</template>
            </ElTableColumn>
          </ElTable>
          <div class="amount-line">
            {{ t('实付金额：')
            }}<span class="price total-amount">{{ formatMoney(order.totalAmount) }}</span>
          </div>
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
import { t } from '@/i18n'
import { computed, onMounted, ref } from 'vue'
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
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, Order, OrderItem, OrderStatus } from '@/types/api'
import { ORDER_STATUS, assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import {
  canRequestRefund,
  changeOrderStatus,
  isRefundPending,
  refundStatusLabel,
  withdrawOrderRefund,
  type UserOrderAction,
} from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'
import RefundRequestDialog from '@/components/shop/RefundRequestDialog.vue'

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
const backTarget = computed(() => ({ name: fromNotifications.value ? 'notifications' : 'orders' }))

const loading = ref(false)
const detail = ref<{ order: Order; items: OrderItem[] } | null>(null)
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
// 进度卡片保留待支付操作和确认收货，退款申请放在订单信息卡片右下方。
const hasActions = computed(() => ['PENDING_PAYMENT', 'SHIPPED'].includes(order.value.status))

// 还没走到的步骤不显示时间
const stepTime = (value: string | null) => (value ? formatDateTime(value) : '')

const fetchDetail = async () => {
  loading.value = true
  try {
    const { data } = await request.get<ApiResult<{ order: Order; items: OrderItem[] }>>(
      `/order/${route.params.id}`,
    )
    if (data.status) {
      detail.value = { order: data.payload.order, items: data.payload.items }
    }
  } catch {
    ElMessage.error(t('加载订单失败'))
  } finally {
    loading.value = false
  }
}

const changeStatus = async (action: UserOrderAction) => {
  if (await changeOrderStatus(order.value.id, action)) {
    fetchDetail()
  }
}

onMounted(fetchDetail)
</script>

<style lang="scss" scoped>
.detail-body {
  min-height: 300px;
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

.product-image {
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 6px;
}

.product-name {
  color: var(--el-text-color-primary);

  &:hover {
    color: var(--el-color-primary);
  }
}

.amount-line {
  margin-top: 1rem;
  color: var(--el-text-color-regular);
  font-size: 0.875rem;
  text-align: right;
}

.total-amount {
  font-size: 1.375rem;
}
</style>
