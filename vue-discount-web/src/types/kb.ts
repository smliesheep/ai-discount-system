/** 知识库、ETL 与可观测性类型（对应 /api/ai/kb/**、/api/admin/**） */

/** 知识文档 */
export interface KbDocument {
  id: number
  docKey: string | null
  title: string
  /** PROMOTION / COUPON / PRODUCT / POLICY / MANUAL */
  docType: string
  /** MYSQL_ETL / MANUAL */
  sourceType: string | null
  sourceTable: string | null
  sourceId: number | null
  content: string
  version: number | null
  contentHash: string | null
  chunkCount: number | null
  /** PENDING / SUCCESS / FAILED */
  embedStatus: string | null
  effectiveFrom: string | null
  effectiveTo: string | null
  createTime?: string
  updateTime?: string
}

export const DOC_TYPE_OPTIONS = [
  { label: '优惠规则', value: 'PROMOTION' },
  { label: '优惠券', value: 'COUPON' },
  { label: '商品', value: 'PRODUCT' },
  { label: '政策说明', value: 'POLICY' },
  { label: '人工录入', value: 'MANUAL' },
]

export const DOC_TYPE_LABEL: Record<string, string> = DOC_TYPE_OPTIONS.reduce<Record<string, string>>(
  (acc, cur) => {
    acc[cur.value] = cur.label
    return acc
  },
  {},
)

export const EMBED_STATUS_LABEL: Record<string, string> = {
  PENDING: '待向量化',
  SUCCESS: '已向量化',
  FAILED: '向量化失败',
}

/** 知识分块 */
export interface KbChunk {
  id: number
  documentId: number
  chunkIndex: number | null
  content: string
  tokenCount: number | null
  vectorId: string | null
  metadata: string | null
  createTime: string | null
}

export interface KbDocumentCreatePayload {
  title: string
  docType: string
  content: string
  effectiveTo?: string | null
}

export interface KbDocumentUpdatePayload {
  title: string
  content: string
}

/** ETL 任务 */
export interface EtlJob {
  id: number
  /** FULL / INCREMENTAL / MANUAL_UPLOAD */
  jobType: string
  triggerBy: number | null
  /** RUNNING / SUCCESS / FAILED */
  status: string
  watermarkFrom: string | null
  watermarkTo: string | null
  docTotal: number | null
  docInserted: number | null
  docUpdated: number | null
  chunkTotal: number | null
  errorMsg: string | null
  startTime: string | null
  endTime: string | null
  durationMs: number | null
}

export const ETL_STATUS_TAG: Record<string, 'info' | 'success' | 'danger' | 'warning'> = {
  RUNNING: 'warning',
  SUCCESS: 'success',
  FAILED: 'danger',
}

export const ETL_STATUS_LABEL: Record<string, string> = {
  RUNNING: '执行中',
  SUCCESS: '成功',
  FAILED: '失败',
}

/** ETL 触发返回（KbEtlService 的返回结构，字段允许缺失） */
export interface EtlRunResult {
  jobId?: number
  jobType?: string
  docTotal?: number
  docInserted?: number
  docUpdated?: number
  chunkTotal?: number
  vectorized?: number
  note?: string
  [key: string]: unknown
}

/** 工具调用日志 */
export interface ToolInvocationLog {
  id: number
  sessionId: number | null
  conversationId: string | null
  userId: number | null
  toolName: string
  /** 脱敏后入参 JSON */
  argsJson: string | null
  /** 出参摘要（截断） */
  resultDigest: string | null
  /** 1 成功 0 失败 */
  success: number
  errorMsg: string | null
  durationMs: number | null
  roundIndex: number | null
  createTime: string
}

/** token 用量聚合行 */
export interface TokenUsageRow {
  date: string
  model: string
  scene: string
  totalTokens: number
  promptTokens: number
  completionTokens: number
  cost: number
  calls: number
}

/** 依赖探活报告 */
export interface KbHealth {
  mysql: string
  pgvector: string
  redis: string
  cacheBackend: string
  vectorCount: string | number
  dimension: string | number
  embeddingProvider: string
  chatProvider: string
  ragEnabled: boolean
  overall: string
  [key: string]: unknown
}
