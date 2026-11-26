/** 优惠域接口（/api/promotion/**、/api/coupon/**） */
import request from './request'
import type { PageResult, PageQuery } from '@/types/api'
import type {
  CalcPayload,
  CouponTemplate,
  PromotionCalcResult,
  PromotionRule,
  UserCoupon,
} from '@/types/coupon'

/** 优惠规则分页（公开只读） */
export function fetchPromotionRules(query: PageQuery = {}): Promise<PageResult<PromotionRule>> {
  return request.get<PageResult<PromotionRule>>('/promotion/rules', {
    params: { pageNum: query.pageNum ?? 1, pageSize: query.pageSize ?? 10 },
  })
}

/** 券模板分页（公开只读） */
export function fetchCouponTemplates(query: PageQuery = {}): Promise<PageResult<CouponTemplate>> {
  return request.get<PageResult<CouponTemplate>>('/coupon/templates', {
    params: { pageNum: query.pageNum ?? 1, pageSize: query.pageSize ?? 12 },
  })
}

/** 领券（幂等：后端 5 秒窗口 + 唯一索引，重复点击不会重复发放） */
export function receiveCoupon(templateId: number): Promise<UserCoupon> {
  return request.post<UserCoupon>('/coupon/receive', { templateId })
}

/** 我的券包；status 为空返回全部（0 未使用 / 1 已使用 / 2 已过期） */
export function fetchMyCoupons(status?: number): Promise<UserCoupon[]> {
  return request.get<UserCoupon[]>('/coupon/mine', {
    params: { status: status ?? undefined },
  })
}

/** 最优优惠试算（页面与 AI 工具共用同一套算法） */
export function calcPromotion(payload: CalcPayload): Promise<PromotionCalcResult> {
  return request.post<PromotionCalcResult>('/coupon/calc', {
    items: payload.items,
    ruleIds: payload.ruleIds ?? [],
  })
}
