import { request } from './http';
import type { PageResult } from '@/types';
import type { FileMeta } from '@/types/kb';
import type { Job } from '@/types/job';
import type {
  ApplyTagsResult,
  ClauseSplitResult,
  DeactivateAction,
  DeactivatePreview,
  DeactivateResult,
  DocumentDetail,
  DocumentEffectStatus,
  KbClause,
  Mandatory,
  PublishCheck,
  SourceType,
  StandardDocument,
  StandardVersion,
} from '@/types/kb';

/** 列表查询参数：只保留有值的键，避免把空串传给后端 */
function compactParams(raw: Record<string, string | number | boolean | undefined | null>): Record<string, string | number | boolean> {
  const result: Record<string, string | number | boolean> = {};
  for (const [key, value] of Object.entries(raw)) {
    if (value !== undefined && value !== null && value !== '') {
      result[key] = value;
    }
  }
  return result;
}

// ---------- 标准题录 ----------

export interface DocumentListQuery {
  page: number;
  pageSize: number;
  keyword?: string;
  sourceType?: SourceType;
  effectStatus?: DocumentEffectStatus;
  /** 仅对非 ADMIN 生效：包含已废止/已被替代的标准 */
  includeInactive?: boolean;
}

export interface CreateDocumentPayload {
  name: string;
  standardNo: string;
  issuingBody?: string;
  publishDate?: string | null;
  effectiveDate?: string | null;
  standardLevel?: string;
  industryCode?: string;
  scope?: string;
  sourceUrl?: string;
  sourceType: SourceType;
}

/** PATCH 题录：字段缺省/null = 不改；日期字段只支持“传值即改” */
export interface UpdateDocumentPayload {
  name?: string;
  standardNo?: string;
  issuingBody?: string;
  publishDate?: string;
  effectiveDate?: string;
  standardLevel?: string;
  industryCode?: string;
  scope?: string;
  sourceUrl?: string;
}

export function listDocuments(query: DocumentListQuery): Promise<PageResult<StandardDocument>> {
  return request<PageResult<StandardDocument>>({
    url: '/api/kb/documents',
    method: 'GET',
    params: compactParams({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
      sourceType: query.sourceType,
      effectStatus: query.effectStatus,
      includeInactive: query.includeInactive,
    }),
  });
}

export function createDocument(payload: CreateDocumentPayload): Promise<StandardDocument> {
  return request<StandardDocument>({ url: '/api/kb/documents', method: 'POST', data: payload });
}

export function getDocument(docId: string): Promise<DocumentDetail> {
  return request<DocumentDetail>({
    url: `/api/kb/documents/${encodeURIComponent(docId)}`,
    method: 'GET',
  });
}

/** 乐观锁：带 version 的资源更新必须带 If-Match */
export function updateDocument(
  docId: string,
  payload: UpdateDocumentPayload,
  version: number,
): Promise<StandardDocument> {
  return request<StandardDocument>({
    url: `/api/kb/documents/${encodeURIComponent(docId)}`,
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

// ---------- 标准版本 ----------

export interface CreateVersionPayload {
  versionLabel: string;
  basedOnVersionId?: string;
  effectiveDate?: string | null;
}

export interface UpdateVersionPayload {
  reviewerName?: string;
  reviewerDate?: string;
  effectiveDate?: string;
  note?: string;
}

export function createVersion(docId: string, payload: CreateVersionPayload): Promise<StandardVersion> {
  return request<StandardVersion>({
    url: `/api/kb/documents/${encodeURIComponent(docId)}/versions`,
    method: 'POST',
    data: payload,
  });
}

export function getVersion(versionId: string): Promise<StandardVersion> {
  return request<StandardVersion>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}`,
    method: 'GET',
  });
}

export function updateVersion(
  versionId: string,
  payload: UpdateVersionPayload,
  version: number,
): Promise<StandardVersion> {
  return request<StandardVersion>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}`,
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

/** 上传并绑定版本源文件（一步完成：multipart 字段名 file，返回 FileDto） */
export function uploadVersionSource(versionId: string, file: File): Promise<FileMeta> {
  const form = new FormData();
  form.append('file', file);
  return request<FileMeta>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/upload`,
    method: 'POST',
    data: form,
  });
}

/** 提交解析任务（202 返回 JobDto），后续轮询 /api/jobs/{jobId} */
export function submitParse(versionId: string, fileId: string): Promise<Job> {
  return request<Job>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/parse`,
    method: 'POST',
    data: { fileId },
  });
}

export interface PublishCheckPayload {
  checkToken: string;
  note?: string;
}

/** 发布：不带 If-Match，以 checkToken 做前置校验（一次性令牌） */
export function publishVersion(versionId: string, payload: PublishCheckPayload): Promise<StandardVersion> {
  return request<StandardVersion>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/publish`,
    method: 'POST',
    data: payload,
  });
}

export interface DeactivatePreviewPayload {
  action: DeactivateAction;
  supersededByVersionId?: string;
}

export function deactivatePreview(versionId: string, payload: DeactivatePreviewPayload): Promise<DeactivatePreview> {
  return request<DeactivatePreview>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/deactivate-preview`,
    method: 'POST',
    data: payload,
  });
}

