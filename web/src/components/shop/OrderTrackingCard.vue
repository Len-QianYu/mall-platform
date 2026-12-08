<template>
  <ElCard id="order-tracking" shadow="never" class="tracking-card">
    <template #header>
      <div class="tracking-heading">
        <span class="card-title"
          ><AppIcon name="truck" weight="duotone" class="icon-tone-info" aria-hidden="true" />
          {{ t(title) }}</span
        >
        <ElTag type="warning" size="small">{{ t('模拟物流') }}</ElTag>
        <ElButton
          class="refresh-tracking"
          link
          type="primary"
          :loading="loading"
          @click="emit('refresh')"
        >
          {{ t('刷新物流') }}
        </ElButton>
      </div>
    </template>
    <ElAlert
      type="info"
      :title="t('物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺')"
      :closable="false"
      show-icon
    />
    <template v-if="tracking">
      <div class="tracking-summary" aria-live="polite">
        <ElTag :type="tracking.status === 'DELIVERED' ? 'warning' : 'primary'">{{
          t(tracking.statusLabel)
        }}</ElTag>
        <p>{{ t(tracking.summary) }}</p>
        <p v-if="tracking.status === 'DELIVERED'" class="text-secondary">
          {{ t('模拟签收不会自动确认收货，请收到商品后再确认收货') }}
        </p>
      </div>
      <dl v-if="showWaybillInfo && tracking.trackingNo" class="tracking-info">
        <div>
          <dt>{{ t('配送方式') }}</dt>
          <dd>{{ t(tracking.carrier) }}</dd>
        </div>
        <div>
          <dt>{{ t('模拟运单号') }}</dt>
          <dd>{{ tracking.trackingNo }}</dd>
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
      <div
        v-if="horizontal && steps.length"
        class="tracking-steps-scroll"
        tabindex="0"
        :aria-label="t('物流轨迹')"
      >
        <ElSteps class="tracking-steps" :active="activeStep" align-center>
          <ElStep
            v-for="step in steps"
            :key="step.code"
            :title="t(step.label)"
            :status="step.state"
            :aria-current="step.current ? 'step' : undefined"
          >
            <template #description>
              <time v-if="step.event" :datetime="step.event.occurredAt">{{
                formatDateTime(step.event.occurredAt)
              }}</time>
              <span v-if="step.event?.location">{{ t(step.event.location) }}</span>
            </template>
          </ElStep>
        </ElSteps>
      </div>
      <ElTimeline v-else-if="!horizontal && events.length" class="tracking-timeline">
        <ElTimelineItem
          v-for="(event, index) in events"
          :key="`${event.status}-${event.occurredAt}`"
          :timestamp="formatDateTime(event.occurredAt)"
          :type="index === 0 ? 'primary' : 'info'"
          :hollow="index !== 0"
          placement="top"
        >
          <div class="tracking-event-title">
            <strong>{{ t(event.statusLabel) }}</strong>
            <ElTag v-if="event.simulated" size="small" type="info">{{ t('模拟') }}</ElTag>
          </div>
          <p>{{ t(event.description) }}</p>
          <span v-if="event.location" class="text-secondary">{{ t(event.location) }}</span>
        </ElTimelineItem>
      </ElTimeline>
      <p class="tracking-updated text-secondary">
        {{ t('查询时间：{date}', { date: formatDateTime(tracking.queriedAt) }) }}
      </p>
    </template>
    <p v-else class="tracking-summary" role="status">{{ t('物流暂时无法加载，请刷新重试') }}</p>
    <p v-if="error" class="tracking-error" role="alert">
      {{ t('刷新物流失败，当前显示上次查询结果') }}
    </p>
  </ElCard>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElStep,
  ElSteps,
  ElTag,
  ElTimeline,
  ElTimelineItem,
} from 'element-plus'
import type { OrderTracking, OrderTrackingEvent, OrderTrackingStatus } from '@/types/api'
import { t } from '@/i18n'
import { formatDateTime } from '@/utils/format'

const props = withDefaults(
  defineProps<{
    tracking: OrderTracking | null
    loading: boolean
    error: boolean
    title?: string
    showWaybillInfo?: boolean
    horizontal?: boolean
  }>(),
  { title: '订单到哪了', showWaybillInfo: true, horizontal: false },
)
const emit = defineEmits<{ refresh: [] }>()
const events = computed(() => [...(props.tracking?.events ?? [])].reverse())

