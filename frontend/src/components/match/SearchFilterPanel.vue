<script setup lang="ts">
import { computed, ref } from 'vue';
import type { SearchFilters } from '@/types/retrieval';
import { TOP_K_OPTIONS } from '@/utils/retrieval';

/**
 * 检索筛选面板（MatchView 与 RetrievalTestView 共用）。
 * 只负责输入与提示，不做检索；filters 由父组件持有并随请求下发。
 */
const props = withDefaults(
  defineProps<{
    filters: SearchFilters;
    topK: number;
    /** 是否显示“展开/收起”开关（F1 默认折叠为高级筛选） */
    collapsible?: boolean;
    defaultExpanded?: boolean;
    showTopK?: boolean;
  }>(),
  { collapsible: false, defaultExpanded: true, showTopK: true },
);

const emit = defineEmits<{
  (e: 'update:filters', value: SearchFilters): void;
  (e: 'update:topK', value: number): void;
}>();

const INDUSTRY_OPTIONS: { value: string; label: string }[] = [
  { value: 'WIND_POWER', label: '陆上风电（WIND_POWER）' },
];

const expanded = ref(props.defaultExpanded);
const bodyVisible = computed(() => !props.collapsible || expanded.value);

function patch(partial: Partial<SearchFilters>): void {
  emit('update:filters', { ...props.filters, ...partial });
}

function handleIndustryChange(value: unknown): void {
  const text = typeof value === 'string' ? value.trim() : '';
  patch({ industry: text || undefined });
}

function handleDomainChange(value: string): void {
  const text = (value ?? '').trim();
  patch({ domain: text || undefined });
}

function handleMandatoryChange(value: unknown): void {
  patch({ mandatoryOnly: value === true });
}

function handleHistoryChange(value: unknown): void {
  patch({ includeHistory: value === true });
}

function handleCustomChange(value: unknown): void {
  patch({ includeCustomUnverified: value === true });
}

const topKValue = computed({
  get: () => props.topK,
  set: (value: number) => emit('update:topK', value),
});

function toggleExpanded(): void {
  expanded.value = !expanded.value;
}
</script>

<template>
  <div class="filter-panel">
    <div
      v-if="collapsible"
      class="filter-panel__toggle"
    >
      <el-button
        link
        type="primary"
        @click="toggleExpanded"
      >
        {{ expanded ? '收起高级筛选' : '展开高级筛选' }}
      </el-button>
      <span class="filter-panel__toggle-hint">行业 / 领域 / 强制属性 / 历史版本 / 自定义标准 / 返回条数</span>
    </div>

    <div
      v-show="bodyVisible"
      class="filter-panel__body"
    >
      <div class="filter-panel__row">
        <div class="filter-panel__field">
          <span class="filter-panel__label">行业</span>
          <el-select
            :model-value="filters.industry ?? ''"
            class="filter-panel__control filter-panel__control--industry"
            placeholder="全部行业（留空）"
            filterable
            allow-create
            default-first-option
            clearable
            @update:model-value="handleIndustryChange"
          >
            <el-option
              v-for="item in INDUSTRY_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </div>
        <div class="filter-panel__field filter-panel__field--grow">
          <span class="filter-panel__label">专业领域</span>
          <el-input
            :model-value="filters.domain ?? ''"
            class="filter-panel__control"
            maxlength="64"
            clearable
            placeholder="如：消防与应急（留空不限）"
            @update:model-value="handleDomainChange"
          />
        </div>
        <div
          v-if="showTopK"
          class="filter-panel__field"
        >
          <span class="filter-panel__label">返回条数（topK）</span>
          <el-radio-group
            v-model="topKValue"
            size="small"
          >
            <el-radio-button
              v-for="option in TOP_K_OPTIONS"
              :key="option"
              :value="option"
            >
              {{ option }}
            </el-radio-button>
          </el-radio-group>
        </div>
      </div>

      <div class="filter-panel__checks">
        <div class="filter-panel__check">
          <el-checkbox
            :model-value="filters.mandatoryOnly === true"
            @change="handleMandatoryChange"
          >
            仅强制条款
          </el-checkbox>
        </div>
        <div class="filter-panel__check">
          <el-checkbox
            :model-value="filters.includeHistory === true"
            @change="handleHistoryChange"
          >
            包含已废止 / 被替代的历史版本
          </el-checkbox>
          <div class="filter-panel__hint">
            默认只检索现行有效版本；勾选后历史版本也会参与召回，仅供参考，不作为合规依据。
          </div>
          <el-alert
            v-if="filters.includeHistory === true"
            class="filter-panel__alert"
            type="warning"
            :closable="false"
            show-icon
            title="历史版本仅供参考：已废止 / 被替代的条款不建议作为评估依据"
          />
        </div>
        <div class="filter-panel__check">
          <el-checkbox
            :model-value="filters.includeCustomUnverified !== false"
            @change="handleCustomChange"
          >
            包含未官方核验的自定义标准
          </el-checkbox>
          <div class="filter-panel__hint">
            演示标准为合成自定义标准，取消勾选将不会命中它；命中时结果会带“自定义标准未官方核验”告警。
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.filter-panel {
  width: 100%;
}

.filter-panel__toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.filter-panel__toggle-hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.filter-panel__body {
  padding: 12px;
  border: 1px solid var(--sa-border);
  border-radius: 6px;
  background: var(--sa-bg-page);
}

.filter-panel__row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 16px;
}

.filter-panel__field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.filter-panel__field--grow {
  flex: 1;
  min-width: 220px;
}

.filter-panel__label {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.filter-panel__control {
  width: 100%;
}

.filter-panel__control--industry {
  width: 220px;
}

.filter-panel__checks {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
}

.filter-panel__check {
  display: block;
}

.filter-panel__hint {
  margin-left: 24px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.filter-panel__alert {
  margin: 6px 0 0 24px;
  max-width: 640px;
}
</style>
