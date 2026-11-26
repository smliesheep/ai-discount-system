/** 文件接口（/api/file/**） */
import request from './request'
import type { PageQuery, PageResult } from '@/types/api'
import type { FileRecord } from '@/types/file'

export interface FileQuery extends PageQuery {
  fileType?: string
}

/** 我的文件分页 */
export function fetchMyFiles(query: FileQuery = {}): Promise<PageResult<FileRecord>> {
  return request.get<PageResult<FileRecord>>('/file/mine', {
    params: {
      pageNum: query.pageNum ?? 1,
      pageSize: query.pageSize ?? 10,
      fileType: query.fileType || undefined,
    },
  })
}

/** 删除文件记录 */
export function deleteFile(fileId: number): Promise<void> {
  return request.delete<void>(`/file/${fileId}`)
}

/**
 * 拼接带签名的下载地址。
 *
 * <p>后端 {@code accessUrl} 已含 sign 与 expires；若记录里没有该字段，
 * 则用 {@code /api/file/{id}?sign=&expires=} 生成占位由调用方提示“链接已失效”。
 * 下载走浏览器直接打开（不经过 axios），因此不需要 Authorization 头。
 */
export function buildDownloadUrl(file: FileRecord): string {
  if (file.accessUrl) {
    return file.accessUrl.startsWith('/api') ? file.accessUrl : `/api${normalize(file.accessUrl)}`
  }
  return ''
}

function normalize(url: string): string {
  return url.startsWith('/') ? url : `/${url}`
}
