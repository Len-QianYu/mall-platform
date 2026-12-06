import { afterEach, describe, expect, it } from 'vitest'
import { init, setPlatformAPI, use } from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import { AriaComponent, GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { SVGRenderer } from 'echarts/renderers'
import { buildTrendChart } from '@/utils/dashboardCharts'
import { setLocale } from '@/i18n'

use([
  BarChart,
  LineChart,
  AriaComponent,
  GridComponent,
  LegendComponent,
  TooltipComponent,
  SVGRenderer,
])
setPlatformAPI({ measureText: (text) => ({ width: text.length * 7 }) })

afterEach(() => setLocale('zh-CN'))

const axisTicks = (svg: Document, anchor: 'start' | 'end') =>
  [...svg.querySelectorAll(`text[text-anchor="${anchor}"]`)]
    .filter((label) => /^\d[\d,.]*$/.test(label.textContent ?? ''))
    .map((label) => ({
      value: Number(label.textContent!.replace(/,/g, '')),
      y: Number(label.getAttribute('transform')!.match(/translate\([^ ]+ ([^)]+)\)/)![1]),
    }))

describe('rendered sales and order trend axes', () => {
  it.each([
    { orderCount: 1, salesAmount: 57, width: 900, dark: false, locale: 'zh-CN' as const },
    { orderCount: 2, salesAmount: 0.1, width: 900, dark: false, locale: 'zh-CN' as const },
    { orderCount: 4, salesAmount: 0.57, width: 480, dark: true, locale: 'en' as const },
    { orderCount: 4, salesAmount: 57, width: 900, dark: false, locale: 'zh-CN' as const },
    { orderCount: 20, salesAmount: 57, width: 480, dark: true, locale: 'en' as const },
    { orderCount: 4, salesAmount: 1500, width: 480, dark: true, locale: 'zh-CN' as const },
    { orderCount: 0, salesAmount: 0, width: 900, dark: false, locale: 'en' as const },
  ])('aligns integer order ticks with sales grid lines for %j', (scenario) => {
    setLocale(scenario.locale)
    const chart = init(null, undefined, {
      renderer: 'svg',
      ssr: true,
      width: scenario.width,
      height: scenario.width <= 600 ? 360 : 440,
    })
    try {
      chart.setOption({
        ...buildTrendChart(
          [
            {
              date: '2026-12-01',
              orderCount: scenario.orderCount,
              salesAmount: scenario.salesAmount,
            },
          ],
          scenario.dark,
        ),
        animation: false,
      })
      const svg = new DOMParser().parseFromString(chart.renderToSVGString(), 'image/svg+xml')
      const salesTicks = axisTicks(svg, 'end')
      const orderTicks = axisTicks(svg, 'start')

      expect(orderTicks.length).toBeGreaterThan(1)
      expect(orderTicks.every((tick) => Number.isInteger(tick.value))).toBe(true)
      expect(salesTicks).toHaveLength(orderTicks.length)
      for (const [index, tick] of orderTicks.entries()) {
        expect(tick.y).toBeCloseTo(salesTicks[index]!.y, 2)
        expect(chart.convertToPixel({ yAxisIndex: 1 }, tick.value)).toBeCloseTo(tick.y, 2)
      }
      if (scenario.salesAmount > 0) {
        const baseline = salesTicks[0]!.y
        const top = salesTicks[salesTicks.length - 1]!.y
        const salesY = chart.convertToPixel({ seriesIndex: 0 }, [0, scenario.salesAmount])[1]!
        const fraction = (baseline - salesY) / (baseline - top)
        expect(fraction).toBeGreaterThanOrEqual(0.6)
        expect(fraction).toBeLessThan(0.85)
      }
      if (scenario.orderCount > 0) {
        const lower = [...orderTicks].reverse().find((tick) => tick.value <= scenario.orderCount)!
        const upper = orderTicks.find((tick) => tick.value >= scenario.orderCount)!
        const fraction =
          upper.value === lower.value
            ? 0
            : (scenario.orderCount - lower.value) / (upper.value - lower.value)
        const expectedY = lower.y + (upper.y - lower.y) * fraction
        expect(chart.convertToPixel({ seriesIndex: 1 }, [0, scenario.orderCount])[1]).toBeCloseTo(
          expectedY,
          2,
        )
      }
    } finally {
      chart.dispose()
    }
  })
})
