<template>
  <div class="page-container page-section create-page">
    <div class="create-grid">
      <section class="travel-card form-card">
        <div class="form-head">
          <a-tag color="arcoblue">NEW TRIP</a-tag>
          <h1>创建一份新行程</h1>
          <p>填好基本信息，Agent 会在后台完成景点检索、天气查询与路线编排。</p>
        </div>

        <a-form :model="form" layout="vertical" @submit="submit">
          <a-form-item label="目的地" required>
            <a-select
              v-model="form.destination"
              placeholder="选择或输入城市，例如 东京"
              allow-search
              allow-create
              :loading="loadingCities"
            >
              <a-option
                v-for="city in cities"
                :key="`${city.country}-${city.city}`"
                :value="city.city"
              >
                {{ city.city }} · {{ city.country }}
              </a-option>
            </a-select>
          </a-form-item>

          <div class="date-row">
            <a-form-item label="出发日期" required>
              <a-date-picker
                v-model="form.start_date"
                value-format="YYYY-MM-DD"
                placeholder="开始日期"
                style="width: 100%"
              />
            </a-form-item>
            <a-form-item label="返程日期" required>
              <a-date-picker
                v-model="form.end_date"
                value-format="YYYY-MM-DD"
                placeholder="结束日期"
                style="width: 100%"
              />
            </a-form-item>
          </div>

          <div class="date-row">
            <a-form-item label="出行人数">
              <a-input-number v-model="form.travelers" :min="1" :max="30" style="width: 100%" />
            </a-form-item>
            <a-form-item label="总预算（元）">
              <a-input-number
                v-model="form.budget"
                :min="0"
                :step="500"
                style="width: 100%"
                placeholder="例如 20000"
              />
            </a-form-item>
          </div>

          <a-form-item label="旅行风格">
            <div class="style-grid">
              <button
                v-for="style in styles"
                :key="style.value"
                type="button"
                :class="['style-chip', { active: form.requirements.travel_style === style.value }]"
                @click="form.requirements.travel_style = style.value"
              >
                <span class="style-icon">{{ style.icon }}</span>
                <span>{{ style.label }}</span>
              </button>
            </div>
          </a-form-item>

          <a-form-item label="补充要求（可选）">
            <a-textarea
              v-model="form.requirements.notes"
              placeholder="例如：想多看一些寺庙和夜景，住宿希望在地铁站附近，不吃辣"
              :auto-size="{ minRows: 2, maxRows: 4 }"
            />
          </a-form-item>

          <div class="form-actions">
            <a-button @click="router.push('/chat')">改用对话规划</a-button>
            <a-button
              type="primary"
              html-type="submit"
              shape="round"
              :loading="submitting"
            >
              生成行程
              <template #icon><icon-compass /></template>
            </a-button>
          </div>
        </a-form>
      </section>

      <aside class="side-panel">
        <div class="travel-card preview-card">
          <div class="preview-label">行程预览</div>
          <h2>{{ previewTitle }}</h2>
          <div class="preview-meta">
            <span><icon-calendar /> {{ form.start_date || '待选择' }} ~ {{ form.end_date || '待选择' }}</span>
            <span><icon-team /> {{ form.travelers }} 人</span>
            <span><icon-money /> ¥{{ form.budget ? form.budget.toLocaleString() : '待填写' }}</span>
          </div>
          <div class="preview-tags">
            <a-tag>{{ currentStyleLabel }}</a-tag>
            <a-tag v-if="form.destination">{{ form.destination }}</a-tag>
          </div>
        </div>

        <div class="travel-card process-card">
          <h3>Agent 会做什么</h3>
          <ul class="process-list">
            <li v-for="(step, index) in steps" :key="step" :class="{ current: submitting && currentStep === index }">
              <span class="step-dot">{{ index + 1 }}</span>
              <span>{{ step }}</span>
            </li>
          </ul>
          <div class="process-note">
            生成通常需要数秒到十数秒；如果使用了真实模型服务，耗时会随负载波动。
          </div>
        </div>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { spotsApi } from '@/api/spots'
import { tripsApi } from '@/api/trips'
import type { CityStat, TripCreatePayload } from '@/types'

const route = useRoute()
const router = useRouter()

const cities = ref<CityStat[]>([])
const loadingCities = ref(false)
const submitting = ref(false)
const currentStep = ref(0)
let stepTimer: number | undefined

const styles = [
  { value: 'relaxed', label: '休闲度假', icon: '🌿' },
  { value: 'cultural', label: '文化探索', icon: '🏛️' },
  { value: 'family', label: '亲子出游', icon: '🧸' },
  { value: 'romantic', label: '蜜月情侣', icon: '💞' },
  { value: 'foodie', label: '美食之旅', icon: '🍜' },
  { value: 'photography', label: '摄影采风', icon: '📷' },
  { value: 'adventurous', label: '徒步探险', icon: '🥾' },
  { value: 'business', label: '商务出行', icon: '💼' },
]

const steps = [
  '解析目的地、日期与预算',
  'RAG 检索景点知识库',
  '查询行程期间天气',
  '生成每日行程与交通安排',
  '优化路线并写入你的行程',
]

function defaultDates() {
  const start = new Date()
  start.setDate(start.getDate() + 14)
  const end = new Date(start)
  end.setDate(end.getDate() + 4)
  return {
    start: start.toISOString().slice(0, 10),
    end: end.toISOString().slice(0, 10),
  }
}

const preset = defaultDates()

const form = reactive({
  destination: '',
  start_date: preset.start,
  end_date: preset.end,
  travelers: 2,
  budget: 10000,
  requirements: {
    travel_style: 'relaxed',
    notes: '',
  } as Record<string, any>,
})

