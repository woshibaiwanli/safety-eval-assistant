<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import RuleDetailDialog from '@/components/rule/RuleDetailDialog.vue';
import RuleFormDialog from '@/components/rule/RuleFormDialog.vue';
import RuleImportDialog from '@/components/rule/RuleImportDialog.vue';
import { getErrorMessage, toApiError, type ApiError } from '@/api/http';
import {
  deleteRule,
  disableRule,
  listRules,
  newRuleVersion,
  publishRule,
} from '@/api/rules';
import { useAuthStore } from '@/stores/auth';
import type { RuleLevel, RuleState, ScoringRule } from '@/types/rule';
import {
  RULE_LEVEL_OPTIONS,
  formatCalcMode,
  formatRuleFieldName,
  formatRuleFormula,
  formatRuleLevel,
  formatRuleState,
  formatScoringUnit,
  ruleLevelTagType,
  ruleStateTagType,
} from '@/utils/rule';

const auth = useAuthStore();
const isAdmin = computed(() => auth.hasRole('ADMIN'));

const STATE_OPTIONS: { value: RuleState; label: string }[] = [
  { value: 'DRAFT', label: '草稿' },
  { value: 'PUBLISHED', label: '已发布' },
  { value: 'DISABLED', label: '已停用' },
];

const loading = ref(false);
const loadError = ref<unknown>(null);
const items = ref<ScoringRule[]>([]);
const total = ref(0);
const query = reactive({
  page: 1,
  pageSize: 20,
  keyword: '',
  state: '' as RuleState | '',
  level: '' as RuleLevel | '',
});

