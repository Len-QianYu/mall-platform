<template>
  <div class="page-heading">
    <h1 class="page-title">{{ t('订单管理') }}</h1>
    <ElButton
      v-if="fromNotifications"
      class="back-to-notifications"
      type="primary"
      plain
      @click="returnToNotifications"
    >
      <AdminFormLabel icon="arrow-left" :label="t('返回通知页面')" />
    </ElButton>
  </div>

  <ElCard shadow="never">
    <!-- 筛选 -->
    <ElForm :model="filter" inline class="filter-form" @submit.prevent="search">
      <ElFormItem :label="t('关键字')">
        <ElInput
          v-model="filter.keyword"
          :placeholder="t('订单号 / 收货人 / 手机号')"
          clearable
          style="width: 16rem"
        >
          <template #prefix><i class="bi bi-search"></i></template>
        </ElInput>
      </ElFormItem>
      <ElFormItem :label="t('状态')">
        <ElSelect v-model="filter.status" :placeholder="t('全部')" clearable style="width: 8rem">
          <ElOption
            v-for="(item, code) in ORDER_STATUS"
            :key="code"
            :label="t(item.label)"
            :value="code"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem>
        <ElCheckbox v-model="filter.refundPending">{{ t('只看待审核退款') }}</ElCheckbox>
      </ElFormItem>
      <ElFormItem>
        <ElButton type="primary" native-type="submit">
          <AdminFormLabel icon="search" :label="t('查询')" />
        </ElButton>
        <ElButton @click="resetFilter">
          <AdminFormLabel icon="arrow-counterclockwise" :label="t('重置')" />
        </ElButton>
      </ElFormItem>
    </ElForm>

    <ElTable v-loading="loading" :data="orders" border stripe class="orders-table">
      <ElTableColumn prop="orderNo" :label="t('订单号')" min-width="98" class-name="order-number" />
      <ElTableColumn :label="t('收货人')" min-width="90">
        <template #default="{ row }">
          <div>{{ row.receiverName }}</div>
          <div class="text-secondary">{{ row.receiverPhone }}</div>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('订单金额')" min-width="78" align="right">
        <template #default="{ row }">{{ formatMoney(row.totalAmount) }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('状态')" min-width="84" align="center">
        <template #default="{ row }">
          <ElTag :type="ORDER_STATUS[row.status]?.type ?? 'info'">
            {{
              isRefundPending(row.status, row.refundRequestedAt, row.refundStatus)
                ? t('退款待审核')
                : t(ORDER_STATUS[row.status]?.label ?? row.status)
            }}
          </ElTag>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('下单时间')" min-width="84" class-name="order-time">
        <template #default="{ row }">
          <time :datetime="row.createdAt">
            <span>{{ formatDateTime(row.createdAt).slice(0, 11) }}</span>
            <span class="text-secondary">{{ formatDateTime(row.createdAt).slice(11) }}</span>
          </time>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('退款理由')" min-width="80">
        <template #default="{ row }">{{ t(refundReasonLabel(row.refundReason)) }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('退款申请时间')" min-width="84" class-name="order-time">
        <template #default="{ row }">
          <time v-if="row.refundRequestedAt" :datetime="row.refundRequestedAt">
            <span>{{ formatDateTime(row.refundRequestedAt).slice(0, 11) }}</span>
            <span class="text-secondary">{{
              formatDateTime(row.refundRequestedAt).slice(11)
            }}</span>
          </time>
          <span v-else>-</span>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('操作')" min-width="138" header-align="center" align="center">
        <template #default="{ row }">
          <div class="order-actions">
            <ElButton size="small" plain type="primary" @click="openDetail(row.id)">
              <AdminFormLabel icon="eye" :label="t('详情')" />
            </ElButton>
            <ElButton
              v-if="row.status === 'SHIPPED' || row.status === 'COMPLETED'"
              class="admin-view-tracking"
              size="small"
              plain
              type="primary"
              @click="openTracking(row.id)"
            >
              <AdminFormLabel icon="truck" :label="t('查看物流')" />
            </ElButton>
            <!-- 退款待审核时暂停发货 -->
            <ElPopconfirm
              v-if="
                row.status === 'PAID' &&
                !isRefundPending(row.status, row.refundRequestedAt, row.refundStatus)
              "
              :title="t('确定该订单已发货吗？')"
              @confirm="changeStatus(row.id, 'ship')"
            >
              <template #reference>
                <ElButton
                  size="small"
                  plain
                  type="success"
                  :loading="processingId === row.id"
                  :disabled="processingId !== null"
                >
                  {{ t('发货') }}
                </ElButton>
              </template>
            </ElPopconfirm>
            <!-- 只有待支付的订单能直接取消；已支付、未发货的走退款（已发货的要先退货，暂不支持） -->
            <ElPopconfirm
              v-if="row.status === 'PENDING_PAYMENT'"
              :title="t('确定取消该订单吗？')"
              @confirm="changeStatus(row.id, 'cancel')"
            >
              <template #reference>
                <ElButton
                  size="small"
                  plain
                  type="danger"
                  :loading="processingId === row.id"
                  :disabled="processingId !== null"
                >
                  <AdminFormLabel icon="x-lg" :label="t('取消')" />
                </ElButton>
              </template>
            </ElPopconfirm>
            <ElButton
              v-if="isRefundPending(row.status, row.refundRequestedAt, row.refundStatus)"
              size="small"
              plain
              type="warning"
              :disabled="processingId !== null"
              @click="openRefundReview(row.id)"
            >
              <AdminFormLabel icon="clipboard-check" :label="t('审核退款')" />
            </ElButton>
          </div>
        </template>
      </ElTableColumn>
    </ElTable>

    <ElPagination
      v-model:current-page="pagination.currentPage"
      v-model:page-size="pagination.pageSize"
      class="table-pagination"
      :page-sizes="[10, 20, 50]"
      :total="pagination.total"
      layout="total, sizes, prev, pager, next, jumper"
      background
    />
  </ElCard>

  <!-- 订单详情抽屉 -->
  <ElDrawer v-model="detailVisible" :title="t('订单详情')" size="min(760px, 100vw)">
    <template #header="{ titleId, titleClass }">
      <AdminFormLabel :id="titleId" :class="titleClass" icon="receipt" :label="t('订单详情')" />
    </template>
    <div v-loading="detailLoading" class="detail-body">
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
                        <i class="bi bi-image"></i>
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
            <ElButton
              type="warning"
              :disabled="processingId !== null"
              @click="openRefundReview(detail.order.id)"
            >
              <AdminFormLabel icon="clipboard-check" :label="t('审核退款')" />
            </ElButton>
          </div>
        </section>
        <section class="order-detail-section order-logistics">
          <OrderTrackingCard
            :tracking="detail.tracking ?? null"
            :loading="detailLoading"
            :error="false"
            horizontal
            title="物流轨迹"
            @refresh="retryDetail"
          />
          <div
            v-if="detail.order.status === 'SHIPPED' || detail.order.status === 'COMPLETED'"
            class="detail-tracking-actions"
          >
            <ElButton
              class="admin-waybill-detail"
              type="primary"
              plain
              @click="openTracking(detail.order.id)"
            >
              <AdminFormLabel icon="truck" :label="t('查看运单详情')" />
            </ElButton>
          </div>
        </section>
      </template>
      <div v-if="detailError" class="order-detail-error" role="alert">
        <p>{{ t(detailError) }}</p>
        <ElButton @click="retryDetail">{{ t('重新加载') }}</ElButton>
      </div>
    </div>
    <template v-if="fromNotifications" #footer>
      <ElButton class="back-to-notifications" type="primary" @click="returnToNotifications">
        <AdminFormLabel icon="arrow-left" :label="t('返回通知页面')" />
      </ElButton>
    </template>
  </ElDrawer>
  <RefundReviewDialog v-model="reviewVisible" :order="reviewOrder" @reviewed="refreshRefundOrder" />
