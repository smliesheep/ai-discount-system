/** 优惠域类型（对应 /api/promotion/**、/api/coupon/**） */

/** 优惠规则类型 */
export type PromotionType = 'FULL_REDUCE' | 'DISCOUNT' | 'CASH' | 'NEW_USER'

export const PROMOTION_TYPE_LABEL: Record<string, string> = {
  FULL_REDUCE: '满减',
  DISCOUNT: '折扣',
  CASH: '立减',
  NEW_USER: '新客专享',
}

export interface PromotionRule {
  id: number
  name: string
  /** FULL_REDUCE / DISCOUNT / CASH / NEW_USER */
  type: string
  threshold: number | null
  /** 满减/立减为减免额；折扣为折扣率（如 0.80） */
  discountValue: number | null
  /** 1 可叠加 0 不可叠加 */
  stackable: number | null
  priority: number | null
  scopeJson: string | null
  effectiveFrom: string | null
  effectiveTo: string | null
  /** 1 启用 0 停用 */
  status: number | null
  createTime?: string
}

/** 新建/修改优惠规则入参 */
export interface PromotionRulePayload {
  name: string
  type: PromotionType
  threshold: number | null
  discountValue: number | null
  stackable: number
  priority: number
  scopeJson?: string
  status: number
}

/** 券模板 */
export interface CouponTemplate {
  id: number
  promotionId: number | null
  title: string
  /** 发放总量，0 表示不限 */
  totalCount: number | null
  issuedCount: number | null
  perUserLimit: number | null
  /** 领取后有效天数 */
  validDays: number | null
  effectiveFrom: string | null
  effectiveTo: string | null
  status: number | null
}

/** 用户券状态：0 未使用 / 1 已使用 / 2 已过期 */
export const COUPON_STATUS_LABEL: Record<number, string> = {
  0: '未使用',
  1: '已使用',
  2: '已过期',
}

export interface UserCoupon {
  id: number
  userId: number
  templateId: number
  bizNo: string
  /** 0 未使用 1 已用 2 过期 */
  status: number
  receivedAt: string | null
  usedAt: string | null
  expireAt: string | null
  orderId: number | null
}

/** POST /api/coupon/calc 入参 */
export interface CalcItem {
  name: string
  amount: number
}

export interface CalcPayload {
  items: CalcItem[]
  ruleIds?: number[]
}

/** 优惠计算结果 */
export interface PromotionCalcResult {
  originalAmount: number
  /** 最优方案名称：叠加组合 / 某张券名 / "无可用优惠" */
  bestPlan: string
  stacked: boolean
  finalAmount: number
  discountAmount: number
  /** 计算过程（人类可读，逐步） */
  steps: string[]
  /** 参与计算的券名 */
  appliedCoupons: string[]
  /** 未达门槛等原因被跳过的券 */
  skipped: string[]
}
