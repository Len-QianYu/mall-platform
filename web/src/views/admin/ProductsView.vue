<template>
  <div class="page-heading">
    <h1 class="page-title">{{ t('商品管理') }}</h1>
    <ElButton type="primary" @click="openDrawer()">
      <AppIcon name="plus" class="button-icon" aria-hidden="true" />{{ t('新增商品') }}
    </ElButton>
  </div>

  <ElCard shadow="never">
    <!-- 筛选 -->
    <ElForm :model="filter" inline class="filter-form" @submit.prevent="search">
      <ElFormItem :label="t('商品名')">
        <ElInput
          v-model="filter.keyword"
          :placeholder="t('商品名关键字')"
          clearable
          style="width: 14rem"
        >
          <template #prefix><AppIcon name="magnifying-glass" aria-hidden="true" /></template>
        </ElInput>
      </ElFormItem>
      <ElFormItem :label="t('分类')">
        <ElSelect v-model="filter.category" :placeholder="t('全部')" clearable style="width: 10rem">
          <ElOption
            v-for="category in categories"
            :key="category"
            :label="t(category)"
            :value="category"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem :label="t('状态')">
        <ElSelect v-model="filter.status" :placeholder="t('全部')" clearable style="width: 8rem">
          <ElOption :label="t('上架')" :value="1" />
          <ElOption :label="t('下架')" :value="0" />
        </ElSelect>
      </ElFormItem>
      <ElFormItem>
        <ElButton type="primary" native-type="submit">{{ t('查询') }}</ElButton>
        <ElButton @click="resetFilter">{{ t('重置') }}</ElButton>
      </ElFormItem>
    </ElForm>

    <ElTable v-loading="loading" :data="products" border stripe>
      <ElTableColumn prop="id" label="ID" width="80" />
      <ElTableColumn :label="t('商品')" min-width="260">
        <template #default="{ row }">
          <div class="product-cell">
            <ElImage
              v-if="row.mainImage"
              class="product-image"
              :src="assetUrl(row.mainImage)"
              :preview-src-list="[assetUrl(row.mainImage)]"
              preview-teleported
              fit="cover"
            />
            <div v-else class="product-image image-placeholder">
              <AppIcon name="image" aria-hidden="true" />
            </div>
            <div class="product-text">
              <div class="product-name">{{ row.name }}</div>
              <div class="text-secondary product-subtitle">{{ row.subtitle || '-' }}</div>
            </div>
          </div>
        </template>
      </ElTableColumn>
      <ElTableColumn prop="category" :label="t('分类')" width="110" />
      <ElTableColumn :label="t('售价')" width="110">
        <template #default="{ row }">{{ formatMoney(row.price) }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('库存')" width="90">
        <!-- 库存为 0 标红，提醒补货 -->
        <template #default="{ row }">
          <span :class="{ 'stock-empty': row.stock === 0 }">{{ row.stock }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn prop="sales" :label="t('销量')" width="90" />
      <ElTableColumn :label="t('状态')" width="80">
        <template #default="{ row }">
          <ElTag :type="row.status === 1 ? 'success' : 'info'">
            {{ row.status === 1 ? t('上架') : t('下架') }}
          </ElTag>
        </template>
      </ElTableColumn>
      <ElTableColumn :label="t('更新时间')" width="170">
        <template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template>
      </ElTableColumn>
      <ElTableColumn :label="t('操作')" width="180" fixed="right">
        <!-- 表格行是 Element Plus 的 DefaultRow（字段为 any），传给按 Product 声明的函数前先断言 -->
        <template #default="{ row }">
          <ElButton link type="primary" @click="openDrawer(row as Product)">{{
            t('编辑')
          }}</ElButton>
          <ElButton link type="primary" @click="openStockDialog(row as Product)">{{
            t('库存')
          }}</ElButton>
          <ElPopconfirm
            :title="
              row.status === 1
                ? t('下架后用户将看不到该商品，确定下架吗？')
                : t('确定上架该商品吗？')
            "
            :width="220"
            @confirm="toggleStatus(row as Product)"
          >
            <template #reference>
              <ElButton link :type="row.status === 1 ? 'danger' : 'success'">
                {{ row.status === 1 ? t('下架') : t('上架') }}
              </ElButton>
            </template>
          </ElPopconfirm>
        </template>
      </ElTableColumn>
    </ElTable>

    <ElPagination
      v-model:current-page="pagination.currentPage"
      v-model:page-size="pagination.pageSize"
      class="table-pagination"
      :page-sizes="[10, 20, 50]"
      :total="pagination.total"
      layout="total, sizes, prev, pager, next, jumper"
      background
    />
  </ElCard>

  <!-- 新增 / 编辑抽屉 -->
  <ElDrawer
    v-model="drawerVisible"
    :title="form.id === null ? t('新增商品') : t('编辑商品')"
    size="min(520px, 100vw)"
    :close-on-click-modal="!drawerBusy && !imageUploading"
    :close-on-press-escape="!drawerBusy && !imageUploading"
    :show-close="!drawerBusy && !imageUploading"
  >
    <template #header="{ titleId, titleClass }">
      <AdminFormLabel
        :id="titleId"
        :class="titleClass"
        icon="package"
        :label="form.id === null ? t('新增商品') : t('编辑商品')"
      />
    </template>
    <ElForm
      ref="formRef"
      :model="form"
      :rules="rules"
      :label-width="formLabelWidth('112px')"
      :disabled="drawerBusy"
    >
      <ElFormItem :label="t('商品名')" prop="name">
        <template #label><AdminFormLabel icon="package" :label="t('商品名')" /></template>
        <ElInput v-model="form.name" :maxlength="128" show-word-limit class="form-text-input" />
      </ElFormItem>
      <ElFormItem :label="t('副标题')" prop="subtitle">
        <template #label><AdminFormLabel icon="text-align-left" :label="t('副标题')" /></template>
        <ElInput
          v-model="form.subtitle"
          :maxlength="255"
          :placeholder="t('选填，一句话卖点')"
          class="form-text-input"
        />
      </ElFormItem>
      <ElFormItem :label="t('分类')" prop="category">
        <template #label><AdminFormLabel icon="tag" :label="t('分类')" /></template>
        <!-- 可以选已有分类，也可以直接输入新分类 -->
        <ElSelect
          v-model="form.category"
          filterable
          allow-create
          default-first-option
          :placeholder="t('选择或输入分类')"
          class="form-text-input"
        >
          <ElOption
            v-for="category in categories"
            :key="category"
            :label="t(category)"
            :value="category"
          />
        </ElSelect>
      </ElFormItem>
      <ElFormItem :label="t('售价')" prop="price">
        <template #label><AdminFormLabel icon="currency-cny" :label="t('售价')" /></template>
        <ElInputNumber
          v-model="form.price"
          :min="0.01"
          :precision="2"
          controls-position="right"
          class="form-number-input"
        />
        <span class="form-unit">{{ t('元') }}</span>
      </ElFormItem>
      <ElFormItem v-if="form.id === null" :label="t('初始库存')" prop="stock">
        <template #label><AdminFormLabel icon="stack" :label="t('初始库存')" /></template>
        <ElInputNumber
          v-model="form.stock"
          :min="0"
          step-strictly
          controls-position="right"
          class="form-number-input"
        />
      </ElFormItem>
      <ElFormItem v-else :label="t('库存')">
        <template #label><AdminFormLabel icon="stack" :label="t('库存')" /></template>
        <span class="text-secondary">{{ t('请通过商品列表中的“库存”操作补货或减少库存。') }}</span>
      </ElFormItem>
      <ElFormItem :label="t('主图')" prop="mainImage">
        <template #label><AdminFormLabel icon="image" :label="t('主图')" /></template>
        <ImageUploader
          v-model="form.mainImage"
          v-model:uploading="imageUploading"
          type="images"
          :disabled="drawerBusy"
        />
      </ElFormItem>
      <ElFormItem :label="t('商品详情')" prop="description">
        <template #label><AdminFormLabel icon="file-text" :label="t('商品详情')" /></template>
        <ElInput
          v-model="form.description"
          type="textarea"
          :rows="5"
          :placeholder="t('选填')"
          class="form-text-input"
        />
      </ElFormItem>
      <ElFormItem :label="t('状态')" prop="status">
        <template #label><AdminFormLabel icon="power" :label="t('状态')" /></template>
        <ElRadioGroup v-model="form.status">
          <ElRadio :value="1">{{ t('上架') }}</ElRadio>
          <ElRadio :value="0">{{ t('下架') }}</ElRadio>
        </ElRadioGroup>
      </ElFormItem>
    </ElForm>
    <template #footer>
      <div class="product-drawer-actions">
        <ElButton
          v-if="form.id !== null"
          type="danger"
          plain
          :loading="deleting"
          :disabled="saving || imageUploading"
          @click="deleteProduct"
        >
          <AdminFormLabel icon="trash" :label="t('删除商品')" />
        </ElButton>
        <div class="product-drawer-save-actions">
          <ElButton :disabled="drawerBusy || imageUploading" @click="drawerVisible = false">
            <AdminFormLabel icon="x" :label="t('取消')" />
          </ElButton>
          <ElButton
            type="primary"
            :loading="saving"
            :disabled="deleting || imageUploading"
            @click="save"
          >
            <AdminFormLabel icon="check" :label="t('保存')" />
          </ElButton>
        </div>
      </div>
    </template>
  </ElDrawer>

  <ElDialog
    v-model="stockDialogVisible"
    :title="t('调整库存')"
    width="min(440px, 94vw)"
    class="admin-form-dialog"
    align-center
    :close-on-click-modal="!stockSaving"
    :close-on-press-escape="!stockSaving"
    :show-close="!stockSaving"
  >
    <template #header="{ titleId, titleClass }">
      <AdminFormLabel :id="titleId" :class="titleClass" icon="stack" :label="t('调整库存')" />
    </template>
    <p>{{ t('商品名：') }}{{ stockProduct?.name }}</p>
    <p class="stock-preview-summary text-secondary">
      {{ t('当前可用库存：')
      }}<strong class="stock-preview-value" aria-live="polite" aria-atomic="true">{{
        stockPreview
      }}</strong
      >{{ t('。库存变化以提交时为准。') }}
    </p>
    <ElForm :label-width="formLabelWidth('112px')" :disabled="stockSaving">
      <ElFormItem :label="t('操作')">
        <template #label><AdminFormLabel icon="plus-minus" :label="t('操作')" /></template>
        <ElRadioGroup v-model="stockChange.direction">
          <ElRadio :value="1">{{ t('补货') }}</ElRadio>
          <ElRadio :value="-1">{{ t('减少') }}</ElRadio>
        </ElRadioGroup>
      </ElFormItem>
      <ElFormItem :label="t('数量')">
        <template #label><AdminFormLabel icon="stack" :label="t('数量')" /></template>
        <ElInputNumber
          v-model="stockChange.quantity"
          :min="0"
          :max="stockAdjustmentMax"
          step-strictly
          class="form-number-input"
        />
      </ElFormItem>
    </ElForm>
    <template #footer>
      <ElButton :disabled="stockSaving" @click="stockDialogVisible = false">{{
        t('取消')
      }}</ElButton>
      <ElButton
        type="primary"
        :loading="stockSaving"
        :disabled="!stockChange.quantity"
        @click="saveStock"
        >{{ t('确认调整') }}</ElButton
      >
    </template>
  </ElDialog>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import AdminFormLabel from '@/components/admin/AdminFormLabel.vue'
import { t, formLabelWidth } from '@/i18n'
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { isAxiosError } from 'axios'
import {
  ElButton,
  ElCard,
  ElDrawer,
  ElDialog,
  ElForm,
  ElFormItem,
  ElImage,
  ElInput,
  ElInputNumber,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElPagination,
  ElPopconfirm,
  ElRadio,
  ElRadioGroup,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  vLoading,
  type FormInstance,
  type FormRules,
} from 'element-plus'
import request from '@/utils/request'
import type { ApiResult, Pagination, Product } from '@/types/api'
import { assetUrl, formatDateTime, formatMoney } from '@/utils/format'
import ImageUploader from '@/components/ImageUploader.vue'
import { mergeProductCategories } from '@/constants/productCategories'

const loading = ref(false)
const products = ref<Product[]>([])
const categories = ref<string[]>(mergeProductCategories())

// 下拉框清空后值为 undefined，axios 不会把 undefined 参数拼进查询串
const filter = reactive({
  keyword: '',
  category: undefined as string | undefined,
  status: undefined as number | undefined,
})

const pagination = reactive({
  currentPage: 1,
  pageSize: 10,
  total: 0,
})

const fetchProducts = async () => {
  loading.value = true
  try {
    const { data } = await request.get<ApiResult<{ products: Product[]; pagination: Pagination }>>(
      '/admin/product',
      {
        params: {
          page: pagination.currentPage,
          pageSize: pagination.pageSize,
          keyword: filter.keyword.trim() || undefined,
          category: filter.category,
          status: filter.status,
        },
      },
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '加载商品列表失败'))
      return
    }
    products.value = data.payload.products
    pagination.total = data.payload.pagination.total
  } catch {
    ElMessage.error(t('加载商品列表失败'))
  } finally {
    loading.value = false
  }
}

