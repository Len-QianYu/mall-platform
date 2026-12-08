<template>
  <section class="dashboard">
    <div class="page-heading dashboard-heading">
      <div>
        <h1 class="page-title">{{ t('仪表盘') }}</h1>
      </div>
      <div class="heading-actions">
        <span v-if="updatedAt" class="updated-at">{{ t('更新于') }} {{ updatedAt }}</span>
        <ElButton
          class="refresh-button"
          circle
          :disabled="loading"
          :aria-busy="loading"
          :aria-label="t('刷新数据')"
          :title="loading ? t('正在刷新数据') : t('刷新数据')"
          @click="fetchDashboard"
        >
          <AppIcon
            name="arrow-clockwise"
            class="refresh-icon"
            :class="{ 'is-spinning': loading }"
            aria-hidden="true"
          />
        </ElButton>
      </div>
    </div>

    <ElAlert
      v-if="error"
      :title="t(error)"
      type="error"
      show-icon
      :closable="false"
      class="dashboard-error"
    />

    <div class="stat-grid">
      <ElCard
        v-for="card in statCards"
        :key="card.label"
        shadow="never"
        class="stat-card"
        :class="[card.tone, { 'user-stat-card': card.label === '用户总数' }]"
      >
        <div class="stat-content">
          <div class="stat-heading">
            <div class="stat-icon">
              <AppIcon :name="card.icon" weight="duotone" aria-hidden="true" />
            </div>
            <div class="stat-label">{{ t(card.label) }}</div>
          </div>
          <div class="stat-value">{{ card.value }}</div>
        </div>
        <dl class="stat-breakdown">
          <div v-for="detail in card.breakdown" :key="detail.label" class="stat-role-row">
            <dt>{{ t(detail.label) }}</dt>
            <dd>{{ detail.value }}</dd>
          </div>
        </dl>
      </ElCard>
    </div>

    <div class="charts-grid">
      <ElCard v-loading="loading" shadow="never" class="chart-card trend-card">
        <template #header>
          <div class="card-header trend-header">
            <div>
              <span>{{ t('销售与成交订单趋势') }}</span>
              <p class="chart-caption">{{ dateRange }}</p>
            </div>
            <ElRadioGroup
              v-model="days"
              size="small"
              :disabled="loading"
              :aria-label="t('趋势统计时间范围')"
              @change="fetchDashboard"
            >
              <ElRadioButton :value="7">{{ t('近 7 天') }}</ElRadioButton>
              <ElRadioButton :value="30">{{ t('近 30 天') }}</ElRadioButton>
            </ElRadioGroup>
          </div>
        </template>

        <div class="trend-summary">
          <div class="summary-sales">
            <span class="summary-label">{{ t('期间销售额') }}</span>
            <strong>{{ dashboard ? formatMoney(periodSummary.salesAmount) : '-' }}</strong>
          </div>
          <div class="summary-orders">
            <span class="summary-label">{{ t('期间成交订单') }}</span>
            <strong>{{
              dashboard ? periodSummary.orderCount.toLocaleString('zh-CN') : '-'
            }}</strong>
          </div>
        </div>
        <DashboardChart
          v-if="dashboard"
          :option="trendOption"
          :label="t('近 {displayedDays} 天销售额和成交订单趋势', { displayedDays: displayedDays })"
        />
        <ElSkeleton v-else :rows="6" animated class="chart-placeholder" />
        <p class="chart-note">
          {{
            t('销售额与成交订单数均按支付日期统计，仅计已支付、已发货和已完成订单，已退款不计入。')
          }}
        </p>
      </ElCard>

      <ElCard v-loading="loading" shadow="never" class="chart-card status-card">
        <template #header>
          <div class="card-header">
            <div>
              <span>{{ t('订单状态分布') }}</span>
              <p class="chart-caption">{{ t('全部订单的当前状态') }}</p>
            </div>
            <ElTag type="info" effect="plain" size="small">{{ t('全部订单') }}</ElTag>
          </div>
        </template>

        <DashboardChart
          v-if="dashboard && statusTotal > 0"
          :option="statusOption"
          :label="t('全部订单的当前状态分布')"
          class="status-chart"
        />
        <ElEmpty
          v-else-if="dashboard"
          :description="t('暂无订单数据')"
          :image-size="90"
          class="empty-chart"
        />
        <ElSkeleton v-else :rows="6" animated class="chart-placeholder" />
        <p class="chart-note">{{ t('悬停查看各状态的订单数量与占比。') }}</p>
      </ElCard>
    </div>

    <ElCard v-loading="loading" shadow="never" class="category-sales-card">
      <template #header>
        <div class="card-header category-sales-header">
          <div>
            <span>{{ t('分类销量') }}</span>
            <p class="chart-caption">{{ dateRange }}</p>
          </div>
          <ElRadioGroup
            v-model="days"
            size="small"
            :disabled="loading"
            :aria-label="t('分类销量统计时间范围')"
            @change="fetchDashboard"
          >
            <ElRadioButton :value="7">{{ t('近 7 天') }}</ElRadioButton>
            <ElRadioButton :value="30">{{ t('近 30 天') }}</ElRadioButton>
          </ElRadioGroup>
        </div>
      </template>

      <div class="category-sales-total">
        <span class="summary-label">{{ t('期间售出件数') }}</span>
        <strong>{{
          dashboard ? t('{count} 件', { count: formatNumber(categorySoldTotal) }) : '-'
        }}</strong>
      </div>
      <div v-if="dashboard && categorySales.length" class="category-sales-content">
        <ElTable
          :data="categorySales"
          :max-height="320"
          :fit="false"
          :row-style="
            ({ row }) => ({ '--category-sales-color': categorySalesColors.get(row.category) })
          "
          class="category-sales-table"
        >
          <ElTableColumn :label="t('分类')" width="112" align="center" show-overflow-tooltip>
            <template #default="{ row }">{{ row.category ?? t('未分类') }}</template>
          </ElTableColumn>
          <ElTableColumn :label="t('销量（件）')" width="88" align="center">
            <template #default="{ row }">{{ formatNumber(row.soldQuantity) }}</template>
          </ElTableColumn>
          <ElTableColumn :label="t('库存（件）')" width="88" align="center" show-overflow-tooltip>
            <template #default="{ row }">{{ formatNumber(row.stockQuantity) }}</template>
          </ElTableColumn>
        </ElTable>
        <DashboardChart
          :option="categorySalesOption"
          :label="t('近 {days} 天各分类每日销量', { days: displayedDays })"
          class="category-sales-chart"
        />
      </div>
      <ElEmpty v-else-if="dashboard" :description="t('暂无分类商品')" :image-size="90" />
      <ElSkeleton v-else :rows="6" animated class="chart-placeholder" />
      <p v-if="dashboard && categorySales.length && categorySoldTotal === 0" class="chart-note">
        {{ t('所选时间范围暂无销量') }}
      </p>
      <p class="chart-note">
        {{ t('销量按支付日期统计售出件数，仅计已支付且未退款的订单；分类以商品当前分类为准。') }}
        {{ t('点击图例可显示或隐藏分类，悬停查看每日售出件数。') }}
        {{ t('库存为该分类全部商品的当前库存合计，包含上架和下架商品。') }}
      </p>
    </ElCard>

    <div class="recent-orders-toggle">
      <ElButton
        type="primary"
        plain
        class="recent-orders-button"
        :aria-expanded="recentOrdersExpanded"
        aria-controls="recent-orders-panel"
        @click="recentOrdersExpanded = !recentOrdersExpanded"
      >
        {{ t(recentOrdersExpanded ? '收起最近订单' : '查看最近订单') }}
        <AppIcon
          name="caret-down"
          class="recent-orders-chevron"
          :class="{ 'is-expanded': recentOrdersExpanded }"
          aria-hidden="true"
        />
      </ElButton>
    </div>

    <Transition name="recent-orders">
      <div
        v-if="recentOrdersExpanded"
        id="recent-orders-panel"
        class="recent-orders-panel"
        role="region"
        :aria-label="t('最近订单')"
      >
        <div class="recent-orders-content">
          <ElCard shadow="never" class="recent-orders-card">
            <template #header>
              <div class="card-header">
                <span>{{ t('最近订单') }}</span>
                <RouterLink :to="{ name: 'admin_orders' }" class="more-link">{{
                  t('查看全部')
                }}</RouterLink>
              </div>
            </template>

            <ElTable
              v-loading="loading"
              :data="dashboard?.recentOrders ?? []"
              :empty-text="t('暂无订单')"
            >
              <ElTableColumn :label="t('订单号')" min-width="200">
                <template #default="{ row }">
                  <ElButton link type="primary" @click="openAdminOrder(row.id)">{{
                    row.orderNo
                  }}</ElButton>
                </template>
              </ElTableColumn>
              <ElTableColumn prop="receiverName" :label="t('收货人')" min-width="100" />
              <ElTableColumn :label="t('订单金额')" min-width="110">
                <template #default="{ row }">{{ formatMoney(row.totalAmount) }}</template>
              </ElTableColumn>
              <ElTableColumn :label="t('状态')" width="100">
                <template #default="{ row }">
                  <ElTag :type="ORDER_STATUS[row.status]?.type ?? 'info'">
                    {{ t(ORDER_STATUS[row.status]?.label ?? row.status) }}
                  </ElTag>
                </template>
              </ElTableColumn>
              <ElTableColumn :label="t('下单时间')" width="180">
                <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
              </ElTableColumn>
            </ElTable>
          </ElCard>
        </div>
      </div>
    </Transition>
  </section>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { openAdminOrder } from '@/utils/adminOrderPreview'
