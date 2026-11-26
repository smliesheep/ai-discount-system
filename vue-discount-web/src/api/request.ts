/**
 * axios 实例与拦截器。
 *
 * <p><b>契约要点</b>（与后端 {@code Result} 严格对齐）：
 * <ul>
 *   <li>统一响应体 {@code {"code":"A0000","message":"ok","data":...}}，
 *       成功码是<b>字符串</b> {@code "A0000"}，不是数字 0；</li>
 *   <li>响应拦截器成功时<b>直接返回 {@code data}</b>，调用方拿到的是业务数据而不是 AxiosResponse；</li>
 *   <li>{@code code !== 'A0000'} 时用 {@code ElMessage.error(message)} 提示并 reject；</li>
 *   <li>HTTP 401 或 {@code code === 'A0201'} 时清除本地 token 并跳转登录页。</li>
 * </ul>
 */
import axios, { AxiosError, type AxiosInstance, type AxiosRequestConfig, type AxiosResponse } from 'axios'
import { ElMessage } from 'element-plus'
import type { ApiResult } from '@/types/api'
import { ErrorCode, SUCCESS_CODE } from '@/types/api'
import { describeErrorCode } from '@/lib/dialog'

/** token 在 localStorage 中的键名 */
export const TOKEN_KEY = 'discount_token'
/** 用户信息缓存键名 */
export const USER_KEY = 'discount_user'

/** 后端基础地址：dev 走 Vite proxy 的同源 /api，生产走 Nginx 反代 */
const baseURL = import.meta.env.VITE_API_BASE ?? '/api'

export const http: AxiosInstance = axios.create({
  baseURL,
  timeout: 120000,
  headers: { 'Content-Type': 'application/json' },
})

// ---------------------------------------------------------------------------
// 请求拦截：注入 Authorization: Bearer <token>
// ---------------------------------------------------------------------------

http.interceptors.request.use(
  (config) => {
    const token = readToken()
    if (token) {
      config.headers.set('Authorization', `Bearer ${token}`)
    }
    return config
  },
  (error: AxiosError) => Promise.reject(error),
)

// ---------------------------------------------------------------------------
// 401 处理：单飞刷新令牌，失败则清 token 跳登录
// ---------------------------------------------------------------------------

let redirecting = false
let refreshing: Promise<string | null> | null = null

async function refreshAccessToken(): Promise<string | null> {
  const token = readToken()
  if (!token) return null
  try {
    // 用裸 axios，避免再进拦截器造成递归
    const res = await axios.post<ApiResult<{ token: string }>>(
      `${baseURL}/auth/refresh`,
      { token },
      { headers: { 'Content-Type': 'application/json' }, timeout: 15000 },
    )
    const body = res.data
    if (body && body.code === SUCCESS_CODE && body.data?.token) {
      writeToken(body.data.token)
      return body.data.token
    }
  } catch {
    // 刷新失败按未登录处理
  }
  return null
}

/** 清空本地登录态并跳转登录页（带 redirect 参数便于登录后回跳） */
export function forceLogout(message = '登录状态已失效，请重新登录'): void {
  clearAuth()
  if (redirecting) return
  redirecting = true
  ElMessage.error(message)
  const current = window.location.pathname + window.location.search
  const redirect =
    current.startsWith('/login') || current === '/' ? '' : `?redirect=${encodeURIComponent(current)}`
  window.setTimeout(() => {
    window.location.href = `/login${redirect}`
  }, 300)
}

// ---------------------------------------------------------------------------
// 响应拦截：拆 Result 包装，统一错误提示
// ---------------------------------------------------------------------------

http.interceptors.response.use(
  (response: AxiosResponse<ApiResult<unknown>>) => {
    const body = response.data

    // 文件下载等非 Result 包装的响应（blob / 纯文本）直接放行
    if (!body || typeof body !== 'object' || !('code' in body)) {
      return body as never
    }

    if (body.code !== SUCCESS_CODE) {
      if (body.code === ErrorCode.UNAUTHORIZED) {
        handleUnauthorized()
        return Promise.reject(new ApiError(body.message, body.code, response.status))
      }
      const message = describeErrorCode(body.code, body.message || '请求失败')
      ElMessage.error(message)
      return Promise.reject(new ApiError(message, body.code, response.status))
    }

    // 关键：成功时直接返回 data
    return body.data as never
  },
  async (error: AxiosError<ApiResult<unknown>>) => {
    const status = error.response?.status
    const code = error.response?.data?.code
    const rawMessage = error.response?.data?.message

    if (status === 401 || code === ErrorCode.UNAUTHORIZED) {
      const newToken = await singleFlightRefresh()
      const config = error.config as AxiosRequestConfig & { _retried?: boolean }
      if (newToken && config && !config._retried) {
        config._retried = true
        config.headers = { ...(config.headers ?? {}), Authorization: `Bearer ${newToken}` }
        return http.request(config)
      }
      handleUnauthorized()
      return Promise.reject(new ApiError('登录状态已失效，请重新登录', ErrorCode.UNAUTHORIZED, 401))
    }

    if (!error.response) {
      const message = error.code === 'ECONNABORTED' ? '请求超时，请稍后重试' : '网络异常，请检查后端服务是否已启动'
      ElMessage.error(message)
      return Promise.reject(new ApiError(message, 'NETWORK_ERROR', 0))
    }

    const message = describeErrorCode(code, rawMessage || `请求失败（HTTP ${status}）`)
    ElMessage.error(message)
    return Promise.reject(new ApiError(message, code ?? `HTTP_${status}`, status ?? 0))
  },
)

/** 并发 401 只触发一次刷新 */
function singleFlightRefresh(): Promise<string | null> {
  if (!refreshing) {
    refreshing = refreshAccessToken().finally(() => {
      refreshing = null
    })
  }
  return refreshing
}

let unauthorizedHandledAt = 0
function handleUnauthorized(): void {
  // 同一批并发请求会同时 401，避免弹出多条提示
  const now = Date.now()
  if (now - unauthorizedHandledAt < 1500) {
    clearAuth()
    return
  }
  unauthorizedHandledAt = now
  forceLogout()
}

// ---------------------------------------------------------------------------
// token / 用户缓存读写
// ---------------------------------------------------------------------------

export function readToken(): string | null {
  try {
    return localStorage.getItem(TOKEN_KEY)
  } catch {
    return null
  }
}

export function writeToken(token: string): void {
  try {
    localStorage.setItem(TOKEN_KEY, token)
  } catch {
    // localStorage 不可用（隐私模式）时静默降级，登录态仅存在于内存
  }
}

export function clearAuth(): void {
  try {
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  } catch {
    // 忽略
  }
}

// ---------------------------------------------------------------------------
// 业务错误对象 + 请求方法封装（返回解包后的 data）
// ---------------------------------------------------------------------------

export class ApiError extends Error {
  readonly code: string
  readonly status: number

  constructor(message: string, code: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
  }
}

/** 拦截器已经把 AxiosResponse 拆成 data，这里用泛型把它表达出来 */
interface RequestFn {
  <T>(config: AxiosRequestConfig): Promise<T>
  get<T>(url: string, config?: AxiosRequestConfig): Promise<T>
  post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T>
  put<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T>
  delete<T>(url: string, config?: AxiosRequestConfig): Promise<T>
}

const request = http as unknown as RequestFn

export default request