// 分类只用作下拉选项，加载失败不影响商品列表
const fetchCategories = async () => {
  try {
    const { data } = await request.get<ApiResult<{ categories: string[] }>>(
      '/admin/product/categories',
    )
    if (data.status) {
      categories.value = mergeProductCategories(data.payload.categories)
    }
  } catch {
    // 预设玩偶分类仍可选择，表单也可手动输入其他分类。
  }
}

// 翻页、改每页条数时重新查询
watch(() => [pagination.currentPage, pagination.pageSize], fetchProducts, { immediate: true })

onMounted(fetchCategories)

// 按新条件从第一页查；本来就在第一页时 watch 不会触发，直接查
const search = () => {
  if (pagination.currentPage === 1) {
    fetchProducts()
  } else {
    pagination.currentPage = 1
  }
}

const resetFilter = () => {
  filter.keyword = ''
  filter.category = undefined
  filter.status = undefined
  search()
}

const toggleStatus = async (row: Product) => {
  const status = row.status === 1 ? 0 : 1
  try {
    const { data } = await request.post<ApiResult>('/admin/product/status', {
      id: row.id,
      status,
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '操作失败'))
      return
    }
    row.status = status
    ElMessage.success(t(status === 1 ? '已上架' : '已下架'))
  } catch {
    ElMessage.error(t('操作失败'))
  }
}

