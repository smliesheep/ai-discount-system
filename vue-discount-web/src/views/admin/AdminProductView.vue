<script setup lang="ts">
/**
 * 商品管理：列表 / 新增 / 修改 / 删除（权限 product:write）。
 *
 * <p>新增走 {@code POST /api/admin/product}，修改走 {@code PUT /api/admin/product/{id}}，
 * 删除为逻辑删除。列表复用公开的 {@code /api/product/list} 分页接口。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createProduct,
  deleteProduct,
  fetchAdminProductDetail,
  fetchAdminProducts,
  updateProduct,
} from '@/api/admin'
import { fetchCategoryTree } from '@/api/product'
import AppEmpty from '@/components/common/AppEmpty.vue'
import AppPagination from '@/components/common/AppPagination.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { openConfirmDialog, showAppToast } from '@/lib/dialog'
import { formatMoney, toAmount } from '@/lib/format'
import { emptyPage, type PageResult } from '@/types/api'
import type { ProductBrief, ProductCategory } from '@/types/product'

const loading = ref(false)
const saving = ref(false)
const deletingId = ref<number | null>(null)

const page = ref<PageResult<ProductBrief>>(emptyPage<ProductBrief>(1, 10))
const categories = ref<ProductCategory[]>([])
const keyword = ref('')

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const formRef = ref<FormInstance>()

const form = reactive({
  id: null as number | null,
  title: '',
  categoryId: null as number | null,
  brand: '',
  origin: '',
  description: '',
  imageUrl: '',
  price: 0,
  stock: 0,
  status: 1,
  tags: '',
  specJson: '',
})

const rules: FormRules = {
  title: [
    { required: true, message: '请输入商品标题', trigger: 'blur' },
    { max: 255, message: '长度不能超过 255', trigger: 'blur' },
  ],
  categoryId: [{ required: true, message: '请选择类目', trigger: 'change' }],
  price: [{ required: true, message: '请输入价格', trigger: 'blur' }],
  stock: [{ required: true, message: '请输入库存', trigger: 'blur' }],
}

const categoryOptions = computed(() => {
  const options: { label: string; value: number }[] = []
  for (const parent of categories.value) {
    for (const child of parent.children ?? []) {
      options.push({ label: `${parent.name} / ${child.name}`, value: child.id })
    }
    options.push({ label: parent.name, value: parent.id })
  }
  return options
})

const dialogTitle = computed(() => (dialogMode.value === 'create' ? '新增商品' : '编辑商品'))

async function loadCategories(): Promise<void> {
  try {
    categories.value = await fetchCategoryTree()
  } catch {
    categories.value = []
  }
}

async function loadProducts(): Promise<void> {
  loading.value = true
  try {
    page.value = await fetchAdminProducts({
      pageNum: page.value.pageNum,
      pageSize: page.value.pageSize,
      keyword: keyword.value,
    })
  } catch {
    // 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function handleSearch(): Promise<void> {
  page.value.pageNum = 1
  await loadProducts()
}

async function handlePageChange(payload: { page: number; pageSize: number }): Promise<void> {
  page.value.pageNum = payload.page
  page.value.pageSize = payload.pageSize
  await loadProducts()
}

function resetForm(): void {
  form.id = null
  form.title = ''
  form.categoryId = null
  form.brand = ''
  form.origin = ''
  form.description = ''
  form.imageUrl = ''
  form.price = 0
  form.stock = 0
  form.status = 1
  form.tags = ''
  form.specJson = ''
}

function openCreate(): void {
  dialogMode.value = 'create'
  resetForm()
  dialogVisible.value = true
}

async function openEdit(row: ProductBrief): Promise<void> {
  dialogMode.value = 'edit'
  resetForm()
  dialogVisible.value = true
  try {
    const detail = await fetchAdminProductDetail(row.id)
    form.id = detail.id
    form.title = detail.title ?? ''
    form.categoryId = detail.categoryId ?? null
    form.brand = detail.brand ?? ''
    form.origin = detail.origin ?? ''
    form.description = detail.description ?? ''
    form.imageUrl = detail.imageUrl ?? ''
    form.price = toAmount(detail.price)
    form.stock = detail.stock ?? 0
    form.status = detail.status ?? 1
    form.tags = detail.tags ?? ''
    form.specJson = detail.specJson ?? ''
  } catch {
    dialogVisible.value = false
  }
}

/** 规格 JSON 合法性校验：允许空，非空必须是对象或数组 */
function isSpecJsonValid(text: string): boolean {
  const trimmed = text.trim()
  if (!trimmed) return true
  try {
    const parsed: unknown = JSON.parse(trimmed)
    return typeof parsed === 'object' && parsed !== null
  } catch {
    return false
  }
}

