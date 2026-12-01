<template>
  <div v-if="products.length || orders.length" class="chat-results">
    <RouterLink
      v-for="product in products"
      :key="`product-${product.id}`"
      :to="`/products/${product.id}`"
      class="chat-result"
    >
      <span class="result-name">{{ product.name }}</span>
      <span class="result-detail"
        >{{ formatMoney(product.price) }} · {{ t('库存 {stock}', { stock: product.stock }) }}</span
      >
      <span class="result-action"
        >{{ t('查看商品') }} <i class="bi bi-arrow-up-right" aria-hidden="true"></i
      ></span>
    </RouterLink>
    <RouterLink
      v-for="order in orders"
      :key="`order-${order.id}`"
      :to="`/orders/${order.id}`"
      class="chat-result"
    >
      <span class="result-name">{{ t('订单号') }} {{ order.orderNo }}</span>
      <span class="result-detail"
        >{{ formatMoney(order.totalAmount) }} ·
        {{ t(ORDER_STATUS[order.status]?.label || order.status) }}</span
      >
      <span v-if="order.status === 'PAID' && order.refundRequestedAt" class="result-detail">{{
        t('退款待审核')
      }}</span>
      <span class="result-action"
        >{{ t('查看订单') }} <i class="bi bi-arrow-up-right" aria-hidden="true"></i
      ></span>
    </RouterLink>
  </div>
</template>

<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { t } from '@/i18n'
import { formatMoney, ORDER_STATUS } from '@/utils/format'
import type { ChatProduct, ChatOrder } from '@/utils/chat'

withDefaults(defineProps<{ products?: ChatProduct[]; orders?: ChatOrder[] }>(), {
  products: () => [],
  orders: () => [],
})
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
.result-detail {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.result-action {
  color: var(--el-color-primary);
  font-size: 12px;
}
</style>
