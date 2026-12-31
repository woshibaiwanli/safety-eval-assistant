import { beforeEach, describe, expect, it } from 'vitest';
import {
  DEFAULT_TOP_K,
  FEEDBACK_REASON_OPTIONS,
  RECENT_SEARCH_LIMIT,
  RECENT_SEARCH_STORAGE_KEY,
  SUPPORTED_SUGGESTED_ACTIONS,
  TOP_K_OPTIONS,
  aiStatusTagType,
  buildSearchPayload,
  buildTimingSegments,
  clearRecentSearches,
  confidenceTagType,
  createDefaultSearchFilters,
  effectStatusTagType,
  feedbackStateTagType,
  formatAiStatus,
  formatConfidence,
  formatDegradeReason,
  formatEffectStatus,
  formatFeedbackReason,
  formatFeedbackState,
  formatFieldErrorText,
  formatInsufficientReason,
  formatMandatoryLabel,
  formatMs,
  formatPercent,
  formatRank,
  formatRelevance,
  formatRetrievalFieldName,
  formatScore,
  formatSource,
  formatWarningCode,
  groupFieldErrors,
  isInsufficient,
  isSupportedSuggestedAction,
  loadRecentSearches,
  mandatoryTagTypeOf,
  relevanceTagType,
  saveRecentSearch,
  severityTagType,
  sourceTagType,
  stageLoadingText,
  suggestedActionLabel,
  truncateText,
  warningAlertType,
  warningTagType,
} from './retrieval';
import type { SearchResponse } from '@/types/retrieval';

describe('retrieval 枚举中文映射', () => {
  it('AI 状态：未生成 / AI 生成草稿 / 依据不足', () => {
    expect(formatAiStatus('NOT_GENERATED')).toBe('未生成');
    expect(formatAiStatus('GENERATED_DRAFT')).toBe('AI 生成草稿');
    expect(formatAiStatus('INSUFFICIENT_EVIDENCE')).toBe('依据不足');
    expect(formatAiStatus(null)).toBe('—');
    expect(formatAiStatus('SOMETHING_NEW')).toBe('SOMETHING_NEW');
    expect(aiStatusTagType('GENERATED_DRAFT')).toBe('warning');
    expect(aiStatusTagType('NOT_GENERATED')).toBe('info');
    expect(aiStatusTagType(undefined)).toBe('info');
  });

  it('相关度：STRONG 绿 / WEAK 橙 / NONE 灰', () => {
    expect(formatRelevance('STRONG')).toBe('强相关');
    expect(formatRelevance('WEAK')).toBe('弱相关');
    expect(formatRelevance('NONE')).toBe('不相关');
    expect(formatRelevance(null)).toBe('—');
    expect(relevanceTagType('STRONG')).toBe('success');
    expect(relevanceTagType('WEAK')).toBe('warning');
    expect(relevanceTagType('NONE')).toBe('info');
    expect(severityTagType('STRONG')).toBe('success');
    expect(severityTagType(null)).toBe('info');
  });

  it('置信度：高 / 中 / 低', () => {
    expect(formatConfidence('HIGH')).toBe('高');
    expect(formatConfidence('MEDIUM')).toBe('中');
    expect(formatConfidence('LOW')).toBe('低');
    expect(formatConfidence(undefined)).toBe('—');
    expect(confidenceTagType('HIGH')).toBe('success');
    expect(confidenceTagType('MEDIUM')).toBe('warning');
    expect(confidenceTagType('LOW')).toBe('danger');
    expect(confidenceTagType(null)).toBe('info');
  });

  it('来源：关键词 / 语义 / 关键词+语义', () => {
    expect(formatSource('KEYWORD')).toBe('关键词');
    expect(formatSource('VECTOR')).toBe('语义');
    expect(formatSource('BOTH')).toBe('关键词+语义');
    expect(formatSource('')).toBe('—');
    expect(sourceTagType('BOTH')).toBe('success');
    expect(sourceTagType('KEYWORD')).toBe('info');
  });

  it('生效状态与强制属性', () => {
    expect(formatEffectStatus('EFFECTIVE')).toBe('现行');
    expect(formatEffectStatus('REPEALED')).toBe('已废止');
    expect(formatEffectStatus('SUPERSEDED')).toBe('已被替代');
    expect(formatEffectStatus('DRAFT')).toBe('草稿');
    expect(formatEffectStatus(null)).toBe('—');
    expect(effectStatusTagType('EFFECTIVE')).toBe('success');
    expect(effectStatusTagType('REPEALED')).toBe('danger');
    expect(effectStatusTagType('SUPERSEDED')).toBe('warning');

    expect(formatMandatoryLabel('MANDATORY')).toBe('强制');
    expect(formatMandatoryLabel('RECOMMENDED')).toBe('推荐');
    expect(formatMandatoryLabel('UNSPECIFIED')).toBe('未标注');
    expect(formatMandatoryLabel(null)).toBe('未标注');
    expect(mandatoryTagTypeOf('MANDATORY')).toBe('danger');
    expect(mandatoryTagTypeOf('RECOMMENDED')).toBe('warning');
    expect(mandatoryTagTypeOf(undefined)).toBe('info');
  });
});

