<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { createIssue, listIssues, patchIssue } from '@/api/issues';
import { listProjects } from '@/api/projects';
import type { Project } from '@/types';
import type { IssueDto } from '@/types/issue';
import { formatDateTime } from '@/utils/format';
import {
  ISSUE_STATE_OPTIONS,
  ISSUE_STATE_TODO_VALUE,
  formatIssueState,
  formatPointsState,
  issueStateTagType,
  pointsStateTagType,
} from '@/utils/issue';

const route = useRoute();
const router = useRouter();

// ---------- 列表查询 ----------
const items = ref<IssueDto[]>([]);
const total = ref(0);
const loading = ref(false);
const loadError = ref<unknown>(null);
const page = ref(1);
const pageSize = ref(10);

const filters = reactive({
  states: [] as string[],
  mine: false,
  q: '',
  projectId: '',
});

const projects = ref<Project[]>([]);
const projectsLoading = ref(false);

/** 状态多选合并为逗号分隔；"我的待补充"快捷键直接覆盖状态组合 + 仅我的 */
const stateParam = computed(() => (filters.states.length > 0 ? filters.states.join(',') : ''));

function buildQuery(): Record<string, string | number | boolean> {
  const params: Record<string, string | number | boolean> = { page: page.value, pageSize: pageSize.value };
  if (stateParam.value) {
    params.state = stateParam.value;
  }
  if (filters.mine) {
    params.mine = true;
  }
  const q = filters.q.trim();
  if (q) {
    params.q = q;
  }
  if (filters.projectId) {
    params.projectId = filters.projectId;
  }
  return params;
}

async function loadList(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const result = await listIssues(buildQuery());
    items.value = result.items ?? [];
    total.value = result.total ?? 0;
  } catch (err) {
    loadError.value = err;
  } finally {
    loading.value = false;
  }
}

function applyTodoFilter(): void {
  filters.states = ISSUE_STATE_TODO_VALUE.split(',');
  filters.mine = true;
  page.value = 1;
  void loadList();
}

function resetFilters(): void {
  filters.states = [];
  filters.mine = false;
  filters.q = '';
  filters.projectId = '';
  page.value = 1;
  void loadList();
}

watch(
  () => [filters.states, filters.mine, filters.q, filters.projectId],
  () => {
    page.value = 1;
    void loadList();
  },
);

function handlePageChange(next: number): void {
  page.value = next;
  void loadList();
}

function goDetail(issueId: string): void {
  void router.push(`/issues/${encodeURIComponent(issueId)}`);
}

async function loadProjects(): Promise<void> {
  projectsLoading.value = true;
  try {
    const result = await listProjects({ page: 1, pageSize: 50 });
    projects.value = result.items ?? [];
  } catch {
    projects.value = [];
  } finally {
    projectsLoading.value = false;
  }
}

// ---------- 新建问题单 ----------
const SAMPLE_INPUT = '风机机舱里有两具灭火器好久没检查了，压力表超压了。';
const createVisible = ref(false);
const creating = ref(false);
const createForm = reactive({ projectId: '', inputText: '' });
const createError = ref('');
/** 从 MatchView 带入的条款 ID（创建成功后先挂用再跳详情） */
const carriedClauseId = ref('');

function openCreateDialog(): void {
  createError.value = '';
  createForm.projectId = '';
  createForm.inputText = SAMPLE_INPUT;
  createVisible.value = true;
}

function validateCreate(): boolean {
  if (!createForm.projectId) {
    createError.value = '请选择项目';
    return false;
  }
  const text = createForm.inputText.trim();
  if (text.length < 2 || text.length > 2000) {
    createError.value = '问题描述需在 2–2000 字之间';
    return false;
  }
  return true;
}

async function submitCreate(): Promise<void> {
  if (creating.value || !validateCreate()) {
    return;
  }
  creating.value = true;
  createError.value = '';
  try {
    const created = await createIssue({ projectId: createForm.projectId, inputText: createForm.inputText.trim() });
    // 从检索带入条款：创建后先挂用（失败不阻断，详情页可重选）
    if (carriedClauseId.value) {
      try {
        await patchIssue(created.issueId, { clauseId: carriedClauseId.value }, created.version);
      } catch {
        ElMessage.warning('条款挂用失败，可在详情页重新选择条款');
      }
    }
    createVisible.value = false;
    ElMessage.success('问题单已创建');
    goDetail(created.issueId);
  } catch (err) {
    createError.value = err instanceof Error ? err.message : '创建失败，请稍后重试';
  } finally {
    creating.value = false;
  }
}

onMounted(() => {
  // URL query 预选：?clauseId=&projectId=（来自 MatchView「带入问题单」）
  const queryClauseId = typeof route.query.clauseId === 'string' ? route.query.clauseId : '';
  const queryProjectId = typeof route.query.projectId === 'string' ? route.query.projectId : '';
  if (queryClauseId || queryProjectId) {
    carriedClauseId.value = queryClauseId;
    createForm.projectId = queryProjectId;
    createForm.inputText = SAMPLE_INPUT;
    createVisible.value = true;
  }
  void loadProjects();
  void loadList();
});
</script>

