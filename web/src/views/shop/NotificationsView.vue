<template>
  <div :class="admin ? 'admin-notifications' : 'shop-container'">
    <div class="notification-heading">
      <div>
        <h1 :class="admin ? 'page-title' : 'section-title'">
          <i class="bi bi-bell icon-tone-info" aria-hidden="true"></i>{{ t('消息通知') }}
        </h1>
        <p>
          {{
            t(
              admin
                ? '新订单和管理员发布的通知会显示在这里。'
                : '订单发货、商品变价和公告通知会显示在这里。',
            )
          }}
        </p>
      </div>
      <div v-if="user.isAdmin" class="heading-actions">
        <NotificationPublisher v-if="user.isAdmin" @published="refreshNotifications" />
      </div>
    </div>

    <NotificationTabs
      :admin="!!admin && user.isAdmin"
      :unread-only="unreadOnly"
      @filter="setFilter"
    >
      <ElButton
        v-if="unreadOnly"
        class="mark-all-button"
        type="primary"
        plain
        :loading="markingAll"
        :disabled="loading || reading.size > 0 || deleting.size > 0 || unreadCount === 0"
        @click="markAllRead"
      >
        <i v-if="!markingAll" class="bi bi-check2-all" aria-hidden="true"></i>
        <span>{{ t('全部已读') }}</span>
      </ElButton>
    </NotificationTabs>

    <div v-loading="loading" class="notification-list">
      <div v-if="error" class="load-error" role="alert">
        <span>{{ t(error) }}</span>
        <ElButton @click="refreshNotifications">{{ t('重新加载') }}</ElButton>
      </div>
      <ElEmpty
        v-else-if="!loading && items.length === 0"
        :description="t(unreadOnly ? '暂时没有未读通知' : '暂时没有已读通知')"
      >
        <ElButton v-if="unreadOnly" @click="setFilter(false)">{{ t('查看已读通知') }}</ElButton>
        <RouterLink
          v-else
          :to="{ name: admin ? 'admin_orders' : 'products' }"
          class="browse-link"
          >{{ t(admin ? '查看全部订单' : '去收藏好物') }}</RouterLink
        >
      </ElEmpty>
      <template v-else>
        <article
          v-for="item in items"
          :key="notificationKey(item)"
          class="notification-item"
          :class="{ unread: item.readAt === null }"
        >
          <ElImage
            v-if="isProductNotification(item) && item.productImage"
            class="notification-image"
            :src="assetUrl(item.productImage)"
            fit="cover"
          />
          <div v-else class="notification-image image-placeholder">
            <i
              :class="
                isSupportNotification(item)
                  ? 'bi bi-headset'
                  : item.type === 'ORDER_SHIPPED'
                    ? 'bi bi-truck'
                    : item.type === 'NEW_ORDER'
                      ? 'bi bi-receipt'
                      : item.type === 'ANNOUNCEMENT'
                        ? 'bi bi-megaphone'
                        : 'bi bi-image'
              "
              aria-hidden="true"
            ></i>
          </div>
          <div class="notification-content">
            <div class="notification-title">
              <ElTag
                :type="
                  item.type === 'PRICE_DROP'
                    ? 'success'
                    : item.type === 'PRICE_RISE'
                      ? 'warning'
                      : 'primary'
                "
                size="small"
                >{{ t(notificationLabel(item)) }}</ElTag
              >
              <span v-if="item.readAt === null" class="unread-dot" :aria-label="t('未读')"></span>
              <h2>{{ notificationName(item) }}</h2>
            </div>
            <p class="notification-description">{{ notificationDescription(item) }}</p>
            <div
              v-if="item.type === 'ANNOUNCEMENT' && user.isAdmin && item.senderUsername"
              class="announcement-delivery"
            >
              <span
                >{{ t('发送者') }}：{{
                  notificationPerson(item.senderUsername, item.senderName)
                }}</span
              >
              <span
                >{{ t('发送对象') }}：{{
                  item.audience === 'GROUP'
                    ? t('群发')
                    : notificationPerson(item.recipientUsername || '', item.recipientName)
                }}</span
              >
            </div>
            <div
              v-if="item.type === 'NEW_ORDER' || item.type === 'ORDER_SHIPPED'"
              class="notification-prices"
            >
              <strong>{{ formatMoney(item.totalAmount) }}</strong>
            </div>
            <div
              v-else-if="isProductNotification(item)"
              class="notification-prices"
              :class="{ 'price-rise': item.type === 'PRICE_RISE' }"
            >
              <template v-if="item.type !== 'LISTED'">
                <span class="old-price">{{ formatMoney(item.oldPrice) }}</span>
                <i class="bi bi-arrow-right" aria-hidden="true"></i>
              </template>
              <strong>{{ formatMoney(item.newPrice) }}</strong>
            </div>
            <div class="notification-meta">
              <time :datetime="item.createdAt">{{ formatDateTime(item.createdAt) }}</time>
              <span v-if="item.readAt !== null" class="read-status">
                <i class="bi bi-check2-all" aria-hidden="true"></i>{{ t('已读') }}
              </span>
            </div>
          </div>
          <div class="notification-actions">
            <ElButton
              v-if="item.type !== 'ANNOUNCEMENT'"
              class="view-notification"
              size="small"
              type="primary"
              plain
              :loading="reading.has(notificationKey(item))"
              :disabled="markingAll || deleting.has(notificationKey(item))"
              @click="viewNotification(item)"
            >
              <span>{{
                t(
                  isSupportNotification(item)
                    ? '查看工单'
                    : isProductNotification(item)
                      ? '查看商品'
                      : '查看订单',
                )
              }}</span>
              <i
                v-if="!reading.has(notificationKey(item))"
                class="bi bi-arrow-up-right"
                aria-hidden="true"
              ></i>
            </ElButton>
            <ElButton
              v-if="item.readAt === null"
              class="notification-icon-button mark-read-button"
              size="small"
              text
              :loading="reading.has(notificationKey(item))"
              :disabled="markingAll || deleting.has(notificationKey(item))"
              :aria-label="t('标为已读')"
              :title="t('标为已读')"
              @click="markRead(item)"
            >
              <i
                v-if="!reading.has(notificationKey(item))"
                class="bi bi-check2-all"
                aria-hidden="true"
              ></i>
            </ElButton>
            <ElPopconfirm
              :title="t('确定删除这条通知吗？')"
              :confirm-button-text="t('删除')"
              :cancel-button-text="t('取消')"
              :disabled="
                loading ||
                markingAll ||
                reading.has(notificationKey(item)) ||
                deleting.has(notificationKey(item))
              "
              @confirm="deleteNotification(item)"
            >
              <template #reference>
                <ElButton
                  class="notification-icon-button delete-notification"
                  size="small"
                  type="danger"
                  text
                  :loading="deleting.has(notificationKey(item))"
                  :disabled="loading || markingAll || reading.has(notificationKey(item))"
                  :aria-label="t('删除')"
                  :title="t('删除')"
                >
                  <i
                    v-if="!deleting.has(notificationKey(item))"
                    class="bi bi-trash3"
                    aria-hidden="true"
                  ></i>
                </ElButton>
              </template>
            </ElPopconfirm>
          </div>
        </article>
      </template>
    </div>

    <ElPagination
      v-if="pagination.total > 0"
      v-model:current-page="page"
      class="page-pagination"
      layout="prev, pager, next"
      :page-size="pagination.pageSize"
      :total="pagination.total"
    />
  </div>
