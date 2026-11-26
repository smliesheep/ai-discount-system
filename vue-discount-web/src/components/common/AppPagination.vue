<script setup lang="ts">
/** 通用分页：受控组件，页码/页大小双向绑定 */
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    page: number
    pageSize: number
    total: number
    pageSizes?: number[]
    /** 是否展示总条数 */
    showTotal?: boolean
    layout?: string
  }>(),
  {
    pageSizes: () => [10, 20, 50],
    showTotal: true,
    layout: 'total, sizes, prev, pager, next, jumper',
  },
)

const emit = defineEmits<{
  (e: 'update:page', value: number): void
  (e: 'update:pageSize', value: number): void
  (e: 'change', payload: { page: number; pageSize: number }): void
}>()

const currentPage = computed({
  get: () => props.page,
  set: (value: number) => {
    emit('update:page', value)
    emit('change', { page: value, pageSize: props.pageSize })
  },
})

const currentSize = computed({
  get: () => props.pageSize,
  set: (value: number) => {
    emit('update:pageSize', value)
    emit('update:page', 1)
    emit('change', { page: 1, pageSize: value })
  },
})
</script>

<template>
  <div v-if="total > 0" class="flex justify-end pt-4">
    <el-pagination
      v-model:current-page="currentPage"
      v-model:page-size="currentSize"
      :total="total"
      :page-sizes="pageSizes"
      :layout="layout"
      background
    />
  </div>
</template>
