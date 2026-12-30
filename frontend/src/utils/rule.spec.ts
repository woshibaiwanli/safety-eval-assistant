import { describe, expect, it } from 'vitest';
import {
  formatCalcMode,
  formatImportValue,
  formatPoints,
  formatRuleFieldName,
  formatRuleFormula,
  formatRuleImportAction,
  formatRuleLevel,
  formatRuleState,
  formatScoringUnit,
  formatStepTiers,
  formatStepTiersText,
  parseStepTiersText,
  ruleImportActionTagType,
  ruleLevelTagType,
  ruleStateTagType,
  shortScoringUnit,
} from './rule';

describe('rule 枚举中文映射', () => {
  it('等级：一般 / 严重 / 重大 与标签颜色', () => {
    expect(formatRuleLevel('GENERAL')).toBe('一般');
    expect(formatRuleLevel('SERIOUS')).toBe('严重');
    expect(formatRuleLevel('CRITICAL')).toBe('重大');
    expect(formatRuleLevel(undefined)).toBe('—');
    expect(ruleLevelTagType('GENERAL')).toBe('info');
    expect(ruleLevelTagType('SERIOUS')).toBe('warning');
    expect(ruleLevelTagType('CRITICAL')).toBe('danger');
  });

  it('计分单位与简称', () => {
    expect(formatScoringUnit('PER_ITEM')).toBe('每具');
    expect(formatScoringUnit('PER_PLACE')).toBe('每处');
    expect(formatScoringUnit('PER_POINT')).toBe('每项');
    expect(formatScoringUnit('PER_TIME')).toBe('每次');
    expect(formatScoringUnit('PER_PERSON')).toBe('每人');
    expect(formatScoringUnit(null)).toBe('—');
    expect(shortScoringUnit('PER_ITEM')).toBe('具');
    expect(shortScoringUnit('PER_TIME')).toBe('次');
    expect(shortScoringUnit('')).toBe('');
  });

  it('计算方式与规则状态', () => {
    expect(formatCalcMode('FIXED')).toBe('固定分');
    expect(formatCalcMode('RANGE')).toBe('区间分');
    expect(formatCalcMode('STEP')).toBe('阶梯分');
    expect(formatCalcMode('')).toBe('—');

    expect(formatRuleState('DRAFT')).toBe('草稿');
    expect(formatRuleState('PUBLISHED')).toBe('已发布');
    expect(formatRuleState('DISABLED')).toBe('已停用');
    expect(ruleStateTagType('DRAFT')).toBe('info');
    expect(ruleStateTagType('PUBLISHED')).toBe('success');
    expect(ruleStateTagType('DISABLED')).toBe('warning');
  });

  it('导入动作中文与标签颜色', () => {
    expect(formatRuleImportAction('CREATE')).toBe('新建');
    expect(formatRuleImportAction('UPDATE_DRAFT')).toBe('更新草稿');
    expect(formatRuleImportAction('NEW_VERSION')).toBe('新建版本');
    expect(formatRuleImportAction('UNCHANGED')).toBe('无变化');
    expect(formatRuleImportAction('ERROR')).toBe('错误');
    expect(ruleImportActionTagType('CREATE')).toBe('success');
    expect(ruleImportActionTagType('ERROR')).toBe('danger');
    expect(formatRuleImportAction(undefined)).toBe('—');
  });
});

