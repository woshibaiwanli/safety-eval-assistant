<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { isApiError, toApiError } from '@/api/http';
import { createProject, listProjects } from '@/api/projects';
import type { Project } from '@/types';
import { formatDateRange, formatDateTime, summarize } from '@/utils/format';

const INDUSTRY_OPTIONS = ['陆上风电', '海上风电', '光伏电站', '输变电', '储能电站', '火电', '其他'];

const router = useRouter();

const loading = ref(false);
const loadError = ref<unknown>(null);
const items = ref<Project[]>([]);
const total = ref(0);
const query = reactive({ page: 1, pageSize: 20, keyword: '', industry: '' });

const hasFilter = computed(() => query.keyword.trim().length > 0 || query.industry.length > 0);

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const result = await listProjects({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword.trim() || undefined,
      industry: query.industry || undefined,
    });
    items.value = result.items ?? [];
    total.value = result.total ?? 0;
  } catch (err) {
    items.value = [];
    total.value = 0;
    loadError.value = err;
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  query.page = 1;
  void load();
}

function handleReset(): void {
  query.keyword = '';
  query.industry = '';
  query.page = 1;
  void load();
}

function handlePageChange(page: number): void {
  query.page = page;
  void load();
}

function handlePageSizeChange(pageSize: number): void {
  query.pageSize = pageSize;
  query.page = 1;
  void load();
}

function openDetail(id: string): void {
  void router.push({ name: 'project-detail', params: { id } });
}

// ---------- 新建项目 ----------
const createVisible = ref(false);
const creating = ref(false);
const createError = ref('');
const createTraceId = ref('');
const createFieldErrors = ref<Record<string, string>>({});
const createFormRef = ref<FormInstance>();
const createForm = reactive({
  name: '',
  code: '',
  industry: '',
  scopeNote: '',
  dateRange: null as [string, string] | null,
});

const createRules: FormRules = {
  name: [
    { required: true, message: '请输入项目名称', trigger: 'blur' },
    { max: 128, message: '名称不超过 128 个字符', trigger: 'blur' },
  ],
  code: [
    { required: true, message: '请输入项目编号', trigger: 'blur' },
    { max: 64, message: '编号不超过 64 个字符', trigger: 'blur' },
    { pattern: /^[A-Z0-9-]+$/, message: '仅支持大写字母、数字和短横线', trigger: 'blur' },
  ],
  industry: [{ required: true, message: '请选择或输入行业', trigger: 'change' }],
  scopeNote: [{ max: 500, message: '评估范围不超过 500 个字符', trigger: 'blur' }],
};

function resetCreateForm(): void {
  createForm.name = '';
  createForm.code = '';
  createForm.industry = '';
  createForm.scopeNote = '';
  createForm.dateRange = null;
  createError.value = '';
  createTraceId.value = '';
  createFieldErrors.value = {};
  createFormRef.value?.clearValidate();
}

function openCreate(): void {
  resetCreateForm();
  createVisible.value = true;
}

