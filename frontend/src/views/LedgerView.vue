<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { fetchLedgerExportBlob, getLedgerStats, listLedger } from '@/api/ledger';
import { toApiError } from '@/api/http';
import { listProjects } from '@/api/projects';
import { saveBlob } from '@/api/files';
import type { Project } from '@/types';
import type { LedgerDto, LedgerListQuery, LedgerStats } from '@/types/ledger';
import { formatDateTime } from '@/utils/format';
import {
  formatLedgerPoints,
  formatLedgerRowState,
  isLedgerRowVoided,
  ledgerRowStateTagType,
  parseExportFileName,
  defaultLedgerExportFileName,
  toDateRange,
  fromDateRange,
} from '@/utils/ledger';
import {
  formatIssueType,
  formatPointsState,
  formatSeverity,
  formatEvidenceStatus,
  pointsStateTagType,
  SEVERITY_OPTIONS,
} from '@/utils/issue';

// ---------- 筛选 ----------
const filters = reactive({
  projectId: '',
  type: '',
  severity: '',
  includeVoided: false,
  q: '',
});
const dateRange = ref<[string, string] | null>(null);
const page = ref(1);
const pageSize = ref(10);

const projects = ref<Project[]>([]);

function buildQuery(): LedgerListQuery {
  const query: LedgerListQuery = {};
  if (filters.projectId) {
    query.projectId = filters.projectId;
  }
  const range = fromDateRange(toDateRange(dateRange.value?.[0], dateRange.value?.[1]));
  if (range.from) {
    query.from = range.from;
  }
  if (range.to) {
    query.to = range.to;
  }
  if (filters.type) {
    query.type = filters.type;
  }
  if (filters.severity) {
    query.severity = filters.severity;
  }
  if (filters.includeVoided) {
    query.includeVoided = true;
  }
  const q = filters.q.trim();
  if (q) {
    query.q = q;
  }
  return query;
}

// ---------- 列表 ----------
const items = ref<LedgerDto[]>([]);
const total = ref(0);
const loading = ref(false);
const loadError = ref<unknown>(null);

async function loadList(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const result = await listLedger({ ...buildQuery(), page: page.value, pageSize: pageSize.value });
    items.value = result.items ?? [];
    total.value = result.total ?? 0;
  } catch (err) {
    loadError.value = err;
  } finally {
    loading.value = false;
  }
}

// ---------- 统计 ----------
const stats = ref<LedgerStats | null>(null);
const statsError = ref(false);
/** 证据待补条数（统计接口未提供，按同筛选全量行统计） */
const evidencePendingCount = ref<number | null>(null);

async function loadStats(): Promise<void> {
  statsError.value = false;
  try {
    stats.value = await getLedgerStats(buildQuery());
  } catch {
    stats.value = null;
    statsError.value = true;
  }
  // 证据待补：拉一次同筛选大页做计数（台账演示规模 ≤1000 行）
  evidencePendingCount.value = null;
  try {
    const result = await listLedger({ ...buildQuery(), page: 1, pageSize: 1000, includeVoided: true });
    evidencePendingCount.value = (result.items ?? []).filter(
      (item) => item.evidenceStatus === 'PENDING_EVIDENCE' && item.issueState !== 'VOIDED',
    ).length;
  } catch {
    evidencePendingCount.value = null;
  }
}

const deductionText = computed(() => {
  if (!stats.value) {
    return '—';
  }
  return `${stats.value.totalDeduction} 分`;
});

function resetFilters(): void {
  filters.projectId = '';
  filters.type = '';
  filters.severity = '';
  filters.includeVoided = false;
  filters.q = '';
  dateRange.value = null;
  page.value = 1;
}

watch(
  () => [filters.projectId, filters.type, filters.severity, filters.includeVoided, filters.q, dateRange.value],
  () => {
    page.value = 1;
    void loadList();
    void loadStats();
  },
);

function handlePageChange(next: number): void {
  page.value = next;
  void loadList();
}

// ---------- 导出 ----------
const exporting = ref(false);

async function exportXlsx(): Promise<void> {
  if (exporting.value) {
    return;
  }
  exporting.value = true;
  try {
    const response = await fetchLedgerExportBlob(buildQuery());
    const disposition = String(response.headers?.['content-disposition'] ?? '');
    const fallback = defaultLedgerExportFileName();
    saveBlob(response.data, parseExportFileName(disposition, fallback));
    ElMessage.success('台账已导出');
  } catch (err) {
    const apiError = toApiError(err);
    // 超过 1000 行：SAE-LEDGER-1002，detail 为"超过 1000 行，请缩小筛选范围"
    if (apiError.code === 'SAE-LEDGER-1002') {
      ElMessage.warning(apiError.detail || '超过 1000 行，请缩小筛选范围');
      return;
    }
    ElMessage.error(apiError.detail || '导出失败，请稍后重试');
  } finally {
    exporting.value = false;
  }
}

async function loadProjects(): Promise<void> {
  try {
    const result = await listProjects({ page: 1, pageSize: 50 });
    projects.value = result.items ?? [];
  } catch {
    projects.value = [];
  }
}

onMounted(() => {
  void loadProjects();
  void loadList();
  void loadStats();
});
</script>

