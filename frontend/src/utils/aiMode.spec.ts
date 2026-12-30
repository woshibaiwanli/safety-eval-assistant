import { describe, expect, it } from 'vitest';
import { isStubMode, normalizeAiMode } from './aiMode';

describe('aiMode 工具', () => {
  it('识别 REAL（大小写与空白无关）', () => {
    expect(normalizeAiMode('real')).toBe('REAL');
    expect(normalizeAiMode(' REAL ')).toBe('REAL');
  });

  it('未知值一律按 STUB 处理', () => {
    expect(normalizeAiMode(undefined)).toBe('STUB');
    expect(normalizeAiMode('SOMETHING')).toBe('STUB');
    expect(isStubMode(normalizeAiMode('stub'))).toBe(true);
    expect(isStubMode(normalizeAiMode('REAL'))).toBe(false);
  });
});
