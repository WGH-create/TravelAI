<template>
  <div class="page-container page-section plan-page">
    <div class="plan-topbar">
      <button class="back-link" @click="router.push('/chat')">
        <icon-left /> 返回对话
      </button>
      <div class="plan-actions">
        <a-button :loading="importing" @click="importTrip">
          <template #icon><icon-save /></template>
          保存为我的行程
        </a-button>
        <a-button type="primary" @click="keepPlanning">
          <template #icon><icon-edit /></template>
          继续调整
        </a-button>
      </div>
    </div>

    <div v-if="!plan" class="travel-card empty-plan">
      <icon-compass class="empty-icon" />
      <h2>还没有待预览的行程</h2>
      <p>先在「智能规划」里和 Agent 对话生成一份行程，再回到这里查看。</p>
      <a-button type="primary" @click="router.push('/chat')">去和 Agent 聊聊</a-button>
    </div>

    <template v-else>
      <a-card class="plan-overview" :bordered="false">
        <div class="plan-head">
          <div>
            <a-tag color="arcoblue">AGENT PLAN</a-tag>
            <h1>{{ plan.title }}</h1>
            <div class="plan-meta">
              <span><icon-location /> {{ plan.destination }}</span>
              <span><icon-calendar /> {{ plan.start_date }} ~ {{ plan.end_date }}</span>
              <span><icon-team /> {{ plan.travelers }} 人</span>
              <span v-if="plan.budget"><icon-money /> 预算 ¥{{ plan.budget.toLocaleString() }}</span>
            </div>
          </div>
          <div class="plan-total">
            <span>预估总花费</span>
            <strong>¥{{ (plan.total_estimated_cost || 0).toLocaleString() }}</strong>
          </div>
        </div>

        <div v-if="plan.tips?.length" class="plan-tips">
          <span v-for="(tip, index) in plan.tips" :key="index" class="tip-chip">{{ tip }}</span>
        </div>
      </a-card>

      <a-card class="map-card" :bordered="false">
        <template #title>
          <div class="card-title"><icon-location /> 路线概览</div>
        </template>
        <SpotMap :spots="mapSpots" :height="340" />
      </a-card>

      <div class="day-list">
        <a-card v-for="day in normalizedDays" :key="day.id" class="day-card" :bordered="false">
          <template #title>
            <div class="day-header">
              <span class="day-number">DAY {{ day.day_number }}</span>
              <span class="day-date">{{ formatDate(day.date) }}</span>
              <span class="day-theme">{{ day.theme }}</span>
            </div>
          </template>
          <ItineraryTimeline :day="day" />
        </a-card>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { tripsApi } from '@/api/trips'
import SpotMap from '@/components/map/SpotMap.vue'
import ItineraryTimeline from '@/components/trip/ItineraryTimeline.vue'
import { useTripStore } from '@/stores/trip'
import type { ItineraryDay } from '@/types'

const router = useRouter()
const tripStore = useTripStore()

const importing = ref(false)

const plan = computed<Record<string, any> | null>(() => tripStore.lastPlan)

const normalizedDays = computed<ItineraryDay[]>(() => {
  const rawDays = plan.value?.days || []
  return rawDays.map((day: any) => ({
    id: `day-${day.day_number}`,
    day_number: day.day_number,
    date: day.date,
    theme: day.theme,
    summary: day.summary,
    weather_info: day.weather_info || null,
    spots: (day.spots || []).map((spot: any, index: number) => ({
      id: `${day.day_number}-${spot.id || index}`,
      spot_id: String(spot.id || index),
      order_index: index,
      start_time: spot.start_time,
      end_time: spot.end_time,
      duration_minutes: spot.duration_minutes || 120,
      transport_to_next: spot.transport_to_next,
      estimated_cost: spot.estimated_cost || 0,
      notes: spot.notes,
      name: spot.name,
      category: spot.category,
      address: spot.address,
      latitude: spot.latitude,
      longitude: spot.longitude,
      rating: spot.rating,
    })),
  }))
})

const mapSpots = computed(() =>
  normalizedDays.value.flatMap((day) =>
    day.spots.map((spot) => ({
      name: spot.name || '景点',
      latitude: spot.latitude,
      longitude: spot.longitude,
      start_time: spot.start_time,
      category: spot.category,
      order_index: spot.order_index,
    })),
  ),
)

function formatDate(value: string) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleDateString('zh-CN', {
    month: 'long',
    day: 'numeric',
    weekday: 'short',
  })
}

async function importTrip() {
  if (!plan.value) return
  importing.value = true
  try {
    const trip = await tripsApi.importPlan(plan.value)
    tripStore.setPlan(null)
    Message.success('已保存为我的行程')
    router.push(`/trips/${trip.id}`)
  } catch (error) {
    // 拦截器已提示
  } finally {
    importing.value = false
  }
}

function keepPlanning() {
  router.push('/chat')
}
</script>

<style scoped>
.plan-topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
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

.plan-actions {
  display: flex;
  gap: 8px;
}

.empty-plan {
  padding: 64px 24px;
  text-align: center;
}

.empty-icon {
  font-size: 44px;
  color: #c9cdd4;
}

.empty-plan h2 {
  margin: 14px 0 8px;
  font-size: 20px;
}

.empty-plan p {
  color: var(--travel-sub);
  font-size: 13px;
  margin-bottom: 20px;
}

.plan-overview,
.map-card,
.day-card {
  border-radius: 16px;
  margin-bottom: 16px;
}

.plan-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 20px;
  flex-wrap: wrap;
}

.plan-head h1 {
  font-size: 24px;
  margin: 10px 0;
}

.plan-meta {
  display: flex;
  gap: 18px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--travel-sub);
}

.plan-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.plan-total {
  text-align: right;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.plan-total span {
  font-size: 12px;
  color: var(--travel-sub);
}

.plan-total strong {
  font-size: 24px;
  color: #165dff;
}

.plan-tips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed var(--travel-border);
}

.tip-chip {
  font-size: 12px;
  color: #4e5969;
  background: #f2f3f5;
  border-radius: 999px;
  padding: 6px 12px;
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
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
</style>
