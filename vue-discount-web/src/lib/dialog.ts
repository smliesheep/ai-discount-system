/**
 * 统一弹窗封装。
 *
 * <p><b>全工程禁止使用 window.alert / window.confirm / window.prompt</b>：
 * 原生弹窗会阻塞 UI 线程、无法统一样式、在移动端体验差，且无法自动化测试。
 * 所有交互式提示必须走本模块导出的三个入口：
 *
 * <ul>
 *   <li>{@link showAppToast} —— 轻提示（成功/失败/警告/信息）</li>
 *   <li>{@link openConfirmDialog} —— 二次确认，返回 Promise&lt;boolean&gt;</li>
 *   <li>{@link openPromptDialog} —— 单字段输入，返回 Promise&lt;string | null&gt;</li>
 * </ul>
 */
import { ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import type { MessageHandler } from 'element-plus'

export type ToastType = 'success' | 'warning' | 'info' | 'error'

/** 轻提示：替代 window.alert 的“告知”场景 */
export function showAppToast(message: string, type: ToastType = 'info', duration = 2600): MessageHandler {
  return ElMessage({
    message,
    type,
    duration,
    showClose: true,
    grouping: true,
  })
}

/** 右上角通知：适合较长文本或需要用户留意的信息 */
export function showAppNotice(title: string, message = '', type: ToastType = 'info'): void {
  ElNotification({ title, message, type, duration: 4000 })
}

/**
 * 二次确认：替代 window.confirm。
 *
 * <p>返回 `true` 表示用户确认，`false` 表示取消（含按 ESC / 关闭）。
 * 调用方必须显式处理 false 分支，不要写成“忽略返回值”。
 */
export async function openConfirmDialog(options: {
  title?: string
  message: string
  confirmText?: string
  cancelText?: string
  type?: ToastType
  /** 危险操作（删除、取消订单）用 true，确认按钮变红 */
  danger?: boolean
  /** 额外说明，展示在正文下方的小字区域 */
  detail?: string
}): Promise<boolean> {
  const {
    title = '操作确认',
    message,
    confirmText = '确定',
    cancelText = '取消',
    type = 'warning',
    danger = false,
    detail,
  } = options

  const html = detail
    ? `<div class="text-sm leading-6 text-gray-700">${escapeHtml(message)}</div>
       <div class="mt-2 text-xs leading-5 text-gray-500">${escapeHtml(detail)}</div>`
    : `<div class="text-sm leading-6 text-gray-700">${escapeHtml(message)}</div>`

  try {
    await ElMessageBox.confirm(html, title, {
      confirmButtonText: confirmText,
      cancelButtonText: cancelText,
      type,
      dangerouslyUseHTMLString: true,
      closeOnClickModal: false,
      distinguishCancelAndClose: true,
      customClass: danger ? 'app-confirm-danger' : 'app-confirm',
    })
    return true
  } catch {
    return false
  }
}

/**
 * 单字段输入：替代 window.prompt。
 *
 * <p>返回输入值；用户取消或输入为空时返回 `null`——调用方不需要再做空值判断分支。
 */
export async function openPromptDialog(options: {
  title?: string
  message: string
  placeholder?: string
  defaultValue?: string
  confirmText?: string
  cancelText?: string
  /** 是否允许多行文本 */
  multiline?: boolean
  inputType?: string
  /** 校验失败时返回错误文案，返回空串表示通过 */
  validator?: (value: string) => string
}): Promise<string | null> {
  const {
    title = '请输入',
    message,
    placeholder = '请输入内容',
    defaultValue = '',
    confirmText = '确定',
    cancelText = '取消',
    multiline = false,
    inputType = 'text',
    validator,
  } = options

  try {
    const result = await ElMessageBox.prompt(message, title, {
      confirmButtonText: confirmText,
      cancelButtonText: cancelText,
      inputValue: defaultValue,
      inputPlaceholder: placeholder,
      inputType: multiline ? 'textarea' : inputType,
      inputValidator: (value: string) => {
        const trimmed = (value ?? '').trim()
        if (!trimmed) return '内容不能为空'
        return validator ? validator(trimmed) || true : true
      },
      closeOnClickModal: false,
    })
    const value = String(result.value ?? '').trim()
    return value.length > 0 ? value : null
  } catch {
    return null
  }
}

/** AI 生成过程中的“思考中”提示，返回关闭函数 */
export function showLoadingToast(message = '处理中…'): () => void {
  const instance = ElMessage({ message, type: 'info', duration: 0, showClose: false })
  return () => instance.close()
}

/** 业务错误统一出口：已识别错误码给出更友好的中文文案 */
export function describeErrorCode(code: string | undefined, fallback: string): string {
  switch (code) {
    case 'A0201':
      return '登录状态已失效，请重新登录'
    case 'A0301':
      return '当前账号没有该操作权限'
    case 'A0404':
      return fallback || '数据不存在或已被删除'
    case 'A0409':
      return '请求过于频繁，请稍后再试（已拦截重复提交）'
    case 'A0429':
      return '操作过于频繁，已被限流，请稍后再试'
    case 'A0501':
      return 'AI 服务暂时不可用，请稍后重试'
    default:
      return fallback
  }
}

/** HTML 转义，避免用户输入被当作标签渲染 */
function escapeHtml(input: string): string {
  return input
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}
