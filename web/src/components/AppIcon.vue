<template>
  <i class="app-icon" :data-icon="name" :data-weight="weight" aria-hidden="true">
    <component :is="icon" :weight="weight" size="1em" color="currentColor" />
  </i>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { iconComponents } from '@/constants/icons'

const props = withDefaults(
  defineProps<{
    name: string
    weight?: 'thin' | 'light' | 'regular' | 'bold' | 'fill' | 'duotone'
  }>(),
  { weight: 'regular' },
)
const icon = computed(() =>
  Object.prototype.hasOwnProperty.call(iconComponents, props.name)
    ? iconComponents[props.name]
    : iconComponents.question,
)
</script>

<style scoped>
.app-icon {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  width: 1em;
  height: 1em;
  font-style: normal;
  line-height: 1;
  vertical-align: -0.125em;
}
.app-icon :deep(svg) {
  display: block;
  width: 100%;
  height: 100%;
  overflow: visible;
}
</style>
