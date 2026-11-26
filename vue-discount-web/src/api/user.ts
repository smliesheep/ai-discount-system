/** 用户中心接口（/api/user/**） */
import request from './request'
import type { ProfileUpdatePayload, UserInfo } from '@/types/user'

/** 个人信息（手机号、邮箱已脱敏） */
export function fetchProfile(): Promise<UserInfo> {
  return request.get<UserInfo>('/user/profile')
}

/** 修改昵称 / 邮箱 / 头像 */
export function updateProfile(payload: ProfileUpdatePayload): Promise<void> {
  return request.put<void>('/user/profile', payload)
}