</template>

<script setup lang="ts">
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import RefundReviewDialog from '@/components/admin/RefundReviewDialog.vue'
import OrderTrackingCard from '@/components/shop/OrderTrackingCard.vue'
import { t } from '@/i18n'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElButton,
  ElCard,
  ElCheckbox,
  ElDescriptions,
  ElDescriptionsItem,
  ElDrawer,
  ElForm,
  ElFormItem,
  ElImage,
  ElInput,
  ElMessage,
  ElOption,
  ElPagination,
  ElPopconfirm,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type {
  ApiResult,
  Order,
  OrderItem,
  OrderStatus,
  OrderTracking,
  Pagination,
} from '@/types/api'
import { ORDER_STATUS, assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import { isRefundPending, refundStatusLabel } from '@/utils/order'
import { refundReasonLabel } from '@/constants/refundReasons'

const loading = ref(false)
const orders = ref<Order[]>([])
const processingId = ref<number | null>(null)
const route = useRoute()
const router = useRouter()
const fromNotifications = computed(() => route.query.from === 'notifications')
const returnToNotifications = () => router.push({ name: 'admin_notifications' })

// 下拉框清空后值为 undefined，axios 不会把 undefined 参数拼进查询串
const filter = reactive({
  keyword: '',
  status: undefined as OrderStatus | undefined,
  refundPending: false,
})

const pagination = reactive({
  currentPage: 1,
  pageSize: 10,
  total: 0,
})

const fetchOrders = async () => {
  loading.value = true
  try {
    const { data } = await request.get<ApiResult<{ orders: Order[]; pagination: Pagination }>>(
      '/admin/order',
      {
        params: {
          page: pagination.currentPage,
          pageSize: pagination.pageSize,
          keyword: filter.keyword.trim() || undefined,
          status: filter.status,
          refundPending: filter.refundPending || undefined,
        },
      },
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '加载订单列表失败'))
      return
    }
    orders.value = data.payload.orders
    pagination.total = data.payload.pagination.total
  } catch {
    ElMessage.error(t('加载订单列表失败'))
  } finally {
    loading.value = false
  }
}

// 翻页、改每页条数时重新查询
watch(() => [pagination.currentPage, pagination.pageSize], fetchOrders, { immediate: true })

