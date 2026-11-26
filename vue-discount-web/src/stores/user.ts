/**
 * 用户会话状态：token 持久化、登录/注册/登出、用户信息。
 *
 * <p>token 同时写入 Pinia 与 localStorage：
 * Pinia 负责组件响应式读取，localStorage 负责刷新页面后恢复登录态，
 * 并供 {@code src/api/request.ts} 的请求拦截器与 {@code src/lib/sse.ts} 读取。
 */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as authApi from '@/api/auth'
import * as userApi from '@/api/user'
import { clearAuth, readToken, USER_KEY, writeToken } from '@/api/request'
import type { LoginPayload, RegisterPayload, UserInfo } from '@/types/user'

function readCachedUser(): UserInfo | null {
  try {
    const raw = localStorage.getItem(USER_KEY)
    if (!raw) return null
    return JSON.parse(raw) as UserInfo
  } catch {
    return null
  }
}

function cacheUser(user: UserInfo | null): void {
  try {
    if (user) {
      localStorage.setItem(USER_KEY, JSON.stringify(user))
    } else {
      localStorage.removeItem(USER_KEY)
    }
  } catch {
    // localStorage 不可用时仅内存态生效
  }
}

export const useUserStore = defineStore('user', () => {
  const token = ref<string>(readToken() ?? '')
  const userInfo = ref<UserInfo | null>(readCachedUser())
  const loading = ref(false)

  const isLoggedIn = computed(() => token.value.length > 0)
  const isAdmin = computed(() => userInfo.value?.roleCode === 'ADMIN')
  const displayName = computed(() => userInfo.value?.nickname || userInfo.value?.username || '未登录')

  function applyLogin(nextToken: string, info: UserInfo | null): void {
    token.value = nextToken
    writeToken(nextToken)
    if (info) {
      userInfo.value = info
      cacheUser(info)
    }
  }

  /** 登录并写入 token 与用户信息 */
  async function login(payload: LoginPayload): Promise<UserInfo> {
    loading.value = true
    try {
      const result = await authApi.login(payload)
      applyLogin(result.token, result.userInfo ?? null)
      return result.userInfo
    } finally {
      loading.value = false
    }
  }

  /** 注册后自动回填用户名，由页面决定是否立即登录 */
  async function register(payload: RegisterPayload): Promise<number> {
    loading.value = true
    try {
      return await authApi.register(payload)
    } finally {
      loading.value = false
    }
  }

  /** 拉取最新用户信息（刷新页面后校验 token 是否仍有效） */
  async function loadProfile(): Promise<UserInfo | null> {
    if (!token.value) return null
    const info = await userApi.fetchProfile()
    userInfo.value = info
    cacheUser(info)
    return info
  }

  /** 更新个人资料 */
  async function updateProfile(payload: {
    nickname?: string
    email?: string
    avatarUrl?: string
  }): Promise<void> {
    await userApi.updateProfile(payload)
    await loadProfile()
  }

  /** 登出：先通知后端清会话，再清本地状态（后端失败不影响本地登出） */
  async function logout(): Promise<void> {
    try {
      if (token.value) {
        await authApi.logout()
      }
    } catch {
      // 网络异常也要清本地登录态
    } finally {
      token.value = ''
      userInfo.value = null
      clearAuth()
    }
  }

  /** 本地清空（401 重定向时使用，不请求后端） */
  function resetLocal(): void {
    token.value = ''
    userInfo.value = null
    clearAuth()
  }

  return {
    token,
    userInfo,
    loading,
    isLoggedIn,
    isAdmin,
    displayName,
    login,
    register,
    loadProfile,
    updateProfile,
    logout,
    resetLocal,
  }
})
