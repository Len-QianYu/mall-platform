<template>
  <div v-loading="loading" class="address-book">
    <div class="address-toolbar">
      <ElSelect
        v-if="addresses.length"
        v-model="selectedId"
        class="address-select"
        :placeholder="t('选择收货地址')"
        :disabled="working"
        filterable
      >
        <ElOption
          v-for="address in addresses"
          :key="address.id"
          :value="address.id"
          :label="addressLabel(address)"
        />
      </ElSelect>
      <ElButton
        class="add-address"
        type="primary"
        :disabled="loading || working || !!loadError || addresses.length >= 20"
        @click="openEditor()"
      >
        <AppIcon name="plus" aria-hidden="true" />{{ t('新增地址') }}
      </ElButton>
    </div>
    <div v-if="loadError" class="address-load-error" role="alert">
      {{ t(loadError) }}
      <ElButton :loading="loading" @click="loadAddresses()">{{ t('重试') }}</ElButton>
    </div>
    <div v-else-if="selectedAddress" class="address-details">
      <div class="address-contact">
        <strong>{{ userStore.name }}</strong>
        <span>{{ selectedAddress.receiverPhone }}</span>
        <ElTag v-if="selectedAddress.isDefault" size="small">{{ t('默认地址') }}</ElTag>
      </div>
      <p class="address-text">{{ selectedAddress.receiverAddress }}</p>
      <div class="address-actions">
        <ElButton class="edit-address" :disabled="working" @click="openEditor(selectedAddress)">{{
          t('编辑')
        }}</ElButton>
        <ElButton
          v-if="!selectedAddress.isDefault"
          class="default-address"
          :disabled="working"
          @click="makeDefault"
          >{{ t('设为默认') }}</ElButton
        >
        <ElButton
          class="delete-address"
          type="danger"
          plain
          :disabled="working"
          @click="deleteAddress"
          >{{ t('删除') }}</ElButton
        >
      </div>
    </div>
    <ElEmpty v-else-if="!loading" :description="t('暂无收货地址，请添加地址')" />
    <p class="address-book-hint">
      {{ t('最多保存20个地址，结算时可下拉切换。收货人使用当前账号的用户名。') }}
    </p>
    <ElButton
      v-if="returnTo"
      class="return-checkout"
      :disabled="working || loading || !selectedAddress"
      @click="returnToOrder()"
      >{{ t('返回下单') }}</ElButton
    >

    <ElDialog
      v-model="editorVisible"
      :title="t(editingId ? '编辑收货地址' : '新增收货地址')"
      width="min(520px, 92vw)"
      :close-on-click-modal="false"
      :before-close="closeEditor"
    >
      <ElForm
        ref="formRef"
        :model="form"
        :rules="rules"
        :label-width="formLabelWidth('90px')"
        :disabled="working"
      >
        <ElFormItem :label="t('收货人')"
          ><ElInput :model-value="userStore.name" disabled
        /></ElFormItem>
        <ElFormItem :label="t('地址标签')" prop="label"
          ><ElInput v-model="form.label" maxlength="32" :placeholder="t('例如：家、公司（选填）')"
        /></ElFormItem>
        <ElFormItem :label="t('手机号')" prop="receiverPhone"
          ><ElInput v-model="form.receiverPhone" maxlength="11" autocomplete="shipping tel"
        /></ElFormItem>
        <ElFormItem :label="t('收货地址')" prop="receiverAddress"
          ><ElInput
            v-model="form.receiverAddress"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            :placeholder="t('省 / 市 / 区 / 街道 / 门牌号')"
            autocomplete="shipping street-address"
        /></ElFormItem>
        <ElFormItem
          ><ElCheckbox
            v-model="form.isDefault"
            :disabled="addresses.length === 0 || editingDefault"
            >{{ t('设为默认地址') }}</ElCheckbox
          ></ElFormItem
        >
      </ElForm>
      <template #footer>
        <ElButton :disabled="working" @click="editorVisible = false">{{ t('取消') }}</ElButton>
        <ElButton class="save-address" type="primary" :loading="working" @click="saveAddress">{{
          returnTo ? t('保存并返回下单') : t('保存')
        }}</ElButton>
      </template>
    </ElDialog>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  ElButton,
  ElCheckbox,
  ElDialog,
  ElEmpty,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElSelect,
  ElTag,
  vLoading,
  type FormInstance,
  type FormRules,
} from 'element-plus'
import { t, formLabelWidth } from '@/i18n'
import request from '@/utils/request'
import type { ApiResult, ShippingAddress } from '@/types/api'
import { useUserStore } from '@/stores/user'

