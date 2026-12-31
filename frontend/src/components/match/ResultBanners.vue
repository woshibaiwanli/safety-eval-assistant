<script setup lang="ts">
import { computed } from 'vue';
import type { SearchResponse } from '@/types/retrieval';
import { formatDegradeReason, formatWarningCode, warningAlertType } from '@/utils/retrieval';

/**
 * 检索结果顶部的降级 / 告警条：
 * degraded → 黄色降级条；warnings 逐条按 code 着色（注入红、其余黄、未知灰）；
 * aiStatus=NOT_GENERATED → 灰色说明条（候选仍照常展示）。
 */
const props = defineProps<{ response: SearchResponse }>();

const warnings = computed(() => props.response.ai?.warnings ?? []);
const showNotGenerated = computed(() => props.response.ai?.aiStatus === 'NOT_GENERATED');
const degraded = computed(() => props.response.degraded === true);
const degradeTitle = computed(() => `降级提示：${formatDegradeReason(props.response.degradeReason)}`);
</script>

<template>
  <div
    v-if="degraded || warnings.length > 0 || showNotGenerated"
    class="result-banners"
  >
    <el-alert
      v-if="degraded"
      class="result-banners__item"
      type="warning"
      :closable="false"
      show-icon
      :title="degradeTitle"
    />
    <el-alert
      v-for="(warning, index) in warnings"
      :key="`${warning.code}-${index}`"
      class="result-banners__item"
      :type="warningAlertType(warning.code)"
      :closable="false"
      show-icon
      :title="formatWarningCode(warning.code)"
      :description="warning.message"
    />
    <el-alert
      v-if="showNotGenerated"
      class="result-banners__item"
      type="info"
      :closable="false"
      show-icon
      title="AI 说明暂不可用，以下候选仅按关键词/语义相关度排序"
    />
  </div>
</template>

<style scoped>
.result-banners {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
}

.result-banners__item {
  margin: 0;
}
</style>
