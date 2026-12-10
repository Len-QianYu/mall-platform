<template>
  <div class="waybill-page" :class="{ 'shop-container': !admin }">
    <div class="waybill-heading">
      <h1 :class="admin ? 'page-title' : 'section-title'">
        <AppIcon name="truck" weight="duotone" class="icon-tone-info" aria-hidden="true" />{{
          t('运单详情')
        }}
      </h1>
      <ElButton class="back-to-order" link @click="openOrder">
        <AppIcon name="arrow-left" aria-hidden="true" />{{
          t(
            !admin && route.query.from === 'logistics'
              ? '返回物流查询'
              : !admin && route.query.from === 'orders'
                ? '返回我的订单'
                : '返回订单详情',
          )
        }}
      </ElButton>
    </div>

    <div v-loading="loading" class="waybill-body">
      <template v-if="detail">
        <ElCard shadow="never" class="waybill-card">
          <template #header>
            <div class="waybill-card-heading">
              <span class="card-title">{{ t('运单信息') }}</span>
              <ElTag size="small" type="warning">{{ t('模拟物流') }}</ElTag>
            </div>
          </template>
          <template v-if="tracking?.trackingNo">
            <p class="waybill-label">{{ t('模拟运单号') }}</p>
            <div class="waybill-number-row">
              <strong class="waybill-number">{{ tracking.trackingNo }}</strong>
              <ElButton class="copy-waybill" link type="primary" @click="copyTrackingNo">
                <AppIcon name="copy" aria-hidden="true" />{{ t('复制运单号') }}
              </ElButton>
            </div>
            <dl class="waybill-info">
              <div>
                <dt>{{ t('配送方式') }}</dt>
                <dd>{{ t(tracking.carrier) }}</dd>
              </div>
              <div>
                <dt>{{ t('物流状态') }}</dt>
                <dd>{{ t(tracking.statusLabel) }}</dd>
              </div>
              <div v-if="tracking.currentLocation">
                <dt>{{ t('模拟当前位置') }}</dt>
                <dd>{{ t(tracking.currentLocation) }}</dd>
              </div>
              <div v-if="tracking.estimatedDeliveryAt">
                <dt>{{ t('模拟预计送达') }}</dt>
                <dd>{{ formatDateTime(tracking.estimatedDeliveryAt) }}</dd>
              </div>
            </dl>
          </template>
          <ElEmpty
            v-else
            :description="t(tracking?.summary ?? '物流暂时无法加载，请刷新重试')"
            :image-size="64"
          />
          <div class="waybill-order">
            <span>{{ t('订单号') }}：{{ detail.order.orderNo }}</span>
            <ElTag :type="ORDER_STATUS[detail.order.status]?.type ?? 'info'">{{
              t(
                admin
                  ? (ORDER_STATUS[detail.order.status]?.label ?? detail.order.status)
                  : buyerOrderStatusLabel(detail.order),
              )
            }}</ElTag>
          </div>
        </ElCard>

        <div class="waybill-content">
          <section class="waybill-traces" :aria-label="t('物流轨迹')">
            <OrderTrackingCard
              :tracking="tracking"
              :loading="refreshing"
              :error="refreshError"
              :show-waybill-info="false"
              :horizontal="admin"
              title="物流轨迹"
              @refresh="refreshTracking"
            />
          </section>
          <aside>
            <ElCard shadow="never" class="waybill-card receiver-card">
              <template #header
                ><span class="card-title">{{ t('收货信息') }}</span></template
              >
              <p class="receiver-name">{{ detail.order.receiverName }}</p>
              <p>{{ detail.order.receiverPhone }}</p>
              <p class="receiver-address">{{ detail.order.receiverAddress }}</p>
            </ElCard>
            <ElCard shadow="never" class="waybill-card">
              <template #header
                ><span class="card-title">{{ t('包裹商品') }}</span></template
              >
              <ul v-if="detail.items.length" class="parcel-items">
                <li v-for="item in detail.items" :key="item.id">
                  <ElImage
                    v-if="item.productImage"
                    :src="assetUrl(item.productImage)"
                    fit="cover"
                    class="parcel-image"
                  />
                  <AppIcon name="package" class="parcel-placeholder" aria-hidden="true" />
                  <span class="parcel-name">{{ item.productName }}</span>
                  <span class="parcel-quantity">× {{ item.quantity }}</span>
                </li>
              </ul>
              <p v-else class="text-secondary">{{ t('暂无商品明细') }}</p>
            </ElCard>
          </aside>
        </div>
      </template>
      <ElResult
        v-else-if="!loading"
        icon="warning"
        :title="t(missing ? '订单不存在' : '运单加载失败')"
      >
        <template #extra
          ><ElButton v-if="!missing" type="primary" @click="fetchDetail()">{{
            t('重试')
          }}</ElButton></template
        >
      </ElResult>
    </div>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElButton,
  ElCard,
  ElEmpty,
  ElImage,
  ElMessage,
  ElResult,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, Order, OrderItem, OrderTracking } from '@/types/api'