</template>

<script setup lang="ts">
import { t } from '@/i18n'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  ElButton,
  ElEmpty,
  ElImage,
  ElMessage,
  ElPagination,
  ElPopconfirm,
  ElTag,
  vLoading,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, NotificationItem, Pagination } from '@/types/api'
import { assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import {
  isProductNotification,
  isSupportNotification,
  notificationDescription,
  notificationKey,
  notificationLabel,
  notificationName,
  notificationTarget,
} from '@/utils/notifications'
import { useNotificationsStore } from '@/stores/notifications'
import { useUserStore } from '@/stores/user'
import { previewOrderNotification } from '@/utils/adminOrderPreview'
import NotificationPublisher from '@/components/shop/NotificationPublisher.vue'
import NotificationTabs from '@/components/shop/NotificationTabs.vue'
import { notificationPerson } from '@/utils/notifications'

const props = defineProps<{ admin?: boolean }>()
const notifications = useNotificationsStore()
const user = useUserStore()
const router = useRouter()
const route = useRoute()
const scope = computed(() => (props.admin ? 'order' : 'user'))
const endpoint = computed(() => (props.admin ? '/admin/notification' : '/notification'))
const unreadCount = computed(() =>
  props.admin ? notifications.orderUnreadCount : notifications.unreadCount,
)
const revision = computed(() =>
  props.admin ? notifications.orderRevision : notifications.revision,
)
const items = ref<NotificationItem[]>([])
const page = ref(1)
const requestedFilter = (): boolean | undefined =>
  route.query.filter === 'read' ? false : route.query.filter === 'unread' ? true : undefined
const initialFilter = requestedFilter()
const unreadOnly = ref(initialFilter ?? unreadCount.value > 0)
const loading = ref(false)
const error = ref('')
const reading = ref(new Set<string>())
const deleting = ref(new Set<string>())
const markingAll = ref(false)
const pagination = ref<Pagination>({ total: 0, pageSize: 20, currentPage: 1, pageCount: 1 })
let sequence = 0
let filterInitialized = initialFilter !== undefined

const fetchNotifications = async () => {
  if (!user.logged) return
  const current = ++sequence
  const token = user.user?.token
  loading.value = true
  error.value = ''
  try {
    const { data } = await request.get<
      ApiResult<{
        notifications: NotificationItem[]
        pagination: Pagination
        unreadCount: number
      }>
    >(endpoint.value, {
      params: {
        page: page.value,
        pageSize: 20,
        unreadOnly: unreadOnly.value,
        ...(!unreadOnly.value ? { readOnly: true } : {}),
      },
    })
    if (current !== sequence || token !== user.user?.token) return
    if (!data.status) throw new Error(t(data.payload.message || '加载通知失败'))
    if (!filterInitialized) {
      filterInitialized = true
      const showUnread = data.payload.unreadCount > 0
      if (unreadOnly.value !== showUnread) {
        page.value = 1
        unreadOnly.value = showUnread
        return
      }
    }
    items.value = data.payload.notifications
    pagination.value = data.payload.pagination
    page.value = data.payload.pagination.currentPage
  } catch {
    if (current === sequence) error.value = '加载通知失败，请稍后重试'
  } finally {
    if (current === sequence) loading.value = false
  }
}

const refreshNotifications = () => {
  void notifications.refreshUnread(scope.value)
  void fetchNotifications()
}

const setFilter = (unread: boolean) => {
  filterInitialized = true
  page.value = 1
  unreadOnly.value = unread
}

const markRead = async (item: NotificationItem): Promise<boolean> => {
  const key = notificationKey(item)
  if (!user.logged || markingAll.value || reading.value.has(key) || deleting.value.has(key))
    return false
  if (item.readAt !== null) return true
  const token = user.user?.token
  const pending = reading.value
  pending.add(key)
  try {
    await notifications.markRead(item.id, scope.value, item.type)
    return token === user.user?.token
  } catch (failure) {
    if (token === user.user?.token)
      ElMessage.error(t(failure instanceof Error ? failure.message : '标记已读失败'))
    return false
  } finally {
    pending.delete(key)
  }
}

const viewNotification = async (item: NotificationItem) => {
  if (await markRead(item)) {
    if (!previewOrderNotification(item, !!props.admin))
      await router.push(notificationTarget(item, true, !!props.admin))
  }
}

const deleteNotification = async (item: NotificationItem) => {
  const key = notificationKey(item)
  if (
    !user.logged ||
    loading.value ||
    markingAll.value ||
    reading.value.has(key) ||
    deleting.value.has(key)
  )
    return
  const token = user.user?.token
  const pending = deleting.value
  pending.add(key)
  try {
    await notifications.deleteNotification(item, scope.value)
    if (token === user.user?.token) ElMessage.success(t('通知已删除'))
  } catch (failure) {
    if (token === user.user?.token)
      ElMessage.error(t(failure instanceof Error ? failure.message : '删除通知失败'))
  } finally {
    pending.delete(key)
  }
}

const markAllRead = async () => {
  if (
    !unreadOnly.value ||
    !user.logged ||
    loading.value ||
    markingAll.value ||
    reading.value.size > 0 ||
    deleting.value.size > 0 ||
    unreadCount.value === 0
  )
    return
  const token = user.user?.token
  markingAll.value = true
  try {
    await notifications.markAllRead(scope.value)
    if (token === user.user?.token) ElMessage.success(t('已全部标为已读'))
  } catch (failure) {
    if (token === user.user?.token)
      ElMessage.error(t(failure instanceof Error ? failure.message : '标记已读失败'))
  } finally {
    if (token === user.user?.token) markingAll.value = false
  }
}

watch([page, unreadOnly, revision], fetchNotifications, { immediate: true })
watch(
  () => route.query.filter,
  () => {
    const selected = requestedFilter()
    if (selected !== undefined) setFilter(selected)
    else {
      filterInitialized = false
      page.value = 1
      void fetchNotifications()
    }
  },
)
void notifications.refreshUnread(scope.value)
watch(
  [() => user.user?.token, () => props.admin],
  () => {
    sequence += 1
    items.value = []
    loading.value = false
    error.value = ''
    reading.value = new Set()
    deleting.value = new Set()
    markingAll.value = false
    filterInitialized = requestedFilter() !== undefined
    page.value = 1
    unreadOnly.value = requestedFilter() ?? false
    if (user.logged) {
      void fetchNotifications()
      void notifications.refreshUnread(scope.value)
    }
  },
  { flush: 'sync' },
)
onBeforeUnmount(() => {
  sequence += 1
})
</script>

<style lang="scss" scoped>
.announcement-delivery {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem 1rem;
  margin-top: 0.5rem;
  color: var(--el-text-color-secondary);
  font-size: 0.8125rem;
}
.notification-description {
  white-space: pre-wrap;
}
.notification-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  margin-bottom: 1.5rem;
  .section-title {
    margin-bottom: 0.5rem;
  }
  p {
    margin: 0;
    color: var(--el-text-color-secondary);
    font-size: 0.875rem;
  }
}
.admin-notifications {
  .page-title {
    display: flex;
    align-items: center;
    gap: 0.5rem;
    margin-bottom: 0.5rem;
  }
  .image-placeholder {
    display: flex;
    align-items: center;
    justify-content: center;
    background-color: var(--el-fill-color-light);
    color: var(--el-text-color-placeholder);
    font-size: 1.5rem;
  }
}
.heading-actions {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  .el-button {
    height: 36px;
    margin: 0;
    border-radius: 8px;
    font-size: 0.8125rem;
    :deep(> span) {
      display: inline-flex;
      align-items: center;
      gap: 0.4rem;
    }
  }
}
.notification-list {
  min-height: 240px;
}
.notification-item {
  display: flex;
  align-items: center;
  gap: 1rem;
  padding: 1.25rem;
  margin-bottom: 0.75rem;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
  &.unread {
    border-left: 3px solid var(--el-color-primary);
  }
}
.notification-image {
  width: 80px;
  height: 80px;
  flex-shrink: 0;
  border-radius: 6px;
  font-size: 1.75rem;
}
.notification-content {
  flex: 1;
  min-width: 0;
}
.notification-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.5rem;
  h2 {
    margin: 0;
    color: var(--el-text-color-primary);
    font-size: 0.9375rem;
    font-weight: 600;
    overflow-wrap: anywhere;
  }
}
.unread-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--el-color-primary);
}
.notification-description {
  margin: 0.5rem 0;
  color: var(--el-text-color-regular);
  font-size: 0.8125rem;
  line-height: 1.6;
}
.notification-prices {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  margin-bottom: 0.5rem;
  color: var(--el-color-success);
  &.price-rise {
    color: var(--el-color-warning);
  }
  .old-price {
    color: var(--el-text-color-secondary);
    text-decoration: line-through;
    font-size: 0.8125rem;
  }
  i {
    color: var(--el-text-color-placeholder);
  }
}
.notification-actions {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 0.5rem;
  padding-left: 1rem;
  border-left: 1px solid var(--el-border-color-lighter);
  .el-button {
    height: 36px;
    margin: 0;
    border-radius: 8px;
    font-size: 0.8125rem;
    :deep(> span) {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
    }
  }
  .view-notification {
    padding: 0 0.875rem;
    border-color: transparent;
  }
  .notification-icon-button {
    width: 36px;
    padding: 0;
    --el-button-text-color: var(--el-text-color-secondary);
    --el-button-hover-text-color: var(--el-color-primary);
    --el-button-hover-bg-color: var(--el-color-primary-light-9);
    --el-button-active-text-color: var(--el-color-primary-dark-2);
    --el-button-active-bg-color: var(--el-color-primary-light-8);
    font-size: 1rem;
    &:hover:not(.is-disabled) {
      color: var(--el-button-hover-text-color);
      background-color: var(--el-button-hover-bg-color);
    }
    &:active:not(.is-disabled) {
      color: var(--el-button-active-text-color);
      background-color: var(--el-button-active-bg-color);
    }
  }
  .delete-notification {
    --el-button-hover-text-color: var(--el-color-danger);
    --el-button-hover-bg-color: var(--el-color-danger-light-9);
    --el-button-active-text-color: var(--el-color-danger);
    --el-button-active-bg-color: var(--el-color-danger-light-8);
  }
}
.notification-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.75rem;
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}
.read-status {
  display: inline-flex;
  align-items: center;
  gap: 0.25rem;
  color: var(--el-text-color-placeholder);
}
.load-error {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 1rem;
  padding: 3rem 0;
  color: var(--el-color-danger);
}
.browse-link {
  color: var(--el-color-primary);
  text-decoration: none;
}
@media (max-width: 768px) {
  .notification-item {
    flex-wrap: wrap;
  }
  .notification-actions {
    width: calc(100% - 96px);
    margin-left: 96px;
    padding: 0.75rem 0 0;
    border-left: 0;
    border-top: 1px solid var(--el-border-color-lighter);
    justify-content: flex-end;
  }
}
@media (max-width: 600px) {
  .notification-item {
    padding: 1rem;
    gap: 0.75rem;
  }
  .notification-image {
    width: 56px;
    height: 56px;
    align-self: flex-start;
  }
  .notification-actions {
    width: calc(100% - 68px);
    margin-left: 68px;
  }
}
@media (max-width: 420px) {
  .heading-actions {
    width: 100%;
    justify-content: flex-end;
  }
  .notification-actions {
    width: 100%;
    margin-left: 0;
  }
}
</style>
