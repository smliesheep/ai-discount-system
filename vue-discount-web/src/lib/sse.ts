/**
 * SSE 流式对话客户端。
 *
 * <p><b>为什么不用 axios、也不用 EventSource</b>：
 * <ul>
 *   <li>EventSource 只支持 GET，无法携带请求体，也不能自定义 Authorization 头；</li>
 *   <li>axios 在浏览器端基于 XHR，拿不到真正的增量流（responseType: 'stream' 仅 Node 可用）。</li>
 * </ul>
 * 因此必须使用 {@code fetch} + {@code ReadableStream} 手动解析 SSE 帧。
 *
 * <p><b>协议</b>（后端 {@code SseEventPublisher}）—— 6 种事件必须全部处理：
 * <pre>
 *   event: session      data: {"conversationId","sessionId","msgIndex"}
 *   event: tool_call    data: {"name","callId","round","args"}
 *   event: tool_result  data: {"name","callId","success","result","costMs","error"?}
 *   event: message      data: {"delta"}
 *   event: done         data: {"finish","usage":{"promptTokens","completionTokens","totalTokens"},"latencyMs"}
 *   event: error        data: {"code","message"}
 * </pre>
 *
 * <p>帧以空行（{@code \n\n}）分隔；同一事件内的多个 {@code data:} 行需拼接。
 * 服务端还可能发送 {@code id:} / {@code retry:} / 注释行（以 {@code :} 开头），一律忽略。
 */
import type {
  ChatStreamPayload,
  SseDonePayload,
  SseErrorPayload,
  SseMessagePayload,
  SseSessionPayload,
  SseToolCallPayload,
  SseToolResultPayload,
} from '@/types/chat'
import { SSE_EVENT } from '@/types/chat'

export interface ChatStreamHandlers {
  /** event: session —— 会话建立/续接，拿到 conversationId 与 sessionId */
  onSession?: (payload: SseSessionPayload) => void
  /** event: message —— 回答文本增量（打字机渲染的数据源） */
  onMessage?: (delta: string, payload: SseMessagePayload) => void
  /** event: tool_call —— 工具开始执行，前端应插入 loading 状态卡片 */
  onToolCall?: (payload: SseToolCallPayload) => void
  /** event: tool_result —— 工具执行结束，回填结果与耗时 */
  onToolResult?: (payload: SseToolResultPayload) => void
  /** event: done —— 本轮结束，携带 token 用量与端到端耗时 */
  onDone?: (payload: SseDonePayload) => void
  /** event: error —— 服务端业务错误（如 A0501 AI 不可用） */
  onError?: (payload: SseErrorPayload) => void
  /** 用户主动点击“停止生成”时回调（不展示为错误） */
  onAbort?: () => void
  /** 所有事件处理完毕（含异常）后的收尾钩子 */
  onFinally?: () => void
}

/** 单次请求的 token 提供者；默认读 localStorage */
export type TokenProvider = () => string | null

export interface StreamChatOptions {
  /** 覆盖默认 token 读取方式（例如从 Pinia 取） */
  getToken?: TokenProvider
  /** 覆盖默认接口地址，便于测试或走网关 */
  endpoint?: string
  /** 额外请求头 */
  headers?: Record<string, string>
}

const DEFAULT_ENDPOINT = '/api/ai/chat/stream'

/**
 * 发起流式对话。
 *
 * @param payload {@code {sessionKey, question}}
 * @param handlers 6 类事件回调
 * @param signal AbortController.signal，用于“停止生成”
 * @returns 收到 done 或正常结束时 resolve；网络层异常时 reject
 */
export async function streamChat(
  payload: ChatStreamPayload,
  handlers: ChatStreamHandlers,
  signal?: AbortSignal,
  options: StreamChatOptions = {},
): Promise<void> {
  const endpoint = options.endpoint ?? DEFAULT_ENDPOINT
  const token = (options.getToken ?? defaultTokenProvider)()

  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream',
    ...(options.headers ?? {}),
  }
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  let response: Response
  try {
    response = await fetch(endpoint, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      signal,
      // SSE 必须禁用缓存，否则浏览器可能复用上一次的响应体
      cache: 'no-store',
      credentials: 'same-origin',
    })
  } catch (error) {
    if (isAbortError(error)) {
      handlers.onAbort?.()
      handlers.onFinally?.()
      return
    }
    handlers.onError?.({
      code: 'A0501',
      message: error instanceof Error ? `连接 AI 服务失败：${error.message}` : '连接 AI 服务失败',
    })
    handlers.onFinally?.()
    return
  }

  if (!response.ok) {
    // 流建立前的错误仍以 HTTP 状态码返回（且 body 是统一 Result 结构）
    const detail = await safeReadErrorBody(response)
    handlers.onError?.({
      code: detail.code ?? `HTTP_${response.status}`,
      message: detail.message ?? `请求失败（HTTP ${response.status}）`,
    })
    handlers.onFinally?.()
    return
  }

  if (!response.body) {
    handlers.onError?.({ code: 'A0600', message: '当前浏览器不支持流式响应' })
    handlers.onFinally?.()
    return
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let finished = false

  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })

      let boundary = findFrameBoundary(buffer)
      while (boundary >= 0) {
        const frame = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + frameSeparatorLength(buffer, boundary))
        const parsed = parseFrame(frame)
        if (parsed) {
          if (parsed.event === SSE_EVENT.DONE) finished = true
          dispatchEvent(parsed.event, parsed.data, handlers)
        }
        boundary = findFrameBoundary(buffer)
      }
    }

    // 收尾：服务端若未以空行结束最后一帧，这里补处理一次
    buffer += decoder.decode()
    const tail = parseFrame(buffer)
    if (tail) {
      if (tail.event === SSE_EVENT.DONE) finished = true
      dispatchEvent(tail.event, tail.data, handlers)
    }

    if (!finished) {
      handlers.onDone?.({ finish: true, usage: emptyUsage(), latencyMs: 0 })
    }
  } catch (error) {
    if (isAbortError(error)) {
      handlers.onAbort?.()
    } else {
      handlers.onError?.({
        code: 'A0600',
        message: error instanceof Error ? `流式读取中断：${error.message}` : '流式读取中断',
      })
    }
  } finally {
    try {
      reader.releaseLock()
    } catch {
      // reader 已释放，忽略
    }
    handlers.onFinally?.()
  }
}

