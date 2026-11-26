/** 认证与用户中心类型（对应 /api/auth/**、/api/user/**） */

export interface UserInfo {
  id: number
  username: string
  nickname: string
  /** 已脱敏：138****8888 */
  phone: string
  /** 已脱敏：ab***@example.com */
  email: string
  avatarUrl: string
  /** USER / ADMIN */
  roleCode: string
  /** 注册时间（epoch 毫秒） */
  createTime: number
}

export interface LoginResult {
  token: string
  /** 令牌请求头名，后端默认 satoken；前端统一按 Bearer 注入 */
  tokenName: string
  /** epoch 秒，-1 表示永不过期 */
  expireAt: number
  userInfo: UserInfo
}

export interface LoginPayload {
  username: string
  password: string
}

export interface RegisterPayload {
  username: string
  password: string
  nickname?: string
  phone?: string
}

export interface ProfileUpdatePayload {
  nickname?: string
  email?: string
  avatarUrl?: string
}