import { formatNumber, t } from '@/i18n'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElEmpty,
  ElRadioButton,
  ElRadioGroup,
  ElSkeleton,
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import DashboardChart from '@/components/admin/DashboardChart.vue'
import type { ApiResult, DashboardData } from '@/types/api'
import {
  buildCategorySalesChart,
  buildStatusChart,
  buildTrendChart,
  getCategorySalesColors,
} from '@/utils/dashboardCharts'
import { ORDER_STATUS, formatDateTime, formatMoney } from '@/utils/format'
import { useTheme } from '@/utils/useTheme'

const loading = ref(false)
const recentOrdersExpanded = ref(false)
const dashboard = ref<DashboardData | null>(null)
const stats = computed(() => dashboard.value?.stats)
const userRoleCounts = computed(() =>
  [
    { label: '管理员', value: stats.value?.userRoleCounts?.admin },
    { label: '用户', value: stats.value?.userRoleCounts?.user },
    { label: '超级管理员', value: stats.value?.userRoleCounts?.super_admin },
  ].map((role) => ({ ...role, value: role.value === undefined ? '-' : formatNumber(role.value) })),
)
const productStatusCounts = computed(() =>
  [
    { label: '上架', value: stats.value?.productStatusCounts?.onSale },
    { label: '下架', value: stats.value?.productStatusCounts?.offSale },
  ].map((item) => ({ ...item, value: item.value === undefined ? '-' : formatNumber(item.value) })),
)
const orderStatusCounts = computed(() =>
  (['PENDING_PAYMENT', 'PAID', 'SHIPPED'] as const).map((status) => ({
    label: ORDER_STATUS[status]?.label ?? status,
    value: dashboard.value
      ? formatNumber(
          dashboard.value.orderStatuses.find((item) => item.status === status)?.count ?? 0,
        )
      : '-',
  })),
)
const salesAmountsByStatus = computed(() =>
  (['PAID', 'SHIPPED', 'COMPLETED'] as const).map((status) => ({
    label: ORDER_STATUS[status]?.label ?? status,
    value: formatMoney(stats.value?.salesAmountsByStatus?.[status]),
  })),
)
const days = ref(30)
const displayedDays = ref(30)
const updatedAt = ref('')
const error = ref('')
const { isDark } = useTheme()
let requestId = 0