// 按新条件从第一页查；本来就在第一页时 watch 不会触发，直接查
const search = () => {
  if (pagination.currentPage === 1) {
    fetchOrders()
  } else {
    pagination.currentPage = 1
  }
}

const resetFilter = () => {
  filter.keyword = ''
  filter.status = undefined
  filter.refundPending = false
  search()
}

// 发货、取消会同时改订单状态和对应时间，成功后重新拉列表
const ACTION_MESSAGE = {
  ship: '已发货',
  cancel: '订单已取消',
}

const changeStatus = async (id: number, action: keyof typeof ACTION_MESSAGE) => {
  if (processingId.value !== null) return
  processingId.value = id
  try {
    const { data } = await request.post<ApiResult>(`/admin/order/${action}`, { id })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '操作失败'))
      return
    }
    ElMessage.success(t(ACTION_MESSAGE[action]))
    await fetchOrders()
    if (detailVisible.value && selectedOrderId() === id) await fetchDetail(id)
  } catch {
    ElMessage.error(t('操作失败'))
  } finally {
    processingId.value = null
  }
}

// 详情抽屉
const reviewVisible = ref(false)
const reviewOrder = ref<Order | null>(null)
const openRefundReview = (id: number) => {
  const order =
    detail.value?.order.id === id ? detail.value.order : orders.value.find((item) => item.id === id)
  if (!order || !isRefundPending(order.status, order.refundRequestedAt, order.refundStatus)) return
  reviewOrder.value = { ...order }
  reviewVisible.value = true
}
const refreshRefundOrder = async (id: number) => {
  await fetchOrders()
  if (detailVisible.value && selectedOrderId() === id) await fetchDetail(id)
}

// 详情抽屉
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<{ order: Order; items: OrderItem[]; tracking?: OrderTracking } | null>(null)
const detailError = ref('')
let detailSequence = 0

const openDetail = (id: number) =>
  router.push({ name: 'admin_orders', query: { ...route.query, orderId: String(id) } })

const openTracking = (id: number) =>
  router.push({
    name: 'admin_order_tracking',
    params: { id },
    query: fromNotifications.value ? { from: 'notifications' } : {},
  })

const fetchDetail = async (id: number) => {
  const current = ++detailSequence
  detail.value = null
  detailError.value = ''
  detailVisible.value = true
  detailLoading.value = true
  try {
    const { data } = await request.get<
      ApiResult<{ order: Order; items: OrderItem[]; tracking?: OrderTracking }>
    >(`/admin/order/${id}`)
    if (current !== detailSequence || !detailVisible.value) return
    if (!data.status) {
      detailError.value = data.payload.message || '加载订单详情失败'
      return
    }
    detail.value = {
      order: data.payload.order,
      items: data.payload.items,
      tracking: data.payload.tracking,
    }
  } catch {
    if (current === detailSequence && detailVisible.value) detailError.value = '加载订单详情失败'
  } finally {
    if (current === detailSequence) detailLoading.value = false
  }
}

const selectedOrderId = () => {
  const value = route.query.orderId
  return typeof value === 'string' &&
    /^[1-9]\d*$/.test(value) &&
    Number.isSafeInteger(Number(value))
    ? Number(value)
    : null
}

const retryDetail = () => {
  const id = selectedOrderId()
  if (id !== null) void fetchDetail(id)
}

watch(
  () => route.query.orderId,
  () => {
    const id = selectedOrderId()
    if (id !== null) void fetchDetail(id)
    else {
      detailSequence += 1
      detailVisible.value = false
      detail.value = null
      detailError.value = ''
      detailLoading.value = false
    }
  },
  { immediate: true },
)

watch(detailVisible, (visible) => {
  if (visible || route.query.orderId === undefined) return
  detailSequence += 1
  const query = { ...route.query }
  delete query.orderId
  void router.replace({ query })
})

onBeforeUnmount(() => {
  detailSequence += 1
})
</script>

<style lang="scss" scoped>
.orders-table {
  font-size: 0.8125rem;
}

.orders-table :deep(.cell) {
  padding-right: 8px;
  padding-left: 8px;
  overflow-wrap: anywhere;
}

.orders-table :deep(.order-number .cell) {
  word-break: break-all;
}

.orders-table :deep(.order-time .cell) {
  font-variant-numeric: tabular-nums;
}

.orders-table :deep(.order-time time > span) {
  display: block;
}

.orders-table :deep(.el-tag) {
  max-width: 100%;
  height: auto;
  min-height: 24px;
  padding: 3px 7px;
  white-space: normal;
  line-height: 1.4;
}

.orders-table :deep(.el-tag__content) {
  min-width: 0;
  overflow-wrap: anywhere;
}

.order-actions {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  max-width: 104px;
  margin: 0 auto;
  gap: 0.375rem;
}

.order-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.order-actions :deep(.el-button) {
  max-width: 100%;
  height: auto;
  min-height: 28px;
  white-space: normal;
}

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
  padding: 1rem;
  border-radius: 8px;
  background: var(--el-fill-color-light);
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
