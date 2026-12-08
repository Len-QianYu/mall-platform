<template>
  <div class="page-heading">
    <h1 class="page-title"><AdminFormLabel icon="credit-card" :label="t('支付流水')" /></h1>
  </div>

  <ElCard shadow="never">
    <!-- 筛选 -->
    <ElForm :model="filter" label-position="top" class="payment-filter" @submit.prevent="search">
      <ElFormItem :label="t('流水号')">
        <template #label><AdminFormLabel icon="receipt" :label="t('流水号')" /></template>
        <ElInput v-model="filter.keyword" :placeholder="t('流水号 / 第三方交易号')" clearable>
          <template #prefix><AppIcon name="magnifying-glass" aria-hidden="true" /></template>
        </ElInput>
      </ElFormItem>
      <ElFormItem :label="t('支付方式')">
        <template #label><AdminFormLabel icon="wallet" :label="t('支付方式')" /></template>
        <ElSelect v-model="filter.method" :placeholder="t('全部')" clearable>
          <ElOption
            v-for="(label, code) in PAYMENT_METHOD"
            :key="code"
            :label="t(label)"
            :value="code"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem :label="t('状态')">
        <template #label><AdminFormLabel icon="check-circle" :label="t('状态')" /></template>
        <ElSelect v-model="filter.status" :placeholder="t('全部')" clearable>
          <ElOption
            v-for="(item, code) in PAYMENT_STATUS"
            :key="code"
            :label="t(item.label)"
            :value="code"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem class="payment-filter-actions">
        <ElButton type="primary" native-type="submit">
          <AdminFormLabel icon="magnifying-glass" :label="t('查询')" />
        </ElButton>
        <ElButton @click="resetFilter">
          <AdminFormLabel icon="arrow-counter-clockwise" :label="t('重置')" />
        </ElButton>
      </ElFormItem>
    </ElForm>

    <!-- 流水只读：由支付回调写入，管理端不改 -->
    <ElTable v-loading="loading" :data="payments" border stripe class="payments-table">
      <ElTableColumn
        prop="paymentNo"
        :label="t('流水号')"
        min-width="250"
        class-name="payment-reference"
      >
        <template #default="{ row }">
          <ElTooltip :content="row.paymentNo" placement="top">
            <span class="payment-reference-text">{{ row.paymentNo }}</span>
          </ElTooltip>
          <ElTooltip :content="`${t('第三方交易号')}：${row.tradeNo || '—'}`" placement="top">
            <span class="text-secondary payment-meta payment-reference-text">
              {{ t('第三方交易号') }}：{{ row.tradeNo || '—' }}
            </span>
          </ElTooltip>
        </template>
      </ElTableColumn>
      <ElTableColumn
        :label="t('订单号')"
        min-width="210"
        show-overflow-tooltip
        class-name="payment-reference"
      >
        <template #default="{ row }">{{ row.orderNo || '—' }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('买家')" min-width="150">
        <template #default="{ row }">
          <ElTooltip :content="row.buyerName?.trim() || row.buyerUsername || '—'" placement="top">
            <span class="payment-buyer-name">{{
              row.buyerName?.trim() || row.buyerUsername || '—'
            }}</span>
          </ElTooltip>
          <div
            v-if="row.buyerName?.trim() && row.buyerUsername"
            class="text-secondary payment-meta"
          >
            @{{ row.buyerUsername }}
          </div>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('金额')" width="110" align="right">
        <template #default="{ row }">
          <strong class="payment-amount">{{ formatMoney(row.amount) }}</strong>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('支付方式')" width="100">
        <template #default="{ row }">{{ t(PAYMENT_METHOD[row.method] ?? row.method) }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('状态')" min-width="100" align="center">
        <template #default="{ row }">
          <ElTag :type="PAYMENT_STATUS[row.status]?.type ?? 'info'">
            {{ t(PAYMENT_STATUS[row.status]?.label ?? row.status) }}
          </ElTag>
        </template>
      </ElTableColumn>
      <ElTableColumn
        :label="`${t('支付时间')} / ${t('创建时间')}`"
        width="190"
        class-name="payment-time"
      >
        <template #default="{ row }">
          <div>{{ formatDateTime(row.paidAt) }}</div>
          <div class="text-secondary payment-meta">{{ formatDateTime(row.createdAt) }}</div>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('操作')" width="110" fixed="right" align="center">
        <template #default="{ row }">
          <ElButton link type="primary" @click="openAdminOrder(row.orderId)">{{
            t('查看订单')
          }}</ElButton>
        </template>
      </ElTableColumn>
    </ElTable>

    <ElPagination
      v-model:current-page="pagination.currentPage"
      v-model:page-size="pagination.pageSize"
      class="table-pagination payment-pagination"
      :page-sizes="[10, 20, 50]"
      :total="pagination.total"
      layout="total, sizes, prev, pager, next, jumper"
      background
    />
  </ElCard>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import { t } from '@/i18n'
