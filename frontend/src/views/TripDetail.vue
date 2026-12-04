<template>
  <div class="page-container page-section detail-page">
    <div class="detail-topbar">
      <button class="back-link" @click="router.push('/profile')">
        <icon-left /> 返回我的行程
      </button>
      <div class="topbar-actions">
        <a-button :loading="generating" @click="openRegenerate">
          <template #icon><icon-refresh /></template>
          重新规划
        </a-button>
        <a-button @click="exportTrip">
          <template #icon><icon-download /></template>
          导出行程
        </a-button>
        <a-button @click="shareTrip">
          <template #icon><icon-share-alt /></template>
          分享
        </a-button>
        <a-popconfirm content="确定删除这份行程吗？" @ok="removeTrip">
          <a-button status="danger">
            <template #icon><icon-delete /></template>
          </a-button>
        </a-popconfirm>
      </div>
    </div>

    <a-skeleton v-if="loading" :animation="true" class="skeleton-card">
      <a-skeleton-line :rows="6" />
    </a-skeleton>

    <template v-else-if="trip">
      <a-card class="overview-card" :bordered="false">
        <div class="overview">
          <div class="overview-main">
            <a-tag :color="statusColor(trip.status)" class="status-tag">
              {{ statusLabel(trip.status) }}
            </a-tag>
            <h1>{{ trip.title }}</h1>
            <div class="trip-meta">
              <span><icon-location /> {{ trip.destination }}</span>
              <span><icon-calendar /> {{ trip.start_date }} ~ {{ trip.end_date }}</span>
              <span><icon-team /> {{ trip.travelers }} 人</span>
              <span><icon-money /> 预算 ¥{{ trip.budget.toLocaleString() }}</span>
            </div>
          </div>
          <div class="overview-stats">
            <div class="stat">
              <strong>{{ trip.days.length }}</strong>
              <span>行程天数</span>
            </div>
            <div class="stat">
              <strong>{{ totalSpots }}</strong>
              <span>安排景点</span>
            </div>
            <div class="stat">
              <strong>{{ estimatedCost ? `¥${estimatedCost.toLocaleString()}` : '—' }}</strong>
              <span>预估花费</span>
            </div>
          </div>
        </div>

        <div v-if="budgetPercent" class="budget-bar">
          <div class="budget-info">
            <span>预算使用进度</span>
            <span :class="['budget-value', { over: estimatedCost > trip.budget }]">
              {{ estimatedCost.toLocaleString() }} / {{ trip.budget.toLocaleString() }} 元
            </span>
          </div>
          <a-progress
            :percent="Math.min(budgetPercent, 100)"
            :status="estimatedCost > trip.budget ? 'danger' : 'normal'"
            :show-text="false"
          />
        </div>
      </a-card>

      <div v-if="!trip.days.length" class="travel-card empty-plan">
        <icon-compass class="empty-icon" />
        <h2>这份行程还没有具体安排</h2>
        <p>可以让 Agent 根据目的地、日期与预算自动生成每日行程。</p>
        <a-button type="primary" :loading="generating" @click="openRegenerate">
          立即生成行程
        </a-button>
      </div>

      <template v-else>
        <a-card class="map-card" :bordered="false">
          <template #title>
            <div class="card-title">
              <icon-location /> 行程地图
              <span class="card-sub">按经纬度绘制的游览顺序</span>
            </div>
          </template>
          <SpotMap :spots="mapSpots" :height="360" />
        </a-card>

        <div class="day-list">
          <a-card v-for="day in trip.days" :key="day.id" class="day-card" :bordered="false">
            <template #title>
              <div class="day-header">
                <span class="day-number">DAY {{ day.day_number }}</span>
                <span class="day-date">{{ formatDate(day.date) }}</span>
                <span class="day-theme">{{ day.theme }}</span>
              </div>
            </template>
            <template #extra>
              <span class="day-cost" v-if="dayCost(day)">
                约 ¥{{ dayCost(day).toLocaleString() }}
              </span>
            </template>
            <ItineraryTimeline :day="day" />
          </a-card>
        </div>
      </template>

      <div class="bottom-grid">
        <a-card class="tips-card" :bordered="false">
          <template #title>
            <div class="card-title"><icon-bulb /> 出行提示</div>
          </template>
          <ul v-if="tips.length" class="tips-list">
            <li v-for="(tip, index) in tips" :key="index">{{ tip }}</li>
          </ul>
          <div v-else class="tips-empty">
            生成行程后，这里会出现天气、预约与预算方面的提示。
          </div>
        </a-card>

        <a-card class="requirements-card" :bordered="false">
          <template #title>
            <div class="card-title"><icon-settings /> 规划口径</div>
          </template>
          <div class="req-row">
            <span>旅行风格</span>
            <strong>{{ styleLabel }}</strong>
          </div>
          <div class="req-row">
            <span>行程天数</span>
            <strong>{{ trip.days.length || '—' }} 天</strong>
          </div>
          <div class="req-row">
            <span>景点来源</span>
            <strong>RAG 景点知识库</strong>
          </div>
          <div v-if="trip.requirements?.notes" class="req-notes">
            {{ trip.requirements.notes }}
          </div>
        </a-card>
      </div>
    </template>

    <a-modal
      v-model:visible="regenerateOpen"
      title="重新规划行程"
      :confirm-loading="generating"
      @ok="regenerate"
    >
      <p class="modal-tip">
        Agent 会保留目的地、日期、人数和预算，并基于你的补充要求重新生成每日安排，
        原有的行程安排会被覆盖。
      </p>
      <a-textarea
        v-model="extraRequirements"
        placeholder="例如：想增加一天自由活动，住宿换到地铁附近，预算尽量控制在 1.5 万内"
        :auto-size="{ minRows: 3, maxRows: 5 }"
      />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { tripsApi } from '@/api/trips'
