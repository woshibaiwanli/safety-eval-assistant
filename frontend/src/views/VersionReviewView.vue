<script setup lang="ts">
import { computed, h, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { UploadFile, UploadInstance } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import ApplyTagsDialog from '@/components/kb/ApplyTagsDialog.vue';
import ClauseEditDialog from '@/components/kb/ClauseEditDialog.vue';
import ClauseSplitDialog from '@/components/kb/ClauseSplitDialog.vue';
import DeactivateDialog from '@/components/kb/DeactivateDialog.vue';
import { useJobPolling } from '@/composables/useJobPolling';
import { ApiError, getErrorMessage, toApiError } from '@/api/http';
import {
  deleteClause,
  getDocument,
  getVersion,
  listClauses,
  mergeClause,
  publishCheck,
  publishVersion,
  reindexVersion,
  submitParse,
  updateVersion,
  uploadVersionSource,
  type UpdateVersionPayload,
} from '@/api/kb';
import { useAuthStore } from '@/stores/auth';
import type {
  ApplyTagsResult,
  KbClause,
  PublishCheck,
  PublishCheckItem,
  StandardDocument,
  StandardVersion,
} from '@/types/kb';
import type { Job } from '@/types/job';
import { formatDateTime } from '@/utils/format';
import {
  collectDomainTags,
  formatCheckCode,
  formatMandatory,
  formatParseState,
  formatVersionStatus,
  isParseBusy,
  mandatoryTagType,
  parseStateTagType,
  summarizeClauseText,
  versionStatusTagType,
  formatAnchorPages,
} from '@/utils/kb';
import { formatJobState, jobProgressPercent } from '@/utils/job';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const isAdmin = computed(() => auth.hasRole('ADMIN'));

const versionId = computed(() => String(route.params.versionId ?? ''));

const loading = ref(false);
const loadError = ref<unknown>(null);
const notFoundError = ref<ApiError | null>(null);
const version = ref<StandardVersion | null>(null);
const document = ref<StandardDocument | null>(null);

const isDraft = computed(() => version.value?.effectStatus === 'DRAFT');
const canEdit = computed(() => isAdmin.value && isDraft.value);
const isEffectiveCurrent = computed(
  () => version.value?.effectStatus === 'EFFECTIVE' && version.value?.isCurrent === true,
);
const isCustomUnverified = computed(
  () => Boolean(version.value?.isCustomUnverified || document.value?.isCustomUnverified),
);
const docDisplayName = computed(() => document.value?.name || `标准 #${version.value?.documentId ?? ''}`);

function buildNotFound(apiError: ApiError): ApiError {
  return new ApiError({
    status: 404,
    code: apiError.code || 'SAE-KB-2001',
    title: apiError.title || '标准不存在',
    detail: '标准不存在或无权访问',
    traceId: apiError.traceId,
  });
}

async function loadDocument(docIdOverride?: string): Promise<void> {
  const docId = docIdOverride ?? version.value?.documentId;
  if (!docId) {
    return;
  }
  try {
    const detail = await getDocument(docId);
    document.value = detail.document;
  } catch {
    // 文档信息仅用于标题与未核验标签展示，失败不阻断校对页
  }
}

/** 重新拉取版本；不覆盖用户在“版本信息”表单里尚未保存的输入 */
async function reloadVersion(): Promise<StandardVersion | null> {
  try {
    const latest = await getVersion(versionId.value);
    version.value = latest;
    return latest;
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.code === 'SAE-KB-2001') {
      notFoundError.value = buildNotFound(apiError);
      version.value = null;
    } else {
      ElMessage.error(getErrorMessage(err));
    }
    return null;
  }
}

async function loadAll(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  notFoundError.value = null;
  stopParseWatch();
  stopParsePolling();
  check.value = null;
  checkError.value = '';
  try {
    const loaded = await getVersion(versionId.value);
    version.value = loaded;
    document.value = null;
    await loadDocument(loaded.documentId);
    syncVersionForm(loaded);
    clauseQuery.page = 1;
    clauseQuery.keyword = '';
    highlightClauseId.value = '';
    await loadClauses();
    if (isDraft.value && isAdmin.value) {
      ensureParseWatch();
    }
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.code === 'SAE-KB-2001') {
      notFoundError.value = buildNotFound(apiError);
      version.value = null;
    } else {
      loadError.value = err;
    }
  } finally {
    loading.value = false;
  }
}

const refreshing = ref(false);

async function handleRefresh(): Promise<void> {
  refreshing.value = true;
  try {
    const latest = await reloadVersion();
    if (latest) {
      await loadDocument(latest.documentId);
      await loadClauses();
      invalidateCheck();
      ElMessage.success('已刷新版本与条款');
    }
  } finally {
    refreshing.value = false;
  }
}

function goBack(): void {
  if (version.value) {
    void router.push({ name: 'document-detail', params: { docId: version.value.documentId } });
    return;
  }
  if (document.value) {
    void router.push({ name: 'document-detail', params: { docId: document.value.documentId } });
    return;
  }
  void router.push({ name: 'knowledge-base' });
}

// ---------- 版本信息（核对人 / 核对日期 / 实施日期 / 发布备注） ----------
const infoForm = reactive({
  reviewerName: '',
  reviewerDate: null as string | null,
  effectiveDate: null as string | null,
  note: '',
});
const savingInfo = ref(false);
const infoError = ref('');
const infoTraceId = ref('');
const infoFieldErrors = ref<Record<string, string>>({});

function syncVersionForm(target: StandardVersion | null): void {
  infoForm.reviewerName = target?.reviewerName ?? '';
  infoForm.reviewerDate = target?.reviewerDate ?? null;
  infoForm.effectiveDate = target?.effectiveDate ?? null;
  infoForm.note = target?.publishedNote ?? '';
  infoError.value = '';
  infoTraceId.value = '';
  infoFieldErrors.value = {};
}

function setInfoDate(field: 'reviewerDate' | 'effectiveDate', value: unknown): void {
  infoForm[field] = typeof value === 'string' && value ? value : null;
}