const stockDialogVisible = ref(false)
const stockSaving = ref(false)
const stockProduct = ref<Product>()
const stockChange = reactive({ direction: 1, quantity: 0 as number | undefined })
const stockPreview = computed(
  () => (stockProduct.value?.stock ?? 0) + stockChange.direction * (stockChange.quantity ?? 0),
)
const stockAdjustmentMax = computed(() =>
  stockChange.direction === -1 ? Math.min(stockProduct.value?.stock ?? 0, 1000000) : 1000000,
)

const openStockDialog = (product: Product) => {
  stockProduct.value = product
  stockChange.direction = 1
  stockChange.quantity = 0
  stockDialogVisible.value = true
}

const saveStock = async () => {
  if (stockSaving.value || !stockProduct.value) return
  if (!stockChange.quantity || !Number.isInteger(stockChange.quantity)) {
    ElMessage.error(t('请输入有效的库存调整数量'))
    return
  }
  stockSaving.value = true
  try {
    const { data } = await request.post<ApiResult>('/admin/product/stock', {
      id: stockProduct.value.id,
      delta: stockChange.direction * stockChange.quantity,
    })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '库存调整失败'))
      return
    }
    ElMessage.success(t('库存已调整'))
    stockDialogVisible.value = false
    await fetchProducts()
  } catch {
    ElMessage.error(t('库存调整失败，请刷新列表确认库存后再操作'))
  } finally {
    stockSaving.value = false
  }
}