describe('retrieval 拒答 / 降级 / 告警文案', () => {
  it('5 个拒答原因', () => {
    expect(formatInsufficientReason('NO_CANDIDATES')).toBe('未检索到候选条款');
    expect(formatInsufficientReason('NO_KEYWORD_AND_LOW_SEMANTIC')).toBe('无关键词命中且语义相近度低');
    expect(formatInsufficientReason('LOW_EVIDENCE_SCORE')).toBe('证据分低于阈值');
    expect(formatInsufficientReason('RERANK_NONE')).toBe('模型判定均不相关');
    expect(formatInsufficientReason('RERANK_WEAK_LOW')).toBe('仅弱相关且置信度低');
    expect(formatInsufficientReason(null)).toBe('—');
    expect(formatInsufficientReason('NEW_REASON')).toBe('原因未识别（NEW_REASON）');
  });

  it('8 个降级原因', () => {
    expect(formatDegradeReason('EMBEDDING_UNAVAILABLE')).toContain('仅按关键词检索');
    expect(formatDegradeReason('AI_TIMEOUT')).toContain('超时');
    expect(formatDegradeReason('AI_RATE_LIMITED')).toContain('限流');
    expect(formatDegradeReason('AI_OUTPUT_INVALID')).toContain('不合法');
    expect(formatDegradeReason('AI_BUDGET_EXCEEDED')).toContain('额度');
    expect(formatDegradeReason('AI_NOT_CONFIGURED')).toContain('Stub');
    expect(formatDegradeReason('INSUFFICIENT_EVIDENCE')).toContain('足够可靠');
    expect(formatDegradeReason('CIRCUIT_OPEN')).toContain('熔断');
    expect(formatDegradeReason(null)).toBe('服务降级（原因未知）');
    expect(formatDegradeReason('UNKNOWN_X')).toBe('服务降级（原因未识别：UNKNOWN_X）');
  });

  it('4 个反馈原因与状态', () => {
    expect(formatFeedbackReason('NOT_RELEVANT')).toBe('不相关');
    expect(formatFeedbackReason('CROSS_INDUSTRY')).toBe('跨行业');
    expect(formatFeedbackReason('WRONG_CLAUSE_NO')).toBe('条款号错');
    expect(formatFeedbackReason('QUOTE_MISMATCH')).toBe('原文不符');
    expect(formatFeedbackReason(null)).toBe('—');
    expect(FEEDBACK_REASON_OPTIONS.map((item) => item.value)).toEqual([
      'NOT_RELEVANT',
      'CROSS_INDUSTRY',
      'WRONG_CLAUSE_NO',
      'QUOTE_MISMATCH',
    ]);
    expect(formatFeedbackState('PENDING')).toBe('待处理');
    expect(feedbackStateTagType('ACCEPTED')).toBe('success');
    expect(feedbackStateTagType('REJECTED')).toBe('danger');
  });

  it('建议动作文案与支持范围', () => {
    expect(suggestedActionLabel('ADD_KEYWORDS', '补充关键词')).toBe('补充关键词');
    expect(suggestedActionLabel('ENABLE_HISTORY', '启用历史案例')).toBe('包含历史版本重试');
    expect(suggestedActionLabel('RETRY')).toBe('重试');
    expect(suggestedActionLabel('UNKNOWN_CODE', '后端给的文案')).toBe('后端给的文案');
    expect(suggestedActionLabel('UNKNOWN_CODE')).toBe('UNKNOWN_CODE');
    expect(suggestedActionLabel(null)).toBe('—');
    expect(SUPPORTED_SUGGESTED_ACTIONS).toEqual([
      'ADD_KEYWORDS',
      'MANUAL_PICK_CLAUSE',
      'UPLOAD_STANDARD',
      'ENABLE_HISTORY',
      'RETRY',
    ]);
    expect(isSupportedSuggestedAction('ADD_KEYWORDS')).toBe(true);
    expect(isSupportedSuggestedAction('MARK_MANUAL_REVIEW')).toBe(false);
    expect(isSupportedSuggestedAction(null)).toBe(false);
  });

  it('告警 code 文案与颜色', () => {
    expect(formatWarningCode('INJECTION_SUSPECTED')).toBe('疑似指令注入');
    expect(formatWarningCode('CUSTOM_UNVERIFIED')).toBe('自定义标准未官方核验');
    expect(formatWarningCode('DEGRADED')).toBe('检索降级');
    expect(formatWarningCode('LOW_CONFIDENCE')).toBe('置信度较低');
    expect(formatWarningCode('OTHER')).toBe('OTHER');
    expect(formatWarningCode(null)).toBe('提示');

    expect(warningAlertType('INJECTION_SUSPECTED')).toBe('error');
    expect(warningAlertType('CUSTOM_UNVERIFIED')).toBe('warning');
    expect(warningAlertType('DEGRADED')).toBe('warning');
    expect(warningAlertType('LOW_CONFIDENCE')).toBe('warning');
    expect(warningAlertType('OTHER')).toBe('info');
    expect(warningTagType('INJECTION_SUSPECTED')).toBe('danger');
    expect(warningTagType('DEGRADED')).toBe('warning');
    expect(warningTagType('OTHER')).toBe('info');
  });
});