const TRANSPORT_STEPS: { code: OrderTrackingStatus; label: string }[] = [
  { code: 'SHIPPED', label: '已出库' },
  { code: 'COLLECTED', label: '已揽收' },
  { code: 'IN_TRANSIT', label: '运输中' },
  { code: 'ARRIVED', label: '已到达配送站' },
  { code: 'OUT_FOR_DELIVERY', label: '派送中' },
  { code: 'DELIVERED', label: '模拟已签收' },
]
type TrackingStep = {
  code: OrderTrackingStatus
  label: string
  state: 'finish' | 'process' | 'wait'
  current: boolean
  event?: OrderTrackingEvent
}
const steps = computed<TrackingStep[]>(() => {
  const tracking = props.tracking
  if (!tracking) return []
  const eventFor = (code: OrderTrackingStatus) =>
    tracking.events.find((event) => event.status === code)
  if (tracking.status === 'COMPLETED') {
    // 提前确认收货时仅展示实际发生的节点，不补造后续运输与签收。
    return [
      ...TRANSPORT_STEPS.filter((step) => eventFor(step.code)).map((step) => ({
        ...step,
        state: 'finish' as const,
        current: false,
        event: eventFor(step.code),
      })),
      {
        code: 'COMPLETED',
        label: '已确认收货',
        state: 'finish',
        current: true,
        event: eventFor('COMPLETED'),
      },
    ]
  }
  const current = TRANSPORT_STEPS.findIndex((step) => step.code === tracking.status)
  if (current < 0) return []
  return TRANSPORT_STEPS.map((step, index) => ({
    ...step,
    state:
      index < current || (index === current && tracking.status === 'DELIVERED')
        ? 'finish'
        : index === current
          ? 'process'
          : 'wait',
    current: index === current,
    event: index <= current ? eventFor(step.code) : undefined,
  }))
})
const activeStep = computed(() => {
  const index = steps.value.findIndex((step) => step.state === 'process')
  return index >= 0 ? index : steps.value.length
})
</script>

<style scoped lang="scss">
.tracking-card {
  margin-bottom: 1.5rem;
  scroll-margin-top: 5rem;
}
.tracking-heading,
.tracking-event-title {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  flex-wrap: wrap;
}
.refresh-tracking {
  margin-left: auto;
}
.tracking-summary {
  margin: 1.25rem 0;
  p {
    margin: 0.5rem 0 0;
  }
}
.tracking-info {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 1rem;
  margin: 0 0 1.5rem;
  dt {
    color: var(--el-text-color-secondary);
    font-size: 0.875rem;
  }
  dd {
    margin: 0.35rem 0 0;
    overflow-wrap: anywhere;
  }
}
.tracking-timeline {
  padding-left: 0.5rem;
  p {
    margin: 0.5rem 0;
  }
}
.tracking-updated {
  margin-bottom: 0;
  font-size: 0.875rem;
}
.tracking-steps-scroll {
  overflow-x: auto;
  padding: 0.5rem 0 1rem;
  margin-bottom: 0.5rem;
}
.tracking-steps {
  --tracking-step-color: #9fdb1d;
  min-width: 660px;
  :deep(.el-step__head.is-finish),
  :deep(.el-step__head.is-process) {
    color: var(--tracking-step-color);
    border-color: var(--tracking-step-color);
  }
  :deep(.el-step__head.is-finish .el-step__icon),
  :deep(.el-step__head.is-process .el-step__icon) {
    background: var(--tracking-step-color);
    color: #223007;
  }
  :deep(.el-step__line-inner) {
    border-color: var(--tracking-step-color);
  }
  :deep(.el-step__head.is-finish .el-step__line) {
    background-color: var(--tracking-step-color);
  }
  :deep(.el-step__title.is-finish),
  :deep(.el-step__title.is-process) {
    color: var(--el-text-color-primary);
  }
  :deep(.el-step__description) {
    padding: 0 0.4rem;
    color: var(--el-text-color-secondary);
    time,
    span {
      display: block;
    }
    time {
      font-variant-numeric: tabular-nums;
    }
  }
}
.tracking-error {
  color: var(--el-color-danger);
}
</style>
