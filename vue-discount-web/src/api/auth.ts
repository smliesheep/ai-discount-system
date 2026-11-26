/** 认证接口（/api/auth/**） */
import request from './request'
import type { LoginPayload, LoginResult, RegisterPayload } from '@/types/user'

/** 登录：返回 token + 用户信息 */
export function login(payload: LoginPayload): Promise<LoginResult> {
  return request.post<LoginResult>('/auth/login', payload)
}

/** 注册：返回新用户 id */
export function register(payload: RegisterPayload): Promise<number> {
  return request.post<number>('/auth/register', payload)
}

/** 刷新令牌（旧令牌作废） */
export function refreshToken(token: string): Promise<LoginResult> {
  return request.post<LoginResult>('/auth/refresh', { token })
}

/** 登出：服务端清会话与令牌 */
export function logout(): Promise<void> {
  return request.post<void>('/auth/logout')
}
