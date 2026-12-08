<template>
  <div
    v-if="products.length || displayOrders.length || knowledge.length || refundableOnly || shopping"
    class="chat-results"
  >
    <ChatProductFilters v-if="shopping" :filters="shopping.filters" />
    <div v-if="shopping && !products.length" class="chat-no-products" role="status">
      <p>{{ t('当前条件下没有匹配商品') }}</p>
      <button
        v-if="shopping.filters.minPrice !== null || shopping.filters.maxPrice !== null"
        type="button"
        :disabled="disabled"
        @click="emit('refine', t('取消预算限制'))"
      >
        {{ t('取消预算限制') }}
      </button>
      <button
        type="button"
        :disabled="disabled"
        @click="emit('refine', t('我想换个分类，请列出目前可选分类'))"
      >
        {{ t('换个分类') }}
      </button>
      <button
        type="button"
        :disabled="disabled"
        @click="emit('refine', t('清空商品筛选条件，重新搜索'))"
      >
        {{ t('重置筛选') }}
      </button>
    </div>
    <RouterLink
      v-for="product in products"
      :key="`product-${product.id}`"
      :to="`/products/${product.id}`"
      class="chat-result"
    >
      <span class="result-name"
        ><template v-if="shopping && shopping.candidateIds.includes(product.id)"
          >{{ shopping.candidateIds.indexOf(product.id) + 1 }}. </template
        >{{ product.name }}</span
      >
      <span class="result-detail"
        >{{ formatMoney(product.price) }} · {{ t('库存 {stock}', { stock: product.stock }) }}</span
      >
      <span v-if="product.stock === 0" class="result-unavailable">{{ t('暂无库存') }}</span>
      <span class="result-action"
        >{{ t('查看商品') }} <AppIcon name="arrow-up-right" aria-hidden="true"
      /></span>
    </RouterLink>
    <p v-if="refundableOnly && !visibleOrders.length" class="result-detail">
      {{ t('当前没有可申请退款的订单') }}
    </p>
    <div v-for="order in displayOrders" :key="`order-${order.id}`" class="chat-order-result">
      <RouterLink :to="`/orders/${order.id}`" class="chat-order-number" :title="t('查看订单')">
        {{ order.orderNo }}
      </RouterLink>
      <button
        v-if="refundEnabled && order.status === 'PAID' && !order.refundRequestedAt"
        type="button"
        class="chat-refund-select"
        :disabled="disabled"
        @click="emit('refund', order)"
      >
        {{ t('申请退款') }}
      </button>
    </div>
    <div v-if="knowledge.length" class="knowledge-sources">
      <p class="result-detail">{{ t('参考来源') }}</p>
      <details v-for="item in knowledge" :key="item.chunkId" class="knowledge-source">
        <summary>
          <span class="result-name">[{{ item.reference }}] {{ item.title }}</span>
          <span class="result-detail"
            >v{{ item.version }} · {{ item.fileName }}
            <template v-if="item.pageStart">
              · {{ t('第 {page} 页', { page: item.pageStart })
              }}<template v-if="item.pageEnd !== item.pageStart"
                >–{{ item.pageEnd }}</template
              ></template
            >
          </span>
        </summary>
        <p class="source-excerpt">{{ item.excerpt }}</p>
        <p class="result-detail">
          {{ t('来源') }}：{{ item.source }} · {{ t('切片 {index}', { index: item.chunkIndex }) }}
        </p>
        <KnowledgeRegionPreview
          v-if="item.pageStart"
          public-only
          :endpoint="`/ai/knowledge/documents/${item.documentId}/versions/${item.version}/chunks/${item.chunkIndex}`"
        />
      </details>
    </div>
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { RouterLink } from 'vue-router'
import { computed } from 'vue'
import { t } from '@/i18n'
import { formatMoney } from '@/utils/format'
import { renderChatMarkdown } from '@/utils/chatMarkdown'
import type { ChatProduct, ChatOrder, ChatKnowledge, ChatShoppingContext } from '@/utils/chat'
import ChatProductFilters from './ChatProductFilters.vue'
import KnowledgeRegionPreview from '@/components/KnowledgeRegionPreview.vue'

const props = withDefaults(
  defineProps<{
    products?: ChatProduct[]
    shopping?: ChatShoppingContext
    orders?: ChatOrder[]
    content?: string
    knowledge?: ChatKnowledge[]
    refundEnabled?: boolean
    refundableOnly?: boolean
    submittedRefundOrderId?: number
    disabled?: boolean
  }>(),
  {
    products: () => [],
    orders: () => [],
    content: '',
    knowledge: () => [],
    refundEnabled: false,
    refundableOnly: false,
    disabled: false,
  },
)
const visibleOrders = computed(() =>
  props.refundableOnly
    ? props.orders.filter(
        (order) =>
          order.status === 'PAID' &&
          !order.refundRequestedAt &&
          order.id !== props.submittedRefundOrderId,
      )
    : props.orders,
)
const displayOrders = computed(() => {
  if (!visibleOrders.value.length) return []
  if (props.refundableOnly) return visibleOrders.value
  const { linkedOrderIds } = renderChatMarkdown(props.content, props.orders)
  return visibleOrders.value.filter((order) => !linkedOrderIds.has(order.id))
})
const emit = defineEmits<{ refund: [order: ChatOrder]; refine: [message: string] }>()
</script>

<style scoped lang="scss">
.chat-results {
  display: grid;
  gap: 8px;
  margin-top: 10px;
}
.chat-result {
  display: grid;
  gap: 4px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  background: var(--el-bg-color);
  color: var(--el-text-color-primary);
  text-decoration: none;
  &:hover {
    border-color: var(--el-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
.result-name {
  overflow-wrap: anywhere;
  font-weight: 600;
}
.chat-order-result {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.chat-order-number {
  color: var(--el-color-primary);
  font-weight: 600;
  text-decoration: underline;
  text-underline-offset: 3px;
  overflow-wrap: anywhere;
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 3px;
  }
}
.chat-refund-select {
  padding: 6px 10px;
  border: 1px solid var(--el-border-color-light);
  border-radius: 7px;
  background: var(--el-bg-color);
  color: var(--el-color-primary);
  font-size: 12px;
  cursor: pointer;
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.result-detail {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.result-unavailable {
  color: var(--el-color-warning);
  font-size: 12px;
}
.chat-no-products {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  p {
    margin: 0 0 8px;
  }
  button {
    margin: 0 6px 6px 0;
    padding: 6px 8px;
    border: 1px solid var(--el-border-color-light);
    border-radius: 6px;
    background: var(--el-bg-color);
    color: var(--el-color-primary);
    cursor: pointer;
  }
  button:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.result-action {
  color: var(--el-color-primary);
  font-size: 12px;
}
.knowledge-sources {
  display: grid;
  gap: 6px;
}
.knowledge-sources > p {
  margin: 0;
}
.knowledge-source {
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  padding: 10px 12px;
}
.knowledge-source summary {
  cursor: pointer;
  display: grid;
  gap: 4px;
}
.source-excerpt {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.7;
  margin: 10px 0;
}
</style>
