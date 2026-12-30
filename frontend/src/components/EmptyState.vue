<script setup lang="ts">
withDefaults(defineProps<{ title: string; description?: string }>(), { description: '' });
</script>

<template>
  <div class="empty-state">
    <div class="empty-state__title">
      {{ title }}
    </div>
    <p
      v-if="description"
      class="empty-state__description"
    >
      {{ description }}
    </p>
    <div class="empty-state__actions">
      <slot name="actions" />
    </div>
    <slot />
  </div>
</template>

<style scoped>
.empty-state {
  padding: 32px 16px;
  text-align: center;
  color: var(--sa-text-secondary);
}

.empty-state__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.empty-state__description {
  margin: 8px auto 0;
  max-width: 520px;
  font-size: 13px;
  line-height: 20px;
}

.empty-state__actions {
  display: flex;
  justify-content: center;
  gap: 8px;
  margin-top: 16px;
}
</style>
