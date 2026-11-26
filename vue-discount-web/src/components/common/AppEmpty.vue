<script setup lang="ts">
/** 通用空状态占位 */
withDefaults(
  defineProps<{
    description?: string
    /** 是否展示操作插槽 */
    compact?: boolean
  }>(),
  { description: '暂无数据', compact: false },
)
</script>

<template>
  <div
    class="flex flex-col items-center justify-center text-gray-400"
    :class="compact ? 'py-6' : 'py-14'"
  >
    <div class="text-4xl mb-3">🗂️</div>
    <p class="text-sm">{{ description }}</p>
    <div class="mt-4">
      <slot />
    </div>
  </div>
</template>
