<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { toApiError } from '@/api/http';
import { createRule, updateRule } from '@/api/rules';
import type { CalcMode, RuleLevel, RulePayload, ScoringRule, ScoringUnit } from '@/types/rule';
import {
  CALC_MODE_OPTIONS,
  RULE_LEVEL_OPTIONS,
  SCORING_UNIT_OPTIONS,
  formatPoints,
  formatStepTiersText,
  parseStepTiersText,
} from '@/utils/rule';

interface TierRow {
  from: string;
  to: string;
  points: string;
}

const props = withDefaults(defineProps<{ modelValue: boolean; rule?: ScoringRule | null }>(), { rule: null });

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved', rule: ScoringRule): void;
  /** 409 规则已被他人修改（父组件负责刷新） */
  (e: 'conflict'): void;
  /** 规则状态已变化（例如已不是草稿），父组件负责刷新 */
  (e: 'stale'): void;
}>();

const KNOWN_FIELDS = [
  'ruleCode',
  'title',
  'level',
  'issueType',
  'ruleText',
  'scoringUnit',
  'calcMode',
  'unitPoints',
  'rangeMin',
  'rangeMax',
  'stepTiers',
  'maxPoints',
  'stackable',
  'effectiveFrom',
  'effectiveTo',
  'sourceNote',
  'clauseId',
  'standardVersionId',
];

const isEdit = computed(() => props.rule !== null);
const dialogTitle = computed(() => (isEdit.value ? `编辑规则草稿（${props.rule?.ruleCode ?? ''} v${props.rule?.ruleVersion ?? ''}）` : '新建规则'));

const submitting = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});
const stepText = ref('');
const stepParseError = ref('');

const form = reactive({
  ruleCode: '',
  title: '',
  level: '' as RuleLevel | '',
  issueType: '',
  ruleText: '',
  scoringUnit: '' as ScoringUnit | '',
  calcMode: '' as CalcMode | '',
  unitPoints: '',
  rangeMin: '',
  rangeMax: '',
  maxPoints: '',
  stepTiers: [] as TierRow[],
  stackable: false,
  effectiveFrom: null as string | null,
  effectiveTo: null as string | null,
  sourceNote: '',
  clauseId: '',
  standardVersionId: '',
});

function numToText(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '';
  }
  const text = formatPoints(value);
  return text === '—' ? '' : text;
}

function resetForm(): void {
  const rule = props.rule;
  form.ruleCode = rule?.ruleCode ?? '';
  form.title = rule?.title ?? '';
  form.level = rule?.level ?? '';
  form.issueType = rule?.issueType ?? '';
  form.ruleText = rule?.ruleText ?? '';
  form.scoringUnit = rule?.scoringUnit ?? '';
  form.calcMode = rule?.calcMode ?? '';
  form.unitPoints = numToText(rule?.unitPoints);
  form.rangeMin = numToText(rule?.rangeMin);
  form.rangeMax = numToText(rule?.rangeMax);
  form.maxPoints = numToText(rule?.maxPoints);
  form.stepTiers = (rule?.stepTiers ?? []).map((tier) => ({
    from: String(tier.from),
    to: tier.to === null || tier.to === undefined ? '' : String(tier.to),
    points: numToText(tier.points),
  }));
  form.stackable = rule?.stackable ?? false;
  form.effectiveFrom = rule?.effectiveFrom ?? null;
  form.effectiveTo = rule?.effectiveTo ?? null;
  form.sourceNote = rule?.sourceNote ?? '';
  form.clauseId = rule?.clauseId ?? '';
  form.standardVersionId = rule?.standardVersionId ?? '';
  stepText.value = formatStepTiersText(rule?.stepTiers);
  stepParseError.value = '';
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      resetForm();
    }
  },
);

function close(): void {
  emit('update:modelValue', false);
}

function handleCalcModeChange(): void {
  // 切换计算方式：清空并重置对应字段，避免把不相关字段传给后端
  form.unitPoints = '';
  form.rangeMin = '';
  form.rangeMax = '';
  form.stepTiers = form.calcMode === 'STEP' ? [{ from: '', to: '', points: '' }] : [];
  stepText.value = '';
  stepParseError.value = '';
  const next = { ...fieldErrors.value };
  delete next.unitPoints;
  delete next.rangeMin;
  delete next.rangeMax;
  delete next.stepTiers;
  fieldErrors.value = next;
}

