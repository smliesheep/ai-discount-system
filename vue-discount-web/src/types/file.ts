/** 文件下载中心类型（对应 /api/file/**） */

export interface FileRecord {
  id: number
  userId: number
  sessionId: number | null
  /** PDF / IMAGE / ARCHIVE / OTHER */
  fileType: string
  /** GENERATED（PDF 生成）/ DOWNLOADED（资源下载） */
  source: string
  originalName: string
  storagePath: string
  /** 带签名的受控下载 URL */
  accessUrl: string
  fileSize: number | null
  contentHash: string | null
  expireAt: string | null
  createTime: string
}

export const FILE_TYPE_LABEL: Record<string, string> = {
  PDF: 'PDF 文档',
  IMAGE: '图片',
  ARCHIVE: '压缩包',
  OTHER: '其它',
}
