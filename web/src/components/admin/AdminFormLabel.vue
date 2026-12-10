<template>
  <span class="admin-form-label"> <AppIcon :name="icon" aria-hidden="true" />{{ label }} </span>
</template>

<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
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
.admin-form-label .app-icon {
  flex-shrink: 0;
  width: 1em;
  text-align: center;
}
</style>
