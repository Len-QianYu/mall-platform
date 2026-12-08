<template>
  <div class="observability-page">
    <div class="page-heading">
      <h2 class="page-title"><AdminFormLabel icon="activity" :label="t('可观测性')" /></h2>
      <ElButton :loading="loading" :disabled="saving" @click="load">
        <AdminFormLabel icon="arrow-clockwise" :label="t('刷新')" />
      </ElButton>
    </div>
    <p class="page-description">{{ t('按需开启排查与测评，两个开关默认关闭，修改后自动保存') }}</p>
    <ElAlert v-if="error" :title="t(error)" type="error" show-icon :closable="false" />
    <div v-loading="loading" class="observability-settings">
      <ElCard v-for="item in controls" :key="item.key" shadow="never" class="setting-card">
        <div class="setting-heading">
          <h3><AdminFormLabel :icon="item.icon" :label="t(item.title)" /></h3>
          <ElTooltip
            :content="t(item.impact)"
            :show-after="0"
            :hide-after="0"
            :auto-close="0"
            placement="top"
          >
            <span class="setting-toggle">
              <ElSwitch
                :model-value="config?.[item.key] ?? false"
                :disabled="!config || loading || saving"
                :loading="savingKey === item.key"
                :aria-label="t(item.title)"
                @change="save(item.key, $event)"
              />
            </span>
          </ElTooltip>
        </div>
        <p>{{ t(item.description) }}</p>
        <span class="setting-cost">{{ t(item.cost) }}</span>
      </ElCard>
    </div>
    <p class="settings-note">
      {{ t('提示词版本始终保留；关闭这些开关不影响客服正常回答、工具调用和普通回归测试。') }}
    </p>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElMessage, ElSwitch, ElTooltip, vLoading } from 'element-plus'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import { t } from '@/i18n'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import type { ObservabilityConfig, ObservabilityUpdate } from '@/types/observability'

const config = ref<ObservabilityConfig | null>(null)
const loading = ref(false)
const saving = ref(false)
const savingKey = ref('')
const error = ref('')
const endpoint = '/admin/ai/observability/config'
let sequence = 0
type Response = {
  status: boolean
  payload: { observabilityConfig: ObservabilityConfig; message?: string }
}
const controls: Array<{
  key: keyof ObservabilityConfig
  icon: string
  title: string
  description: string
  impact: string
  cost: string
}> = [
  {
    key: 'tracingEnabled',
    icon: 'activity',
    title: '运行追踪',
    description:
      '在 Python 终端显示客服步骤、工具结果、提示词版本、耗时和用量。设置从新请求开始生效。',
    impact: '关闭后，新客服请求不再输出追踪日志。',
    cost: '不额外调用模型，仅增加少量终端输出开销，不保存追踪文件。',
  },
  {
    key: 'prechangeEvaluationEnabled',
    icon: 'clipboard-check',
    title: '修改时模型测评',
    description: '开启后，修改前后运行真实模型测评，用于比较客服效果；关闭后只运行普通回归测试。',
    impact: '关闭后，修改检查跳过真实模型测评，不再为测评消耗 token 或等待模型回复。',
    cost: '会调用真实模型、消耗 token，并增加测评时间。开启开关不会立即启动测评。',
  },
]
const valid = (value: ObservabilityConfig | undefined): value is ObservabilityConfig =>
  !!value &&
  typeof value.tracingEnabled === 'boolean' &&
  typeof value.prechangeEvaluationEnabled === 'boolean'
const load = async () => {
  if (saving.value) return
  const current = ++sequence
  loading.value = true
  config.value = null
  try {
    const { data } = await request.get<Response>(endpoint)
    if (current !== sequence) return
    if (!data.status || !valid(data.payload.observabilityConfig)) {
      error.value = data.payload.message || '加载可观测性设置失败，请刷新后重试'
      return
    }
    config.value = data.payload.observabilityConfig
    error.value = ''
  } catch (failure) {
    if (current === sequence)
      error.value = apiErrorMessage(failure, '加载可观测性设置失败，请刷新后重试')
  } finally {
    if (current === sequence) loading.value = false
  }
}
const save = async (key: keyof ObservabilityConfig, value: string | number | boolean) => {
  if (!config.value || loading.value || saving.value || typeof value !== 'boolean') return
  const current = ++sequence
  saving.value = true
  savingKey.value = key
  try {
    const changes: ObservabilityUpdate = { [key]: value }
    const { data } = await request.post<Response>(endpoint, changes)
    if (current !== sequence) return
    if (!data.status || !valid(data.payload.observabilityConfig)) {
      error.value = data.payload.message || '可观测性设置保存未确认，请刷新后重试'
      return
    }
    config.value = data.payload.observabilityConfig
    error.value = ''
    ElMessage.success(t('可观测性设置已保存'))
  } catch (failure) {
    if (current === sequence)
      error.value = apiErrorMessage(failure, '可观测性设置保存未确认，请刷新后重试')
  } finally {
    if (current === sequence) {
      saving.value = false
      savingKey.value = ''
    }
  }
}
onMounted(load)
onBeforeUnmount(() => ++sequence)
</script>

<style scoped lang="scss">
.page-description,
.settings-note {
  color: var(--el-text-color-secondary);
  line-height: 1.7;
}
.observability-settings {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1rem;
  margin-top: 1rem;
}
.setting-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
}
.setting-heading h3 {
  margin: 0;
  font-size: 1.05rem;
}
.setting-card p {
  color: var(--el-text-color-regular);
  line-height: 1.8;
  margin: 1rem 0;
}
.setting-cost {
  display: block;
  color: var(--el-text-color-secondary);
  font-size: 0.85rem;
  line-height: 1.7;
}
.setting-toggle {
  display: inline-flex;
  flex-shrink: 0;
}
@media (max-width: 800px) {
  .observability-settings {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
