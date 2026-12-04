<template>
  <div class="planner-page">
    <div class="planner-shell">
      <header class="planner-header">
        <div class="container-inner">
          <div class="planner-title">
            <div class="brand-mark">T</div>
            <div>
              <h1>TravelAI 智能旅行规划</h1>
              <p>告诉我你的旅行想法，Agent 会先理解需求，再去检索、编排、优化。</p>
            </div>
          </div>
          <div class="header-actions">
            <a-badge :count="messages.length" :show="messages.length > 0" :offset="[6, -2]">
              <a-button size="small" aria-label="我的行程" @click="router.push('/profile')">
                <template #icon><icon-bookmark /></template>
                <span class="action-text">我的行程</span>
              </a-button>
            </a-badge>
            <a-button size="small" :loading="clearing" aria-label="清空记录" @click="clearHistory">
              <template #icon><icon-delete /></template>
              <span class="action-text">清空记录</span>
            </a-button>
          </div>
        </div>
      </header>

      <section class="planner-body" ref="chatContainer">
        <div class="container-inner">
          <div v-if="messages.length === 0 && !loading" class="welcome">
            <div class="welcome-hero">
              <span class="eyebrow">MULTI-STAGE AGENT</span>
              <h2>一句话，生成一份完整行程</h2>
              <p>
                试试下面的模板，或者直接描述你的旅行：目的地、月份、天数、人数、
                预算、偏好，Agent 会自动识别。
              </p>
            </div>

            <div class="template-grid">
              <button
                v-for="template in templates"
                :key="template.title"
                class="template-card"
                :disabled="loading"
                @click="useTemplate(template)"
              >
                <span class="template-icon">{{ template.icon }}</span>
                <div class="template-info">
                  <div class="template-title">{{ template.title }}</div>
                  <div class="template-desc">{{ template.desc }}</div>
                </div>
                <span class="template-go"><icon-arrow-right /></span>
              </button>
            </div>

            <div class="pipeline">
              <span v-for="step in pipeline" :key="step" class="pipeline-step">
                {{ step }}
              </span>
            </div>
          </div>

          <div class="message-list">
            <div
              v-for="msg in messages"
              :key="msg.id"
              :class="['message', msg.role]"
            >
              <div class="message-avatar">
                <a-avatar v-if="msg.role === 'user'" :size="36" class="user-avatar">
                  {{ (auth.user?.username || '我').slice(0, 1).toUpperCase() }}
                </a-avatar>
                <a-avatar v-else :size="36" class="bot-avatar">
                  <icon-robot />
                </a-avatar>
              </div>

              <div class="message-content">
                <div class="message-header">
                  <span class="sender-name">{{ msg.role === 'user' ? '你' : 'TravelAI' }}</span>
                  <span class="message-time">{{ formatTime(msg.timestamp) }}</span>
                </div>

                <div v-if="msg.role === 'user'" class="user-message">
                  {{ msg.content }}
                </div>

                <div v-else class="ai-message">
                  <div v-if="msg.weather_info" class="weather-card">
                    <div class="weather-header">
                      <icon-sun />
                      <span>{{ msg.weather_info.city }} 天气预报</span>
                      <span v-if="msg.weather_info.provider" class="weather-source">
                        {{ msg.weather_info.provider }}
                      </span>
                    </div>
                    <div class="weather-days">
                      <div
                        v-for="day in msg.weather_info.forecasts.slice(0, 5)"
                        :key="day.date"
                        class="weather-day"
                      >
                        <div class="day-name">{{ day.weekday }}</div>
                        <div class="day-icon">{{ day.icon }}</div>
                        <div class="day-weather">{{ day.weather }}</div>
                        <div class="day-temp">{{ day.temp_low }}° ~ {{ day.temp_high }}°</div>
                      </div>
                    </div>
                    <div v-if="msg.weather_info.tips" class="weather-tips">
                      {{ msg.weather_info.tips }}
                    </div>
                  </div>

                  <div v-if="msg.itinerary?.plan" class="itinerary-preview">
                    <div class="itinerary-header">
                      <icon-compass />
                      <span>为你生成了 {{ msg.itinerary.plan.days?.length || 0 }} 天行程</span>
                    </div>
                    <div class="itinerary-stats">
                      <span>{{ msg.itinerary.plan.destination }}</span>
                      <span>{{ msg.itinerary.plan.start_date }} ~ {{ msg.itinerary.plan.end_date }}</span>
                      <span>{{ msg.itinerary.plan.travelers }} 人</span>
                      <span v-if="msg.itinerary.plan.total_estimated_cost">
                        预估 ¥{{ msg.itinerary.plan.total_estimated_cost.toLocaleString() }}
                      </span>
                    </div>
                    <div class="itinerary-actions">
                      <a-button type="primary" @click="viewItinerary(msg.itinerary.plan)">
                        <template #icon><icon-eye /></template>
                        查看完整行程
                      </a-button>
                      <a-button :loading="savingId === msg.id" @click="savePlan(msg)">
                        <template #icon><icon-save /></template>
                        保存为我的行程
                      </a-button>
                    </div>
                  </div>

                  <details v-if="msg.rag" class="rag-trace" open>
                    <summary class="rag-summary">
                      <span class="rag-title">
                        <icon-search />
                        RAG 检索依据
                      </span>
                      <span class="rag-count">
                        召回 {{ msg.rag.spot_count }} 个景点 · {{ msg.rag.guide_count }} 条攻略
                      </span>
                    </summary>
                    <div class="rag-meta">
                      <span>查询：{{ msg.rag.query }}</span>
                      <span>向量库：{{ msg.rag.store }}</span>
                      <span>嵌入：{{ msg.rag.embedding_model || msg.rag.embedding }}</span>
                      <span v-if="msg.rag.poi_source">
                        景点来源：{{
                          msg.rag.poi_source === 'amap'
                            ? '高德补足（已写入知识库）'
                            : msg.rag.poi_source === 'none'
                              ? '无匹配'
                              : '本地知识库'
                        }}
                      </span>
                    </div>
                    <div class="rag-spots">
                      <a-tag v-for="spot in msg.rag.spots" :key="spot.id" class="rag-spot">
                        {{ spot.name }}
                        <span v-if="spot.source === 'amap'" class="rag-source">高德</span>
                        <span v-if="spot.relevance_score != null" class="rag-score">
                          {{ Number(spot.relevance_score).toFixed(2) }}
                        </span>
                      </a-tag>
                    </div>
                    <ul v-if="msg.rag.guides.length" class="rag-guides">
                      <li v-for="guide in msg.rag.guides" :key="guide.title">
                        <strong>{{ guide.title }}</strong>
                        <span>{{ guide.snippet }}</span>
                      </li>
                    </ul>
                  </details>

                  <div class="markdown-body" v-html="renderMarkdown(msg.content)"></div>
                </div>

                <div
                  v-if="msg.suggested_actions?.length && msg.role === 'assistant'"
                  class="suggested-actions"
                >
                  <span class="action-label">你可以继续：</span>
                  <a-tag
                    v-for="action in msg.suggested_actions"
                    :key="action"
                    class="action-tag"
                    @click="handleAction(action)"
                  >
                    {{ action }}
                  </a-tag>
                </div>
              </div>
            </div>

            <div v-if="loading && !streaming" class="message assistant">
              <div class="message-avatar">
                <a-avatar :size="36" class="bot-avatar"><icon-robot /></a-avatar>
              </div>
              <div class="message-content">
                <div class="ai-message typing">
                  <a-spin :size="20" />
                  <div>
                    <strong>Agent 正在规划中…</strong>
                    <div class="typing-sub">{{ currentStage }}</div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      <section class="input-area">
        <div class="container-inner">
          <div class="composer">
            <a-textarea
              v-model="inputMessage"
              class="composer-input"
              placeholder="例如：我想去日本东京，4 月份，5 天，2 人，预算 2 万，想多看一些寺庙和夜景"
              :rows="1"
              @input="() => autoGrowComposer()"
              :disabled="loading"
              @press-enter="handleSend"
            />
            <div class="composer-actions">
              <span class="composer-tip">Enter 发送 · Shift + Enter 换行</span>
              <a-button
                type="primary"
                shape="round"
                :disabled="!inputMessage.trim() || loading"
                :loading="loading"
                @click="handleSend"
              >
                <template #icon><icon-send /></template>
                发送
              </a-button>
            </div>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { tripsApi } from '@/api/trips'
