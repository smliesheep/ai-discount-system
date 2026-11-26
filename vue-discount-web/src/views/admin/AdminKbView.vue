<script setup lang="ts">
/**
 * 知识库管理：文档列表（筛选/分页）+ 新建 / 编辑 / 删除 + 分块查看 + 触发 ETL。
 *
 * <p>接口：{@code /api/ai/kb/documents} 系列。ETL 触发为 {@code POST /api/ai/kb/etl/run}，
 * 需要的权限码是 {@code etl:run}。
 */
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  createKbDocument,
  deleteKbDocument,
  fetchKbChunks,
  fetchKbDocuments,
  fetchKbHealth,
  runEtl,
  updateKbDocument,
} from '@/api/kb'
import AppEmpty from '@/components/common/AppEmpty.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { formatDateTime, truncate } from '@/lib/format'
import { emptyPage, type PageResult } from '@/types/api'
import {
  DOC_TYPE_LABEL,
  DOC_TYPE_OPTIONS,
  EMBED_STATUS_LABEL,
  type EtlRunResult,
  type KbChunk,
  type KbDocument,
  type KbHealth,
} from '@/types/kb'

const router = useRouter()

const loading = ref(false)
const saving = ref(false)
const deletingId = ref<number | null>(null)
const etlRunning = ref(false)
const etlResult = ref<EtlRunResult | null>(null)
const health = ref<KbHealth | null>(null)

const page = ref<PageResult<KbDocument>>(emptyPage<KbDocument>(1, 10))
const filters = reactive({ docType: '', keyword: '' })

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const form = reactive({
  id: null as number | null,
  title: '',
  docType: 'MANUAL',
  content: '',
  effectiveTo: '',
})

/** 分块抽屉 */
const chunksVisible = ref(false)
const chunksLoading = ref(false)
const chunks = ref<KbChunk[]>([])
const chunksTitle = ref('')

