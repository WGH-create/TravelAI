<template>
  <section class="hero page-hero">
    <div class="page-container hero-inner">
      <div class="hero-copy">
        <a-tag color="arcoblue" class="hero-tag">LLM · Agent · RAG · LangGraph</a-tag>
        <h1 class="hero-title">
          把「想去哪玩」<br />
          变成一份<span class="gradient-text">能落地的行程</span>
        </h1>
        <p class="hero-sub">
          TravelAI 旅行智脑会先理解你的偏好与预算，再检索景点知识库、查询天气，
          最后用多阶段 Agent 工作流编排每日路线 —— 你只需要说一句话。
        </p>
        <div class="hero-actions">
          <a-button type="primary" size="large" shape="round" @click="startPlanning">
            <template #icon><icon-compass /></template>
            开始智能规划
          </a-button>
          <a-button size="large" shape="round" @click="auth.isLoggedIn ? router.push('/trips/new') : auth.openLogin()">
            手动创建行程
          </a-button>
        </div>
        <div class="hero-stats">
          <div class="stat">
            <strong>{{ stats.cityCount || '—' }}</strong>
            <span>覆盖城市</span>
          </div>
          <div class="stat">
            <strong>{{ stats.spotCount || '—' }}</strong>
            <span>景点知识条目</span>
          </div>
          <div class="stat">
            <strong>6</strong>
            <span>Agent 工作节点</span>
          </div>
        </div>
      </div>

      <div class="hero-visual">
        <div class="preview-card">
          <div class="preview-head">
            <span class="preview-badge">TRAVEL PLAN</span>
            <span class="preview-city">东京 · 5 天</span>
          </div>
          <div class="preview-weather">
            <span>☀️ 22° / 14°</span>
            <span>⛅ 21° / 13°</span>
            <span>🌧️ 19° / 12°</span>
          </div>
          <div class="preview-day">
            <div class="day-label">DAY 1</div>
            <div class="day-body">
              <div class="day-title">浅草老城 · 城市初见</div>
              <div class="day-line">
                <span class="dot" />09:00 浅草寺 · 2h
                <span class="walk">步行 12 分钟</span>
              </div>
              <div class="day-line">
                <span class="dot" />13:30 上野恩赐公园 · 2h
              </div>
            </div>
          </div>
          <div class="preview-day faded">
            <div class="day-label">DAY 2</div>
            <div class="day-body">
              <div class="day-title">文博探索 · 涩谷夜景</div>
              <div class="day-line"><span class="dot" />09:30 东京国立博物馆</div>
            </div>
          </div>
          <div class="preview-foot">
            <span>RAG 命中 12 个景点</span>
            <span>预估 ¥8,600</span>
          </div>
        </div>
        <div class="orbit orbit-1" />
        <div class="orbit orbit-2" />
      </div>
    </div>
  </section>

  <section class="page-container page-section">
    <h2 class="section-title">不止是行程表，而是一个会思考的规划 Agent</h2>
    <p class="section-subtitle">六个节点串成一条可观测的工作流，每一步都有真实的检索与计算。</p>
    <div class="feature-grid">
      <a-card v-for="feature in features" :key="feature.title" class="feature-card" :bordered="false">
        <div class="feature-icon" :style="{ background: feature.bg }">
          <component :is="feature.icon" />
        </div>
        <h3>{{ feature.title }}</h3>
        <p>{{ feature.desc }}</p>
      </a-card>
    </div>
  </section>

  <section class="destinations-section">
    <div class="page-container page-section">
      <div class="section-head">
        <div>
          <h2 class="section-title">先从这些目的地开始</h2>
          <p class="section-subtitle">景点库已内置种子数据，点击即可带着目的地进入规划。</p>
        </div>
        <router-link v-if="auth.isLoggedIn" to="/chat" class="section-link">
          直接和 Agent 聊聊 <icon-arrow-right />
        </router-link>
      </div>

      <div v-if="cities.length" class="city-grid">
        <button
          v-for="city in cities"
          :key="`${city.country}-${city.city}`"
          class="city-card"
          @click="pickCity(city.city)"
        >
          <span class="city-emoji">{{ cityEmoji(city.city) }}</span>
          <span class="city-name">{{ city.city }}</span>
          <span class="city-meta">{{ city.country }} · {{ city.spot_count }} 个景点</span>
          <span class="city-arrow"><icon-arrow-right /></span>
        </button>
      </div>
      <a-skeleton v-else :animation="true">
        <a-skeleton-line :rows="2" />
      </a-skeleton>
    </div>
  </section>

  <section class="page-container page-section">
    <h2 class="section-title">一次规划，六步完成</h2>
    <p class="section-subtitle">LangGraph 把每个环节拆成独立节点，失败可定位、结果可复现。</p>
    <div class="workflow">
      <div v-for="(step, index) in workflow" :key="step.title" class="workflow-step">
        <div class="step-index">{{ String(index + 1).padStart(2, '0') }}</div>
        <div class="step-title">{{ step.title }}</div>
        <div class="step-desc">{{ step.desc }}</div>
      </div>
    </div>
  </section>

  <section class="cta-band">
    <div class="page-container cta-inner">
      <div>
        <h2>说一句「我想去东京，5 月，5 天，2 人，预算 2 万」</h2>
        <p>剩下的交给 TravelAI：景点检索、天气、路线优化一次做完。</p>
      </div>
      <a-button type="primary" size="large" shape="round" @click="startPlanning">
        立即体验 <icon-arrow-right />
      </a-button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { spotsApi } from '@/api/spots'