/** 由名称生成编号建议：保留 ASCII 字母数字，其余折叠为短横线 */
function suggestCode(): void {
  const fromName = createForm.name
    .toUpperCase()
    .replace(/[^A-Z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '');
  const stamp = new Date().toISOString().slice(0, 10).replace(/-/g, '');
  const random = Math.random().toString(36).slice(2, 5).toUpperCase();
  createForm.code = (fromName || `PRJ-${stamp}-${random}`).slice(0, 64);
}

function handleRangeChange(value: unknown): void {
  if (Array.isArray(value) && value.length === 2) {
    createForm.dateRange = [String(value[0]), String(value[1])];
  } else {
    createForm.dateRange = null;
  }
}

async function submitCreate(): Promise<void> {
  createError.value = '';
  createTraceId.value = '';
  createFieldErrors.value = {};
  const formEl = createFormRef.value;
  if (formEl) {
    const valid = await formEl.validate().catch(() => false);
    if (!valid) {
      return;
    }
  }
  creating.value = true;
  try {
    const startDate = createForm.dateRange?.[0] ?? null;
    const endDate = createForm.dateRange?.[1] ?? null;
    await createProject({
      name: createForm.name.trim(),
      code: createForm.code.trim(),
      industry: createForm.industry.trim(),
      scopeNote: createForm.scopeNote.trim(),
      startDate: startDate || null,
      endDate: endDate || null,
    });
    ElMessage.success('项目已创建');
    createVisible.value = false;
    query.page = 1;
    await load();
  } catch (err) {
    const apiError = toApiError(err);
    if (isApiError(err) && apiError.code === 'SAE-PROJ-2003') {
      createFieldErrors.value = { code: '该项目编号已存在，请更换编号' };
      return;
    }
    if (apiError.code === 'SAE-PROJ-1001' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      createFieldErrors.value = mapped;
      return;
    }
    createError.value = apiError.detail || apiError.title || '创建失败，请稍后重试';
    createTraceId.value = apiError.traceId ?? '';
  } finally {
    creating.value = false;
  }
}

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="projects-page">
    <PageHeader
      title="项目"
      subtitle="维护评估项目与企业档案，用于条款解读与整改建议的场景化。"
    >
      <template #actions>
        <el-button
          type="primary"
          @click="openCreate"
        >
          新建项目
        </el-button>
      </template>
    </PageHeader>

    <el-card
      shadow="never"
      class="filter-card"
    >
      <div class="filter-row">
        <el-input
          v-model="query.keyword"
          class="filter-row__keyword"
          placeholder="搜索项目名称或编号"
          clearable
          @keyup.enter="handleSearch"
        />
        <el-select
          v-model="query.industry"
          class="filter-row__industry"
          placeholder="全部行业"
          clearable
        >
          <el-option
            v-for="item in INDUSTRY_OPTIONS"
            :key="item"
            :label="item"
            :value="item"
          />
        </el-select>
        <el-button
          type="primary"
          @click="handleSearch"
        >
          查询
        </el-button>
        <el-button @click="handleReset">
          重置
        </el-button>
      </div>
    </el-card>

    <el-card
      shadow="never"
      class="list-card"
    >
      <ErrorPanel
        v-if="loadError"
        :error="loadError"
        @retry="load"
      />

      <template v-else>
        <el-skeleton
          v-if="loading && items.length === 0"
          :rows="6"
          animated
        />

        <EmptyState
          v-else-if="items.length === 0"
          :title="hasFilter ? '没有符合条件的项目' : '还没有项目'"
          :description="
            hasFilter
              ? '可以调整关键字或清空行业筛选后再查询。'
              : '创建项目后即可填写企业档案，后续条款解读与整改建议会引用这里的业态、设备与岗位信息。'
          "
        >
          <template #actions>
            <el-button
              v-if="hasFilter"
              @click="handleReset"
            >
              清空筛选
            </el-button>
            <el-button
              v-else
              type="primary"
              @click="openCreate"
            >
              新建项目
            </el-button>
          </template>
        </EmptyState>

        <template v-else>
          <div
            v-if="loading"
            class="list-loading"
          >
            正在刷新列表…
          </div>
          <el-table
            :data="items"
            row-key="id"
            stripe
          >
            <el-table-column
              prop="name"
              label="项目名称"
              min-width="200"
              show-overflow-tooltip
            />
            <el-table-column
              prop="code"
              label="编号"
              width="160"
              show-overflow-tooltip
            />
            <el-table-column
              label="行业"
              width="120"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  effect="plain"
                >
                  {{ row.industry }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="评估范围"
              min-width="200"
              show-overflow-tooltip
            >
              <template #default="{ row }">
                {{ summarize(row.scopeNote, 40) }}
              </template>
            </el-table-column>
            <el-table-column
              label="时间范围"
              width="220"
            >
              <template #default="{ row }">
                {{ formatDateRange(row.startDate, row.endDate) }}
              </template>
            </el-table-column>
            <el-table-column
              label="更新时间"
              width="160"
            >
              <template #default="{ row }">
                {{ formatDateTime(row.updatedAt) }}
              </template>
            </el-table-column>
            <el-table-column
              label="操作"
              width="100"
              fixed="right"
            >
              <template #default="{ row }">
                <el-button
                  link
                  type="primary"
                  @click="openDetail(row.id)"
                >
                  查看
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-row">
            <el-pagination
              :current-page="query.page"
              :page-size="query.pageSize"
              :page-sizes="[10, 20, 50]"
              :total="total"
              background
              layout="total, sizes, prev, pager, next, jumper"
              @current-change="handlePageChange"
              @size-change="handlePageSizeChange"
            />
          </div>
        </template>
      </template>
    </el-card>

    <el-dialog
      v-model="createVisible"
      title="新建项目"
      width="640px"
      :close-on-click-modal="false"
    >
      <el-alert
        v-if="createError"
        class="dialog-alert"
        type="error"
        :closable="false"
        show-icon
        :title="createError"
        :description="createTraceId ? `traceId：${createTraceId}` : undefined"
      />

      <el-form
        ref="createFormRef"
        :model="createForm"
        :rules="createRules"
        label-width="96px"
        @submit.prevent="submitCreate"
      >
        <el-form-item
          label="项目名称"
          prop="name"
          :error="createFieldErrors.name"
        >
          <el-input
            v-model="createForm.name"
            maxlength="128"
            show-word-limit
            placeholder="例如：2026 年某风电场安全评估"
          />
        </el-form-item>
        <el-form-item
          label="项目编号"
          prop="code"
          :error="createFieldErrors.code"
        >
          <div class="code-row">
            <el-input
              v-model="createForm.code"
              maxlength="64"
              placeholder="大写字母、数字、短横线，例如 WF-2026-01"
            />
            <el-button @click="suggestCode">
              按名称生成
            </el-button>
          </div>
        </el-form-item>
        <el-form-item
          label="行业"
          prop="industry"
          :error="createFieldErrors.industry"
        >
          <el-select
            v-model="createForm.industry"
            class="full-width"
            filterable
            allow-create
            default-first-option
            placeholder="选择或直接输入行业"
          >
            <el-option
              v-for="item in INDUSTRY_OPTIONS"
              :key="item"
              :label="item"
              :value="item"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          label="时间范围"
          prop="dateRange"
        >
          <el-date-picker
            :model-value="createForm.dateRange ?? undefined"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            @update:model-value="handleRangeChange"
          />
        </el-form-item>
        <el-form-item
          label="评估范围"
          prop="scopeNote"
          :error="createFieldErrors.scopeNote"
        >
          <el-input
            v-model="createForm.scopeNote"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="可选，简述评估范围或补充说明"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button
          :disabled="creating"
          @click="createVisible = false"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="creating"
          @click="submitCreate"
        >
          创建
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.filter-card {
  margin-bottom: 16px;
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.filter-row__keyword {
  width: 280px;
}

.filter-row__industry {
  width: 180px;
}

.dialog-alert {
  margin-bottom: 16px;
}

.code-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.full-width {
  width: 100%;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.list-loading {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