import { TOKEN_KEY } from '@/api/index'
import { useAuthStore } from '@/stores/auth'
import { useChatStore } from '@/stores/chat'
import { useTripStore } from '@/stores/trip'
import type { ChatMessage } from '@/types'

const router = useRouter()
const auth = useAuthStore()
const chatStore = useChatStore()
const tripStore = useTripStore()
const { messages, loading, streaming, currentStage } = storeToRefs(chatStore)

const inputMessage = ref('')
const clearing = ref(false)
const savingId = ref('')
const chatContainer = ref<HTMLElement>()

const templates = [
  { icon: '🌸', title: '日本赏樱', desc: '4 月初去日本东京，5 天，2 人，赏樱之旅' },
  { icon: '🏖️', title: '海岛度假', desc: '想去三亚，3 天，亲子游，预算 1 万' },
  { icon: '🏔️', title: '云南自由行', desc: '丽江大理，7 天，2 人，休闲游' },
  { icon: '🛺', title: '泰国泼水节', desc: '4 月中旬去曼谷，4 天，预算 5000' },
]

const pipeline = ['需求解析', 'RAG 检索', '天气', '行程编排', '路线优化']

function formatTime(timestamp: string) {
  const date = new Date(timestamp)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
}

/**
 * 安全地把 Markdown 渲染成 HTML：
 * 先转义所有 HTML 标签，再应用有限的 Markdown 规则，避免 XSS。
 */
