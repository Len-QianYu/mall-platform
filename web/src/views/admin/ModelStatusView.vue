<template>
  <div class="model-page">
    <div class="page-heading">
      <div>
        <h2>{{ t('模型状态') }}</h2>
        <p>{{ t('查看智能客服首选模型、保底模型和最近调用情况') }}</p>
      </div>
      <ElButton :loading="loading" @click="load"
        ><AppIcon name="arrow-clockwise" aria-hidden="true" />{{ t('刷新') }}</ElButton
      >
    </div>
    <ElAlert v-if="error" :title="t(error)" type="error" :closable="false" show-icon />
    <template v-if="status">
      <div class="status-grid">
        <ElCard shadow="never" class="status-card routing-card">
          <template #header>
            <div class="card-heading">
              <h3>{{ t('当前路由模型') }}</h3>
              <ElTag
                size="small"
                :type="status.activeProvider === 'deepseek' ? 'success' : 'warning'"
                >{{
                  t(status.activeProvider === 'deepseek' ? '使用首选模型' : '使用保底模型')
                }}</ElTag
              >
            </div>
          </template>
          <p class="model-name active-model">
            {{ providerLabel(status.activeProvider) }} · <strong>{{ status.activeModel }}</strong>
          </p>
          <dl class="status-details routing-details">
            <div class="detail-row">
              <dt>{{ t('首选模型') }}</dt>
              <dd>DeepSeek · {{ status.preferredModel }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('最近成功使用') }}</dt>
              <dd>
                {{
                  status.lastUsedProvider ? providerLabel(status.lastUsedProvider) : t('尚未调用')
                }}
              </dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('保底原因') }}</dt>
              <dd>{{ status.fallbackReason ? reason(status.fallbackReason) : t('无') }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('下次首选重试') }}</dt>
              <dd>
                {{
                  status.retryAt
                    ? formatDateTime(status.retryAt)
                    : t(
                        ['NOT_CONFIGURED', 'PRIMARY_DISABLED'].includes(status.fallbackReason ?? '')
                          ? '配置并启用首选模型后重启生效'
                          : '下一次请求尝试首选模型',
                      )
                }}
              </dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('保底调用次数') }}</dt>
              <dd>{{ status.fallbackUses }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('本次服务启动') }}</dt>
              <dd>{{ formatDateTime(status.startedAt) }}</dd>
            </div>
          </dl>
        </ElCard>
        <ElCard
          v-for="provider in status.providers"
          :key="provider.id"
          shadow="never"
          class="status-card provider-card"
          :class="`provider-card--${provider.id}`"
        >
          <template #header>
            <div class="card-heading">
              <h3>{{ t(provider.label) }}</h3>
              <ElTag size="small" :type="tagType(provider)">{{
                t(modelStateLabels[provider.state] ?? provider.state)
              }}</ElTag>
            </div>
          </template>
          <p class="model-name">{{ provider.model }}</p>
          <dl class="status-details">
            <div class="detail-row">
              <dt>{{ t('密钥配置') }}</dt>
              <dd>{{ t(provider.configured ? '已配置' : '未配置') }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('调用 / 成功 / 失败') }}</dt>
              <dd class="call-counts">
                {{ provider.attempts }} / {{ provider.successes }} / {{ provider.failures }}
              </dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('最近调用') }}</dt>
              <dd>{{ date(provider.lastAttemptAt) }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('最近成功') }}</dt>
              <dd>{{ date(provider.lastSuccessAt) }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('最近失败') }}</dt>
              <dd>{{ date(provider.lastFailureAt) }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('最近耗时') }}</dt>
              <dd>{{ provider.lastLatencyMs === null ? '—' : `${provider.lastLatencyMs} ms` }}</dd>
            </div>
            <div class="detail-row">
              <dt>{{ t('失败原因') }}</dt>
              <dd>{{ provider.failureCode ? reason(provider.failureCode) : '—' }}</dd>
            </div>
          </dl>
        </ElCard>
      </div>
      <ElCard shadow="never" class="switches-card">
        <template #header>
          <div class="card-heading">
            <h3>{{ t('最近模型切换') }}</h3>
          </div>
        </template>
        <ElTable
          v-if="status.recentSwitches.length"
          :data="status.recentSwitches"
          size="small"
          :max-height="260"
        >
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
        <p v-else class="empty-switches">{{ t('暂无模型切换记录') }}</p>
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
import AppIcon from '@/components/AppIcon.vue'
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElTable, ElTableColumn, ElTag } from 'element-plus'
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
  container-type: inline-size;
  display: grid;
  gap: 0.75rem;
  min-width: 0;
}
.model-page .page-heading,
.card-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  margin-bottom: 0;
}
.page-heading h2 {
  margin: 0 0 0.25rem;
  font-size: 1.375rem;
}
.page-heading p,
.status-note,
.empty-switches {
  color: var(--el-text-color-secondary);
  font-size: 0.8125rem;
  margin: 0;
}
.status-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: start;
  gap: 0.75rem;
}
.routing-card {
  --routing-color: #71717a;
  --el-text-color-secondary: color-mix(
    in srgb,
    var(--el-text-color-primary) 72%,
    var(--el-bg-color)
  );
  grid-column: 1 / -1;
  background-color: color-mix(in srgb, var(--routing-color) 12%, var(--el-bg-color));
  border-color: color-mix(in srgb, var(--routing-color) 35%, var(--el-border-color-light));

  :deep(.el-card__header) {
    background-color: color-mix(in srgb, var(--routing-color) 8%, transparent);
    border-bottom-color: color-mix(in srgb, var(--routing-color) 25%, var(--el-border-color-light));
  }
}
.status-card,
.switches-card {
  min-width: 0;

  :deep(.el-card__header) {
    padding: 0.75rem 0.875rem;
  }

  :deep(.el-card__body) {
    padding: 0.625rem 0.875rem;
  }
}
.provider-card {
  --el-text-color-secondary: color-mix(
    in srgb,
    var(--el-text-color-primary) 72%,
    var(--el-bg-color)
  );
  background-color: color-mix(in srgb, var(--provider-color) 16%, var(--el-bg-color));
  border-color: color-mix(in srgb, var(--provider-color) 35%, var(--el-border-color-light));

  :deep(.el-card__header) {
    background-color: color-mix(in srgb, var(--provider-color) 8%, transparent);
    border-bottom-color: color-mix(
      in srgb,
      var(--provider-color) 25%,
      var(--el-border-color-light)
    );
  }

  .card-heading h3 {
    color: color-mix(in srgb, var(--provider-color) 75%, var(--el-text-color-primary));
  }

  .detail-row {
    border-bottom-color: color-mix(
      in srgb,
      var(--provider-color) 20%,
      var(--el-border-color-lighter)
    );
  }
}
.provider-card--deepseek {
  --provider-color: #3b82f6;
}
.provider-card--modelscope {
  --provider-color: #8b5cf6;
}
.switches-card {
  --switches-color: #f97316;
  --switches-bg: color-mix(in srgb, var(--switches-color) 16%, var(--el-bg-color));
  --el-text-color-secondary: color-mix(
    in srgb,
    var(--el-text-color-primary) 72%,
    var(--el-bg-color)
  );
  background-color: var(--switches-bg);
  border-color: color-mix(in srgb, var(--switches-color) 35%, var(--el-border-color-light));

  :deep(.el-card__header) {
    background-color: color-mix(in srgb, var(--switches-color) 8%, transparent);
    border-bottom-color: color-mix(
      in srgb,
      var(--switches-color) 25%,
      var(--el-border-color-light)
    );
  }

  .card-heading h3 {
    color: color-mix(in srgb, #c2410c 65%, var(--el-text-color-primary));
  }

  :deep(.el-table) {
    --el-table-bg-color: var(--switches-bg);
    --el-table-tr-bg-color: var(--switches-bg);
    --el-table-header-bg-color: color-mix(in srgb, var(--switches-color) 8%, var(--switches-bg));
    --el-table-row-hover-bg-color: color-mix(
      in srgb,
      var(--switches-color) 12%,
      var(--switches-bg)
    );
    --el-table-border-color: color-mix(
      in srgb,
      var(--switches-color) 25%,
      var(--el-border-color-light)
    );
    --el-table-text-color: var(--el-text-color-primary);
  }
}
.card-heading h3 {
  margin: 0;
  font-size: 0.875rem;
  font-weight: 600;
}
.card-heading :deep(.el-tag) {
  flex-shrink: 0;
}
.model-name {
  color: var(--el-text-color-secondary);
  font-size: 0.875rem;
  line-height: 1.5;
  overflow-wrap: anywhere;
  margin: 0 0 0.375rem;
}
.active-model {
  color: var(--el-text-color-primary);
}
.status-details {
  margin: 0;
  font-size: 0.8125rem;
  line-height: 1.5;
}
.routing-details {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 1.5rem;
}
.detail-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.5fr);
  align-items: baseline;
  gap: 0.75rem;
  padding: 0.4375rem 0;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: 0;
  }

  dt {
    color: var(--el-text-color-secondary);
    font-weight: 400;
  }

  dd {
    margin: 0;
    color: var(--el-text-color-primary);
    font-variant-numeric: tabular-nums;
  }
}
.detail-row dt,
.detail-row dd {
  min-width: 0;
  overflow-wrap: anywhere;
}
.empty-switches {
  padding: 0.375rem 0;
  line-height: 1.5;
}
.status-note {
  line-height: 1.6;
}
@container (min-width: 1040px) {
  .status-grid {
    grid-template-columns: minmax(0, 1.15fr) repeat(2, minmax(0, 1fr));
  }
  .routing-card {
    grid-column: auto;
  }
  .routing-details {
    grid-template-columns: 1fr;
  }
}
@container (max-width: 620px) {
  .status-grid,
  .routing-details {
    grid-template-columns: 1fr;
  }
  .model-page .page-heading {
    align-items: flex-start;
  }
  .page-heading :deep(.el-button) {
    flex-shrink: 0;
  }
  .card-heading {
    flex-wrap: wrap;
  }
}
</style>
