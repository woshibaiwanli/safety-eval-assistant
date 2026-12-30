import { request } from './http';

/** POST /api/admin/demo/import 的返回体（合成演示数据导入计数） */
export interface DemoImportResult {
  imported: boolean;
  documents: number;
  versions: number;
  clauses: number;
  chunks: number;
  rules: number;
  projects: number;
  note?: string;
}

/** 一键导入合成演示数据（仅 ADMIN；幂等，重复导入不会产生重复数据） */
export function importDemoData(): Promise<DemoImportResult> {
  return request<DemoImportResult>({ url: '/api/admin/demo/import', method: 'POST' });
}