async function saveVersionInfo(): Promise<void> {
  const current = version.value;
  if (!current || !canEdit.value) {
    return;
  }
  infoError.value = '';
  infoTraceId.value = '';
  infoFieldErrors.value = {};
  const reviewerName = infoForm.reviewerName.trim();
  if (reviewerName.length > 64) {
    infoFieldErrors.value = { reviewerName: '核对人不超过 64 个字符' };
    return;
  }
  if (infoForm.note.length > 500) {
    infoFieldErrors.value = { note: '发布备注不超过 500 个字符' };
    return;
  }
  const payload: UpdateVersionPayload = { reviewerName, note: infoForm.note };
  if (infoForm.reviewerDate) {
    payload.reviewerDate = infoForm.reviewerDate;
  }
  if (infoForm.effectiveDate) {
    payload.effectiveDate = infoForm.effectiveDate;
  }
  savingInfo.value = true;
  try {
    const saved = await updateVersion(current.versionId, payload, current.version);
    version.value = saved;
    syncVersionForm(saved);
    invalidateCheck();
    ElMessage.success('版本信息已保存；如修改了核对或实施信息，请重新执行发布前校验');
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2006') {
      ElMessage.warning('版本信息已被他人修改，已刷新最新数据，请确认后重新填写');
      const latest = await reloadVersion();
      if (latest) {
        syncVersionForm(latest);
      }
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      infoError.value = apiError.detail || '版本已发布或不可编辑，无法修改版本信息';
      await reloadVersion();
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      infoFieldErrors.value = mapped;
      return;
    }
    infoError.value = apiError.detail || apiError.title || '保存失败，请稍后重试';
    infoTraceId.value = apiError.traceId ?? '';
  } finally {
    savingInfo.value = false;
  }
}

// ---------- 上传与解析 ----------
const uploadRef = ref<UploadInstance>();
const uploading = ref(false);
const parseSubmitting = ref(false);
const parseErrorLocal = ref('');
const parsePercent = ref(0);

const {
  job: parseJob,
  polling: parsePolling,
  start: startParsePolling,
  stop: stopParsePolling,
} = useJobPolling({
  onUpdate: (job) => {
    parsePercent.value = jobProgressPercent(job);
  },
  onFinished: (job) => {
    void handleParseFinished(job);
  },
  onError: (err) => {
    // 轮询失败不覆盖版本状态；4xx 会停止轮询，由页面按钮让用户重试
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.status === 403) {
      parseErrorLocal.value = `查询解析任务失败：${getErrorMessage(err)}`;
    }
  },
});

const parseBusy = computed(
  () =>
    uploading.value ||
    parseSubmitting.value ||
    parsePolling.value ||
    isParseBusy(version.value?.parseState),
);

function fileExtension(name: string): string {
  const index = name.lastIndexOf('.');
  return index >= 0 ? name.slice(index + 1).toLowerCase() : '';
}

async function confirmReplaceClauses(actionText: string): Promise<boolean> {
  const count = version.value?.clauseCount ?? 0;
  if (count <= 0) {
    return true;
  }
  try {
    await ElMessageBox.confirm(
      `当前版本已有 ${count} 条草稿条款，${actionText}会先软删除并替换这些条款（原有编辑内容将丢失），是否继续？`,
      '确认替换草稿条款',
      { type: 'warning', confirmButtonText: '继续', cancelButtonText: '取消' },
    );
    return true;
  } catch {
    return false;
  }
}

async function startParse(fileId: string): Promise<void> {
  parseSubmitting.value = true;
  parseErrorLocal.value = '';
  parsePercent.value = 0;
  try {
    const job = await submitParse(versionId.value, fileId);
    startParsePolling(job);
    await reloadVersion();
    invalidateCheck();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2003') {
      parseErrorLocal.value = apiError.detail || '版本已发布或不可解析';
      await reloadVersion();
      return;
    }
    parseErrorLocal.value = `提交解析失败：${getErrorMessage(err)}`;
  } finally {
    parseSubmitting.value = false;
  }
}

async function handleUploadChange(uploadFile: UploadFile): Promise<void> {
  const raw = uploadFile.raw;
  uploadRef.value?.clearFiles();
  if (!raw || !canEdit.value) {
    return;
  }
  const ext = fileExtension(raw.name);
  if (ext !== 'pdf' && ext !== 'docx') {
    ElMessage.error('仅支持 PDF 或 DOCX 文件');
    return;
  }
  const confirmed = await confirmReplaceClauses('解析新文件');
  if (!confirmed) {
    return;
  }
  uploading.value = true;
  parseErrorLocal.value = '';
  try {
    const uploaded = await uploadVersionSource(versionId.value, raw);
    ElMessage.success(`源文件「${uploaded.fileName}」已上传，开始解析…`);
    const latest = await reloadVersion();
    if (!latest || latest.effectStatus !== 'DRAFT') {
      ElMessage.warning('版本已不是草稿状态，无法解析');
      return;
    }
    await startParse(uploaded.fileId);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2003') {
      parseErrorLocal.value = apiError.detail || '版本已发布，不可上传源文件';
      await reloadVersion();
      return;
    }
    parseErrorLocal.value = `上传失败：${getErrorMessage(err)}`;
  } finally {
    uploading.value = false;
  }
}

async function handleReparse(): Promise<void> {
  const current = version.value;
  if (!current?.sourceFileId || !canEdit.value || parseBusy.value) {
    return;
  }
  const confirmed = await confirmReplaceClauses('重新解析当前源文件');
  if (!confirmed) {
    return;
  }
  await startParse(current.sourceFileId);
}

async function handleParseFinished(job: Job): Promise<void> {
  parsePercent.value = job.state === 'SUCCEEDED' ? 100 : parsePercent.value;
  parseErrorLocal.value = '';
  const latest = await reloadVersion();
  await loadClauses();
  invalidateCheck();
  if (job.state === 'SUCCEEDED') {
    const rawCount = job.result ? job.result.clauseCount : undefined;
    const count = typeof rawCount === 'number' ? rawCount : latest?.clauseCount;
    ElMessage.success(typeof count === 'number' ? `解析完成，共识别 ${count} 条条款` : '解析完成');
  } else if (job.state === 'FAILED') {
    ElMessage.error(job.errorMessage || '解析失败，请查看失败原因');
  } else if (job.state === 'CANCELLED') {
    ElMessage.warning('解析任务已取消');
  }
}

// 进入页面时版本仍在排队/解析中：轮询版本状态直到出结果（任务可能由上一次会话提交）
let parseWatchTimer: ReturnType<typeof setTimeout> | null = null;
let parseWatching = false;

function stopParseWatch(): void {
  parseWatching = false;
  if (parseWatchTimer !== null) {
    clearTimeout(parseWatchTimer);
    parseWatchTimer = null;
  }
}

function ensureParseWatch(): void {
  stopParseWatch();
  if (!canEdit.value || !isParseBusy(version.value?.parseState)) {
    return;
  }
  parseWatching = true;
  const tickWatch = (delay: number): void => {
    if (!parseWatching) {
      return;
    }
    parseWatchTimer = setTimeout(() => {
      void (async () => {
        if (!parseWatching) {
          return;
        }
        const latest = await reloadVersion();
        if (!parseWatching) {
          return;
        }
        if (!latest || !isParseBusy(latest.parseState)) {
          parseWatching = false;
          await loadClauses();
          invalidateCheck();
          if (latest?.parseState === 'PARSED') {
            ElMessage.success('解析已完成');
          } else if (latest?.parseState === 'FAILED') {
            ElMessage.error(latest.parseErrorMessage || '解析失败');
          }
          return;
        }
        tickWatch(Math.min(5000, delay + 500));
      })();
    }, delay);
  };
  tickWatch(1500);
}

