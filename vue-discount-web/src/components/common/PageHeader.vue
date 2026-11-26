<script setup lang="ts">
/** 页面标题栏：标题 + 副标题 + 右侧操作区 */
defineProps<{
  title: string
  subtitle?: string
}>()
</script>

<template>
  <div class="flex flex-wrap items-center justify-between gap-3 mb-4">
    <div>
      <h2 class="app-page-title">{{ title }}</h2>
      <p v-if="subtitle" class="app-muted mt-1">{{ subtitle }}</p>
    </div>
    <div class="flex items-center gap-2">
      <slot name="actions" />
    </div>
  </div>
</template>
