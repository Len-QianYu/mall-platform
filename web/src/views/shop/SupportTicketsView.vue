<template>
  <div class="support-page" :class="{ 'admin-support': admin }">
    <div class="support-heading">
      <div>
        <h2>{{ t(admin ? '客服工单' : '我的客服工单') }}</h2>
        <p>{{ t('查看人工客服处理进度和回复') }}</p>
      </div>
      <ElButton v-if="!admin" type="primary" @click="requestOpen = true">{{
        t('联系人工客服')
      }}</ElButton>
    </div>
    <div class="support-filters">
      <ElSelect v-model="status" :aria-label="t('工单状态')" @change="reloadList">
        <ElOption :label="t('全部状态')" value="" />
        <ElOption
          v-for="(label, value) in supportStatusLabel"
          :key="value"
          :label="t(label)"
          :value="value"
        />
      </ElSelect>
      <ElCheckbox v-if="admin" v-model="mine" @change="reloadList">{{
        t('只看我接单的工单')
      }}</ElCheckbox>
      <ElButton :loading="loading" @click="refresh">{{ t('刷新') }}</ElButton>
    </div>
    <ElAlert v-if="error" :title="t(error)" type="error" :closable="false" show-icon />
    <div class="support-columns">
      <section class="ticket-list" :aria-label="t('客服工单')" :aria-busy="loading">
        <p v-if="!tickets.length && !loading">{{ t('暂无客服工单') }}</p>
        <button
          v-for="ticket in tickets"
          :key="ticket.id"
          type="button"
          class="ticket-card"
          :class="{ selected: selectedId === ticket.id }"
          @click="select(ticket.id)"
        >
          <strong>{{ ticket.subject }}</strong>
          <span
            >{{ t(supportStatusLabel[ticket.status])
            }}<template v-if="admin"> · {{ ticket.requesterUsername }}</template></span
          >
          <time>{{ formatDateTime(ticket.updatedAt) }}</time>
        </button>
        <ElPagination
          v-if="pagination && pagination.total > pagination.pageSize"
          small
          layout="prev, pager, next"
          :total="pagination.total"
          :page-size="pagination.pageSize"
          :current-page="page"
          @current-change="changePage"
        />
      </section>
      <section
        v-if="admin || selectedId"
        class="ticket-detail"
        :aria-label="t('工单详情')"
        :aria-busy="detailLoading"
      >
        <p v-if="detailError" role="alert">{{ t(detailError) }}</p>
        <template v-if="detail">
          <div class="detail-heading">
            <h3>{{ detail.ticket.subject }}</h3>
            <ElTag>{{ t(supportStatusLabel[detail.ticket.status]) }}</ElTag>
          </div>
          <ElButton
            v-if="!admin"
            type="primary"
            plain
            @click="openHumanSupportConversation(detail.ticket.id)"
            >{{ t('在客服窗口交流') }}</ElButton
          >
          <p class="ticket-number">{{ t('工单号') }}：{{ detail.ticket.id }}</p>
          <p v-if="detail.ticket.status === 'WAITING'">{{ t('已提交，等待人工客服回复') }}</p>
          <p v-if="detail.ticket.assigneeName">
            {{ t('接单客服') }}：{{ detail.ticket.assigneeName }}
          </p>
          <RouterLink
            v-if="detail.ticket.orderId"
            :to="
              admin
                ? { name: 'admin_orders', query: { orderId: String(detail.ticket.orderId) } }
                : { name: 'order_detail', params: { id: detail.ticket.orderId } }
            "
            >{{ t('关联订单') }}：{{ detail.ticket.orderNo }}</RouterLink
          >
          <details v-if="detail.context.length" class="ticket-context">
            <summary>{{ t('用户附上的最近对话') }}</summary>
            <div v-for="(turn, index) in detail.context" :key="index">
              <p>
                <b>{{ t('用户') }}：</b>{{ turn.userContent }}
              </p>
              <p>
                <b>{{ t('智能客服') }}：</b>{{ turn.assistantContent }}
              </p>
            </div>
          </details>
          <ElButton v-if="detail.hasMore" :loading="earlierLoading" @click="loadEarlier">{{
            t('加载更早消息')
          }}</ElButton>
          <div class="support-messages" role="log" aria-live="polite" :aria-label="t('工单消息')">
            <article
              v-for="message in detail.messages"
              :key="message.id"
              class="support-message"
              :class="{ staff: message.senderType === 'STAFF' }"
            >
              <div>
                <strong
                  >{{ t(message.senderType === 'STAFF' ? '人工客服' : '用户') }} ·
                  {{ message.senderName }}</strong
                ><time>{{ formatDateTime(message.createdAt) }}</time>
              </div>
              <p>{{ message.content }}</p>
            </article>
          </div>
          <div v-if="detail.ticket.status !== 'RESOLVED'" class="ticket-actions">
            <ElButton
              v-if="admin && detail.ticket.assigneeId !== user.user?.user.id"
              type="primary"
              :loading="saving"
              @click="update('claim')"
              >{{ t('接单') }}</ElButton
            >
            <ElButton v-if="canReply" :disabled="saving" @click="resolve">{{
              t('标记为已解决')
            }}</ElButton>
          </div>
          <form
            v-if="canReply && detail.ticket.status !== 'RESOLVED'"
            class="support-reply"
            @submit.prevent="reply"
          >
            <label for="support-reply">{{ t(admin ? '回复用户' : '发送消息') }}</label>
            <ElInput
              id="support-reply"
              v-model="draft"
              type="textarea"
              :rows="3"
              maxlength="4000"
              show-word-limit
              :disabled="saving || !!pendingReply"
            />
            <p v-if="pendingReply && !saving">{{ t('回复结果暂未确认，重试会沿用原请求号。') }}</p>
            <ElButton
              native-type="submit"
              type="primary"
              :loading="saving"
              :disabled="!draft.trim()"
              >{{ t('发送') }}</ElButton
            >
          </form>
        </template>
        <p v-else-if="admin && !detailLoading && !detailError">{{ t('请选择一个工单查看详情') }}</p>
      </section>
    </div>
    <SupportTicketRequest v-model="requestOpen" @created="created" />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { isAxiosError } from 'axios'
