<script setup lang="ts">
/**
 * AI 购物助手（核心页）。
 *
 * <p>布局：左侧会话列表（新建/切换/删除），右侧消息区 + 输入区。
 *
 * <p>核心能力：
 * <ul>
 *   <li><b>流式打字机渲染</b>：SSE {@code message} 事件逐字追加到助手气泡；</li>
 *   <li><b>工具调用卡片</b>：SSE {@code tool_call} 建立运行中卡片，
 *       {@code tool_result} 回填结果、耗时与成功状态；</li>
 *   <li><b>停止生成</b>：通过 AbortController 中断 fetch 流；</li>
 *   <li>底部固定免责声明。</li>
 * </ul>
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SessionList from '@/components/chat/SessionList.vue'
import MessageBubble from '@/components/chat/MessageBubble.vue'
import TypingIndicator from '@/components/chat/TypingIndicator.vue'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { truncate } from '@/lib/format'
import { useChatStore } from '@/stores/chat'
import type { ChatSession } from '@/types/chat'

const route = useRoute()
const router = useRouter()
const chatStore = useChatStore()

const draft = ref('')
const scrollEl = ref<HTMLElement | null>(null)
const inputRef = ref<{ focus: () => void } | null>(null)
const prefilledHandled = ref(false)

const DISCLAIMER = 'AI 建议仅供参考；本系统不发放优惠券、不代下单，领券与交易请在对应商户平台完成'

const examplePrompts = [
  '帮我挑 200 元以内最划算的国货面霜',
  'iPhone 16 Pro 现在值得买吗？在哪领券更便宜？',
  '满 300 减 50 和 8 折，哪个更划算？',
  '帮我生成一份本月比价建议文件',
]

/** 当前会话标题 */
const activeTitle = computed(() => {
  const found = chatStore.sessions.find((s) => s.id === chatStore.activeSessionId)
  return found?.title || '新会话'
})

/** 显示生成中的三点指示器：正在流式输出且最后一条助手消息还没有任何内容 */
const showTypingIndicator = computed(() => {
  if (!chatStore.streaming) return false
  const list = chatStore.messages
  for (let i = list.length - 1; i >= 0; i -= 1) {
    const msg = list[i]
    if (msg.role === 'assistant') {
      return msg.content.length === 0 && msg.tools.length === 0
    }
  }
  return true
})

const canSend = computed(() => draft.value.trim().length > 0 && !chatStore.streaming)


async function scrollToBottom(force = false): Promise<void> {
  await nextTick()
  const el = scrollEl.value
  if (!el) return
  const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 200
  if (force || nearBottom) {
    el.scrollTop = el.scrollHeight
  }
}

watch(
  () => chatStore.messages.map((m) => `${m.content.length}:${m.tools.length}`).join('|'),
  () => {
    void scrollToBottom()
  },
)

watch(
  () => chatStore.streaming,
  (value) => {
    if (value) void scrollToBottom(true)
  },
)

async function handleSend(): Promise<void> {
  if (!canSend.value) return
  const question = draft.value.trim()
  draft.value = ''
  void scrollToBottom(true)
  try {
    await chatStore.send(question)
  } finally {
    void scrollToBottom(true)
    inputRef.value?.focus()
  }
}

function handleStop(): void {
  chatStore.abort()
  showAppToast('已停止生成', 'info')
}

async function handleNewSession(): Promise<void> {
  chatStore.newSession()
  draft.value = ''
  await nextTick()
  inputRef.value?.focus()
  showAppToast('已新建会话，开始提问吧', 'success')
}

async function handleSelectSession(session: ChatSession): Promise<void> {
  try {
    await chatStore.selectSession(session)
    await scrollToBottom(true)
  } catch {
    // 拦截器已提示
  }
}

/** 移动端下拉切换会话（el-select change 的值类型较宽，这里收敛为数字） */
function handleSessionChange(value: unknown): void {
  const id = Number(value)
  if (Number.isNaN(id)) return
  const target = chatStore.sessions.find((s) => s.id === id)
  if (target) void handleSelectSession(target)
}

