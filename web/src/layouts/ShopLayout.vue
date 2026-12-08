<template>
  <ElConfigProvider :locale="elementLocale">
    <div class="shop-layout">
      <ShopHeader :chat-enabled="chatEnabled" @toggle-chat="toggleChat" />

      <main class="shop-main">
        <RouterView />
      </main>

      <footer class="shop-footer">
        <div class="shop-container footer-inner">
          <span>lyqy &copy; {{ currentYear }} Prompt Pals.</span>
          <span>{{ t('正品保障 · 极速发货 · 售后无忧') }}</span>
        </div>
      </footer>
      <CustomerChat :enabled="chatEnabled" />
    </div>
  </ElConfigProvider>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { RouterView, useRouter } from 'vue-router'
import { ElConfigProvider, ElMessage, ElNotification } from 'element-plus'
import { useLocale, t } from '@/i18n'
import ShopHeader from '@/components/shop/ShopHeader.vue'
import CustomerChat from '@/components/shop/CustomerChat.vue'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import {
  notificationDescription,
  notificationLabel,
  notificationTarget,
} from '@/utils/notifications'
import { OPEN_HUMAN_SUPPORT } from '@/utils/support'
// 引入 Bootstrap Icons（顶栏和各商城页面共用）
import 'bootstrap-icons/font/bootstrap-icons.css'

const currentYear = new Date().getFullYear()
const userStore = useUserStore()
const notifications = useNotificationsStore()
const router = useRouter()
const { elementLocale } = useLocale()

const CHAT_ENABLED_STORAGE_KEY = 'prompt-pals-customer-chat-enabled'
const chatEnabled = ref(readChatEnabled())

function readChatEnabled(): boolean {
  try {
    return localStorage.getItem(CHAT_ENABLED_STORAGE_KEY) === 'true'
  } catch {
    return false
  }
}

function toggleChat() {
  chatEnabled.value = !chatEnabled.value
  try {
    localStorage.setItem(CHAT_ENABLED_STORAGE_KEY, String(chatEnabled.value))
  } catch {
    // 浏览器禁用存储时，当前页面仍可切换客服入口。
  }
}
function openHumanChat() {
  if (userStore.logged && !chatEnabled.value) toggleChat()
}
window.addEventListener(OPEN_HUMAN_SUPPORT, openHumanChat)
onBeforeUnmount(() => window.removeEventListener(OPEN_HUMAN_SUPPORT, openHumanChat))

watch(
  () => userStore.user?.token,
  () => {
    if (userStore.logged) notifications.start()
    else notifications.stop()
  },
  { immediate: true, flush: 'sync' },
)

watch(
  () => notifications.latestNotification,
  (notification) => {
    if (!notification) return
    const token = userStore.user?.token
    const popup = ElNotification({
      title: t(notificationLabel(notification)),
      message: notificationDescription(notification),
      type:
        notification.type === 'PRICE_DROP'
          ? 'success'
          : notification.type === 'PRICE_RISE'
            ? 'warning'
            : 'info',
      duration: 6000,
      onClick: async () => {
        if (token !== userStore.user?.token) return
        if (notification.type !== 'ORDER_SHIPPED') {
          await router.push({ name: 'notifications' })
          return
        }
        try {
          await notifications.markRead(notification.id, 'user', notification.type)
          if (token !== userStore.user?.token) return
          popup.close()
          await router.push(notificationTarget(notification))
        } catch (failure) {
          if (token === userStore.user?.token)
            ElMessage.error(t(failure instanceof Error ? failure.message : '标记已读失败'))
        }
      },
    })
  },
)

onBeforeUnmount(() => notifications.stop())
</script>

<style lang="scss" scoped>
// 页面整体滚动（顶栏 sticky），页脚在内容不足一屏时贴底
.shop-layout {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  background-color: var(--el-bg-color-page);
}

.shop-main {
  flex: 1;
  padding: 1.5rem 0 2.5rem;
}

.shop-footer {
  border-top: 1px solid var(--el-border-color-light);
  background-color: var(--el-bg-color);
  color: var(--el-text-color-secondary);
  font-size: 0.75rem;
}

.footer-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 3rem;
}
</style>

<style lang="scss">
// body 默认 margin 会让 100vh 的布局多出滚动条
body {
  margin: 0;
}

// 各商城页面共用的结构样式：内容宽度、区块标题、商品网格、商品图占位、次要文字
.shop-container {
  width: 100%;
  max-width: 1200px;
  margin: 0 auto;
  padding: 0 1rem;
  box-sizing: border-box;
}

.shop-main {
  .section-title {
    display: flex;
    align-items: center;
    gap: 0.5rem;
    margin: 0 0 1rem;
    color: var(--el-text-color-primary);
    font-size: 1.25rem;
    font-weight: 600;

    i {
      color: var(--app-icon-color, var(--app-icon-primary));
    }
  }

  // 卡片按宽度自动换行：大屏 4–5 列，手机 2 列
  .product-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
    gap: 1rem;

    @media (max-width: 480px) {
      grid-template-columns: repeat(2, 1fr);
      gap: 0.75rem;
    }
  }

  .image-placeholder {
    display: flex;
    align-items: center;
    justify-content: center;
    background-color: var(--el-fill-color-light);
    color: var(--el-text-color-placeholder);
  }

  .price {
    color: var(--el-color-danger);
    font-weight: 600;
  }

  .text-secondary {
    color: var(--el-text-color-secondary);
    font-size: 0.75rem;
  }

  .page-pagination {
    justify-content: center;
    margin-top: 1.5rem;
  }
}
</style>
