<template>
  <div class="shop-container">
    <h1 class="section-title"><i class="bi bi-receipt"></i>{{ t('我的订单') }}</h1>

    <ElTabs v-model="activeTab" class="status-tabs">
      <ElTabPane v-for="tab in TABS" :key="tab.name" :label="t(tab.label)" :name="tab.name" />
    </ElTabs>

    <div v-loading="loading" class="orders-body">
      <template v-if="orders.length">
        <ElCard v-for="order in orders" :key="order.id" shadow="never" class="order-card">
          <template #header>
            <div class="order-header">
              <span class="text-secondary">{{ formatDateTime(order.createdAt) }}</span>
              <span class="text-secondary">{{ t('订单号：') }}{{ order.orderNo }}</span>
              <ElTag :type="ORDER_STATUS[order.status]?.type ?? 'info'" class="order-status">
                {{
                  isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)
                    ? t('退款待审核')
                    : t(ORDER_STATUS[order.status]?.label ?? order.status)
                }}
              </ElTag>
            </div>
          </template>

          <div class="order-content">
            <!-- 商品名、主图、单价是下单时的快照 -->
            <div class="order-items">
              <button
                v-for="item in order.items"
                :key="item.id"
                type="button"
                class="order-item"
                :title="t('查看商品')"
                :disabled="openingProduct"
                @click="openProduct(item.productId)"
              >
                <ElImage
                  v-if="item.productImage"
                  class="product-image"
                  :src="assetUrl(item.productImage)"
                  fit="cover"
                />
                <div v-else class="product-image image-placeholder">
                  <i class="bi bi-image"></i>
                </div>
                <span class="item-name">{{ item.productName }}</span>
                <span class="text-secondary">
                  {{ formatMoney(item.unitPrice) }} × {{ item.quantity }}
                </span>
              </button>
            </div>

            <div class="order-side">
              <div class="order-payment">
                {{ t('实付') }}
                <span class="price order-amount">{{ formatMoney(order.totalAmount) }}</span>
              </div>
              <div class="order-actions">
                <template v-if="order.status === 'PENDING_PAYMENT'">
                  <ElButton
                    type="primary"
                    size="small"
                    @click="router.push({ name: 'order_pay', params: { id: order.id } })"
                  >
                    {{ t('去支付') }}
                  </ElButton>
                  <ElPopconfirm
                    :title="t('确定取消该订单吗？')"
                    @confirm="changeStatus(order.id, 'cancel')"
                  >
                    <template #reference>
                      <ElButton size="small">{{ t('取消订单') }}</ElButton>
                    </template>
                  </ElPopconfirm>
                </template>
                <ElPopconfirm
                  v-if="order.status === 'SHIPPED'"
                  :title="t('确认已收到商品吗？')"
                  @confirm="changeStatus(order.id, 'confirm')"
                >
                  <template #reference>
                    <ElButton type="primary" size="small">{{ t('确认收货') }}</ElButton>
                  </template>
                </ElPopconfirm>
                <ElButton
                  link
                  type="primary"
                  size="small"
                  @click="router.push({ name: 'order_detail', params: { id: order.id } })"
                >
                  {{ t('订单详情') }}
                </ElButton>
                <ElPopconfirm
                  v-if="isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)"
                  :title="t('撤回退款申请后，订单将恢复正常发货。确定撤回吗？')"
                  @confirm="withdrawRefund(order)"
                >
                  <template #reference>
                    <ElButton
                      size="small"
                      :loading="withdrawingId === order.id"
                      :disabled="withdrawingId !== null"
                    >
                      {{ t('撤回退款申请') }}
                    </ElButton>
                  </template>
                </ElPopconfirm>
              </div>
            </div>
          </div>
          <div v-if="order.refundRequestedAt" class="refund-summary">
            <span>{{ t(refundStatusLabel(order)) }}</span>
            {{ t('退款理由') }}：{{ t(refundReasonLabel(order.refundReason)) }}
            <span>{{ t('申请时间') }}：{{ formatDateTime(order.refundRequestedAt) }}</span>
            <span v-if="order.refundRejectionReason"
              >{{ t('驳回理由') }}：{{ order.refundRejectionReason }}</span
            >
          </div>
        </ElCard>
      </template>

      <ElEmpty v-else-if="!loading" :description="t('暂无相关订单')">
        <ElButton type="primary" @click="router.push({ name: 'products' })">{{
          t('去逛逛')
        }}</ElButton>
      </ElEmpty>
    </div>

    <ElPagination
      v-if="pagination.total > pagination.pageSize"
      v-model:current-page="pagination.currentPage"
      class="page-pagination"
      :page-size="pagination.pageSize"
      :total="pagination.total"
      layout="total, prev, pager, next"
      background
    />
  </div>
</template>

<script setup lang="ts">
import { t } from '@/i18n'
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  ElButton,
  ElCard,
  ElEmpty,
  ElImage,
  ElMessage,
  ElPagination,
  ElPopconfirm,
  ElTabPane,
  ElTabs,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, OrderStatus, OrderWithItems, Pagination, Product } from '@/types/api'