// ---------- 条款列表 ----------
const clauses = ref<KbClause[]>([]);
const clauseTotal = ref(0);
const clauseLoading = ref(false);
const clauseError = ref<unknown>(null);
const clauseQuery = reactive({ page: 1, pageSize: 20, keyword: '' });
const tagPool = ref<string[]>([]);
const highlightClauseId = ref('');
const clauseTableWrap = ref<HTMLElement | null>(null);
let clauseRequestSeq = 0;

const clauseKeyword = computed(() => clauseQuery.keyword.trim().length > 0);

async function loadClauses(): Promise<void> {
  const seq = ++clauseRequestSeq;
  clauseLoading.value = true;
  clauseError.value = null;
  try {
    const result = await listClauses(versionId.value, {
      page: clauseQuery.page,
      pageSize: clauseQuery.pageSize,
      keyword: clauseQuery.keyword.trim() || undefined,
      view: 'REVIEW',
    });
    if (seq !== clauseRequestSeq) {
      return;
    }
    clauses.value = result.items ?? [];
    clauseTotal.value = result.total ?? 0;
    tagPool.value = collectDomainTags(clauses.value, tagPool.value);
    if (clauses.value.length === 0 && clauseQuery.page > 1 && clauseTotal.value > 0) {
      clauseQuery.page -= 1;
      await loadClauses();
    }
  } catch (err) {
    if (seq !== clauseRequestSeq) {
      return;
    }
    clauses.value = [];
    clauseTotal.value = 0;
    clauseError.value = err;
  } finally {
    if (seq === clauseRequestSeq) {
      clauseLoading.value = false;
    }
  }
}

function handleClauseSearch(): void {
  clauseQuery.page = 1;
  highlightClauseId.value = '';
  void loadClauses();
}

function handleClauseReset(): void {
  clauseQuery.keyword = '';
  clauseQuery.page = 1;
  highlightClauseId.value = '';
  void loadClauses();
}

function handleClausePageChange(page: number): void {
  clauseQuery.page = page;
  void loadClauses();
}

function handleClausePageSizeChange(pageSize: number): void {
  clauseQuery.pageSize = pageSize;
  clauseQuery.page = 1;
  void loadClauses();
}

function clauseRowClassName({ row }: { row: KbClause }): string {
  return row.clauseId === highlightClauseId.value ? 'clause-row--highlight' : '';
}

/** 条款写操作后统一刷新：清校验结果 → 刷新条款 → 刷新版本（条款数） */
async function refreshAfterClauseChange(): Promise<void> {
  invalidateCheck();
  await loadClauses();
  await reloadVersion();
}

async function handleClauseConflict(): Promise<void> {
  ElMessage.warning('条款已被他人修改，已刷新最新条款列表，请重新编辑');
  await refreshAfterClauseChange();
}

async function handleClauseStale(): Promise<void> {
  await refreshAfterClauseChange();
}

// ---------- 条款编辑 / 新增 / 查看 ----------
const editVisible = ref(false);
const editMode = ref<'create' | 'edit' | 'view'>('create');
const activeClause = ref<KbClause | null>(null);

function openCreateClause(): void {
  activeClause.value = null;
  editMode.value = 'create';
  editVisible.value = true;
}

function openEditClause(row: KbClause): void {
  activeClause.value = row;
  editMode.value = 'edit';
  editVisible.value = true;
}

function openViewClause(row: KbClause): void {
  activeClause.value = row;
  editMode.value = 'view';
  editVisible.value = true;
}

// ---------- 拆分 ----------
const splitVisible = ref(false);
const splitTarget = ref<KbClause | null>(null);

function openSplit(row: KbClause): void {
  splitTarget.value = row;
  splitVisible.value = true;
}

// ---------- 合并 / 删除 ----------
const mergingId = ref('');
const deletingId = ref('');

function isLastClauseRow(index: number): boolean {
  const absoluteIndex = (clauseQuery.page - 1) * clauseQuery.pageSize + index + 1;
  return absoluteIndex >= clauseTotal.value;
}

function excerpt(text: string, max = 40): string {
  const flat = (text ?? '').replace(/\s+/g, ' ').trim();
  return flat.length > max ? `${flat.slice(0, max)}…` : flat;
}

async function handleMerge(row: KbClause, index: number): Promise<void> {
  const next = clauses.value[index + 1];
  if (!next) {
    ElMessage.info('当前页没有下一条条款可合并');
    return;
  }
  if (mergingId.value || deletingId.value) {
    return;
  }
  const content = h('div', { style: 'line-height: 22px;' }, [
    h('p', { style: 'margin: 0 0 6px;' }, '将把以下两条相邻条款合并为一条：'),
    h('p', { style: 'margin: 0 0 4px;' }, `${row.clauseNo} ${row.title || '（无标题）'}：${excerpt(row.textContent)}`),
    h('p', { style: 'margin: 0 0 6px;' }, `${next.clauseNo} ${next.title || '（无标题）'}：${excerpt(next.textContent)}`),
    h(
      'p',
      { style: 'margin: 0; color: #64748b; font-size: 12px;' },
      '合并规则：正文以换行拼接，锚点合并，标签取并集，强制属性取更强，下一条条款将被删除。',
    ),
  ]);
  try {
    await ElMessageBox.confirm(content, '合并到下一条', {
      type: 'warning',
      confirmButtonText: '确认合并',
      cancelButtonText: '取消',
    });
  } catch {
    return;
  }
  mergingId.value = row.clauseId;
  try {
    const merged = await mergeClause(row.clauseId, { nextClauseId: next.clauseId }, row.version);
    ElMessage.success(`已合并为「${merged.clauseNo}」`);
    await refreshAfterClauseChange();
  } catch (err) {
    await handleClauseActionError(err, '合并失败');
  } finally {
    mergingId.value = '';
  }
}