function setFormDate(field: 'effectiveFrom' | 'effectiveTo', value: unknown): void {
  form[field] = typeof value === 'string' && value ? value : null;
}

function addTier(): void {
  if (form.stepTiers.length >= 20) {
    ElMessage.warning('阶梯最多 20 档');
    return;
  }
  form.stepTiers.push({ from: '', to: '', points: '' });
}

function removeTier(index: number): void {
  form.stepTiers.splice(index, 1);
}

function handleParseStepText(): void {
  stepParseError.value = '';
  try {
    const tiers = parseStepTiersText(stepText.value);
    if (tiers.length > 20) {
      stepParseError.value = '阶梯最多 20 档';
      return;
    }
    form.stepTiers = tiers.map((tier) => ({
      from: String(tier.from),
      to: tier.to === null ? '' : String(tier.to),
      points: formatPoints(tier.points),
    }));
  } catch (err) {
    stepParseError.value = err instanceof Error ? err.message : '解析失败';
  }
}

function parseOptionalNumber(raw: string): { valid: boolean; value: number | null } {
  const text = raw.trim();
  if (!text) {
    return { valid: true, value: null };
  }
  const num = Number(text);
  if (!Number.isFinite(num)) {
    return { valid: false, value: null };
  }
  return { valid: true, value: num };
}

/** 前端基础校验（服务端仍会做全量校验并返回 RULE-1001） */
function validateLocally(): Record<string, string> {
  const errors: Record<string, string> = {};
  const ruleCode = form.ruleCode.trim();
  if (!isEdit.value) {
    if (!ruleCode) {
      errors.ruleCode = '请输入规则编码';
    } else if (!/^[A-Z0-9][A-Z0-9_-]{1,63}$/.test(ruleCode)) {
      errors.ruleCode = '规则编码只能由大写字母、数字、-、_ 组成，2–64 位';
    }
  }
  if (!form.title.trim()) {
    errors.title = '请输入规则名称';
  } else if (form.title.trim().length > 200) {
    errors.title = '规则名称不超过 200 个字符';
  }
  if (!form.level) {
    errors.level = '请选择等级';
  }
  if (!form.scoringUnit) {
    errors.scoringUnit = '请选择计分单位';
  }
  if (!form.calcMode) {
    errors.calcMode = '请选择计算方式';
  }
  if (form.issueType.trim().length > 64) {
    errors.issueType = '问题类型不超过 64 个字符';
  }
  if (form.ruleText.length > 5000) {
    errors.ruleText = '规则原文不超过 5000 个字符';
  }
  if (form.sourceNote.trim().length > 500) {
    errors.sourceNote = '来源说明不超过 500 个字符';
  }
  if (form.calcMode === 'FIXED') {
    const unit = parseOptionalNumber(form.unitPoints);
    if (!unit.valid) {
      errors.unitPoints = '单位分值必须是数字';
    } else if (unit.value === null) {
      errors.unitPoints = '固定分必须填写单位分值';
    } else if (unit.value < 0) {
      errors.unitPoints = '单位分值不能为负数';
    }
  }
  if (form.calcMode === 'RANGE') {
    const min = parseOptionalNumber(form.rangeMin);
    const max = parseOptionalNumber(form.rangeMax);
    if (!min.valid) {
      errors.rangeMin = '区间下限必须是数字';
    } else if (min.value === null) {
      errors.rangeMin = '区间分必须填写区间下限';
    } else if (min.value < 0) {
      errors.rangeMin = '区间下限不能为负数';
    }
    if (!max.valid) {
      errors.rangeMax = '区间上限必须是数字';
    } else if (max.value === null) {
      errors.rangeMax = '区间分必须填写区间上限';
    } else if (max.value < 0) {
      errors.rangeMax = '区间上限不能为负数';
    }
    if (!errors.rangeMin && !errors.rangeMax && min.value !== null && max.value !== null && min.value > max.value) {
      errors.rangeMax = '区间上限不能小于区间下限';
    }
  }
  if (form.calcMode === 'STEP') {
    if (form.stepTiers.length === 0) {
      errors.stepTiers = '阶梯分必须至少配置一档';
    } else if (form.stepTiers.length > 20) {
      errors.stepTiers = '阶梯最多 20 档';
    } else {
      for (let i = 0; i < form.stepTiers.length; i += 1) {
        const row = form.stepTiers[i];
        const fromText = row.from.trim();
        const toText = row.to.trim();
        const pointsText = row.points.trim();
        if (!/^\d+$/.test(fromText) || Number(fromText) < 1) {
          errors.stepTiers = `第 ${i + 1} 档：起始次数必须是不小于 1 的整数`;
          break;
        }
        if (toText !== '' && (!/^\d+$/.test(toText) || Number(toText) < Number(fromText))) {
          errors.stepTiers = `第 ${i + 1} 档：结束次数必须是不小于起始次数的整数，或留空表示无上限`;
          break;
        }
        const points = parseOptionalNumber(pointsText);
        if (!points.valid || points.value === null) {
          errors.stepTiers = `第 ${i + 1} 档：分值必须是数字`;
          break;
        }
        if (points.value < 0) {
          errors.stepTiers = `第 ${i + 1} 档：分值不能为负数`;
          break;
        }
      }
    }
  }
  const maxPoints = parseOptionalNumber(form.maxPoints);
  if (!maxPoints.valid) {
    errors.maxPoints = '单条上限必须是数字';
  } else if (maxPoints.value !== null && maxPoints.value < 0) {
    errors.maxPoints = '单条上限不能为负数';
  }
  if (form.effectiveFrom && form.effectiveTo && form.effectiveFrom > form.effectiveTo) {
    errors.effectiveTo = '生效截止不能早于生效起始';
  }
  if (form.clauseId.trim() && !/^\d+$/.test(form.clauseId.trim())) {
    errors.clauseId = '关联条款 ID 必须是数字';
  }
  if (form.standardVersionId.trim() && !/^\d+$/.test(form.standardVersionId.trim())) {
    errors.standardVersionId = '标准版本 ID 必须是数字';
  }
  return errors;
}

