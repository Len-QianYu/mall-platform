<template>
  <article
    class="flow-node"
    :class="[`flow-node--${data.tone}`, { 'is-paused': paused, 'flow-node--stage': !data.tools }]"
  >
    <Handle
      v-if="data.target"
      type="target"
      :position="positions[data.target]"
      :connectable="false"
    />
    <div class="node-heading">
      <span class="node-icon"><i :class="`bi ${data.icon}`"></i></span>
      <div>
        <span class="node-subtitle">{{ t(data.subtitle) }}</span>
        <h3>{{ t(data.title) }}</h3>
      </div>
    </div>
    <p class="node-description">{{ t(data.description) }}</p>
    <div v-if="data.control" class="node-control nodrag nopan nowheel">
      <div>
        <span class="control-label">{{ t(data.control.label) }}</span>
        <span class="control-status" :class="{ 'is-active': data.control.effectiveEnabled }">
          <span class="status-dot"></span
          >{{ t(data.control.effectiveEnabled ? '可调用' : '已停用') }}
        </span>
      </div>
      <ElSwitch
        :model-value="data.control.enabled"
        :disabled="busy || (data.control.key !== 'all' && !globalEnabled)"
        :loading="savingKey === data.control.key"
        :aria-label="t(data.control.label)"
        @change="(value) => change(data.control!.key, Boolean(value))"
      />
    </div>
    <ul v-if="data.tools" class="tool-switches">
      <li v-for="tool in data.tools" :key="tool.name" class="tool-switch nodrag nopan nowheel">
        <div>
          <span class="control-label">{{ t(tool.label) }}</span>
          <span class="control-status" :class="{ 'is-active': tool.effectiveEnabled }">
            <span class="status-dot"></span>{{ t(tool.effectiveEnabled ? '可调用' : '已停用') }}
          </span>
        </div>
        <ElSwitch
          :model-value="tool.enabled"
          :disabled="busy || !globalEnabled"
          :loading="savingKey === tool.name"
          :aria-label="t(tool.label)"
          :title="t(tool.description)"
          @change="(value) => change(tool.name, Boolean(value))"
        />
      </li>
    </ul>
    <Handle
      v-if="data.source"
      type="source"
      :position="positions[data.source]"
      :connectable="false"
    />
  </article>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Handle, Position } from '@vue-flow/core'
import { ElSwitch } from 'element-plus'
import { t } from '@/i18n'
import type { ToolControlUpdate, ToolFlowNodeData } from '@/types/toolControl'
const props = defineProps<{
  data: ToolFlowNodeData
  busy: boolean
  savingKey: string
  globalEnabled: boolean
}>()
const emit = defineEmits<{ change: [changes: ToolControlUpdate, key: string] }>()
const positions = {
  left: Position.Left,
  top: Position.Top,
  right: Position.Right,
  bottom: Position.Bottom,
}
const paused = computed(() =>
  props.data.control
    ? !props.data.control.effectiveEnabled
    : props.data.tools
      ? !props.data.tools.some((tool) => tool.effectiveEnabled)
      : false,
)
function change(key: string, enabled: boolean) {
  emit('change', key === 'all' ? { enabled } : { tools: { [key]: enabled } }, key)
}
</script>

<style scoped lang="scss">
.flow-node {
  --node-color: #3b82f6;
  box-sizing: border-box;
  width: 280px;
  padding: 1.125rem;
  border: 1px solid color-mix(in srgb, var(--node-color) 36%, var(--el-border-color-light));
  border-radius: 14px;
  background: color-mix(in srgb, var(--node-color) 7%, var(--el-bg-color));
  color: var(--el-text-color-primary);
  box-shadow: 0 4px 16px rgb(0 0 0 / 4%);
  &--purple {
    --node-color: #8b5cf6;
  }
  &--orange {
    --node-color: #f97316;
  }
  &--green {
    --node-color: #10b981;
  }
  &--stage {
    min-height: 230px;
  }
  &.is-paused {
    border-style: dashed;
    background: color-mix(in srgb, var(--node-color) 3%, var(--el-bg-color));
  }
  :deep(.vue-flow__handle) {
    width: 9px;
    height: 9px;
    border: 2px solid var(--el-bg-color);
    background: var(--node-color);
  }
}
.node-heading {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  h3 {
    margin: 0.125rem 0 0;
    font-size: 1.0625rem;
    font-weight: 650;
  }
}
.node-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 40px;
  height: 40px;
  border-radius: 11px;
  color: var(--node-color);
  background: color-mix(in srgb, var(--node-color) 13%, transparent);
  font-size: 1.125rem;
}
.node-subtitle {
  font-size: 0.6875rem;
  letter-spacing: 0.05em;
  color: var(--el-text-color-secondary);
}
.node-description {
  min-height: 40px;
  margin: 0.875rem 0 0;
  font-size: 0.75rem;
  line-height: 1.65;
  color: var(--el-text-color-secondary);
}
.node-control,
.tool-switch {
  // 固定节点会禁用指针事件，开关区域需单独恢复点击。
  pointer-events: auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  padding-top: 0.875rem;
  margin-top: 0.875rem;
  border-top: 1px solid color-mix(in srgb, var(--node-color) 16%, var(--el-border-color-lighter));
}
.control-label {
  display: block;
  font-size: 0.8125rem;
  font-weight: 500;
}
.control-status {
  display: flex;
  align-items: center;
  gap: 0.375rem;
  margin-top: 0.25rem;
  color: var(--el-text-color-secondary);
  font-size: 0.6875rem;
  &.is-active {
    color: var(--el-color-success);
  }
}
.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.tool-switches {
  padding: 0;
  margin: 0;
  list-style: none;
}
</style>