import SpotMap from '@/components/map/SpotMap.vue'
import ItineraryTimeline from '@/components/trip/ItineraryTimeline.vue'
import type { ItineraryDay, Trip } from '@/types'

const route = useRoute()
const router = useRouter()

const trip = ref<Trip | null>(null)
const loading = ref(true)
const generating = ref(false)
const regenerateOpen = ref(false)
const extraRequirements = ref('')

const STYLE_LABELS: Record<string, string> = {
  relaxed: '休闲度假',
  cultural: '文化探索',
  family: '亲子出游',
  romantic: '蜜月情侣',
  foodie: '美食之旅',
  photography: '摄影采风',
  adventurous: '徒步探险',
  business: '商务出行',
}

const STATUS_LABELS: Record<string, string> = {
  planning: '规划中',
  confirmed: '已确认',
  in_progress: '旅途中',
  completed: '已完成',
  cancelled: '已取消',
}

const totalSpots = computed(() =>
  trip.value ? trip.value.days.reduce((total, day) => total + day.spots.length, 0) : 0,
)

const estimatedCost = computed(() => {
  if (!trip.value) return 0
  const planCost = Number(trip.value.generated_plan?.total_estimated_cost || 0)
  if (planCost) return planCost
  return trip.value.days.reduce((total, day) => total + dayCost(day), 0)
})

const budgetPercent = computed(() => {
  if (!trip.value || !trip.value.budget) return 0
  return Math.round((estimatedCost.value / trip.value.budget) * 100)
})

const mapSpots = computed(() => {
  if (!trip.value) return []
  return trip.value.days.flatMap((day) =>
    day.spots.map((spot) => ({
      name: spot.name || '景点',
      latitude: spot.latitude,
      longitude: spot.longitude,
      start_time: spot.start_time,
      category: spot.category,
      order_index: spot.order_index,
    })),
  )
})

const tips = computed<string[]>(() => {
  const raw = trip.value?.generated_plan?.tips
  return Array.isArray(raw) ? raw.filter((item: any) => typeof item === 'string') : []
})

const styleLabel = computed(() => {
  const style = trip.value?.requirements?.travel_style || 'relaxed'
  return STYLE_LABELS[style] || style
})

