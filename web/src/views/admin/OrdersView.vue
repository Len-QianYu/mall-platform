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
          <template #prefix><AppIcon name="magnifying-glass" aria-hidden="true" /></template>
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
          <AdminFormLabel icon="magnifying-glass" :label="t('查询')" />
        </ElButton>
        <ElButton @click="resetFilter">
          <AdminFormLabel icon="arrow-counter-clockwise" :label="t('重置')" />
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
                  <AdminFormLabel icon="x" :label="t('取消')" />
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
              <AdminFormLabel icon="clipboard-text" :label="t('审核退款')" />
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
    <AdminOrderDetails
      :detail="detail"
      :loading="detailLoading"
      :error="detailError"
      :processing="processingId !== null"
      @refresh="retryDetail"
      @review="openRefundReview($event.id)"
      @tracking="openTracking"
    />
    <template v-if="fromNotifications" #footer>
      <ElButton class="back-to-notifications" type="primary" @click="returnToNotifications">
        <AdminFormLabel icon="arrow-left" :label="t('返回通知页面')" />
      </ElButton>
    </template>
  </ElDrawer>
  <RefundReviewDialog v-model="reviewVisible" :order="reviewOrder" @reviewed="refreshRefundOrder" />
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import RefundReviewDialog from '@/components/admin/RefundReviewDialog.vue'
import AdminOrderDetails from '@/components/admin/AdminOrderDetails.vue'
import { t } from '@/i18n'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElButton,
  ElCard,
  ElCheckbox,
  ElDrawer,
  ElForm,
  ElFormItem,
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
import { ORDER_STATUS, formatDateTime, formatMoney } from '@/utils/format'
import { isRefundPending } from '@/utils/order'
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
</style>
