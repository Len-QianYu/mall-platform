<template>
  <ElDialog
    v-model="visible"
    :title="t('申请退款')"
    width="min(460px, calc(100vw - 2rem))"
    :close-on-click-modal="!submitting"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
  >
    <template v-if="order">
      <ElDescriptions :column="1" border>
        <ElDescriptionsItem :label="t('订单号')">{{ order.orderNo }}</ElDescriptionsItem>
        <ElDescriptionsItem :label="t('退款金额')">
          {{ formatMoney(order.totalAmount) }}
        </ElDescriptionsItem>
      </ElDescriptions>
      <ElAlert
        class="refund-notice"
        :title="t('提交后等待管理员审核，同意后款项将原路退回。')"
        type="info"
        :closable="false"
        show-icon
      />
      <ElForm :model="form" label-position="top" @submit.prevent="submit">
        <ElFormItem :label="t('退款理由')" required>
          <ElSelect
            v-model="form.reason"
            :placeholder="t('请选择退款理由')"
            :disabled="submitting"
            style="width: 100%"
          >
            <ElOption
              v-for="(label, reason) in REFUND_REASONS"
              :key="reason"
              :label="t(label)"
              :value="reason"
            />
          </ElSelect>
        </ElFormItem>
      </ElForm>
    </template>
    <template #footer>
      <ElButton :disabled="submitting" @click="visible = false">{{ t('取消') }}</ElButton>
      <ElButton type="primary" :loading="submitting" :disabled="!form.reason" @click="submit">
        {{ t('提交申请') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import {
  ElAlert,
  ElButton,
  ElDescriptions,
  ElDescriptionsItem,
  ElDialog,
  ElForm,
  ElFormItem,
  ElOption,
  ElSelect,
} from 'element-plus'
import { t } from '@/i18n'
import type { Order, RefundReason } from '@/types/api'
import { REFUND_REASONS } from '@/constants/refundReasons'
import { formatMoney } from '@/utils/format'
import { requestOrderRefund } from '@/utils/order'

const props = defineProps<{ order: Order | null }>()
const visible = defineModel<boolean>({ default: false })
const emit = defineEmits<{ submitted: [] }>()
const form = reactive({ reason: undefined as RefundReason | undefined })
const submitting = ref(false)

watch([visible, () => props.order?.id], () => {
  if (visible.value && !submitting.value) form.reason = undefined
})

const submit = async () => {
  if (!props.order || !form.reason || submitting.value) return
  submitting.value = true
  try {
    if (await requestOrderRefund(props.order.id, form.reason)) {
      visible.value = false
      emit('submitted')
    }
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.refund-notice {
  margin: 1rem 0;
}
</style>