import { useAuthStore } from '@/stores/auth'
import type { CityStat } from '@/types'

const auth = useAuthStore()
const router = useRouter()

const cities = ref<CityStat[]>([])

const stats = computed(() => ({
  cityCount: cities.value.length,
  spotCount: cities.value.reduce((total, item) => total + item.spot_count, 0),
}))

const features = [
  {
    icon: 'icon-compass',
    bg: 'linear-gradient(135deg, #e8f3ff, #d9f5f5)',
    title: '多阶段工作流',
    desc: '目的地研究 → 景点筛选 → 行程编排 → 路线优化，节点独立可观测。',
  },
  {
    icon: 'icon-book',
    bg: 'linear-gradient(135deg, #f0f5ff, #e8f7ff)',
    title: 'RAG 知识增强',
    desc: '向量检索景点库与攻略，减少模型凭空编造，信息可回溯。',
  },
  {
    icon: 'icon-robot',
    bg: 'linear-gradient(135deg, #e8fffb, #e6f7ff)',
    title: '自然语言交互',
    desc: '一句话描述目的地、日期、人数和预算，Agent 自动补齐结构化需求。',
  },
  {
    icon: 'icon-refresh',
    bg: 'linear-gradient(135deg, #fff7e8, #fff3e0)',
    title: '随时调整',
    desc: '支持重新规划与补充要求，行程可保存、可导出、可继续追问。',
  },
  {
    icon: 'icon-location',
    bg: 'linear-gradient(135deg, #f5f0ff, #f0f5ff)',
    title: '路线优化',
    desc: '最近邻算法按经纬度排序，减少折返，估算每段交通时间与费用。',
  },
  {
    icon: 'icon-sun',
    bg: 'linear-gradient(135deg, #e8fff3, #eafaf1)',
    title: '天气与预算',
    desc: '结合天气预报给出行建议，并按门票、餐饮、交通估算总花费。',
  },
]

const workflow = [
    { title: '需求解析', desc: '抽取目的地、日期、预算、人数与旅行风格' },
    { title: '景点检索', desc: 'RAG 在景点库中召回候选，并附评分与建议时长' },
    { title: '天气获取', desc: '按行程日期查询天气预报，生成出行提醒' },
    { title: '行程生成', desc: 'LLM 输出攻略文案，结构化编排同步生成' },
    { title: '路线优化', desc: '最近邻排序 + Haversine 距离，计算交通时间' },
    { title: '结果回复', desc: '返回行程、天气与后续可执行操作建议' },
]