const hasFilter = computed(
  () => query.keyword.trim().length > 0 || query.state !== '' || query.level !== '',
);

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const result = await listRules({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword.trim() || undefined,
      state: isAdmin.value && query.state ? query.state : undefined,
      level: query.level || undefined,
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
  query.state = '';
  query.level = '';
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

// ---------- 行内操作 ----------
const actionKey = ref('');

function showFieldErrors(apiError: ApiError, title: string): void {
  if (apiError.fieldErrors && apiError.fieldErrors.length > 0) {
    const lines = apiError.fieldErrors.map((item) => `${formatRuleFieldName(item.field)}：${item.reason || '输入不合法'}`);
    void ElMessageBox.alert(lines.join('；'), title, {
      type: 'warning',
      confirmButtonText: '知道了',
    });
    return;
  }
  ElMessage.error(apiError.detail || apiError.title || title);
}

async function refreshAfterActionError(apiError: ApiError): Promise<void> {
  if (apiError.code === 'SAE-RULE-2002') {
    ElMessage.warning('规则已被他人修改，已刷新最新数据，请确认后重试');
    await load();
    return;
  }
  if (apiError.code === 'SAE-RULE-1003') {
    ElMessage.warning(apiError.detail || '规则状态已变化，请刷新后重试');
    await load();
    return;
  }
  if (apiError.code === 'SAE-RULE-2001') {
    ElMessage.warning(apiError.detail || '规则不存在或无权访问');
    await load();
  }
}

async function handlePublish(rule: ScoringRule): Promise<void> {
  if (actionKey.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认发布规则「${rule.ruleCode} v${rule.ruleVersion}：${rule.title}」？发布后不可原地修改，如需调整需新建版本后重新发布；同一规则编码的旧发布版本将自动停用。`,
      '发布规则',
      { type: 'warning', confirmButtonText: '确认发布', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  actionKey.value = `${rule.ruleId}:publish`;
  try {
    await publishRule(rule.ruleId, rule.version);
    ElMessage.success(`规则 ${rule.ruleCode} v${rule.ruleVersion} 已发布`);
    await load();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-RULE-1001') {
      showFieldErrors(apiError, '规则校验未通过，无法发布');
      return;
    }
    await refreshAfterActionError(apiError);
    if (
      !['SAE-RULE-2002', 'SAE-RULE-1003', 'SAE-RULE-2001'].includes(apiError.code)
    ) {
      ElMessage.error(getErrorMessage(err));
    }
  } finally {
    actionKey.value = '';
  }
}

async function handleDelete(rule: ScoringRule): Promise<void> {
  if (actionKey.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认删除规则草稿「${rule.ruleCode} v${rule.ruleVersion}：${rule.title}」？删除后不可恢复；若该规则编码只有这一条记录，删除后可重新创建同编码规则。`,
      '删除规则草稿',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  actionKey.value = `${rule.ruleId}:delete`;
  try {
    await deleteRule(rule.ruleId, rule.version);
    ElMessage.success('规则草稿已删除');
    if (items.value.length === 1 && query.page > 1) {
      query.page -= 1;
    }
    await load();
  } catch (err) {
    const apiError = toApiError(err);
    await refreshAfterActionError(apiError);
    if (!['SAE-RULE-2002', 'SAE-RULE-1003', 'SAE-RULE-2001'].includes(apiError.code)) {
      ElMessage.error(getErrorMessage(err));
    }
  } finally {
    actionKey.value = '';
  }
}

async function handleDisable(rule: ScoringRule): Promise<void> {
  if (actionKey.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认停用规则「${rule.ruleCode} v${rule.ruleVersion}：${rule.title}」？停用后评估员将不再看到该规则，且不可恢复（如需恢复请新建版本后重新发布）。`,
      '停用规则',
      { type: 'warning', confirmButtonText: '确认停用', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  actionKey.value = `${rule.ruleId}:disable`;
  try {
    await disableRule(rule.ruleId, rule.version);
    ElMessage.success(`规则 ${rule.ruleCode} v${rule.ruleVersion} 已停用`);
    await load();
  } catch (err) {
    const apiError = toApiError(err);
    await refreshAfterActionError(apiError);
    if (!['SAE-RULE-2002', 'SAE-RULE-1003', 'SAE-RULE-2001'].includes(apiError.code)) {
      ElMessage.error(getErrorMessage(err));
    }
  } finally {
    actionKey.value = '';
  }
}

async function handleNewVersion(rule: ScoringRule): Promise<void> {
  if (actionKey.value) {
    return;
  }
  actionKey.value = `${rule.ruleId}:newVersion`;
  try {
    const created = await newRuleVersion(rule.ruleId);
    ElMessage.success(`已基于 v${rule.ruleVersion} 创建草稿版本 v${created.ruleVersion}，请编辑后发布`);
    await load();
    formRule.value = created;
    formVisible.value = true;
  } catch (err) {
    const apiError = toApiError(err);
    await refreshAfterActionError(apiError);
    if (!['SAE-RULE-2002', 'SAE-RULE-1003', 'SAE-RULE-2001'].includes(apiError.code)) {
      ElMessage.error(getErrorMessage(err));
    }
  } finally {
    actionKey.value = '';
  }
}

// ---------- 弹窗 ----------
const formVisible = ref(false);
const formRule = ref<ScoringRule | null>(null);
const viewVisible = ref(false);
const viewRule = ref<ScoringRule | null>(null);
const importVisible = ref(false);

function openCreate(): void {
  formRule.value = null;
  formVisible.value = true;
}

function handleEdit(rule: ScoringRule): void {
  formRule.value = rule;
  formVisible.value = true;
}

function handleView(rule: ScoringRule): void {
  viewRule.value = rule;
  viewVisible.value = true;
}

function handleFormSaved(): void {
  void load();
}

async function handleFormConflict(): Promise<void> {
  ElMessage.warning('规则已被他人修改，已刷新最新数据，请重新编辑');
  await load();
}

async function handleFormStale(): Promise<void> {
  await load();
}

async function handleImported(): Promise<void> {
  query.page = 1;
  await load();
}

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="rules-page">
    <PageHeader
      title="评分规则库"
      subtitle="扣分由规则引擎按规则表确定性计算；已发布规则不可原地修改，需新建版本后重新发布。"
    >
      <template #actions>
        <template v-if="isAdmin">
          <el-button @click="importVisible = true">
            Excel 导入
          </el-button>
          <el-button
            type="primary"
            @click="openCreate"
          >
            新建规则
          </el-button>
        </template>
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
          placeholder="搜索规则编码、规则名称或问题类型"
          clearable
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
        <el-select
          v-if="isAdmin"
          v-model="query.state"
          class="filter-row__select"
          placeholder="全部状态"
          clearable
        >
          <el-option
            v-for="item in STATE_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
        <el-select
          v-model="query.level"
          class="filter-row__select"
          placeholder="全部等级"
          clearable
        >
          <el-option
            v-for="item in RULE_LEVEL_OPTIONS"
            :key="item.value"
            :label="item.label"
            :value="item.value"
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
          :title="hasFilter ? '没有符合条件的规则' : isAdmin ? '还没有评分规则' : '暂无已发布的评分规则'"
          :description="
            hasFilter
              ? '可以调整关键字或筛选条件后再查询。'
              : isAdmin
                ? '可以点击“Excel 导入”批量导入规则，或新建规则草稿后发布。已发布规则不可原地修改，需新建版本后重新发布。'
                : '规则发布后才会出现在评分规则库中，请联系管理员发布规则。'
          "
        >
          <template #actions>
            <el-button
              v-if="hasFilter"
              @click="handleReset"
            >
              清空筛选
            </el-button>
            <template v-else-if="isAdmin">
              <el-button @click="importVisible = true">
                Excel 导入
              </el-button>
              <el-button
                type="primary"
                @click="openCreate"
              >
                新建规则
              </el-button>
            </template>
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
            row-key="ruleId"
            stripe
          >
            <el-table-column
              prop="ruleCode"
              label="规则编码"
              width="140"
              show-overflow-tooltip
            />
            <el-table-column
              label="版本"
              width="64"
            >
              <template #default="{ row }">
                v{{ row.ruleVersion }}
              </template>
            </el-table-column>
            <el-table-column
              prop="title"
              label="规则名称"
              min-width="210"
              show-overflow-tooltip
            />
            <el-table-column
              label="等级"
              width="78"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="ruleLevelTagType(row.level)"
                >
                  {{ formatRuleLevel(row.level) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="计算方式"
              min-width="230"
            >
              <template #default="{ row }">
                <div>{{ formatCalcMode(row.calcMode) }}</div>
                <div class="formula-text">
                  {{ formatRuleFormula(row as ScoringRule) }}
                </div>
              </template>
            </el-table-column>
            <el-table-column
              label="计分单位"
              width="90"
            >
              <template #default="{ row }">
                {{ formatScoringUnit(row.scoringUnit) }}
              </template>
            </el-table-column>
            <el-table-column
              label="关联条款"
              width="96"
            >
              <template #default="{ row }">
                {{ row.clauseId ? `#${row.clauseId}` : '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="状态"
              width="90"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="ruleStateTagType(row.state)"
                >
                  {{ formatRuleState(row.state) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="当前生效"
              width="90"
            >
              <template #default="{ row }">
                <el-tag
                  v-if="row.isCurrent && row.state === 'PUBLISHED'"
                  size="small"
                  type="success"
                  effect="plain"
                >
                  当前
                </el-tag>
                <span v-else>—</span>
              </template>
            </el-table-column>
            <el-table-column
              label="操作"
              :width="isAdmin ? 220 : 80"
              fixed="right"
            >
              <template #default="{ row }">
                <template v-if="isAdmin">
                  <template v-if="row.state === 'DRAFT'">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      :disabled="actionKey !== ''"
                      @click="handleEdit(row as ScoringRule)"
                    >
                      编辑
                    </el-button>
                    <el-button
                      link
                      type="success"
                      size="small"
                      :disabled="actionKey !== '' && actionKey !== `${row.ruleId}:publish`"
                      :loading="actionKey === `${row.ruleId}:publish`"
                      @click="handlePublish(row as ScoringRule)"
                    >
                      发布
                    </el-button>
                    <el-button
                      link
                      type="danger"
                      size="small"
                      :disabled="actionKey !== '' && actionKey !== `${row.ruleId}:delete`"
                      :loading="actionKey === `${row.ruleId}:delete`"
                      @click="handleDelete(row as ScoringRule)"
                    >
                      删除
                    </el-button>
                  </template>
                  <template v-else>
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="handleView(row as ScoringRule)"
                    >
                      查看
                    </el-button>
                    <el-button
                      link
                      type="primary"
                      size="small"
                      :disabled="actionKey !== '' && actionKey !== `${row.ruleId}:newVersion`"
                      :loading="actionKey === `${row.ruleId}:newVersion`"
                      @click="handleNewVersion(row as ScoringRule)"
                    >
                      新建版本
                    </el-button>
                    <el-button
                      v-if="row.state === 'PUBLISHED' && row.isCurrent"
                      link
                      type="warning"
                      size="small"
                      :disabled="actionKey !== '' && actionKey !== `${row.ruleId}:disable`"
                      :loading="actionKey === `${row.ruleId}:disable`"
                      @click="handleDisable(row as ScoringRule)"
                    >
                      停用
                    </el-button>
                  </template>
                </template>
                <template v-else>
                  <el-button
                    link
                    type="primary"
                    size="small"
                    @click="handleView(row as ScoringRule)"
                  >
                    查看
                  </el-button>
                </template>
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

    <RuleFormDialog
      v-model="formVisible"
      :rule="formRule"
      @saved="handleFormSaved"
      @conflict="handleFormConflict"
      @stale="handleFormStale"
    />

    <RuleDetailDialog
      v-model="viewVisible"
      :rule="viewRule"
    />

    <RuleImportDialog
      v-model="importVisible"
      @imported="handleImported"
    />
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
  width: 320px;
}

.filter-row__select {
  width: 150px;
}

.formula-text {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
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
