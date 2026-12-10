<template>
  <header class="admin-header">
    <div class="header-left">
      <!-- 折叠/展开侧边栏 -->
      <ElButton
        class="header-btn"
        text
        :aria-label="collapsed ? t('展开侧边栏') : t('收起侧边栏')"
        @click="emit('toggleSidebar')"
      >
        <AppIcon :name="collapsed ? 'sidebar-simple' : 'sidebar'" aria-hidden="true" />
      </ElButton>

      <!-- 刷新当前页面 -->
      <ElButton class="header-btn" text :aria-label="t('刷新')" @click="emit('refresh')">
        <AppIcon name="arrow-clockwise" aria-hidden="true" />
      </ElButton>

      <!-- 面包屑：取当前路由 meta 上的 breadcrumbParent / breadcrumbCurrent -->
      <ElBreadcrumb class="header-breadcrumb">
        <ElBreadcrumbItem :to="{ name: 'admin_dashboard' }">{{ t('管理后台') }}</ElBreadcrumbItem>
        <ElBreadcrumbItem v-if="route.meta.breadcrumbParent">
          {{ t(String(route.meta.breadcrumbParent ?? '')) }}
        </ElBreadcrumbItem>
        <ElBreadcrumbItem>{{ t(String(route.meta.breadcrumbCurrent ?? '')) }}</ElBreadcrumbItem>
      </ElBreadcrumb>
    </div>

    <div class="header-right">
      <!-- 全屏 -->
      <ElButton
        class="header-btn"
        text
        :aria-label="isFullscreen ? t('退出全屏') : t('全屏')"
        :title="isFullscreen ? t('退出全屏') : t('全屏')"
        @click="toggleFullscreen"
      >
        <AppIcon :name="isFullscreen ? 'arrows-in' : 'arrows-out'" aria-hidden="true" />
      </ElButton>

      <!-- 亮色 / 暗色切换：图标表示点击后切换到的模式，亮色时显示月亮，暗色时显示太阳 -->
      <ElButton
        class="header-btn"
        text
        :aria-label="isDark ? t('切换到亮色模式') : t('切换到暗色模式')"
        :title="isDark ? t('切换到亮色模式') : t('切换到暗色模式')"
        @click="toggleTheme"
      >
        <AppIcon
          :name="isDark ? 'sun' : 'moon-stars'"
          :class="isDark ? 'icon-tone-warning' : 'icon-tone-ai'"
          aria-hidden="true"
        />
      </ElButton>

      <LanguageSwitch icon-only class="header-btn" />

      <NotificationDropdown v-slot="{ open }" admin>
        <button
          type="button"
          class="header-btn notification-link"
          :aria-label="t('消息通知')"
          :title="t('消息通知')"
          :aria-expanded="open"
          aria-haspopup="dialog"
        >
          <ElBadge
            color="#7BC0FC"
            :value="notificationsStore.orderUnreadCount"
            :hidden="notificationsStore.orderUnreadCount === 0"
            :max="99"
          >
            <AppIcon name="bell" class="icon-tone-info" aria-hidden="true" />
          </ElBadge>
        </button>
      </NotificationDropdown>

      <!-- 用户菜单 -->
      <ElDropdown trigger="click" @command="handleCommand">
        <div class="user-box">
          <ElAvatar :size="30" :src="avatarUrl">
            {{ userStore.name.charAt(0).toUpperCase() }}
          </ElAvatar>
          <span class="user-name">{{ userStore.name }}</span>
          <UserRoleTag :role="userStore.role" size="small" />
        </div>
        <template #dropdown>
          <ElDropdownMenu>
            <ElDropdownItem command="profile">
              <AppIcon
                name="user-circle"
                weight="duotone"
                class="dropdown-icon icon-tone-info"
                aria-hidden="true"
              />
              <span>{{ t('个人中心') }}</span>
            </ElDropdownItem>
            <ElDropdownItem command="shop">
              <AppIcon
                name="storefront"
                weight="duotone"
                class="dropdown-icon icon-tone-primary"
                aria-hidden="true"
              />
              <span>{{ t('返回商城') }}</span>
            </ElDropdownItem>
            <ElDropdownItem command="logout" divided>
              <AppIcon name="sign-out" weight="duotone" class="dropdown-icon" aria-hidden="true" />
              <span>{{ t('退出登录') }}</span>
            </ElDropdownItem>
          </ElDropdownMenu>
        </template>
      </ElDropdown>
    </div>
  </header>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { t } from '@/i18n'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ElAvatar,
  ElBadge,
  ElBreadcrumb,
  ElBreadcrumbItem,
  ElButton,
  ElDropdown,
  ElDropdownItem,
  ElDropdownMenu,
  ElMessage,
} from 'element-plus'
import request from '@/utils/request'
import { assetUrl } from '@/utils/format'
import { useUserStore } from '@/stores/user'
import { useNotificationsStore } from '@/stores/notifications'
import { useTheme } from '@/utils/useTheme'
import UserRoleTag from '@/components/UserRoleTag.vue'
import LanguageSwitch from '@/components/LanguageSwitch.vue'
import NotificationDropdown from '@/components/shop/NotificationDropdown.vue'