import { reactive, ref, watch } from 'vue'
import {
  ElButton,
  ElCard,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElOption,
  ElPagination,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  ElTooltip,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import { openAdminOrder } from '@/utils/adminOrderPreview'
import type { AdminPayment, ApiResult, Pagination, PaymentMethod, PaymentStatus } from '@/types/api'
import { PAYMENT_METHOD, PAYMENT_STATUS, formatDateTime, formatMoney } from '@/utils/format'

const loading = ref(false)
const payments = ref<AdminPayment[]>([])

// 下拉框清空后值为 undefined，axios 不会把 undefined 参数拼进查询串
const filter = reactive({
  keyword: '',
  method: undefined as PaymentMethod | undefined,
  status: undefined as PaymentStatus | undefined,
})

const pagination = reactive({
  currentPage: 1,
  pageSize: 10,
  total: 0,
})

const fetchPayments = async () => {
  loading.value = true
  try {
    const { data } = await request.get<
      ApiResult<{ payments: AdminPayment[]; pagination: Pagination }>
    >('/admin/payment', {
      params: {
        page: pagination.currentPage,
        pageSize: pagination.pageSize,
        keyword: filter.keyword.trim() || undefined,
        method: filter.method,
        status: filter.status,
      },
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '加载支付流水失败'))
      return
    }
    payments.value = data.payload.payments
    pagination.total = data.payload.pagination.total
  } catch {
    ElMessage.error(t('加载支付流水失败'))
  } finally {
    loading.value = false
  }
}

// 翻页、改每页条数时重新查询
watch(() => [pagination.currentPage, pagination.pageSize], fetchPayments, { immediate: true })

// 按新条件从第一页查；本来就在第一页时 watch 不会触发，直接查
const search = () => {
  if (pagination.currentPage === 1) {
    fetchPayments()
  } else {
    pagination.currentPage = 1
  }
}

const resetFilter = () => {
  filter.keyword = ''
  filter.method = undefined
  filter.status = undefined
  search()
}
</script>

<style lang="scss" scoped>
.payment-filter {
  display: grid;
  grid-template-columns: minmax(240px, 320px) minmax(140px, 180px) minmax(140px, 160px) auto;
  align-items: end;
  gap: 1rem;
  margin-bottom: 1.25rem;
  padding-bottom: 1.25rem;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.payment-filter :deep(.el-form-item) {
  min-width: 0;
  margin-bottom: 0;
}

.payment-filter :deep(.el-form-item__content) {
  min-width: 0;
}

.payment-filter :deep(.el-input),
.payment-filter :deep(.el-select) {
  width: 100%;
}

.payment-filter-actions :deep(.el-form-item__content) {
  gap: 0.5rem;
}

.payment-filter-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.payments-table :deep(.payment-reference .cell) {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 0.8125rem;
}

.payments-table :deep(.payment-time .cell) {
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.payment-reference-text,
.payment-buyer-name {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.payment-amount {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.payment-meta {
  margin-top: 0.25rem;
}

@media (max-width: 1100px) {
  .payment-filter {
    grid-template-columns: minmax(220px, 320px) minmax(140px, 180px);
  }
}

@media (max-width: 600px) {
  .payment-filter {
    grid-template-columns: minmax(0, 1fr);
  }

  .payment-pagination {
    flex-wrap: wrap;
    justify-content: flex-start;
    gap: 0.5rem;
  }
}
</style>
