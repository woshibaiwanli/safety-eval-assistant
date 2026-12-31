<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import DocumentFormDialog from '@/components/kb/DocumentFormDialog.vue';
import IndexManageDialog from '@/components/kb/IndexManageDialog.vue';
import { getErrorMessage } from '@/api/http';
import { importDemoData } from '@/api/demo';
import { listDocuments } from '@/api/kb';
import { useAuthStore } from '@/stores/auth';
import type { StandardDocument } from '@/types/kb';
import {
  documentStatusTagType,
  formatDocumentStatus,
  formatSourceType,
  sourceTypeTagType,
} from '@/utils/kb';

const router = useRouter();
const auth = useAuthStore();
const isAdmin = computed(() => auth.hasRole('ADMIN'));

const loading = ref(false);
const loadError = ref<unknown>(null);
const items = ref<StandardDocument[]>([]);
const total = ref(0);
const query = reactive({ page: 1, pageSize: 20, keyword: '' });
/** 仅 ASSESSOR 生效：包含已废止/已被替代的标准；ADMIN 默认就是全量 */
const includeInactive = ref(false);

const hasFilter = computed(() => query.keyword.trim().length > 0 || (!isAdmin.value && includeInactive.value));

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  try {
    const result = await listDocuments({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword.trim() || undefined,
      includeInactive: !isAdmin.value && includeInactive.value ? true : undefined,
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
  includeInactive.value = false;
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

function openDetail(row: StandardDocument): void {
  void router.push({ name: 'document-detail', params: { docId: row.documentId } });
}

// ---------- 索引管理（ADMIN） ----------
const indexManageVisible = ref(false);

// ---------- 新建题录 ----------
const createVisible = ref(false);

function openCreate(): void {
  createVisible.value = true;
}

function handleCreated(doc: StandardDocument): void {
  // 新建后直接进入详情页，便于继续创建版本、上传原文
  void router.push({ name: 'document-detail', params: { docId: doc.documentId } });
}

// ---------- 导入演示数据 ----------
const importing = ref(false);

async function handleImportDemo(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '将导入一套合成演示数据：1 个合成标准（44 条已发布条款与切片）、3 条评分规则、1 个示范项目与企业档案。重复导入会覆盖旧的演示数据，不影响其他数据。是否继续？',
      '导入演示数据',
      { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  importing.value = true;
  try {
    const result = await importDemoData();
    ElMessage.success(
      `演示数据已导入：标准 ${result.documents} 个、版本 ${result.versions} 个、条款 ${result.clauses} 条、切片 ${result.chunks} 个、规则 ${result.rules} 条、项目 ${result.projects} 个`,
    );
    query.page = 1;
    query.keyword = '';
    await load();
  } catch (err) {
    ElMessage.error(getErrorMessage(err));
  } finally {
    importing.value = false;
  }
}

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="kb-page">
    <PageHeader
      title="标准知识库"
      subtitle="标准原文逐字入库，未发布/未校对不可检索。"
    >
      <template #actions>
        <template v-if="isAdmin">
          <el-button @click="indexManageVisible = true">
            索引管理
          </el-button>
          <el-button
            :loading="importing"
            @click="handleImportDemo"
          >
            导入演示数据
          </el-button>
          <el-button
            type="primary"
            @click="openCreate"
          >
            新建标准题录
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
          placeholder="搜索标准名称、编号或发布机构"
          clearable
          @keyup.enter="handleSearch"
          @clear="handleSearch"
        />
        <el-switch
          v-if="isAdmin"
          :model-value="true"
          disabled
        />
        <span
          v-if="isAdmin"
          class="filter-row__hint"
        >管理员默认可见全部标准（含草稿、已废止、已被替代）</span>
        <template v-else>
          <el-switch
            v-model="includeInactive"
            active-text="包含已废止/已被替代"
            @change="handleSearch"
          />
        </template>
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
          :title="hasFilter ? '没有符合条件的标准' : isAdmin ? '还没有标准题录' : '暂无已发布标准'"
          :description="
            hasFilter
              ? '可以调整关键字或筛选条件后再查询。'
              : isAdmin
                ? '可以点击“导入演示数据”一键导入合成演示标准，或新建标准题录后上传原文进行解析与校对。'
                : '标准发布后才会出现在知识库中，请联系管理员发布标准。'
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
              <el-button
                :loading="importing"
                @click="handleImportDemo"
              >
                导入演示数据
              </el-button>
              <el-button
                type="primary"
                @click="openCreate"
              >
                新建标准题录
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
            row-key="documentId"
            stripe
          >
            <el-table-column
              label="标准名称"
              min-width="260"
              show-overflow-tooltip
            >
              <template #default="{ row }">
                <span class="name-cell">{{ row.name }}</span>
                <el-tag
                  v-if="row.isCustomUnverified"
                  class="name-cell__tag"
                  type="warning"
                  size="small"
                >
                  未官方核验
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              prop="standardNo"
              label="标准编号"
              width="160"
              show-overflow-tooltip
            />
            <el-table-column
              label="来源类型"
              width="110"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  effect="plain"
                  :type="sourceTypeTagType(row.sourceType)"
                >
                  {{ formatSourceType(row.sourceType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="当前版本"
              width="150"
              show-overflow-tooltip
            >
              <template #default="{ row }">
                {{ row.currentVersion?.versionLabel ?? '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="实施日期"
              width="120"
            >
              <template #default="{ row }">
                {{ row.effectiveDate ?? '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="状态"
              width="100"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="documentStatusTagType(row.effectStatus, row.lifecycleState)"
                >
                  {{ formatDocumentStatus(row.effectStatus, row.lifecycleState) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="条款数"
              width="90"
            >
              <template #default="{ row }">
                {{ row.currentVersion?.publishedClauseCount ?? '—' }}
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
                  @click="openDetail(row as StandardDocument)"
                >
                  查看详情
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

    <DocumentFormDialog
      v-model="createVisible"
      :document="null"
      @saved="handleCreated"
    />
    <IndexManageDialog
      v-if="isAdmin"
      v-model="indexManageVisible"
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

.filter-row__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.name-cell {
  font-weight: 500;
}

.name-cell__tag {
  margin-left: 8px;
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