// 新增 / 编辑抽屉
const drawerVisible = ref(false)
const saving = ref(false)
const deleting = ref(false)
const drawerBusy = computed(() => saving.value || deleting.value)
const imageUploading = ref(false)
const formRef = ref<FormInstance>()

const form = reactive({
  id: null as number | null, // null 表示新增
  name: '',
  subtitle: '',
  category: '',
  price: undefined as number | undefined,
  stock: 0,
  mainImage: '',
  description: '',
  status: 1,
})

const rules: FormRules<typeof form> = {
  name: [
    {
      required: true,
      whitespace: true,
      get message() {
        return t('请输入商品名')
      },
      trigger: 'blur',
    },
  ],
  category: [
    {
      required: true,
      whitespace: true,
      get message() {
        return t('请选择或输入分类')
      },
      trigger: 'change',
    },
    {
      max: 32,
      get message() {
        return t('分类最多32个字符')
      },
      trigger: 'change',
    },
  ],
  price: [
    {
      required: true,
      get message() {
        return t('请输入售价')
      },
      trigger: 'blur',
    },
  ],
  stock: [
    {
      required: true,
      get message() {
        return t('请输入库存')
      },
      trigger: 'blur',
    },
  ],
}

// 传入商品为编辑，不传为新增
const openDrawer = (product?: Product) => {
  if (drawerBusy.value || imageUploading.value) return
  Object.assign(form, {
    id: product?.id ?? null,
    name: product?.name ?? '',
    subtitle: product?.subtitle ?? '',
    category: product?.category ?? '',
    price: product?.price,
    stock: product?.stock ?? 0,
    mainImage: product?.mainImage ?? '',
    description: product?.description ?? '',
    status: product?.status ?? 1,
  })
  drawerVisible.value = true
  // 清掉上一次编辑留下的校验提示
  nextTick(() => formRef.value?.clearValidate())
}

