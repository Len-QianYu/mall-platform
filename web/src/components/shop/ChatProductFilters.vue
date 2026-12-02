<template>
  <div class="chat-product-filters" :aria-label="t('商品筛选条件')">
    <strong>{{ t('当前筛选条件') }}</strong>
    <span v-if="filters.keyword">{{ t('关键词：{keyword}', { keyword: filters.keyword }) }}</span>
    <span v-if="filters.category">{{ t('分类：{category}', { category: filters.category }) }}</span>
    <span v-if="budget">{{ t('预算：{budget}', { budget }) }}</span>
    <span>{{ t(sortLabel) }}</span>
    <span v-if="filters.page > 1">{{ t('第 {page} 页', { page: filters.page }) }}</span>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { t } from '@/i18n'
import { formatMoney } from '@/utils/format'
import type { ChatProductFilters } from '@/utils/chat'
const props = defineProps<{ filters: ChatProductFilters }>()
const labels: Record<ChatProductFilters['sort'], string> = {
  default: '默认排序',
  sales: '按销量排序',
  newest: '最新上架',
  price_asc: '价格从低到高',
  price_desc: '价格从高到低',
}
const sortLabel = computed(() => labels[props.filters.sort])
const budget = computed(() => {
  const { minPrice, maxPrice } = props.filters
  if (minPrice !== null && maxPrice !== null)
    return `${formatMoney(minPrice)}–${formatMoney(maxPrice)}`
  if (minPrice !== null) return `≥ ${formatMoney(minPrice)}`
  if (maxPrice !== null) return `≤ ${formatMoney(maxPrice)}`
  return ''
})
</script>

<style scoped lang="scss">
.chat-product-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  strong {
    flex-basis: 100%;
    color: var(--el-text-color-secondary);
  }
  span {
    padding: 4px 7px;
    border-radius: 6px;
    background: var(--el-color-primary-light-9);
    color: var(--el-color-primary);
    overflow-wrap: anywhere;
  }
}
</style>
