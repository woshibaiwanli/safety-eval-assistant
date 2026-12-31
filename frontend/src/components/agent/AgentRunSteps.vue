<script setup lang="ts">
import { computed } from 'vue';
import type { AgentStepDto } from '@/types/agent';
import {
  formatStepAction,
  formatToolArguments,
  formatToolDisplayName,
  formatToolResult,
  stepActionTagType,
} from '@/utils/agent';

/**
 * ReAct 执行步骤面板：展示一个 run 的步骤列表。
 * 每步：#seq + 动作徽标 + 思考；TOOL_CALL 显示工具中文名/参数 JSON/观察结果 JSON/成功或失败/耗时；
 * FINAL 显示答复摘要；ERROR 红色显示错误信息。
 * 纯展示组件：数据加载与轮询由父组件负责。
 */
const props = withDefaults(
  defineProps<{
    steps: AgentStepDto[] | null | undefined;
    loading?: boolean;
    error?: string;
  }>(),
  { loading: false, error: '' },
);

const emit = defineEmits<{
  (e: 'retry'): void;
}>();

const sortedSteps = computed<AgentStepDto[]>(() => {
  const list = props.steps ?? [];
  return [...list].sort((a, b) => a.seq - b.seq);
});

function isToolSuccess(step: AgentStepDto): boolean {
  return step.toolSuccess === true;
}
</script>

<template>
  <div class="run-steps">
    <div
      v-if="loading"
      class="run-steps__hint"
    >
      正在加载执行步骤…
    </div>
    <div
      v-else-if="error"
      class="run-steps__error"
      role="alert"
    >
      <span>{{ error }}</span>
      <el-button
        size="small"
        text
        type="primary"
        @click="emit('retry')"
      >
        重试加载
      </el-button>
    </div>
    <div
      v-else-if="sortedSteps.length === 0"
      class="run-steps__hint"
    >
      暂无执行步骤
    </div>
    <ol
      v-else
      class="run-steps__list"
    >
      <li
        v-for="step in sortedSteps"
        :key="step.seq"
        class="step"
        :class="{ 'step--error': step.action === 'ERROR' }"
      >
        <div class="step__head">
          <span class="step__seq">#{{ step.seq }}</span>
          <el-tag
            size="small"
            :type="stepActionTagType(step.action)"
            effect="plain"
          >
            {{ formatStepAction(step.action) }}
          </el-tag>
          <template v-if="step.action === 'TOOL_CALL'">
            <span class="step__tool">{{ formatToolDisplayName(step.toolName) }}</span>
            <el-tag
              v-if="step.toolSuccess !== null && step.toolSuccess !== undefined"
              size="small"
              :type="isToolSuccess(step) ? 'success' : 'danger'"
            >
              {{ isToolSuccess(step) ? '工具成功' : '工具失败' }}
            </el-tag>
            <span class="step__duration">{{ step.durationMs }} ms</span>
          </template>
        </div>

        <div
          v-if="step.thought"
          class="step__thought"
        >
          <span class="step__field-label">思考：</span>{{ step.thought }}
        </div>

        <template v-if="step.action === 'TOOL_CALL'">
          <div class="step__field">
            <div class="step__field-label">
              参数
            </div>
            <pre class="step__pre">{{ formatToolArguments(step.toolArguments) }}</pre>
          </div>
          <div class="step__field">
            <div class="step__field-label">
              观察结果
            </div>
            <pre class="step__pre step__pre--result">{{ formatToolResult(step.toolResult) }}</pre>
          </div>
          <div
            v-if="step.observationSummary"
            class="step__summary"
          >
            摘要：{{ step.observationSummary }}
          </div>
        </template>

        <template v-else-if="step.action === 'FINAL'">
          <div
            v-if="step.observationSummary"
            class="step__field"
          >
            <div class="step__field-label">
              答复摘要
            </div>
            <div class="step__answer-summary">
              {{ step.observationSummary }}
            </div>
          </div>
        </template>

        <template v-else-if="step.action === 'ERROR'">
          <div class="step__error-text">
            {{ step.errorMessage || '执行出错' }}
          </div>
        </template>
      </li>
    </ol>
  </div>
</template>

<style scoped>
.run-steps__hint {
  padding: 8px 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.run-steps__error {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 0;
  font-size: 13px;
  color: var(--sa-danger);
}

.run-steps__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.step {
  padding: 10px 12px;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 6px;
}

.step--error {
  border-color: var(--sa-danger-border);
  background: var(--sa-danger-bg);
}

.step__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.step__seq {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.step__tool {
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.step__duration {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.step__thought {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
  word-break: break-word;
}

.step__summary {
  margin-top: 6px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
  word-break: break-word;
}

.step__field {
  margin-top: 8px;
}

.step__field-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.step__pre {
  margin: 4px 0 0;
  padding: 8px 10px;
  max-height: 200px;
  overflow: auto;
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-primary);
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
  white-space: pre-wrap;
  word-break: break-word;
}

.step__pre--result {
  max-height: 260px;
}

.step__answer-summary {
  margin-top: 4px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
  word-break: break-word;
}

.step__error-text {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-danger);
  word-break: break-word;
}
</style>
