<template>
  <div class="sent-notifications">
    <div class="sent-heading">
      <div>
        <h1 class="page-title">
          <AppIcon name="paper-plane-tilt" aria-hidden="true" />{{ t('已发布的通知') }}
        </h1>
        <p>{{ t('仅显示当前账号发布的通知。') }}</p>
      </div>
      <NotificationPublisher @published="onPublished" />
    </div>
    <NotificationTabs admin published />

    <div class="sent-filters" role="tablist" :aria-label="t('发送对象')">
      <button
        v-for="filter in filters"
        :key="filter.value"
        type="button"
        role="tab"
        :aria-selected="audience === filter.value"
        :class="{ active: audience === filter.value }"
        @click="setFilter(filter.value)"
      >
        {{ t(filter.label) }}
      </button>
    </div>

    <div v-loading="loading" class="sent-list">
      <div v-if="error" class="sent-error" role="alert">
        <span>{{ t(error) }}</span
        ><ElButton @click="fetchSent">{{ t('重新加载') }}</ElButton>
      </div>
      <ElEmpty
        v-else-if="!loading && items.length === 0"
        :description="t(audience ? '暂无符合条件的已发送通知' : '暂时没有已发送通知')"
      />
      <template v-else>
        <article v-for="item in items" :key="item.batchId" class="sent-notification-item">
          <div class="sent-title">
            <ElTag :type="item.audience === 'GROUP' ? 'primary' : 'warning'" size="small">{{
              t(item.audience === 'GROUP' ? '群发' : '具体接收人')
            }}</ElTag>
            <h2>{{ item.title }}</h2>
          </div>
          <p class="sent-content">{{ item.content }}</p>
          <div class="sent-recipients">
            <span>{{ t('发送对象') }}：</span>
            <span v-if="item.audience === 'GROUP'"
              >{{ t('群发') }} ·
              {{ t('共 {count} 个接收人', { count: item.recipientCount }) }}</span
            >
            <template v-else>
              <ElTag
                v-for="recipient in item.recipients"
                :key="recipient.id"
                class="sent-recipient"
                type="info"
                size="small"
                >{{ notificationPerson(recipient.username, recipient.name) }}</ElTag
              >
              <span class="sent-recipient-count">{{
                t('共 {count} 个接收人', { count: item.recipientCount })
              }}</span>
            </template>
          </div>
          <div class="sent-meta">
            <span
              >{{ t('发送者') }}：{{
                notificationPerson(item.senderUsername, item.senderName)
              }}</span
            >
            <time :datetime="item.createdAt">{{ formatDateTime(item.createdAt) }}</time>
          </div>
        </article>
      </template>
    </div>
    <ElPagination
      v-if="pagination.total > 0"
      v-model:current-page="page"
      class="sent-pagination"
      layout="prev, pager, next"
      :page-size="pagination.pageSize"
      :total="pagination.total"
    />
  </div>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { onBeforeUnmount, ref, watch } from 'vue'
import { ElButton, ElEmpty, ElPagination, ElTag, vLoading } from 'element-plus'
import { t } from '@/i18n'
import request from '@/utils/request'
import { useUserStore } from '@/stores/user'
import type { ApiResult, Pagination, SentAnnouncementNotification } from '@/types/api'
import { formatDateTime } from '@/utils/format'
import { notificationPerson } from '@/utils/notifications'
import NotificationPublisher from '@/components/shop/NotificationPublisher.vue'
import NotificationTabs from '@/components/shop/NotificationTabs.vue'

type AudienceFilter = '' | 'GROUP' | 'INDIVIDUAL'
const filters: { value: AudienceFilter; label: string }[] = [
  { value: '', label: '全部发布' },
  { value: 'GROUP', label: '群发' },
  { value: 'INDIVIDUAL', label: '具体接收人' },
]
const user = useUserStore()
const items = ref<SentAnnouncementNotification[]>([])
const audience = ref<AudienceFilter>('')
const page = ref(1)
const pagination = ref<Pagination>({ total: 0, pageSize: 20, currentPage: 1, pageCount: 1 })
const loading = ref(false)
const error = ref('')
let sequence = 0

