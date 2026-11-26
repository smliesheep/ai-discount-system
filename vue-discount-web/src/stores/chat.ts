/**
 * AI 对话状态。
 *
 * <p>职责：
 * <ul>
 *   <li>会话列表的加载、切换、新建、删除；</li>
 *   <li>当前会话消息（历史回放 + 实时拼接）；</li>
 *   <li><b>流式拼接</b>：按 SSE 6 种事件更新消息与工具卡片；</li>
 *   <li><b>工具卡片收集</b>：tool_call 建立 loading 卡片，tool_result 回填结果；</li>
 *   <li>停止生成（AbortController）。</li>
 * </ul>
 */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as chatApi from '@/api/chat'
import { streamChat } from '@/lib/sse'
import { localId, newSessionKey, summarizeJson } from '@/lib/format'
import { showAppToast } from '@/lib/dialog'
import type {
  ChatMessageRecord,
  ChatSession,
  ChatUsage,
  LocalMessage,
  SseToolCallPayload,
  SseToolResultPayload,
  ToolCard,
} from '@/types/chat'

/** 把 JSON 字符串转成可读的参数文本 */
function formatArgs(args: string): string {
  return summarizeJson(args, 400)
}

function nowId(prefix: string): string {
  return localId(prefix)
}

export const useChatStore = defineStore('chat', () => {
  // -------------------------------------------------------------------------
  // 状态
  // -------------------------------------------------------------------------

  /** 会话列表 */
  const sessions = ref<ChatSession[]>([])
  /** 当前会话 id（服务端主键；新会话在收到 session 事件前为 null） */
  const activeSessionId = ref<number | null>(null)
  /** 当前会话 key（前端生成，conversationId = userId:sessionKey） */
  const activeSessionKey = ref<string>(newSessionKey())
  /** 当前会话消息 */
  const messages = ref<LocalMessage[]>([])
  /** 是否正在流式输出 */
  const streaming = ref(false)
  /** 会话列表加载中 */
  const loadingSessions = ref(false)
  /** 历史消息加载中 */
  const loadingMessages = ref(false)
  /** 最近一轮的 token 用量 */
  const lastUsage = ref<ChatUsage | null>(null)
  /** 最近一轮端到端耗时 */
  const lastLatencyMs = ref<number | null>(null)

  let abortController: AbortController | null = null

  // -------------------------------------------------------------------------
  // 计算属性
  // -------------------------------------------------------------------------

  const hasMessages = computed(() => messages.value.length > 0)

  /** 所有助手消息中收集到的工具卡片（用于“本轮工具调用”侧栏统计） */
  const allToolCards = computed<ToolCard[]>(() =>
    messages.value.flatMap((m) => m.tools),
  )

  const toolCallCount = computed(() => allToolCards.value.length)

  // -------------------------------------------------------------------------
  // 会话管理
  // -------------------------------------------------------------------------

  /** 加载会话列表（按最近活跃倒序） */
  async function loadSessions(): Promise<void> {
    loadingSessions.value = true
    try {
      const page = await chatApi.fetchChatSessions({ pageNum: 1, pageSize: 50 })
      sessions.value = page.list ?? []
    } finally {
      loadingSessions.value = false
    }
  }

  /** 新建会话（纯前端：真正落库发生在第一次发送消息时） */
  function newSession(): void {
    if (streaming.value) {
      showAppToast('请先停止当前生成', 'warning')
      return
    }
    activeSessionId.value = null
    activeSessionKey.value = newSessionKey()
    messages.value = []
    lastUsage.value = null
    lastLatencyMs.value = null
  }

  /** 切换到指定会话并回放历史消息 */
  async function selectSession(session: ChatSession): Promise<void> {
    if (streaming.value) {
      showAppToast('请先停止当前生成', 'warning')
      return
    }
    if (activeSessionId.value === session.id) return
    activeSessionId.value = session.id
    activeSessionKey.value = session.sessionKey
    await loadMessages(session.id)
  }

  /** 删除会话 */
  async function removeSession(session: ChatSession): Promise<void> {
    await chatApi.deleteChatSession(session.id)
    sessions.value = sessions.value.filter((s) => s.id !== session.id)
    if (activeSessionId.value === session.id) {
      newSession()
    }
    showAppToast('会话已删除', 'success')
  }

  /** 加载并回放历史消息（含工具调用过程） */
  async function loadMessages(sessionId: number): Promise<void> {
    loadingMessages.value = true
    try {
      const records = await chatApi.fetchSessionMessages(sessionId)
      messages.value = recordsToLocal(records)
    } finally {
      loadingMessages.value = false
    }
  }

  /** 刷新会话列表里的消息计数与标题（一轮对话结束后调用） */
  async function refreshSessionsSilently(): Promise<void> {
    try {
      const page = await chatApi.fetchChatSessions({ pageNum: 1, pageSize: 50 })
      sessions.value = page.list ?? []
    } catch {
      // 静默失败：不影响正在进行的对话
    }
  }

  // -------------------------------------------------------------------------
  // 发送与流式接收
  // -------------------------------------------------------------------------

  /**
   * 发送问题并接收流式回答。
   *
   * <p>SSE 6 种事件的处理见 {@link handleToolCallEvent}、{@link handleToolResultEvent}
   * 与 {@link appendAssistantDelta}。
   */
  async function send(question: string): Promise<void> {
    const text = question.trim()
    if (!text || streaming.value) return

    // 1) 本地立即插入用户气泡
    messages.value.push({
      id: nowId('u'),
      role: 'user',
      content: text,
      tools: [],
      streaming: false,
    })

    streaming.value = true
    abortController = new AbortController()
    lastUsage.value = null
    lastLatencyMs.value = null

    const sessionKey = activeSessionKey.value
    let receivedError = false

    try {
      await streamChat(
        { sessionKey, question: text },
        {
          // ---- event: session -------------------------------------------------
          onSession: (payload) => {
            activeSessionId.value = payload.sessionId
            if (payload.conversationId) {
              const current = sessions.value.find((s) => s.id === payload.sessionId)
              if (current) {
                current.conversationId = payload.conversationId
              }
            }
          },
          // ---- event: message -------------------------------------------------
          onMessage: (delta) => {
            appendAssistantDelta(delta)
          },
          // ---- event: tool_call -----------------------------------------------
          onToolCall: (payload) => {
            handleToolCallEvent(payload)
          },
          // ---- event: tool_result ---------------------------------------------
          onToolResult: (payload) => {
            handleToolResultEvent(payload)
          },
          // ---- event: done ----------------------------------------------------
          onDone: (payload) => {
            lastUsage.value = payload.usage ?? null
            lastLatencyMs.value = payload.latencyMs ?? null
            finalizeAssistant(payload.usage ?? null, payload.latencyMs ?? null)
          },
          // ---- event: error ---------------------------------------------------
          onError: (payload) => {
            receivedError = true
            markStreamError(payload.message || 'AI 服务暂时不可用')
          },
          onAbort: () => {
            finalizeAssistant(null, null, '已停止生成')
          },
          onFinally: () => {
            streaming.value = false
            abortController = null
            // 兜底：若服务端未发送 done，也不能让气泡一直停留在“生成中”
            const last = lastAssistant()
            if (last && last.streaming) {
              last.streaming = false
            }
            void refreshSessionsSilently()
          },
        },
        abortController.signal,
        { getToken: () => localStorage.getItem('discount_token') },
      )
    } catch (error) {
      if (!receivedError) {
        markStreamError(error instanceof Error ? error.message : '对话失败，请重试')
      }
    } finally {
      streaming.value = false
    }
  }

  /** 停止生成：中断 fetch 流 */
  function abort(): void {
    if (abortController) {
      abortController.abort()
      abortController = null
    }
    const last = lastAssistant()
    if (last && last.streaming) {
      last.streaming = false
    }
    streaming.value = false
  }

  // -------------------------------------------------------------------------
  // 内部：消息与工具卡片
  // -------------------------------------------------------------------------

  /** 找到当前正在流式输出的助手消息 */
  function lastAssistant(): LocalMessage | null {
    for (let i = messages.value.length - 1; i >= 0; i -= 1) {
      const msg = messages.value[i]
      if (msg.role === 'assistant') return msg
    }
    return null
  }

  /** 确保存在一条可写入的助手消息（不存在或已结束则新建） */
  function ensureAssistant(): LocalMessage {
    const last = lastAssistant()
    if (last && last.streaming) return last
    const created: LocalMessage = {
      id: nowId('a'),
      role: 'assistant',
      content: '',
      tools: [],
      streaming: true,
    }
    messages.value.push(created)
    return created
  }

  /** event: message → 追加文本增量（打字机效果的数据源） */
  function appendAssistantDelta(delta: string): void {
    const target = ensureAssistant()
    target.content += delta
    target.streaming = true
  }

  /**
   * event: tool_call → 在助手消息下插入“执行中”工具卡片。
   *
   * <p>这里必须立刻建卡片，用户才能在模型思考期间看到进度；
   * tool_result 到达时再按 callId 回填。
   */
  function handleToolCallEvent(payload: SseToolCallPayload): void {
    const target = ensureAssistant()
    // 同一 callId 重复推送时覆盖旧卡片，避免出现重复条目
    const existing = target.tools.find((t) => t.callId === payload.callId)
    if (existing) {
      existing.name = payload.name
      existing.round = payload.round ?? existing.round
      existing.args = payload.args
      existing.argsText = formatArgs(payload.args)
      existing.status = 'running'
      return
    }
    target.tools.push({
      callId: payload.callId || nowId('tool'),
      name: payload.name,
      round: payload.round ?? 1,
      args: payload.args,
      argsText: formatArgs(payload.args),
      resultText: '',
      status: 'running',
      success: null,
      costMs: null,
      error: null,
      startedAt: Date.now(),
    })
  }

  /** event: tool_result → 按 callId 回填结果、耗时与成功状态 */
  function handleToolResultEvent(payload: SseToolResultPayload): void {
    const target = ensureAssistant()
    let card = target.tools.find((t) => t.callId === payload.callId)
    if (!card) {
      // 极端情况：只收到 result 没收到 call（例如断线重连后），补建卡片保证信息不丢失
      card = {
        callId: payload.callId || nowId('tool'),
        name: payload.name,
        round: 1,
        args: '',
        argsText: '（未收到调用参数）',
        resultText: '',
        status: 'running',
        success: null,
        costMs: null,
        error: null,
        startedAt: Date.now(),
      }
      target.tools.push(card)
    }
    card.name = payload.name || card.name
    card.success = payload.success
    card.status = payload.success ? 'success' : 'failed'
    card.costMs = payload.costMs ?? null
    card.error = payload.error ?? null
    card.resultText = payload.result ? summarizeJson(payload.result, 600) : ''
  }

  /** 助手消息收尾：写入用量与耗时 */
  function finalizeAssistant(
    usage: ChatUsage | null,
    latencyMs: number | null,
    note?: string,
  ): void {
    const last = lastAssistant()
    if (!last) return
    last.streaming = false
    if (usage) last.usage = usage
    if (latencyMs !== null) last.latencyMs = latencyMs
    if (note) last.errorText = note
    last.tools.forEach((tool) => {
      // 流结束时仍有卡片处于 running，说明结果事件缺失，标记为失败更诚实
      if (tool.status === 'running') {
        tool.status = 'failed'
        tool.success = false
        tool.error = tool.error ?? '未收到执行结果（连接可能已中断）'
      }
    })
  }

  /** 标记流式错误 */
  function markStreamError(message: string): void {
    const last = lastAssistant()
    if (!last) {
      messages.value.push({
        id: nowId('e'),
        role: 'assistant',
        content: '',
        tools: [],
        streaming: false,
        errorText: message,
      })
      return
    }
    last.streaming = false
    last.errorText = message
  }

  // -------------------------------------------------------------------------
  // 历史消息 → 本地消息
  // -------------------------------------------------------------------------

  /**
   * 把后端留痕消息转换为渲染用消息。
   *
   * <p>后端按时间顺序返回 user / assistant / tool 三种角色；
   * {@code tool} 记录只承载 toolName + toolInput + toolOutput，
   * 这里把它们归并到<b>上一条助手消息</b>的工具卡片数组里，
   * 从而在回放历史时也能看到完整的工具调用过程。
   */
  function recordsToLocal(records: ChatMessageRecord[]): LocalMessage[] {
    const result: LocalMessage[] = []
    for (const record of records) {
      const role = (record.role || '').toLowerCase()
      if (role === 'user') {
        result.push({
          id: `srv_${record.id}`,
          role: 'user',
          content: record.content ?? '',
          tools: [],
          streaming: false,
          serverId: record.id,
          createTime: record.createTime,
        })
        continue
      }
      if (role === 'tool') {
        const card: ToolCard = {
          callId: `srv_tool_${record.id}`,
          name: record.toolName || '未知工具',
          round: record.msgIndex ?? 1,
          args: record.toolInput ?? '',
          argsText: formatArgs(record.toolInput ?? ''),
          resultText: summarizeJson(record.toolOutput ?? '', 600),
          status: record.toolOutput ? 'success' : 'failed',
          success: Boolean(record.toolOutput),
          costMs: record.latencyMs ?? null,
          error: record.toolOutput ? null : '历史记录中未保存工具出参',
          startedAt: 0,
        }
        const host = lastAssistantOf(result)
        if (host) {
          host.tools.push(card)
        } else {
          result.push({
            id: `srv_${record.id}`,
            role: 'assistant',
            content: '',
            tools: [card],
            streaming: false,
            serverId: record.id,
            createTime: record.createTime,
          })
        }
        continue
      }
      if (role === 'assistant') {
        result.push({
          id: `srv_${record.id}`,
          role: 'assistant',
          content: record.content ?? '',
          tools: [],
          streaming: false,
          serverId: record.id,
          usage: {
            promptTokens: record.promptTokens ?? null,
            completionTokens: record.completionTokens ?? null,
            totalTokens:
              (record.promptTokens ?? 0) + (record.completionTokens ?? 0) || null,
          },
          latencyMs: record.latencyMs ?? null,
          createTime: record.createTime,
        })
        continue
      }
      // system 与未知角色：以系统提示样式展示
      result.push({
        id: `srv_${record.id}`,
        role: 'system',
        content: record.content ?? '',
        tools: [],
        streaming: false,
        serverId: record.id,
        createTime: record.createTime,
      })
    }
    return result
  }

  function lastAssistantOf(list: LocalMessage[]): LocalMessage | null {
    for (let i = list.length - 1; i >= 0; i -= 1) {
      if (list[i].role === 'assistant') return list[i]
    }
    return null
  }

  /** 清空全部本地状态（登出时调用） */
  function reset(): void {
    sessions.value = []
    messages.value = []
    activeSessionId.value = null
    activeSessionKey.value = newSessionKey()
    streaming.value = false
    lastUsage.value = null
    lastLatencyMs.value = null
    abortController = null
  }

  return {
    // state
    sessions,
    activeSessionId,
    activeSessionKey,
    messages,
    streaming,
    loadingSessions,
    loadingMessages,
    lastUsage,
    lastLatencyMs,
    // getters
    hasMessages,
    allToolCards,
    toolCallCount,
    // actions
    loadSessions,
    loadMessages,
    newSession,
    selectSession,
    removeSession,
    refreshSessionsSilently,
    send,
    abort,
    reset,
  }
})