const currentStyleLabel = computed(
  () => styles.find((item) => item.value === form.requirements.travel_style)?.label || '休闲度假',
)

const previewTitle = computed(() => {
  const destination = form.destination || '目的地'
  const days = calcDays()
  return `${destination} · ${days} 天行程`
})

function calcDays() {
  if (!form.start_date || !form.end_date) return 0
  const start = new Date(form.start_date)
  const end = new Date(form.end_date)
  if (Number.isNaN(start.getTime()) || Number.isNaN(end.getTime())) return 0
  return Math.max(1, Math.round((end.getTime() - start.getTime()) / 86400000) + 1)
}

async function submit() {
  if (!form.destination) {
    Message.warning('请选择目的地')
    return
  }
  if (!form.start_date || !form.end_date) {
    Message.warning('请选择出发和返程日期')
    return
  }
  if (form.end_date < form.start_date) {
    Message.warning('返程日期不能早于出发日期')
    return
  }

  submitting.value = true
  startSteps()

  const payload: TripCreatePayload = {
    title: previewTitle.value,
    destination: form.destination,
    start_date: form.start_date,
    end_date: form.end_date,
    budget: form.budget,
    travelers: form.travelers,
    requirements: {
      travel_style: form.requirements.travel_style,
      notes: form.requirements.notes,
    },
  }

  try {
    const trip = await tripsApi.create(payload)
    await tripsApi.generate(trip.id, form.requirements.notes || undefined)
    Message.success('行程已生成')
    router.push(`/trips/${trip.id}`)
  } catch (error) {
    // 拦截器已提示错误；如果行程已创建，至少带用户回到详情页
    if ((error as Error)?.message) {
      Message.warning('行程已保存，但生成过程未完成，可在详情页重试')
    }
    router.push('/profile')
  } finally {
    submitting.value = false
    stopSteps()
  }
}

function startSteps() {
  currentStep.value = 0
  stopSteps()
  stepTimer = window.setInterval(() => {
    currentStep.value = Math.min(currentStep.value + 1, steps.length - 1)
  }, 1600)
}

function stopSteps() {
  if (stepTimer) {
    window.clearInterval(stepTimer)
    stepTimer = undefined
  }
}

onMounted(async () => {
  const presetDestination = route.query.destination as string | undefined
  if (presetDestination) {
    form.destination = presetDestination
  }

  loadingCities.value = true
  try {
    cities.value = await spotsApi.cities()
  } catch (error) {
    cities.value = []
  } finally {
    loadingCities.value = false
  }
})

onBeforeUnmount(stopSteps)
</script>

<style scoped>
.create-grid {
  display: grid;
  grid-template-columns: 1.5fr 1fr;
  gap: 20px;
  align-items: start;
}

.form-card {
  padding: 26px;
}

.form-head {
  margin-bottom: 22px;
}

.form-head h1 {
  font-size: 22px;
  margin: 12px 0 8px;
}

.form-head p {
  margin: 0;
  color: var(--travel-sub);
  font-size: 13px;
  line-height: 1.7;
}

.date-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.style-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
  width: 100%;
}

.style-chip {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 9px 8px;
  border-radius: 10px;
  border: 1px solid var(--travel-border);
  background: #fff;
  cursor: pointer;
  font-size: 12px;
  color: #4e5969;
  transition: all 0.2s ease;
}

.style-chip:hover {
  border-color: #165dff;
}

.style-chip.active {
  border-color: #165dff;
  background: #f0f5ff;
  color: #165dff;
  font-weight: 600;
}

.style-icon {
  font-size: 14px;
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 8px;
}

.side-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
  position: sticky;
  top: 88px;
}

.preview-card {
  padding: 22px;
  background: linear-gradient(150deg, #f5f9ff, #ffffff 60%);
  border: 1px solid #e8f0ff;
}

.preview-label {
  font-size: 11px;
  letter-spacing: 1.5px;
  color: #165dff;
}

.preview-card h2 {
  font-size: 20px;
  margin: 10px 0 12px;
}

.preview-meta {
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  color: #4e5969;
}

.preview-meta span {
  display: flex;
  align-items: center;
  gap: 6px;
}

.preview-tags {
  display: flex;
  gap: 6px;
  margin-top: 14px;
}

.process-card {
  padding: 20px 22px;
}

.process-card h3 {
  font-size: 15px;
  margin: 0 0 14px;
}

.process-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.process-list li {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: #4e5969;
}

.process-list li.current {
  color: #165dff;
  font-weight: 600;
}

.step-dot {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: #f2f3f5;
  font-size: 11px;
  color: #4e5969;
  flex-shrink: 0;
}

.process-list li.current .step-dot {
  background: #165dff;
  color: #fff;
}

.process-note {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed var(--travel-border);
  font-size: 12px;
  color: var(--travel-sub);
  line-height: 1.7;
}

@media (max-width: 960px) {
  .create-grid {
    grid-template-columns: 1fr;
  }

  .side-panel {
    position: static;
  }

  .style-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}

@media (max-width: 560px) {
  .form-card {
    padding: 18px;
  }

  .form-head h1 {
    font-size: 20px;
  }

  .date-row {
    grid-template-columns: 1fr;
    gap: 0;
  }

  .style-grid {
    grid-template-columns: 1fr 1fr;
  }

  .style-chip {
    min-height: 44px;
    padding: 8px;
  }

  .form-actions {
    flex-direction: column-reverse;
  }

  .form-actions :deep(.arco-btn) {
    width: 100%;
  }
}
</style>