function statusLabel(status: string) {
  return STATUS_LABELS[status] || status
}

function statusColor(status: string) {
  const colors: Record<string, string> = {
    planning: 'arcoblue',
    confirmed: 'green',
    in_progress: 'orange',
    completed: 'gray',
    cancelled: 'red',
  }
  return colors[status] || 'gray'
}

function formatDate(value: string) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleDateString('zh-CN', {
    month: 'long',
    day: 'numeric',
    weekday: 'short',
  })
}

function dayCost(day: ItineraryDay) {
  return day.spots.reduce((total, spot) => total + (spot.estimated_cost || 0), 0)
}

async function load() {
  loading.value = true
  try {
    trip.value = await tripsApi.get(String(route.params.id))
  } catch (error) {
    Message.error('行程不存在或已被删除')
    router.push('/profile')
  } finally {
    loading.value = false
  }
}

function openRegenerate() {
  regenerateOpen.value = true
}

async function regenerate() {
  if (!trip.value) return
  generating.value = true
  try {
    const result = await tripsApi.generate(trip.value.id, extraRequirements.value || undefined)
    trip.value = result.trip
    regenerateOpen.value = false
    extraRequirements.value = ''
    Message.success('行程已重新生成')
  } catch (error) {
    // 拦截器已提示
  } finally {
    generating.value = false
  }
}

function exportTrip() {
  if (!trip.value) return

  const lines: string[] = [
    `# ${trip.value.title}`,
    '',
    `- 目的地：${trip.value.destination}`,
    `- 日期：${trip.value.start_date} ~ ${trip.value.end_date}`,
    `- 人数：${trip.value.travelers} 人`,
    `- 预算：${trip.value.budget} 元`,
    `- 预估花费：${estimatedCost.value} 元`,
    '',
  ]

  for (const day of trip.value.days) {
    lines.push(`## Day ${day.day_number} · ${day.date} · ${day.theme || ''}`)
    if (day.weather_info) {
      lines.push(
        `天气：${day.weather_info.icon} ${day.weather_info.weather} ${day.weather_info.temp_low}~${day.weather_info.temp_high}°C`,
      )
    }
    for (const spot of day.spots) {
      lines.push(
        `- ${spot.start_time || ''}-${spot.end_time || ''} ${spot.name}（${spot.category || '景点'}，约 ${spot.duration_minutes} 分钟）`,
      )
      if (spot.transport_to_next) {
        lines.push(`  - 交通：${spot.transport_to_next}`)
      }
    }
    if (day.summary) {
      lines.push('', `今日小结：${day.summary}`)
    }
    lines.push('')
  }

  if (tips.value.length) {
    lines.push('## 出行提示')
    tips.value.forEach((tip) => lines.push(`- ${tip}`))
  }

  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = `${trip.value.title}.md`
  anchor.click()
  URL.revokeObjectURL(url)
  Message.success('行程已导出')
}

async function shareTrip() {
  if (!trip.value) return
  const text = `${trip.value.title}：${trip.value.start_date} ~ ${trip.value.end_date}，${trip.value.travelers} 人，预算 ${trip.value.budget} 元`
  try {
    await navigator.clipboard.writeText(`${text}\n${window.location.href}`)
    Message.success('分享链接已复制到剪贴板')
  } catch (error) {
    Message.info('复制失败，请手动复制地址栏链接')
  }
}

async function removeTrip() {
  if (!trip.value) return
  try {
    await tripsApi.remove(trip.value.id)
    Message.success('行程已删除')
    router.push('/profile')
  } catch (error) {
    // 拦截器已提示
  }
}

onMounted(load)
</script>

<style scoped>
.detail-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
  gap: 12px;
  flex-wrap: wrap;
}

.back-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: none;
  color: var(--travel-sub);
  cursor: pointer;
  font-size: 13px;
  padding: 0;
}

.back-link:hover {
  color: #165dff;
}

.topbar-actions {
  display: flex;
  gap: 8px;
}