<template>
  <div class="issue-workbench">
    <PageHeader
      title="问题单（F3）"
      subtitle="把一句现场口语描述规范化为六要素问题单，AI 只抽取输入中明确出现的事实，缺项用追问补齐"
    >
      <template #actions>
        <el-button
          type="primary"
          @click="openCreateDialog"
        >
          新建问题单
        </el-button>
      </template>
    </PageHeader>

    <el-card
      shadow="never"
      class="filter-card"
    >
      <div class="filter-row">
        <el-select
          v-model="filters.states"
          class="filter-row__states"
          multiple
          collapse-tags
          collapse-tags-tooltip
          clearable
          placeholder="状态（可多选）"
        >
          <el-option
            v-for="option in ISSUE_STATE_OPTIONS"
            :key="option.value"
            :label="option.label"
            :value="option.value"
          />
        </el-select>
        <el-select
          v-model="filters.projectId"
          class="filter-row__project"
          clearable
          filterable
          placeholder="项目"
          :loading="projectsLoading"
        >
          <el-option
            v-for="project in projects"
            :key="project.id"
            :label="`${project.name}（${project.code}）`"
            :value="project.id"
          />
        </el-select>
        <el-input
          v-model="filters.q"
          class="filter-row__keyword"
          clearable
          placeholder="关键词（输入/规范描述模糊匹配）"
        />
        <el-switch
          v-model="filters.mine"
          active-text="仅我的"
        />
        <el-button
          size="default"
          plain
          type="primary"
          @click="applyTodoFilter"
        >
          我的待补充
        </el-button>
        <el-button
          size="default"
          @click="resetFilters"
        >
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
        empty-text="暂无问题单"
        @row-click="(row: IssueDto) => goDetail(row.issueId)"
      >
        <el-table-column
          label="编号"
          width="90"
        >
          <template #default="{ row }">
            <span class="issue-id">#{{ row.issueId }}</span>
          </template>
        </el-table-column>
        <el-table-column
          label="状态"
          width="110"
        >
          <template #default="{ row }">
            <el-tag
              size="small"
              :type="issueStateTagType(row.state)"
            >
              {{ formatIssueState(row.state) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="现场描述"
          min-width="240"
          show-overflow-tooltip
        >
          <template #default="{ row }">
            {{ row.inputText }}
          </template>
        </el-table-column>
        <el-table-column
          label="条款"
          width="120"
        >
          <template #default="{ row }">
            {{ row.clause?.clauseNo || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="扣分"
          width="150"
        >
          <template #default="{ row }">
            <span>{{ row.points !== null ? `${row.points} 分` : '—' }}</span>
            <el-tag
              class="points-tag"
              size="small"
              effect="plain"
              :type="pointsStateTagType(row.pointsState)"
            >
              {{ formatPointsState(row.pointsState) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="待补充"
          width="100"
          align="center"
        >
          <template #default="{ row }">
            <el-badge
              v-if="row.state === 'PENDING_FACTS' && row.missing && row.missing.length > 0"
              :value="row.missing.length"
              type="warning"
            >
              <span class="missing-text">缺项</span>
            </el-badge>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column
          label="更新时间"
          width="150"
        >
          <template #default="{ row }">
            {{ formatDateTime(row.updatedAt) }}
          </template>
        </el-table-column>
        <el-table-column
          label="操作"
          width="90"
          fixed="right"
        >
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              @click.stop="goDetail(row.issueId)"
            >
              查看
            </el-button>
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

    <el-dialog
      v-model="createVisible"
      title="新建问题单"
      width="560px"
      :close-on-click-modal="false"
    >
      <el-form label-width="72px">
        <el-form-item
          label="项目"
          required
        >
          <el-select
            v-model="createForm.projectId"
            filterable
            placeholder="选择项目"
            style="width: 100%"
          >
            <el-option
              v-for="project in projects"
              :key="project.id"
              :label="`${project.name}（${project.code}）`"
              :value="project.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          v-if="carriedClauseId"
          label="依据条款"
        >
          <el-tag
            size="small"
            type="success"
          >
            将挂用条款 #{{ carriedClauseId }}（来自标准匹配）
          </el-tag>
        </el-form-item>
        <el-form-item
          label="现场描述"
          required
        >
          <el-input
            v-model="createForm.inputText"
            type="textarea"
            :rows="4"
            maxlength="2000"
            show-word-limit
            placeholder="用一句口语描述现场问题，例如：风机机舱里有两具灭火器好久没检查了，压力表超压了。"
          />
        </el-form-item>
      </el-form>
      <div
        v-if="createError"
        class="create-error"
        role="alert"
      >
        {{ createError }}
      </div>
      <template #footer>
        <el-button @click="createVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="creating"
          @click="submitCreate"
        >
          创建并进入详情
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
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.filter-row__states {
  width: 220px;
}

.filter-row__project {
  width: 220px;
}

.filter-row__keyword {
  width: 240px;
}

.issue-id {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 13px;
}

.points-tag {
  margin-left: 6px;
}

.missing-text {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.create-error {
  font-size: 13px;
  color: var(--sa-danger);
}
</style>
