/** 知识库与 ETL 接口（/api/ai/kb/**） */
import request from './request'
import type { PageQuery, PageResult } from '@/types/api'
import type {
  EtlJob,
  EtlRunResult,
  KbChunk,
  KbDocument,
  KbDocumentCreatePayload,
  KbDocumentUpdatePayload,
  KbHealth,
} from '@/types/kb'

export interface KbDocumentQuery extends PageQuery {
  docType?: string
  keyword?: string
}

export interface EtlJobQuery extends PageQuery {
  status?: string
}

/** 依赖探活（公开接口） */
export function fetchKbHealth(): Promise<KbHealth> {
  return request.get<KbHealth>('/ai/kb/health')
}

/** 触发 ETL：FULL 全量重建 / INCREMENTAL 增量 */
export function runEtl(type: 'FULL' | 'INCREMENTAL'): Promise<EtlRunResult> {
  return request.post<EtlRunResult>('/ai/kb/etl/run', { type })
}

/** ETL 任务分页 */
export function fetchEtlJobs(query: EtlJobQuery = {}): Promise<PageResult<EtlJob>> {
  return request.get<PageResult<EtlJob>>('/ai/kb/etl/jobs', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 10,
      status: query.status || undefined,
    },
  })
}

/** 知识文档分页 */
export function fetchKbDocuments(query: KbDocumentQuery = {}): Promise<PageResult<KbDocument>> {
  return request.get<PageResult<KbDocument>>('/ai/kb/documents', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 10,
      docType: query.docType || undefined,
      keyword: query.keyword || undefined,
    },
  })
}

/** 新建知识文档，返回文档 id */
export function createKbDocument(payload: KbDocumentCreatePayload): Promise<number> {
  return request.post<number>('/ai/kb/documents', payload)
}

/** 修改知识文档（版本 +1，触发重新向量化） */
export function updateKbDocument(id: number, payload: KbDocumentUpdatePayload): Promise<void> {
  return request.put<void>(`/ai/kb/documents/${id}`, payload)
}

/** 删除知识文档（级联删除分块与向量） */
export function deleteKbDocument(id: number): Promise<void> {
  return request.delete<void>(`/ai/kb/documents/${id}`)
}

/** 文档分块列表 */
export function fetchKbChunks(documentId: number): Promise<KbChunk[]> {
  return request.get<KbChunk[]>(`/ai/kb/documents/${documentId}/chunks`)
}