const trendOption = computed(() => buildTrendChart(dashboard.value?.trend ?? [], isDark.value))
const statusOption = computed(() =>
  buildStatusChart(dashboard.value?.orderStatuses ?? [], isDark.value),
)
const categorySales = computed(() => dashboard.value?.categorySales ?? [])
const categorySalesColors = computed(() =>
  getCategorySalesColors(categorySales.value, isDark.value),
)
const categorySoldTotal = computed(() =>
  categorySales.value.reduce((total, item) => total + item.soldQuantity, 0),
)
const categorySalesOption = computed(() =>
  buildCategorySalesChart(categorySales.value, isDark.value),
)
const statusTotal = computed(() =>
  (dashboard.value?.orderStatuses ?? []).reduce((total, item) => total + item.count, 0),
)
const periodSummary = computed(() => {
  const trend = dashboard.value?.trend ?? []
  return {
    salesAmount:
      trend.reduce((total, point) => total + Math.round(point.salesAmount * 100), 0) / 100,
    orderCount: trend.reduce((total, point) => total + point.orderCount, 0),
  }
})
const dateRange = computed(() => {
  const trend = dashboard.value?.trend ?? []
  const start = trend[0]?.date
  const end = trend[trend.length - 1]?.date
  return start && end
    ? `${start} — ${end}`
    : t('最近 {displayedDays} 天（含今天）', { displayedDays: displayedDays.value })
})