describe('规则计算口径格式化', () => {
  it('formatPoints 去掉无意义的尾随 0', () => {
    expect(formatPoints(1)).toBe('1');
    expect(formatPoints(1.5)).toBe('1.5');
    expect(formatPoints(1.25)).toBe('1.25');
    expect(formatPoints('2.50')).toBe('2.5');
    expect(formatPoints(null)).toBe('—');
    expect(formatPoints(undefined)).toBe('—');
  });

  it('阶梯摘要：区间档与无上限档', () => {
    expect(formatStepTiers(null)).toBe('未配置阶梯');
    expect(
      formatStepTiers(
        [
          { from: 1, to: 2, points: 2 },
          { from: 3, to: null, points: 4 },
        ],
        '次',
      ),
    ).toBe('1–2 次: 2 分；3 次及以上: 4 分');
    expect(formatStepTiers([{ from: 1, to: 1, points: 1 }], '次')).toBe('1 次: 1 分');
  });

  it('FIXED：1 分/具（上限 2 分）', () => {
    expect(
      formatRuleFormula({
        calcMode: 'FIXED',
        unitPoints: 1,
        rangeMin: null,
        rangeMax: null,
        stepTiers: null,
        maxPoints: 2,
        scoringUnit: 'PER_ITEM',
      }),
    ).toBe('1 分/具（上限 2 分）');
    expect(
      formatRuleFormula({
        calcMode: 'FIXED',
        unitPoints: 1.5,
        rangeMin: null,
        rangeMax: null,
        stepTiers: null,
        maxPoints: null,
        scoringUnit: 'PER_PLACE',
      }),
    ).toBe('1.5 分/处');
    expect(
      formatRuleFormula({
        calcMode: 'FIXED',
        unitPoints: null,
        rangeMin: null,
        rangeMax: null,
        stepTiers: null,
        maxPoints: null,
        scoringUnit: 'PER_ITEM',
      }),
    ).toBe('未设置单位分值');
  });

  it('RANGE：1–2 分/具（上限 2 分）', () => {
    expect(
      formatRuleFormula({
        calcMode: 'RANGE',
        unitPoints: null,
        rangeMin: 1,
        rangeMax: 2,
        stepTiers: null,
        maxPoints: 2,
        scoringUnit: 'PER_ITEM',
      }),
    ).toBe('1–2 分/具（上限 2 分）');
    expect(
      formatRuleFormula({
        calcMode: 'RANGE',
        unitPoints: null,
        rangeMin: null,
        rangeMax: 2,
        stepTiers: null,
        maxPoints: null,
        scoringUnit: 'PER_ITEM',
      }),
    ).toBe('未设置区间');
  });

  it('STEP：1–2 次: 2 分；3 次及以上: 4 分', () => {
    expect(
      formatRuleFormula({
        calcMode: 'STEP',
        unitPoints: null,
        rangeMin: null,
        rangeMax: null,
        stepTiers: [
          { from: 1, to: 2, points: 2 },
          { from: 3, to: null, points: 4 },
        ],
        maxPoints: 4,
        scoringUnit: 'PER_TIME',
      }),
    ).toBe('1–2 次: 2 分；3 次及以上: 4 分');
    expect(
      formatRuleFormula({
        calcMode: 'STEP',
        unitPoints: null,
        rangeMin: null,
        rangeMax: null,
        stepTiers: null,
        maxPoints: null,
        scoringUnit: 'PER_TIME',
      }),
    ).toBe('未配置阶梯');
  });
});

describe('阶梯文本语法', () => {
  it('解析 1-2:1;3-:2 与 3+:2 两种无上限写法', () => {
    expect(parseStepTiersText('1-2:1;3-:2')).toEqual([
      { from: 1, to: 2, points: 1 },
      { from: 3, to: null, points: 2 },
    ]);
    expect(parseStepTiersText(' 1-2 : 1 ； 3+ : 4.5 ')).toEqual([
      { from: 1, to: 2, points: 1 },
      { from: 3, to: null, points: 4.5 },
    ]);
    expect(parseStepTiersText('1-2：1')).toEqual([{ from: 1, to: 2, points: 1 }]);
  });

  it('空串与非法语法抛出中文错误', () => {
    expect(() => parseStepTiersText('')).toThrow('请输入阶梯表达式');
    expect(() => parseStepTiersText('abc')).toThrow(/无法解析阶梯/);
    expect(() => parseStepTiersText('1-2:1;bad')).toThrow(/无法解析阶梯“bad”/);
  });

  it('formatStepTiersText 与解析互为往返', () => {
    const tiers = [
      { from: 1, to: 2, points: 2 },
      { from: 3, to: null, points: 4 },
    ];
    const text = formatStepTiersText(tiers);
    expect(text).toBe('1-2:2;3-:4');
    expect(parseStepTiersText(text)).toEqual(tiers);
    expect(formatStepTiersText(null)).toBe('');
  });
});

describe('导入结果展示', () => {
  it('字段名中文映射', () => {
    expect(formatRuleFieldName('unitPoints')).toBe('单位分值');
    expect(formatRuleFieldName('maxPoints')).toBe('单条上限');
    expect(formatRuleFieldName('unknownField')).toBe('unknownField');
  });

  it('before/after 值展示', () => {
    expect(formatImportValue('title', null)).toBe('（空）');
    expect(formatImportValue('title', '')).toBe('（空）');
    expect(formatImportValue('title', '灭火器检查')).toBe('灭火器检查');
    expect(formatImportValue('level', 'SERIOUS')).toBe('严重');
    expect(formatImportValue('scoringUnit', 'PER_ITEM')).toBe('每具');
    expect(formatImportValue('calcMode', 'STEP')).toBe('阶梯分');
    expect(formatImportValue('stackable', true)).toBe('是');
    expect(formatImportValue('stackable', false)).toBe('否');
    expect(
      formatImportValue('stepTiers', [
        { from: 1, to: 2, points: 2 },
        { from: 3, to: null, points: 4 },
      ]),
    ).toBe('1–2: 2 分；3及以上: 4 分');
    expect(formatImportValue('unitPoints', 1.5)).toBe('1.5');
  });
});
