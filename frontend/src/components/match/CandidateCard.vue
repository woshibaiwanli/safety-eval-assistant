<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import type { SearchItem } from '@/types/retrieval';
import {
  confidenceTagType,
  effectStatusTagType,
  formatConfidence,
  formatEffectStatus,
  formatMandatoryLabel,
  formatRelevance,
  formatScore,
  formatSource,
  mandatoryTagTypeOf,
  severityTagType,
  sourceTagType,
} from '@/utils/retrieval';
import { formatRuleLevel, ruleLevelTagType } from '@/utils/rule';

const props = withDefaults(
  defineProps<{
    item: SearchItem;
    /** 本次会话内该条款已提交过反馈 */
    feedbackDone?: boolean;
  }>(),
  { feedbackDone: false },
);

const emit = defineEmits<{
  (e: 'feedback', item: SearchItem): void;
  (e: 'interpret', item: SearchItem): void;
}>();

/** 原文最多展示 220 字，超出折叠 */
const QUOTE_PREVIEW_LIMIT = 220;
const expanded = ref(false);

watch(
  () => props.item.clauseId,
  () => {
    expanded.value = false;
  },
);

const quoteText = computed(() => props.item.quote ?? '');
const isQuoteLong = computed(() => quoteText.value.length > QUOTE_PREVIEW_LIMIT);
const displayedQuote = computed(() => {
  if (expanded.value || !isQuoteLong.value) {
    return quoteText.value;
  }
  return `${quoteText.value.slice(0, QUOTE_PREVIEW_LIMIT)}…`;
});

const anchors = computed(() => props.item.anchors ?? []);
const linkedRules = computed(() => props.item.linkedRules ?? []);

async function copySummary(): Promise<void> {
  const text = `${props.item.standardNo} ${props.item.clauseNo}\n${quoteText.value}`.trim();
  try {
    if (typeof navigator === 'undefined' || !navigator.clipboard || !navigator.clipboard.writeText) {
      throw new Error('clipboard unavailable');
    }
    await navigator.clipboard.writeText(text);
    ElMessage.success('已复制条款要点');
  } catch {
    ElMessage.warning('复制失败，请手动选中原文复制');
  }
}

function handleFeedback(): void {
  emit('feedback', props.item);
}

/** 跳转条款解读页（M4）：由父组件带 clauseId 路由跳转 */
function handleInterpret(): void {
  emit('interpret', props.item);
}
</script>

