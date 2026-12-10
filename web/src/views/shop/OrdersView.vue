<template>
  <div class="shop-container" :class="{ 'logistics-page': trackingOnly }">
    <div class="orders-heading">
      <h1 class="section-title">
        <AppIcon
          :name="trackingOnly ? 'truck' : 'receipt'"
          weight="duotone"
          :class="trackingOnly ? 'icon-tone-info' : 'icon-tone-primary'"
          aria-hidden="true"
        />{{ t(trackingOnly ? '物流查询' : '我的订单') }}
      </h1>
      <ElButton
        v-if="trackingOnly"
        class="back-to-orders"
        size="small"
        @click="router.push({ name: 'orders' })"
      >
        <AppIcon name="arrow-left" aria-hidden="true" />{{ t('查看全部订单') }}
      </ElButton>
    </div>
    <p v-if="trackingOnly" class="tracking-intro text-secondary">
      {{ t('查看已发货和已完成订单的物流') }}
    </p>

    <div class="orders-toolbar">
      <ElTabs v-model="activeTab" class="status-tabs" :aria-label="t('订单状态筛选')">
        <ElTabPane v-for="tab in tabs" :key="tab.name" :label="t(tab.label)" :name="tab.name" />
      </ElTabs>
      <ElDropdown v-if="!trackingOnly" trigger="click" @command="selectMoreStatus">
        <ElButton class="more-status" text :type="moreTab ? 'primary' : 'default'">
          {{ t(moreTab?.label ?? '更多') }}<AppIcon name="caret-down" aria-hidden="true" />
        </ElButton>
        <template #dropdown>
          <ElDropdownMenu>
            <ElDropdownItem v-for="tab in moreTabs" :key="tab.name" :command="tab.name">
              {{ t(tab.label) }}
            </ElDropdownItem>
          </ElDropdownMenu>
        </template>
      </ElDropdown>
      <div class="order-toolbar-actions">
        <span class="order-count">{{ t('共 {count} 笔订单', { count: pagination.total }) }}</span>
        <ElButton
          class="refresh-orders"
          :size="trackingOnly ? 'small' : 'default'"
          :text="!trackingOnly"
          :loading="loading"
          :aria-label="t(trackingOnly ? '刷新物流' : '刷新订单')"
          :title="t(trackingOnly ? '刷新物流' : '刷新订单')"
          @click="refreshOrders"
        >
          <AppIcon name="arrow-clockwise" aria-hidden="true" />
          <span v-if="trackingOnly">{{ t('刷新物流') }}</span>
        </ElButton>
      </div>
    </div>

    <div v-loading="loading" class="orders-body">
      <template v-if="orders.length">
        <ElCard v-for="order in orders" :key="order.id" shadow="never" class="order-card">
          <template #header>
            <div class="order-header">
              <div class="order-identity">
                <span class="order-number">{{ t('订单号：') }}{{ order.orderNo }}</span>
                <time class="order-date" :datetime="order.createdAt">{{
                  formatDateTime(order.createdAt)
                }}</time>
              </div>
              <ElTag :type="ORDER_STATUS[order.status]?.type ?? 'info'" class="order-status">
                {{ t(buyerOrderStatusLabel(order)) }}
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
                  <AppIcon name="image" aria-hidden="true" />
                </div>
                <span class="item-name">{{ item.productName }}</span>
                <span class="text-secondary item-price">
                  {{ formatMoney(item.unitPrice) }} × {{ item.quantity }}
                </span>
              </button>
            </div>
          </div>

          <div class="order-side">
            <div class="order-payment">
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
              <span class="price order-amount">{{ formatMoney(order.totalAmount) }}</span>
            </div>
            <div class="order-actions">
              <ElButton
                v-if="trackingOnly"
                class="order-details-link"
                size="small"
                @click="openOrder(order.id, 'order_detail')"
              >
                {{ t('订单详情') }}
              </ElButton>
              <template v-if="order.status === 'PENDING_PAYMENT'">
                <ElButton type="primary" size="small" @click="openOrder(order.id, 'order_pay')">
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
                  <ElButton
                    class="confirm-receipt"
                    :type="trackingOnly ? 'default' : 'primary'"
                    size="small"
                    >{{ t('确认收货') }}</ElButton
                  >
                </template>
              </ElPopconfirm>
              <ElButton
                v-if="order.status === 'SHIPPED' || order.status === 'COMPLETED'"
                class="order-tracking-link"
                :plain="!trackingOnly"
                type="primary"
                size="small"
                @click="openOrder(order.id, 'order_tracking')"
              >
                <AppIcon name="truck" v-if="trackingOnly" aria-hidden="true" />
                {{ t('查看物流') }}
              </ElButton>
              <ElButton
                v-if="!trackingOnly"
                class="order-details-link"
                link
                type="primary"
                size="small"
                @click="openOrder(order.id, 'order_detail')"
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

      <ElEmpty
        v-else-if="!loading"
        :description="t(trackingOnly ? '暂无可查询的物流订单' : '暂无相关订单')"
      >
        <ElButton
          type="primary"
          :size="trackingOnly ? 'small' : 'default'"
          @click="router.push({ name: trackingOnly ? 'orders' : 'products' })"
          >{{ t(trackingOnly ? '查看全部订单' : '去逛逛') }}</ElButton
        >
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
import AppIcon from '@/components/AppIcon.vue'
import { t } from '@/i18n'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElButton,
  ElCard,
  ElDropdown,
  ElDropdownItem,
  ElDropdownMenu,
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
  buyerOrderStatusLabel,
  changeOrderStatus,
  isRefundPending,
  refundStatusLabel,
  withdrawOrderRefund,
  type UserOrderAction,
} from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'

