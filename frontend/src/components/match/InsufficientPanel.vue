<script setup lang="ts">
import { computed } from 'vue';
import type { AiSuggestedAction, SearchResponse } from '@/types/retrieval';
import {
  formatInsufficientReason,
  isSupportedSuggestedAction,
  suggestedActionLabel,
} from '@/utils/retrieval';

/**
 * 无依据（INSUFFICIENT_EVIDENCE）空态面板：
 * 只展示拒答原因、已检索范围与建议动作按钮，不渲染任何候选卡。
 * 按钮行为由父组件按 action.code 决定（通过 action 事件回传）。
 */
const props = defineProps<{ response: SearchResponse }>();

const emit = defineEmits<{ (e: 'action', code: string): void }>();

const scope = computed(
  () =>
    props.response.searchScope ?? {
      documents: 0,
      versions: 0,
      clauses: 0,
      chunks: 0,
      indexedChunks: 0,
    },
);

/** 同一 code 只渲染一次（去重键 = code），保持后端返回顺序 */
const actions = computed<AiSuggestedAction[]>(() => {
  const seen = new Set<string>();
  const list: AiSuggestedAction[] = [];
  for (const action of props.response.ai?.suggestedActions ?? []) {
    if (!action || !action.code || seen.has(action.code)) {
      continue;
    }
    seen.add(action.code);
    list.push(action);
  }
  return list;
});

const reasonText = computed(() => formatInsufficientReason(props.response.insufficientReason));
const reasonCode = computed(() => props.response.insufficientReason ?? '');

function actionType(code: string): 'primary' | '' {
  return code === 'ADD_KEYWORDS' ? 'primary' : '';
}

function unsupportedHint(code: string): string {
  return isSupportedSuggestedAction(code) ? '' : '该建议动作暂不支持，请按页面提示手动调整';
}

function handleAction(code: string): void {
  emit('action', code);
}
</script>

<template>
  <div
    class="insufficient-panel"
    role="status"
  >
    <div class="insufficient-panel__head">
      <div class="insufficient-panel__title">
        未在已发布标准库中找到足够可靠的依据
      </div>
      <el-tag
        size="small"
        type="info"
        effect="plain"
      >
        已拒答 · 不返回“最像的一条”
      </el-tag>
    </div>

    <div class="insufficient-panel__row">
      <span class="insufficient-panel__label">拒答原因：</span>
      <span>{{ reasonText }}</span>
      <span
        v-if="reasonCode"
        class="insufficient-panel__code"
      >（{{ reasonCode }}）</span>
    </div>

    <div class="insufficient-panel__row">
      <span class="insufficient-panel__label">已检索范围：</span>
      <span class="insufficient-panel__scope">
        <span class="insufficient-panel__scope-item">{{ scope.documents }} 部标准</span>
        <span class="insufficient-panel__scope-item">{{ scope.versions }} 个版本</span>
        <span class="insufficient-panel__scope-item">{{ scope.clauses }} 条条款</span>
        <span class="insufficient-panel__scope-item">{{ scope.chunks }} 个片段</span>
        <span class="insufficient-panel__scope-item">其中 {{ scope.indexedChunks }} 个片段已向量化</span>
      </span>
    </div>

    <div class="insufficient-panel__hint">
      未包含你本地未上传的标准，可上传并校对发布后重试。
    </div>

    <div
      v-if="actions.length > 0"
      class="insufficient-panel__actions"
    >
      <span class="insufficient-panel__actions-label">建议下一步：</span>
      <el-tooltip
        v-for="action in actions"
        :key="action.code"
        :content="unsupportedHint(action.code)"
        :disabled="isSupportedSuggestedAction(action.code)"
        placement="top"
      >
        <span class="insufficient-panel__action-wrap">
          <el-button
            :type="actionType(action.code)"
            :plain="actionType(action.code) === ''"
            :disabled="!isSupportedSuggestedAction(action.code)"
            @click="handleAction(action.code)"
          >
            {{ suggestedActionLabel(action.code, action.label) }}
          </el-button>
        </span>
      </el-tooltip>
    </div>
  </div>
</template>

<style scoped>
.insufficient-panel {
  padding: 20px;
  border: 1px dashed var(--sa-border);
  border-radius: 8px;
  background: var(--sa-bg-page);
}

.insufficient-panel__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.insufficient-panel__title {
  font-size: 16px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.insufficient-panel__row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px;
  margin-bottom: 6px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.insufficient-panel__label {
  color: var(--sa-text-secondary);
}

.insufficient-panel__code {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.insufficient-panel__scope {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}

.insufficient-panel__scope-item {
  padding: 0 8px;
  font-size: 12px;
  line-height: 22px;
  color: var(--sa-text-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
}

.insufficient-panel__hint {
  margin-top: 8px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.insufficient-panel__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
}

.insufficient-panel__actions-label {
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.insufficient-panel__action-wrap {
  display: inline-flex;
}
</style>