export interface DeactivatePayload {
  confirmToken: string;
  reason: string;
  action?: DeactivateAction;
  supersededByVersionId?: string;
}

export function deactivateVersion(versionId: string, payload: DeactivatePayload): Promise<DeactivateResult> {
  return request<DeactivateResult>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/deactivate`,
    method: 'POST',
    data: payload,
  });
}

/** 重建切片（202 返回 JobDto） */
export function reindexVersion(versionId: string): Promise<Job> {
  return request<Job>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/reindex`,
    method: 'POST',
    data: {},
  });
}

export interface ApplyTagsPayload {
  domainTags: string[];
  industryCode?: string;
  overwrite: boolean;
}

export function applyTags(versionId: string, payload: ApplyTagsPayload): Promise<ApplyTagsResult> {
  return request<ApplyTagsResult>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/apply-tags`,
    method: 'POST',
    data: payload,
  });
}

// ---------- 条款 ----------

export interface ClauseListQuery {
  page: number;
  pageSize: number;
  keyword?: string;
  /** M2 校对与查看同结构，固定传 REVIEW 便于后端后续区分 */
  view?: 'REVIEW';
}

export function listClauses(versionId: string, query: ClauseListQuery): Promise<PageResult<KbClause>> {
  return request<PageResult<KbClause>>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/clauses`,
    method: 'GET',
    params: compactParams({
      page: query.page,
      pageSize: query.pageSize,
      keyword: query.keyword,
      view: query.view,
    }),
  });
}

export interface CreateClausePayload {
  clauseNo: string;
  title?: string;
  textContent: string;
  mandatory?: Mandatory;
  domainTags?: string[];
  industryCode?: string;
  clauseLevel?: number;
}

export function createClause(versionId: string, payload: CreateClausePayload): Promise<KbClause> {
  return request<KbClause>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/clauses`,
    method: 'POST',
    data: payload,
  });
}

export interface UpdateClausePayload {
  clauseNo?: string;
  title?: string;
  textContent?: string;
  mandatory?: Mandatory;
  domainTags?: string[];
  industryCode?: string;
}

export function updateClause(clauseId: string, payload: UpdateClausePayload, version: number): Promise<KbClause> {
  return request<KbClause>({
    url: `/api/kb/clauses/${encodeURIComponent(clauseId)}`,
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

export function deleteClause(clauseId: string, version: number): Promise<void> {
  return request<void>({
    url: `/api/kb/clauses/${encodeURIComponent(clauseId)}`,
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  });
}

export interface SplitClausePayload {
  splitAt: number;
  newClauseNo: string;
  newTitle?: string;
}

export function splitClause(clauseId: string, payload: SplitClausePayload, version: number): Promise<ClauseSplitResult> {
  return request<ClauseSplitResult>({
    url: `/api/kb/clauses/${encodeURIComponent(clauseId)}/split`,
    method: 'POST',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

export interface MergeClausePayload {
  nextClauseId: string;
  separator?: string;
}

export function mergeClause(clauseId: string, payload: MergeClausePayload, version: number): Promise<KbClause> {
  return request<KbClause>({
    url: `/api/kb/clauses/${encodeURIComponent(clauseId)}/merge`,
    method: 'POST',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

export function publishCheck(versionId: string): Promise<PublishCheck> {
  return request<PublishCheck>({
    url: `/api/kb/versions/${encodeURIComponent(versionId)}/publish-check`,
    method: 'POST',
  });
}
