<script setup lang="ts">
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{ modelValue: string[]; placeholder?: string; addText?: string; max?: number }>(),
  { placeholder: '', addText: '添加一项', max: 50 },
);

const emit = defineEmits<{ (e: 'update:modelValue', value: string[]): void }>();

const items = computed(() => props.modelValue ?? []);
const canAdd = computed(() => items.value.length < props.max);

function update(index: number, value: unknown): void {
  const next = [...items.value];
  next[index] = String(value ?? '');
  emit('update:modelValue', next);
}

function add(): void {
  if (!canAdd.value) {
    return;
  }
  emit('update:modelValue', [...items.value, '']);
}

function remove(index: number): void {
  emit(
    'update:modelValue',
    items.value.filter((_, i) => i !== index),
  );
}
</script>

<template>
  <div class="string-list">
    <div
      v-for="(item, index) in items"
      :key="index"
      class="string-list__row"
    >
      <el-input
        :model-value="item"
        :placeholder="placeholder"
        maxlength="256"
        @update:model-value="update(index, $event)"
      />
      <el-button
        text
        type="danger"
        @click="remove(index)"
      >
        删除
      </el-button>
    </div>
    <div
      v-if="items.length === 0"
      class="string-list__hint"
    >
      暂无内容，可点击下方按钮添加
    </div>
    <el-button
      text
      type="primary"
      :disabled="!canAdd"
      @click="add"
    >
      + {{ addText }}
    </el-button>
  </div>
</template>

<style scoped>
.string-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.string-list__row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.string-list__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
