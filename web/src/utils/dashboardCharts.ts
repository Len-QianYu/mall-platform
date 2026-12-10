import type { EChartsOption, LineSeriesOption } from 'echarts'
import type { CategorySales, DashboardTrendPoint, OrderStatus, OrderStatusCount } from '@/types/api'
import { ORDER_STATUS, formatMoney } from '@/utils/format'
import { formatNumber, t, useLocale } from '@/i18n'
import { PLUSH_CATEGORIES } from '@/constants/productCategories'

// ECharts 需要实际色值，读取后台主题变量，让图表与卡片、按钮和状态标签保持一致。
const palette = (dark: boolean) => {
  const root = typeof document === 'undefined' ? undefined : document.documentElement
  const style =
    root && root.classList.contains('dark') === dark ? getComputedStyle(root) : undefined
  const token = (name: string, fallback: string) =>
    style?.getPropertyValue(`--el-${name}`).trim() || fallback

  return {
    text: token('text-color-regular', dark ? '#cfd3dc' : '#606266'),
    heading: token('text-color-primary', dark ? '#e5eaf3' : '#303133'),
    muted: token('text-color-secondary', dark ? '#a3a6ad' : '#909399'),
    border: token('border-color-lighter', dark ? '#363637' : '#ebeef5'),
    background: token('bg-color-overlay', dark ? '#1d1e1f' : '#ffffff'),
    primary: token('color-primary', '#0da5aa'),
    success: token('color-success', '#67c23a'),
    warning: token('color-warning', '#e6a23c'),
    danger: token('color-danger', '#f56c6c'),
    info: token('color-info', '#909399'),
    infoSoft: token('color-info-light-3', dark ? '#6b6d71' : '#b1b3b8'),
  }
}

const compactNumber = (value: number) => {
  if (useLocale().locale.value === 'en')
    return formatNumber(value, { notation: 'compact', maximumFractionDigits: 1 })
  return Math.abs(value) >= 10000 ? `${(value / 10000).toFixed(1)}万` : formatNumber(value)
}

// 给峰值留出余量，再按易读的刻度向上取整；低数据量保留基础量程。
const paddedAxisMax = (peak: number, minimum: number): number => {
  const target = Math.max(minimum, (Number.isFinite(peak) ? Math.max(0, peak) : 0) * 1.4)
  const magnitude = 10 ** Math.floor(Math.log10(target / 5))
  const normalizedStep = target / 5 / magnitude
  const step =
    (normalizedStep <= 1 ? 1 : normalizedStep <= 2 ? 2 : normalizedStep <= 5 ? 5 : 10) * magnitude
  // 固定为五个完整间隔，避免双 Y 轴各自生成不同数量的网格分格。
  return step * 5
}

// 趋势图按当前峰值留出约 20% 余量；金额精确到分，订单刻度保持整数。
const trendAxisMax = (peak: number, wholeNumbers: boolean): number => {
  if (!Number.isFinite(peak) || peak <= 0) return wholeNumbers ? 5 : 1

  const targetStep = (peak * 1.2) / 5
  const magnitude = 10 ** Math.floor(Math.log10(targetStep))
  const normalizedStep = targetStep / magnitude
  const factor = [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10].find((value) => value >= normalizedStep) ?? 10
  const unit = wholeNumbers ? 1 : 0.01
  const step = Math.max(unit, Math.ceil((factor * magnitude) / unit - 1e-8) * unit)
  return Number((step * 5).toFixed(2))
}

