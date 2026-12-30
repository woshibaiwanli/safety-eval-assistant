/** 后端 /api/system/ai-config 返回的 AI 运行模式。 */
export type AiMode = 'STUB' | 'REAL';

/** 把后端返回值归一化为前端枚举；未知值一律按 STUB 处理（宁可提示更保守）。 */
export function normalizeAiMode(value: unknown): AiMode {
  return String(value ?? '').trim().toUpperCase() === 'REAL' ? 'REAL' : 'STUB';
}

/** STUB 模式需要全局显示“仅流程验证”横幅（规划 4.6）。 */
export function isStubMode(mode: AiMode): boolean {
  return mode === 'STUB';
}
