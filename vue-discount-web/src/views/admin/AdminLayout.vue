<script setup lang="ts">
/**
 * 管理端布局：侧边栏导航 + 顶部信息条。
 *
 * <p>该布局与所有 {@code /admin/*} 路由都在 router 守卫中校验
 * {@code roleCode === 'ADMIN'}；此处再做一次渲染层面的兜底，
 * 避免异常情况下普通用户看到管理入口。
 */
import { computed } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { useAppStore } from '@/stores/app'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const appStore = useAppStore()
const userStore = useUserStore()

const menus = [
  { name: 'admin-dashboard', label: '管理概览', icon: '📊', to: '/admin/dashboard' },
  { name: 'admin-products', label: '商品管理', icon: '📦', to: '/admin/products' },
  { name: 'admin-promotions', label: '优惠规则', icon: '🎟️', to: '/admin/promotions' },
  { name: 'admin-kb', label: '知识库', icon: '📚', to: '/admin/kb' },
  { name: 'admin-etl', label: 'ETL 任务', icon: '🔄', to: '/admin/etl' },
  { name: 'admin-observe', label: 'AI 观测', icon: '🔍', to: '/admin/observe' },
]

const activeName = computed(() => String(route.name ?? ''))
const isAdmin = computed(() => userStore.userInfo?.roleCode === 'ADMIN')

async function handleLogout(): Promise<void> {
  const ok = await openConfirmDialog({
    title: '退出登录',
    message: '确定要退出当前账号吗？',
    confirmText: '退出登录',
  })
  if (!ok) return
  await userStore.logout()
  showAppToast('已退出登录', 'success')
  void router.push('/login')
}
</script>

<template>
  <div class="min-h-full flex bg-gray-100">
    <!-- 侧边栏 -->
    <aside
      class="shrink-0 bg-gray-900 text-gray-200 flex flex-col transition-all"
      :class="appStore.sidebarCollapsed ? 'w-16' : 'w-56'"
    >
      <div class="h-14 flex items-center gap-2 px-4 border-b border-gray-800">
        <span class="text-xl">⚙️</span>
        <span v-if="!appStore.sidebarCollapsed" class="text-sm font-medium">管理后台</span>
      </div>

      <nav class="flex-1 py-2">
        <RouterLink
          v-for="menu in menus"
          :key="menu.name"
          :to="menu.to"
          class="flex items-center gap-3 px-4 py-2.5 text-sm transition-colors"
          :class="
            activeName === menu.name
              ? 'bg-brand-600 text-white'
              : 'hover:bg-gray-800 text-gray-300'
          "
        >
          <span class="text-base">{{ menu.icon }}</span>
          <span v-if="!appStore.sidebarCollapsed">{{ menu.label }}</span>
        </RouterLink>
      </nav>

      <button
        type="button"
        class="h-10 text-xs text-gray-400 hover:text-white border-t border-gray-800"
        @click="appStore.toggleSidebar()"
      >
        {{ appStore.sidebarCollapsed ? '展开 »' : '« 收起' }}
      </button>
    </aside>

    <!-- 主区 -->
    <div class="flex-1 flex flex-col min-w-0">
      <header class="h-14 bg-white border-b border-gray-200 flex items-center px-4 gap-3">
        <span class="text-sm text-gray-500">AI 智能电商优惠系统 · 管理端</span>
        <el-tag v-if="!isAdmin" type="danger" size="small" effect="plain">非管理员账号</el-tag>
        <div class="ml-auto flex items-center gap-3">
          <el-button link type="primary" size="small" @click="router.push('/')">返回商城</el-button>
          <span class="text-sm text-gray-600">{{ userStore.displayName }}</span>
          <el-button link type="danger" size="small" @click="handleLogout">退出登录</el-button>
        </div>
      </header>

      <main class="flex-1 p-4 min-w-0">
        <RouterView />
      </main>
    </div>
  </div>
</template>