const save = async () => {
  if (!formRef.value || drawerBusy.value || imageUploading.value) return

  const valid = await formRef.value.validate().catch(() => false)
  if (!valid || drawerBusy.value || imageUploading.value) return

  const creating = form.id === null
  saving.value = true
  try {
    // 选填项留空时存 NULL，不存空字符串
    const { data } = await request.post<ApiResult>(
      creating ? '/admin/product/create' : '/admin/product/update',
      {
        id: form.id ?? undefined,
        name: form.name.trim(),
        subtitle: form.subtitle.trim() || null,
        category: form.category.trim(),
        price: form.price,
        ...(creating ? { stock: form.stock } : {}),
        mainImage: form.mainImage || null,
        description: form.description.trim() || null,
        status: form.status,
      },
    )
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '保存失败'))
      return
    }
    ElMessage.success(t(creating ? '商品已新增' : '保存成功'))
    drawerVisible.value = false
    fetchProducts()
    fetchCategories() // 可能新增了分类
  } catch {
    ElMessage.error(t('保存失败'))
  } finally {
    saving.value = false
  }
}

const deleteProduct = async () => {
  if (form.id === null || drawerBusy.value || imageUploading.value) return
  const id = form.id
  deleting.value = true
  try {
    try {
      await ElMessageBox.confirm(
        t('商品信息和不再使用的图片将被永久删除，确定继续吗？'),
        t('删除商品：{name}', { name: form.name }),
        {
          type: 'warning',
          confirmButtonText: t('删除商品'),
          cancelButtonText: t('取消'),
          confirmButtonType: 'danger',
        },
      )
    } catch {
      return
    }
    const { data } = await request.post<ApiResult>('/admin/product/delete', { id })
    if (!data.status) {
      ElMessage.error(t(data.payload.message || '删除商品失败，请重试'))
      return
    }
    ElMessage.success(t('商品已删除'))
    drawerVisible.value = false
    const lastPage = Math.max(1, Math.ceil((pagination.total - 1) / pagination.pageSize))
    if (pagination.currentPage > lastPage) {
      pagination.currentPage = lastPage
    } else {
      await fetchProducts()
    }
    await fetchCategories()
  } catch (error) {
    const message = isAxiosError<ApiResult>(error)
      ? error.response?.data?.payload?.message
      : undefined
    ElMessage.error(t(message || '删除商品失败，请重试'))
  } finally {
    deleting.value = false
  }
}
</script>

<style lang="scss" scoped>
.product-drawer-actions {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  flex-wrap: wrap;
}

.product-drawer-save-actions {
  margin-left: auto;
}

.form-text-input {
  width: min(320px, 100%);
}

.form-number-input {
  width: min(160px, 100%);
}

.button-icon {
  margin-right: 0.25rem;
}

.product-cell {
  display: flex;
  align-items: center;
  gap: 0.75rem;
}

.product-image {
  flex-shrink: 0;
  width: 48px;
  height: 48px;
  border-radius: 6px;
}

.image-placeholder {
  display: flex;
  align-items: center;
  justify-content: center;
  background-color: var(--el-fill-color-light);
  color: var(--el-text-color-placeholder);
  font-size: 1.25rem;
}

// 商品名、副标题过长时省略
.product-text {
  min-width: 0;
}

.product-name,
.product-subtitle {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.stock-empty {
  color: var(--el-color-danger);
  font-weight: 600;
}

.stock-preview-summary {
  font-size: 16px;
  line-height: 1.7;
}

.stock-preview-value {
  color: #9fd4fd;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.form-unit {
  margin-left: 0.5rem;
  color: var(--el-text-color-secondary);
}
</style>