// 统计还没加载出来时显示占位符
const statCards = computed(() => [
  {
    label: '用户总数',
    icon: 'users',
    tone: 'tone-info',
    value: stats.value?.userCount.toLocaleString() ?? '-',
    breakdown: userRoleCounts.value,
  },
  {
    label: '商品总数',
    icon: 'package',
    tone: 'tone-success',
    value: stats.value?.productCount.toLocaleString() ?? '-',
    breakdown: productStatusCounts.value,
  },
  {
    label: '订单总数',
    icon: 'receipt',
    tone: 'tone-warning',
    value: stats.value?.orderCount.toLocaleString() ?? '-',
    breakdown: orderStatusCounts.value,
  },
  {
    label: '累计销售额',
    icon: 'currency-cny',
    tone: 'tone-primary',
    value: formatMoney(stats.value?.salesAmount),
    breakdown: salesAmountsByStatus.value,
  },
])

const fetchDashboard = async () => {
  const currentRequest = ++requestId
  const requestedDays = days.value
  loading.value = true
  error.value = ''
  try {
    const { data } = await request.get<ApiResult<DashboardData>>('/admin/dashboard', {
      params: { days: requestedDays },
    })
    if (currentRequest !== requestId) return
    if (!data.status) {
      error.value = data.payload.message || '加载仪表盘数据失败，请稍后重试'
      days.value = displayedDays.value
      return
    }
    dashboard.value = data.payload
    displayedDays.value = requestedDays
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch {
    if (currentRequest === requestId) {
      error.value = '加载仪表盘数据失败，请稍后重试'
      days.value = displayedDays.value
    }
  } finally {
    if (currentRequest === requestId) loading.value = false
  }
}

onMounted(fetchDashboard)
onBeforeUnmount(() => requestId++)
</script>

<style lang="scss" scoped>
.page-description,
.chart-caption,
.chart-note,
.updated-at {
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}

.page-description {
  margin: 0.5rem 0 0;
  font-size: 0.875rem;
}

.heading-actions {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}

.refresh-button {
  width: 36px;
  height: 36px;
  font-size: 1.125rem;
}

.refresh-icon {
  display: inline-block;

  &.is-spinning {
    animation: dashboard-refresh 0.8s linear infinite;
  }
}

@keyframes dashboard-refresh {
  to {
    transform: rotate(360deg);
  }
}

.dashboard-error {
  margin-bottom: 1rem;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1rem;
  margin-bottom: 1rem;
}

.stat-card {
  container-type: inline-size;
  border: none;
  background-color: var(--stat-card-bg);
  color: #fff;

  &.tone-info {
    --stat-card-bg: #7bc0fc;
    --stat-breakdown-bg: #c3e7fe;
    --stat-detail-text: #286590;
  }

  &.tone-success {
    --stat-card-bg: #5edfd6;
    --stat-breakdown-bg: #b7f4ec;
    --stat-detail-text: #20776f;
  }

  &.tone-warning {
    --stat-card-bg: #f979b7;
    --stat-breakdown-bg: #fdcdc5;
    --stat-detail-text: #9e3b68;
  }

  &.tone-primary {
    --stat-card-bg: #a871e3;
    --stat-breakdown-bg: #ddbef6;
    --stat-detail-text: #624184;
  }

  :deep(.el-card__body) {
    display: flex;
    align-items: center;
    min-height: 128px;
    height: 100%;
    box-sizing: border-box;
    padding: 1rem;
    gap: 0.75rem;
  }
}

.stat-content {
  flex: 1;
  min-width: 0;
}

.stat-heading {
  display: flex;
  align-items: center;
  gap: 0.5rem;
}

.stat-breakdown {
  display: grid;
  flex-shrink: 0;
  gap: 0.375rem;
  margin: 0 0 0 auto;
  padding: 0.625rem;
  border: 1px solid rgb(255 255 255 / 18%);
  border-radius: 8px;
  background-color: var(--stat-breakdown-bg);
  color: var(--stat-detail-text);
  font-size: 0.6875rem;
}

.stat-role-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.5rem;

  dt {
    white-space: nowrap;
  }

  dd {
    margin: 0;
    color: #fff;
    text-shadow: 0 1px 2px rgb(0 0 0 / 20%);
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
}

.stat-icon {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  width: 1.75rem;
  height: 1.75rem;
  border-radius: 8px;
  background-color: rgb(255 255 255 / 16%);
  color: #fff;
  font-size: 1rem;
}

.stat-label {
  min-width: 0;
  overflow-wrap: anywhere;
  color: rgb(255 255 255 / 92%);
  font-size: 0.875rem;
}

.stat-value {
  margin-top: 0.75rem;
  color: #fff;
  font-size: clamp(1.25rem, 1.4vw, 1.75rem);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.stat-card.tone-primary .stat-value {
  font-size: clamp(1rem, 1.2vw, 1.25rem);
}

@container (max-width: 260px) {
  .stat-breakdown {
    max-width: 42%;
    box-sizing: border-box;
    padding: 0.5rem;
  }

  .stat-role-row {
    display: grid;
    gap: 0.125rem;

    dt {
      white-space: normal;
      overflow-wrap: anywhere;
    }
  }
}

.charts-grid {
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(300px, 1fr);
  gap: 1rem;
  margin-bottom: 1rem;
}

.chart-card,
.category-sales-card,
.recent-orders-card {
  --el-card-bg-color: var(--admin-panel-bg, #e8f7ff);
}

.chart-card {
  min-width: 0;
}

.trend-card :deep(.dashboard-chart) {
  height: 440px;
}

.category-sales-card {
  margin-bottom: 1rem;
}

.category-sales-total {
  margin-bottom: 1rem;

  strong {
    display: block;
    margin-top: 0.375rem;
    color: var(--el-color-primary-dark-2);
    font-size: 1.375rem;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
}

.category-sales-content {
  display: grid;
  grid-template-columns: minmax(0, 288px) minmax(0, 1fr);
  align-items: start;
  gap: 1rem;
}

.category-sales-table {
  width: 288px;
  max-width: 100%;

  :deep(.cell) {
    padding-right: 8px;
    padding-left: 8px;
  }

  :deep(.el-table__row) {
    --el-table-tr-bg-color: color-mix(
      in srgb,
      var(--category-sales-color) 14%,
      var(--el-bg-color-overlay)
    );
    --el-table-row-hover-bg-color: color-mix(
      in srgb,
      var(--category-sales-color) 22%,
      var(--el-bg-color-overlay)
    );
  }

  :deep(.el-table__body td.el-table__cell) {
    background-color: var(--el-table-tr-bg-color);
  }

  :deep(.el-table__body tr.hover-row > td.el-table__cell) {
    background-color: var(--el-table-row-hover-bg-color);
  }

  :deep(.el-table__body td.el-table__cell:first-child) {
    box-shadow: inset 3px 0 0 var(--category-sales-color);
  }
}

.category-sales-table,
.category-sales-chart {
  min-width: 0;
}

.chart-caption {
  margin: 0.5rem 0 0;
  font-weight: normal;
}

.trend-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem 2rem;
  margin-bottom: 1rem;

  strong {
    display: block;
    margin-top: 0.375rem;
    color: var(--el-text-color-primary);
    font-size: 1.375rem;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
  }
}

.summary-label {
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}

.summary-sales strong {
  color: var(--el-color-primary-dark-2);
}

.summary-orders strong {
  color: var(--el-color-warning-dark-2);
}

.status-chart {
  max-width: 420px;
  margin: 1rem auto 0;
}

.empty-chart,
.chart-placeholder {
  box-sizing: border-box;
  min-height: 320px;
}

.chart-placeholder {
  padding-top: 1rem;
}

.chart-note {
  margin: 1rem 0 0;
  line-height: 1.6;
}

.status-card :deep(.el-card__body) {
  display: flex;
  flex-direction: column;
  justify-content: center;
  min-height: 418px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 600;
}

.more-link {
  color: var(--el-color-primary);
  font-size: 0.875rem;
  font-weight: normal;
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}

.recent-orders-toggle {
  display: flex;
  justify-content: center;
  margin: 1.5rem 0 1rem;
}

.recent-orders-button {
  min-width: 180px;
  border-radius: 999px;
}

.recent-orders-chevron {
  margin-left: 0.5rem;
  transition: transform 0.32s ease;

  &.is-expanded {
    transform: rotate(180deg);
  }
}

.recent-orders-panel {
  display: grid;
  grid-template-rows: 1fr;
}

.recent-orders-content {
  min-height: 0;
  overflow: hidden;
}

.recent-orders-card :deep(.el-table) {
  --el-table-bg-color: var(--el-card-bg-color);
  --el-table-tr-bg-color: var(--el-card-bg-color);
  --el-table-header-bg-color: var(--el-card-bg-color);
}

.recent-orders-enter-active,
.recent-orders-leave-active {
  transition:
    grid-template-rows 0.32s ease,
    opacity 0.24s ease,
    transform 0.32s ease;
}

.recent-orders-enter-from,
.recent-orders-leave-to {
  grid-template-rows: 0fr;
  opacity: 0;
  transform: translateY(-8px);
}

@media (prefers-reduced-motion: reduce) {
  .recent-orders-chevron,
  .recent-orders-enter-active,
  .recent-orders-leave-active {
    transition: none;
  }
}

@media (max-width: 1200px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .charts-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .status-card :deep(.el-card__body) {
    min-height: auto;
  }
}

@media (max-width: 900px) {
  .category-sales-content {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-width: 600px) {
  .trend-card :deep(.dashboard-chart) {
    height: 360px;
  }

  .dashboard-heading,
  .trend-header,
  .category-sales-header {
    flex-wrap: wrap;
    gap: 1rem;
  }

  .stat-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .updated-at {
    display: none;
  }
}
</style>
