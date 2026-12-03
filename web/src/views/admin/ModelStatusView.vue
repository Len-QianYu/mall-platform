<template>
  <div class="model-page">
    <div class="page-heading">
      <div>
        <h2>{{ t('模型状态') }}</h2>
        <p>{{ t('查看智能客服首选模型、保底模型和最近调用情况') }}</p>
      </div>
      <ElButton :loading="loading" @click="load"
        ><i class="bi bi-arrow-clockwise"></i>{{ t('刷新') }}</ElButton
      >
    </div>
    <ElAlert v-if="error" :title="t(error)" type="error" :closable="false" show-icon />
    <template v-if="status">
      <ElCard shadow="never" class="routing-card">
        <div class="active-model">
          <span>{{ t('当前路由模型') }}</span>
          <strong>{{ providerLabel(status.activeProvider) }} · {{ status.activeModel }}</strong>
          <ElTag :type="status.activeProvider === 'deepseek' ? 'success' : 'warning'">{{
            t(status.activeProvider === 'deepseek' ? '使用首选模型' : '使用保底模型')
          }}</ElTag>
        </div>
        <ElDescriptions :column="2" border>
          <ElDescriptionsItem :label="t('首选模型')"
            >DeepSeek · {{ status.preferredModel }}</ElDescriptionsItem
          >
          <ElDescriptionsItem :label="t('最近成功使用')">{{
            status.lastUsedProvider ? providerLabel(status.lastUsedProvider) : t('尚未调用')
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('保底原因')">{{
            status.fallbackReason ? reason(status.fallbackReason) : t('无')
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('下次首选重试')">{{
            status.retryAt
              ? formatDateTime(status.retryAt)
              : t(
                  ['NOT_CONFIGURED', 'PRIMARY_DISABLED'].includes(status.fallbackReason ?? '')
                    ? '配置并启用首选模型后重启生效'
                    : '下一次请求尝试首选模型',
                )
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('保底调用次数')">{{
            status.fallbackUses
          }}</ElDescriptionsItem>
          <ElDescriptionsItem :label="t('本次服务启动')">{{
            formatDateTime(status.startedAt)
          }}</ElDescriptionsItem>
        </ElDescriptions>
      </ElCard>
      <div class="provider-grid">
        <ElCard v-for="provider in status.providers" :key="provider.id" shadow="never">
          <template #header
            ><div class="provider-heading">
              <strong>{{ t(provider.label) }}</strong
              ><ElTag :type="tagType(provider)">{{
                t(modelStateLabels[provider.state] ?? provider.state)
              }}</ElTag>
            </div></template
          >
          <p class="model-name">{{ provider.model }}</p>
          <ElDescriptions :column="1" border>
            <ElDescriptionsItem :label="t('密钥配置')">{{
              t(provider.configured ? '已配置' : '未配置')
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('调用 / 成功 / 失败')"
              >{{ provider.attempts }} / {{ provider.successes }} /
              {{ provider.failures }}</ElDescriptionsItem
            >
            <ElDescriptionsItem :label="t('最近调用')">{{
              date(provider.lastAttemptAt)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('最近成功')">{{
              date(provider.lastSuccessAt)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('最近失败')">{{
              date(provider.lastFailureAt)
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('最近耗时')">{{
              provider.lastLatencyMs === null ? '—' : `${provider.lastLatencyMs} ms`
            }}</ElDescriptionsItem>
            <ElDescriptionsItem :label="t('失败原因')">{{
              provider.failureCode ? reason(provider.failureCode) : '—'
            }}</ElDescriptionsItem>
          </ElDescriptions>
        </ElCard>
      </div>
      <ElCard shadow="never">
        <template #header
          ><strong>{{ t('最近模型切换') }}</strong></template
        >
        <ElTable :data="status.recentSwitches" :empty-text="t('暂无模型切换记录')">
          <ElTableColumn :label="t('切换时间')" min-width="165"
            ><template #default="{ row }">{{ formatDateTime(row.at) }}</template></ElTableColumn
          >
          <ElTableColumn :label="t('原模型')" min-width="120"
            ><template #default="{ row }">{{ providerLabel(row.from) }}</template></ElTableColumn
          >
          <ElTableColumn :label="t('保底模型')" min-width="120"
            ><template #default="{ row }">{{ providerLabel(row.to) }}</template></ElTableColumn
          >
          <ElTableColumn :label="t('切换原因')" min-width="170"
            ><template #default="{ row }">{{ reason(row.reason) }}</template></ElTableColumn
          >
        </ElTable>
      </ElCard>
      <p class="status-note">
        {{
          t(
            '状态来自最近实际调用，不会查询账户余额或发送付费探测请求；统计在 Python 服务重启后重新开始。',
          )
        }}
      </p>
    </template>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDescriptions,
  ElDescriptionsItem,
  ElTable,
  ElTableColumn,
  ElTag,
} from 'element-plus'
import { t } from '@/i18n'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import { formatDateTime } from '@/utils/format'
import {
  modelFailureLabels,
  modelStateLabels,
  type ModelProviderStatus,
  type ModelStatus,
} from '@/types/modelStatus'

const status = ref<ModelStatus | null>(null)
const loading = ref(false)
const error = ref('')
const providerLabel = (id: string) =>
  id === 'deepseek' ? 'DeepSeek' : id === 'modelscope' ? t('魔搭 · 千问') : id
const reason = (code: string) => t(modelFailureLabels[code] ?? '模型服务暂不可用')
const date = (value: string | null) => (value ? formatDateTime(value) : '—')
const tagType = (provider: ModelProviderStatus) =>
  provider.state === 'available' ? 'success' : provider.state === 'unavailable' ? 'danger' : 'info'
async function load() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    const { data } = await request.get<{
      status: boolean
      payload: { modelStatus: ModelStatus; message?: string }
    }>('/admin/ai/models/status')
    if (!data.status || !data.payload.modelStatus) throw new Error('invalid response')
    status.value = data.payload.modelStatus
  } catch (failure) {
    status.value = null
    error.value = apiErrorMessage(failure, '模型状态查询失败，请检查 Python 服务后重试')
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped lang="scss">
.model-page {
  display: grid;
  gap: 1.25rem;
}
.page-heading,
.provider-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
}
.page-heading h2 {
  margin: 0 0 0.4rem;
}
.page-heading p,
.status-note {
  color: var(--el-text-color-secondary);
  font-size: 0.9rem;
  margin: 0;
}
.active-model {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.8rem;
  margin-bottom: 1.2rem;
}
.active-model strong {
  font-size: 1.25rem;
  overflow-wrap: anywhere;
}
.provider-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1.25rem;
}
.model-name {
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
  margin-top: 0;
}
.status-note {
  line-height: 1.6;
}
@media (max-width: 800px) {
  .provider-grid {
    grid-template-columns: 1fr;
  }
  .page-heading {
    align-items: flex-start;
  }
}
</style>