/** 把已解析的事件分派到对应回调 */
function dispatchEvent(event: string, data: unknown, handlers: ChatStreamHandlers): void {
  switch (event) {
    case SSE_EVENT.SESSION: {
      const payload = data as SseSessionPayload
      handlers.onSession?.(payload)
      break
    }
    case SSE_EVENT.MESSAGE: {
      const payload = data as SseMessagePayload
      if (typeof payload?.delta === 'string' && payload.delta.length > 0) {
        handlers.onMessage?.(payload.delta, payload)
      }
      break
    }
    case SSE_EVENT.TOOL_CALL: {
      const payload = data as SseToolCallPayload
      handlers.onToolCall?.(payload)
      break
    }
    case SSE_EVENT.TOOL_RESULT: {
      const payload = data as SseToolResultPayload
      handlers.onToolResult?.(payload)
      break
    }
    case SSE_EVENT.DONE: {
      const payload = data as SseDonePayload
      handlers.onDone?.(payload)
      break
    }
    case SSE_EVENT.ERROR: {
      const payload = data as SseErrorPayload
      handlers.onError?.(payload)
      break
    }
    default:
      // 未知事件：忽略（服务端后续可能新增事件类型，不应导致解析中断）
      break
  }
}

interface ParsedFrame {
  event: string
  data: unknown
}

/**
 * 解析单个 SSE 帧。
 *
 * 兼容细节：
 * - 行尾允许 {@code \r\n} 或 {@code \n}；
 * - 同一帧内多行 {@code data:} 直接拼接（后端 data 始终是单行 JSON）；
 * - {@code data} 以 {@code [DONE]} 结尾的旧式约定直接忽略；
 * - JSON 解析失败时忽略该帧并继续，不让一条坏帧打断整个流。
 */
function parseFrame(rawFrame: string): ParsedFrame | null {
  if (!rawFrame.trim()) return null

  let eventName = ''
  const dataParts: string[] = []

  for (const rawLine of rawFrame.split('\n')) {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine
    if (!line || line.startsWith(':')) continue

    const colon = line.indexOf(':')
    const field = colon === -1 ? line : line.slice(0, colon)
    let value = colon === -1 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) value = value.slice(1)

    if (field === 'event') {
      eventName = value.trim()
    } else if (field === 'data') {
      dataParts.push(value)
    }
    // id / retry 字段用于断线续传，本前端按“整体重试”策略处理，此处忽略
  }

  if (!eventName || dataParts.length === 0) return null
  const dataText = dataParts.join('')
  if (!dataText || dataText === '[DONE]') return null

  try {
    return { event: eventName, data: JSON.parse(dataText) }
  } catch {
    return null
  }
}

/** 找到帧分隔符位置；兼容 \n\n 与 \r\n\r\n */
function findFrameBoundary(buffer: string): number {
  const lf = buffer.indexOf('\n\n')
  const crlf = buffer.indexOf('\r\n\r\n')
  if (crlf >= 0 && (lf < 0 || crlf < lf)) return crlf
  return lf
}

/** 分隔符长度 */
function frameSeparatorLength(buffer: string, boundary: number): number {
  return buffer.startsWith('\r\n\r\n', boundary) ? 4 : 2
}

function defaultTokenProvider(): string | null {
  try {
    return localStorage.getItem('discount_token') ?? localStorage.getItem('token')
  } catch {
    return null
  }
}

function isAbortError(error: unknown): boolean {
  return (
    error instanceof DOMException &&
    (error.name === 'AbortError' || error.name === 'TimeoutError')
  ) || (error instanceof Error && error.name === 'AbortError')
}

function emptyUsage(): SseDonePayload['usage'] {
  return { promptTokens: null, completionTokens: null, totalTokens: null }
}

/** 读取非 2xx 响应体，尽量给出服务端的中文错误信息 */
async function safeReadErrorBody(response: Response): Promise<{ code?: string; message?: string }> {
  try {
    const text = await response.text()
    if (!text) return {}
    const parsed = JSON.parse(text) as { code?: string; message?: string }
    return { code: parsed.code, message: parsed.message }
  } catch {
    return {}
  }
}