function cityEmoji(city: string) {
  const map: Record<string, string> = {
    东京: '🗼',
    京都: '⛩️',
    大阪: '🏯',
    三亚: '🏖️',
    丽江: '🏔️',
    大理: '🌊',
    曼谷: '🛺',
    北京: '🏛️',
    上海: '🌃',
    成都: '🐼',
    西安: '🏺',
    杭州: '🍵',
  }
  return map[city] || '📍'
}

function startPlanning() {
  if (!auth.isLoggedIn) {
    auth.openLogin()
    return
  }
  router.push('/chat')
}

function pickCity(city: string) {
  if (!auth.isLoggedIn) {
    auth.openLogin()
    return
  }
  router.push({ path: '/trips/new', query: { destination: city } })
}

onMounted(async () => {
  try {
    cities.value = await spotsApi.cities()
  } catch (error) {
    cities.value = []
  }
})
</script>

<style scoped>
.hero {
  padding: 64px 0 56px;
  overflow: hidden;
  flex: 0 0 auto;
}

.hero-inner {
  display: grid;
  grid-template-columns: 1.15fr 0.85fr;
  gap: 56px;
  align-items: center;
}

.hero-tag {
  margin-bottom: 16px;
}

.hero-title {
  font-size: 44px;
  line-height: 1.22;
  margin: 0 0 18px;
  letter-spacing: -0.5px;
}

.hero-sub {
  font-size: 15px;
  line-height: 1.8;
  color: #4e5969;
  max-width: 520px;
  margin-bottom: 28px;
}

.hero-actions {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}

.hero-stats {
  display: flex;
  gap: 36px;
  margin-top: 36px;
}

.stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.stat strong {
  font-size: 26px;
  color: #165dff;
}

.stat span {
  font-size: 12px;
  color: var(--travel-sub);
}

.hero-visual {
  position: relative;
  display: flex;
  justify-content: center;
}

.preview-card {
  position: relative;
  z-index: 2;
  width: 100%;
  max-width: 380px;
  background: #fff;
  border-radius: 22px;
  padding: 22px;
  box-shadow: 0 24px 60px rgba(22, 93, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.6);
}

.preview-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.preview-badge {
  font-size: 11px;
  letter-spacing: 1px;
  color: #165dff;
  background: #e8f3ff;
  padding: 4px 10px;
  border-radius: 999px;
}

.preview-city {
  font-size: 13px;
  color: var(--travel-sub);
}

.preview-weather {
  display: flex;
  gap: 8px;
  margin: 16px 0;
  font-size: 12px;
  color: #4e5969;
}

.preview-weather span {
  flex: 1;
  text-align: center;
  padding: 8px 4px;
  background: #f7f8fa;
  border-radius: 10px;
}

.preview-day {
  padding: 14px;
  border-radius: 14px;
  background: #f5f9ff;
  margin-bottom: 10px;
}

.preview-day.faded {
  opacity: 0.7;
}

.day-label {
  font-size: 11px;
  color: #165dff;
  font-weight: 700;
  margin-bottom: 6px;
}

.day-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 8px;
}

.day-line {
  font-size: 12px;
  color: #4e5969;
  line-height: 1.9;
}

.dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #14c9c9;
  margin-right: 6px;
}

.walk {
  margin-left: 8px;
  color: var(--travel-sub);
}

.preview-foot {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--travel-sub);
  margin-top: 14px;
}

.orbit {
  position: absolute;
  border-radius: 50%;
  filter: blur(2px);
}

.orbit-1 {
  width: 280px;
  height: 280px;
  right: -60px;
  top: -40px;
  background: linear-gradient(135deg, rgba(22, 93, 255, 0.16), rgba(20, 201, 201, 0.1));
}

