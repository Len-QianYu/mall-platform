<template>
  <aside class="admin-sidebar" :class="{ 'is-collapsed': collapsed }">
    <!-- 左上角 Logo -->
    <RouterLink class="logo-link" :to="{ name: 'admin_dashboard' }">
      <img src="@/assets/logo/logo.png" class="logo-img" alt="Prompt Pals" />
    </RouterLink>

    <!-- 菜单：index 即路由路径，router 模式下点击直接跳转 -->
    <ElMenu
      class="sidebar-menu"
      :default-active="
        typeof route.meta.activeMenu === 'string' ? route.meta.activeMenu : route.path
      "
      :default-openeds="['trade']"
      :collapse="collapsed"
      :collapse-transition="false"
      router
    >
      <ElMenuItem index="/admin">
        <AppIcon
          name="gauge"
          weight="duotone"
          class="menu-icon icon-tone-primary"
          aria-hidden="true"
        />
        <template #title>{{ t('仪表盘') }}</template>
      </ElMenuItem>

      <ElMenuItem index="/admin/users">
        <AppIcon
          name="users"
          weight="duotone"
          class="menu-icon icon-tone-info"
          aria-hidden="true"
        />
        <template #title>{{ t('用户管理') }}</template>
      </ElMenuItem>

      <ElMenuItem index="/admin/products">
        <AppIcon
          name="package"
          weight="duotone"
          class="menu-icon icon-tone-primary"
          aria-hidden="true"
        />
        <template #title>{{ t('商品管理') }}</template>
      </ElMenuItem>

      <ElMenuItem index="/admin/seckill">
        <AppIcon
          name="lightning"
          weight="duotone"
          class="menu-icon icon-tone-warning"
          aria-hidden="true"
        />
        <template #title>{{ t('秒杀活动') }}</template>
      </ElMenuItem>

      <ElSubMenu index="trade">
        <template #title>
          <AppIcon
            name="wallet"
            weight="duotone"
            class="menu-icon icon-tone-success"
            aria-hidden="true"
          />
          <span>{{ t('交易管理') }}</span>
        </template>
        <ElMenuItem index="/admin/orders">
          <AppIcon
            name="receipt"
            weight="duotone"
            class="menu-icon icon-tone-primary"
            aria-hidden="true"
          />
          <template #title>{{ t('订单管理') }}</template>
        </ElMenuItem>
        <ElMenuItem index="/admin/payments">
          <AppIcon
            name="credit-card"
            weight="duotone"
            class="menu-icon icon-tone-success"
            aria-hidden="true"
          />
          <template #title>{{ t('支付流水') }}</template>
        </ElMenuItem>
      </ElSubMenu>

      <ElMenuItem index="/admin/support">
        <AppIcon
          name="headset"
          weight="duotone"
          class="menu-icon icon-tone-info"
          aria-hidden="true"
        />
        <template #title>{{ t('客服工单') }}</template>
      </ElMenuItem>

      <ElMenuItem index="/admin/knowledge">
        <AppIcon
          name="book-open"
          weight="duotone"
          class="menu-icon icon-tone-ai"
          aria-hidden="true"
        />
        <template #title>{{ t('知识库管理') }}</template>
      </ElMenuItem>

      <ElMenuItem index="/admin/models">
        <AppIcon name="cpu" weight="duotone" class="menu-icon icon-tone-ai" aria-hidden="true" />
        <template #title>{{ t('模型状态') }}</template>
      </ElMenuItem>
      <ElMenuItem index="/admin/tools">
        <AppIcon
          name="wrench"
          weight="duotone"
          class="menu-icon icon-tone-warning"
          aria-hidden="true"
        />
        <template #title>{{ t('工具管理') }}</template>
      </ElMenuItem>
      <ElMenuItem index="/admin/observability">
        <AppIcon
          name="pulse"
          weight="duotone"
          class="menu-icon icon-tone-success"
          aria-hidden="true"
        />
        <template #title>{{ t('可观测性') }}</template>
      </ElMenuItem>
    </ElMenu>
  </aside>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { t } from '@/i18n'
import { RouterLink, useRoute } from 'vue-router'
import { ElMenu, ElMenuItem, ElSubMenu } from 'element-plus'

defineProps<{ collapsed: boolean }>()

const route = useRoute()
</script>

<style lang="scss" scoped>
.admin-sidebar {
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  width: 220px;
  border-right: 1px solid var(--el-border-color-light);
  background-color: var(--el-bg-color);
  overflow: hidden;
  transition: width 0.3s ease;

  &.is-collapsed {
    width: 64px;

    .logo-img {
      width: 32px;
      height: 32px;
      object-fit: cover;
    }
  }
}

// Logo 区域与顶栏等高
.logo-link {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  height: 50px;
  padding: 0 1rem;
  border-bottom: 1px solid var(--el-border-color-lighter);
  text-decoration: none;
}

.logo-img {
  display: block;
  flex-shrink: 0;
  width: 10rem;
  height: auto;
  max-height: 50px;
  object-fit: contain;
  object-position: left;
}

.sidebar-menu {
  // 覆盖 Element Plus 菜单的 CSS 变量：菜单项更紧凑，悬停用灰底，选中用主题色
  --el-menu-bg-color: transparent;
  --el-menu-text-color: var(--el-text-color-regular);
  --el-menu-hover-bg-color: var(--el-fill-color-light);
  --el-menu-item-height: 40px;
  --el-menu-sub-item-height: 40px;
  --el-menu-base-level-padding: 12px;
  --el-menu-level-padding: 16px;

  flex: 1;
  width: 100%; // 折叠时也撑满侧边栏，不用 Element Plus 按图标算出的宽度
  padding: 0.5rem;
  border-right: none;
  overflow-x: hidden;
  overflow-y: auto;

  :deep(.el-menu-item),
  :deep(.el-sub-menu__title) {
    margin-bottom: 0.25rem;
    border-radius: 6px;
  }

  :deep(.el-menu-item.is-active) {
    background-color: var(--el-color-primary-light-9);
    font-weight: 500;

    .menu-icon {
      --app-icon-color: var(--app-icon-primary);
    }
  }

  // Element Plus 的菜单会让 i 继承文字色，显式保留业务图标色。
  .menu-icon {
    color: var(--app-icon-color, var(--app-icon-primary));
  }
}

// Phosphor Icons 按 Element Plus 菜单图标（.el-icon）的尺寸排版
.menu-icon {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: center;
  width: var(--el-menu-icon-width);
  height: 24px;
  margin-right: 5px;
  border-radius: 6px;
  background-color: color-mix(
    in srgb,
    var(--app-icon-color, var(--app-icon-primary)) 10%,
    transparent
  );
  font-size: 18px;
  line-height: 1;
}

.el-menu--collapse .menu-icon {
  margin-right: 0;
}
</style>
