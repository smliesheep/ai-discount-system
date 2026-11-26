/**
 * AI 对话接口（/api/ai/chat/**）。
 *
 * <p>流式对话不在此文件走 axios——见 {@code src/lib/sse.ts}（fetch + ReadableStream）。
 * 这里只放普通 HTTP 接口：非流式对话、意图识别、会话管理。
 */
import request from './request'
import type { PageQuery, PageResult } from '@/types/api'
import type { ChatMessageRecord, ChatResponse, ChatSession, ShoppingIntent } from '@/types/chat'

export interface SessionQuery extends PageQuery {
  pageNum?: number
  pageSize?: number
}

/** 非流式对话（脚本/兜底入口） */
export function chatOnce(payload: { sessionKey: string; question: string }): Promise<ChatResponse> {
  return request.post<ChatResponse>('/ai/chat', payload)
}

/** 结构化意图识别（用于输入框提示与调试） */
export function detectIntent(question: string): Promise<ShoppingIntent> {
  return request.post<ShoppingIntent>('/ai/chat/intent', { question })
}

/** 我的会话分页（按最近活跃倒序） */
export function fetchChatSessions(query: SessionQuery = {}): Promise<PageResult<ChatSession>> {
  return request.get<PageResult<ChatSession>>('/ai/chat/sessions', {
    params: { pageNum: query.pageNum ?? 1, pageSize: query.pageSize ?? 50 },
  })
}

/** 会话消息（含工具调用过程） */
export function fetchSessionMessages(sessionId: number): Promise<ChatMessageRecord[]> {
  return request.get<ChatMessageRecord[]>(`/ai/chat/sessions/${sessionId}/messages`)
}

/** 删除会话（同时清理模型记忆） */
export function deleteChatSession(sessionId: number): Promise<void> {
  return request.delete<void>(`/ai/chat/sessions/${sessionId}`)
}
