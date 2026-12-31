/**
 * 知识库（标准题录 / 版本 / 条款）与文件模块的接口类型。
 * 字段与 M2 契约 §4.3 的 DTO 一一对应（JSON 驼峰、ID 一律字符串、日期 yyyy-MM-dd、时间带偏移 ISO-8601）。
 */

export type SourceType = 'OFFICIAL' | 'CUSTOM';

export type DocumentLifecycleState = 'DRAFT' | 'PUBLISHED' | 'DISABLED';

export type DocumentEffectStatus = 'NOT_EFFECTIVE' | 'EFFECTIVE' | 'REPEALED' | 'SUPERSEDED';

export type VersionEffectStatus = 'DRAFT' | 'EFFECTIVE' | 'REPEALED' | 'SUPERSEDED';

export type ParseState = 'NOT_PARSED' | 'QUEUED' | 'PARSING' | 'PARSED' | 'FAILED';

export type ClauseStatus = 'DRAFT' | 'CURRENT' | 'INVALID';

export type Mandatory = 'MANDATORY' | 'RECOMMENDED' | 'UNSPECIFIED';

export type DeactivateAction = 'DEPRECATE' | 'SUPERSEDE';

/** GET /api/kb/documents 列表里的“当前版本”摘要 */
export interface DocumentCurrentVersion {
  versionId: string;
  versionLabel: string;
  effectStatus: VersionEffectStatus;
  isCurrent: boolean;
  publishedAt: string | null;
  publishedClauseCount: number | null;
  effectiveDate: string | null;
}

/** 标准题录（DocumentDto） */
export interface StandardDocument {
  documentId: string;
  name: string;
  standardNo: string;
  issuingBody: string;
  publishDate: string | null;
  effectiveDate: string | null;
  standardLevel: string;
  industryCode: string;
  scope: string;
  sourceUrl: string;
  sourceType: SourceType;
  isCustomUnverified: boolean;
  lifecycleState: DocumentLifecycleState;
  effectStatus: DocumentEffectStatus;
  supersededByDocumentId: string | null;
  currentVersion: DocumentCurrentVersion | null;
  versionCount: number;
  version: number;
  createdAt: string;
  updatedAt: string;
}

/** 标准版本（VersionDto） */
export interface StandardVersion {
  versionId: string;
  documentId: string;
  versionLabel: string;
  versionNo: number;
  effectStatus: VersionEffectStatus;
  isCurrent: boolean;
  isCustomUnverified: boolean;
  effectiveDate: string | null;
  reviewerName: string;
  reviewerDate: string | null;
  publishedNote: string;
  basedOnVersionId: string | null;
  sourceFileId: string | null;
  sourceFileName: string | null;
  sourceSha256: string | null;
  sourcePageCount: number | null;
  parseState: ParseState;
  parseErrorCode: string | null;
  parseErrorMessage: string | null;
  publishedAt: string | null;
  publishedBy: string | null;
  publishedClauseCount: number | null;
  clauseCount: number;
  chunkCount: number | null;
  indexVersion: string | null;
  supersededByVersionId: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

/** GET /api/kb/documents/{docId} 的返回体 */
export interface DocumentDetail {
  document: StandardDocument;
  versions: StandardVersion[];
}

/** 条款原文锚点（页码从 1 起，字符偏移为页内偏移） */
export interface Anchor {
  page: number;
  charStart: number;
  charEnd: number;
  clauseNoPath: string;
  fileId: string | null;
}

/** 条款（ClauseDto） */
export interface KbClause {
  clauseId: string;
  versionId: string;
  documentId: string;
  clauseNo: string;
  clausePath: string;
  title: string;
  textContent: string;
  textHash: string;
  clauseLevel: number;
  mandatory: Mandatory;
  industryCode: string;
  domainTags: string[];
  anchors: Anchor[];
  status: ClauseStatus;
  sortNo: number;
  version: number;
  updatedAt: string;
}

/** 发布校验 / 停用预览中的单项结论 */
export interface PublishCheckItem {
  code: string;
  clauseId: string | null;
  message: string;
}

/** POST /api/kb/versions/{vid}/publish-check */
export interface PublishCheck {
  passed: boolean;
  clauseCount: number;
  blockers: PublishCheckItem[];
  warnings: PublishCheckItem[];
  checkToken: string;
  expiresAt: string;
}

/** POST /api/kb/versions/{vid}/deactivate-preview */
export interface DeactivatePreview {
  action: DeactivateAction;
  versionId: string;
  effectStatusAfter: VersionEffectStatus;
  affectedIssues: number;
  affectedInLedger: number;
  sample: unknown[];
  warnings: string[];
  confirmToken: string;
  expiresAt: string;
}

/** POST /api/kb/versions/{vid}/deactivate 的返回体 */
export interface DeactivateResult {
  version: StandardVersion;
  affectedIssues: number;
  affectedInLedger: number;
}

/** POST /api/kb/clauses/{id}/split 的返回体 */
export interface ClauseSplitResult {
  clause: KbClause;
  newClause: KbClause;
}

/** POST /api/kb/versions/{vid}/apply-tags 的返回体 */
export interface ApplyTagsResult {
  updated: number;
}

/** GET /api/retrieval/status（ADMIN）：索引状态概览 */
export interface IndexStatus {
  aiMode: string;
  embeddingModelId: string;
  chatModelId: string;
  documents: number;
  versions: number;
  clauses: number;
  chunks: number;
  indexedChunks: number;
  glossaryTerms: number;
}

/** POST /api/retrieval/index 请求体：指定版本或全部（缺省等同 all=true） */
export interface IndexRequestPayload {
  versionId?: string;
  all?: boolean;
}

/** 文件元数据（POST /api/files 与 GET /api/files/{id}） */
export interface FileMeta {
  fileId: string;
  fileName: string;
  contentType: string;
  extension: string;
  sizeBytes: number;
  sha256: string;
  kind: string;
  pageCount: number | null;
  uploadedBy: string;
  createdAt: string;
}