<template>
  <div class="ledger-page">
    <PageHeader
      title="复核台账"
      subtitle="已确认入台账的问题单及其扣分记录；作废条目不计分但始终在统计里显示"
    >
      <template #actions>
        <el-button
          type="primary"
          plain
          :loading="exporting"
          @click="exportXlsx"
        >
          导出 xlsx
        </el-button>
      </template>
    </PageHeader>

    <!-- 统计卡 -->
    <div
      class="stats-grid"
      role="status"
    >
      <div class="stat-card">
        <div class="stat-card__label">
          确认条数
        </div>
        <div class="stat-card__value">
          {{ stats ? stats.confirmedCount : '—' }}
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">
          扣分合计（不含作废）
        </div>
        <div class="stat-card__value">
          {{ deductionText }}
        </div>
      </div>
      <div class="stat-card stat-card--voided">
        <div class="stat-card__label">
          已作废（不计分）
        </div>
        <div class="stat-card__value">
          {{ stats ? `${stats.voidedCount} 条` : '—' }}
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-card__label">
          证据待补
        </div>
        <div class="stat-card__value">
          {{ evidencePendingCount !== null ? `${evidencePendingCount} 条` : '—' }}
        </div>
      </div>
    </div>

    <el-card
      shadow="never"
      class="filter-card"
    >
      <div class="filter-row">
        <el-select
          v-model="filters.projectId"
          clearable
          filterable
          placeholder="项目"
          style="width: 200px"
        >
          <el-option
            v-for="project in projects"
            :key="project.id"
            :label="`${project.name}（${project.code}）`"
            :value="project.id"
          />
        </el-select>
        <el-select
          v-model="filters.type"
          clearable
          placeholder="问题类型"
          style="width: 150px"
        >
          <el-option
            label="合规类"
            value="COMPLIANCE"
          />
          <el-option
            label="管理类"
            value="MANAGEMENT"
          />
          <el-option
            label="现场类"
            value="SITE"
          />
        </el-select>
        <el-select
          v-model="filters.severity"
          clearable
          placeholder="严重等级"
          style="width: 140px"
        >
          <el-option
            v-for="option in SEVERITY_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="确认开始日期"
          end-placeholder="确认结束日期"
          style="width: 280px"
        />
        <el-input
          v-model="filters.q"
          clearable
          placeholder="关键词（规范描述）"
          style="width: 220px"
        />
        <el-switch
          v-model="filters.includeVoided"
          active-text="含作废"
        />
        <el-button @click="resetFilters">
          重置
        </el-button>
      </div>
    </el-card>

    <ErrorPanel
      v-if="loadError && !loading"
      :error="loadError"
      retry-text="重新加载"
      @retry="loadList"
    />

    <el-card
      v-else
      shadow="never"
    >
      <el-table
        v-loading="loading"
        :data="items"
        empty-text="暂无台账记录"
        :row-class-name="({ row }: { row: LedgerDto }) => (isLedgerRowVoided(row as LedgerDto) ? 'voided-row' : '')"
      >
        <el-table-column
          label="台账 ID"
          width="90"
        >
          <template #default="{ row }">
            #{{ row.ledgerId }}
          </template>
        </el-table-column>
        <el-table-column
          label="状态"
          width="140"
        >
          <template #default="{ row }">
            <el-tag
              size="small"
              :type="ledgerRowStateTagType(row as LedgerDto)"
            >
              {{ formatLedgerRowState(row as LedgerDto) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="问题单"
          width="90"
        >
          <template #default="{ row }">
            <router-link
              class="ledger-link"
              :to="`/issues/${encodeURIComponent(row.issueId)}`"
            >
              #{{ row.issueId }}
            </router-link>
          </template>
        </el-table-column>
        <el-table-column
          label="问题类型"
          width="100"
        >
          <template #default="{ row }">
            {{ formatIssueType(row.issueType) }}
          </template>
        </el-table-column>
        <el-table-column
          label="严重等级"
          width="100"
        >
          <template #default="{ row }">
            {{ formatSeverity(row.severity) }}
          </template>
        </el-table-column>
        <el-table-column
          label="条款号"
          width="110"
        >
          <template #default="{ row }">
            {{ row.clauseNo || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="规则编码"
          width="120"
        >
          <template #default="{ row }">
            {{ row.ruleCode || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="扣分"
          width="120"
        >
          <template #default="{ row }">
            <span>{{ formatLedgerPoints(row as LedgerDto) }}</span>
            <el-tag
              v-if="!isLedgerRowVoided(row as LedgerDto)"
              size="small"
              effect="plain"
              class="ledger-points-tag"
              :type="pointsStateTagType(row.pointsState)"
            >
              {{ formatPointsState(row.pointsState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="证据状态"
          width="100"
        >
          <template #default="{ row }">
            {{ formatEvidenceStatus(row.evidenceStatus) }}
          </template>
        </el-table-column>
        <el-table-column
          label="确认时间"
          width="150"
        >
          <template #default="{ row }">
            {{ formatDateTime(row.confirmedAt) }}
          </template>
        </el-table-column>
        <el-table-column
          label="规范描述"
          min-width="220"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            {{ row.normalizedText || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          v-if="filters.includeVoided"
          label="作废原因"
          width="160"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            {{ row.voidReason || '—' }}
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination
          layout="total, prev, pager, next"
          :total="total"
          :page-size="pageSize"
          :current-page="page"
          @current-change="handlePageChange"
        />
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.stats-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 12px;
  margin-bottom: 16px;
}

.stat-card {
  padding: 14px 16px;
  background: var(--sa-bg-header);
  border: 1px solid var(--sa-border);
  border-radius: 8px;
}

.stat-card--voided {
  background: var(--sa-bg-page);
}

.stat-card__label {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.stat-card__value {
  margin-top: 4px;
  font-size: 22px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.filter-card {
  margin-bottom: 16px;
}

.filter-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.ledger-link {
  color: var(--sa-color-primary);
  text-decoration: none;
}

.ledger-points-tag {
  margin-left: 6px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

:deep(.voided-row) {
  color: var(--sa-text-secondary);
  opacity: 0.55;
}
</style>