describe('retrieval 数值与文本格式化', () => {
  it('formatPercent：最多 1 位小数，整数不带 .0', () => {
    expect(formatPercent(0.6123)).toBe('61.2%');
    expect(formatPercent(0.5)).toBe('50%');
    expect(formatPercent(1)).toBe('100%');
    expect(formatPercent(0)).toBe('0%');
    expect(formatPercent('0.256')).toBe('25.6%');
    expect(formatPercent(null)).toBe('—');
    expect(formatPercent(Number.NaN)).toBe('—');
  });

  it('formatScore / formatMs / formatRank / truncateText', () => {
    expect(formatScore(0.61234)).toBe('0.6123');
    expect(formatScore(1, 2)).toBe('1.00');
    expect(formatScore(0)).toBe('0.0000');
    expect(formatScore(null)).toBe('—');
    expect(formatScore('abc')).toBe('—');
    expect(formatMs(18)).toBe('18 ms');
    expect(formatMs(18.6)).toBe('19 ms');
    expect(formatMs(null)).toBe('—');
    expect(formatRank(2)).toBe('#2');
    expect(formatRank(null)).toBe('—');
    expect(truncateText('  灭火器   压力表超压  ', 4)).toBe('灭火器 …');
    expect(truncateText('短文本')).toBe('短文本');
    expect(truncateText('')).toBe('—');
  });

  it('stageLoadingText：0–3s / 3–10s / >10s 三阶段文案', () => {
    expect(stageLoadingText(0)).toBe('正在检索已发布条款…');
    expect(stageLoadingText(2999)).toBe('正在检索已发布条款…');
    expect(stageLoadingText(3000)).toBe('仍在检索，请稍候…');
    expect(stageLoadingText(9999)).toBe('仍在检索，请稍候…');
    expect(stageLoadingText(10000)).toBe('AI 说明生成较慢，可继续等待…');
    expect(stageLoadingText(30000)).toBe('AI 说明生成较慢，可继续等待…');
    expect(stageLoadingText(-5)).toBe('正在检索已发布条款…');
    expect(stageLoadingText(Number.NaN)).toBe('正在检索已发布条款…');
  });

  it('isInsufficient：insufficientEvidence 或 aiStatus=INSUFFICIENT_EVIDENCE 任一成立', () => {
    const base = { insufficientEvidence: false, ai: { aiStatus: 'GENERATED_DRAFT' } } as unknown as SearchResponse;
    expect(isInsufficient(base)).toBe(false);
    expect(isInsufficient({ ...base, insufficientEvidence: true })).toBe(true);
    expect(
      isInsufficient({ ...base, ai: { aiStatus: 'INSUFFICIENT_EVIDENCE' } } as unknown as SearchResponse),
    ).toBe(true);
    expect(isInsufficient(null)).toBe(false);
    expect(isInsufficient(undefined)).toBe(false);
  });
});

