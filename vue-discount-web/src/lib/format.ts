/** 格式化工具：金额、时间、文件大小、文本截断 */

/** 金额格式化：数字 → ￥12.30；空值显示占位符 */
export function formatMoney(value: number | string | null | undefined, placeholder = '--'): string {
  if (value === null || value === undefined || value === '') return placeholder
  const num = typeof value === 'number' ? value : Number(value)
  if (Number.isNaN(num)) return placeholder
  return `￥${num.toFixed(2)}`
}

/** 纯数值金额（不带 ￥），用于输入框回填 */
export function toAmount(value: number | string | null | undefined): number {
  if (value === null || value === undefined || value === '') return 0
  const num = typeof value === 'number' ? value : Number(value)
  return Number.isNaN(num) ? 0 : num
}

/** 时间格式化：支持 ISO 字符串、'yyyy-MM-dd HH:mm:ss' 与时间戳 */
export function formatDateTime(value: string | number | null | undefined, placeholder = '--'): string {
  if (value === null || value === undefined || value === '') return placeholder
  const date = parseDate(value)
  if (!date) return placeholder
  const pad = (n: number) => String(n).padStart(2, '0')
  return (
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ` +
    `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
  )
}

/** 仅日期 */
export function formatDate(value: string | number | null | undefined, placeholder = '--'): string {
  const text = formatDateTime(value, placeholder)
  return text === placeholder ? text : text.slice(0, 10)
}

/** 相对时间：刚刚 / 5 分钟前 / 3 天前 / 完整时间 */
export function formatRelativeTime(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === '') return '--'
  const date = parseDate(value)
  if (!date) return '--'
  const diff = Date.now() - date.getTime()
  if (diff < 0) return formatDateTime(value)
  const minute = 60 * 1000
  const hour = 60 * minute
  const day = 24 * hour
  if (diff < minute) return '刚刚'
  if (diff < hour) return `${Math.floor(diff / minute)} 分钟前`
  if (diff < day) return `${Math.floor(diff / hour)} 小时前`
  if (diff < 30 * day) return `${Math.floor(diff / day)} 天前`
  return formatDateTime(value)
}

/**
 * 兼容解析：
 * - 纯数字字符串按时间戳处理；
 * - 时间戳小于 1e12 视为秒；
 * - 'yyyy-MM-dd HH:mm:ss' 在部分浏览器（Safari）解析为 Invalid Date，先替换为 'T'。
 */
function parseDate(value: string | number): Date | null {
  if (typeof value === 'number') {
    const ms = value < 1e12 ? value * 1000 : value
    const d = new Date(ms)
    return Number.isNaN(d.getTime()) ? null : d
  }
  const text = value.trim()
  if (/^\d+$/.test(text)) {
    const num = Number(text)
    return parseDate(num < 1e12 ? num * 1000 : num)
  }
  const normalized = text.includes('T') ? text : text.replace(' ', 'T')
  const d = new Date(normalized)
  return Number.isNaN(d.getTime()) ? null : d
}

/** 文件大小 */
export function formatFileSize(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined) return '--'
  if (bytes < 1024) return `${bytes} B`
  const kb = bytes / 1024
  if (kb < 1024) return `${kb.toFixed(1)} KB`
  const mb = kb / 1024
  if (mb < 1024) return `${mb.toFixed(2)} MB`
  return `${(mb / 1024).toFixed(2)} GB`
}

/** 文本截断（用于工具结果摘要） */
export function truncate(text: string | null | undefined, max = 200): string {
  if (!text) return ''
  const flat = text.replace(/\s+/g, ' ').trim()
  return flat.length > max ? `${flat.slice(0, max)}…` : flat
}

/** 美化 JSON 字符串；非 JSON 时原样返回 */
export function prettyJson(raw: string | null | undefined, indent = 2): string {
  if (!raw) return ''
  try {
    return JSON.stringify(JSON.parse(raw), null, indent)
  } catch {
    return raw
  }
}

/** 从 JSON 字符串里抽取“结果摘要 + 条数”，用于工具卡片折叠区标题 */
export function summarizeJson(raw: string | null | undefined, max = 160): string {
  if (!raw) return '无返回内容'
  try {
    const parsed: unknown = JSON.parse(raw)
    if (Array.isArray(parsed)) {
      return `返回 ${parsed.length} 条记录：${truncate(JSON.stringify(parsed), max)}`
    }
    if (parsed && typeof parsed === 'object') {
      const rec = parsed as Record<string, unknown>
      const keys = Object.keys(rec)
      const line = keys.slice(0, 6).map((k) => `${k}=${shortValue(rec[k])}`).join('，')
      return truncate(line || JSON.stringify(parsed), max)
    }
    return truncate(String(parsed), max)
  } catch {
    return truncate(raw, max)
  }
}

function shortValue(value: unknown): string {
  if (value === null || value === undefined) return '-'
  if (Array.isArray(value)) return `[${value.length}项]`
  if (typeof value === 'object') return '{…}'
  return String(value)
}

/** 生成前端本地会话 key（后端 conversationId = userId:sessionKey） */
export function newSessionKey(): string {
  const rnd = Math.random().toString(36).slice(2, 10)
  return `s${Date.now().toString(36)}${rnd}`
}

/** 生成前端临时消息 id */
export function localId(prefix = 'm'): string {
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 8)}`
}
