<script setup lang="ts">
/**
 * 消息气泡。
 *
 * <p>面向普通用户：只呈现对话内容本身。
 * <b>不展示任何后端内部信息</b>——工具名、callId、原始 JSON、token 用量、耗时
 * 这些属于运维观测范畴，统一放在管理端「可观测」页面查看，
 * 聊天界面里出现它们只会让用户困惑。
 *
 * <p>当助手正在调用后端能力（商品查询、优惠试算等）时，
 * 仅显示一句不涉及实现细节的状态提示："正在为你查询…"。
 */
import { computed } from 'vue'
import { formatDateTime } from '@/lib/format'
import type { LocalMessage } from '@/types/chat'

const props = defineProps<{
  message: LocalMessage
}>()

const isUser = computed(() => props.message.role === 'user')
const isSystem = computed(() => props.message.role === 'system')

/** 是否有正在进行的后台查询（仅用于显示友好提示，不暴露工具名） */
const working = computed(
  () => props.message.streaming && props.message.tools.some((t) => t.status === 'running'),
)

/** 助手回复为空时的兜底文案（不暴露技术细节） */
const emptyText = computed(() => {
  if (props.message.streaming) {
    return '正在思考…'
  }
  const anyToolOk = props.message.tools.some((t) => t.status === 'success')
  return anyToolOk ? '暂时没有整理出答案，换个说法再问一次试试？' : '这次没能查到结果，换个说法再试试？'
})
</script>

<template>
  <div class="flex gap-3" :class="isUser ? 'flex-row-reverse' : 'flex-row'">
    <!-- 头像 -->
    <div
      class="w-8 h-8 shrink-0 rounded-full flex items-center justify-center text-sm"
      :class="isUser ? 'bg-brand-600 text-white' : isSystem ? 'bg-gray-300 text-white' : 'bg-emerald-500 text-white'"
    >
      {{ isUser ? '我' : isSystem ? '系' : 'AI' }}
    </div>

    <div class="flex-1 min-w-0 max-w-[calc(100%-3rem)]">
      <!-- 气泡 -->
      <div
        class="rounded-lg px-3.5 py-2.5 text-sm shadow-sm"
        :class="
          isUser
            ? 'bg-brand-600 text-white'
            : isSystem
              ? 'bg-gray-100 text-gray-600'
              : 'bg-white border border-gray-100 text-gray-800'
        "
      >
        <div class="chat-text" :class="{ 'typing-caret': message.streaming && !!message.content }">
          <template v-if="message.content">{{ message.content }}</template>
          <template v-else>
            <span class="text-gray-400">{{ emptyText }}</span>
          </template>
        </div>

        <!-- 查询进行中：只给友好提示，不暴露工具名与参数 -->
        <div v-if="working" class="mt-2 flex items-center gap-1.5 text-xs text-gray-400">
          <span class="inline-flex gap-0.5">
            <span class="dot" />
            <span class="dot" />
            <span class="dot" />
          </span>
          <span>正在为你查询…</span>
        </div>

        <!-- 错误提示（后端返回的面向用户的文案） -->
        <div
          v-if="message.errorText"
          class="mt-2 text-xs rounded px-2 py-1"
          :class="isUser ? 'bg-white/20 text-white' : 'bg-red-50 text-red-600'"
        >
          {{ message.errorText }}
        </div>
      </div>

      <div v-if="!isUser && message.createTime" class="mt-1 text-xs text-gray-300">
        {{ formatDateTime(message.createTime) }}
      </div>
    </div>
  </div>
</template>

<style scoped>
.dot {
  width: 4px;
  height: 4px;
  border-radius: 9999px;
  background-color: currentColor;
  display: inline-block;
  animation: dot-bounce 1.2s infinite ease-in-out;
}
.dot:nth-child(2) {
  animation-delay: 0.15s;
}
.dot:nth-child(3) {
  animation-delay: 0.3s;
}
@keyframes dot-bounce {
  0%,
  80%,
  100% {
    opacity: 0.25;
    transform: translateY(0);
  }
  40% {
    opacity: 1;
    transform: translateY(-2px);
  }
}
</style>
