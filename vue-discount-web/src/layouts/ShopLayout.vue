<script setup lang="ts">
/**
 * 门户布局（只服务 AI 推荐问答）。
 *
 * <p>系统定位是「AI 推荐意见 + 后台管理」：用户端只有一个 AI 问答页面，
 * 没有商品列表、购物车、订单、券包。因此这里不再有购物车角标、
 * 也不再挂"领券中心/我的券包/我的订单"等入口——那些能力在系统里并不存在。
 *
 * <p>导航只有两项：AI 推荐、后台管理（仅 ADMIN 可见）。
 */
import { onMounted } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { useUserStore } from '@/stores/user'
import { useChatStore } from '@/stores/chat'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const chatStore = useChatStore()

onMounted(() => {
  if (userStore.isLoggedIn) {
    // 刷新后同步用户信息（失败由拦截器统一提示）
    void userStore.loadProfile().catch(() => undefined)
  }
})

async function handleLogout(): Promise<void> {
  const ok = await openConfirmDialog({
    title: '退出登录',
    message: '确定要退出当前账号吗？',
    confirmText: '退出登录',
  })
  if (!ok) return
  await userStore.logout()
  chatStore.reset()
  showAppToast('已退出登录', 'success')
  void router.push('/login')
}
</script>

<template>
  <div class="min-h-full flex flex-col">
    <!-- 顶部导航 -->
    <header class="sticky top-0 z-30 bg-white border-b border-gray-200 shadow-sm">
      <div class="max-w-7xl mx-auto px-4">
        <div class="h-16 flex items-center justify-between gap-4">
          <RouterLink to="/chat" class="flex items-center gap-2 shrink-0">
            <span class="text-2xl">🤖</span>
            <span class="text-lg font-semibold text-gray-800 hidden sm:inline">
              AI 购买推荐助手
            </span>
          </RouterLink>

          <nav class="hidden md:flex items-center gap-1">
            <RouterLink
              to="/chat"
              class="px-3 py-2 rounded-md text-sm transition-colors"
              :class="
                route.name === 'chat'
                  ? 'bg-brand-50 text-brand-700 font-medium'
                  : 'text-gray-600 hover:bg-gray-100'
              "
            >
              AI 推荐
            </RouterLink>
            <RouterLink
              v-if="userStore.isAdmin"
              to="/admin"
              class="px-3 py-2 rounded-md text-sm transition-colors"
              :class="
                String(route.path).startsWith('/admin')
                  ? 'bg-brand-50 text-brand-700 font-medium'
                  : 'text-gray-600 hover:bg-gray-100'
              "
            >
              后台管理
            </RouterLink>
          </nav>

          <div class="flex items-center gap-2">
            <template v-if="userStore.isLoggedIn">
              <el-dropdown trigger="click">
                <span class="flex items-center gap-2 px-2 py-1.5 rounded-md hover:bg-gray-100 cursor-pointer">
                  <el-avatar :size="28" :src="userStore.userInfo?.avatarUrl || undefined">
                    {{ (userStore.userInfo?.nickname || userStore.userInfo?.username || 'U').slice(0, 1) }}
                  </el-avatar>
                  <span class="text-sm text-gray-700 hidden sm:inline max-w-[100px] truncate">
                    {{ userStore.displayName }}
                  </span>
                </span>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item v-if="userStore.isAdmin" @click="router.push('/admin')">
                      管理后台
                    </el-dropdown-item>
                    <el-dropdown-item :divided="userStore.isAdmin" @click="handleLogout">
                      退出登录
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </template>
            <template v-else>
              <el-button type="primary" size="small" @click="router.push('/login')">登录</el-button>
            </template>
          </div>
        </div>
      </div>
    </header>

    <!-- 内容区 -->
    <main class="flex-1 max-w-7xl w-full mx-auto px-4 py-6">
      <RouterView />
    </main>

    <!-- 页脚 -->
    <footer class="border-t border-gray-200 bg-white">
      <div class="max-w-7xl mx-auto px-4 py-6 text-xs text-gray-500 space-y-1">
        <p>AI 智能电商推荐系统 · 提供购买与领券建议；不发放优惠券、不代下单</p>
        <p>AI 建议仅供参考；价格与活动以商户页面为准，领券与下单请在对应平台完成。</p>
      </div>
    </footer>
  </div>
</template>
