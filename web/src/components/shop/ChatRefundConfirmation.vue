<template>
  <section class="chat-refund-confirmation" aria-labelledby="chat-refund-title">
    <h3 id="chat-refund-title">{{ t('确认退款申请') }}</h3>
    <p>{{ t('订单号') }}：{{ confirmation.order_no }}</p>
    <p class="refund-products">{{ confirmation.product_summary }}</p>
    <p>{{ t('订单金额') }}：{{ formatMoney(confirmation.total_amount) }}</p>
    <p>{{ t('退款理由') }}：{{ t(refundReasonLabel(confirmation.reason)) }}</p>
    <p class="refund-notice" role="status">{{ t(notice) }}</p>
    <div class="refund-actions">
      <template v-if="confirmation.status === 'PENDING' && !expired">
        <button
          type="button"
          class="refund-confirm"
          :disabled="disabled"
          @click="emit('respond', 'confirm')"
        >
          {{ t('确认提交') }}
        </button>
        <button
          type="button"
          class="refund-cancel"
          :disabled="disabled"
          @click="emit('respond', 'cancel')"
        >
          {{ t('取消确认') }}
        </button>
      </template>
      <RouterLink :to="`/orders/${confirmation.order_id}`">{{ t('查看订单') }}</RouterLink>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { t } from '@/i18n'
import { refundReasonLabel } from '@/constants/refundReasons'
import { formatMoney } from '@/utils/format'
import type { ChatRefundConfirmation } from '@/utils/chat'

const props = defineProps<{ confirmation: ChatRefundConfirmation; disabled: boolean }>()
const emit = defineEmits<{ respond: [decision: 'confirm' | 'cancel'] }>()
const now = ref(Date.now())
const timer = window.setInterval(() => {
  now.value = Date.now()
}, 1000)
onBeforeUnmount(() => window.clearInterval(timer))
const expired = computed(() => now.value >= Date.parse(props.confirmation.expires_at))
const notice = computed(() => {
  if (props.confirmation.status === 'SUBMITTED') return '退款申请已提交，请查看订单进度'
  if (props.confirmation.status === 'CANCELLED') return '本次退款确认已取消，未提交申请'
  if (props.confirmation.status === 'EXPIRED' || expired.value)
    return '退款确认已过期，请重新发起申请'
  return '核对后确认提交，申请将等待管理员审核；此确认在 5 分钟内有效'
})
</script>

<style scoped lang="scss">
.chat-refund-confirmation {
  padding: 14px;
  margin-top: 12px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: 12px;
  background: var(--el-color-warning-light-9);
  color: var(--el-text-color-primary);
  font-size: 12px;
  overflow-wrap: anywhere;
  h3 {
    margin: 0 0 10px;
    font-size: 14px;
  }
  p {
    margin: 6px 0;
  }
}
.refund-products,
.refund-notice {
  color: var(--el-text-color-secondary);
}
.refund-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  button {
    padding: 7px 10px;
    border: 0;
    border-radius: 7px;
  }
  button:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
  a {
    color: var(--el-color-primary);
  }
}
.refund-confirm {
  background: var(--el-color-primary);
  color: #fff;
}
.refund-cancel {
  background: var(--el-bg-color);
  color: var(--el-text-color-regular);
}
</style>
