/** 商品与类目类型（对应 /api/product/**、/api/category/**） */

/** 商品列表项（后端 ProductBrief） */
export interface ProductBrief {
  id: number
  title: string
  brand: string | null
  origin: string | null
  price: number | null
  stock: number | null
  /** 逗号分隔标签 */
  tags: string | null
  categoryId: number | null
}

/** 商品详情（后端 Product 实体） */
export interface Product {
  id: number
  categoryId: number | null
  title: string
  brand: string | null
  origin: string | null
  description: string | null
  imageUrl: string | null
  /** 划线价 / 原价 */
  price: number | null
  stock: number | null
  sales: number | null
  /** 1 上架 0 下架 */
  status: number | null
  tags: string | null
  /** 规格属性 JSON 字符串 */
  specJson: string | null
  createTime?: string
  updateTime?: string
}

/** 类目（两级，children 由后端组装） */
export interface ProductCategory {
  id: number
  parentId: number | null
  name: string
  sortNo: number | null
  children?: ProductCategory[]
}

/** 商品列表筛选条件 */
export interface ProductQuery {
  pageNum?: number
  pageSize?: number
  keyword?: string
  categoryId?: number | null
  brand?: string
  minPrice?: number | null
  maxPrice?: number | null
  origin?: string
  sort?: string
}

/** 新建/修改商品入参（管理端） */
export interface ProductSavePayload {
  title: string
  categoryId: number | null
  brand?: string
  origin?: string
  description?: string
  imageUrl?: string
  price: number | null
  stock: number | null
  status: number
  tags?: string
  specJson?: string
}

/** 规格 JSON 解析结果（容错：非法 JSON 返回空数组） */
export interface SpecEntry {
  name: string
  value: string
}

export function parseSpecJson(specJson: string | null | undefined): SpecEntry[] {
  if (!specJson) return []
  try {
    const parsed: unknown = JSON.parse(specJson)
    if (Array.isArray(parsed)) {
      return parsed
        .map((item) => {
          if (item && typeof item === 'object') {
            const rec = item as Record<string, unknown>
            const name = rec.name ?? rec.key ?? rec.label
            const value = rec.value ?? rec.val
            if (name != null && value != null) {
              return { name: String(name), value: String(value) }
            }
          }
          return null
        })
        .filter((v): v is SpecEntry => v !== null)
    }
    if (parsed && typeof parsed === 'object') {
      return Object.entries(parsed as Record<string, unknown>).map(([name, value]) => ({
        name,
        value: String(value),
      }))
    }
    return []
  } catch {
    return []
  }
}

/** 标签拆分为数组 */
export function splitTags(tags: string | null | undefined): string[] {
  if (!tags) return []
  return tags
    .split(/[,，|]/)
    .map((t) => t.trim())
    .filter((t) => t.length > 0)
}