async function handleSubmit(): Promise<void> {
  const formEl = formRef.value
  if (!formEl) return
  const valid = await formEl.validate().catch(() => false)
  if (!valid) return

  if (!isSpecJsonValid(form.specJson)) {
    showAppToast('规格 JSON 格式不正确，需为合法 JSON 对象或数组', 'error')
    return
  }

  const payload = {
    title: form.title.trim(),
    categoryId: form.categoryId,
    brand: form.brand.trim() || undefined,
    origin: form.origin.trim() || undefined,
    description: form.description.trim() || undefined,
    imageUrl: form.imageUrl.trim() || undefined,
    price: Number(form.price),
    stock: Number(form.stock),
    status: Number(form.status),
    tags: form.tags.trim() || undefined,
    specJson: form.specJson.trim() || undefined,
  }

  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      await createProduct(payload)
      showAppToast('商品已创建', 'success')
    } else if (form.id !== null) {
      await updateProduct(form.id, payload)
      showAppToast('商品已更新', 'success')
    }
    dialogVisible.value = false
    await loadProducts()
  } catch {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

async function handleDelete(row: ProductBrief): Promise<void> {
  const ok = await openConfirmDialog({
    title: '删除商品',
    message: `确定删除商品「${row.title}」吗？`,
    detail: '删除为逻辑删除，前台将不再展示该商品。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  deletingId.value = row.id
  try {
    await deleteProduct(row.id)
    showAppToast('商品已删除', 'success')
    await loadProducts()
  } catch {
    // 拦截器已提示
  } finally {
    deletingId.value = null
  }
}

onMounted(async () => {
  await Promise.all([loadCategories(), loadProducts()])
})
</script>

<template>
  <div>
    <PageHeader title="商品管理" subtitle="新增、修改、删除商品（需要 product:write 权限）">
      <template #actions>
        <el-input
          v-model="keyword"
          placeholder="搜索商品标题"
          clearable
          class="w-52"
          @keyup.enter="handleSearch"
        />
        <el-button :loading="loading" @click="handleSearch">查询</el-button>
        <el-button type="primary" @click="openCreate">新增商品</el-button>
      </template>
    </PageHeader>

    <section class="app-card-pad">
      <el-skeleton v-if="loading" :rows="6" animated />
      <AppEmpty v-else-if="!page.list.length" description="暂无商品数据" />
      <el-table v-else :data="page.list" stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
        <el-table-column label="品牌" width="120">
          <template #default="{ row }">{{ row.brand || '--' }}</template>
        </el-table-column>
        <el-table-column label="产地" width="110">
          <template #default="{ row }">{{ row.origin || '--' }}</template>
        </el-table-column>
        <el-table-column label="原价" width="110">
          <template #default="{ row }">{{ formatMoney(row.price) }}</template>
        </el-table-column>
        <el-table-column label="库存" width="90">
          <template #default="{ row }">{{ row.stock ?? 0 }}</template>
        </el-table-column>
        <el-table-column label="标签" min-width="140">
          <template #default="{ row }">
            <span class="text-xs text-gray-500">{{ row.tags || '--' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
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

    <!-- 新增 / 编辑弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="720px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="商品标题" prop="title">
          <el-input v-model="form.title" placeholder="请输入商品标题" />
        </el-form-item>
        <div class="grid md:grid-cols-2 gap-x-4">
          <el-form-item label="类目" prop="categoryId">
            <el-select v-model="form.categoryId" placeholder="请选择类目" class="w-full">
              <el-option
                v-for="option in categoryOptions"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="品牌">
            <el-input v-model="form.brand" placeholder="如：国货" />
          </el-form-item>
          <el-form-item label="产地">
            <el-input v-model="form.origin" placeholder="如：中国" />
          </el-form-item>
          <el-form-item label="标签">
            <el-input v-model="form.tags" placeholder="逗号分隔，如：保湿,敏感肌" />
          </el-form-item>
          <el-form-item label="原价" prop="price">
            <el-input-number v-model="form.price" :min="0" :precision="2" class="w-full" />
          </el-form-item>
          <el-form-item label="库存" prop="stock">
            <el-input-number v-model="form.stock" :min="0" class="w-full" />
          </el-form-item>
          <el-form-item label="状态">
            <el-radio-group v-model="form.status">
              <el-radio :value="1">上架</el-radio>
              <el-radio :value="0">下架</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="图片地址">
            <el-input v-model="form.imageUrl" placeholder="https://..." />
          </el-form-item>
        </div>
        <el-form-item label="描述">
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="商品描述" />
        </el-form-item>
        <el-form-item label="规格 JSON">
          <el-input
            v-model="form.specJson"
            type="textarea"
            :rows="3"
            placeholder='如：[{"name":"净含量","value":"50ml"}]'
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="handleSubmit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