function renderMarkdown(content: string): string {
  const escaped = (content || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')

  return escaped
    .replace(/^### (.+)$/gm, '<h3>$1</h3>')
    .replace(/^## (.+)$/gm, '<h2>$1</h2>')
    .replace(/^# (.+)$/gm, '<h1>$1</h1>')
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/(^|[^*])\*(?!\*)(.+?)\*/g, '$1<em>$2</em>')
    .replace(/^- (.+)$/gm, '<li>$1</li>')
    .replace(/(<li>.*<\/li>)/gs, '<ul>$1</ul>')
    .replace(/\n/g, '<br/>')
}

function useTemplate(template: (typeof templates)[0]) {
  inputMessage.value = template.desc
  handleSend()
}

function autoGrowComposer(event?: Event) {
  const el =
    (event?.target as HTMLTextAreaElement | undefined) ||
    document.querySelector<HTMLTextAreaElement>('.composer-input textarea')
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.min(el.scrollHeight, 108)}px`
  el.style.overflowY = el.scrollHeight > 108 ? 'auto' : 'hidden'
}

async function handleSend() {
  const content = inputMessage.value.trim()
  if (!content || loading.value) return

  inputMessage.value = ''
  await nextTick()
  autoGrowComposer()
  scrollToBottom()

  await chatStore.sendMessage(content)
  scrollToBottom()
}

function viewItinerary(plan: Record<string, any>) {
  tripStore.setPlan(plan)
  router.push('/plan')
}

async function savePlan(msg: ChatMessage) {
  const plan = msg.itinerary?.plan
  if (!plan) {
    Message.warning('这份回复里没有可保存的结构化行程')
    return
  }
  savingId.value = msg.id
  try {
    const trip = await tripsApi.importPlan(plan)
    Message.success('已保存到「我的行程」')
    router.push(`/trips/${trip.id}`)
  } catch (error) {
    // 拦截器已提示
  } finally {
    savingId.value = ''
  }
}

function handleAction(action: string) {
  if (action.includes('修改') || action.includes('调整')) {
    inputMessage.value = '帮我调整一下行程，'
  } else if (action.includes('机票') || action.includes('酒店')) {
    Message.info('预订模块为演示数据，可在行程详情中查看建议')
  } else if (action.includes('导出')) {
    Message.info('请在行程详情页使用「导出行程」')
  } else if (action.includes('分享')) {
    Message.info('分享功能请在行程详情页操作')
  } else {
    inputMessage.value = action
    handleSend()
  }
}

async function clearHistory() {
  clearing.value = true
  try {
    await chatStore.clearHistory()
    Message.success('已清空对话记录')
  } catch (error) {
    // 拦截器已提示
  } finally {
    clearing.value = false
  }
}

function scrollToBottom() {
  nextTick(() => {
    if (chatContainer.value) {
      chatContainer.value.scrollTop = chatContainer.value.scrollHeight
    }
  })
}

watch(
  () => [
    messages.value.length,
    messages.value[messages.value.length - 1]?.content.length || 0,
    loading.value,
  ],
  () => scrollToBottom(),
)

onMounted(async () => {
  nextTick(autoGrowComposer)
  if (!localStorage.getItem(TOKEN_KEY)) return
  await chatStore.hydrate()
  scrollToBottom()
})
</script>

<style scoped>
.planner-page {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.planner-shell {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.container-inner {
  max-width: 980px;
  margin: 0 auto;
  width: 100%;
  padding: 0 24px;
}

.planner-header {
  border-bottom: 1px solid var(--travel-border);
  padding: 14px 0;
}

.planner-header .container-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.planner-title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.brand-mark {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  color: #fff;
  font-weight: 700;
  background: linear-gradient(135deg, #165dff, #14c9c9);
}

.planner-title h1 {
  font-size: 18px;
  margin: 0;
}

.planner-title p {
  margin: 2px 0 0;
  font-size: 12px;
  color: var(--travel-sub);
}

.header-actions {
  display: flex;
  gap: 8px;
}

.planner-body {
  flex: 1;
  overflow-y: auto;
  background: linear-gradient(180deg, #f7f9ff 0%, #ffffff 220px);
}

.welcome {
  padding: 40px 0 20px;
}

.welcome-hero {
  text-align: center;
  max-width: 640px;
  margin: 0 auto 28px;
}

.eyebrow {
  font-size: 11px;
  letter-spacing: 2px;
  color: #165dff;
  background: #e8f3ff;
  padding: 4px 10px;
  border-radius: 999px;
}

.welcome-hero h2 {
  font-size: 26px;
  margin: 16px 0 10px;
}

.welcome-hero p {
  color: var(--travel-sub);
  font-size: 14px;
  line-height: 1.8;
  margin: 0;
}

.template-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px;
}

.template-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px;
  text-align: left;
  background: #fff;
  border: 1px solid var(--travel-border);
  border-radius: 14px;
  cursor: pointer;
  transition: all 0.2s ease;
}

.template-card:hover {
  border-color: #165dff;
  box-shadow: 0 10px 24px rgba(22, 93, 255, 0.1);
  transform: translateY(-2px);
}

.template-icon {
  width: 44px;
  height: 44px;
  border-radius: 12px;
  display: grid;
  place-items: center;
  font-size: 22px;
  background: #f0f5ff;
  flex-shrink: 0;
}

.template-info {
  flex: 1;
  min-width: 0;
}

.template-title {
  font-weight: 600;
  margin-bottom: 4px;
}

.template-desc {
  font-size: 12px;
  color: var(--travel-sub);
  line-height: 1.5;
}

.template-go {
  color: var(--travel-sub);
}

.pipeline {
  display: flex;
  justify-content: center;
  gap: 10px;
  margin-top: 26px;
  flex-wrap: wrap;
}

.pipeline-step {
  font-size: 12px;
  color: #4e5969;
  padding: 6px 12px;
  border-radius: 999px;
  background: #f2f3f5;
}

.message-list {
  display: flex;
  flex-direction: column;
  gap: 20px;
  padding: 24px 0 28px;
}

.message {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}

.message.user {
  flex-direction: row-reverse;
}

.user-avatar {
  background: #165dff;
  color: #fff;
}

.bot-avatar {
  background: linear-gradient(135deg, #14c9c9, #165dff);
  color: #fff;
}

.message-content {
  max-width: 76%;
  min-width: 0;
}

.message.user .message-content {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}

.message-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  font-size: 12px;
}

.sender-name {
  font-weight: 600;
}

.message-time {
  color: var(--travel-sub);
}

.user-message {
  background: #165dff;
  color: #fff;
  padding: 12px 16px;
  border-radius: 16px 16px 4px 16px;
  line-height: 1.7;
  font-size: 14px;
  white-space: pre-wrap;
  word-break: break-word;
}

.ai-message {
  background: #f7f8fa;
  padding: 16px;
  border-radius: 16px 16px 16px 4px;
  min-width: 260px;
}

.weather-card {
  background: linear-gradient(135deg, #165dff, #14c9c9);
  color: #fff;
  padding: 14px 16px;
  border-radius: 12px;
  margin-bottom: 14px;
}

.weather-header {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  margin-bottom: 10px;
}

.weather-source {
  margin-left: auto;
  font-size: 11px;
  font-weight: 400;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.2);
}

.weather-days {
  display: flex;
  gap: 8px;
}

.weather-day {
  flex: 1;
  text-align: center;
}

.day-icon {
  font-size: 22px;
  margin: 4px 0;
}

.day-weather {
  font-size: 12px;
  opacity: 0.9;
}

.day-temp {
  font-size: 11px;
  opacity: 0.85;
}

.weather-tips {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid rgba(255, 255, 255, 0.25);
  font-size: 12px;
}

.itinerary-preview {
  background: #fff;
  border: 1px solid #e8f0ff;
  padding: 14px 16px;
  border-radius: 12px;
  margin-bottom: 14px;
}

.itinerary-header {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #165dff;
  font-weight: 600;
  margin-bottom: 8px;
}

.itinerary-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  font-size: 12px;
  color: var(--travel-sub);
  margin-bottom: 12px;
}

.itinerary-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.rag-trace {
  background: #f7fbff;
  border: 1px dashed #cfe0ff;
  border-radius: 10px;
  padding: 8px 12px;
  margin-bottom: 14px;
  font-size: 12px;
  color: #4e5969;
}

.rag-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  cursor: pointer;
  list-style: none;
}

.rag-summary::-webkit-details-marker {
  display: none;
}

.rag-title {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #165dff;
  font-weight: 600;
}

.rag-count {
  color: var(--travel-sub);
}

.rag-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 8px;
  color: var(--travel-sub);
}

.rag-spots {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.rag-spot {
  background: #fff;
  border-color: #dbe7ff;
}

.rag-score {
  margin-left: 4px;
  color: #86909c;
}

.rag-source {
  margin-left: 4px;
  padding: 0 4px;
  border-radius: 4px;
  background: #fff7e8;
  color: #d46b08;
  font-size: 11px;
  line-height: 16px;
}

.rag-guides {
  margin: 8px 0 0;
  padding-left: 16px;
  line-height: 1.7;
}

.rag-guides li {
  margin-bottom: 4px;
}

.rag-guides strong {
  margin-right: 6px;
  color: #1d2129;
}

.suggested-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
  flex-wrap: wrap;
}

.action-label {
  font-size: 12px;
  color: var(--travel-sub);
}

.action-tag {
  cursor: pointer;
}

.typing {
  display: flex;
  align-items: center;
  gap: 12px;
}

.typing-sub {
  font-size: 12px;
  color: var(--travel-sub);
  margin-top: 2px;
}

.input-area {
  border-top: 1px solid var(--travel-border);
  background: #fff;
  padding: 14px 0 18px;
}

.composer {
  border: 1px solid var(--travel-border);
  border-radius: 12px;
  padding: 6px 10px 8px;
  background: #fff;
  transition: border-color 0.2s ease;
}

.composer:focus-within {
  border-color: #165dff;
  box-shadow: 0 6px 18px rgba(22, 93, 255, 0.08);
}

.composer-input {
  border: none !important;
  box-shadow: none !important;
  background: transparent;
  padding: 2px 2px;
}

.composer-input :deep(.arco-textarea) {
  padding: 2px 0;
  line-height: 1.5;
  min-height: 24px !important;
  resize: none;
}

.composer-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 2px;
}

.composer-tip {
  font-size: 11px;
  color: var(--travel-sub);
}

@media (max-width: 768px) {
  .container-inner {
    padding: 0 16px;
  }

  .planner-header {
    padding: 10px 0;
  }

  .planner-header .container-inner {
    gap: 10px;
  }

  .planner-title {
    gap: 8px;
    min-width: 0;
  }

  .brand-mark {
    width: 32px;
    height: 32px;
    border-radius: 9px;
    font-size: 15px;
    flex-shrink: 0;
  }

  .planner-title h1 {
    font-size: 16px;
    line-height: 1.35;
  }

  .planner-title p {
    display: none;
  }

  .header-actions {
    gap: 6px;
    flex-shrink: 0;
  }

  .message-content {
    max-width: 82%;
  }

  .message {
    gap: 8px;
  }

  .message-avatar :deep(.arco-avatar) {
    width: 32px !important;
    height: 32px !important;
    font-size: 13px;
  }

  .message-list {
    gap: 16px;
    padding: 18px 0 20px;
  }

  .template-grid {
    grid-template-columns: 1fr;
  }

  .welcome {
    padding: 26px 0 14px;
  }

  .welcome-hero {
    margin-bottom: 20px;
  }

  .welcome-hero h2 {
    font-size: 22px;
    margin-top: 12px;
  }

  .welcome-hero p {
    font-size: 13px;
    line-height: 1.7;
  }

  .user-message {
    padding: 10px 12px;
    border-radius: 12px 12px 4px 12px;
    line-height: 1.6;
  }

  .ai-message {
    min-width: 0;
    padding: 12px;
    border-radius: 12px 12px 12px 4px;
  }

  .weather-card {
    padding: 12px;
  }

  .weather-days {
    overflow-x: auto;
    padding-bottom: 2px;
  }

  .weather-day {
    flex: 0 0 52px;
  }

  .itinerary-preview {
    padding: 12px;
  }

  .rag-trace {
    padding: 8px 10px;
  }

  .rag-summary {
    flex-direction: column;
    align-items: flex-start;
    gap: 2px;
  }

  .rag-count {
    font-size: 11px;
  }

  .input-area {
    padding: 10px 0 calc(12px + env(safe-area-inset-bottom));
  }

  .composer {
    border-radius: 14px;
    padding: 6px 10px;
  }

  .composer-input :deep(.arco-textarea) {
    font-size: 16px;
    line-height: 1.45;
  }

  .composer-tip {
    display: none;
  }

  .composer-actions {
    justify-content: flex-end;
  }
}

@media (max-width: 480px) {
  .planner-title h1 {
    font-size: 15px;
  }

  .action-text {
    display: none;
  }

  .message-content {
    max-width: 80%;
  }

  .template-card {
    padding: 12px;
    gap: 10px;
  }

  .template-icon {
    width: 38px;
    height: 38px;
    font-size: 18px;
  }

  .pipeline {
    gap: 6px;
    margin-top: 18px;
  }

  .pipeline-step {
    padding: 5px 9px;
    font-size: 11px;
  }
}
</style>