.orbit-2 {
  width: 180px;
  height: 180px;
  left: -40px;
  bottom: -50px;
  background: rgba(22, 93, 255, 0.12);
}

.feature-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 16px;
}

.feature-card {
  border-radius: 16px;
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}

.feature-card:hover {
  transform: translateY(-4px);
  box-shadow: var(--travel-shadow);
}

.feature-icon {
  width: 44px;
  height: 44px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 22px;
  color: #165dff;
  margin-bottom: 14px;
}

.feature-card h3 {
  font-size: 15px;
  margin: 0 0 8px;
}

.feature-card p {
  font-size: 13px;
  line-height: 1.7;
  color: var(--travel-sub);
  margin: 0;
}

.page-section {
  flex: 0 0 auto;
}

.destinations-section {
  background: #fff;
  border-top: 1px solid var(--travel-border);
  border-bottom: 1px solid var(--travel-border);
  flex: 0 0 auto;
}

.section-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  margin-bottom: 20px;
  gap: 16px;
  flex-wrap: wrap;
}

.section-link {
  color: #165dff;
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 4px;
}

.city-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
}

.city-card {
  position: relative;
  text-align: left;
  padding: 18px;
  border-radius: 16px;
  border: 1px solid var(--travel-border);
  background: #fafbfd;
  cursor: pointer;
  transition: all 0.2s ease;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.city-card:hover {
  border-color: #165dff;
  background: #f0f5ff;
  transform: translateY(-2px);
}

.city-emoji {
  font-size: 26px;
  margin-bottom: 4px;
}

.city-name {
  font-size: 16px;
  font-weight: 600;
}

.city-meta {
  font-size: 12px;
  color: var(--travel-sub);
}

.city-arrow {
  position: absolute;
  right: 14px;
  top: 18px;
  color: var(--travel-sub);
}

.workflow {
  display: grid;
  grid-template-columns: repeat(6, 1fr);
  gap: 12px;
}

.workflow-step {
  background: #fff;
  border-radius: 14px;
  padding: 18px 14px;
  border-top: 3px solid #165dff;
  box-shadow: 0 2px 10px rgba(29, 33, 41, 0.04);
}

.step-index {
  font-size: 11px;
  color: #14c9c9;
  letter-spacing: 1px;
  margin-bottom: 8px;
}

.step-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 6px;
}

.step-desc {
  font-size: 12px;
  line-height: 1.6;
  color: var(--travel-sub);
}

.cta-band {
  background: linear-gradient(120deg, #0f4bd8, #0aa6a6);
  color: #fff;
  padding: 44px 0;
  flex: 0 0 auto;
}

.cta-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  flex-wrap: wrap;
}

.cta-inner h2 {
  font-size: 24px;
  margin: 0 0 8px;
}

.cta-inner p {
  margin: 0;
  opacity: 0.85;
  font-size: 14px;
}

@media (max-width: 1024px) {
  .hero-inner {
    grid-template-columns: 1fr;
  }

  .hero-visual {
    display: none;
  }

  .feature-grid,
  .city-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .workflow {
    grid-template-columns: repeat(3, 1fr);
  }
}

@media (max-width: 640px) {
  .hero {
    padding: 40px 0 32px;
  }

  .hero-title {
    font-size: 28px;
  }

  .hero-sub {
    font-size: 14px;
    margin-bottom: 22px;
  }

  .hero-stats {
    gap: 18px;
    flex-wrap: wrap;
    margin-top: 26px;
  }

  .stat strong {
    font-size: 23px;
  }

  .feature-grid,
  .city-grid,
  .workflow {
    grid-template-columns: 1fr;
  }

  .city-card {
    padding: 16px;
  }

  .cta-inner {
    flex-direction: column;
    align-items: flex-start;
  }

  .cta-inner :deep(.arco-btn) {
    width: 100%;
  }
}
</style>
