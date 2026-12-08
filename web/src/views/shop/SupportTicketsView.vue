<template>
  <div class="support-page" :class="{ 'admin-support': admin }">
    <div class="support-toolbar">
      <div class="support-heading">
        <div>
          <h2>{{ t(admin ? '客服工单' : '我的客服工单') }}</h2>
          <p v-if="!admin">{{ t('查看人工客服处理进度和回复') }}</p>
        </div>
        <ElButton v-if="!admin" type="primary" @click="requestOpen = true">{{
          t('联系人工客服')
        }}</ElButton>
      </div>
      <div class="support-filters">
        <ElSelect
          v-model="status"
          :placeholder="t('全部状态')"
          :aria-label="t('工单状态')"
          @change="reloadList"
        >
          <ElOption :label="t('全部状态')" value="" />
          <ElOption
            v-for="(label, value) in supportStatusLabel"
            :key="value"
            :label="t(label)"
            :value="value"
          />
        </ElSelect>
        <div class="support-filter-actions">
          <ElCheckbox v-if="admin" v-model="mine" class="mine-filter" @change="reloadList">{{
            t('只看我接单的工单')
          }}</ElCheckbox>
          <ElButton :loading="loading" @click="refresh">{{ t('刷新') }}</ElButton>
        </div>
      </div>
    </div>
    <ElAlert v-if="error" :title="t(error)" type="error" :closable="false" show-icon />
    <div class="support-columns" :class="{ 'has-selected-ticket': !!selectedId }">
      <section class="ticket-list" :aria-label="t('客服工单')" :aria-busy="loading">
        <div class="ticket-cards">
          <p v-if="!tickets.length && !loading">{{ t('暂无客服工单') }}</p>
          <div v-for="ticket in tickets" :key="ticket.id" class="ticket-card-wrapper">
            <button
              type="button"
              class="ticket-card"
              :class="{
                selected: selectedId === ticket.id,
                'has-delete': admin && ticket.status === 'RESOLVED',
              }"
              @click="select(ticket.id)"
            >
              <strong>{{ ticket.subject }}</strong>
              <span
                >{{ t(supportStatusLabel[ticket.status])
                }}<template v-if="admin"> · {{ ticket.requesterUsername }}</template></span
              >
              <time>{{ formatDateTime(ticket.updatedAt) }}</time>
            </button>
            <button
              v-if="admin && ticket.status === 'RESOLVED'"
              type="button"
              class="ticket-delete"
              :aria-label="t('删除工单：{title}', { title: ticket.subject })"
              :title="t('删除工单：{title}', { title: ticket.subject })"
              :disabled="!!deletingId || saving"
              @click.stop="removeTicket(ticket)"
            >
              <AppIcon name="trash" aria-hidden="true" />
            </button>
          </div>
        </div>
        <ElPagination
          v-if="pagination && pagination.total > pagination.pageSize"
          class="ticket-pagination"
          small
          layout="prev, pager, next"
          :total="pagination.total"
          :page-size="pagination.pageSize"
          :current-page="page"
          @current-change="changePage"
        />
      </section>
      <section
        v-if="selectedId"
        class="ticket-detail"
        :class="{ 'admin-ticket-detail': admin }"
        :aria-label="t('工单详情')"
        :aria-busy="detailLoading"
      >
        <SupportConversation
          v-model="draft"
          :admin="admin"
          :detail="detail"
          :loading="detailLoading"
          :error="detailError"
          :saving="saving"
          :pending="!!pendingReply"
          :can-reply="canReply"
          :earlier-loading="earlierLoading"
          @reply="reply"
          @claim="update('claim')"
          @resolve="resolve"
          @earlier="loadEarlier"
          @retry="loadDetail()"
          @open="openHumanSupportConversation(selectedId)"
        />
      </section>
    </div>
    <SupportTicketRequest v-model="requestOpen" @created="created" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { isAxiosError } from 'axios'
import {
  ElAlert,
  ElButton,
  ElCheckbox,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElSelect,
} from 'element-plus'
import { t } from '@/i18n'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import { apiErrorMessage } from '@/utils/apiError'
import { formatDateTime } from '@/utils/format'
import {
  listSupportTickets,
  loadSupportTicket,
  replySupportTicket,
  updateSupportTicket,
  deleteResolvedSupportTicket,
  openHumanSupportConversation,
} from '@/utils/support'
import { supportStatusLabel, type SupportDetail, type SupportTicket } from '@/types/support'
import type { Pagination } from '@/types/api'
import SupportTicketRequest from '@/components/shop/SupportTicketRequest.vue'
import SupportConversation from '@/components/shop/SupportConversation.vue'
import AppIcon from '@/components/AppIcon.vue'

