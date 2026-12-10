import { ref, watch } from 'vue'
import { defineStore } from 'pinia'
import { useUserStore } from '@/stores/user'

export const useAdminOrderPreviewStore = defineStore('adminOrderPreview', () => {
  const user = useUserStore()
  const orderId = ref<number | null>(null)
  const visible = ref(false)
  const close = () => {
    visible.value = false
    orderId.value = null
  }
  const open = (id: number): boolean => {
    if (!user.logged || !user.isAdmin || !Number.isSafeInteger(id) || id <= 0) return false
    orderId.value = id
    visible.value = true
    return true
  }
  watch([() => user.user?.token, () => user.role], close)
  return { orderId, visible, open, close }
})
