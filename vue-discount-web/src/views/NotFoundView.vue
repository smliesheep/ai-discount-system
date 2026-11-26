<script setup lang="ts">
/** 404 页面 */
import { useRouter } from 'vue-router'

const router = useRouter()
</script>

<template>
  <div class="min-h-[60vh] flex flex-col items-center justify-center text-center">
    <div class="text-6xl mb-4">🧭</div>
    <h1 class="text-xl font-semibold text-gray-800">页面不存在</h1>
    <p class="mt-2 text-sm text-gray-500">你访问的地址没有对应的页面，可能已被移除或输入有误。</p>
    <div class="mt-5 flex gap-2">
      <el-button type="primary" @click="router.push('/')">返回首页</el-button>
      <el-button @click="router.push('/chat')">去问 AI 助手</el-button>
    </div>
  </div>
</template>
