/** 管理端接口（/api/admin/**）：商品维护、优惠规则、可观测性 */
import request from './request'
import type { PageQuery, PageResult } from '@/types/api'
import type { Product, ProductBrief, ProductSavePayload } from '@/types/product'
import type { PromotionRule, PromotionRulePayload } from '@/types/coupon'
import type { TokenUsageRow, ToolInvocationLog } from '@/types/kb'

// ---------------------------------------------------------------------------
// 商品维护（权限 product:write）
// ---------------------------------------------------------------------------

/** 新建商品，返回商品 id */
export function createProduct(payload: ProductSavePayload): Promise<number> {
  return request.post<number>('/admin/product', payload)
}

/** 修改商品 */
export function updateProduct(id: number, payload: ProductSavePayload): Promise<void> {
  return request.put<void>(`/admin/product/${id}`, payload)
}

/** 删除商品（逻辑删除） */
export function deleteProduct(id: number): Promise<void> {
  return request.delete<void>(`/admin/product/${id}`)
}

/**
 * 管理端商品列表：复用公开分页接口（后端未单独提供管理端列表），
 * 返回的是 ProductBrief（字段精简）；编辑表单需要完整字段时再单独取详情。
 */
export async function fetchAdminProducts(
  query: ProductQueryLike = {},
): Promise<PageResult<ProductBrief>> {
  return request.get<PageResult<ProductBrief>>('/product/list', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 10,
      keyword: query.keyword || undefined,
      categoryId: query.categoryId ?? undefined,
    },
  })
}

export interface ProductQueryLike extends PageQuery {
  keyword?: string
  categoryId?: number | null
}

/** 商品实体详情：管理端编辑表单需要完整字段（含 description/specJson） */
export function fetchAdminProductDetail(id: number): Promise<Product> {
  return request.get<Product>(`/product/${id}`)
}

// ---------------------------------------------------------------------------
// 优惠规则维护（权限 promotion:write）
// ---------------------------------------------------------------------------

/** 新建优惠规则 */
export function createPromotionRule(payload: PromotionRulePayload): Promise<number> {
  return request.post<number>('/admin/promotion', payload)
}

/** 修改优惠规则 */
export function updatePromotionRule(id: number, payload: PromotionRulePayload): Promise<void> {
  return request.put<void>(`/admin/promotion/${id}`, payload)
}

export type { PromotionRule }

// ---------------------------------------------------------------------------
// 可观测性（权限 observe:read）
// ---------------------------------------------------------------------------

export interface ToolLogQuery extends PageQuery {
  /** 1 成功 0 失败 */
  success?: number | null
  toolName?: string
}

/** 工具调用日志分页 */
export function fetchToolLogs(query: ToolLogQuery = {}): Promise<PageResult<ToolInvocationLog>> {
  return request.get<PageResult<ToolInvocationLog>>('/admin/observe/tool-logs', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 20,
      success: query.success ?? undefined,
      toolName: query.toolName || undefined,
    },
  })
}

/** token 用量聚合（按日期 + 模型 + 场景） */
export function fetchTokenUsage(params: {
  from: string
  to: string
  userId?: number | null
}): Promise<TokenUsageRow[]> {
  return request.get<TokenUsageRow[]>('/admin/observe/token-usage', {
    params: { from: params.from, to: params.to, userId: params.userId ?? undefined },
  })
}
