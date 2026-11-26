<script setup lang="ts">
/**
 * 优惠规则管理：列表 + 新增 / 修改（权限 promotion:write）。
 *
 * <p>注意后端只提供 {@code POST /api/admin/promotion} 与
 * {@code PUT /api/admin/promotion/{id}}，没有删除接口，因此这里不提供删除按钮，
 * 停用规则请把「状态」改为停用。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { createPromotionRule, updatePromotionRule } from '@/api/admin'
import { calcPromotion, fetchPromotionRules } from '@/api/coupon'
import AppEmpty from '@/components/common/AppEmpty.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { showAppToast } from '@/lib/dialog'
import { formatDateTime, toAmount } from '@/lib/format'
import { emptyPage, type PageResult } from '@/types/api'
import {
  PROMOTION_TYPE_LABEL,
  type PromotionCalcResult,
  type PromotionRule,
  type PromotionRulePayload,
  type PromotionType,
} from '@/types/coupon'

const loading = ref(false)
const saving = ref(false)
const page = ref<PageResult<PromotionRule>>(emptyPage<PromotionRule>(1, 10))

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const formRef = ref<FormInstance>()

/** 试算面板 */
const simItems = reactive<{ name: string; amount: number }[]>([{ name: '示例商品', amount: 199 }])
const simResult = ref<PromotionCalcResult | null>(null)
const simLoading = ref(false)

const form = reactive({
  id: null as number | null,
  name: '',
  type: 'FULL_REDUCE' as PromotionType,
  threshold: 0,
  discountValue: 0,
  stackable: 1,
  priority: 10,
  scopeJson: '',
  status: 1,
})

const rules: FormRules = {
  name: [
    { required: true, message: '请输入规则名称', trigger: 'blur' },
    { max: 128, message: '长度不能超过 128', trigger: 'blur' },
  ],
  type: [{ required: true, message: '请选择规则类型', trigger: 'change' }],
  discountValue: [{ required: true, message: '请输入优惠值', trigger: 'blur' }],
}

const typeOptions = Object.entries(PROMOTION_TYPE_LABEL).map(([value, label]) => ({ value, label }))

const dialogTitle = computed(() => (dialogMode.value === 'create' ? '新增优惠规则' : '编辑优惠规则'))

/** 折扣类型时提示取值含义 */
const discountHint = computed(() =>
  form.type === 'DISCOUNT'
    ? '折扣率请填小数，如 0.80 表示 8 折'
    : '满减 / 立减请直接填减免金额，如 50 表示减 50 元',
)

