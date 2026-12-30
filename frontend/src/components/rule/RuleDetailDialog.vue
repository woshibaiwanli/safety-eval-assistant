<script setup lang="ts">
import { computed } from 'vue';
import type { ScoringRule } from '@/types/rule';
import { formatDateTime } from '@/utils/format';
import {
  formatCalcMode,
  formatPoints,
  formatRuleFormula,
  formatRuleLevel,
  formatRuleState,
  formatScoringUnit,
  ruleLevelTagType,
  ruleStateTagType,
} from '@/utils/rule';

const props = withDefaults(defineProps<{ modelValue: boolean; rule?: ScoringRule | null }>(), { rule: null });
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>();

const tiers = computed(() => props.rule?.stepTiers ?? []);
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="rule ? `规则详情：${rule.ruleCode} v${rule.ruleVersion}` : '规则详情'"
    width="760px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-if="rule">
      <el-descriptions
        :column="2"
        border
      >
        <el-descriptions-item label="规则编码">
          {{ rule.ruleCode }}
        </el-descriptions-item>
        <el-descriptions-item label="版本">
          v{{ rule.ruleVersion }}
          <el-tag
            size="small"
            class="inline-tag"
            :type="ruleStateTagType(rule.state)"
          >
            {{ formatRuleState(rule.state) }}
          </el-tag>
          <el-tag
            v-if="rule.isCurrent && rule.state === 'PUBLISHED'"
            size="small"
            class="inline-tag"
            type="success"
            effect="plain"
          >
            当前
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item
          label="规则名称"
          :span="2"
        >
          {{ rule.title }}
        </el-descriptions-item>
        <el-descriptions-item label="等级">
          <el-tag
            size="small"
            :type="ruleLevelTagType(rule.level)"
          >
            {{ formatRuleLevel(rule.level) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="问题类型">
          {{ rule.issueType || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="计分单位">
          {{ formatScoringUnit(rule.scoringUnit) }}
        </el-descriptions-item>
        <el-descriptions-item label="计算方式">
          {{ formatCalcMode(rule.calcMode) }}
        </el-descriptions-item>
        <el-descriptions-item
          label="计算口径"
          :span="2"
        >
          {{ formatRuleFormula(rule) }}
        </el-descriptions-item>

        <template v-if="rule.calcMode === 'FIXED'">
          <el-descriptions-item label="单位分值">
            {{ formatPoints(rule.unitPoints) }} 分
          </el-descriptions-item>
          <el-descriptions-item label="单条上限">
            {{ rule.maxPoints === null || rule.maxPoints === undefined ? '—' : `${formatPoints(rule.maxPoints)} 分` }}
          </el-descriptions-item>
        </template>
        <template v-else-if="rule.calcMode === 'RANGE'">
          <el-descriptions-item label="区间下限">
            {{ formatPoints(rule.rangeMin) }} 分
          </el-descriptions-item>
          <el-descriptions-item label="区间上限">
            {{ formatPoints(rule.rangeMax) }} 分
          </el-descriptions-item>
          <el-descriptions-item
            label="单条上限"
            :span="2"
          >
            {{ rule.maxPoints === null || rule.maxPoints === undefined ? '—' : `${formatPoints(rule.maxPoints)} 分` }}
          </el-descriptions-item>
        </template>
        <template v-else-if="rule.calcMode === 'STEP'">
          <el-descriptions-item
            label="阶梯分档"
            :span="2"
          >
            <el-table
              v-if="tiers.length > 0"
              :data="tiers"
              size="small"
              border
            >
              <el-table-column
                type="index"
                label="档位"
                width="70"
              />
              <el-table-column
                label="起始次数"
                width="110"
              >
                <template #default="{ row }">
                  {{ row.from }}
                </template>
              </el-table-column>
              <el-table-column
                label="结束次数"
                width="110"
              >
                <template #default="{ row }">
                  {{ row.to === null || row.to === undefined ? '无上限' : row.to }}
                </template>
              </el-table-column>
              <el-table-column
                label="分值"
              >
                <template #default="{ row }">
                  {{ formatPoints(row.points) }} 分
                </template>
              </el-table-column>
            </el-table>
            <span v-else>未配置阶梯</span>
          </el-descriptions-item>
          <el-descriptions-item
            label="单条上限"
            :span="2"
          >
            {{ rule.maxPoints === null || rule.maxPoints === undefined ? '—' : `${formatPoints(rule.maxPoints)} 分` }}
          </el-descriptions-item>
        </template>

        <el-descriptions-item label="可叠加">
          {{ rule.stackable ? '是' : '否' }}
        </el-descriptions-item>
        <el-descriptions-item label="生效期间">
          {{ rule.effectiveFrom ?? '不限' }} ~ {{ rule.effectiveTo ?? '不限' }}
        </el-descriptions-item>
        <el-descriptions-item label="关联条款 ID">
          {{ rule.clauseId ? `#${rule.clauseId}` : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="标准版本 ID">
          {{ rule.standardVersionId ? `#${rule.standardVersionId}` : '—' }}
        </el-descriptions-item>
        <el-descriptions-item
          label="规则原文"
          :span="2"
        >
          <div class="rule-text">
            {{ rule.ruleText || '—' }}
          </div>
        </el-descriptions-item>
        <el-descriptions-item
          label="来源说明"
          :span="2"
        >
          {{ rule.sourceNote || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="审核人 / 审核时间">
          {{ rule.reviewedBy || '—' }} / {{ formatDateTime(rule.reviewedAt) }}
        </el-descriptions-item>
        <el-descriptions-item label="发布人 / 发布时间">
          {{ rule.publishedBy || '—' }} / {{ formatDateTime(rule.publishedAt) }}
        </el-descriptions-item>
        <el-descriptions-item label="创建时间">
          {{ formatDateTime(rule.createdAt) }}
        </el-descriptions-item>
        <el-descriptions-item label="更新时间">
          {{ formatDateTime(rule.updatedAt) }}
        </el-descriptions-item>
      </el-descriptions>
    </template>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">
        关闭
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.inline-tag {
  margin-left: 6px;
}

.rule-text {
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 22px;
}
</style>
