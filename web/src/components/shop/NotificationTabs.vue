<template>
  <div class="notification-toolbar">
    <div class="notification-tabs" role="tablist" :aria-label="t('通知筛选')">
      <RouterLink
        v-if="published"
        class="read-notifications-tab"
        role="tab"
        :aria-selected="false"
        :to="{ path: '/admin/notifications', query: { filter: 'read' } }"
        >{{ t('已读通知') }}</RouterLink
      >
      <button
        v-else
        class="read-notifications-tab"
        type="button"
        role="tab"
        :aria-selected="!unreadOnly"
        :class="{ active: !unreadOnly }"
        @click="emit('filter', false)"
      >
        {{ t('已读通知') }}
      </button>
      <RouterLink
        v-if="published"
        class="unread-notifications-tab"
        role="tab"
        :aria-selected="false"
        :to="{ path: '/admin/notifications', query: { filter: 'unread' } }"
        >{{ t('未读通知') }}</RouterLink
      >
      <button
        v-else
        class="unread-notifications-tab"
        type="button"
        role="tab"
        :aria-selected="unreadOnly"
        :class="{ active: unreadOnly }"
        @click="emit('filter', true)"
      >
        {{ t('未读通知') }}
      </button>
      <RouterLink
        v-if="admin"
        to="/admin/notifications/sent"
        class="sent-notifications-link"
        role="tab"
        :aria-selected="published"
        :aria-current="published ? 'page' : undefined"
        :class="{ active: published }"
        >{{ t('已发布的通知') }}</RouterLink
      >
    </div>
    <div v-if="!published && unreadOnly" class="notification-toolbar-actions"><slot /></div>
  </div>
</template>

<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { t } from '@/i18n'
defineProps<{ admin?: boolean; unreadOnly?: boolean; published?: boolean }>()
const emit = defineEmits<{ filter: [unread: boolean] }>()
</script>

<style scoped>
.notification-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.5rem 1.5rem;
  border-bottom: 1px solid var(--el-border-color-light);
  margin-bottom: 1rem;
}
.notification-tabs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 1.5rem;
}
.notification-tabs button,
.notification-tabs a {
  padding: 0.75rem 0;
  border: 0;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--el-text-color-secondary);
  font: inherit;
  font-size: 0.875rem;
  text-decoration: none;
  cursor: pointer;
  white-space: nowrap;
}
.notification-tabs .active {
  border-bottom-color: var(--el-color-primary);
  color: var(--el-color-primary);
}
.notification-toolbar-actions {
  margin-left: auto;
  padding: 0.375rem 0;
}
.notification-toolbar-actions :deep(.el-button) {
  height: 36px;
  margin: 0;
  padding: 0 0.875rem;
  border-radius: 8px;
  font-size: 0.8125rem;
}
.notification-toolbar-actions :deep(.el-button > span) {
  display: inline-flex;
  align-items: center;
  gap: 0.4rem;
}
</style>
