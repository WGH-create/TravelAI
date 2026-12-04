<template>
  <div class="page-container page-section profile-page">
    <div class="profile-grid">
      <section class="left-col">
        <a-card class="user-card" :bordered="false">
          <div class="user-head">
            <a-avatar :size="64" class="avatar">
              {{ (auth.user?.username || 'T').slice(0, 1).toUpperCase() }}
            </a-avatar>
            <div class="user-info">
              <h1>{{ auth.user?.username || '旅行者' }}</h1>
              <p>{{ auth.user?.email }}</p>
              <a-tag size="small" color="arcoblue">TravelAI 会员</a-tag>
            </div>
          </div>

          <div class="user-stats">
            <div class="stat">
              <strong>{{ trips.length }}</strong>
              <span>行程</span>
            </div>
            <div class="stat">
              <strong>{{ totalDays }}</strong>
              <span>累计天数</span>
            </div>
            <div class="stat">
              <strong>{{ visitedCities }}</strong>
              <span>目的地</span>
            </div>
          </div>

          <div class="user-actions">
            <a-button long @click="router.push('/trips/new')">
              <template #icon><icon-plus /></template>
              创建新行程
            </a-button>
            <a-button long status="danger" @click="logout">
              <template #icon><icon-export /></template>
              退出登录
            </a-button>
          </div>
        </a-card>

        <a-card class="prefs-card" :bordered="false">
          <template #title>
            <div class="card-title"><icon-settings /> 旅行偏好</div>
          </template>

          <a-form :model="preferences" layout="vertical">
            <a-form-item label="常用旅行风格">
              <a-select v-model="preferences.travel_style" placeholder="选择风格">
                <a-option value="relaxed">🌿 休闲度假</a-option>
                <a-option value="cultural">🏛️ 文化探索</a-option>
                <a-option value="family">🧸 亲子出游</a-option>
                <a-option value="romantic">💞 蜜月情侣</a-option>
                <a-option value="foodie">🍜 美食之旅</a-option>
                <a-option value="photography">📷 摄影采风</a-option>
                <a-option value="adventurous">🥾 徒步探险</a-option>
                <a-option value="business">💼 商务出行</a-option>
              </a-select>
            </a-form-item>

            <a-form-item label="预算偏好">
              <a-radio-group v-model="preferences.budget_level" type="button">
                <a-radio value="economy">经济</a-radio>
                <a-radio value="comfort">舒适</a-radio>
                <a-radio value="premium">品质</a-radio>
              </a-radio-group>
            </a-form-item>

            <a-form-item label="出行节奏">
              <a-slider v-model="preferences.pace" :min="1" :max="5" :step="1" show-input />
              <div class="field-hint">越靠右节奏越快，Agent 会减少单日景点数量或压缩停留时间。</div>
            </a-form-item>

            <a-form-item label="忌口 / 偏好备注">
              <a-textarea
                v-model="preferences.notes"
                placeholder="例如：不吃辣、喜欢博物馆、住宿希望靠近地铁"
                :auto-size="{ minRows: 2, maxRows: 4 }"
              />
            </a-form-item>

            <a-button type="primary" :loading="saving" long @click="savePreferences">
              保存偏好
            </a-button>
          </a-form>
        </a-card>
      </section>

      <section class="right-col">
        <div class="trips-head">
          <div>
            <h2>我的行程</h2>
            <p>共 {{ trips.length }} 份行程，最近创建的排在最前。</p>
          </div>
          <a-button type="primary" @click="router.push('/trips/new')">
            <template #icon><icon-plus /></template>
            新建
          </a-button>
        </div>

        <a-spin :loading="tripStore.loading" style="width: 100%">
          <div v-if="trips.length" class="trip-list">
            <a-card
              v-for="trip in trips"
              :key="trip.id"
              class="trip-card"
              :bordered="false"
              hoverable
              @click="router.push(`/trips/${trip.id}`)"
            >
              <div class="trip-card-main">
                <div class="trip-info">
                  <div class="trip-title-row">
                    <h3>{{ trip.title }}</h3>
                    <a-tag size="small" :color="statusColor(trip.status)">
                      {{ statusLabel(trip.status) }}
                    </a-tag>
                  </div>
                  <div class="trip-meta">
                    <span><icon-location /> {{ trip.destination }}</span>
                    <span><icon-calendar /> {{ trip.start_date }} ~ {{ trip.end_date }}</span>
                    <span><icon-team /> {{ trip.travelers }} 人</span>
                  </div>
                  <div class="trip-foot">
                    <span>{{ trip.days.length }} 天 · {{ tripSpotCount(trip) }} 个景点</span>
                    <span v-if="trip.budget">预算 ¥{{ trip.budget.toLocaleString() }}</span>
                  </div>
                </div>
                <div class="trip-card-actions" @click.stop>
                  <a-button size="small" @click="router.push(`/trips/${trip.id}`)">查看</a-button>
                  <a-popconfirm content="确定删除这份行程吗？" @ok="removeTrip(trip.id)">
                    <a-button size="small" status="danger">
                      <template #icon><icon-delete /></template>
                    </a-button>
                  </a-popconfirm>
                </div>
              </div>
            </a-card>
          </div>

          <div v-else-if="!tripStore.loading" class="travel-card empty-trips">
            <icon-compass class="empty-icon" />
            <h3>还没有行程</h3>
            <p>从一句话开始，让 Agent 帮你规划第一趟旅行。</p>
            <a-button type="primary" @click="router.push('/chat')">去智能规划</a-button>
          </div>
        </a-spin>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { authApi } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { useTripStore } from '@/stores/trip'
