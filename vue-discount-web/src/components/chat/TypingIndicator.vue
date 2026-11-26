<script setup lang="ts">
/** 生成中的三点指示器（在助手气泡尚未产生任何增量时展示） */
</script>

<template>
  <div class="flex gap-3">
    <div class="w-8 h-8 shrink-0 rounded-full bg-emerald-500 text-white flex items-center justify-center text-sm">
      AI
    </div>
    <div class="bg-white border border-gray-100 rounded-lg px-4 py-3 shadow-sm">
      <div class="flex items-center gap-1.5">
        <span class="typing-dot" />
        <span class="typing-dot" />
        <span class="typing-dot" />
        <span class="ml-2 text-xs text-gray-400">正在生成回答…</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.typing-dot {
  width: 6px;
  height: 6px;
  border-radius: 9999px;
  background-color: #10b981;
  animation: typing-bounce 1.2s infinite ease-in-out;
}

.typing-dot:nth-child(2) {
  animation-delay: 0.15s;
}

.typing-dot:nth-child(3) {
  animation-delay: 0.3s;
}

@keyframes typing-bounce {
  0%,
  60%,
  100% {
    transform: translateY(0);
    opacity: 0.5;
  }
  30% {
    transform: translateY(-4px);
    opacity: 1;
  }
}
</style>
