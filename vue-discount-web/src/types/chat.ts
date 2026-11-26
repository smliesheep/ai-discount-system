/**
 * AI 对话域类型。
 *
 * SSE 协议（后端 SseEventPublisher）共 6 种事件，这里为每种事件定义独立的 payload 类型，
 * 前端解析时必须逐一处理：session / tool_call / tool_result / message / done / error。
 */

/** 会话（/api/ai/chat/sessions） */
export interface ChatSession {
  id: number
  sessionKey: string
  conversationId: string
  title: string
  messageCount: number
  lastActiveAt: string | null
  status?: number
}

/** 留痕消息（/api/ai/chat/sessions/{id}/messages） */
export interface ChatMessageRecord {
  id: number
  sessionId: number
  conversationId: string
  /** user / assistant / system / tool */
  role: string
  content: string
  toolName: string | null
  toolInput: string | null
  toolOutput: string | null
  msgIndex: number | null
  promptTokens?: number | null
  completionTokens?: number | null
  latencyMs: number | null
  createTime: string
}

export interface ChatUsage {
  promptTokens: number | null
  completionTokens: number | null
  totalTokens: number | null
}

/** 非流式 /api/ai/chat 的响应 */
export interface ChatResponse {
  conversationId: string
  sessionId: number
  content: string
  toolCalls: ToolCallView[]
  usage: ChatUsage | null
  latencyMs: number
}

export interface ToolCallView {
  name: string
  callId: string
  round: number
  args: string
  result: string
  success: boolean
  costMs: number | null
  error: string | null
}

// ---------------------------------------------------------------------------
// SSE 事件 payload —— 与后端 SseEventPublisher 一一对应
// ---------------------------------------------------------------------------

/** event: session */
export interface SseSessionPayload {
  conversationId: string
  sessionId: number
  msgIndex: number
}

/** event: tool_call */
export interface SseToolCallPayload {
  name: string
  callId: string
  round: number
  /** JSON 字符串 */
  args: string
}

/** event: tool_result */
export interface SseToolResultPayload {
  name: string
  callId: string
  success: boolean
  /** JSON 字符串 */
  result: string
  costMs: number | null
  error?: string
}

/** event: message */
export interface SseMessagePayload {
  delta: string
}

/** event: done */
export interface SseDonePayload {
  finish: boolean
  usage: ChatUsage
  latencyMs: number
}

/** event: error */
export interface SseErrorPayload {
  code: string
  message: string
}

/** SSE 事件名常量 */
export const SSE_EVENT = {
  SESSION: 'session',
  TOOL_CALL: 'tool_call',
  TOOL_RESULT: 'tool_result',
  MESSAGE: 'message',
  DONE: 'done',
  ERROR: 'error',
} as const

export type SseEventName = (typeof SSE_EVENT)[keyof typeof SSE_EVENT]

/** 流式对话请求体 */
export interface ChatStreamPayload {
  sessionKey: string
  question: string
}

/** 结构化意图（/api/ai/chat/intent） */
export interface ShoppingIntent {
  intent?: string
  category?: string
  brand?: string
  origin?: string
  budgetMin?: number
  budgetMax?: number
  keywords?: string[]
  needCoupon?: boolean
  raw?: string
  [key: string]: unknown
}

// ---------------------------------------------------------------------------
// 前端本地消息模型（渲染用）
// ---------------------------------------------------------------------------

export type LocalMessageRole = 'user' | 'assistant' | 'tool' | 'system'

/** 工具卡片状态 */
export type ToolCardStatus = 'running' | 'success' | 'failed'

/** 前端工具卡片（tool_call 立即创建，tool_result 回填） */
export interface ToolCard {
  callId: string
  name: string
  round: number
  /** 原始 JSON 字符串参数 */
  args: string
  /** 格式化后的参数文本 */
  argsText: string
  resultText: string
  status: ToolCardStatus
  success: boolean | null
  costMs: number | null
  error: string | null
  /** 创建时间戳，用于排序 */
  startedAt: number
}

/** 前端渲染消息 */
export interface LocalMessage {
  /** 本地唯一 id */
  id: string
  role: LocalMessageRole
  content: string
  /** 助手消息本轮的工具卡片 */
  tools: ToolCard[]
  /** 是否正在流式输出 */
  streaming: boolean
  /** 服务端消息 id（历史消息才有） */
  serverId?: number
  usage?: ChatUsage | null
  latencyMs?: number | null
  createTime?: string
  /** 出错提示（本地展示，不入库） */
  errorText?: string
}