<template>
  <el-card
    shadow="never"
    class="candidate-card"
  >
    <div class="candidate-card__head">
      <div class="candidate-card__title-row">
        <span class="candidate-card__clause-no">{{ item.clauseNo }}</span>
        <span class="candidate-card__title">{{ item.title || '（无标题）' }}</span>
      </div>
      <div class="candidate-card__tags">
        <el-tooltip
          :content="item.standardName"
          :disabled="!item.standardName"
          placement="top"
        >
          <el-tag
            size="small"
            effect="plain"
          >
            {{ item.standardNo }}
          </el-tag>
        </el-tooltip>
        <el-tag
          size="small"
          effect="plain"
        >
          {{ item.versionLabel }}
        </el-tag>
        <el-tag
          size="small"
          :type="effectStatusTagType(item.effectStatus)"
        >
          {{ formatEffectStatus(item.effectStatus) }}
        </el-tag>
        <el-tooltip
          v-if="item.isCustomUnverified"
          content="该标准为自定义 / 合成标准，未经官方核验，仅作演示或内部参考"
          placement="top"
        >
          <el-tag
            size="small"
            type="warning"
          >
            未官方核验
          </el-tag>
        </el-tooltip>
        <el-tag
          size="small"
          :type="mandatoryTagTypeOf(item.mandatory)"
          effect="plain"
        >
          {{ formatMandatoryLabel(item.mandatory) }}
        </el-tag>
        <el-tag
          v-if="item.relevance"
          size="small"
          :type="severityTagType(item.relevance)"
        >
          相关度：{{ formatRelevance(item.relevance) }}
        </el-tag>
        <el-tag
          v-else
          size="small"
          type="info"
          effect="plain"
        >
          相关度：未评定
        </el-tag>
        <el-tag
          v-if="item.confidence"
          size="small"
          :type="confidenceTagType(item.confidence)"
          effect="plain"
        >
          置信度：{{ formatConfidence(item.confidence) }}
        </el-tag>
        <el-tag
          v-else
          size="small"
          type="info"
          effect="plain"
        >
          置信度：未评定
        </el-tag>
        <el-tag
          size="small"
          :type="sourceTagType(item.source)"
          effect="plain"
        >
          来源：{{ formatSource(item.source) }}
        </el-tag>
      </div>
    </div>

    <div class="candidate-card__quote-wrap">
      <div class="candidate-card__quote-head">
        <span class="candidate-card__quote-label">原文引文</span>
        <span class="candidate-card__quote-note">原文逐字</span>
      </div>
      <blockquote class="candidate-card__quote">
        {{ displayedQuote }}
      </blockquote>
      <el-button
        v-if="isQuoteLong"
        link
        type="primary"
        size="small"
        @click="expanded = !expanded"
      >
        {{ expanded ? '收起原文' : '展开全文' }}
      </el-button>
    </div>

    <div
      v-if="anchors.length > 0"
      class="candidate-card__anchors"
    >
      <el-tag
        v-for="(anchor, index) in anchors"
        :key="`${anchor.page}-${anchor.charStart}-${index}`"
        size="small"
        type="info"
        effect="plain"
      >
        锚点：第 {{ anchor.page }} 页（字符 {{ anchor.charStart }}–{{ anchor.charEnd }}）
      </el-tag>
    </div>

    <div
      v-if="item.matchReason"
      class="candidate-card__reason"
    >
      <span class="candidate-card__reason-label">AI 说明：</span>
      <span>{{ item.matchReason }}</span>
      <span class="candidate-card__reason-note">AI 生成·仅供参考</span>
    </div>
    <div
      v-else
      class="candidate-card__reason candidate-card__reason--empty"
    >
      无 AI 说明（已按关键词/语义相关度排序）
    </div>

    <div
      v-if="linkedRules.length > 0"
      class="candidate-card__rules"
    >
      <div class="candidate-card__rules-title">
        关联评分规则
      </div>
      <div
        v-for="rule in linkedRules"
        :key="rule.ruleId || rule.ruleCode"
        class="candidate-card__rule"
      >
        <span class="candidate-card__rule-code">{{ rule.ruleCode }}</span>
        <span class="candidate-card__rule-title">{{ rule.title }}</span>
        <el-tag
          size="small"
          :type="ruleLevelTagType(rule.level)"
          effect="plain"
        >
          {{ formatRuleLevel(rule.level) }}
        </el-tag>
        <span class="candidate-card__rule-summary">— {{ rule.summary }}</span>
      </div>
    </div>

    <div class="candidate-card__actions">
      <el-button
        size="small"
        @click="copySummary"
      >
        复制条款要点
      </el-button>
      <el-button
        v-if="!feedbackDone"
        size="small"
        type="primary"
        plain
        @click="handleFeedback"
      >
        反馈
      </el-button>
      <el-tag
        v-else
        size="small"
        type="info"
        effect="plain"
      >
        已反馈·待处理
      </el-tag>
      <el-tooltip
        content="M5 里程碑开放：将条款作为依据带入问题单（F3）"
        placement="top"
      >
        <span class="candidate-card__disabled-wrap">
          <el-button
            size="small"
            disabled
          >
            带入 F3（M5 开放）
          </el-button>
        </span>
      </el-tooltip>
      <el-tooltip
        content="生成该条款的结构化解读（F2）"
        placement="top"
      >
        <span class="candidate-card__disabled-wrap">
          <el-button
            size="small"
            type="primary"
            plain
            @click="handleInterpret"
          >
            解读
          </el-button>
        </span>
      </el-tooltip>
      <span class="candidate-card__score">融合分 {{ formatScore(item.score) }}</span>
    </div>
  </el-card>
</template>

<style scoped>
.candidate-card {
  margin-bottom: 12px;
  border-left: 3px solid var(--sa-original-border);
}

.candidate-card__head {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.candidate-card__title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
}

.candidate-card__clause-no {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 15px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.candidate-card__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.candidate-card__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.candidate-card__quote-wrap {
  margin-top: 10px;
}

.candidate-card__quote-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.candidate-card__quote-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--sa-original-text);
}

.candidate-card__quote-note {
  padding: 0 6px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-original-text);
  background: var(--sa-original-bg);
  border: 1px solid var(--sa-original-border);
  border-radius: 3px;
}

.candidate-card__quote {
  margin: 0;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--sa-original-bg);
  border-left: 3px solid var(--sa-original-border);
  border-radius: 4px;
}

.candidate-card__anchors {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.candidate-card__reason {
  margin-top: 10px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.candidate-card__reason-label {
  color: var(--sa-text-primary);
  font-weight: 600;
}

.candidate-card__reason-note {
  margin-left: 8px;
  padding: 0 6px;
  font-size: 12px;
  color: var(--sa-ai-text);
  background: var(--sa-ai-bg);
  border: 1px solid var(--sa-ai-border);
  border-radius: 3px;
}

.candidate-card__reason--empty {
  font-style: italic;
}

.candidate-card__rules {
  margin-top: 10px;
  padding: 8px 10px;
  border: 1px solid var(--sa-rule-border);
  border-radius: 4px;
  background: var(--sa-rule-bg);
}

.candidate-card__rules-title {
  margin-bottom: 4px;
  font-size: 12px;
  font-weight: 600;
  color: var(--sa-rule-text);
}

.candidate-card__rule {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.candidate-card__rule-code {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-weight: 600;
  color: var(--sa-rule-text);
}

.candidate-card__rule-summary {
  color: var(--sa-text-secondary);
}

.candidate-card__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--sa-border);
}

.candidate-card__disabled-wrap {
  display: inline-flex;
}

.candidate-card__score {
  margin-left: auto;
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