const fetchSent = async () => {
  const current = ++sequence
  const token = user.user?.token
  if (!user.logged || !user.isAdmin) {
    items.value = []
    pagination.value = { total: 0, pageSize: 20, currentPage: 1, pageCount: 1 }
    loading.value = false
    error.value = ''
    return
  }
  loading.value = true
  error.value = ''
  try {
    const { data } = await request.get<
      ApiResult<{ notifications: SentAnnouncementNotification[]; pagination: Pagination }>
    >('/admin/notification/sent', {
      params: { page: page.value, pageSize: 20, audience: audience.value },
    })
    if (current !== sequence || token !== user.user?.token || !user.isAdmin) return
    if (!data.status) throw new Error(data.payload.message || '加载已发送通知失败，请稍后重试')
    items.value = data.payload.notifications
    pagination.value = data.payload.pagination
    page.value = data.payload.pagination.currentPage
  } catch {
    if (current === sequence && token === user.user?.token)
      error.value = '加载已发送通知失败，请稍后重试'
  } finally {
    if (current === sequence) loading.value = false
  }
}
const setFilter = (value: AudienceFilter) => {
  page.value = 1
  audience.value = value
}
const onPublished = () => {
  if (page.value !== 1 || audience.value !== '') setFilter('')
  else void fetchSent()
}
watch(
  [() => user.user?.token, () => user.role],
  () => {
    items.value = []
    pagination.value = { total: 0, pageSize: 20, currentPage: 1, pageCount: 1 }
    page.value = 1
    audience.value = ''
  },
  { flush: 'sync' },
)
watch([page, audience, () => user.user?.token, () => user.role], fetchSent, { immediate: true })
onBeforeUnmount(() => {
  sequence++
})
</script>

<style scoped>
.sent-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 1rem;
  margin-bottom: 1.5rem;
}
.page-title {
  display: flex;
  align-items: center;
  gap: 0.625rem;
}
.sent-heading p {
  color: var(--el-text-color-secondary);
  margin: 0.5rem 0 0;
  font-size: 0.875rem;
}
.sent-filters {
  display: flex;
  gap: 1.5rem;
  margin-bottom: 1rem;
  border-bottom: 1px solid var(--el-border-color-light);
}
.sent-filters button {
  border: 0;
  border-bottom: 2px solid transparent;
  padding: 0.75rem 0;
  background: transparent;
  color: var(--el-text-color-secondary);
  font: inherit;
  font-size: 0.875rem;
  cursor: pointer;
}
.sent-filters button.active {
  color: var(--el-color-primary);
  border-bottom-color: var(--el-color-primary);
}
.sent-list {
  min-height: 240px;
}
.sent-notification-item {
  padding: 1.25rem;
  margin-bottom: 0.75rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--admin-panel-bg);
}
.sent-title {
  display: flex;
  align-items: center;
  gap: 0.625rem;
  flex-wrap: wrap;
}
.sent-title h2 {
  margin: 0;
  font-size: 1rem;
  overflow-wrap: anywhere;
  color: var(--el-text-color-primary);
}
.sent-content {
  margin: 0.75rem 0;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--el-text-color-regular);
  line-height: 1.7;
}
.sent-recipients {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 0.5rem;
  font-size: 0.8125rem;
  color: var(--el-text-color-regular);
}
.sent-recipient {
  max-width: 100%;
  height: auto;
  white-space: normal;
  overflow-wrap: anywhere;
}
.sent-recipient-count {
  color: var(--el-text-color-secondary);
}
.sent-meta {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.5rem;
  margin-top: 1rem;
  font-size: 0.75rem;
  color: var(--el-text-color-secondary);
}
.sent-error {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 1rem;
  padding: 3rem 0;
  color: var(--el-color-danger);
}
.sent-pagination {
  justify-content: center;
  margin-top: 1.25rem;
}
</style>