async function handleDelete(row: KbClause): Promise<void> {
  if (mergingId.value || deletingId.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      `确认删除条款「${row.clauseNo} ${row.title || ''}」？删除后该条款不再参与发布，后续条款排序号会自动重排。`,
      '删除条款',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  deletingId.value = row.clauseId;
  try {
    await deleteClause(row.clauseId, row.version);
    ElMessage.success('条款已删除');
    await refreshAfterClauseChange();
  } catch (err) {
    await handleClauseActionError(err, '删除失败');
  } finally {
    deletingId.value = '';
  }
}

async function handleClauseActionError(err: unknown, actionText: string): Promise<void> {
  const apiError = toApiError(err);
  if (apiError.code === 'SAE-KB-2005') {
    ElMessage.warning('条款已被他人修改，已刷新最新条款列表，请重试');
    await refreshAfterClauseChange();
    return;
  }
  if (apiError.code === 'SAE-KB-2003') {
    ElMessage.warning(apiError.detail || '版本已发布或不可编辑');
    await refreshAfterClauseChange();
    return;
  }
  if (apiError.code === 'SAE-KB-1004') {
    ElMessage.error(apiError.detail || `${actionText}：只能合并相邻的下一条条款`);
    await loadClauses();
    return;
  }
  ElMessage.error(`${actionText}：${getErrorMessage(err)}`);
}

// ---------- 批量设置标签 ----------
const tagsVisible = ref(false);

function openApplyTags(): void {
  tagsVisible.value = true;
}

async function handleApplyTagsSaved(_result: ApplyTagsResult): Promise<void> {
  void _result;
  await refreshAfterClauseChange();
}

// ---------- 发布前校验与发布 ----------
const check = ref<PublishCheck | null>(null);
const checking = ref(false);
const checkError = ref('');

function invalidateCheck(): void {
  check.value = null;
  checkError.value = '';
}

const publishButtonHint = computed(() => {
  if (!check.value) {
    return '请先执行“发布前校验”，通过后才能发布';
  }
  if (!check.value.passed) {
    return '校验未通过，修复阻塞项后请重新校验';
  }
  return '校验已通过，可点击“发布版本”（发布前会再次确认）';
});

function blockerHint(code: string): string {
  if (code === 'MISSING_REVIEWER' || code === 'MISSING_EFFECTIVE_DATE') {
    return '请在上方“版本信息”补充';
  }
  if (code === 'MISSING_DOMAIN_TAGS') {
    return '请用“批量设置标签”补齐';
  }
  if (code === 'NO_CLAUSES') {
    return '请上传原文解析或新增条款';
  }
  return '请刷新后重新校验';
}

async function runPublishCheck(): Promise<void> {
  if (checking.value) {
    return;
  }
  checking.value = true;
  checkError.value = '';
  try {
    const result = await publishCheck(versionId.value);
    check.value = result;
    if (result.passed) {
      ElMessage.success('发布前校验通过');
    } else {
      ElMessage.warning(`发布前校验未通过：共 ${result.blockers.length} 项阻塞`);
    }
  } catch (err) {
    check.value = null;
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2003') {
      ElMessage.warning(apiError.detail || '版本已不是草稿状态');
      await reloadVersion();
      return;
    }
    checkError.value = getErrorMessage(err);
  } finally {
    checking.value = false;
  }
}

/** 按条款 ID 查找条款：先看当前页，再逐页扫描（每页 50 条） */
async function findClauseById(clauseId: string): Promise<{ clause: KbClause; page: number; pageSize: number } | null> {
  const inPage = clauses.value.find((item) => item.clauseId === clauseId);
  if (inPage) {
    return { clause: inPage, page: clauseQuery.page, pageSize: clauseQuery.pageSize };
  }
  for (let page = 1; page <= 40; page += 1) {
    const result = await listClauses(versionId.value, { page, pageSize: 50, view: 'REVIEW' });
    const found = (result.items ?? []).find((item) => item.clauseId === clauseId);
    if (found) {
      return { clause: found, page, pageSize: 50 };
    }
    const totalPages = result.totalPages ?? 1;
    if (page >= totalPages) {
      break;
    }
  }
  return null;
}

async function locateClause(clauseId: string): Promise<KbClause | null> {
  try {
    const found = await findClauseById(clauseId);
    if (!found) {
      ElMessage.info('未找到该条款，可能已被删除，请刷新后重新校验');
      return null;
    }
    if (found.page !== clauseQuery.page || found.pageSize !== clauseQuery.pageSize || clauseKeyword.value) {
      clauseQuery.keyword = '';
      clauseQuery.pageSize = found.pageSize;
      clauseQuery.page = found.page;
      clauses.value = [];
      await loadClauses();
    }
    highlightClauseId.value = clauseId;
    await nextTick();
    const rowEl = clauseTableWrap.value?.querySelector('.clause-row--highlight');
    rowEl?.scrollIntoView({ block: 'center', behavior: 'smooth' });
    return found.clause;
  } catch (err) {
    ElMessage.error(`定位条款失败：${getErrorMessage(err)}`);
    return null;
  }
}

async function editClauseById(clauseId: string): Promise<void> {
  const clause = await locateClause(clauseId);
  if (clause) {
    openEditClause(clause);
  }
}

function findBlockerClause(row: PublishCheckItem): string {
  return row.clauseId ?? '';
}

const publishVisible = ref(false);
const publishNote = ref('');
const publishing = ref(false);
const publishError = ref('');
const publishTraceId = ref('');
const publishFieldErrors = ref<{ field: string; reason: string }[]>([]);
const publishMeta = reactive({
  clauseCount: 0,
  warnings: [] as PublishCheckItem[],
  custom: false,
});

function openPublishDialog(): void {
  const current = check.value;
  if (!current || !current.passed) {
    return;
  }
  publishNote.value = infoForm.note || '';
  publishError.value = '';
  publishTraceId.value = '';
  publishFieldErrors.value = [];
  publishMeta.clauseCount = current.clauseCount;
  publishMeta.warnings = [...current.warnings];
  publishMeta.custom = isCustomUnverified.value;
  publishVisible.value = true;
}

async function confirmPublish(): Promise<void> {
  const current = check.value;
  if (!current) {
    publishError.value = '校验结果已失效，请关闭对话框后重新执行发布前校验';
    return;
  }
  publishing.value = true;
  publishError.value = '';
  publishTraceId.value = '';
  publishFieldErrors.value = [];
  try {
    const published = await publishVersion(versionId.value, {
      checkToken: current.checkToken,
      note: publishNote.value.trim(),
    });
    publishVisible.value = false;
    check.value = null;
    version.value = published;
    syncVersionForm(published);
    ElMessage.success(`版本「${published.versionLabel}」已发布，评估员现在可以查阅`);
    await loadDocument(published.documentId);
    await loadClauses();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-1003') {
      // 令牌失效或存在阻塞项：必须重新校验，不能复用旧令牌
      check.value = null;
      checkError.value = '发布前校验令牌已失效或存在阻塞项，请重新执行发布前校验';
      publishError.value = apiError.detail || '发布前校验未通过或令牌已过期，请重新执行发布前校验';
      publishFieldErrors.value = (apiError.fieldErrors ?? []).map((item) => ({
        field: item.field,
        reason: item.reason || item.field,
      }));
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      publishVisible.value = false;
      ElMessage.warning(apiError.detail || '版本已不是草稿状态，无法发布');
      await reloadVersion();
      await loadDocument();
      return;
    }
    publishError.value = apiError.detail || apiError.title || '发布失败，请稍后重试';
    publishTraceId.value = apiError.traceId ?? '';
  } finally {
    publishing.value = false;
  }
}