import { t } from '@/i18n'
import { ORDER_STATUS, assetUrl, formatDateTime } from '@/utils/format'
import OrderTrackingCard from '@/components/shop/OrderTrackingCard.vue'
import { buyerOrderStatusLabel } from '@/utils/order'

type WaybillDetail = { order: Order; items: OrderItem[]; tracking?: OrderTracking }
const props = withDefaults(defineProps<{ admin?: boolean }>(), { admin: false })
const route = useRoute()
const router = useRouter()
const detail = ref<WaybillDetail | null>(null)
const tracking = computed(() => detail.value?.tracking ?? null)
const loading = ref(false)
const refreshing = ref(false)
const refreshError = ref(false)
const missing = ref(false)
let version = 0
let refreshTimer: ReturnType<typeof setInterval> | undefined

const openOrder = () =>
  router.push(
    props.admin
      ? {
          name: 'admin_orders',
          query: {
            orderId: String(route.params.id),
            ...(route.query.from === 'notifications' ? { from: 'notifications' } : {}),
          },
        }
      : route.query.from === 'logistics'
        ? {
            name: 'logistics',
            query: {
              status:
                route.query.status === 'COMPLETED' || route.query.status === 'SHIPPED'
                  ? route.query.status
                  : detail.value?.order.status === 'COMPLETED'
                    ? 'COMPLETED'
                    : 'SHIPPED',
            },
          }
        : route.query.from === 'orders'
          ? {
              name: 'orders',
              query: typeof route.query.status === 'string' ? { status: route.query.status } : {},
            }
          : {
              name: 'order_detail',
              params: { id: route.params.id },
              query: route.query.from === 'notifications' ? { from: 'notifications' } : {},
            },
  )

const fetchDetail = async (silent = false) => {
  const current = ++version
  if (silent) refreshing.value = true
  else loading.value = true
  refreshError.value = false
  missing.value = false
  try {
    const { data } = await request.get<ApiResult<WaybillDetail>>(
      `${props.admin ? '/admin/order' : '/order'}/${route.params.id}`,
    )
    if (current !== version) return
    if (data.status) detail.value = data.payload
    else {
      detail.value = null
      missing.value = true
    }
  } catch {
    if (current === version && silent) refreshError.value = true
  } finally {
    if (current === version) {
      loading.value = false
      refreshing.value = false
    }
  }
}
const refreshTracking = () => {
  if (!loading.value && !refreshing.value) void fetchDetail(true)
}
const copyTrackingNo = async () => {
  if (!tracking.value?.trackingNo) return
  try {
    await navigator.clipboard.writeText(tracking.value.trackingNo)
    ElMessage.success(t('运单号已复制'))
  } catch {
    ElMessage.error(t('复制运单号失败，请手动复制'))
  }
}
watch(
  () => [route.params.id, props.admin],
  () => {
    detail.value = null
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
  version++
  if (refreshTimer) clearInterval(refreshTimer)
})
</script>

<style scoped lang="scss">
.waybill-heading,
.waybill-card-heading,
.waybill-number-row,
.waybill-order {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.75rem;
}
.waybill-heading {
  justify-content: space-between;
  margin-bottom: 1.5rem;
  .section-title {
    margin-bottom: 0;
  }
}
.back-to-order i,
.copy-waybill i {
  margin-right: 0.5rem;
}
.waybill-body {
  min-height: 320px;
}
.waybill-card {
  margin-bottom: 1.5rem;
}
.waybill-label,
.waybill-info dt {
  color: var(--el-text-color-secondary);
  font-size: 0.875rem;
}
.waybill-label {
  margin-top: 0;
}
.waybill-number {
  font-size: clamp(1.5rem, 4vw, 2rem);
  font-family: monospace;
  letter-spacing: 0.05em;
  overflow-wrap: anywhere;
}
.waybill-info {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 1.25rem;
  margin: 1.5rem 0;
  dd {
    margin: 0.35rem 0 0;
  }
}
.waybill-order {
  border-top: 1px solid var(--el-border-color-lighter);
  padding-top: 1rem;
  overflow-wrap: anywhere;
}
.waybill-content {
  display: grid;
  grid-template-columns: minmax(0, 1.7fr) minmax(260px, 1fr);
  gap: 1.5rem;
  align-items: start;
}
.receiver-card p {
  margin: 0 0 0.75rem;
  &:last-child {
    margin-bottom: 0;
  }
}
.receiver-name {
  font-weight: 600;
}
.receiver-address,
.parcel-name {
  overflow-wrap: anywhere;
}
.parcel-items {
  list-style: none;
  padding: 0;
  margin: 0;
  li {
    display: flex;
    align-items: center;
    gap: 0.75rem;
    & + li {
      margin-top: 1rem;
    }
  }
}
.parcel-image,
.parcel-placeholder {
  width: 48px;
  height: 48px;
  flex-shrink: 0;
  border-radius: 6px;
}
.parcel-placeholder {
  display: grid;
  place-items: center;
  font-size: 1.5rem;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
}
.parcel-name {
  flex: 1;
}
.parcel-quantity {
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}
@media (max-width: 768px) {
  .waybill-content {
    grid-template-columns: minmax(0, 1fr);
    gap: 0;
  }
}
</style>