async function loadRules(): Promise<void> {
  loading.value = true
  try {
    page.value = await fetchPromotionRules({
      pageNum: page.value.pageNum,
      pageSize: page.value.pageSize,
    })
  } catch {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function handlePageChange(payload: { page: number; pageSize: number }): Promise<void> {
  page.value.pageNum = payload.page
  page.value.pageSize = payload.pageSize
  await loadRules()
}

function resetForm(): void {
  form.id = null
  form.name = ''
  form.type = 'FULL_REDUCE'
  form.threshold = 0
  form.discountValue = 0
  form.stackable = 1
  form.priority = 10
  form.scopeJson = ''
  form.status = 1
}

function openCreate(): void {
  dialogMode.value = 'create'
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: PromotionRule): void {
  dialogMode.value = 'edit'
  form.id = row.id
  form.name = row.name ?? ''
  form.type = (row.type as PromotionType) ?? 'FULL_REDUCE'
  form.threshold = toAmount(row.threshold)
  form.discountValue = toAmount(row.discountValue)
  form.stackable = row.stackable ?? 1
  form.priority = row.priority ?? 10
  form.scopeJson = row.scopeJson ?? ''
  form.status = row.status ?? 1
  dialogVisible.value = true
}

function buildPayload(): PromotionRulePayload {
  return {
    name: form.name.trim(),
    type: form.type,
    threshold: Number(form.threshold ?? 0),
    discountValue: Number(form.discountValue ?? 0),
    stackable: Number(form.stackable),
    priority: Number(form.priority),
    scopeJson: form.scopeJson.trim() || undefined,
    status: Number(form.status),
  }
}

async function handleSubmit(): Promise<void> {
  const formEl = formRef.value
  if (!formEl) return
  const valid = await formEl.validate().catch(() => false)
  if (!valid) return

  const payload = buildPayload()
  const discount = payload.discountValue ?? 0
  if (payload.type === 'DISCOUNT' && (discount <= 0 || discount > 1)) {
    showAppToast('折扣率需在 0 到 1 之间（如 0.80）', 'error')
    return
  }

  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      await createPromotionRule(payload)
      showAppToast('优惠规则已创建', 'success')
    } else if (form.id !== null) {
      await updatePromotionRule(form.id, payload)
      showAppToast('优惠规则已更新', 'success')
    }
    dialogVisible.value = false
    await loadRules()
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

// ---------------------------------------------------------------------------
// 试算（与前台 / AI 工具共用 /api/coupon/calc）
// ---------------------------------------------------------------------------

function addSimItem(): void {
  simItems.push({ name: `商品 ${simItems.length + 1}`, amount: 0 })
}

function removeSimItem(index: number): void {
  if (simItems.length <= 1) {
    showAppToast('至少保留一个商品条目', 'warning')
    return
  }
  simItems.splice(index, 1)
}

async function handleSimulate(): Promise<void> {
  const items = simItems
    .filter((item) => item.amount > 0)
    .map((item) => ({ name: item.name || '未命名商品', amount: Number(item.amount) }))
  if (!items.length) {
    showAppToast('请至少填写一个大于 0 的金额', 'warning')
    return
  }
  simLoading.value = true
  try {
    simResult.value = await calcPromotion({ items, ruleIds: [] })
  } catch {
    simResult.value = null
  } finally {
    simLoading.value = false
  }
}

onMounted(loadRules)
</script>

<template>
  <div>
    <PageHeader title="优惠规则" subtitle="维护满减 / 折扣 / 立减规则，前后台与 AI 助手共用同一套算法">
      <template #actions>
        <el-button :loading="loading" @click="loadRules">刷新</el-button>
        <el-button type="primary" @click="openCreate">新增规则</el-button>
      </template>
    </PageHeader>

    <div class="grid xl:grid-cols-3 gap-4">
      <!-- 规则列表 -->
      <section class="app-card-pad xl:col-span-2">
        <el-skeleton v-if="loading" :rows="5" animated />
        <AppEmpty v-else-if="!page.list.length" description="暂无优惠规则" />
        <el-table v-else :data="page.list" stripe>
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="name" label="规则名称" min-width="150" show-overflow-tooltip />
          <el-table-column label="类型" width="100">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">
                {{ PROMOTION_TYPE_LABEL[row.type] ?? row.type }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="threshold" label="门槛" width="90" />
          <el-table-column prop="discountValue" label="优惠值" width="90" />
          <el-table-column label="可叠加" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="row.stackable === 1 ? 'success' : 'info'" effect="plain">
                {{ row.stackable === 1 ? '是' : '否' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="priority" label="优先级" width="90" />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === 1 ? 'success' : 'danger'" effect="plain">
                {{ row.status === 1 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="生效区间" min-width="200">
            <template #default="{ row }">
              <span class="text-xs text-gray-500">
                {{ formatDateTime(row.effectiveFrom) }} ~ {{ formatDateTime(row.effectiveTo) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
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

      <!-- 试算面板 -->
      <section class="app-card-pad h-fit">
        <h3 class="app-section-title mb-3">优惠试算</h3>
        <p class="text-xs text-gray-400 mb-3">
          调用 <code>POST /api/coupon/calc</code>，与 AI 助手使用同一套计算逻辑。
        </p>

        <div class="space-y-2">
          <div v-for="(item, index) in simItems" :key="index" class="flex gap-2 items-center">
            <el-input v-model="item.name" placeholder="商品名" class="flex-1" />
            <el-input-number v-model="item.amount" :min="0" :precision="2" class="w-32" />
            <el-button link type="danger" size="small" @click="removeSimItem(index)">删除</el-button>
          </div>
        </div>

        <div class="flex gap-2 mt-3">
          <el-button size="small" @click="addSimItem">添加商品</el-button>
          <el-button type="primary" size="small" :loading="simLoading" @click="handleSimulate">
            计算最优优惠
          </el-button>
        </div>

        <div v-if="simResult" class="mt-4 border-t border-gray-100 pt-3 text-sm space-y-1">
          <div class="flex justify-between">
            <span class="text-gray-500">优惠前</span>
            <span>{{ simResult.originalAmount }}</span>
          </div>
          <div class="flex justify-between">
            <span class="text-gray-500">优惠金额</span>
            <span class="text-red-600">-{{ simResult.discountAmount }}</span>
          </div>
          <div class="flex justify-between font-medium">
            <span>实付</span>
            <span class="app-price">{{ simResult.finalAmount }}</span>
          </div>
          <div class="text-xs text-gray-500">方案：{{ simResult.bestPlan || '无可用优惠' }}</div>
          <ol v-if="simResult.steps.length" class="text-xs text-gray-600 list-decimal list-inside space-y-0.5">
            <li v-for="(step, index) in simResult.steps" :key="index">{{ step }}</li>
          </ol>
        </div>
      </section>
    </div>

    <!-- 新增 / 编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="640px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="规则名称" prop="name">
          <el-input v-model="form.name" placeholder="如：满 300 减 50" />
        </el-form-item>
        <el-form-item label="规则类型" prop="type">
          <el-radio-group v-model="form.type">
            <el-radio v-for="option in typeOptions" :key="option.value" :value="option.value">
              {{ option.label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="门槛金额">
          <el-input-number v-model="form.threshold" :min="0" :precision="2" class="w-full" />
        </el-form-item>
        <el-form-item label="优惠值" prop="discountValue">
          <el-input-number v-model="form.discountValue" :min="0" :precision="2" class="w-full" />
          <div class="text-xs text-gray-400 mt-1">{{ discountHint }}</div>
        </el-form-item>
        <el-form-item label="可叠加">
          <el-radio-group v-model="form.stackable">
            <el-radio :value="1">可与其他券叠加</el-radio>
            <el-radio :value="0">不可叠加</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="优先级">
          <el-input-number v-model="form.priority" :min="0" class="w-full" />
          <div class="text-xs text-gray-400 mt-1">数值小者先参与计算</div>
        </el-form-item>
        <el-form-item label="适用范围">
          <el-input
            v-model="form.scopeJson"
            type="textarea"
            :rows="2"
            placeholder='可选，JSON 字符串，如 {"categoryIds":[1,2],"origin":"中国"}'
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