.skeleton-card {
  background: #fff;
  border-radius: 16px;
  padding: 24px;
}

.overview-card,
.map-card,
.day-card,
.tips-card,
.requirements-card {
  border-radius: 16px;
  margin-bottom: 16px;
}

.overview h1 {
  font-size: 24px;
  margin: 10px 0 10px;
}

.trip-meta {
  display: flex;
  gap: 20px;
  flex-wrap: wrap;
  color: var(--travel-sub);
  font-size: 13px;
}

.trip-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.overview {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 24px;
  flex-wrap: wrap;
}

.overview-stats {
  display: flex;
  gap: 28px;
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
}

.stat strong {
  font-size: 20px;
  color: #165dff;
}

.stat span {
  font-size: 12px;
  color: var(--travel-sub);
}

.budget-bar {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px dashed var(--travel-border);
}

.budget-info {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--travel-sub);
  margin-bottom: 6px;
}

.budget-value.over {
  color: #f53f3f;
  font-weight: 600;
}

.empty-plan {
  padding: 48px 24px;
  text-align: center;
  margin-bottom: 16px;
}

.empty-icon {
  font-size: 40px;
  color: #c9cdd4;
}

.empty-plan h2 {
  font-size: 18px;
  margin: 12px 0 8px;
}

.empty-plan p {
  color: var(--travel-sub);
  font-size: 13px;
  margin-bottom: 18px;
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
}

.card-sub {
  font-size: 12px;
  color: var(--travel-sub);
  font-weight: 400;
}

.day-header {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.day-number {
  background: #165dff;
  color: #fff;
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 12px;
  font-weight: 600;
}

.day-date {
  font-size: 13px;
  color: var(--travel-sub);
}

.day-theme {
  font-size: 15px;
  font-weight: 600;
}

.day-cost {
  font-size: 12px;
  color: var(--travel-sub);
}

.bottom-grid {
  display: grid;
  grid-template-columns: 1.4fr 1fr;
  gap: 16px;
}

.tips-list {
  margin: 0;
  padding-left: 18px;
  color: #4e5969;
  font-size: 13px;
  line-height: 1.9;
}

.tips-empty {
  color: var(--travel-sub);
  font-size: 13px;
}

.req-row {
  display: flex;
  justify-content: space-between;
  padding: 9px 0;
  border-bottom: 1px dashed var(--travel-border);
  font-size: 13px;
  color: var(--travel-sub);
}

.req-row strong {
  color: #1d2129;
  font-weight: 600;
}

.req-notes {
  margin-top: 12px;
  padding: 10px;
  background: #f7f8fa;
  border-radius: 8px;
  font-size: 12px;
  color: #4e5969;
  line-height: 1.7;
}

.modal-tip {
  font-size: 13px;
  color: var(--travel-sub);
  line-height: 1.7;
  margin-top: 0;
}

@media (max-width: 860px) {
  .overview-stats {
    width: 100%;
    justify-content: space-between;
  }

  .stat {
    align-items: flex-start;
  }

  .bottom-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .detail-topbar {
    gap: 10px;
  }

  .topbar-actions {
    width: 100%;
    flex-wrap: wrap;
  }

  .topbar-actions :deep(.arco-btn) {
    flex: 1 1 auto;
    min-width: 0;
  }

  .overview h1 {
    font-size: 20px;
  }

  .trip-meta {
    gap: 10px 14px;
    line-height: 1.7;
  }

  .overview-stats {
    gap: 12px;
  }

  .stat strong {
    font-size: 20px;
  }

  .overview-card :deep(.arco-card-body),
  .day-card :deep(.arco-card-body),
  .tips-card :deep(.arco-card-body),
  .requirements-card :deep(.arco-card-body) {
    padding: 16px;
  }

  .map-card :deep(.arco-card-body) {
    padding: 10px;
  }

  .map-card :deep(.spot-map) {
    height: 280px !important;
  }

  .day-header {
    gap: 8px;
  }

  .day-theme {
    font-size: 14px;
  }

  .req-row {
    gap: 12px;
  }
}
</style>
