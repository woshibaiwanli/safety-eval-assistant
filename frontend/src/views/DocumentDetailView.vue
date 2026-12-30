<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import DocumentFormDialog from '@/components/kb/DocumentFormDialog.vue';
import { toApiError } from '@/api/http';
import { createVersion, getDocument } from '@/api/kb';
import { useAuthStore } from '@/stores/auth';
import type { DocumentDetail, StandardDocument, StandardVersion } from '@/types/kb';
import { formatDateTime } from '@/utils/format';
import {
  documentStatusTagType,
  documentStatusText,
  formatClauseCountText,
  formatDocumentStatus,
  formatSourceType,
  formatVersionStatus,
  sourceTypeTagType,
  versionStatusTagType,
} from '@/utils/kb';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const isAdmin = computed(() => auth.hasRole('ADMIN'));

const docId = computed(() => String(route.params.docId ?? ''));

const loading = ref(false);
const loadError = ref<unknown>(null);
const notFound = ref(false);
const detail = ref<DocumentDetail | null>(null);

const doc = computed<StandardDocument | null>(() => detail.value?.document ?? null);
const versions = computed<StandardVersion[]>(() => detail.value?.versions ?? []);
const draftVersion = computed<StandardVersion | null>(
  () => versions.value.find((item) => item.effectStatus === 'DRAFT') ?? null,
);
/** 可作为“基于版本”的已发布版本（EFFECTIVE / REPEALED / SUPERSEDED） */
const basedOnOptions = computed(() => versions.value.filter((item) => item.publishedAt !== null));

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  notFound.value = false;
  try {
    detail.value = await getDocument(docId.value);
  } catch (err) {
    const apiError = toApiError(err);
    detail.value = null;
    if (apiError.status === 404 || apiError.code === 'SAE-KB-2001') {
      notFound.value = true;
    } else {
      loadError.value = err;
    }
  } finally {
    loading.value = false;
  }
}

/** 静默刷新（编辑/新建版本后），不打断当前页面 */
async function reloadDetail(): Promise<void> {
  try {
    detail.value = await getDocument(docId.value);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.code === 'SAE-KB-2001') {
      notFound.value = true;
      detail.value = null;
    }
  }
}

function goBack(): void {
  void router.push({ name: 'knowledge-base' });
}

function goReview(version: StandardVersion): void {
  void router.push({ name: 'version-review', params: { versionId: version.versionId } });
}

// ---------- 编辑题录 ----------
const editVisible = ref(false);

function openEdit(): void {
  editVisible.value = true;
}

function handleEditSaved(saved: StandardDocument): void {
  // 直接用返回的最新题录更新，再静默刷新版本列表
  if (detail.value) {
    detail.value = { ...detail.value, document: saved };
  }
  void reloadDetail();
}

async function handleEditConflict(): Promise<void> {
  ElMessage.warning('题录已被他人修改，已重新加载最新数据，请确认后重试');
  await reloadDetail();
}

// ---------- 新建版本 ----------
const versionVisible = ref(false);
const creatingVersion = ref(false);
const versionError = ref('');
const versionTraceId = ref('');
const versionFieldErrors = ref<Record<string, string>>({});
const versionFormRef = ref<FormInstance>();
const versionForm = reactive({
  versionLabel: '',
  basedOnVersionId: '',
  effectiveDate: null as string | null,
});

const versionRules: FormRules = {
  versionLabel: [
    { required: true, message: '请输入版本号标识', trigger: 'blur' },
    { max: 64, message: '版本号标识不超过 64 个字符', trigger: 'blur' },
  ],
};

function openCreateVersion(): void {
  if (!doc.value || draftVersion.value) {
    return;
  }
  const maxNo = versions.value.reduce((max, item) => Math.max(max, item.versionNo ?? 0), 0);
  versionForm.versionLabel = `V${maxNo + 1}.0`;
  versionForm.basedOnVersionId = '';
  versionForm.effectiveDate = doc.value.effectiveDate ?? null;
  versionError.value = '';
  versionTraceId.value = '';
  versionFieldErrors.value = {};
  versionVisible.value = true;
  versionFormRef.value?.clearValidate();
}

function setVersionEffectiveDate(value: unknown): void {
  versionForm.effectiveDate = typeof value === 'string' && value ? value : null;
}

async function submitCreateVersion(): Promise<void> {
  if (!doc.value) {
    return;
  }
  versionError.value = '';
  versionTraceId.value = '';
  versionFieldErrors.value = {};
  const formEl = versionFormRef.value;
  if (formEl) {
    const valid = await formEl.validate().catch(() => false);
    if (!valid) {
      return;
    }
  }
  creatingVersion.value = true;
  try {
    const created = await createVersion(docId.value, {
      versionLabel: versionForm.versionLabel.trim(),
      basedOnVersionId: versionForm.basedOnVersionId || undefined,
      effectiveDate: versionForm.effectiveDate || null,
    });
    versionVisible.value = false;
    ElMessage.success(`草稿版本「${created.versionLabel}」已创建，请上传原文并校对条款`);
    goReview(created);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-1002') {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors ?? []) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      versionFieldErrors.value = Object.keys(mapped).length > 0 ? mapped : { versionLabel: apiError.detail || '版本号已存在' };
      return;
    }
    if (apiError.code === 'SAE-KB-1003') {
      versionError.value = apiError.detail || '该标准已有待发布的草稿版本，请先发布或继续编辑该草稿';
      void reloadDetail();
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      versionFieldErrors.value = mapped;
      return;
    }
    versionError.value = apiError.detail || apiError.title || '创建版本失败，请稍后重试';
    versionTraceId.value = apiError.traceId ?? '';
  } finally {
    creatingVersion.value = false;
  }
}

