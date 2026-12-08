<template>
  <div class="tools-page">
    <div class="page-heading">
      <div>
        <h2 class="page-title">{{ t('工具管理') }}</h2>
        <p>{{ t('控制智能客服可以调用的工具，修改后自动保存并立即生效') }}</p>
      </div>
      <ElButton :loading="loading" :disabled="saving" @click="load">
        <AppIcon name="arrow-clockwise" class="me-1" aria-hidden="true" />{{ t('刷新') }}
      </ElButton>
    </div>
    <ElAlert v-if="error" :title="error" type="error" show-icon :closable="false" />
    <template v-if="config">
      <ElAlert
        v-if="!config.enabled"
        :title="t('工具调用已关闭，客服暂时无法查询商品、订单和知识或办理退款申请')"
        type="warning"
        show-icon
        :closable="false"
      />
      <section class="flow-card" :aria-label="t('客服工具流程图')">
        <div class="flow-heading">
          <span class="flow-title"
            ><AppIcon name="tree-structure" aria-hidden="true" /> LangChain → RAG → LangGraph</span
          >
          <span class="flow-count">{{
            t('已启用 {enabled} / {total} 个工具', {
              enabled: enabledCount,
              total: config.tools.length,
            })
          }}</span>
        </div>
        <div class="flow-canvas">
          <VueFlow
            id="support-tools"
            :nodes="nodes"
            :edges="edges"
            :nodes-draggable="false"
            :nodes-connectable="false"
            :elements-selectable="false"
            :edges-updatable="false"
            :delete-key-code="null"
            :min-zoom="0.3"
            :max-zoom="1.5"
            :fit-view-on-init="true"
            :fit-view-params="{ padding: 0.15, maxZoom: 1 }"
            :prevent-scrolling="false"
          >
            <Background :gap="22" :size="1" pattern-color="var(--el-border-color)" />
            <template #node-control="{ data }">
              <ToolFlowNode
                :data="data"
                :busy="loading || saving"
                :saving-key="savingKey"
                :global-enabled="config.enabled"
                @change="save"
              />
            </template>
            <Panel position="bottom-left" class="flow-actions">
              <ElButton
                :aria-label="t('适应画布')"
                :title="t('适应画布')"
                @click="fitView({ padding: 0.15, maxZoom: 1 })"
                ><AppIcon name="arrows-out" aria-hidden="true"
              /></ElButton>
            </Panel>
            <Panel position="bottom-right" class="flow-hint">{{
              t('拖动画布平移 · 滚轮缩放')
            }}</Panel>
          </VueFlow>
        </div>
        <div class="flow-caption">
          <span
            ><AppIcon name="info" aria-hidden="true" />{{
              t('连线展示能力关系，实际调用由 LangGraph 按需编排；关闭 RAG 不影响商品和订单查询。')
            }}</span
          >
        </div>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { computed, onMounted, ref } from 'vue'
import { MarkerType, Panel, VueFlow, useVueFlow, type Edge, type Node } from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { ElAlert, ElButton, ElMessage } from 'element-plus'
import ToolFlowNode from '@/components/admin/ToolFlowNode.vue'
import { t } from '@/i18n'
import request from '@/utils/request'
import { apiErrorMessage } from '@/utils/apiError'
import type { ToolControlConfig, ToolControlUpdate, ToolFlowNodeData } from '@/types/toolControl'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'

const config = ref<ToolControlConfig | null>(null)
const loading = ref(false)
const saving = ref(false)
const savingKey = ref('')
const error = ref('')
const endpoint = '/admin/ai/tools/config'
const { fitView } = useVueFlow('support-tools')
type Response = { status: boolean; payload: { toolConfig: ToolControlConfig } }
const enabledCount = computed(
  () => config.value?.tools.filter((tool) => tool.effectiveEnabled).length ?? 0,
)

const nodes = computed<Node<ToolFlowNodeData>[]>(() => {
  if (!config.value) return []
  const { enabled, tools } = config.value
  const knowledge = tools.find((tool) => tool.name === 'search_knowledge')
  const node = (
    id: string,
    x: number,
    y: number,
    data: ToolFlowNodeData,
  ): Node<ToolFlowNodeData> => ({
    id,
    type: 'control',
    position: { x, y },
    data,
  })
  return [
    node('langchain', 40, 50, {
      title: 'LangChain',
      subtitle: '01 · 模型与工具',
      icon: 'cpu',
      tone: 'blue',
      source: 'right',
      description: '理解用户提问，向模型提供当前启用的工具。',
    }),
    node('rag', 390, 50, {
      title: 'RAG',
      subtitle: '02 · 知识检索',
      icon: 'book-open',
      tone: 'purple',
      target: 'left',
      source: 'right',
      description: '检索已发布知识，为商城规则回答提供依据。',
      control: knowledge
        ? {
            key: knowledge.name,
            label: knowledge.label,
            enabled: knowledge.enabled,
            effectiveEnabled: knowledge.effectiveEnabled,
          }
        : undefined,
    }),
    node('langgraph', 740, 50, {
      title: 'LangGraph',
      subtitle: '03 · 调用编排',
      icon: 'tree-structure',
      tone: 'orange',
      target: 'left',
      source: 'bottom',
      description: '统一控制工具调用，执行前再次检查启用状态。',
      control: { key: 'all', label: '启用工具调用', enabled, effectiveEnabled: enabled },
    }),
    node('products', 40, 380, {
      title: '商品查询',
      subtitle: '业务工具',
      icon: 'package',
      tone: 'blue',
      target: 'top',
      description: '查询在售商品、最新价格、库存和分类。',
      tools: tools.filter((tool) =>
        ['search_products', 'get_product_detail', 'list_product_categories'].includes(tool.name),
      ),
    }),
    node('orders', 390, 380, {
      title: '本人订单',
      subtitle: '业务工具',
      icon: 'receipt',
      tone: 'green',
      target: 'top',
      description: '登录后查询本人订单、支付、发货和退款进度。',
      tools: tools.filter((tool) => ['list_my_orders', 'get_my_order_detail'].includes(tool.name)),
    }),
    node('refund', 740, 380, {
      title: '退款申请',
      subtitle: '业务工具',
      icon: 'arrow-counter-clockwise',
      tone: 'orange',
      target: 'top',
      description: '准备确认卡片，用户确认后再提交退款申请。',
      tools: tools.filter((tool) => tool.name === 'prepare_refund_request'),
    }),
  ]
})