function buildPayload(): RulePayload {
  const mode = form.calcMode as CalcMode;
  const payload: RulePayload = {
    title: form.title.trim(),
    level: form.level as RuleLevel,
    issueType: form.issueType.trim(),
    ruleText: form.ruleText,
    scoringUnit: form.scoringUnit as ScoringUnit,
    calcMode: mode,
    unitPoints: mode === 'FIXED' ? parseOptionalNumber(form.unitPoints).value : null,
    rangeMin: mode === 'RANGE' ? parseOptionalNumber(form.rangeMin).value : null,
    rangeMax: mode === 'RANGE' ? parseOptionalNumber(form.rangeMax).value : null,
    stepTiers:
      mode === 'STEP'
        ? form.stepTiers.map((row) => ({
            from: Number(row.from.trim()),
            to: row.to.trim() === '' ? null : Number(row.to.trim()),
            points: Number(row.points.trim()),
          }))
        : null,
    maxPoints: parseOptionalNumber(form.maxPoints).value,
    stackable: form.stackable,
    effectiveFrom: form.effectiveFrom || null,
    effectiveTo: form.effectiveTo || null,
    sourceNote: form.sourceNote.trim(),
    clauseId: form.clauseId.trim() || null,
    standardVersionId: form.standardVersionId.trim() || null,
  };
  if (!isEdit.value) {
    payload.ruleCode = form.ruleCode.trim();
  }
  return payload;
}

