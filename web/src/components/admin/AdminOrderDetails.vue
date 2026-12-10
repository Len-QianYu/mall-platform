<template>
  <div v-loading="loading" class="detail-body">
    <template v-if="detail">
      <section class="order-detail-section order-overview">
        <div class="order-section-heading">
          <h3 class="detail-subtitle">{{ t('订单概览') }}</h3>
          <ElTag :type="ORDER_STATUS[detail.order.status]?.type ?? 'info'">
            {{
              isRefundPending(
                detail.order.status,
                detail.order.refundRequestedAt,
                detail.order.refundStatus,
              )
                ? t('退款待审核')
                : t(ORDER_STATUS[detail.order.status]?.label ?? detail.order.status)
            }}
          </ElTag>
        </div>
        <div class="order-overview-grid">
          <div>
            <span>{{ t('订单号') }}</span
            ><strong class="detail-order-number">{{ detail.order.orderNo }}</strong>
          </div>
          <div>
            <span>{{ t('订单金额') }}</span
            ><strong class="price">{{ formatMoney(detail.order.totalAmount) }}</strong>
          </div>
          <div>
            <span>{{ t('用户 ID') }}</span
            ><strong>{{ detail.order.userId }}</strong>
          </div>
        </div>
      </section>

      <section class="order-detail-section order-receiver">
        <ElCard shadow="never" class="shipping-details-card">
          <template #header>
            <h3 class="detail-subtitle shipping-card-title">{{ t('收货信息') }}</h3>
          </template>
          <div class="shipping-items order-products">
            <ElTable :data="detail.items" border>
              <ElTableColumn :label="t('商品')" min-width="220">
                <template #default="{ row }">
                  <div class="product-cell">
                    <ElImage
                      v-if="row.productImage"
                      class="product-image"
                      :src="assetUrl(row.productImage)"
                      fit="cover"
                    />
                    <div v-else class="product-image image-placeholder">
                      <AppIcon name="image" aria-hidden="true" />
                    </div>
                    <span>{{ row.productName }}</span>
                  </div>
                </template>
              </ElTableColumn>
              <ElTableColumn :label="t('单价')" width="100" align="right">
                <template #default="{ row }">{{ formatMoney(row.unitPrice) }}</template>
              </ElTableColumn>
              <ElTableColumn prop="quantity" :label="t('数量')" width="70" align="center" />
              <ElTableColumn :label="t('小计')" width="110" align="right">
                <template #default="{ row }">{{
                  formatMoney(row.unitPrice * row.quantity)
                }}</template>
              </ElTableColumn>
            </ElTable>
          </div>

          <dl class="shipping-recipient">
            <div>
              <dt>{{ t('收货人') }}</dt>
              <dd>{{ detail.order.receiverName }}</dd>
            </div>
            <div>
              <dt>{{ t('联系电话') }}</dt>
              <dd>{{ detail.order.receiverPhone }}</dd>
            </div>
            <div class="shipping-address">
              <dt>{{ t('收货地址') }}</dt>
              <dd>{{ detail.order.receiverAddress }}</dd>
            </div>
            <div class="shipping-address shipping-remark">
              <dt>{{ t('买家备注') }}</dt>
              <dd>{{ detail.order.remark || '-' }}</dd>
            </div>
          </dl>

          <div class="shipping-timestamps order-timestamps">
            <dl class="shipping-times-grid">
              <div>
                <dt>{{ t('下单时间') }}</dt>
                <dd>{{ formatDateTime(detail.order.createdAt) }}</dd>
              </div>
              <div>
                <dt>{{ t('支付时间') }}</dt>
                <dd>{{ formatDateTime(detail.order.paidAt) }}</dd>
              </div>
              <div>
                <dt>{{ t('发货时间') }}</dt>
                <dd>{{ formatDateTime(detail.order.shippedAt) }}</dd>
              </div>
              <div>
                <dt>{{ t('完成时间') }}</dt>
                <dd>{{ formatDateTime(detail.order.completedAt) }}</dd>
              </div>
              <div v-if="detail.order.cancelledAt">
                <dt>{{ t('取消时间') }}</dt>
                <dd>{{ formatDateTime(detail.order.cancelledAt) }}</dd>
              </div>
            </dl>
          </div>
        </ElCard>
      </section>

      <section
        v-if="detail.order.refundRequestedAt || detail.order.status === 'REFUNDED'"
        class="order-detail-section order-after-sales"
      >
        <div class="order-section-heading">
          <h3 class="detail-subtitle">{{ t('售后信息') }}</h3>
        </div>
        <ElDescriptions :column="2" border>
          <ElDescriptionsItem v-if="detail.order.refundRequestedAt" :label="t('退款申请状态')">{{
            t(refundStatusLabel(detail.order))
          }}</ElDescriptionsItem>
          <ElDescriptionsItem v-if="detail.order.refundRequestedAt" :label="t('退款理由')">{{
            t(refundReasonLabel(detail.order.refundReason))
          }}</ElDescriptionsItem>
          <ElDescriptionsItem v-if="detail.order.refundRequestedAt" :label="t('退款申请时间')">{{
            formatDateTime(detail.order.refundRequestedAt)
          }}</ElDescriptionsItem>
          <ElDescriptionsItem v-if="detail.order.refundHandledAt" :label="t('处理时间')">{{
            formatDateTime(detail.order.refundHandledAt)
          }}</ElDescriptionsItem>
          <ElDescriptionsItem
            v-if="detail.order.refundRejectionReason"
            :label="t('驳回理由')"
            :span="2"
            >{{ detail.order.refundRejectionReason }}</ElDescriptionsItem
          >
          <ElDescriptionsItem
            v-if="detail.order.status === 'REFUNDED'"
            :label="t('退款时间')"
            :span="2"
            >{{ formatDateTime(detail.order.updatedAt) }}</ElDescriptionsItem
          >
        </ElDescriptions>
        <div
          v-if="
            isRefundPending(
              detail.order.status,
              detail.order.refundRequestedAt,
              detail.order.refundStatus,
            )
          "
          class="refund-review-actions"
        >
          <ElButton type="warning" :disabled="processing" @click="emit('review', detail.order)">
            <AdminFormLabel icon="clipboard-text" :label="t('审核退款')" />
          </ElButton>
        </div>
      </section>
      <section class="order-detail-section order-logistics">
        <OrderTrackingCard
          :tracking="detail.tracking ?? null"
          :loading="loading"
          :error="false"
          horizontal
          title="物流轨迹"
          @refresh="emit('refresh')"
        />
        <div
          v-if="detail.order.status === 'SHIPPED' || detail.order.status === 'COMPLETED'"
          class="detail-tracking-actions"
        >
          <ElButton
            class="admin-waybill-detail"
            type="primary"
            plain
            @click="emit('tracking', detail.order.id)"
          >
            <AdminFormLabel icon="truck" :label="t('查看运单详情')" />
          </ElButton>
        </div>
      </section>
    </template>
    <div v-if="error" class="order-detail-error" role="alert">
      <p>{{ t(error) }}</p>
      <ElButton @click="emit('refresh')">{{ t('重新加载') }}</ElButton>
    </div>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import {
  ElButton,
  ElCard,
  ElDescriptions,
  ElDescriptionsItem,
  ElImage,
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
} from 'element-plus'
import { t } from '@/i18n'
import type { AdminOrderDetail } from '@/types/adminOrder'
import type { Order } from '@/types/api'
import { ORDER_STATUS, assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import { isRefundPending, refundStatusLabel } from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import OrderTrackingCard from '@/components/shop/OrderTrackingCard.vue'

withDefaults(
  defineProps<{
    detail: AdminOrderDetail | null
    loading: boolean
    error?: string
    processing?: boolean
  }>(),
  { error: '', processing: false },
)
const emit = defineEmits<{ refresh: []; review: [order: Order]; tracking: [id: number] }>()
</script>

<style lang="scss" scoped>
.detail-body {
  min-height: 200px;
}

.refund-review-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 0.75rem;
}
.detail-tracking-actions {
  text-align: right;
  margin-top: -0.75rem;
}
.order-detail-error {
  padding: 2rem 0;
  text-align: center;
  color: var(--el-color-danger);
}