const edges = computed<Edge[]>(() => {
  if (!config.value) return []
  const knowledge = config.value.tools.find((tool) => tool.name === 'search_knowledge')
  const link = (
    source: string,
    target: string,
    active: boolean,
    color: string,
    label?: string,
  ): Edge => ({
    id: `${source}-${target}`,
    source,
    target,
    type: 'smoothstep',
    label,
    animated: false,
    style: {
      stroke: active ? color : 'var(--el-text-color-placeholder)',
      strokeWidth: 2,
      strokeDasharray: active ? undefined : '6 5',
    },
    markerEnd: {
      type: MarkerType.ArrowClosed,
      color: active ? color : 'var(--el-text-color-placeholder)',
    },
    labelStyle: { fill: 'var(--el-text-color-secondary)', fontSize: 11 },
    labelBgStyle: { fill: 'var(--el-bg-color)' },
  })
  const active = (id: string) =>
    nodes.value
      .find((node) => node.id === id)
      ?.data?.tools?.some((tool) => tool.effectiveEnabled) ?? false
  return [
    link('langchain', 'rag', knowledge?.effectiveEnabled ?? false, '#8b5cf6', t('按需检索')),
    link('rag', 'langgraph', knowledge?.effectiveEnabled ?? false, '#8b5cf6', t('知识依据')),
    link('langgraph', 'products', active('products'), '#3b82f6'),
    link('langgraph', 'orders', active('orders'), '#10b981'),
    link('langgraph', 'refund', active('refund'), '#f97316'),
  ]
})

async function load() {
  if (loading.value || saving.value) return
  loading.value = true
  error.value = ''
  try {
    const { data } = await request.get<Response>(endpoint)
    if (!data.status || !data.payload.toolConfig) throw new Error('invalid response')
    config.value = data.payload.toolConfig
  } catch (failure) {
    config.value = null
    error.value = apiErrorMessage(failure, '工具配置查询失败，请检查 Python 服务后重试')
  } finally {
    loading.value = false
  }
}

async function save(changes: ToolControlUpdate, key: string) {
  if (loading.value || saving.value) return
  saving.value = true
  savingKey.value = key
  error.value = ''
  try {
    const { data } = await request.post<Response>(endpoint, changes)
    if (!data.status || !data.payload.toolConfig) throw new Error('invalid response')
    config.value = data.payload.toolConfig
    ElMessage.success(t('工具配置已保存'))
  } catch (failure) {
    config.value = null
    error.value = apiErrorMessage(failure, '工具配置保存失败，请刷新确认当前状态后重试')
  } finally {
    saving.value = false
    savingKey.value = ''
  }
}
onMounted(load)
</script>

<style scoped lang="scss">
.tools-page {
  display: grid;
  gap: 1rem;
  min-width: 0;
}
.tools-page .page-heading {
  margin-bottom: 0;
  gap: 1rem;
}
.page-heading p {
  color: var(--el-text-color-secondary);
  font-size: 0.8125rem;
  line-height: 1.6;
  margin: 0.375rem 0 0;
}
.flow-card {
  overflow: hidden;
  border: 1px solid var(--el-border-color-light);
  border-radius: 14px;
  background: var(--el-bg-color);
}
.flow-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.75rem;
  padding: 1rem 1.25rem;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.flow-title {
  display: flex;
  align-items: center;
  gap: 0.625rem;
  font-size: 0.875rem;
  font-weight: 600;
}
.flow-title i {
  color: var(--el-color-primary);
}
.flow-count {
  font-size: 0.75rem;
  color: var(--el-text-color-secondary);
}
.flow-canvas {
  height: clamp(580px, 72vh, 820px);
  min-width: 0;
}
.flow-actions {
  display: flex;
  gap: 0.25rem;
  padding: 0.375rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  background: var(--el-bg-color);
  box-shadow: 0 2px 8px rgb(0 0 0 / 5%);
  :deep(.el-button) {
    width: 32px;
    padding: 0;
    margin: 0;
  }
}
.flow-hint {
  padding: 0.5rem 0.625rem;
  border-radius: 6px;
  background: var(--el-bg-color);
  color: var(--el-text-color-secondary);
  font-size: 0.6875rem;
}
.flow-caption {
  padding: 0.875rem 1.25rem;
  border-top: 1px solid var(--el-border-color-lighter);
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
  line-height: 1.6;
  span {
    display: flex;
    align-items: baseline;
    gap: 0.5rem;
  }
}
@media (max-width: 600px) {
  .flow-hint {
    display: none;
  }
  .page-heading :deep(.el-button) {
    flex-shrink: 0;
  }
}
@media (prefers-reduced-motion: reduce) {
  :deep(.vue-flow__edge-path) {
    animation: none;
  }
}
</style>