export function buildTrendChart(points: DashboardTrendPoint[], dark: boolean): EChartsOption {
  const colors = palette(dark)
  return {
    animationDuration: 350,
    textStyle: { color: colors.text, fontFamily: 'system-ui, sans-serif' },
    aria: { enabled: true, label: { description: t('按天展示销售额和成交订单数的趋势图') } },
    tooltip: {
      trigger: 'axis',
      confine: true,
      backgroundColor: colors.background,
      borderColor: colors.border,
      textStyle: { color: colors.text },
      axisPointer: { type: 'line', lineStyle: { color: colors.info, type: 'dashed' } },
    },
    legend: {
      top: 0,
      right: 0,
      data: [t('销售额'), t('成交订单数')],
      textStyle: { color: colors.text },
      itemWidth: 16,
      itemHeight: 8,
    },
    grid: { top: 58, left: 4, right: 4, bottom: 8, containLabel: true },
    xAxis: {
      type: 'category',
      data: points.map((point) => point.date),
      axisLine: { lineStyle: { color: colors.border } },
      axisTick: { show: false },
      axisLabel: {
        color: colors.muted,
        hideOverlap: true,
        formatter: (value: string) => value.slice(5).replace('-', '/'),
      },
    },
    yAxis: [
      {
        type: 'value',
        name: t('销售额（元）'),
        position: 'left',
        min: 0,
        max: (extent) => trendAxisMax(extent.max, false),
        splitNumber: 5,
        alignTicks: true,
        // 标题朝绘图区对齐，避免居中时首尾文字超出 SVG 边界。
        nameTextStyle: { color: colors.primary, align: 'left' },
        axisLabel: { color: colors.primary, formatter: compactNumber },
        splitLine: { lineStyle: { color: colors.border, type: 'dashed' } },
      },
      {
        type: 'value',
        name: t('成交订单（笔）'),
        position: 'right',
        min: 0,
        max: (extent) => trendAxisMax(extent.max, true),
        splitNumber: 5,
        minInterval: 1,
        nameTextStyle: { color: colors.warning, align: 'right' },
        axisLabel: { color: colors.warning, formatter: compactNumber },
        splitLine: { show: false },
      },
    ],
    series: [
      {
        name: t('销售额'),
        type: 'line',
        yAxisIndex: 0,
        data: points.map((point) => point.salesAmount),
        // 使用直线连接，避免平滑曲线在零销售额附近产生负值的视觉误差。
        smooth: false,
        showSymbol: points.length <= 7,
        symbolSize: 7,
        itemStyle: { color: colors.primary },
        lineStyle: { width: 3, color: colors.primary },
        areaStyle: {
          opacity: dark ? 0.24 : 0.18,
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: [
              { offset: 0, color: colors.primary },
              { offset: 1, color: colors.background },
            ],
          },
        },
        tooltip: { valueFormatter: (value) => formatMoney(Number(value)) },
        z: 2,
      },
      {
        name: t('成交订单数'),
        type: 'bar',
        yAxisIndex: 1,
        data: points.map((point) => point.orderCount),
        barWidth: '72%',
        barMaxWidth: 48,
        itemStyle: { color: colors.warning, opacity: 0.75, borderRadius: [4, 4, 0, 0] },
        label: {
          show: true,
          position: 'top',
          color: colors.warning,
          fontSize: 13,
          fontWeight: 600,
          formatter: ({ value }) => (Number(value) > 0 ? formatNumber(Number(value)) : ''),
        },
        labelLayout: { hideOverlap: true },
        tooltip: {
          valueFormatter: (value) => t('{count} 笔', { count: formatNumber(Number(value)) }),
        },
      },
    ],
  }
}

export function getCategorySalesColors(categories: CategorySales[], dark: boolean) {
  const seriesColors = dark
    ? [
        '#32c5c9',
        '#f6b65c',
        '#8dcc58',
        '#ac92f4',
        '#70a5ff',
        '#ef83c3',
        '#d19a66',
        '#63c9ea',
        '#f88888',
        '#bdcf62',
      ]
    : [
        '#0da5aa',
        '#ea8b2d',
        '#5ca52f',
        '#8b5cf6',
        '#3b82f6',
        '#db2777',
        '#a66b31',
        '#0891b2',
        '#dc4b4b',
        '#8c9f28',
      ]
  // 四个玩偶分类使用图片主题色，其余分类按名称分配；排名与时间范围不会改变分类配色。
  return new Map(
    [...categories]
      .sort((left, right) => (left.category ?? '').localeCompare(right.category ?? '', 'zh-CN'))
      .map((item, index) => {
        const categoryName = item.category?.replace(/\s+/g, '').toLowerCase()
        const plushCategory = PLUSH_CATEGORIES.find(
          (category) => category.name === categoryName || category.key === categoryName,
        )
        const color =
          plushCategory?.chartColors[dark ? 'dark' : 'light'] ??
          seriesColors[index] ??
          `hsl(${((index - seriesColors.length) * 137.508 + 24) % 360}, 65%, ${dark ? 68 : 43}%)`
        return [item.category, color] as const
      }),
  )
}

