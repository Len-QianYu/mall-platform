import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, disposePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElAvatar } from 'element-plus'
import AdminHeader from '@/components/admin/AdminHeader.vue'
import ShopHeader from '@/components/shop/ShopHeader.vue'
import { useUserStore } from '@/stores/user'
import type { ApiResult, User } from '@/types/api'

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
enableAutoUnmount(afterEach)

const savedAvatar = '/avatars/2f3611c1-5461-40fc-8cd5-a4532a971eb0.png'
const account: User = {
  id: 10,
  username: '千羽',
  name: null,
  gender: 'M',
  email: null,
  phone: null,
  province: '广东省',
  city: '广州市',
  receiverAddress: null,
  avatarUrl: savedAvatar,
  role: 'super_admin',
  status: 1,
  registeredAt: '2026-11-18T12:19:46',
  updatedAt: '2026-11-27T12:29:39',
}
const response = (user: User): { data: ApiResult<{ user: User }> } => ({
  data: { status: true, payload: { user } },
})
let pinia: ReturnType<typeof createPinia>

beforeEach(() => {
  localStorage.removeItem('user')
  vi.stubEnv('APP_BASE_URL', 'http://localhost:8080')
  pinia = createPinia()
  get
    .mockReset()
    .mockImplementation(async (url: string) =>
      url === '/user/profile'
        ? response(account)
        : { data: { status: true, payload: { items: [] } } },
    )
  post.mockReset().mockResolvedValue({ data: { status: false, payload: {} } })
})

afterEach(() => {
  disposePinia(pinia)
  localStorage.removeItem('user')
  vi.unstubAllEnvs()
})

describe('current account avatar', () => {
  it.each(['admin', 'shop'] as const)(
    'restores a super admin avatar missing from the login cache in the %s header',
    async (context) => {
      const store = useUserStore(pinia)
      store.login({ token: 'avatar-test-token', user: { ...account, avatarUrl: undefined } })
      const routes = [
        ['/', 'index'],
        ['/admin', 'admin_dashboard'],
        ['/admin/profile', 'admin_profile'],
        ['/products', 'products'],
        ['/seckill', 'seckill'],
        ['/about', 'about'],
        ['/cart', 'cart'],
        ['/login', 'login'],
        ['/notifications', 'notifications'],
      ].map(([path, name]) => ({ path: path!, name, component: { render: () => null } }))
      const router = createRouter({ history: createMemoryHistory(), routes })
      await router.push(context === 'admin' ? '/admin' : '/')
      const wrapper =
        context === 'admin'
          ? mount(AdminHeader, {
              props: { collapsed: false },
              global: { plugins: [pinia, router] },
            })
          : mount(ShopHeader, { global: { plugins: [pinia, router] } })
      await flushPromises()

      expect(get.mock.calls.filter(([url]) => url === '/user/profile')).toHaveLength(1)
      expect(wrapper.getComponent(ElAvatar).props('src')).toBe(
        'http://localhost:8080' + savedAvatar,
      )
      expect(store.user?.user.avatarUrl).toBe(savedAvatar)
      expect(JSON.parse(localStorage.getItem('user')!).user.avatarUrl).toBe(savedAvatar)
      expect(store.role).toBe('super_admin')
    },
  )

  it('shares an in-flight profile request between the header and personal information page', async () => {
    const store = useUserStore(pinia)
    store.login({ token: 'avatar-test-token', user: { ...account, avatarUrl: null } })
    const first = store.refreshProfile()
    const second = store.refreshProfile()
    await Promise.all([first, second])
    expect(get).toHaveBeenCalledExactlyOnceWith('/user/profile')
    expect(store.user?.user.avatarUrl).toBe(savedAvatar)
  })

  it('preserves a newly uploaded avatar when an older profile request finishes', async () => {
    const store = useUserStore(pinia)
    store.login({ token: 'avatar-test-token', user: { ...account, avatarUrl: savedAvatar } })
    let complete!: (value: ReturnType<typeof response>) => void
    get.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          complete = resolve
        }),
    )
    const pending = store.refreshProfile()
    await flushPromises()
    store.updateUser({ avatarUrl: '/avatars/new-upload.png' })
    complete(response(account))
    await pending
    expect(store.user?.user.avatarUrl).toBe('/avatars/new-upload.png')
    expect(JSON.parse(localStorage.getItem('user')!).user.avatarUrl).toBe('/avatars/new-upload.png')
  })

  it('does not copy another account avatar after switching accounts', async () => {
    const store = useUserStore(pinia)
    store.login({ token: 'first-account-token', user: account })
    let complete!: (value: ReturnType<typeof response>) => void
    get.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          complete = resolve
        }),
    )
    const pending = store.refreshProfile()
    await flushPromises()
    store.login({
      token: 'second-account-token',
      user: { ...account, id: 20, avatarUrl: '/avatars/second.png' },
    })
    complete(response(account))
    await pending
    expect(store.user?.token).toBe('second-account-token')
    expect(store.user?.user.avatarUrl).toBe('/avatars/second.png')
  })
})
