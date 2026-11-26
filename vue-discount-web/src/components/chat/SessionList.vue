<script setup lang="ts">
/** 左侧会话列表：新建 / 切换 / 删除 */
import { formatRelativeTime } from '@/lib/format'
import type { ChatSession } from '@/types/chat'

defineProps<{
  sessions: ChatSession[]
  activeId: number | null
  loading: boolean
  disabled: boolean
}>()

const emit = defineEmits<{
  (e: 'create'): void
  (e: 'select', session: ChatSession): void
  (e: 'remove', session: ChatSession): void
}>()

function titleOf(session: ChatSession): string {
  const raw = (session.title || '').trim()
  return raw || '新会话'
}
</script>

<template>
  <aside class="w-64 shrink-0 border-r border-gray-200 bg-white flex flex-col h-full">
    <div class="p-3 border-b border-gray-100">
      <el-button type="primary" class="w-full" :disabled="disabled" @click="emit('create')">
        + 新建会话
      </el-button>
    </div>

    <div class="flex-1 overflow-y-auto app-scroll">
      <div v-if="loading" class="p-4 text-center text-sm text-gray-400">加载中…</div>
      <div v-else-if="!sessions.length" class="p-4 text-center text-sm text-gray-400">
        暂无历史会话
      </div>

      <ul v-else class="py-1">
        <li
          v-for="session in sessions"
          :key="session.id"
          class="group px-3 py-2 mx-1 rounded-md cursor-pointer flex items-start gap-2"
          :class="
            session.id === activeId ? 'bg-brand-50 text-brand-700' : 'hover:bg-gray-100 text-gray-700'
          "
          @click="emit('select', session)"
        >
          <div class="flex-1 min-w-0">
            <div class="text-sm truncate" :title="titleOf(session)">{{ titleOf(session) }}</div>
            <div class="text-xs text-gray-400 mt-0.5 flex gap-2">
              <span>{{ session.messageCount ?? 0 }} 条</span>
              <span>{{ formatRelativeTime(session.lastActiveAt) }}</span>
            </div>
          </div>
          <el-button
            link
            type="danger"
            size="small"
            class="opacity-0 group-hover:opacity-100 transition-opacity"
            :disabled="disabled"
            @click.stop="emit('remove', session)"
          >
            删除
          </el-button>
        </li>
      </ul>
    </div>

    <div class="p-3 border-t border-gray-100 text-xs text-gray-400 leading-5">
      会话与工具调用过程都会留痕，可在「AI 观测」中查看。
    </div>
  </aside>
</template>
