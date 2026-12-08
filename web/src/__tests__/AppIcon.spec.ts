import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import AppIcon from '@/components/AppIcon.vue'

describe('AppIcon', () => {
  it('renders decorative SVG icons and preserves layout and color classes', () => {
    const wrapper = mount(AppIcon, {
      props: { name: 'truck' },
      attrs: { class: 'header-icon icon-tone-info' },
    })
    expect(wrapper.get('svg').attributes('viewBox')).toBe('0 0 256 256')
    expect(wrapper.attributes('aria-hidden')).toBe('true')
    expect(wrapper.classes()).toContain('header-icon')
    expect(wrapper.classes()).toContain('icon-tone-info')
  })

  it('updates the SVG when a duotone icon becomes filled', async () => {
    const wrapper = mount(AppIcon, { props: { name: 'heart', weight: 'duotone' } })
    const duotone = wrapper.get('svg').html()
    expect(wrapper.find('svg [opacity]').exists()).toBe(true)
    await wrapper.setProps({ weight: 'fill' })
    expect(wrapper.get('svg').html()).not.toBe(duotone)
    expect(wrapper.find('svg [opacity]').exists()).toBe(false)
    expect(wrapper.attributes('data-weight')).toBe('fill')
  })

  it('uses the question icon for unknown names, including prototype keys', async () => {
    const wrapper = mount(AppIcon, { props: { name: 'constructor' } })
    const fallback = wrapper.get('svg').html()
    await wrapper.setProps({ name: 'question' })
    expect(wrapper.get('svg').html()).toBe(fallback)
  })

  it('keeps the Alipay brand mark as an SVG', () => {
    const wrapper = mount(AppIcon, {
      props: { name: 'alipay' },
      attrs: { class: 'icon-tone-alipay' },
    })
    expect(wrapper.get('svg').attributes('viewBox')).toBe('0 0 16 16')
    expect(wrapper.classes()).toContain('icon-tone-alipay')
  })
})