defineProps<{ collapsed: boolean }>()

const emit = defineEmits<{
  toggleSidebar: []
  refresh: []
}>()

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const notificationsStore = useNotificationsStore()
const { isDark, toggleTheme } = useTheme()

// 没有头像时后端返回 null，交给 ElAvatar 显示用户名首字母
const avatarUrl = computed(() => assetUrl(userStore.user?.user.avatarUrl))

watch(
  () => userStore.user?.token,
  (token) => {
    if (token) void userStore.refreshProfile().catch(() => {})
  },
  { immediate: true },
)

// 全屏状态以 fullscreenchange 事件为准：按 Esc 退出全屏不会经过按钮
const isFullscreen = ref(false)

const syncFullscreen = () => {
  isFullscreen.value = document.fullscreenElement !== null
}

const toggleFullscreen = () => {
  if (document.fullscreenElement) {
    document.exitFullscreen().catch(() => undefined)
  } else {
    document.documentElement.requestFullscreen().catch(() => undefined)
  }
}

onMounted(() => {
  syncFullscreen()
  document.addEventListener('fullscreenchange', syncFullscreen)
})

onUnmounted(() => {
  document.removeEventListener('fullscreenchange', syncFullscreen)
})

const handleCommand = (command: string | number | object) => {
  if (command === 'profile') {
    router.push({ name: 'admin_profile' })
  } else if (command === 'shop') {
    router.push({ name: 'index' })
  } else if (command === 'logout') {
    logout()
  }
}

// 退出登录：JWT 无状态，后端 /logout 目前只是占位，请求成功与否都清掉本地登录状态
const logout = () => {
  request
    .post('/logout')
    .catch(() => undefined)
    .finally(() => {
      userStore.logout()
      ElMessage.success(t('已退出登录'))
      router.replace({ name: 'login' })
    })
}
</script>

<style lang="scss" scoped>
.admin-header {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: space-between;
  height: 50px;
  padding: 0 1rem 0 0.5rem;
  border-bottom: 1px solid var(--el-border-color-light);
  background-color: var(--el-bg-color);

  // 顶栏图标按钮；margin 抵消 .el-button + .el-button 的左外边距
  .header-btn {
    width: 32px;
    height: 32px;
    margin: 0;
    padding: 0;
    font-size: 1.25rem;
  }
}

.header-left,
.header-right {
  display: flex;
  align-items: center;
  gap: 0.25rem;
}

.header-right {
  gap: 0.5rem;
}

:deep(.header-btn .app-icon) {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 1em;
  height: 1em;
  font-size: 1.25rem;
  line-height: 1;
}

.header-breadcrumb {
  margin-left: 0.5rem;
}

.notification-link {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--el-border-radius-base);
  background: transparent;
  color: var(--el-text-color-regular);
  cursor: pointer;

  &:hover,
  &[aria-expanded='true'] {
    background-color: var(--el-fill-color-light);
    color: var(--el-color-primary);
  }
}

@media (max-width: 768px) {
  .header-right {
    gap: 0.25rem;
  }

  .header-breadcrumb,
  .user-name,
  :deep(.user-role-tag) {
    display: none;
  }
}

.user-box {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  margin-left: 0.5rem;
  padding: 0.25rem 0.5rem;
  border-radius: 9999px;
  cursor: pointer;
  transition: background-color 0.15s;

  &:hover {
    background-color: var(--el-fill-color-light);
  }
}

.user-name {
  color: var(--el-text-color-primary);
  font-size: 0.875rem;
}

.dropdown-icon {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  width: 1.125rem;
  margin-right: 0.5rem;
  font-size: 1rem;
  line-height: 1;
}
</style>
