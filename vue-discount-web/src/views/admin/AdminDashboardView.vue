<script setup lang="ts">
/**
 * 管理概览：依赖探活 + 商品/规则/券模板统计 + 最近 ETL 任务 + 今日 token 用量。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { fetchKbHealth, fetchEtlJobs } from '@/api/kb'
import { fetchCouponTemplates, fetchPromotionRules } from '@/api/coupon'
import { fetchProductPage } from '@/api/product'
import { fetchTokenUsage } from '@/api/admin'
import PageHeader from '@/components/common/PageHeader.vue'
import AppEmpty from '@/components/common/AppEmpty.vue'
import { formatDateTime, formatMoney } from '@/lib/format'
import { ETL_STATUS_LABEL, ETL_STATUS_TAG, type EtlJob, type KbHealth, type TokenUsageRow } from '@/types/kb'

const router = useRouter()

const loading = ref(false)
const health = ref<KbHealth | null>(null)
const productTotal = ref(0)
const ruleTotal = ref(0)
const templateTotal = ref(0)
const jobs = ref<EtlJob[]>([])
const usageRows = ref<TokenUsageRow[]>([])

/** 日期区间：最近 7 天 */
function dateRange(): { from: string; to: string } {
  const pad = (n: number) => String(n).padStart(2, '0')
  const fmt = (d: Date) =>
    `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
  const today = new Date()
  const from = new Date(today.getTime() - 6 * 24 * 60 * 60 * 1000)
  return { from: fmt(from), to: fmt(today) }
}

const usageTotal = computed(() =>
  usageRows.value.reduce((sum, row) => sum + (row.totalTokens ?? 0), 0),
)
const costTotal = computed(() =>
  usageRows.value.reduce((sum, row) => sum + Number(row.cost ?? 0), 0),
)
const callTotal = computed(() => usageRows.value.reduce((sum, row) => sum + (row.calls ?? 0), 0))

const overallType = computed(() => {
  if (!health.value) return 'info'
  return health.value.overall === 'UP' ? 'success' : 'danger'
})

/** 探活详情行 */
const healthRows = computed(() => {
  if (!health.value) return []
  const h = health.value
  return [
    { label: 'MySQL（业务库）', value: h.mysql },
    { label: 'PostgreSQL / pgvector', value: h.pgvector },
    { label: 'Redis', value: h.redis },
    { label: '缓存后端', value: h.cacheBackend },
    { label: '向量条数', value: h.vectorCount },
    { label: '向量维度', value: h.dimension },
    { label: 'Embedding Provider', value: h.embeddingProvider },
    { label: 'Chat Provider', value: h.chatProvider },
    { label: 'RAG 是否启用', value: h.ragEnabled ? '已启用' : '未启用' },
  ]
})

function valueType(value: unknown): 'success' | 'danger' | 'info' | 'warning' {
  const text = String(value ?? '')
  if (text.startsWith('DOWN')) return 'danger'
  if (text.startsWith('DISABLED')) return 'info'
  if (text.startsWith('OK')) return 'success'
  return 'info'
}

async function loadAll(): Promise<void> {
  loading.value = true
  const range = dateRange()
  const tasks: Promise<unknown>[] = [
    fetchKbHealth()
      .then((res) => {
        health.value = res
      })
      .catch(() => {
        health.value = null
      }),
    fetchProductPage({ pageNum: 1, pageSize: 1 })
      .then((res) => {
        productTotal.value = res.total ?? 0
      })
      .catch(() => undefined),
    fetchPromotionRules({ pageNum: 1, pageSize: 1 })
      .then((res) => {
        ruleTotal.value = res.total ?? 0
      })
      .catch(() => undefined),
    fetchCouponTemplates({ pageNum: 1, pageSize: 1 })
      .then((res) => {
        templateTotal.value = res.total ?? 0
      })
      .catch(() => undefined),
    fetchEtlJobs({ pageNum: 1, pageSize: 5 })
      .then((res) => {
        jobs.value = res.list ?? []
      })
      .catch(() => undefined),
    fetchTokenUsage(range)
      .then((res) => {
        usageRows.value = res ?? []
      })
      .catch(() => undefined),
  ]
  await Promise.all(tasks)
  loading.value = false
}

onMounted(loadAll)
</script>

<template>
  <div>
    <PageHeader title="管理概览" subtitle="依赖探活、数据规模与最近 ETL / token 消耗">
      <template #actions>
        <el-button :loading="loading" @click="loadAll">刷新</el-button>
      </template>
    </PageHeader>

    <!-- 统计卡片 -->
    <section class="grid grid-cols-2 lg:grid-cols-4 gap-3 mb-4">
      <div class="app-card-pad">
        <div class="text-sm text-gray-500">在售商品</div>
        <div class="text-2xl font-semibold mt-1">{{ productTotal }}</div>
        <el-button link type="primary" size="small" class="mt-1" @click="router.push('/admin/products')">
          去管理
        </el-button>
      </div>
      <div class="app-card-pad">
        <div class="text-sm text-gray-500">优惠规则</div>
        <div class="text-2xl font-semibold mt-1">{{ ruleTotal }}</div>
        <el-button link type="primary" size="small" class="mt-1" @click="router.push('/admin/promotions')">
          去管理
        </el-button>
      </div>
      <div class="app-card-pad">
        <div class="text-sm text-gray-500">券模板</div>
        <div class="text-2xl font-semibold mt-1">{{ templateTotal }}</div>
        <el-button link type="primary" size="small" class="mt-1" @click="router.push('/coupons')">
          前台查看
        </el-button>
      </div>
      <div class="app-card-pad">
        <div class="text-sm text-gray-500">近 7 天 token</div>
        <div class="text-2xl font-semibold mt-1">{{ usageTotal }}</div>
        <div class="text-xs text-gray-400 mt-1">
          {{ callTotal }} 次调用 · 预估成本 {{ formatMoney(costTotal) }}
        </div>
      </div>
    </section>

    <div class="grid lg:grid-cols-2 gap-4">
      <!-- 依赖探活 -->
      <section class="app-card-pad">
        <div class="flex items-center gap-2 mb-3">
          <h3 class="app-section-title">依赖探活</h3>
          <el-tag v-if="health" :type="overallType" size="small" effect="plain">
            {{ health.overall === 'UP' ? '整体可用' : '存在故障' }}
          </el-tag>
        </div>
        <el-skeleton v-if="loading && !health" :rows="5" animated />
        <AppEmpty v-else-if="!health" description="探活数据获取失败" compact />
        <el-descriptions v-else :column="1" border size="small">
          <el-descriptions-item v-for="row in healthRows" :key="row.label" :label="row.label">
            <el-tag :type="valueType(row.value)" size="small" effect="plain">
              {{ row.value ?? '--' }}
            </el-tag>
          </el-descriptions-item>
        </el-descriptions>
      </section>

      <!-- 最近 ETL -->
      <section class="app-card-pad">
        <div class="flex items-center gap-2 mb-3">
          <h3 class="app-section-title">最近 ETL 任务</h3>
          <el-button link type="primary" size="small" @click="router.push('/admin/etl')">
            全部任务
          </el-button>
        </div>
        <AppEmpty v-if="!jobs.length" description="暂无 ETL 任务记录" compact />
        <el-table v-else :data="jobs" size="small" stripe>
          <el-table-column prop="jobType" label="类型" width="110" />
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="ETL_STATUS_TAG[row.status] ?? 'info'" effect="plain">
                {{ ETL_STATUS_LABEL[row.status] ?? row.status }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="文档/新增/更新" width="140">
            <template #default="{ row }">
              {{ row.docTotal ?? 0 }} / {{ row.docInserted ?? 0 }} / {{ row.docUpdated ?? 0 }}
            </template>
          </el-table-column>
          <el-table-column label="耗时" width="100">
            <template #default="{ row }">
              {{ row.durationMs ? `${(row.durationMs / 1000).toFixed(1)}s` : '--' }}
            </template>
          </el-table-column>
          <el-table-column label="开始时间" min-width="160">
            <template #default="{ row }">{{ formatDateTime(row.startTime) }}</template>
          </el-table-column>
        </el-table>
      </section>

      <!-- token 用量 -->
      <section class="app-card-pad lg:col-span-2">
        <h3 class="app-section-title mb-3">近 7 天 token 用量（按日期 / 模型 / 场景聚合）</h3>
        <AppEmpty v-if="!usageRows.length" description="暂无 token 用量数据" compact />
        <el-table v-else :data="usageRows" size="small" stripe max-height="360">
          <el-table-column prop="date" label="日期" width="120" />
          <el-table-column prop="model" label="模型" min-width="150" />
          <el-table-column prop="scene" label="场景" width="130" />
          <el-table-column prop="calls" label="调用次数" width="110" />
          <el-table-column prop="promptTokens" label="输入 tokens" width="130" />
          <el-table-column prop="completionTokens" label="输出 tokens" width="130" />
          <el-table-column prop="totalTokens" label="合计 tokens" width="130" />
          <el-table-column label="预估成本" width="120">
            <template #default="{ row }">{{ formatMoney(row.cost) }}</template>
          </el-table-column>
        </el-table>
      </section>
    </div>
  </div>
</template>