import {
  ElAlert,
  ElButton,
  ElCheckbox,
  ElInput,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElSelect,
  ElTag,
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
  openHumanSupportConversation,
} from '@/utils/support'
import { supportStatusLabel, type SupportDetail, type SupportTicket } from '@/types/support'
import type { Pagination } from '@/types/api'
import SupportTicketRequest from '@/components/shop/SupportTicketRequest.vue'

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
  margin: 0;
  padding: 0;
  max-width: none;
}
.support-heading,
.detail-heading {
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
.support-columns {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 1rem;
}
.ticket-list,
.ticket-detail {
  padding: 1rem;
  border: 1px solid var(--el-border-color-light);
  border-radius: 12px;
  background: var(--admin-panel-bg, var(--el-bg-color));
  min-width: 0;
}
.ticket-card {
  display: grid;
  width: 100%;
  gap: 0.5rem;
  padding: 1rem;
  margin-bottom: 0.75rem;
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
.ticket-card span,
time,
.ticket-number {
  font-size: 0.8125rem;
  color: var(--el-text-color-secondary);
}
.ticket-number {
  overflow-wrap: anywhere;
}
.ticket-context {
  margin: 1rem 0;
  padding: 0.75rem;
  background: var(--el-fill-color-light);
  border-radius: 8px;
}
.ticket-context summary {
  cursor: pointer;
}
.ticket-context p,
.support-message p {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.support-messages {
  display: grid;
  gap: 0.75rem;
  margin: 1rem 0;
}
.support-message {
  padding: 1rem;
  background: var(--el-fill-color-light);
  border-radius: 8px;
}
.support-message.staff {
  background: var(--el-color-primary-light-9);
}
.support-message > div {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 0.5rem;
}
.support-message p {
  margin: 0.75rem 0 0;
}
.ticket-actions {
  display: flex;
  gap: 0.75rem;
  margin: 1rem 0;
}
.support-reply {
  display: grid;
  gap: 0.75rem;
}
.support-reply .el-button {
  justify-self: end;
}
@media (max-width: 800px) {
  .support-columns {
    grid-template-columns: 1fr;
  }
  .support-heading {
    flex-wrap: wrap;
  }
}
</style>