const props = withDefaults(defineProps<{ trackingOnly?: boolean }>(), { trackingOnly: false })
const route = useRoute()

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
  { name: 'ALL', label: '全部订单' },
  { name: 'PENDING_PAYMENT', label: '待支付' },
  { name: 'PAID', label: '待发货' },
  { name: 'SHIPPED', label: '待收货' },
  { name: 'COMPLETED', label: '已完成' },
  { name: 'CANCELLED', label: '已取消' },
  { name: 'REFUNDED', label: '已退款' },
]
const tabs = computed(() =>
  props.trackingOnly
    ? TABS.filter((tab) => tab.name === 'SHIPPED' || tab.name === 'COMPLETED')
    : TABS.slice(0, 5),
)
const moreTabs = TABS.slice(5)
const moreTab = computed(() => moreTabs.find((tab) => tab.name === activeTab.value))
const selectMoreStatus = (status: string) => {
  if (moreTabs.some((tab) => tab.name === status)) activeTab.value = status as OrderStatus
}

const router = useRouter()

const activeTab = computed<OrderStatus | 'ALL'>({
  get: () => {
    if (props.trackingOnly) return route.query.status === 'COMPLETED' ? 'COMPLETED' : 'SHIPPED'
    return TABS.find((tab) => tab.name === route.query.status)?.name ?? 'ALL'
  },
  set: (status) => {
    void router.replace({
      query: { ...route.query, status: status === 'ALL' ? undefined : status },
    })
  },
})
const openOrder = (id: number, name: 'order_detail' | 'order_pay' | 'order_tracking') =>
  router.push({
    name,
    params: { id },
    query: { from: props.trackingOnly ? 'logistics' : 'orders', status: activeTab.value },
  })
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
let querySequence = 0

const fetchOrders = async () => {
  const sequence = ++querySequence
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
    if (sequence !== querySequence) return
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '加载订单失败'))
      return
    }
    orders.value = data.payload.orders
    pagination.total = data.payload.pagination.total
  } catch {
    if (sequence === querySequence) ElMessage.error(t('加载订单失败'))
  } finally {
    if (sequence === querySequence) loading.value = false
  }
}
const refreshOrders = () => {
  if (!loading.value) void fetchOrders()
}

watch(
  activeTab,
  () => {
    pagination.currentPage = 1
    orders.value = []
  },
  { flush: 'sync' },
)
watch([() => pagination.currentPage, activeTab], fetchOrders, { immediate: true })
onBeforeUnmount(() => {
  querySequence++
})

const changeStatus = async (id: number, action: UserOrderAction) => {
  if (await changeOrderStatus(id, action)) {
    fetchOrders()
  }
}
</script>

<style lang="scss" scoped>
.status-tabs {
  flex: 1;
  min-width: 260px;
  margin-bottom: 0;
  :deep(.el-tabs__header) {
    margin: 0;
  }
  :deep(.el-tabs__nav-wrap::after) {
    display: none;
  }
  :deep(.el-tabs__item) {
    padding: 0 16px;
  }
}
.orders-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.75rem;
  padding: 0.25rem 1rem;
  margin-bottom: 1rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.order-toolbar-actions {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}
.more-status i {
  margin-left: 0.4rem;
}
.order-toolbar-actions {
  margin-left: auto;
}
.order-count {
  font-size: 0.8125rem;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}
.orders-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 1rem;
  margin-bottom: 1rem;
  .section-title {
    margin-bottom: 0;
  }
}
.tracking-intro {
  margin: 0 0 1rem;
}

.orders-body {
  min-height: 300px;
}

.order-card {
  margin-bottom: 1rem;

  :deep(.el-card__header) {
    padding: 0.875rem 1.25rem;
    background-color: var(--el-fill-color-lighter);
  }
}

.order-header {
  display: flex;
  align-items: center;
  gap: 1rem;
}
.order-identity {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  flex: 1;
  gap: 0.5rem 1.25rem;
  min-width: 0;
}
.order-number {
  color: var(--el-text-color-regular);
  font-size: 0.8125rem;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.order-date {
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
  white-space: nowrap;
}

.order-status {
  margin-left: auto;
}

.order-content {
  min-width: 0;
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
  width: 64px;
  height: 64px;
  border-radius: 6px;
}

.item-name {
  flex: 1;
  overflow: hidden;
  color: var(--el-text-color-primary);
  font-size: 0.875rem;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  white-space: normal;
  overflow-wrap: anywhere;
}
.item-price {
  flex-shrink: 0;
  white-space: nowrap;
  font-size: 0.8125rem;
}

.order-side {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  margin-top: 1rem;
  padding-top: 1rem;
  border-top: 1px solid var(--el-border-color-lighter);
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

.logistics-page {
  .back-to-orders,
  .refresh-orders,
  .order-tracking-link {
    i {
      margin-right: 0.25rem;
    }
  }

  .order-actions {
    flex-wrap: wrap;
    justify-content: flex-end;
    gap: 0.375rem;
  }
}

@media (max-width: 768px) {
  .orders-toolbar {
    padding: 0.625rem 0.75rem;
    gap: 0.5rem;
  }
  .order-header {
    align-items: flex-start;
  }
  .order-identity {
    align-items: flex-start;
    flex-direction: column;
    gap: 0.3rem;
  }

  .order-side {
    flex-wrap: wrap;
    padding-top: 0.75rem;
  }
  .order-payment {
    margin-right: auto;
  }

  .order-actions {
    flex-wrap: wrap;
    justify-content: flex-end;
  }
}
</style>