watch(docId, (next, prev) => {
  if (next && next !== prev) {
    void load();
  }
});

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="doc-detail">
    <div class="doc-detail__back">
      <el-button
        text
        @click="goBack"
      >
        ← 返回标准知识库
      </el-button>
    </div>

    <ErrorPanel
      v-if="loadError"
      :error="loadError"
      @retry="load"
    />

    <EmptyState
      v-else-if="notFound"
      title="标准不存在或无权访问"
      description="该标准可能已被删除，或尚未发布（草稿标准仅管理员可见）。可以返回标准知识库选择其他标准。"
    >
      <template #actions>
        <el-button
          type="primary"
          @click="goBack"
        >
          返回标准知识库
        </el-button>
      </template>
    </EmptyState>

    <el-skeleton
      v-else-if="loading && !doc"
      :rows="8"
      animated
    />

    <template v-else-if="doc">
      <PageHeader
        :title="doc.name"
        :subtitle="`标准编号：${doc.standardNo}`"
      >
        <template #extra>
          <div class="doc-detail__tags">
            <el-tag
              v-if="doc.isCustomUnverified"
              size="small"
              type="warning"
            >
              未官方核验
            </el-tag>
            <el-tag
              size="small"
              effect="plain"
              :type="sourceTypeTagType(doc.sourceType)"
            >
              {{ formatSourceType(doc.sourceType) }}
            </el-tag>
            <el-tag
              size="small"
              :type="documentStatusTagType(doc.effectStatus, doc.lifecycleState)"
            >
              {{ documentStatusText(doc) }}
            </el-tag>
            <el-tag
              v-if="doc.currentVersion"
              size="small"
              type="info"
              effect="plain"
            >
              当前版本 {{ doc.currentVersion.versionLabel }}
            </el-tag>
          </div>
        </template>
        <template #actions>
          <el-button
            v-if="isAdmin"
            @click="openEdit"
          >
            编辑题录
          </el-button>
          <el-button
            v-if="isAdmin"
            type="primary"
            :disabled="draftVersion !== null"
            :title="draftVersion ? '已有待发布草稿版本' : undefined"
            @click="openCreateVersion"
          >
            新建版本
          </el-button>
        </template>
      </PageHeader>

      <el-card
        shadow="never"
        class="doc-detail__card"
      >
        <template #header>
          <span class="card-title">题录信息</span>
        </template>
        <el-descriptions
          :column="2"
          border
        >
          <el-descriptions-item label="标准名称">
            {{ doc.name }}
            <el-tag
              v-if="doc.isCustomUnverified"
              class="doc-detail__inline-tag"
              size="small"
              type="warning"
            >
              未官方核验
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="标准编号">
            {{ doc.standardNo }}
          </el-descriptions-item>
          <el-descriptions-item label="来源类型">
            {{ formatSourceType(doc.sourceType) }}
          </el-descriptions-item>
          <el-descriptions-item label="状态">
            {{ formatDocumentStatus(doc.effectStatus, doc.lifecycleState) }}
          </el-descriptions-item>
          <el-descriptions-item label="发布机构">
            {{ doc.issuingBody || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="标准级别">
            {{ doc.standardLevel || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="行业代码">
            {{ doc.industryCode || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="发布日期 / 实施日期">
            {{ doc.publishDate ?? '—' }} / {{ doc.effectiveDate ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="适用范围"
            :span="2"
          >
            {{ doc.scope || '未填写' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="来源链接"
            :span="2"
          >
            {{ doc.sourceUrl || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="题录版本">
            v{{ doc.version }}
          </el-descriptions-item>
          <el-descriptions-item label="创建 / 更新时间">
            {{ formatDateTime(doc.createdAt) }} / {{ formatDateTime(doc.updatedAt) }}
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card
        shadow="never"
        class="doc-detail__card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">版本列表</span>
            <span class="card-header__count">共 {{ versions.length }} 个版本</span>
          </div>
        </template>

        <el-alert
          v-if="isAdmin && draftVersion"
          class="doc-detail__draft-alert"
          type="info"
          :closable="false"
          show-icon
        >
          <template #title>
            <span>
              该标准已有待发布草稿版本「{{ draftVersion.versionLabel }}」，请先发布或继续编辑该草稿。
            </span>
            <el-button
              link
              type="primary"
              class="doc-detail__draft-link"
              @click="goReview(draftVersion)"
            >
              进入草稿校对
            </el-button>
          </template>
        </el-alert>

        <EmptyState
          v-if="versions.length === 0"
          title="还没有版本"
          :description="
            isAdmin
              ? '点击右上角“新建版本”创建首个草稿版本，然后上传标准原文（PDF/DOCX）进行解析与条款校对。'
              : '该标准尚未发布任何版本。'
          "
        >
          <template #actions>
            <el-button
              v-if="isAdmin"
              type="primary"
              @click="openCreateVersion"
            >
              新建版本
            </el-button>
          </template>
        </EmptyState>

        <el-table
          v-else
          :data="versions"
          row-key="versionId"
          stripe
        >
          <el-table-column
            label="版本"
            min-width="200"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span class="version-label">{{ row.versionLabel }}</span>
              <el-tag
                v-if="row.isCustomUnverified"
                class="doc-detail__inline-tag"
                size="small"
                type="warning"
              >
                未官方核验
              </el-tag>
              <el-tag
                v-if="row.isCurrent && row.effectStatus === 'EFFECTIVE'"
                class="doc-detail__inline-tag"
                size="small"
                type="success"
                effect="plain"
              >
                当前
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="版本号"
            width="80"
          >
            <template #default="{ row }">
              v{{ row.versionNo }}
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="100"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="versionStatusTagType(row.effectStatus)"
              >
                {{ formatVersionStatus(row.effectStatus) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="实施日期"
            width="110"
          >
            <template #default="{ row }">
              {{ row.effectiveDate ?? '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="核对人"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.reviewerName || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="发布于"
            width="150"
          >
            <template #default="{ row }">
              {{ formatDateTime(row.publishedAt) }}
            </template>
          </el-table-column>
          <el-table-column
            label="条款数"
            width="90"
          >
            <template #default="{ row }">
              {{ formatClauseCountText(row as StandardVersion) }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="110"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="goReview(row as StandardVersion)"
              >
                {{ isAdmin && row.effectStatus === 'DRAFT' ? '进入校对' : '查看' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <DocumentFormDialog
        v-model="editVisible"
        :document="doc"
        @saved="handleEditSaved"
        @conflict="handleEditConflict"
      />

      <el-dialog
        v-model="versionVisible"
        title="新建版本"
        width="560px"
        :close-on-click-modal="false"
      >
        <el-alert
          v-if="versionError"
          class="dialog-alert"
          type="error"
          :closable="false"
          show-icon
          :title="versionError"
          :description="versionTraceId ? `traceId：${versionTraceId}` : undefined"
        />
        <el-alert
          class="dialog-alert"
          type="info"
          :closable="false"
          show-icon
          title="新版本为草稿状态，仅管理员可见；需上传原文、校对条款并完成发布后才能被检索。"
        />

        <el-form
          ref="versionFormRef"
          :model="versionForm"
          :rules="versionRules"
          label-width="110px"
          @submit.prevent="submitCreateVersion"
        >
          <el-form-item
            label="版本标识"
            prop="versionLabel"
            :error="versionFieldErrors.versionLabel"
          >
            <el-input
              v-model="versionForm.versionLabel"
              maxlength="64"
              placeholder="例如：V2.0 / 2026 年修订版"
            />
          </el-form-item>
          <el-form-item
            label="基于版本"
            prop="basedOnVersionId"
            :error="versionFieldErrors.basedOnVersionId"
          >
            <el-select
              v-model="versionForm.basedOnVersionId"
              class="full-width"
              clearable
              placeholder="不复制，创建空白版本"
            >
              <el-option
                v-for="item in basedOnOptions"
                :key="item.versionId"
                :label="`${item.versionLabel}（v${item.versionNo} · ${formatVersionStatus(item.effectStatus)} · ${item.clauseCount} 条）`"
                :value="item.versionId"
              />
            </el-select>
            <div class="form-hint">
              可选：复制所选已发布版本的条款作为新草稿的起点。
            </div>
          </el-form-item>
          <el-form-item
            label="实施日期"
            prop="effectiveDate"
            :error="versionFieldErrors.effectiveDate"
          >
            <el-date-picker
              :model-value="versionForm.effectiveDate ?? undefined"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="可选，默认沿用题录实施日期"
              @update:model-value="setVersionEffectiveDate"
            />
          </el-form-item>
        </el-form>

        <template #footer>
          <el-button
            :disabled="creatingVersion"
            @click="versionVisible = false"
          >
            取消
          </el-button>
          <el-button
            type="primary"
            :loading="creatingVersion"
            @click="submitCreateVersion"
          >
            创建草稿版本
          </el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<style scoped>
.doc-detail__back {
  margin-bottom: 8px;
}

.doc-detail__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.doc-detail__card {
  margin-bottom: 16px;
}

.doc-detail__inline-tag {
  margin-left: 8px;
}

.doc-detail__draft-alert {
  margin-bottom: 12px;
}

.doc-detail__draft-link {
  margin-left: 8px;
  vertical-align: baseline;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.card-header__count {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.version-label {
  font-weight: 500;
}

.dialog-alert {
  margin-bottom: 12px;
}

.form-hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.full-width {
  width: 100%;
}
</style>