// ---------- 停用 / 替代 ----------
const deactivateVisible = ref(false);

function openDeactivate(): void {
  deactivateVisible.value = true;
}

async function handleAfterDeactivate(): Promise<void> {
  check.value = null;
  await reloadVersion();
  await loadDocument();
  await loadClauses();
}

// ---------- 重建切片 ----------
const reindexPercent = ref(0);
const lastReindexError = ref('');

const {
  job: reindexJob,
  polling: reindexPolling,
  start: startReindexPolling,
} = useJobPolling({
  onUpdate: (job) => {
    reindexPercent.value = jobProgressPercent(job);
  },
  onFinished: (job) => {
    void handleReindexFinished(job);
  },
});

async function handleReindex(): Promise<void> {
  if (reindexPolling.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      '将按当前条款重新生成该版本的检索切片（会先删除旧切片再重建）。是否继续？',
      '重建切片',
      { type: 'warning', confirmButtonText: '开始重建', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  lastReindexError.value = '';
  reindexPercent.value = 0;
  try {
    const job = await reindexVersion(versionId.value);
    startReindexPolling(job);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2003') {
      ElMessage.warning(apiError.detail || '版本不是生效中的当前版本，无法重建切片');
      await reloadVersion();
      return;
    }
    lastReindexError.value = `提交重建切片任务失败：${getErrorMessage(err)}`;
  }
}

async function handleReindexFinished(job: Job): Promise<void> {
  if (job.state === 'SUCCEEDED') {
    const rawCount = job.result ? job.result.chunkCount : undefined;
    ElMessage.success(typeof rawCount === 'number' ? `切片重建完成，共 ${rawCount} 个切片` : '切片重建完成');
    await reloadVersion();
  } else if (job.state === 'FAILED') {
    lastReindexError.value = job.errorMessage || '重建切片失败';
    ElMessage.error(lastReindexError.value);
    await reloadVersion();
  } else if (job.state === 'CANCELLED') {
    ElMessage.warning('重建切片任务已取消');
  }
}

function closeAllDialogs(): void {
  editVisible.value = false;
  splitVisible.value = false;
  tagsVisible.value = false;
  publishVisible.value = false;
  deactivateVisible.value = false;
}

watch(versionId, (next, prev) => {
  if (next && next !== prev) {
    closeAllDialogs();
    reindexJob.value = null;
    parseJob.value = null;
    void loadAll();
  }
});

onMounted(() => {
  void loadAll();
});

onBeforeUnmount(() => {
  stopParseWatch();
  stopParsePolling();
});
</script>

<template>
  <div class="review-page">
    <div class="review-page__back">
      <el-button
        text
        @click="goBack"
      >
        ← 返回标准详情
      </el-button>
    </div>

    <ErrorPanel
      v-if="loadError"
      :error="loadError"
      @retry="loadAll"
    />

    <div
      v-else-if="notFoundError"
      class="review-page__not-found"
    >
      <ErrorPanel
        :error="notFoundError"
        :retryable="false"
      />
      <div class="review-page__not-found-actions">
        <el-button
          type="primary"
          @click="goBack"
        >
          返回标准知识库
        </el-button>
      </div>
    </div>

    <el-skeleton
      v-else-if="loading && !version"
      :rows="10"
      animated
    />

    <template v-else-if="version">
      <PageHeader
        :title="docDisplayName"
        :subtitle="`版本：${version.versionLabel}（v${version.versionNo}）`"
      >
        <template #extra>
          <div class="review-page__tags">
            <el-tag
              v-if="isCustomUnverified"
              size="small"
              type="warning"
            >
              未官方核验
            </el-tag>
            <el-tag
              size="small"
              :type="versionStatusTagType(version.effectStatus)"
            >
              {{ formatVersionStatus(version.effectStatus) }}
            </el-tag>
            <el-tag
              v-if="version.isCurrent && version.effectStatus === 'EFFECTIVE'"
              size="small"
              type="success"
              effect="plain"
            >
              当前生效版本
            </el-tag>
            <span
              v-if="version.basedOnVersionId"
              class="review-page__based"
            >基于版本 #{{ version.basedOnVersionId }} 复制</span>
          </div>
        </template>
        <template #actions>
          <el-button
            :loading="refreshing"
            @click="handleRefresh"
          >
            刷新
          </el-button>
        </template>
      </PageHeader>

      <!-- 版本信息 -->
      <el-card
        shadow="never"
        class="review-card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">版本信息</span>
            <span class="card-header__hint">
              {{ canEdit ? '草稿版本可编辑；核对人、核对日期与实施日期为发布校验必填项' : '已发布版本只读' }}
            </span>
          </div>
        </template>

        <el-alert
          v-if="infoError"
          class="review-alert"
          type="error"
          :closable="false"
          show-icon
          :title="infoError"
          :description="infoTraceId ? `traceId：${infoTraceId}` : undefined"
        />

        <template v-if="canEdit">
          <el-form
            label-width="96px"
            class="info-form"
            @submit.prevent="saveVersionInfo"
          >
            <div class="info-form__row">
              <el-form-item
                label="核对人"
                class="info-form__item"
                :error="infoFieldErrors.reviewerName"
              >
                <el-input
                  v-model="infoForm.reviewerName"
                  maxlength="64"
                  placeholder="例如：张三（安全评估组）"
                />
              </el-form-item>
              <el-form-item
                label="核对日期"
                class="info-form__item"
                :error="infoFieldErrors.reviewerDate"
              >
                <el-date-picker
                  :model-value="infoForm.reviewerDate ?? undefined"
                  type="date"
                  value-format="YYYY-MM-DD"
                  placeholder="选择核对日期"
                  @update:model-value="setInfoDate('reviewerDate', $event)"
                />
              </el-form-item>
              <el-form-item
                label="实施日期"
                class="info-form__item"
                :error="infoFieldErrors.effectiveDate"
              >
                <el-date-picker
                  :model-value="infoForm.effectiveDate ?? undefined"
                  type="date"
                  value-format="YYYY-MM-DD"
                  placeholder="选择实施日期"
                  @update:model-value="setInfoDate('effectiveDate', $event)"
                />
              </el-form-item>
            </div>
            <el-form-item
              label="发布备注"
              :error="infoFieldErrors.note"
            >
              <el-input
                v-model="infoForm.note"
                maxlength="500"
                show-word-limit
                placeholder="可选：发布时展示的备注（发布时也可再填写）"
              />
            </el-form-item>
            <el-form-item>
              <el-button
                type="primary"
                :loading="savingInfo"
                @click="saveVersionInfo"
              >
                保存版本信息
              </el-button>
              <span class="form-hint form-hint--inline">修改任意版本信息后，之前的发布校验结果会失效，需要重新校验。</span>
            </el-form-item>
          </el-form>
        </template>

        <el-descriptions
          v-else
          :column="3"
          border
        >
          <el-descriptions-item label="核对人">
            {{ version.reviewerName || '未填写' }}
          </el-descriptions-item>
          <el-descriptions-item label="核对日期">
            {{ version.reviewerDate ?? '未填写' }}
          </el-descriptions-item>
          <el-descriptions-item label="实施日期">
            {{ version.effectiveDate ?? '未填写' }}
          </el-descriptions-item>
          <el-descriptions-item label="版本状态">
            {{ formatVersionStatus(version.effectStatus) }}
          </el-descriptions-item>
          <el-descriptions-item label="条款数">
            {{ version.clauseCount ?? 0 }} 条
          </el-descriptions-item>
          <el-descriptions-item label="切片数">
            {{ version.chunkCount ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="发布于">
            {{ formatDateTime(version.publishedAt) }}
          </el-descriptions-item>
          <el-descriptions-item label="发布时条款数">
            {{ version.publishedClauseCount ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="索引版本">
            {{ version.indexVersion || '—' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="发布备注"
            :span="2"
          >
            {{ version.publishedNote || '—' }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="version.supersededByVersionId"
            label="替代版本"
          >
            #{{ version.supersededByVersionId }}
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <!-- 上传与解析 -->
      <el-card
        shadow="never"
        class="review-card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">原文上传与解析</span>
            <el-tag
              size="small"
              :type="parseStateTagType(version.parseState)"
            >
              {{ formatParseState(version.parseState) }}
            </el-tag>
          </div>
        </template>

        <el-descriptions
          :column="3"
          border
          size="small"
        >
          <el-descriptions-item label="源文件">
            {{ version.sourceFileName || '未上传' }}
          </el-descriptions-item>
          <el-descriptions-item label="源文件页数">
            {{ version.sourcePageCount ?? '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="条款数">
            {{ version.clauseCount ?? 0 }}
          </el-descriptions-item>
        </el-descriptions>

        <el-alert
          v-if="version.parseState === 'FAILED'"
          class="review-alert"
          type="error"
          :closable="false"
          show-icon
          :title="`解析失败${version.parseErrorCode ? `（${version.parseErrorCode}）` : ''}`"
          :description="version.parseErrorMessage || '请检查源文件后重新上传或重新解析'"
        />
        <el-alert
          v-if="parseErrorLocal"
          class="review-alert"
          type="error"
          :closable="false"
          show-icon
          :title="parseErrorLocal"
        />

        <div
          v-if="uploading || parseSubmitting || parsePolling || isParseBusy(version.parseState)"
          class="progress-row"
        >
          <el-progress
            class="progress-row__bar"
            :percentage="parsePolling ? parsePercent : 0"
            :stroke-width="10"
          />
          <span class="progress-row__text">
            {{
              uploading
                ? '正在上传源文件…'
                : parseSubmitting
                  ? '正在提交解析任务…'
                  : parsePolling
                    ? `解析任务：${formatJobState(parseJob?.state)}（${parseJob?.progressDone ?? 0}/${parseJob?.progressTotal ?? 0}）`
                    : '解析任务进行中，页面会自动刷新状态…'
            }}
          </span>
        </div>

        <div
          v-if="canEdit"
          class="parse-actions"
        >
          <el-upload
            ref="uploadRef"
            :auto-upload="false"
            :show-file-list="false"
            :limit="1"
            accept=".pdf,.docx"
            :on-change="handleUploadChange"
          >
            <el-button
              type="primary"
              :loading="uploading"
              :disabled="parseBusy && !uploading"
            >
              上传源文件（PDF / DOCX）
            </el-button>
          </el-upload>
          <el-button
            v-if="version.sourceFileId"
            :loading="parseSubmitting"
            :disabled="uploading || parsePolling || isParseBusy(version.parseState)"
            @click="handleReparse"
          >
            重新解析
          </el-button>
          <span class="form-hint form-hint--inline">
            支持文本型 PDF / DOCX（不超过 20MB）；解析按“第 X 条 / 1.1”等条款号自动切分并替换当前草稿条款。
          </span>
        </div>
        <p
          v-else-if="!version.sourceFileName"
          class="form-hint"
        >
          该版本没有源文件记录。
        </p>
      </el-card>

      <!-- 条款校对 -->
      <el-card
        shadow="never"
        class="review-card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">{{ canEdit ? '条款校对' : '条款列表' }}</span>
            <span class="card-header__hint">共 {{ clauseTotal }} 条</span>
          </div>
        </template>

        <div class="clause-toolbar">
          <el-input
            v-model="clauseQuery.keyword"
            class="clause-toolbar__keyword"
            placeholder="搜索条款号、标题或正文"
            clearable
            @keyup.enter="handleClauseSearch"
            @clear="handleClauseSearch"
          />
          <el-button
            type="primary"
            @click="handleClauseSearch"
          >
            查询
          </el-button>
          <el-button @click="handleClauseReset">
            重置
          </el-button>
          <div class="clause-toolbar__spacer" />
          <template v-if="canEdit">
            <el-button @click="openApplyTags">
              批量设置标签
            </el-button>
            <el-button
              type="primary"
              @click="openCreateClause"
            >
              新增条款
            </el-button>
          </template>
        </div>

        <ErrorPanel
          v-if="clauseError"
          :error="clauseError"
          @retry="loadClauses"
        />

        <template v-else>
          <el-skeleton
            v-if="clauseLoading && clauses.length === 0"
            :rows="6"
            animated
          />

          <EmptyState
            v-else-if="clauses.length === 0"
            :title="clauseKeyword ? '没有符合条件的条款' : '还没有条款'"
            :description="
              clauseKeyword
                ? '可以调整关键字后再查询。'
                : canEdit
                  ? '可以上传标准原文（PDF / DOCX）自动切分条款，或手动新增条款后开始校对。'
                  : '该版本暂无条款。'
            "
          >
            <template #actions>
              <el-button
                v-if="clauseKeyword"
                @click="handleClauseReset"
              >
                清空搜索
              </el-button>
              <el-button
                v-else-if="canEdit"
                type="primary"
                @click="openCreateClause"
              >
                新增条款
              </el-button>
            </template>
          </EmptyState>

          <template v-else>
            <div
              v-if="clauseLoading"
              class="list-loading"
            >
              正在刷新条款…
            </div>
            <div ref="clauseTableWrap">
              <el-table
                :data="clauses"
                row-key="clauseId"
                stripe
                :row-class-name="clauseRowClassName"
              >
                <el-table-column
                  prop="sortNo"
                  label="序号"
                  width="64"
                />
                <el-table-column
                  prop="clauseNo"
                  label="条款号"
                  width="150"
                  show-overflow-tooltip
                />
                <el-table-column
                  label="标题"
                  min-width="140"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    {{ row.title || '—' }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="正文摘要"
                  min-width="240"
                >
                  <template #default="{ row }">
                    <span :title="row.textContent">{{ summarizeClauseText(row.textContent, 60) }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="领域标签"
                  width="180"
                >
                  <template #default="{ row }">
                    <template v-if="row.domainTags && row.domainTags.length > 0">
                      <el-tag
                        v-for="tag in row.domainTags"
                        :key="tag"
                        size="small"
                        effect="plain"
                        class="tag-gap"
                      >
                        {{ tag }}
                      </el-tag>
                    </template>
                    <el-tag
                      v-else
                      size="small"
                      type="danger"
                      effect="plain"
                    >
                      未标注
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="强制属性"
                  width="90"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="mandatoryTagType(row.mandatory)"
                    >
                      {{ formatMandatory(row.mandatory) }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="锚点"
                  width="96"
                >
                  <template #default="{ row }">
                    {{ formatAnchorPages(row.anchors) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="操作"
                  :width="canEdit ? 228 : 80"
                  fixed="right"
                >
                  <template #default="{ row, $index }">
                    <template v-if="canEdit">
                      <el-button
                        link
                        type="primary"
                        size="small"
                        @click="openEditClause(row as KbClause)"
                      >
                        编辑
                      </el-button>
                      <el-button
                        link
                        type="primary"
                        size="small"
                        @click="openSplit(row as KbClause)"
                      >
                        拆分
                      </el-button>
                      <el-button
                        link
                        type="primary"
                        size="small"
                        :disabled="isLastClauseRow($index) || mergingId !== '' || deletingId !== ''"
                        :title="isLastClauseRow($index) ? '已是最后一条，无法合并到下一条' : '合并到下一条'"
                        :loading="mergingId === row.clauseId"
                        @click="handleMerge(row as KbClause, $index)"
                      >
                        合并下一条
                      </el-button>
                      <el-button
                        link
                        type="danger"
                        size="small"
                        :disabled="mergingId !== '' || deletingId !== ''"
                        :loading="deletingId === row.clauseId"
                        @click="handleDelete(row as KbClause)"
                      >
                        删除
                      </el-button>
                    </template>
                    <el-button
                      v-else
                      link
                      type="primary"
                      size="small"
                      @click="openViewClause(row as KbClause)"
                    >
                      查看
                    </el-button>
                  </template>
                </el-table-column>
              </el-table>
            </div>

            <div class="pagination-row">
              <el-pagination
                :current-page="clauseQuery.page"
                :page-size="clauseQuery.pageSize"
                :page-sizes="[10, 20, 50]"
                :total="clauseTotal"
                background
                layout="total, sizes, prev, pager, next, jumper"
                @current-change="handleClausePageChange"
                @size-change="handleClausePageSizeChange"
              />
            </div>
          </template>
        </template>
      </el-card>

      <!-- 发布校验与发布（草稿 + ADMIN） -->
      <el-card
        v-if="canEdit"
        shadow="never"
        class="review-card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">发布校验与发布</span>
            <span class="card-header__hint">草稿版本需校验通过后才能发布</span>
          </div>
        </template>

        <el-alert
          v-if="checkError"
          class="review-alert"
          type="error"
          :closable="false"
          show-icon
          title="发布前校验失败"
          :description="checkError"
        />

        <div class="publish-actions">
          <el-button
            type="primary"
            plain
            :loading="checking"
            @click="runPublishCheck"
          >
            {{ check ? '重新校验' : '发布前校验' }}
          </el-button>
          <el-button
            type="success"
            :disabled="!check || !check.passed"
            @click="openPublishDialog"
          >
            发布版本
          </el-button>
          <span class="form-hint form-hint--inline">{{ publishButtonHint }}</span>
        </div>

        <template v-if="check">
          <el-alert
            v-if="check.passed"
            class="review-alert"
            type="success"
            :closable="false"
            show-icon
            :title="`校验通过：共 ${check.clauseCount} 条条款`"
            description="可以点击“发布版本”完成发布；发布后条款与切片对评估员可见，且不可撤销（只能停用或被替代）。"
          />
          <template v-else>
            <el-alert
              class="review-alert"
              type="error"
              :closable="false"
              show-icon
              :title="`校验未通过：共 ${check.blockers.length} 项阻塞`"
              description="请按下方清单修复后，重新点击“发布前校验”。"
            />
            <el-table
              :data="check.blockers"
              size="small"
              border
              class="blocker-table"
            >
              <el-table-column
                type="index"
                label="#"
                width="48"
              />
              <el-table-column
                label="校验项"
                width="190"
              >
                <template #default="{ row }">
                  <div>{{ formatCheckCode(row.code) }}</div>
                  <div class="code-text">
                    {{ row.code }}
                  </div>
                </template>
              </el-table-column>
              <el-table-column
                prop="message"
                label="说明"
                min-width="260"
              />
              <el-table-column
                label="关联条款"
                width="96"
              >
                <template #default="{ row }">
                  {{ findBlockerClause(row as PublishCheckItem) ? `#${findBlockerClause(row as PublishCheckItem)}` : '—' }}
                </template>
              </el-table-column>
              <el-table-column
                label="处理"
                width="190"
              >
                <template #default="{ row }">
                  <template v-if="findBlockerClause(row as PublishCheckItem)">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="locateClause(findBlockerClause(row as PublishCheckItem))"
                    >
                      定位条款
                    </el-button>
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="editClauseById(findBlockerClause(row as PublishCheckItem))"
                    >
                      编辑条款
                    </el-button>
                  </template>
                  <span
                    v-else
                    class="form-hint"
                  >{{ blockerHint(String(row.code)) }}</span>
                </template>
              </el-table-column>
            </el-table>
          </template>

          <div
            v-if="check.warnings.length > 0"
            class="warnings"
          >
            <div class="warnings__title">
              提示（不阻塞发布）
            </div>
            <ul class="warnings__list">
              <li
                v-for="(item, index) in check.warnings"
                :key="index"
              >
                <strong>{{ formatCheckCode(item.code) }}</strong>（{{ item.code }}）：{{ item.message }}
              </li>
            </ul>
          </div>
        </template>
      </el-card>

      <!-- 已发布版本的生命周期操作（ADMIN + EFFECTIVE 当前版本） -->
      <el-card
        v-if="isAdmin && isEffectiveCurrent"
        shadow="never"
        class="review-card"
      >
        <template #header>
          <div class="card-header">
            <span class="card-title">版本生命周期</span>
            <span class="card-header__hint">已发布版本条款只读</span>
          </div>
        </template>
        <p class="lifecycle-note">
          该版本已发布生效，条款为只读。如需调整内容，请到标准详情页“新建版本”后重新发布；如果该版本不再使用，可停用或被其他版本替代。
        </p>
        <div class="publish-actions">
          <el-button
            :loading="reindexPolling"
            @click="handleReindex"
          >
            重建切片
          </el-button>
          <el-button
            type="danger"
            plain
            :disabled="reindexPolling"
            @click="openDeactivate"
          >
            停用 / 替代
          </el-button>
          <span class="form-hint form-hint--inline">停用前会先展示受影响的问题单/台账数量并输入原因。</span>
        </div>
        <div
          v-if="reindexPolling"
          class="progress-row"
        >
          <el-progress
            class="progress-row__bar"
            :percentage="reindexPercent"
            :stroke-width="10"
          />
          <span class="progress-row__text">
            切片重建：{{ formatJobState(reindexJob?.state) }}（{{ reindexJob?.progressDone ?? 0 }}/{{ reindexJob?.progressTotal ?? 0 }}）
          </span>
        </div>
        <el-alert
          v-if="lastReindexError"
          class="review-alert"
          type="error"
          :closable="false"
          show-icon
          :title="lastReindexError"
        />
      </el-card>
    </template>

    <!-- 条款编辑/新增/查看 -->
    <ClauseEditDialog
      v-model="editVisible"
      :mode="editMode"
      :clause="activeClause"
      :version-id="versionId"
      :default-industry-code="document?.industryCode ?? ''"
      :tag-options="tagPool"
      @saved="refreshAfterClauseChange"
      @conflict="handleClauseConflict"
      @stale="handleClauseStale"
    />

    <!-- 拆分 -->
    <ClauseSplitDialog
      v-model="splitVisible"
      :clause="splitTarget"
      @saved="refreshAfterClauseChange"
      @conflict="handleClauseConflict"
      @stale="handleClauseStale"
    />

    <!-- 批量设置标签 -->
    <ApplyTagsDialog
      v-model="tagsVisible"
      :version-id="versionId"
      :default-industry-code="document?.industryCode ?? ''"
      :tag-options="tagPool"
      @saved="handleApplyTagsSaved"
      @stale="handleClauseStale"
    />

    <!-- 发布确认 -->
    <el-dialog
      v-model="publishVisible"
      title="确认发布版本"
      width="640px"
      :close-on-click-modal="false"
    >
      <el-alert
        v-if="publishError"
        class="review-alert"
        type="error"
        :closable="false"
        show-icon
        :title="publishError"
        :description="publishTraceId ? `traceId：${publishTraceId}` : undefined"
      />
      <div
        v-if="publishFieldErrors.length > 0"
        class="warnings"
      >
        <div class="warnings__title">
          阻塞项（关闭后请重新执行发布前校验）
        </div>
        <ul class="warnings__list">
          <li
            v-for="(item, index) in publishFieldErrors"
            :key="index"
          >
            {{ item.field && item.field !== item.reason ? `条款 #${item.field}：` : '' }}{{ item.reason }}
          </li>
        </ul>
      </div>
      <el-alert
        v-if="publishMeta.custom"
        class="review-alert"
        type="warning"
        :closable="false"
        show-icon
        title="该标准为自定义标准，未经官方核验；发布后仍会带“未官方核验”标签，仅作演示/内部参考。"
      />
      <el-alert
        v-if="publishMeta.warnings.length > 0"
        class="review-alert"
        type="warning"
        :closable="false"
        show-icon
        title="发布前提示（不阻塞发布）"
      >
        <ul class="warnings__list">
          <li
            v-for="(item, index) in publishMeta.warnings"
            :key="index"
          >
            {{ formatCheckCode(item.code) }}：{{ item.message }}
          </li>
        </ul>
      </el-alert>
      <p class="publish-summary">
        将发布版本「{{ version?.versionLabel }}」，共 {{ publishMeta.clauseCount }} 条条款。发布后评估员可检索该版本，且不可撤销（只能通过停用/替代下线）。
      </p>
      <el-form
        label-width="90px"
        @submit.prevent="confirmPublish"
      >
        <el-form-item label="发布备注">
          <el-input
            v-model="publishNote"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="可选：填写本次发布的说明"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button
          :disabled="publishing"
          @click="publishVisible = false"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="publishing"
          @click="confirmPublish"
        >
          确认发布
        </el-button>
      </template>
    </el-dialog>

    <!-- 停用 / 替代 -->
    <DeactivateDialog
      v-model="deactivateVisible"
      :version="version"
      :document-name="docDisplayName"
      @done="handleAfterDeactivate"
      @stale="handleAfterDeactivate"
    />
  </div>
</template>

<style scoped>
.review-page__back {
  margin-bottom: 8px;
}

.review-page__not-found-actions {
  margin-top: 12px;
}

.review-page__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.review-page__based {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.review-card {
  margin-bottom: 16px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.card-header__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.review-alert {
  margin: 12px 0;
}

.info-form {
  max-width: 1180px;
}

.info-form__row {
  display: flex;
  flex-wrap: wrap;
  gap: 0 16px;
}

.info-form__item {
  flex: 1;
  min-width: 300px;
}

.form-hint {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.form-hint--inline {
  margin-left: 12px;
}

.progress-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 12px 0;
}

.progress-row__bar {
  flex: 1;
  min-width: 0;
}

.progress-row__text {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.parse-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.clause-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.clause-toolbar__keyword {
  width: 300px;
}

.clause-toolbar__spacer {
  flex: 1;
}

.list-loading {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.tag-gap {
  margin: 0 4px 4px 0;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.publish-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 8px 0 12px;
}

.blocker-table {
  margin-bottom: 12px;
}

.code-text {
  font-size: 11px;
  color: var(--sa-text-secondary);
}

.warnings {
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--sa-ai-border);
  border-radius: 6px;
  background: var(--sa-ai-bg);
}

.warnings__title {
  margin-bottom: 4px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-ai-text);
}

.warnings__list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.lifecycle-note {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.publish-summary {
  margin: 12px 0;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

:deep(.clause-row--highlight) td {
  background: #fef9c3 !important;
}
</style>