async function submit(): Promise<void> {
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
  const errors = validateLocally();
  if (Object.keys(errors).length > 0) {
    fieldErrors.value = errors;
    formError.value = '表单校验未通过，请检查标红的字段';
    return;
  }
  submitting.value = true;
  try {
    let saved: ScoringRule;
    if (isEdit.value && props.rule) {
      saved = await updateRule(props.rule.ruleId, buildPayload(), props.rule.version);
      ElMessage.success('规则草稿已保存');
    } else {
      saved = await createRule(buildPayload());
      ElMessage.success('规则草稿已创建');
    }
    emit('saved', saved);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-RULE-2002') {
      close();
      emit('conflict');
      return;
    }
    if (apiError.code === 'SAE-RULE-1003') {
      formError.value = apiError.detail || '已发布或已停用的规则不可原地修改，请新建版本';
      emit('stale');
      return;
    }
    if (apiError.code === 'SAE-RULE-1001') {
      const mapped: Record<string, string> = {};
      const unknown: string[] = [];
      for (const item of apiError.fieldErrors ?? []) {
        const reason = item.reason || '输入不合法';
        if (KNOWN_FIELDS.includes(item.field)) {
          mapped[item.field] = reason;
        } else {
          unknown.push(`${item.field}：${reason}`);
        }
      }
      fieldErrors.value = mapped;
      const detail = apiError.detail || '规则校验未通过，请检查表单';
      formError.value = unknown.length > 0 ? `${detail}（${unknown.join('；')}）` : detail;
      return;
    }
    formError.value = apiError.detail || apiError.title || '保存失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="dialogTitle"
    width="780px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="rule-form__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
      :description="formTraceId ? `traceId：${formTraceId}` : undefined"
    />

    <el-form
      label-width="110px"
      @submit.prevent="submit"
    >
      <div class="rule-form__row">
        <el-form-item
          label="规则编码"
          class="rule-form__col"
          :error="fieldErrors.ruleCode"
        >
          <el-input
            v-model="form.ruleCode"
            :disabled="isEdit"
            maxlength="64"
            placeholder="大写字母、数字、-、_，例如 R-FIRE-001"
          />
        </el-form-item>
        <el-form-item
          label="规则名称"
          class="rule-form__col rule-form__col--wide"
          :error="fieldErrors.title"
        >
          <el-input
            v-model="form.title"
            maxlength="200"
            placeholder="例如：灭火器未定期检查（合成演示规则）"
          />
        </el-form-item>
      </div>

      <div class="rule-form__row">
        <el-form-item
          label="等级"
          class="rule-form__col"
          :error="fieldErrors.level"
        >
          <el-select
            v-model="form.level"
            class="full-width"
            placeholder="请选择等级"
          >
            <el-option
              v-for="item in RULE_LEVEL_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          label="计分单位"
          class="rule-form__col"
          :error="fieldErrors.scoringUnit"
        >
          <el-select
            v-model="form.scoringUnit"
            class="full-width"
            placeholder="请选择计分单位"
          >
            <el-option
              v-for="item in SCORING_UNIT_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          label="计算方式"
          class="rule-form__col"
          :error="fieldErrors.calcMode"
        >
          <el-select
            v-model="form.calcMode"
            class="full-width"
            placeholder="请选择计算方式"
            @change="handleCalcModeChange"
          >
            <el-option
              v-for="item in CALC_MODE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
      </div>

      <el-form-item
        label="问题类型"
        :error="fieldErrors.issueType"
      >
        <el-input
          v-model="form.issueType"
          maxlength="64"
          placeholder="可选，例如 FIRE_EQUIPMENT / REPEAT_ISSUE"
        />
      </el-form-item>

      <el-form-item
        label="规则原文"
        :error="fieldErrors.ruleText"
      >
        <el-input
          v-model="form.ruleText"
          type="textarea"
          :rows="4"
          maxlength="5000"
          show-word-limit
          placeholder="规则说明/扣分口径原文，便于评估员理解"
        />
      </el-form-item>

      <!-- FIXED -->
      <template v-if="form.calcMode === 'FIXED'">
        <el-form-item
          label="单位分值"
          required
          :error="fieldErrors.unitPoints"
        >
          <el-input
            v-model="form.unitPoints"
            class="num-input"
            placeholder="例如 1.00"
          />
          <span class="form-hint form-hint--inline">每发现 1 个问题计多少分（≥0）</span>
        </el-form-item>
      </template>

      <!-- RANGE -->
      <template v-if="form.calcMode === 'RANGE'">
        <el-form-item
          label="区间分值"
          required
          :error="fieldErrors.rangeMin || fieldErrors.rangeMax"
        >
          <div class="range-row">
            <el-input
              v-model="form.rangeMin"
              class="num-input"
              placeholder="下限，例如 1.00"
            />
            <span class="range-row__sep">至</span>
            <el-input
              v-model="form.rangeMax"
              class="num-input"
              placeholder="上限，例如 2.00"
            />
            <span class="form-hint form-hint--inline">需满足 0 ≤ 下限 ≤ 上限</span>
          </div>
        </el-form-item>
      </template>

      <!-- STEP -->
      <template v-if="form.calcMode === 'STEP'">
        <el-form-item
          label="阶梯分档"
          required
          :error="fieldErrors.stepTiers"
        >
          <div class="tier-editor">
            <div
              v-for="(row, index) in form.stepTiers"
              :key="index"
              class="tier-row"
            >
              <span class="tier-row__label">第 {{ index + 1 }} 档</span>
              <el-input
                v-model="row.from"
                class="tier-row__input"
                placeholder="起始，如 1"
              />
              <span class="range-row__sep">至</span>
              <el-input
                v-model="row.to"
                class="tier-row__input"
                placeholder="结束，空=无上限"
              />
              <span class="range-row__sep">分/次</span>
              <el-input
                v-model="row.points"
                class="tier-row__input"
                placeholder="分值，如 2"
              />
              <el-button
                link
                type="danger"
                :disabled="form.stepTiers.length <= 1"
                @click="removeTier(index)"
              >
                删除
              </el-button>
            </div>
            <div class="tier-actions">
              <el-button
                size="small"
                :disabled="form.stepTiers.length >= 20"
                @click="addTier"
              >
                + 添加阶梯
              </el-button>
              <span class="form-hint">最多 20 档；仅最后一档可留空（无上限），各档需按起始升序且不重叠。</span>
            </div>
            <div class="tier-parse">
              <el-input
                v-model="stepText"
                class="tier-parse__input"
                placeholder="按文本解析，例如 1-2:1;3-:2"
                @keyup.enter="handleParseStepText"
              />
              <el-button
                size="small"
                @click="handleParseStepText"
              >
                按文本解析填充
              </el-button>
            </div>
            <div
              v-if="stepParseError"
              class="tier-parse__error"
            >
              {{ stepParseError }}
            </div>
          </div>
        </el-form-item>
      </template>

      <div class="rule-form__row">
        <el-form-item
          label="单条上限"
          class="rule-form__col"
          :error="fieldErrors.maxPoints"
        >
          <el-input
            v-model="form.maxPoints"
            class="num-input"
            placeholder="可选，例如 2.00"
          />
        </el-form-item>
        <el-form-item
          label="可叠加"
          class="rule-form__col"
        >
          <el-switch
            v-model="form.stackable"
            active-text="允许叠加"
            inactive-text="不叠加"
          />
        </el-form-item>
      </div>

      <div class="rule-form__row">
        <el-form-item
          label="生效起始"
          class="rule-form__col"
          :error="fieldErrors.effectiveFrom"
        >
          <el-date-picker
            :model-value="form.effectiveFrom ?? undefined"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="可选"
            @update:model-value="setFormDate('effectiveFrom', $event)"
          />
        </el-form-item>
        <el-form-item
          label="生效截止"
          class="rule-form__col"
          :error="fieldErrors.effectiveTo"
        >
          <el-date-picker
            :model-value="form.effectiveTo ?? undefined"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="可选"
            @update:model-value="setFormDate('effectiveTo', $event)"
          />
        </el-form-item>
      </div>

      <div class="rule-form__row">
        <el-form-item
          label="关联条款 ID"
          class="rule-form__col"
          :error="fieldErrors.clauseId"
        >
          <el-input
            v-model="form.clauseId"
            maxlength="20"
            placeholder="可选，已发布条款的数字 ID"
          />
        </el-form-item>
        <el-form-item
          label="标准版本 ID"
          class="rule-form__col"
          :error="fieldErrors.standardVersionId"
        >
          <el-input
            v-model="form.standardVersionId"
            maxlength="20"
            placeholder="可选，标准版本的数字 ID"
          />
        </el-form-item>
      </div>

      <el-form-item
        label="来源说明"
        :error="fieldErrors.sourceNote"
      >
        <el-input
          v-model="form.sourceNote"
          maxlength="500"
          show-word-limit
          placeholder="可选，例如：合成演示规则，自拟，非真实扣分标准"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button
        :disabled="submitting"
        @click="close"
      >
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        @click="submit"
      >
        {{ isEdit ? '保存草稿' : '创建规则草稿' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.rule-form__alert {
  margin-bottom: 12px;
}

.rule-form__row {
  display: flex;
  flex-wrap: wrap;
  gap: 0 12px;
}

.rule-form__col {
  flex: 1;
  min-width: 200px;
}

.rule-form__col--wide {
  flex: 1.6;
}

.full-width {
  width: 100%;
}

.num-input {
  width: 150px;
}

.form-hint {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.form-hint--inline {
  margin-left: 10px;
}

.range-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.range-row__sep {
  color: var(--sa-text-secondary);
}

.tier-editor {
  width: 100%;
}

.tier-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.tier-row__label {
  flex-shrink: 0;
  width: 56px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.tier-row__input {
  width: 120px;
}

.tier-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 4px 0 8px;
}

.tier-parse {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tier-parse__input {
  width: 280px;
}

.tier-parse__error {
  margin-top: 4px;
  font-size: 12px;
  color: var(--sa-danger);
}
</style>
