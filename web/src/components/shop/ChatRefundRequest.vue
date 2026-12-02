<template>
  <section class="chat-refund-request" aria-labelledby="chat-refund-request-title">
    <h3 id="chat-refund-request-title">{{ t('申请退款') }}</h3>
    <p>{{ t('订单号') }}：{{ order.orderNo }}</p>
    <label for="chat-refund-reason">{{ t('退款理由') }}</label>
    <select id="chat-refund-reason" v-model="reason" :disabled="disabled">
      <option disabled value="">{{ t('请选择退款理由') }}</option>
      <option v-for="(label, code) in REFUND_REASONS" :key="code" :value="code">
        {{ t(label) }}
      </option>
    </select>
    <p>{{ t('填写理由后生成确认卡片，确认提交后等待管理员审核') }}</p>
    <div class="refund-request-actions">
      <button type="button" class="refund-prepare" :disabled="disabled || !reason" @click="prepare">
        {{ t('生成确认卡片') }}
      </button>
      <button type="button" :disabled="disabled" @click="emit('cancel')">{{ t('取消') }}</button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { t } from '@/i18n'
import { REFUND_REASONS } from '@/constants/refundReasons'
import type { ChatOrder } from '@/utils/chat'
import type { RefundReason } from '@/types/api'

const props = defineProps<{ order: ChatOrder; disabled: boolean }>()
const emit = defineEmits<{ prepare: [reason: RefundReason]; cancel: [] }>()
const reason = ref<RefundReason | ''>('')
watch(
  () => props.order.id,
  () => {
    reason.value = ''
  },
)
function prepare() {
  if (!props.disabled && reason.value) emit('prepare', reason.value)
}
</script>

<style scoped lang="scss">
.chat-refund-request {
  padding: 14px;
  margin-top: 12px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 12px;
  background: var(--el-bg-color);
  color: var(--el-text-color-primary);
  font-size: 12px;
  h3 {
    margin: 0 0 10px;
    font-size: 14px;
  }
  p {
    overflow-wrap: anywhere;
  }
  select {
    display: block;
    width: 100%;
    margin-top: 6px;
    padding: 8px;
    border: 1px solid var(--el-border-color);
    border-radius: 7px;
    background: var(--el-bg-color);
    color: var(--el-text-color-primary);
  }
}
.refund-request-actions {
  display: flex;
  gap: 8px;
  button {
    padding: 7px 10px;
    border: 0;
    border-radius: 7px;
    cursor: pointer;
  }
  button:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.refund-prepare {
  background: var(--el-color-primary);
  color: #fff;
}
</style>