const props = withDefaults(defineProps<{ returnTo?: string }>(), { returnTo: '' })
const router = useRouter()
const userStore = useUserStore()
const addresses = ref<ShippingAddress[]>([])
const selectedId = ref<number>()
const selectedAddress = computed(() =>
  addresses.value.find((address) => address.id === selectedId.value),
)
const loading = ref(false)
const working = ref(false)
const loadError = ref('')
const editorVisible = ref(false)
const editingId = ref<number>()
const editingDefault = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ label: '', receiverPhone: '', receiverAddress: '', isDefault: false })
const rules: FormRules = {
  receiverPhone: [
    {
      required: true,
      pattern: /^1[3-9]\d{9}$/,
      get message() {
        return t('请输入有效的手机号')
      },
      trigger: 'blur',
    },
  ],
  receiverAddress: [
    {
      required: true,
      whitespace: true,
      max: 255,
      get message() {
        return t('请输入收货地址，最多255个字符')
      },
      trigger: 'blur',
    },
  ],
  label: [
    {
      max: 32,
      get message() {
        return t('地址标签最多32个字符')
      },
      trigger: 'blur',
    },
  ],
}
const addressLabel = (address: ShippingAddress) =>
  `${address.isDefault ? `${t('默认地址')} · ` : ''}${address.label ? `${address.label} · ` : ''}${address.receiverPhone} · ${address.receiverAddress}`

const loadAddresses = async (preferredId = selectedId.value) => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const { data } =
      await request.get<ApiResult<{ addresses: ShippingAddress[] }>>('/user/addresses')
    if (!data.status) {
      loadError.value = data.payload.message || '加载收货地址失败，请重试'
      return
    }
    addresses.value = data.payload.addresses
    selectedId.value =
      addresses.value.find((address) => address.id === preferredId)?.id ??
      addresses.value.find((address) => address.isDefault)?.id ??
      addresses.value[0]?.id
  } catch {
    loadError.value = '加载收货地址失败，请重试'
  } finally {
    loading.value = false
  }
}
onMounted(() => {
  void loadAddresses()
})

const openEditor = async (address?: ShippingAddress) => {
  if (working.value || loading.value || loadError.value) return
  editingId.value = address?.id
  editingDefault.value = address?.isDefault === true
  Object.assign(form, {
    label: address?.label ?? '',
    receiverPhone: address?.receiverPhone ?? userStore.user?.user.phone ?? '',
    receiverAddress: address?.receiverAddress ?? '',
    isDefault: address?.isDefault ?? addresses.value.length === 0,
  })
  editorVisible.value = true
  await nextTick()
  formRef.value?.clearValidate()
}
const closeEditor = (done: () => void) => {
  if (!working.value) done()
}
const returnToOrder = (addressId = selectedId.value) => {
  if (!props.returnTo || !addressId) return
  const destination = router.resolve(props.returnTo)
  if (destination.name === 'checkout')
    void router.replace({
      path: destination.path,
      query: { ...destination.query, addressId: String(addressId) },
    })
}
const saveAddress = async () => {
  if (working.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid || working.value) return
  working.value = true
  try {
    const fields = {
      ...form,
      label: form.label.trim(),
      receiverPhone: form.receiverPhone.trim(),
      receiverAddress: form.receiverAddress.trim(),
    }
    const { data } = await request.post<ApiResult<{ address: ShippingAddress }>>(
      editingId.value ? `/user/addresses/${editingId.value}/update` : '/user/addresses/create',
      fields,
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '保存失败'))
      return
    }
    editorVisible.value = false
    ElMessage.success(t('收货地址已保存'))
    if (props.returnTo) returnToOrder(data.payload.address.id)
    else await loadAddresses(data.payload.address.id)
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    working.value = false
  }
}
const makeDefault = async () => {
  const address = selectedAddress.value
  if (!address || working.value || loading.value) return
  working.value = true
  try {
    const { data } = await request.post<ApiResult>(`/user/addresses/${address.id}/default`)
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '保存失败'))
      return
    }
    ElMessage.success(t('默认地址已更新'))
    await loadAddresses(address.id)
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    working.value = false
  }
}
const deleteAddress = async () => {
  const address = selectedAddress.value
  if (!address || working.value || loading.value) return
  working.value = true
  try {
    await ElMessageBox.confirm(
      t('删除这个收货地址吗？已有订单的收货信息将保留。'),
      t('删除收货地址'),
      { type: 'warning' },
    )
    const { data } = await request.post<ApiResult>(`/user/addresses/${address.id}/delete`)
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '删除失败'))
      return
    }
    ElMessage.success(t('收货地址已删除'))
    await loadAddresses()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(t('删除失败'))
  } finally {
    working.value = false
  }
}
</script>

<style scoped lang="scss">
.address-book {
  min-height: 220px;
}
.address-toolbar,
.address-contact,
.address-actions,
.address-load-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.75rem;
}
.address-select {
  flex: 1;
  min-width: 220px;
}
.add-address .app-icon {
  margin-right: 0.35rem;
}
.address-details {
  margin-top: 1rem;
  padding: 1rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}
.address-text {
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.address-actions .el-button {
  margin-left: 0;
}
.address-book-hint {
  margin-top: 1rem;
  color: var(--el-text-color-secondary);
  font-size: 0.875rem;
  line-height: 1.6;
}
.address-load-error {
  margin-top: 1rem;
  color: var(--el-color-danger);
}
</style>