const props = withDefaults(defineProps<{ admin?: boolean }>(), { admin: false })
const user = useUserStore(),
  notifications = useNotificationsStore(),
  route = useRoute(),
  router = useRouter()
const tickets = ref<SupportTicket[]>([]),
  detail = ref<SupportDetail>(),
  pagination = ref<Pagination>()
const page = ref(1),
  status = ref(''),
  mine = ref(false),
  requestOpen = ref(false)
const loading = ref(false),
  detailLoading = ref(false),
  earlierLoading = ref(false),
  saving = ref(false)
const deletingId = ref('')
const error = ref(''),
  detailError = ref(''),
  draft = ref('')
const pendingReply = ref<{ ticketId: string; requestId: string; content: string }>()
const selectedId = computed(() =>
  typeof route.query.ticketId === 'string' ? route.query.ticketId : '',
)
const canReply = computed(
  () => !!detail.value && (!props.admin || detail.value.ticket.assigneeId === user.user?.user.id),
)
let listSequence = 0,
  detailSequence = 0,
  ownerSequence = 0
async function loadList() {
  const sequence = ++listSequence,
    owner = ownerSequence
  loading.value = true
  try {
    const result = await listSupportTickets(props.admin, {
      page: page.value,
      status: status.value,
      mine: mine.value,
    })
    if (sequence !== listSequence || owner !== ownerSequence) return
    tickets.value = result.tickets
    pagination.value = result.pagination
    page.value = result.pagination.currentPage
    error.value = ''
  } catch (cause) {
    if (sequence === listSequence && owner === ownerSequence) {
      tickets.value = []
      error.value = apiErrorMessage(cause, '工单加载失败，请重试')
    }
  } finally {
    if (sequence === listSequence && owner === ownerSequence) loading.value = false
  }
}
async function loadDetail(preserve = false) {
  const id = selectedId.value,
    owner = ownerSequence,
    sequence = ++detailSequence
  if (!id) {
    detail.value = undefined
    detailLoading.value = false
    return
  }
  detailLoading.value = true
  try {
    const result = await loadSupportTicket(props.admin, id)
    if (sequence !== detailSequence || owner !== ownerSequence || id !== selectedId.value) return
    if (preserve && detail.value?.ticket.id === id) {
      if (
        detail.value.messages[0] &&
        result.messages[0] &&
        detail.value.messages[0].id < result.messages[0].id
      )
        result.hasMore = detail.value.hasMore
      result.messages = [
        ...new Map(
          [...detail.value.messages, ...result.messages].map((message) => [message.id, message]),
        ).values(),
      ].sort((a, b) => a.id - b.id)
    }
    detail.value = result
    detailError.value = ''
  } catch (cause) {
    if (sequence === detailSequence && owner === ownerSequence) {
      detail.value = undefined
      detailError.value = apiErrorMessage(cause, '工单详情加载失败，请重试')
    }
  } finally {
    if (sequence === detailSequence && owner === ownerSequence) detailLoading.value = false
  }
}
function select(id: string) {
  void router.replace({ query: { ...route.query, ticketId: id } })
}
function reloadList() {
  page.value = 1
  void loadList()
}
function changePage(value: number) {
  page.value = value
  void loadList()
}
function refresh() {
  if (!user.logged || (props.admin && !user.isAdmin)) return
  void loadList()
  if (!saving.value) void loadDetail(true)
}
async function loadEarlier() {
  if (!detail.value || earlierLoading.value) return
  const id = detail.value.ticket.id,
    owner = ownerSequence,
    sequence = detailSequence,
    before = detail.value.messages[0]?.id
  earlierLoading.value = true
  try {
    const result = await loadSupportTicket(props.admin, id, before)
    if (owner !== ownerSequence || sequence !== detailSequence || detail.value?.ticket.id !== id)
      return
    detail.value.messages = [
      ...new Map(
        [...result.messages, ...detail.value.messages].map((message) => [message.id, message]),
      ).values(),
    ].sort((a, b) => a.id - b.id)
    detail.value.hasMore = result.hasMore
  } catch (cause) {
    if (owner === ownerSequence && sequence === detailSequence)
      detailError.value = apiErrorMessage(cause, '工单消息加载失败，请重试')
  } finally {
    if (owner === ownerSequence) earlierLoading.value = false
  }
}
async function reply() {
  if (!detail.value || saving.value || !canReply.value || !draft.value.trim()) return
  const id = detail.value.ticket.id,
    owner = ownerSequence,
    token = user.user?.token
  pendingReply.value ??= {
    ticketId: id,
    requestId: crypto.randomUUID(),
    content: draft.value.trim(),
  }
  if (pendingReply.value.ticketId !== id) return
  saving.value = true
  detailError.value = ''
  try {
    await replySupportTicket(
      props.admin,
      id,
      pendingReply.value.requestId,
      pendingReply.value.content,
    )
    if (owner !== ownerSequence || token !== user.user?.token || id !== selectedId.value) return
    pendingReply.value = undefined
    draft.value = ''
    await loadDetail(true)
    await loadList()
  } catch (cause) {
    if (owner !== ownerSequence || id !== selectedId.value) return
    detailError.value = apiErrorMessage(cause, '回复失败，请重试')
    if (
      isAxiosError(cause) &&
      cause.response &&
      cause.response.status >= 400 &&
      cause.response.status < 500
    )
      pendingReply.value = undefined
  } finally {
    if (owner === ownerSequence) saving.value = false
  }
}
async function update(action: 'claim' | 'resolve') {
  if (!selectedId.value || saving.value) return
  const id = selectedId.value,
    owner = ownerSequence
  saving.value = true
  try {
    await updateSupportTicket(props.admin, id, action)
    if (owner !== ownerSequence || id !== selectedId.value) return
    await loadDetail(true)
    await loadList()
  } catch (cause) {
    if (owner === ownerSequence && id === selectedId.value)
      detailError.value = apiErrorMessage(cause, '工单更新失败，请刷新后重试')
  } finally {
    if (owner === ownerSequence) saving.value = false
  }
}
async function resolve() {
  const id = selectedId.value,
    owner = ownerSequence
  try {
    await ElMessageBox.confirm(t('确认将该工单标记为已解决？'), t('确认操作'), {
      type: 'warning',
      confirmButtonText: t('确认'),
      cancelButtonText: t('取消'),
    })
  } catch {
    return
  }
  if (owner === ownerSequence && id === selectedId.value) await update('resolve')
}
async function removeTicket(ticket: SupportTicket) {
  if (!props.admin || ticket.status !== 'RESOLVED' || deletingId.value || saving.value) return
  const id = ticket.id,
    owner = ownerSequence,
    token = user.user?.token
  deletingId.value = id
  try {
    try {
      await ElMessageBox.confirm(
        t('确认删除该已解决工单？删除后将清除该工单的聊天记录。'),
        t('确认操作'),
        { type: 'warning', confirmButtonText: t('删除'), cancelButtonText: t('取消') },
      )
    } catch {
      return
    }
    if (owner !== ownerSequence || token !== user.user?.token) return
    await deleteResolvedSupportTicket(id)
    if (owner !== ownerSequence || token !== user.user?.token) return
    ++listSequence
    tickets.value = tickets.value.filter((item) => item.id !== id)
    if (selectedId.value === id) {
      ++detailSequence
      detail.value = undefined
      draft.value = ''
      pendingReply.value = undefined
      await router.replace({ query: { ...route.query, ticketId: undefined } })
    }
    await loadList()
    ElMessage.success(t('工单已删除'))
  } catch (cause) {
    if (owner === ownerSequence && token === user.user?.token)
      error.value = apiErrorMessage(cause, '删除工单失败，请重试')
  } finally {
    if (owner === ownerSequence) deletingId.value = ''
  }
}
function created(ticket: SupportTicket) {
  status.value = ''
  mine.value = false
  page.value = 1
  void loadList()
  select(ticket.id)
  openHumanSupportConversation(ticket.id)
}
watch(selectedId, () => {
  draft.value = ''
  pendingReply.value = undefined
  detail.value = undefined
  detailError.value = ''
  void loadDetail()
})
watch(
  () => user.user?.token,
  () => {
    ++ownerSequence
    ++listSequence
    ++detailSequence
    tickets.value = []
    detail.value = undefined
    draft.value = ''
    pendingReply.value = undefined
    saving.value = false
    deletingId.value = ''
    requestOpen.value = false
    if (user.logged) {
      void loadList()
      void loadDetail()
    }
  },
  { immediate: true },
)
watch(() => (props.admin ? notifications.orderRevision : notifications.revision), refresh)
watch(
  () => notifications.supportRevision,
  () => {
    if (!user.logged) return
    void loadList()
    if (notifications.latestSupportTicketId === selectedId.value && !saving.value)
      void loadDetail(true)
  },
)
let polling: ReturnType<typeof setInterval> | undefined
watch(
  () => notifications.connected,
  (connected) => {
    clearInterval(polling)
    polling = undefined
    if (!connected)
      polling = setInterval(() => {
        if (document.visibilityState !== 'hidden') refresh()
      }, 5000)
  },
  { immediate: true },
)
onBeforeUnmount(() => {
  clearInterval(polling)
  ++ownerSequence
  ++listSequence
  ++detailSequence
})
</script>