describe('buildSearchPayload / 筛选默认值', () => {
  it('默认筛选：includeCustomUnverified 勾选，其余为 false；每次返回新对象', () => {
    const first = createDefaultSearchFilters();
    expect(first).toEqual({ mandatoryOnly: false, includeHistory: false, includeCustomUnverified: true });
    first.includeHistory = true;
    const second = createDefaultSearchFilters();
    expect(second.includeHistory).toBe(false);
    expect(DEFAULT_TOP_K).toBe(5);
    expect(TOP_K_OPTIONS).toEqual([3, 5, 8]);
  });

  it('省略空行业/空领域/空项目，libraryIds 空数组不下发', () => {
    const payload = buildSearchPayload({
      query: '  灭火器压力表超压  ',
      filters: { industry: '  ', domain: '', mandatoryOnly: false, includeHistory: false, includeCustomUnverified: true },
      topK: 5,
      projectId: '',
      libraryIds: [],
    });
    expect(payload).toEqual({
      query: '灭火器压力表超压',
      topK: 5,
      filters: { mandatoryOnly: false, includeHistory: false, includeCustomUnverified: true },
    });
    expect(payload.projectId).toBeUndefined();
    expect(payload.libraryIds).toBeUndefined();
    expect(payload.filters?.industry).toBeUndefined();
    expect(payload.filters?.domain).toBeUndefined();
  });

  it('显式筛选与非空项目/标准库原样下发，includeCustomUnverified=false 不被默认值覆盖', () => {
    const payload = buildSearchPayload({
      query: ' 消防通道被占用 ',
      filters: { industry: ' WIND_POWER ', domain: ' 消防与应急 ', mandatoryOnly: true, includeHistory: true, includeCustomUnverified: false },
      topK: 8,
      projectId: ' 12 ',
      libraryIds: ['1', '2'],
    });
    expect(payload).toEqual({
      query: '消防通道被占用',
      topK: 8,
      projectId: '12',
      libraryIds: ['1', '2'],
      filters: {
        industry: 'WIND_POWER',
        domain: '消防与应急',
        mandatoryOnly: true,
        includeHistory: true,
        includeCustomUnverified: false,
      },
    });
  });

  it('filters 缺省时按缺省口径：只含强制=false、历史=false、含自定义=true', () => {
    const payload = buildSearchPayload({ query: '测试问题' });
    expect(payload.filters).toEqual({ mandatoryOnly: false, includeHistory: false, includeCustomUnverified: true });
    expect(payload.topK).toBeUndefined();
  });
});

