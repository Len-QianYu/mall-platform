<template>
  <ElDialog
    :model-value="modelValue"
    :title="t('审核退款')"
    width="440px"
    align-center
    class="admin-form-dialog"
    :close-on-click-modal="!submitting"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <p class="refund-order-no">{{ t('订单号') }}：{{ order?.orderNo }}</p>
    <dl class="refund-review-summary">
      <div>
        <dt>{{ t('退款金额') }}</dt>
        <dd>{{ formatMoney(order?.totalAmount) }}</dd>
      </div>
      <div>
        <dt>{{ t('退款理由') }}</dt>
        <dd>{{ t(refundReasonLabel(order?.refundReason)) }}</dd>
      </div>
      <div>
        <dt>{{ t('申请时间') }}</dt>
        <dd>{{ formatDateTime(order?.refundRequestedAt) }}</dd>
      </div>
    </dl>
    <ElForm label-position="top" @submit.prevent="submit">
      <ElFormItem :label="t('审核结果')" required>
        <ElRadioGroup v-model="decision" :disabled="submitting">
          <ElRadioButton value="approve">{{ t('同意退款') }}</ElRadioButton>
          <ElRadioButton value="reject">{{ t('驳回退款') }}</ElRadioButton>
        </ElRadioGroup>
      </ElFormItem>
      <ElFormItem v-if="decision === 'reject'" :label="t('驳回理由')" required>
        <ElInput
          v-model="reason"
          type="textarea"
          :rows="4"
          :maxlength="200"
          show-word-limit
          :disabled="submitting"
          :placeholder="t('请填写驳回理由，用户将看到此内容')"
        />
      </ElFormItem>
    </ElForm>
    <p v-if="decision" class="refund-reject-note">
      {{
        t(
          decision === 'reject'
            ? '驳回后，用户可查看理由并重新申请退款。'
            : '同意退款后，款项将原路退回。',
        )
      }}
    </p>
    <template #footer>
      <ElButton :disabled="submitting" @click="emit('update:modelValue', false)">{{
        t('取消')
      }}</ElButton>
      <ElButton
        :type="decision === 'reject' ? 'danger' : 'primary'"
        :disabled="!decision || (decision === 'reject' && !reason.trim())"
        :loading="submitting"
        @click="submit"
      >
        {{ t(decision === 'reject' ? '确认驳回' : '确认退款') }}
      </ElButton>
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import {
  ElButton,
  ElDialog,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElRadioButton,
  ElRadioGroup,
} from 'element-plus'
import type { ApiResult, Order } from '@/types/api'
import { t } from '@/i18n'
import request from '@/utils/request'
import { formatDateTime, formatMoney } from '@/utils/format'
import { refundReasonLabel } from '@/constants/refundReasons'

const props = defineProps<{ modelValue: boolean; order: Order | null }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; reviewed: [id: number] }>()
const reason = ref('')
const decision = ref<'' | 'approve' | 'reject'>('')
const submitting = ref(false)
watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      reason.value = ''
      decision.value = ''
    }
  },
)

const submit = async () => {
  if (
    submitting.value ||
    !props.order ||
    !decision.value ||
    (decision.value === 'reject' && !reason.value.trim())
  )
    return
  const order = props.order
  submitting.value = true
  try {
    const rejecting = decision.value === 'reject'
    const { data } = await request.post<ApiResult>(
      rejecting ? '/admin/order/refund/reject' : '/admin/order/refund',
      {
        id: order.id,
        refundRequestId: order.refundRequestId,
        ...(rejecting ? { reason: reason.value.trim() } : {}),
      },
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '审核退款失败'))
      return
    }
    ElMessage.success(t(rejecting ? '退款申请已驳回' : '已同意退款，款项已原路退回'))
    emit('update:modelValue', false)
    emit('reviewed', order.id)
  } catch {
    ElMessage.error(t('审核退款失败'))
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.refund-review-summary {
  display: grid;
  gap: 0.625rem;
  margin: 1rem 0 1.25rem;
  padding: 1rem;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  font-size: 0.875rem;
}
.refund-review-summary div {
  display: flex;
  justify-content: space-between;
  gap: 1rem;
}
.refund-review-summary dt {
  flex-shrink: 0;
  color: var(--el-text-color-secondary);
}
.refund-review-summary dd {
  margin: 0;
  text-align: right;
  overflow-wrap: anywhere;
}
.refund-order-no,
.refund-reject-note {
  color: var(--el-text-color-secondary);
  font-size: 0.875rem;
  overflow-wrap: anywhere;
}
</style>
