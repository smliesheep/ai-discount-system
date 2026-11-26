/** 商品与类目接口（/api/product/**、/api/category/**） */
import request from './request'
import type { PageResult } from '@/types/api'
import type { Product, ProductBrief, ProductCategory, ProductQuery } from '@/types/product'

/** 类目树（两级） */
export function fetchCategoryTree(): Promise<ProductCategory[]> {
  return request.get<ProductCategory[]>('/category/tree')
}

/** 商品分页列表 */
export function fetchProductPage(query: ProductQuery): Promise<PageResult<ProductBrief>> {
  return request.get<PageResult<ProductBrief>>('/product/list', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 12,
      keyword: query.keyword || undefined,
      categoryId: query.categoryId ?? undefined,
      brand: query.brand || undefined,
      minPrice: query.minPrice ?? undefined,
      maxPrice: query.maxPrice ?? undefined,
      origin: query.origin || undefined,
      sort: query.sort || undefined,
    },
  })
}

/** 商品详情 */
export function fetchProductDetail(id: number): Promise<Product> {
  return request.get<Product>(`/product/${id}`)
}

/** 批量取商品详情：首页/购物车需要展示标题与价格 */
export async function fetchProductsByIds(ids: number[]): Promise<Product[]> {
  const results = await Promise.all(
    ids.map((id) =>
      fetchProductDetail(id).catch(() => null),
    ),
  )
  return results.filter((item): item is Product => item !== null)
}
