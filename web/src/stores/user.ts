import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { ApiResult, User } from '@/types/api'

// 用户角色
export type UserRole = 'user' | 'admin' | 'super_admin'

export type LoginRole = Exclude<UserRole, 'super_admin'>

// 后端 /login 返回的用户信息（密码为 WRITE_ONLY，不会下发；未填写的资料为 null）
export interface UserInfo {
  id?: number
  username: string
  name?: string | null
  gender?: 'F' | 'M' | null
  role: UserRole
  email?: string | null
  emailVerified?: boolean
  phone?: string | null
  province?: string | null
  city?: string | null
  receiverAddress?: string | null
  avatarUrl?: string | null
  status?: number
  registeredAt?: string
}

// 登录后写入 store 的结构：用户信息 + JWT
export interface LoginResult {
  token: string
  user: UserInfo
}

const STORAGE_KEY = 'user'

// 登录状态持久化和鉴权
export const useUserStore = defineStore('user', () => {
  const user = ref<LoginResult | null>(null) // 存储用户信息
  let profileRevision = 0
  let profileRequest:
    { id: symbol; token: string; promise: Promise<ApiResult<{ user: User }>> } | undefined

  const name = computed(() => user.value?.user?.username || '')

  // 获取用户角色，默认为用户
  const role = computed<UserRole>(() => user.value?.user?.role || 'user')

  // 判断是否为用户
  const isUser = computed(() => role.value === 'user')

  // 管理员与 super管理员都可进入管理端
  const isAdmin = computed(() => role.value === 'admin' || role.value === 'super_admin')

  // JWT token 的登录状态检查
  const logged = computed(() => {
    if (user.value === null) return false
    return user.value.token !== null && user.value.token !== undefined
  })

  // 刷新页面后从本地存储恢复登录状态
  const granted = (): boolean => {
    return logged.value
  }

  const login = (data: LoginResult): void => {
    profileRevision += 1
    user.value = data // 设置用户信息
    cache(STORAGE_KEY, data)
  }

  const logout = (): void => {
    profileRevision += 1
    user.value = null // 清除用户信息
    clear(STORAGE_KEY)
  }

  // 更新当前用户信息
  const updateUser = (userData: Partial<UserInfo>): void => {
    if (user.value && user.value.user) {
      profileRevision += 1
      user.value = {
        ...user.value,
        user: { ...user.value.user, ...userData },
      }
      cache(STORAGE_KEY, user.value)
    }
  }

  // 旧登录缓存可能没有头像。顶栏与资料页共享请求，以服务端保存的头像为准。
  const refreshProfile = (): Promise<ApiResult<{ user: User }>> => {
    const token = user.value?.token
    if (!token) return Promise.reject(new Error('登录已失效'))
    if (profileRequest?.token === token) return profileRequest.promise
    const revision = profileRevision
    const id = Symbol('profile-request')
    const pending = (async () => {
      try {
        // request 的鉴权拦截器依赖此 store，延迟导入以避免循环初始化。
        const { default: request } = await import('@/utils/request')
        const { data } = await request.get<ApiResult<{ user: User }>>('/user/profile')
        // 请求期间更换账号、上传头像或保存资料时，旧响应不能覆盖新状态。
        if (data.status && user.value?.token === token && profileRevision === revision) {
          updateUser({ avatarUrl: data.payload.user.avatarUrl })
        }
        return data
      } finally {
        if (profileRequest?.id === id) profileRequest = undefined
      }
    })()
    profileRequest = { id, token, promise: pending }
    return pending
  }

  const load = <T>(key: string): T | null => {
    const raw = window.localStorage.getItem(key)
    return raw ? (JSON.parse(raw) as T) : null
  }

  // 本地存储管理
  const cache = (key: string, value: unknown): void => {
    window.localStorage.setItem(key, JSON.stringify(value))
  }

  const clear = (key: string): void => {
    window.localStorage.removeItem(key)
  }

  // 初始化：从本地存储恢复用户信息
  const storedUser = window.localStorage.getItem(STORAGE_KEY)
  if (storedUser) {
    try {
      // JWT token 由 Spring Security 在每次请求时校验，这里无需检查过期时间
      user.value = JSON.parse(storedUser) as LoginResult
    } catch (error) {
      // 解析存储的用户数据失败，清除用户信息
      console.error('Failed to parse stored user data:', error)
      clear(STORAGE_KEY)
    }
  }

  return {
    user,
    name,
    role,
    logged,
    isUser,
    isAdmin,
    login,
    logout,
    updateUser,
    refreshProfile,
    load,
    cache,
    clear,
    granted,
  }
})
