import { request } from './http';
import type { PageResult } from '@/types';
import type {
  CreateNoteRequest,
  InterpretNote,
  InterpretRequest,
  InterpretResponse,
  NoteCreated,
  NoteListQuery,
} from '@/types/interpret';

/**
 * 条款解读为同步 AI 接口（后端最坏情况要等一次模型超时 + 修复重试），
 * 与检索一致把超时放宽到 60s，避免默认 20s 在网络较慢时被前端提前中断。
 */
export const INTERPRET_TIMEOUT = 60_000;

/** 条款解读（F2）：POST /api/ai/clause-interpret */
export function interpretClause(payload: InterpretRequest): Promise<InterpretResponse> {
  return request<InterpretResponse>({
    url: '/api/ai/clause-interpret',
    method: 'POST',
    data: payload,
    timeout: INTERPRET_TIMEOUT,
  });
}

/** 保存解读笔记：POST /api/interpret/notes → 201 {noteId, createdAt} */
export function createNote(payload: CreateNoteRequest): Promise<NoteCreated> {
  return request<NoteCreated>({
    url: '/api/interpret/notes',
    method: 'POST',
    data: payload,
  });
}

/** 笔记列表：GET /api/interpret/notes（分页；projectId/clauseId 可选过滤） */
export function listNotes(query: NoteListQuery = {}): Promise<PageResult<InterpretNote>> {
  const params: Record<string, string | number | boolean> = {};
  if (query.projectId) {
    params.projectId = query.projectId;
  }
  if (query.clauseId) {
    params.clauseId = query.clauseId;
  }
  if (query.mine !== undefined) {
    params.mine = query.mine;
  }
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  return request<PageResult<InterpretNote>>({
    url: '/api/interpret/notes',
    method: 'GET',
    params,
  });
}
