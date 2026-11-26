<script setup lang="ts">
/**
 * AI 观测：工具调用日志 + token 用量 + 依赖探活。
 *
 * <p>数据源：{@code /api/admin/observe/tool-logs}、{@code /api/admin/observe/token-usage}
 * 与公开的 {@code /api/ai/kb/health}。观测数据直接读库，不经 AI 链路，
 * 因此 AI 降级时仍可排障。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { fetchKbHealth } from '@/api/kb'
import { fetchTokenUsage, fetchToolLogs } from '@/api/admin'
import AppEmpty from '@/components/common/AppEmpty.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { formatDateTime, formatMoney, prettyJson } from '@/lib/format'
import { emptyPage, type PageResult } from '@/types/api'
import type { KbHealth, TokenUsageRow, ToolInvocationLog } from '@/types/kb'

const activeTab = ref('tools')

// ---------------------------------------------------------------------------
// 工具调用日志
// ---------------------------------------------------------------------------

const logLoading = ref(false)
const logs = ref<PageResult<ToolInvocationLog>>(emptyPage<ToolInvocationLog>(1, 20))
const logFilters = reactive({
  toolName: '',
  success: '' as '' | '1' | '0',
})

const toolNameOptions = ref<string[]>([])

async function loadLogs(): Promise<void> {
  logLoading.value = true
  try {
    logs.value = await fetchToolLogs({
      pageNum: logs.value.pageNum,
      pageSize: logs.value.pageSize,
      toolName: logFilters.toolName,
      success: logFilters.success === '' ? null : Number(logFilters.success),
    })
    // 用当前页数据补充工具名下拉，避免额外接口
    const names = new Set(toolNameOptions.value)
    logs.value.list.forEach((log) => names.add(log.toolName))
    toolNameOptions.value = Array.from(names).sort()
  } catch {
    // 拦截器已提示
  } finally {
    logLoading.value = false
  }
}

async function handleLogSearch(): Promise<void> {
  logs.value.pageNum = 1
  await loadLogs()
}

async function handleLogPageChange(payload: { page: number; pageSize: number }): Promise<void> {
  logs.value.pageNum = payload.page
  logs.value.pageSize = payload.pageSize
  await loadLogs()
}

function argsText(log: ToolInvocationLog): string {
  return prettyJson(log.argsJson)
}

// ---------------------------------------------------------------------------
// token 用量
// ---------------------------------------------------------------------------

const usageLoading = ref(false)
const usageRows = ref<TokenUsageRow[]>([])
const usageFilters = reactive({
  from: '',
  to: '',
  userId: null as number | null,
})

const usageTotals = computed(() => {
  const total = usageRows.value.reduce((sum, row) => sum + (row.totalTokens ?? 0), 0)
  const calls = usageRows.value.reduce((sum, row) => sum + (row.calls ?? 0), 0)
  const cost = usageRows.value.reduce((sum, row) => sum + Number(row.cost ?? 0), 0)
  return { total, calls, cost }
})

function initDateRange(): void {
  const pad = (n: number) => String(n).padStart(2, '0')
  const fmt = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
  const today = new Date()
  usageFilters.to = fmt(today)
  usageFilters.from = fmt(new Date(today.getTime() - 29 * 24 * 60 * 60 * 1000))
}

async function loadUsage(): Promise<void> {
  if (!usageFilters.from || !usageFilters.to) {
    initDateRange()
  }
  usageLoading.value = true
  try {
    usageRows.value = await fetchTokenUsage({
      from: usageFilters.from,
      to: usageFilters.to,
      userId: usageFilters.userId,
    })
  } catch {
    usageRows.value = []
  } finally {
    usageLoading.value = false
  }
}

// ---------------------------------------------------------------------------
// 探活
// ---------------------------------------------------------------------------

const healthLoading = ref(false)
const health = ref<KbHealth | null>(null)

async function loadHealth(): Promise<void> {
  healthLoading.value = true
  try {
    health.value = await fetchKbHealth()
  } catch {
    health.value = null
  } finally {
    healthLoading.value = false
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([loadLogs(), loadUsage(), loadHealth()])
}

function healthEntries(): { label: string; value: string }[] {
  if (!health.value) return []
  return Object.entries(health.value)
    .filter(([key]) => key !== 'overall')
    .map(([key, value]) => ({ label: key, value: String(value) }))
}

function valueType(value: string): 'success' | 'danger' | 'info' | 'warning' {
  if (value.startsWith('DOWN')) return 'danger'
  if (value.startsWith('DISABLED')) return 'info'
  if (value.startsWith('OK') || value === 'true') return 'success'
  return 'info'
}

onMounted(async () => {
  initDateRange()
  await Promise.all([loadLogs(), loadUsage(), loadHealth()])
})
</script>

<template>
  <div>
    <PageHeader title="AI 观测" subtitle="工具调用日志、token 用量与依赖探活（需要 observe:read 权限）">
      <template #actions>
        <el-button
          :loading="logLoading || usageLoading || healthLoading"
          @click="refreshAll"
        >
          全部刷新
        </el-button>
      </template>
    </PageHeader>

    <section class="app-card-pad">
      <el-tabs v-model="activeTab">
        <!-- 工具调用日志 -->
        <el-tab-pane label="工具调用日志" name="tools">
          <div class="flex flex-wrap items-center gap-2 mb-3">
            <el-select
              v-model="logFilters.toolName"
              placeholder="全部工具"
              clearable
              filterable
              allow-create
              class="w-52"
              @change="handleLogSearch"
            >
              <el-option v-for="name in toolNameOptions" :key="name" :label="name" :value="name" />
            </el-select>
            <el-select v-model="logFilters.success" placeholder="全部结果" class="w-36" @change="handleLogSearch">
              <el-option label="全部结果" value="" />
              <el-option label="成功" value="1" />
              <el-option label="失败" value="0" />
            </el-select>
            <el-button :loading="logLoading" @click="handleLogSearch">查询</el-button>
            <span class="ml-auto text-sm text-gray-500">共 {{ logs.total }} 条调用记录</span>
          </div>

          <el-skeleton v-if="logLoading" :rows="6" animated />
          <AppEmpty v-else-if="!logs.list.length" description="暂无工具调用日志" compact />
          <template v-else>
            <el-table :data="logs.list" size="small" stripe>
              <el-table-column prop="id" label="ID" width="80" />
              <el-table-column prop="toolName" label="工具名" width="150" />
              <el-table-column label="结果" width="90">
                <template #default="{ row }">
                  <el-tag size="small" :type="row.success === 1 ? 'success' : 'danger'" effect="plain">
                    {{ row.success === 1 ? '成功' : '失败' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="耗时" width="100">
                <template #default="{ row }">{{ row.durationMs ? `${row.durationMs} ms` : '--' }}</template>
              </el-table-column>
              <el-table-column prop="roundIndex" label="轮次" width="80" />
              <el-table-column prop="userId" label="用户" width="90" />
              <el-table-column prop="sessionId" label="会话" width="90" />
              <el-table-column label="调用时间" width="170">
                <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
              </el-table-column>
              <el-table-column label="入参 / 结果" min-width="260">
                <template #default="{ row }">
                  <el-popover placement="left" :width="560" trigger="click">
                    <template #reference>
                      <el-button link type="primary" size="small">查看详情</el-button>
                    </template>
                    <div class="space-y-2">
                      <div>
                        <div class="text-xs font-medium text-gray-500 mb-1">入参（已脱敏）</div>
                        <pre class="text-xs bg-gray-50 rounded p-2 max-h-48 overflow-auto whitespace-pre-wrap break-all">{{ argsText(row) || '（空）' }}</pre>
                      </div>
                      <div>
                        <div class="text-xs font-medium text-gray-500 mb-1">出参摘要</div>
                        <pre class="text-xs bg-gray-50 rounded p-2 max-h-48 overflow-auto whitespace-pre-wrap break-all">{{ row.resultDigest || '（空）' }}</pre>
                      </div>
                      <div v-if="row.errorMsg" class="text-xs text-red-500">
                        错误：{{ row.errorMsg }}
                      </div>
                      <div class="text-xs text-gray-400">
                        conversationId：{{ row.conversationId || '--' }}
                      </div>
                    </div>
                  </el-popover>
                </template>
              </el-table-column>
            </el-table>

            <AppPagination
              :page="logs.pageNum"
              :page-size="logs.pageSize"
              :total="logs.total"
              :page-sizes="[20, 50, 100]"
              @change="handleLogPageChange"
            />
          </template>
        </el-tab-pane>

        <!-- token 用量 -->
        <el-tab-pane label="token 用量" name="usage">
          <div class="flex flex-wrap items-center gap-2 mb-3">
            <el-date-picker
              v-model="usageFilters.from"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="开始日期"
              class="w-44"
            />
            <el-date-picker
              v-model="usageFilters.to"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="结束日期"
              class="w-44"
            />
            <el-input-number
              v-model="usageFilters.userId"
              :min="1"
              :controls="false"
              placeholder="用户 ID（可选）"
              class="w-40"
            />
            <el-button type="primary" :loading="usageLoading" @click="loadUsage">查询</el-button>
          </div>

          <div class="grid grid-cols-3 gap-3 mb-3">
            <div class="bg-gray-50 rounded-md p-3">
              <div class="text-sm text-gray-500">总 tokens</div>
              <div class="text-xl font-semibold">{{ usageTotals.total }}</div>
            </div>
            <div class="bg-gray-50 rounded-md p-3">
              <div class="text-sm text-gray-500">调用次数</div>
              <div class="text-xl font-semibold">{{ usageTotals.calls }}</div>
            </div>
            <div class="bg-gray-50 rounded-md p-3">
              <div class="text-sm text-gray-500">预估成本</div>
              <div class="text-xl font-semibold">{{ formatMoney(usageTotals.cost) }}</div>
            </div>
          </div>

          <el-skeleton v-if="usageLoading" :rows="5" animated />
          <AppEmpty v-else-if="!usageRows.length" description="所选区间暂无 token 用量数据" compact />
          <el-table v-else :data="usageRows" size="small" stripe max-height="520">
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
        </el-tab-pane>

        <!-- 依赖探活 -->
        <el-tab-pane label="依赖探活" name="health">
          <div class="flex items-center gap-2 mb-3">
            <el-button :loading="healthLoading" @click="loadHealth">重新探活</el-button>
            <el-tag v-if="health" :type="health.overall === 'UP' ? 'success' : 'danger'" effect="plain">
              整体 {{ health.overall }}
            </el-tag>
          </div>

          <el-skeleton v-if="healthLoading && !health" :rows="5" animated />
          <AppEmpty v-else-if="!health" description="探活数据获取失败" compact />
          <div v-else class="grid md:grid-cols-2 gap-3">
            <div
              v-for="entry in healthEntries()"
              :key="entry.label"
              class="border border-gray-100 rounded-md p-3"
            >
              <div class="text-xs text-gray-400">{{ entry.label }}</div>
              <div class="mt-1">
                <el-tag :type="valueType(entry.value)" size="small" effect="plain">
                  {{ entry.value }}
                </el-tag>
              </div>
            </div>
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>
  </div>
</template>
