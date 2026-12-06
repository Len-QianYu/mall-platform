<template>
  <span class="admin-form-label">
    <i :class="['bi', `bi-${icon}`]" aria-hidden="true"></i>{{ label }}
  </span>
</template>

<script setup lang="ts">
defineProps<{
  icon: string
  label: string
}>()
</script>

<style scoped>
.admin-form-label {
  display: inline-flex;
  align-items: center;
  gap: 0.375rem;
}
.admin-form-label .bi {
  flex-shrink: 0;
  width: 1em;
  text-align: center;
}
</style>