export function buildCategorySalesChart(categories: CategorySales[], dark: boolean): EChartsOption {
  const colors = palette(dark)
  const colorsByCategory = getCategorySalesColors(categories, dark)
  const dates = categories[0]?.trend.map((point) => point.date) ?? []

  return {
    animationDuration: 350,
    textStyle: { color: colors.text, fontFamily: 'system-ui, sans-serif' },
    aria: { enabled: true, label: { description: t('各分类每日销量') } },
    tooltip: {
      trigger: 'axis',
      confine: true,
      backgroundColor: colors.background,
      borderColor: colors.border,
      textStyle: { color: colors.text },
      axisPointer: { type: 'line', lineStyle: { color: colors.info, type: 'dashed' } },
    },
    legend: {
      type: 'scroll',
      top: 0,
      left: 0,
      right: 0,
      textStyle: { color: colors.text },
      pageTextStyle: { color: colors.text },
      pageIconColor: colors.primary,
      pageIconInactiveColor: colors.border,
      itemWidth: 16,
      itemHeight: 8,
    },
    grid: { top: 58, left: 4, right: 4, bottom: 8, containLabel: true },
    xAxis: {
      type: 'category',
      boundaryGap: false,
      data: dates,
      axisLine: { lineStyle: { color: colors.border } },
      axisTick: { show: false },
      axisLabel: {
        color: colors.muted,
        hideOverlap: true,
        formatter: (value: string) => value.slice(5).replace('-', '/'),
      },
    },
    yAxis: {
      type: 'value',
      name: t('销量（件）'),
      min: 0,
      max: (extent) => paddedAxisMax(extent.max, 5),
      splitNumber: 5,
      minInterval: 1,
      nameTextStyle: { color: colors.muted, align: 'left' },
      axisLabel: { color: colors.muted, formatter: compactNumber },
      splitLine: { lineStyle: { color: colors.border, type: 'dashed' } },
    },
    series: categories.map<LineSeriesOption>((item) => {
      const color = colorsByCategory.get(item.category)
      return {
        name: item.category ?? t('未分类'),
        type: 'line',
        data: item.trend.map((point) => point.soldQuantity),
        smooth: false,
        showSymbol: dates.length <= 7,
        symbolSize: 6,
        lineStyle: { color, width: 2 },
        itemStyle: { color },
        emphasis: { focus: 'series' },
        tooltip: {
          valueFormatter: (value) => t('{count} 件', { count: formatNumber(Number(value)) }),
        },
      }
    }),
  }
}

export function buildStatusChart(counts: OrderStatusCount[], dark: boolean): EChartsOption {
  const colors = palette(dark)
  const statusColors: Record<OrderStatus, string> = {
    PENDING_PAYMENT: '#FF9A2E',
    PAID: '#7BE188',
    SHIPPED: '#8D4EDA',
    COMPLETED: '#FCF26B',
    CANCELLED: colors.danger,
    REFUNDED: '#6AA1FF',
  }
  const data = counts.map((item) => ({
    name: t(ORDER_STATUS[item.status]?.label ?? item.status),
    value: item.count,
    itemStyle: { color: statusColors[item.status] },
  }))

  return {
    animationDuration: 350,
    textStyle: { color: colors.text, fontFamily: 'system-ui, sans-serif' },
    aria: { enabled: true, label: { description: t('全部订单的当前状态分布饼图') } },
    tooltip: {
      trigger: 'item',
      confine: true,
      backgroundColor: colors.background,
      borderColor: colors.border,
      textStyle: { color: colors.text },
      formatter: t('{b}<br />{c} 笔 · {d}%'),
    },
    legend: {
      bottom: 0,
      left: 'center',
      icon: 'circle',
      itemWidth: 8,
      itemHeight: 8,
      itemGap: 14,
      textStyle: { color: colors.text },
      formatter: (name) => `${name}  ${data.find((item) => item.name === name)?.value ?? 0}`,
    },
    series: [
      {
        type: 'pie',
        radius: '70%',
        center: ['50%', '43%'],
        stillShowZeroSum: false,
        label: { show: false },
        labelLine: { show: false },
        itemStyle: { borderColor: colors.background, borderWidth: 3 },
        emphasis: { scaleSize: 6 },
        data,
      },
    ],
  }
}