<style scoped>
.support-page {
  max-width: 1200px;
  margin: 2rem auto;
  padding: 0 1rem;
}
.admin-support {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  gap: 1rem;
  margin: 0;
  padding: 0;
  max-width: none;
}
.admin-support .support-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  flex-shrink: 0;
  gap: 0.75rem 1.5rem;
}
.admin-support .support-heading h2 {
  color: var(--el-color-primary);
  font-size: 1.375rem;
  font-weight: 600;
}
.admin-support .support-filters {
  flex: 1;
  min-width: 0;
  margin: 0;
}
.admin-support .support-columns {
  flex: 1;
  min-height: 0;
  grid-template-columns: 280px minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  align-items: stretch;
  gap: 1rem;
}
.admin-support .ticket-list {
  display: flex;
  flex-direction: column;
  min-height: 0;
  max-height: none;
  gap: 0.75rem;
  padding: 0;
  border: none;
  border-radius: 0;
  background: transparent;
  overflow: hidden;
  scrollbar-gutter: auto;
}
.admin-support .ticket-cards {
  flex: 1;
  min-height: 0;
  padding-right: 0.25rem;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}
.admin-support .ticket-pagination {
  flex-shrink: 0;
  justify-content: center;
}
.admin-support .ticket-card {
  padding: 0.875rem;
  border: none;
  background: #89e9e0;
  color: #173653;
  transition:
    background-color 0.15s,
    box-shadow 0.15s;
}
.admin-support .ticket-card:hover {
  box-shadow: inset 0 0 0 1px rgb(23 54 83 / 24%);
}
.admin-support .ticket-card.selected {
  background: #57a9fb;
}
.admin-support .ticket-card span,
.admin-support .ticket-card time {
  color: #234762;
}
.admin-support .admin-ticket-detail {
  min-height: 0;
  padding: 0;
  border: none;
  background: transparent;
}
.support-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 1rem;
}
.support-heading h2 {
  font-size: 1.5rem;
  margin: 0;
}
.support-heading p {
  color: var(--el-text-color-secondary);
  margin: 0.5rem 0;
}
.support-filters {
  display: flex;
  align-items: center;
  gap: 1rem;
  margin: 1rem 0;
  flex-wrap: wrap;
}
.support-filters .el-select {
  width: 150px;
}
.support-filter-actions {
  display: flex;
  align-items: center;
  gap: 1rem;
  max-width: 100%;
  flex-wrap: wrap;
  justify-content: flex-end;
}
.admin-support .support-filter-actions {
  margin-left: auto;
}
.admin-support .mine-filter :deep(.el-checkbox__label) {
  color: #9fdb1d;
  white-space: normal;
}
.support-columns {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 1rem;
}
.ticket-list {
  padding: 1rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 12px;
  background: var(--admin-panel-bg, var(--el-bg-color));
  min-width: 0;
  max-height: clamp(540px, calc(100dvh - 245px), 820px);
  overflow-y: auto;
  scrollbar-gutter: stable;
}
.ticket-card-wrapper {
  position: relative;
  margin-bottom: 0.75rem;
}
.ticket-card {
  display: grid;
  width: 100%;
  gap: 0.5rem;
  padding: 1rem;
  text-align: left;
  color: var(--el-text-color-primary);
  background: var(--el-fill-color-light);
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
}
.ticket-card.selected {
  border-color: var(--el-color-primary);
}
.ticket-card strong {
  overflow-wrap: anywhere;
}
.ticket-card.has-delete time {
  padding-right: 40px;
}
.ticket-delete {
  position: absolute;
  right: 0.875rem;
  bottom: 0.875rem;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: #faac7b;
  color: #85421a;
  font: inherit;
  font-size: 1rem;
  cursor: pointer;
}
.ticket-delete:hover:not(:disabled) {
  background: #f59a61;
}
.ticket-delete:focus-visible {
  outline: 2px solid #85421a;
  outline-offset: 2px;
}
.ticket-delete:disabled {
  opacity: 0.5;
  cursor: default;
}
.ticket-card span,
time {
  font-size: 0.8125rem;
  color: var(--el-text-color-secondary);
}
.ticket-detail {
  min-width: 0;
}
@media (max-width: 800px) {
  .support-columns,
  .admin-support .support-columns {
    grid-template-columns: 1fr;
  }
  .ticket-list {
    max-height: 240px;
  }
  .admin-support .support-columns.has-selected-ticket {
    grid-template-rows: minmax(64px, 0.22fr) minmax(0, 1fr);
  }
  .support-heading {
    flex-wrap: wrap;
  }
}
</style>