async function handleRemoveSession(session: ChatSession): Promise<void> {
  const ok = await openConfirmDialog({
    title: '删除会话',
    message: `确定删除会话「${session.title || '新会话'}」吗？`,
    detail: '删除后会话消息与模型记忆都会被清理，无法恢复。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    await chatStore.removeSession(session)
  } catch {
    // 拦截器已提示
  }
}

function useExample(text: string): void {
  draft.value = text
  void nextTick(() => inputRef.value?.focus())
}

/** 处理外链传入的问题（首页/商品页/购物车跳转过来时自动填入并发送） */
async function handlePrefill(): Promise<void> {
  const q = route.query.q
  if (typeof q !== 'string' || !q.trim() || prefilledHandled.value) return
  prefilledHandled.value = true
  draft.value = q.trim()
  // 清掉 query，避免刷新页面重复发送
  await router.replace({ path: '/chat' })
  await handleSend()
}

onMounted(async () => {
  try {
    await chatStore.loadSessions()
  } catch {
    // 拦截器已提示
  }
  await handlePrefill()
  inputRef.value?.focus()
})

onBeforeUnmount(() => {
  // 离开页面时中断未完成的流，避免请求悬挂
  if (chatStore.streaming) {
    chatStore.abort()
  }
})
</script>

<template>
  <div class="h-[calc(100vh-8.5rem)] min-h-[520px] app-card overflow-hidden flex flex-col">
    <div class="flex-1 flex min-h-0">
      <!-- 左侧会话列表 -->
      <SessionList
        class="hidden md:flex"
        :sessions="chatStore.sessions"
        :active-id="chatStore.activeSessionId"
        :loading="chatStore.loadingSessions"
        :disabled="chatStore.streaming"
        @create="handleNewSession"
        @select="handleSelectSession"
        @remove="handleRemoveSession"
      />

      <!-- 右侧对话区 -->
      <section class="flex-1 flex flex-col min-w-0">
        <!-- 会话头部 -->
        <header class="px-4 py-3 border-b border-gray-100 flex items-center gap-3 bg-white">
          <div class="min-w-0">
            <div class="text-sm font-medium text-gray-800 truncate">{{ activeTitle }}</div>
            <div class="text-xs text-gray-400">AI 购物助手 · 可问我商品、优惠与订单</div>
          </div>

          <div class="ml-auto flex items-center gap-2">
            <el-tag v-if="chatStore.streaming" type="warning" size="small" effect="plain">
              正在生成
            </el-tag>
            <el-button
              size="small"
              :disabled="chatStore.streaming"
              class="md:hidden"
              @click="handleNewSession"
            >
              新建
            </el-button>
          </div>
        </header>

        <!-- 消息区 -->
        <div ref="scrollEl" class="flex-1 overflow-y-auto app-scroll bg-gray-50 px-4 py-4 space-y-4">
          <!-- 空状态：引导语 + 示例问题 -->
          <div v-if="!chatStore.hasMessages && !chatStore.loadingMessages" class="py-8">
            <div class="max-w-2xl mx-auto text-center">
              <div class="text-4xl mb-3">🤖</div>
              <h2 class="text-lg font-medium text-gray-800">我是你的 AI 购物助手</h2>
              <p class="mt-2 text-sm text-gray-500 leading-6">
                说出你的需求，我会调用商品检索、优惠规则查询与优惠试算工具，
                给出叠加优惠后最划算的方案，并展示每一步计算过程与工具调用详情。
              </p>
              <div class="mt-5 flex flex-wrap justify-center gap-2">
                <button
                  v-for="prompt in examplePrompts"
                  :key="prompt"
                  type="button"
                  class="text-xs px-3 py-2 rounded-md bg-white border border-gray-200 hover:border-brand-400 hover:text-brand-600 transition-colors"
                  @click="useExample(prompt)"
                >
                  {{ prompt }}
                </button>
              </div>
            </div>
          </div>

          <div v-if="chatStore.loadingMessages" class="text-center text-sm text-gray-400 py-6">
            正在加载历史消息…
          </div>

          <MessageBubble
            v-for="message in chatStore.messages"
            :key="message.id"
            :message="message"
          />

          <TypingIndicator v-if="showTypingIndicator" />
        </div>

        <!-- 输入区 -->
        <footer class="border-t border-gray-200 bg-white">
          <div class="p-3">
            <div class="flex gap-2 items-end">
              <el-input
                ref="inputRef"
                v-model="draft"
                type="textarea"
                :rows="2"
                resize="none"
                maxlength="1000"
                show-word-limit
                :disabled="chatStore.streaming"
                placeholder="试试：帮我挑 200 元以内最划算的国货面霜，或问某款商品现在值不值得买（Enter 发送，Shift+Enter 换行）"
                @keydown.enter.exact.prevent="handleSend"
              />
              <div class="flex flex-col gap-2 shrink-0">
                <el-button type="primary" :disabled="!canSend" @click="handleSend">发送</el-button>
                <el-button v-if="chatStore.streaming" type="danger" plain @click="handleStop">
                  停止生成
                </el-button>
                <el-button v-else :disabled="chatStore.streaming" @click="handleNewSession">
                  新建会话
                </el-button>
              </div>
            </div>

          </div>

          <!-- 固定免责声明 -->
          <div class="px-3 pb-3">
            <el-alert type="warning" :closable="false" class="!py-1">
              <template #default>
                <span class="text-xs">{{ DISCLAIMER }}</span>
              </template>
            </el-alert>
          </div>
        </footer>
      </section>
    </div>

    <!-- 移动端会话抽屉 -->
    <div class="md:hidden border-t border-gray-100 bg-white px-3 py-2">
      <el-select
        :model-value="chatStore.activeSessionId ?? undefined"
        placeholder="切换历史会话"
        class="w-full"
        :disabled="chatStore.streaming"
        @change="handleSessionChange"
      >
        <el-option
          v-for="session in chatStore.sessions"
          :key="session.id"
          :label="truncate(session.title || '新会话', 24)"
          :value="session.id"
        />
      </el-select>
    </div>
  </div>
</template>
