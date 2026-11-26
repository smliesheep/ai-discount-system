/**
 * 统一响应与分页结构。
 *
 * 后端 `Result` 的成功码是<b>字符串</b> `"A0000"`（不是数字 0），
 * 因此所有判断必须按字符串比较，类型上直接约束为字面量联合。
 */
export const SUCCESS_CODE = 'A0000'

/** 业务错误码（前端只需识别这几类，其余按 message 兜底展示） */
export const ErrorCode = {
  /** 未登录 / 令牌失效 */
  UNAUTHORIZED: 'A0201',
  /** 无权限 */
  FORBIDDEN: 'A0301',
  /** 资源不存在 */
  NOT_FOUND: 'A0404',
  /** 重复提交（幂等拦截） */
  DUPLICATE: 'A0409',
  /** 触发限流 */
  RATE_LIMITED: 'A0429',
  /** AI 不可用 */
  AI_UNAVAILABLE: 'A0501',
  /** 系统异常 */
  SYSTEM_ERROR: 'A0600',
} as const

export type ErrorCodeValue = (typeof ErrorCode)[keyof typeof ErrorCode]

/** 后端统一响应包装 */
export interface ApiResult<T> {
  code: string
  message: string
  data: T
}

/** 后端分页结构 `PageResult` */
export interface PageResult<T> {
  total: number
  pages: number
  pageNum: number
  pageSize: number
  list: T[]
}

/** 分页查询通用入参 */
export interface PageQuery {
  pageNum?: number
  pageSize?: number
}

/** 空分页对象，供初始化使用 */
export function emptyPage<T>(pageNum = 1, pageSize = 10): PageResult<T> {
  return { total: 0, pages: 0, pageNum, pageSize, list: [] }
}