import type { Trip } from '@/types'

const router = useRouter()
const auth = useAuthStore()
const tripStore = useTripStore()

const saving = ref(false)
const preferences = reactive({
  travel_style: 'relaxed',
  budget_level: 'comfort',
  pace: 3,
  notes: '',
})

const trips = computed(() => tripStore.trips)

const totalDays = computed(() =>
  trips.value.reduce((total, trip) => total + (trip.days?.length || 0), 0),
)

const visitedCities = computed(
  () => new Set(trips.value.map((trip) => trip.destination)).size,
)

const STATUS_LABELS: Record<string, string> = {
  planning: '规划中',
  confirmed: '已确认',
  in_progress: '旅途中',
  completed: '已完成',
  cancelled: '已取消',
}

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

function tripSpotCount(trip: Trip) {
  return trip.days?.reduce((total, day) => total + day.spots.length, 0) || 0
}

function loadPreferences() {
  const stored = auth.user?.preferences || {}
  preferences.travel_style = stored.travel_style || 'relaxed'
  preferences.budget_level = stored.budget_level || 'comfort'
  preferences.pace = Number(stored.pace || 3)
  preferences.notes = stored.notes || ''
}

async function savePreferences() {
  saving.value = true
  try {
    const user = await authApi.updateMe({ preferences: { ...preferences } })
    auth.user = user
    Message.success('偏好已保存')
  } catch (error) {
    // 拦截器已提示
  } finally {
    saving.value = false
  }
}

async function removeTrip(tripId: string) {
  try {
    await tripStore.removeTrip(tripId)
    Message.success('行程已删除')
  } catch (error) {
    // 拦截器已提示
  }
}

function logout() {
  auth.logout()
  Message.success('已退出登录')
  router.push('/')
}

onMounted(async () => {
  await auth.fetchMe()
  loadPreferences()
  try {
    await tripStore.loadTrips()
  } catch (error) {
    // 拦截器已提示
  }
})
</script>

<style scoped>
.profile-grid {
  display: grid;
  grid-template-columns: 340px 1fr;
  gap: 20px;
  align-items: start;
}

.left-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  position: sticky;
  top: 88px;
}

.user-card,
.prefs-card,
.trip-card,
.empty-trips {
  border-radius: 16px;
}

.user-head {
  display: flex;
  gap: 16px;
  align-items: center;
}

.avatar {
  background: linear-gradient(135deg, #165dff, #14c9c9);
  color: #fff;
  font-size: 26px;
  font-weight: 600;
  flex-shrink: 0;
}

.user-info h1 {
  font-size: 20px;
  margin: 0 0 4px;
}

.user-info p {
  margin: 0 0 8px;
  font-size: 12px;
  color: var(--travel-sub);
  word-break: break-all;
}

.user-stats {
  display: flex;
  justify-content: space-between;
  margin: 20px 0;
  padding: 14px 0;
  border-top: 1px dashed var(--travel-border);
  border-bottom: 1px dashed var(--travel-border);
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex: 1;
}

.stat strong {
  font-size: 20px;
  color: #165dff;
}

.stat span {
  font-size: 12px;
  color: var(--travel-sub);
}

.user-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
}

.field-hint {
  font-size: 12px;
  color: var(--travel-sub);
  margin-top: 6px;
  line-height: 1.6;
}

.right-col {
  min-width: 0;
}

.trips-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 14px;
}

.trips-head h2 {
  font-size: 20px;
  margin: 0 0 4px;
}

.trips-head p {
  margin: 0;
  color: var(--travel-sub);
  font-size: 13px;
}

.trip-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.trip-card {
  cursor: pointer;
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}

.trip-card:hover {
  transform: translateY(-2px);
  box-shadow: var(--travel-shadow);
}

.trip-card-main {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: center;
}

.trip-info {
  min-width: 0;
}

.trip-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.trip-title-row h3 {
  font-size: 17px;
  margin: 0;
}

.trip-meta {
  display: flex;
  gap: 16px;
  flex-wrap: wrap;
  margin: 8px 0;
  font-size: 12px;
  color: var(--travel-sub);
}

.trip-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.trip-foot {
  display: flex;
  gap: 16px;
  font-size: 12px;
  color: #4e5969;
}

.trip-card-actions {
  display: flex;
  gap: 6px;
  flex-shrink: 0;
}

.empty-trips {
  padding: 56px 24px;
  text-align: center;
}

.empty-icon {
  font-size: 42px;
  color: #c9cdd4;
}

.empty-trips h3 {
  margin: 12px 0 6px;
  font-size: 18px;
}

.empty-trips p {
  color: var(--travel-sub);
  font-size: 13px;
  margin-bottom: 18px;
}

@media (max-width: 960px) {
  .profile-grid {
    grid-template-columns: 1fr;
  }

  .left-col {
    position: static;
  }
}

@media (max-width: 640px) {
  .trip-meta {
    gap: 6px 12px;
    line-height: 1.6;
  }

  .trip-foot {
    flex-wrap: wrap;
    gap: 4px 12px;
  }

  .empty-trips {
    padding: 40px 16px;
  }
}

@media (max-width: 480px) {
  .trip-card-main {
    flex-direction: column;
    align-items: flex-start;
    gap: 10px;
  }

  .trip-card-actions {
    align-self: flex-end;
  }
}
</style>
