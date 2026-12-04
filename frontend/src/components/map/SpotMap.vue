<template>
  <div ref="chartRef" class="spot-map" :style="{ height: `${height}px` }">
    <div v-if="!validSpots.length" class="map-empty">
      <icon-location />
      <span>暂无坐标数据，无法绘制路线图</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts'

interface MapSpot {
  name: string
  latitude?: number | null
  longitude?: number | null
  start_time?: string | null
  category?: string | null
  order_index?: number
}

const props = withDefaults(
  defineProps<{ spots: MapSpot[]; height?: number }>(),
  { height: 360 },
)

const chartRef = ref<HTMLElement>()
let chart: echarts.ECharts | null = null

const validSpots = computed(() =>
  props.spots.filter(
    (spot) =>
      typeof spot.latitude === 'number' &&
      typeof spot.longitude === 'number' &&
      !Number.isNaN(spot.latitude) &&
      !Number.isNaN(spot.longitude) &&
      (spot.latitude !== 0 || spot.longitude !== 0),
  ),
)

function render() {
  if (!chartRef.value) return
  if (!validSpots.value.length) {
    chart?.dispose()
    chart = null
    return
  }

  if (!chart) {
    chart = echarts.init(chartRef.value)
  }

  const points = validSpots.value.map((spot, index) => ({
    name: spot.name,
    value: [spot.longitude as number, spot.latitude as number],
    start: spot.start_time || '',
    category: spot.category || '',
    order: spot.order_index ?? index,
  }))

  chart.setOption(
    {
      backgroundColor: 'transparent',
      grid: { left: 18, right: 18, top: 18, bottom: 18 },
      tooltip: {
        trigger: 'item',
        backgroundColor: 'rgba(29,33,41,0.9)',
        borderWidth: 0,
        textStyle: { color: '#fff', fontSize: 12 },
        formatter: (params: any) => {
          const data = params.data
          return `${data.start ? data.start + ' · ' : ''}${data.name}<br/>${
            data.category || ''
          }`
        },
      },
      xAxis: { show: false, type: 'value', scale: true },
      yAxis: { show: false, type: 'value', scale: true },
      series: [
        {
          type: 'line',
          data: points.map((point) => point.value),
          lineStyle: { color: 'rgba(22, 93, 255, 0.45)', width: 2, curveness: 0.15 },
          symbol: 'none',
          silent: true,
        },
        {
          type: 'effectScatter',
          coordinateSystem: 'cartesian2d',
          data: points,
          symbolSize: 12,
          rippleEffect: { brushType: 'stroke', scale: 3 },
          itemStyle: { color: '#165dff', shadowBlur: 8, shadowColor: 'rgba(22,93,255,0.4)' },
          label: {
            show: true,
            position: 'right',
            formatter: '{b}',
            fontSize: 11,
            color: '#1d2129',
            backgroundColor: 'rgba(255,255,255,0.85)',
            padding: [2, 6],
            borderRadius: 4,
          },
        },
        {
          type: 'scatter',
          data: points,
          symbol: 'circle',
          symbolSize: 6,
          itemStyle: { color: '#14c9c9' },
          label: { show: false },
        },
      ],
    },
    true,
  )

  chart.resize()
}

function handleResize() {
  chart?.resize()
}

onMounted(async () => {
  await nextTick()
  render()
  window.addEventListener('resize', handleResize)
})

watch(validSpots, async () => {
  await nextTick()
  render()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
  chart = null
})
</script>

<style scoped>
.spot-map {
  width: 100%;
  position: relative;
  border-radius: 14px;
  background: radial-gradient(circle at 30% 20%, #f7fbff, #eef4fb);
  overflow: hidden;
}

.map-empty {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--travel-sub);
  font-size: 13px;
}
</style>