async function loadDocuments(): Promise<void> {
  loading.value = true
  try {
    page.value = await fetchKbDocuments({
      pageNum: page.value.pageNum,
      pageSize: page.value.pageSize,
      docType: filters.docType,
      keyword: filters.keyword,
    })
  } catch {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function loadHealth(): Promise<void> {
  try {
    health.value = await fetchKbHealth()
  } catch {
    health.value = null
  }
}

async function handleSearch(): Promise<void> {
  page.value.pageNum = 1
  await loadDocuments()
}

async function handlePageChange(payload: { page: number; pageSize: number }): Promise<void> {
  page.value.pageNum = payload.page
  page.value.pageSize = payload.pageSize
  await loadDocuments()
}

function openCreate(): void {
  dialogMode.value = 'create'
  form.id = null
  form.title = ''
  form.docType = 'MANUAL'
  form.content = ''
  form.effectiveTo = ''
  dialogVisible.value = true
}

function openEdit(row: KbDocument): void {
  dialogMode.value = 'edit'
  form.id = row.id
  form.title = row.title ?? ''
  form.docType = row.docType ?? 'MANUAL'
  form.content = row.content ?? ''
  form.effectiveTo = row.effectiveTo ?? ''
  dialogVisible.value = true
}

async function handleSave(): Promise<void> {
  if (!form.title.trim()) {
    showAppToast('请输入文档标题', 'warning')
    return
  }
  if (!form.content.trim()) {
    showAppToast('请输入文档内容', 'warning')
    return
  }

  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      const id = await createKbDocument({
        title: form.title.trim(),
        docType: form.docType,
        content: form.content,
        effectiveTo: form.effectiveTo || null,
      })
      showAppToast(`文档已创建（ID ${id}），可触发 ETL 进行向量化`, 'success')
    } else if (form.id !== null) {
      await updateKbDocument(form.id, { title: form.title.trim(), content: form.content })
      showAppToast('文档已更新，版本号 +1，ETL 时会重新向量化', 'success')
    }
    dialogVisible.value = false
    await loadDocuments()
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

async function handleDelete(row: KbDocument): Promise<void> {
  const ok = await openConfirmDialog({
    title: '删除知识文档',
    message: `确定删除文档「${row.title}」吗？`,
    detail: '将级联删除该文档的分块与向量数据，操作不可恢复。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  deletingId.value = row.id
  try {
    await deleteKbDocument(row.id)
    showAppToast('文档已删除', 'success')
    await loadDocuments()
  } catch {
    // 拦截器已提示
  } finally {
    deletingId.value = null
  }
}

async function handleViewChunks(row: KbDocument): Promise<void> {
  chunksTitle.value = `${row.title}（共 ${row.chunkCount ?? 0} 个分块）`
  chunksVisible.value = true
  chunksLoading.value = true
  chunks.value = []
  try {
    chunks.value = await fetchKbChunks(row.id)
  } catch {
    chunks.value = []
  } finally {
    chunksLoading.value = false
  }
}

async function handleRunEtl(type: 'FULL' | 'INCREMENTAL'): Promise<void> {
  const ok = await openConfirmDialog({
    title: type === 'FULL' ? '全量重建向量库' : '增量更新向量库',
    message:
      type === 'FULL'
        ? '全量 ETL 会重建全部知识文档与向量，耗时较长，确定执行吗？'
        : '增量 ETL 只处理水位之后发生变化的文档，确定执行吗？',
    detail: '执行结果会记录在 ETL 任务历史中，可前往「ETL 任务」页面查看。',
    confirmText: '开始执行',
    type: 'warning',
  })
  if (!ok) return

  etlRunning.value = true
  etlResult.value = null
  try {
    etlResult.value = await runEtl(type)
    showAppToast('ETL 已触发', 'success')
    await Promise.all([loadDocuments(), loadHealth()])
  } catch {
    // 拦截器已提示（A0600 ETL 服务未启用等）
  } finally {
    etlRunning.value = false
  }
}

/** ETL 返回结果转可读行 */
function etlResultRows(): { label: string; value: string }[] {
  const result = etlResult.value
  if (!result) return []
  const rows: { label: string; value: string }[] = []
  const push = (label: string, value: unknown) => {
    if (value !== undefined && value !== null && value !== '') {
      rows.push({ label, value: String(value) })
    }
  }
  push('任务 ID', result.jobId)
  push('任务类型', result.jobType)
  push('文档总数', result.docTotal)
  push('新增文档', result.docInserted)
  push('更新文档', result.docUpdated)
  push('分块总数', result.chunkTotal)
  push('向量化条数', result.vectorized)
  push('说明', result.note)
  return rows
}

onMounted(async () => {
  await Promise.all([loadDocuments(), loadHealth()])
})
</script>

<template>
  <div>
    <PageHeader title="知识库管理" subtitle="维护 RAG 知识文档，并触发向量化 ETL">
      <template #actions>
        <el-button :loading="loading" @click="loadDocuments">刷新</el-button>
        <el-button @click="router.push('/admin/etl')">ETL 任务历史</el-button>
        <el-button type="primary" @click="openCreate">新建文档</el-button>
      </template>
    </PageHeader>

    <!-- 健康状态 + ETL 操作 -->
    <section class="grid lg:grid-cols-3 gap-4 mb-4">
      <div class="app-card-pad lg:col-span-2">
        <h3 class="app-section-title mb-2">RAG 依赖状态</h3>
        <div v-if="!health" class="text-sm text-gray-400">探活信息获取失败</div>
        <div v-else class="flex flex-wrap gap-2 text-sm">
          <el-tag :type="health.overall === 'UP' ? 'success' : 'danger'" effect="plain">
            整体 {{ health.overall }}
          </el-tag>
          <el-tag effect="plain">向量条数 {{ health.vectorCount }}</el-tag>
          <el-tag effect="plain">维度 {{ health.dimension }}</el-tag>
          <el-tag effect="plain">Embedding {{ health.embeddingProvider }}</el-tag>
          <el-tag effect="plain">Chat {{ health.chatProvider }}</el-tag>
          <el-tag :type="health.ragEnabled ? 'success' : 'info'" effect="plain">
            RAG {{ health.ragEnabled ? '已启用' : '未启用' }}
          </el-tag>
          <el-tag effect="plain">缓存 {{ health.cacheBackend }}</el-tag>
        </div>
        <p class="text-xs text-gray-400 mt-2">
          {{ health?.pgvector ?? '' }}
        </p>
      </div>

      <div class="app-card-pad">
        <h3 class="app-section-title mb-2">触发 ETL</h3>
        <p class="text-xs text-gray-400 mb-3">
          需要 <code>etl:run</code> 权限。全量重建耗时较长，建议在低峰期执行。
        </p>
        <div class="flex flex-col gap-2">
          <el-button type="primary" :loading="etlRunning" @click="handleRunEtl('INCREMENTAL')">
            增量更新（INCREMENTAL）
          </el-button>
          <el-button :loading="etlRunning" @click="handleRunEtl('FULL')">
            全量重建（FULL）
          </el-button>
        </div>
      </div>
    </section>

    <!-- 最近一次 ETL 结果 -->
    <section v-if="etlResultRows().length" class="app-card-pad mb-4">
      <h3 class="app-section-title mb-2">最近一次 ETL 执行结果</h3>
      <el-descriptions :column="4" border size="small">
        <el-descriptions-item
          v-for="row in etlResultRows()"
          :key="row.label"
          :label="row.label"
        >
          {{ row.value }}
        </el-descriptions-item>
      </el-descriptions>
    </section>

    <!-- 文档列表 -->
    <section class="app-card-pad">
      <div class="flex flex-wrap items-center gap-2 mb-3">
        <el-input
          v-model="filters.keyword"
          placeholder="搜索标题或内容关键词"
          clearable
          class="w-60"
          @keyup.enter="handleSearch"
        />
        <el-select v-model="filters.docType" placeholder="全部类型" clearable class="w-40" @change="handleSearch">
          <el-option
            v-for="option in DOC_TYPE_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-button :loading="loading" @click="handleSearch">查询</el-button>
      </div>

      <el-skeleton v-if="loading" :rows="5" animated />
      <AppEmpty v-else-if="!page.list.length" description="暂无知识文档">
        <el-button type="primary" @click="openCreate">新建文档</el-button>
      </AppEmpty>
      <el-table v-else :data="page.list" stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />
        <el-table-column label="类型" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">
              {{ DOC_TYPE_LABEL[row.docType] ?? row.docType }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="110">
          <template #default="{ row }">
            {{ row.sourceType === 'MYSQL_ETL' ? 'ETL 抽取' : (row.sourceType ?? '人工录入') }}
          </template>
        </el-table-column>
        <el-table-column label="内容摘要" min-width="200">
          <template #default="{ row }">
            <span class="text-xs text-gray-500">{{ truncate(row.content, 60) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="version" label="版本" width="80" />
        <el-table-column prop="chunkCount" label="分块" width="80" />
        <el-table-column label="向量化" width="110">
          <template #default="{ row }">
            <el-tag
              size="small"
              :type="row.embedStatus === 'SUCCESS' ? 'success' : row.embedStatus === 'FAILED' ? 'danger' : 'info'"
              effect="plain"
            >
              {{ EMBED_STATUS_LABEL[row.embedStatus ?? ''] ?? (row.embedStatus ?? '--') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.updateTime ?? row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="handleViewChunks(row)">分块</el-button>
            <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
            <el-button
              link
              type="danger"
              size="small"
              :loading="deletingId === row.id"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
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

    <!-- 新建 / 编辑弹窗 -->
    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新建知识文档' : '编辑知识文档'"
      width="760px"
      destroy-on-close
    >
      <el-form :model="form" label-width="96px">
        <el-form-item label="文档标题">
          <el-input v-model="form.title" placeholder="如：满减与折扣叠加规则说明" />
        </el-form-item>
        <el-form-item v-if="dialogMode === 'create'" label="文档类型">
          <el-select v-model="form.docType" class="w-full">
            <el-option
              v-for="option in DOC_TYPE_OPTIONS"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="dialogMode === 'create'" label="生效截止">
          <el-date-picker
            v-model="form.effectiveTo"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="可选，留空表示长期有效"
            class="w-full"
          />
        </el-form-item>
        <el-form-item label="文档内容">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="12"
            placeholder="填写规则说明正文，ETL 时会切分为知识分块并向量化"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>

    <!-- 分块抽屉 -->
    <el-drawer v-model="chunksVisible" :title="chunksTitle" size="46%">
      <el-skeleton v-if="chunksLoading" :rows="6" animated />
      <AppEmpty v-else-if="!chunks.length" description="该文档暂无分块（可触发 ETL 生成）" compact />
      <div v-else class="space-y-3">
        <div v-for="chunk in chunks" :key="chunk.id" class="border border-gray-100 rounded-md p-3">
          <div class="text-xs text-gray-400 mb-1 flex flex-wrap gap-3">
            <span>序号 {{ chunk.chunkIndex ?? '--' }}</span>
            <span>tokens {{ chunk.tokenCount ?? '--' }}</span>
            <span v-if="chunk.vectorId">向量 ID {{ chunk.vectorId }}</span>
          </div>
          <p class="text-sm text-gray-700 whitespace-pre-wrap break-words">{{ chunk.content }}</p>
          <div v-if="chunk.metadata" class="mt-2 text-xs text-gray-400 break-all">
            元信息：{{ chunk.metadata }}
          </div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>