.detail-subtitle {
  margin: 0 0 0.75rem;
  color: var(--el-text-color-primary);
  font-size: 1rem;
  font-weight: 600;
}

.order-detail-section + .order-detail-section {
  margin-top: 1rem;
}
.order-overview,
.shipping-details-card,
.order-logistics :deep(.tracking-card) {
  --el-text-color-primary: #173653;
  --el-text-color-regular: #234762;
  --el-text-color-secondary: #47627a;
  color: var(--el-text-color-primary);
}
.order-overview {
  padding: 1rem;
  border-radius: 8px;
  background: #b7f4ec;
}
.shipping-details-card {
  --el-card-bg-color: #9fd4fd;
  background: #9fd4fd;
}
.shipping-details-card :deep(.el-table) {
  --el-table-bg-color: #9fd4fd;
  --el-table-tr-bg-color: #9fd4fd;
  --el-table-header-bg-color: #9fd4fd;
  --el-table-row-hover-bg-color: #b8dfff;
  --el-table-text-color: #173653;
  --el-table-header-text-color: #234762;
}
.order-logistics :deep(.tracking-card) {
  --el-card-bg-color: #c3e7fe;
  background: #c3e7fe;
}
.order-section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  margin-bottom: 0.75rem;
  .detail-subtitle {
    margin-bottom: 0;
  }
}
.order-overview-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 1fr) minmax(0, 1fr);
  gap: 1.25rem;
  padding: 0;
  border-radius: 8px;
  background: transparent;
  span {
    display: block;
    margin-bottom: 0.4rem;
    color: var(--el-text-color-secondary);
    font-size: 0.8125rem;
  }
  strong {
    overflow-wrap: anywhere;
  }
}
.detail-order-number {
  font-variant-numeric: tabular-nums;
}
.shipping-card-title {
  margin-bottom: 0;
}
.shipping-details-card :deep(.el-card__header) {
  padding: 0.75rem 1rem;
}
.shipping-details-card :deep(.el-card__body) {
  padding: 0.875rem 1rem;
}
.shipping-recipient,
.shipping-times-grid {
  display: grid;
  margin: 0;
  dt {
    color: var(--el-text-color-secondary);
    font-size: 0.8125rem;
  }
  dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  > div {
    display: grid;
    grid-template-columns: 4.5rem minmax(0, 1fr);
    align-items: baseline;
    gap: 0.5rem;
  }
}
.shipping-recipient {
  margin-top: 0.875rem;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.5rem 1.25rem;
  .shipping-address {
    grid-column: 1 / -1;
  }
  > div:not(.shipping-remark) dd {
    font-weight: 500;
  }
  .shipping-remark dd {
    color: var(--el-text-color-regular);
  }
}
.shipping-items {
  margin-top: 0;
}
.shipping-timestamps {
  margin-top: 0.75rem;
  padding-top: 0.75rem;
  border-top: 1px solid var(--el-border-color-lighter);
}
.shipping-times-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.5rem 1.25rem;
  dd {
    font-size: 0.8125rem;
    font-variant-numeric: tabular-nums;
  }
}
@media (max-width: 600px) {
  .shipping-recipient {
    grid-template-columns: minmax(0, 1fr);
  }
  .shipping-times-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .order-overview-grid {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    > div:first-child {
      grid-column: 1 / -1;
    }
  }
}

.product-cell {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}

.product-image {
  flex-shrink: 0;
  width: 40px;
  height: 40px;
  border-radius: 6px;
}

.image-placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  background-color: var(--el-fill-color-light);
  color: var(--el-text-color-placeholder);
}
</style>