import { ORDER_STATUS, assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import {
  changeOrderStatus,
  isRefundPending,
  refundStatusLabel,
  withdrawOrderRefund,
  type UserOrderAction,
} from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'

const withdrawingId = ref<number | null>(null)
const withdrawRefund = async (order: OrderWithItems) => {
  if (withdrawingId.value !== null) return
  withdrawingId.value = order.id
  try {
    if (await withdrawOrderRefund(order)) await fetchOrders()
  } finally {
    withdrawingId.value = null
  }
}

// 标签页用买家视角的叫法：已支付即「待发货」，已发货即「待收货」
const TABS: { name: OrderStatus | 'ALL'; label: string }[] = [
  { name: 'ALL', label: '全部' },
  { name: 'PENDING_PAYMENT', label: '待支付' },
  { name: 'PAID', label: '待发货' },
  { name: 'SHIPPED', label: '待收货' },
  { name: 'COMPLETED', label: '已完成' },
  { name: 'CANCELLED', label: '已取消' },
  { name: 'REFUNDED', label: '已退款' },
]

const router = useRouter()

const activeTab = ref<OrderStatus | 'ALL'>('ALL')
const loading = ref(false)
const orders = ref<OrderWithItems[]>([])
const openingProduct = ref(false)

const openProduct = async (productId: number) => {
  if (openingProduct.value) return
  openingProduct.value = true
  const originRoute = router.currentRoute.value
  try {
    const { data } = await request.get<ApiResult<{ product: Product }>>(`/product/${productId}`)
    if (router.currentRoute.value !== originRoute) return
    if (!data.status || data.payload.product.status !== 1) {
      ElMessage.warning(t('该商品已经下架'))
      return
    }
    await router.push({ name: 'product_detail', params: { id: productId } })
  } catch {
    if (router.currentRoute.value === originRoute) ElMessage.error(t('加载商品失败'))
  } finally {
    openingProduct.value = false
  }
}

const pagination = reactive({
  currentPage: 1,
  pageSize: 10,
  total: 0,
})

const fetchOrders = async () => {
  loading.value = true
  try {
    const { data } = await request.get<
      ApiResult<{ orders: OrderWithItems[]; pagination: Pagination }>
    >('/order', {
      params: {
        page: pagination.currentPage,
        pageSize: pagination.pageSize,
        status: activeTab.value === 'ALL' ? undefined : activeTab.value,
      },
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '加载订单失败'))
      return
    }
    orders.value = data.payload.orders
    pagination.total = data.payload.pagination.total
  } catch {
    ElMessage.error(t('加载订单失败'))
  } finally {
    loading.value = false
  }
}

watch(() => pagination.currentPage, fetchOrders, { immediate: true })

// 切换标签从第一页查；本来就在第一页时上面的 watch 不会触发，直接查
watch(activeTab, () => {
  if (pagination.currentPage === 1) {
    fetchOrders()
  } else {
    pagination.currentPage = 1
  }
})

const changeStatus = async (id: number, action: UserOrderAction) => {
  if (await changeOrderStatus(id, action)) {
    fetchOrders()
  }
}
</script>

<style lang="scss" scoped>
.status-tabs {
  margin-bottom: 0.5rem;
}

.orders-body {
  min-height: 300px;
}

.order-card {
  margin-bottom: 1rem;

  :deep(.el-card__header) {
    padding: 0.625rem 1.25rem;
    background-color: var(--el-fill-color-lighter);
  }
}

.order-header {
  display: flex;
  align-items: center;
  gap: 1.5rem;
}

.order-status {
  margin-left: auto;
}

.order-content {
  display: flex;
  gap: 1.5rem;
}

.refund-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1.5rem;
  margin-top: 1rem;
  padding-top: 0.75rem;
  border-top: 1px solid var(--el-border-color-lighter);
  color: var(--el-text-color-secondary);
  font-size: 0.875rem;
}

.order-items {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 0.75rem;
  min-width: 0;
}

.order-item {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  width: 100%;
  padding: 0;
  border: none;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--el-fill-color-light);
  }

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 3px;
  }

  &:disabled {
    cursor: wait;
  }
}

.product-image {
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 6px;
}

.item-name {
  flex: 1;
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 0.875rem;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.order-side {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  gap: 0.75rem;
  padding-left: 1.5rem;
  border-left: 1px solid var(--el-border-color-lighter);
  color: var(--el-text-color-regular);
  font-size: 0.875rem;
}

.order-payment {
  white-space: nowrap;
}

.order-amount {
  font-size: 1.125rem;
}

.order-actions {
  display: flex;
  align-items: center;
  gap: 0.5rem;

  .el-button {
    margin: 0;
  }
}

@media (max-width: 768px) {
  .order-content {
    flex-direction: column;
  }

  .order-side {
    flex-wrap: wrap;
    justify-content: flex-end;
    padding: 0.75rem 0 0;
    border-top: 1px solid var(--el-border-color-lighter);
    border-left: none;
  }

  .order-actions {
    flex-wrap: wrap;
    justify-content: flex-end;
  }
}
</style>
