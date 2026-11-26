<script setup lang="ts">
/**
 * ETL 任务监控：任务历史分页 + 状态筛选 + 手动触发全量/增量。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchEtlJobs, runEtl } from '@/api/kb'
import AppEmpty from '@/components/common/AppEmpty.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { formatDateTime, prettyJson } from '@/lib/format'
import { emptyPage, type PageResult } from '@/types/api'
import {
  ETL_STATUS_LABEL,
  ETL_STATUS_TAG,
  type EtlJob,
  type EtlRunResult,
} from '@/types/kb'

const router = useRouter()

const loading = ref(false)
const running = ref(false)
const statusFilter = ref('')
const page = ref<PageResult<EtlJob>>(emptyPage<EtlJob>(1, 10))
const lastResult = ref<EtlRunResult | null>(null)

const statusOptions = [
  { label: '全部状态', value: '' },
  { label: '执行中', value: 'RUNNING' },
  { label: '成功', value: 'SUCCESS' },
  { label: '失败', value: 'FAILED' },
]

const runningCount = computed(
  () => page.value.list.filter((job) => job.status === 'RUNNING').length,
)

const lastResultJson = computed(() =>
  lastResult.value ? prettyJson(JSON.stringify(lastResult.value)) : '',
)

async function loadJobs(): Promise<void> {
  loading.value = true
  try {
    page.value = await fetchEtlJobs({
      pageNum: page.value.pageNum,
      pageSize: page.value.pageSize,
      status: statusFilter.value,
    })
  } catch {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function handleStatusChange(): Promise<void> {
  page.value.pageNum = 1
  await loadJobs()
}

async function handlePageChange(payload: { page: number; pageSize: number }): Promise<void> {
  page.value.pageNum = payload.page
  page.value.pageSize = payload.pageSize
  await loadJobs()
}

async function handleRun(type: 'FULL' | 'INCREMENTAL'): Promise<void> {
  const ok = await openConfirmDialog({
    title: type === 'FULL' ? '全量重建向量库' : '增量更新向量库',
    message:
      type === 'FULL'
        ? '全量 ETL 会重新抽取并向量化全部知识文档，期间向量库持续更新，确定执行吗？'
        : '增量 ETL 只处理水位之后变化的文档，确定执行吗？',
    detail: '任务为异步执行，可在下方列表中查看进度与结果。',
    confirmText: '开始执行',
    type: 'warning',
  })
  if (!ok) return

  running.value = true
  try {
    lastResult.value = await runEtl(type)
    showAppToast('ETL 已触发，稍后刷新查看任务状态', 'success')
    await loadJobs()
  } catch {
    // 拦截器已提示
  } finally {
    running.value = false
  }
}

function durationText(job: EtlJob): string {
  if (!job.durationMs) {
    if (job.status === 'RUNNING') return '执行中…'
    return '--'
  }
  if (job.durationMs < 1000) return `${job.durationMs} ms`
  return `${(job.durationMs / 1000).toFixed(2)} s`
}

onMounted(loadJobs)
</script>

<template>
  <div>
    <PageHeader title="ETL 任务" subtitle="知识库抽取与向量化任务历史（需要 etl:run 权限）">
      <template #actions>
        <el-tag v-if="runningCount" type="warning" size="small" effect="plain">
          {{ runningCount }} 个任务执行中
        </el-tag>
        <el-select v-model="statusFilter" class="w-32" @change="handleStatusChange">
          <el-option
            v-for="option in statusOptions"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-button :loading="loading" @click="loadJobs">刷新</el-button>
        <el-button :loading="running" @click="handleRun('INCREMENTAL')">增量执行</el-button>
        <el-button type="primary" :loading="running" @click="handleRun('FULL')">全量执行</el-button>
      </template>
    </PageHeader>

    <!-- 最近一次触发返回 -->
    <section v-if="lastResult" class="app-card-pad mb-4">
      <div class="flex items-center justify-between mb-2">
        <h3 class="app-section-title">最近一次触发返回</h3>
        <el-button link type="primary" size="small" @click="router.push('/admin/kb')">
          去知识库
        </el-button>
      </div>
      <pre class="text-xs bg-gray-50 rounded p-3 overflow-x-auto whitespace-pre-wrap break-all">{{ lastResultJson }}</pre>
    </section>

    <section class="app-card-pad">
      <el-skeleton v-if="loading" :rows="6" animated />
      <AppEmpty v-else-if="!page.list.length" description="暂无 ETL 任务记录">
        <el-button type="primary" @click="handleRun('INCREMENTAL')">立即执行一次增量 ETL</el-button>
      </AppEmpty>
      <el-table v-else :data="page.list" stripe>
        <el-table-column prop="id" label="任务 ID" width="90" />
        <el-table-column prop="jobType" label="类型" width="140" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="ETL_STATUS_TAG[row.status] ?? 'info'" effect="plain">
              {{ ETL_STATUS_LABEL[row.status] ?? row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="触发人" width="110">
          <template #default="{ row }">{{ row.triggerBy ?? '系统' }}</template>
        </el-table-column>
        <el-table-column label="水位区间" min-width="230">
          <template #default="{ row }">
            <span class="text-xs text-gray-500">
              {{ formatDateTime(row.watermarkFrom) }} ~ {{ formatDateTime(row.watermarkTo) }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="文档（总/增/改）" width="150">
          <template #default="{ row }">
            {{ row.docTotal ?? 0 }} / {{ row.docInserted ?? 0 }} / {{ row.docUpdated ?? 0 }}
          </template>
        </el-table-column>
        <el-table-column prop="chunkTotal" label="分块数" width="100" />
        <el-table-column label="耗时" width="110">
          <template #default="{ row }">{{ durationText(row) }}</template>
        </el-table-column>
        <el-table-column label="开始时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.startTime) }}</template>
        </el-table-column>
        <el-table-column label="结束时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.endTime) }}</template>
        </el-table-column>
        <el-table-column label="错误信息" min-width="180">
          <template #default="{ row }">
            <span v-if="row.errorMsg" class="text-xs text-red-500">{{ row.errorMsg }}</span>
            <span v-else class="text-xs text-gray-400">--</span>
          </template>
        </el-table-column>
      </el-table>

      <AppPagination
        :page="page.pageNum"
        :page-size="page.pageSize"
        :total="page.total"
        @change="handlePageChange"
      />
    </section>
  </div>
</template>