describe('字段错误与耗时分解', () => {
  it('字段名中文映射与 fieldErrors 归并', () => {
    expect(formatRetrievalFieldName('query')).toBe('问题描述');
    expect(formatRetrievalFieldName('topK')).toBe('返回条数（topK）');
    expect(formatRetrievalFieldName('filters.includeHistory')).toBe('包含历史版本');
    expect(formatRetrievalFieldName('unknownField')).toBe('unknownField');

    const grouped = groupFieldErrors([
      { field: 'query', reason: '问题描述过短' },
      { field: 'query', reason: '长度需 2–500' },
      { field: 'topK', reason: 'topK 超出 1–8' },
      { field: '', reason: '无字段信息' },
    ]);
    expect(grouped).toEqual({ query: '问题描述过短；长度需 2–500', topK: 'topK 超出 1–8' });
    expect(groupFieldErrors(null)).toEqual({});
    expect(
      formatFieldErrorText([
        { field: 'query', reason: '问题描述过短' },
        { field: 'libraryIds', reason: '不能为空数组' },
      ]),
    ).toBe('问题描述：问题描述过短；标准库范围：不能为空数组');
    expect(formatFieldErrorText(undefined)).toBe('');
  });

  it('buildTimingSegments：按 totalMs 算百分比；totalMs 缺失时按分项求和', () => {
    const segments = buildTimingSegments({ normalizeMs: 2, keywordMs: 4, vectorMs: 3, rerankMs: 1, totalMs: 10 });
    expect(segments.map((item) => item.key)).toEqual(['normalizeMs', 'keywordMs', 'vectorMs', 'rerankMs']);
    expect(segments.map((item) => item.ms)).toEqual([2, 4, 3, 1]);
    expect(segments.map((item) => item.percent)).toEqual([20, 40, 30, 10]);
    expect(segments[0].label).toBe('查询归一化');

    const fallback = buildTimingSegments({ normalizeMs: 1, keywordMs: 1, vectorMs: 2, rerankMs: 0, totalMs: 0 });
    expect(fallback.map((item) => item.percent)).toEqual([25, 25, 50, 0]);
    expect(buildTimingSegments(null)).toEqual([]);
  });
});

describe('最近检索（localStorage）', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('保存、去重置顶、最多 5 条', () => {
    for (let index = 1; index <= 7; index += 1) {
      saveRecentSearch({ query: `问题 ${index}`, at: `2026-01-0${index}T10:00:00+08:00`, topK: 5 });
    }
    const list = loadRecentSearches();
    expect(list).toHaveLength(RECENT_SEARCH_LIMIT);
    expect(list.map((item) => item.query)).toEqual(['问题 7', '问题 6', '问题 5', '问题 4', '问题 3']);
    expect(JSON.parse(localStorage.getItem(RECENT_SEARCH_STORAGE_KEY) ?? '[]')).toHaveLength(5);

    const withDuplicate = saveRecentSearch({ query: '问题 5', at: '2026-02-01T10:00:00+08:00', projectId: '12', topK: 8 });
    expect(withDuplicate[0]).toMatchObject({ query: '问题 5', projectId: '12', topK: 8 });
    expect(withDuplicate.filter((item) => item.query === '问题 5')).toHaveLength(1);
    expect(withDuplicate).toHaveLength(5);
  });

  it('空 query 不写入；损坏的 JSON 或非数组按空列表处理；清空生效', () => {
    expect(saveRecentSearch({ query: '   ', at: '' })).toEqual([]);
    expect(loadRecentSearches()).toEqual([]);

    localStorage.setItem(RECENT_SEARCH_STORAGE_KEY, '{not-json');
    expect(loadRecentSearches()).toEqual([]);
    localStorage.setItem(RECENT_SEARCH_STORAGE_KEY, JSON.stringify({ query: 'x' }));
    expect(loadRecentSearches()).toEqual([]);
    localStorage.setItem(
      RECENT_SEARCH_STORAGE_KEY,
      JSON.stringify([{ query: '' }, { query: '有效问题', at: '2026-01-01T00:00:00+08:00', topK: 'bad' }, null]),
    );
    expect(loadRecentSearches()).toEqual([{ query: '有效问题', at: '2026-01-01T00:00:00+08:00' }]);

    const next = saveRecentSearch({ query: '新问题', at: '2026-03-01T00:00:00+08:00' });
    expect(next[0].query).toBe('新问题');
    clearRecentSearches();
    expect(loadRecentSearches()).toEqual([]);
  });
});
