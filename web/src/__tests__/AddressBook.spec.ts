import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElSelect } from 'element-plus'
import type { ShippingAddress } from '@/types/api'
import { useUserStore } from '@/stores/user'
import { setLocale } from '@/i18n'
import AddressBook from '@/components/shop/AddressBook.vue'

const { getAddresses, postAddress, confirmDelete } = vi.hoisted(() => ({
  getAddresses: vi.fn(),
  postAddress: vi.fn(),
  confirmDelete: vi.fn(),
}))
vi.mock('@/utils/request', () => ({ default: { get: getAddresses, post: postAddress } }))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal<typeof import('element-plus')>()),
  ElMessageBox: { confirm: confirmDelete },
}))
enableAutoUnmount(afterEach)
const home: ShippingAddress = {
  id: 1,
  label: '家',
  receiverPhone: '13800138000',
  receiverAddress: '北京市海淀区1号',
  isDefault: true,
}
const office: ShippingAddress = {
  id: 2,
  label: '公司',
  receiverPhone: '13900139000',
  receiverAddress: '北京市朝阳区2号',
  isDefault: false,
}
const response = <T>(payload: T) => ({ data: { status: true, payload } })

const mountBook = async (returnTo = '') => {
  const pinia = createPinia()
  useUserStore(pinia).login({
    token: 'address-test',
    user: { id: 7, username: 'address-user', phone: home.receiverPhone, role: 'user' },
  })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/profile', name: 'profile', component: { template: '<p>profile</p>' } },
      { path: '/checkout', name: 'checkout', component: { template: '<p>checkout</p>' } },
    ],
  })
  await router.push('/profile')
  const wrapper = mount(AddressBook, {
    props: { returnTo },
    global: {
      plugins: [pinia, router],
      stubs: {
        ElDialog: {
          props: ['modelValue'],
          template:
            '<section v-if="modelValue" class="address-dialog"><slot /><slot name="footer" /></section>',
        },
      },
    },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('shipping address book', () => {
  beforeEach(() => {
    localStorage.clear()
    setLocale('zh-CN')
    getAddresses.mockReset()
    postAddress.mockReset()
    confirmDelete.mockReset()
    getAddresses.mockResolvedValue(response({ addresses: [home, office] }))
    postAddress.mockResolvedValue(response({}))
    confirmDelete.mockResolvedValue('confirm')
  })

  it('shows the default address and lets the user select and make another address the default', async () => {
    const { wrapper } = await mountBook()
    expect(wrapper.get('.address-text').text()).toBe(home.receiverAddress)
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', office.id)
    await flushPromises()
    expect(wrapper.get('.address-text').text()).toBe(office.receiverAddress)
    getAddresses.mockResolvedValue(
      response({
        addresses: [
          { ...office, isDefault: true },
          { ...home, isDefault: false },
        ],
      }),
    )
    await wrapper.get('.default-address').trigger('click')
    await flushPromises()
    expect(postAddress).toHaveBeenCalledWith('/user/addresses/2/default')
    expect(wrapper.find('.default-address').exists()).toBe(false)
    expect(wrapper.get('.address-text').text()).toBe(office.receiverAddress)
  })

  it('validates a new address and returns to checkout with the saved address selected', async () => {
    const { wrapper, router } = await mountBook('/checkout?productId=11&quantity=2')
    await wrapper.get('.add-address').trigger('click')
    await flushPromises()
    const inputs = wrapper.get('.address-dialog').findAll('input.el-input__inner')
    await inputs[1]!.setValue(' 公司新址 ')
    await inputs[2]!.setValue('12345')
    await wrapper.get('.address-dialog textarea').setValue(' 北京市东城区3号 ')
    await wrapper.get('.save-address').trigger('click')
    await flushPromises()
    expect(postAddress).not.toHaveBeenCalled()
    await inputs[2]!.setValue('13900139000')
    const saved: ShippingAddress = {
      id: 3,
      label: '公司新址',
      receiverPhone: '13900139000',
      receiverAddress: '北京市东城区3号',
      isDefault: false,
    }
    postAddress.mockResolvedValue(response({ address: saved }))
    await wrapper.get('.save-address').trigger('click')
    await flushPromises()
    expect(postAddress).toHaveBeenCalledWith('/user/addresses/create', {
      label: saved.label,
      receiverPhone: saved.receiverPhone,
      receiverAddress: saved.receiverAddress,
      isDefault: false,
    })
    expect(router.currentRoute.value.name).toBe('checkout')
    expect(router.currentRoute.value.query).toEqual({
      productId: '11',
      quantity: '2',
      addressId: '3',
    })
  })

  it('keeps the editor open and stays on the profile page when saving fails', async () => {
    const { wrapper, router } = await mountBook('/checkout?productId=11')
    await wrapper.get('.edit-address').trigger('click')
    await flushPromises()
    postAddress.mockResolvedValue({ data: { status: false, payload: { message: '保存失败' } } })
    await wrapper.get('.save-address').trigger('click')
    await flushPromises()
    expect(postAddress).toHaveBeenCalledWith(
      '/user/addresses/1/update',
      expect.objectContaining({ isDefault: true }),
    )
    expect(wrapper.find('.address-dialog').exists()).toBe(true)
    expect(router.currentRoute.value.name).toBe('profile')
  })

  it('cancels deletion without a request and reloads the remaining default after confirmed deletion', async () => {
    const { wrapper } = await mountBook()
    confirmDelete.mockRejectedValueOnce('cancel')
    await wrapper.get('.delete-address').trigger('click')
    await flushPromises()
    expect(postAddress).not.toHaveBeenCalled()
    getAddresses.mockResolvedValue(response({ addresses: [{ ...office, isDefault: true }] }))
    await wrapper.get('.delete-address').trigger('click')
    await flushPromises()
    expect(postAddress).toHaveBeenCalledWith('/user/addresses/1/delete')
    expect(wrapper.get('.address-text').text()).toBe(office.receiverAddress)
  })

  it('shows a failed-load retry and prevents creating against an unknown address book', async () => {
    getAddresses.mockRejectedValueOnce(new Error('offline'))
    const { wrapper } = await mountBook()
    expect(wrapper.get('.add-address').attributes('disabled')).toBeDefined()
    expect(wrapper.find('.address-details').exists()).toBe(false)
    await wrapper.get('.address-load-error button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.address-text').text()).toBe(home.receiverAddress)
    expect(wrapper.get('.add-address').attributes('disabled')).toBeUndefined()
  })
})
