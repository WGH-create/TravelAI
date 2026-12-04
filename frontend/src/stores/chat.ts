import { ref } from 'vue'
import { defineStore } from 'pinia'
import { Message } from '@arco-design/web-vue'
import { agentApi } from '@/api/agent'
import type { AgentResponse, ChatMessage, WeatherInfo } from '@/types'

const HISTORY_LIMIT = 20

const stages = [
  '解析旅行需求',
  'RAG 检索景点知识库',
  '查询目的地天气',
  '生成每日行程',
  '优化景点游览路线',
]

function messageId(prefix: string) {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function fromHistory(item: ChatMessage): ChatMessage {
  return {
    ...item,
    weather_info: item.metadata?.weather_info || item.weather_info || null,
    itinerary: item.metadata?.itinerary || item.itinerary || null,
    suggested_actions: item.metadata?.suggested_actions || item.suggested_actions || [],
    rag: item.metadata?.rag || item.rag || null,
  }
}

function fromResponse(response: AgentResponse): ChatMessage {
  return {
    id: messageId('assistant'),
    role: 'assistant',
    content: response.message,
    timestamp: new Date().toISOString(),
    weather_info: (response.weather_info as WeatherInfo) || null,
    itinerary: response.itinerary || null,
    suggested_actions: response.suggested_actions || [],
    rag: response.rag || null,
  }
}

export const useChatStore = defineStore('chat', () => {
  const messages = ref<ChatMessage[]>([])
  const loading = ref(false)
  const streaming = ref(false)
  const hydrating = ref(false)
  const hydrated = ref(false)
  const currentStage = ref('解析需求 → 检索景点 → 生成行程')

  let stageTimer: number | undefined
  let revision = 0
  let session = 0

  function startStages() {
    let index = 0
    currentStage.value = stages[index]
    stopStages()
    stageTimer = window.setInterval(() => {
      index = (index + 1) % stages.length
      currentStage.value = stages[index]
    }, 2600)
  }

  function stopStages() {
    if (stageTimer) {
      window.clearInterval(stageTimer)
      stageTimer = undefined
    }
  }

  /**
   * 首次进入聊天页时从后端恢复历史。
   * 如果请求还在进行，或期间用户已经发了新消息，就不覆盖当前消息。
   */
  async function hydrate() {
    if (hydrated.value || hydrating.value || loading.value) return
    hydrating.value = true
    const snapshot = revision
    try {
      const history = await agentApi.getHistory({ limit: HISTORY_LIMIT })
      if (snapshot === revision && !loading.value) {
        messages.value = history.messages.map(fromHistory)
      }
      hydrated.value = true
    } catch (error) {
      // 历史接口失败不阻塞聊天，下次进入页面会重试
    } finally {
      hydrating.value = false
    }
  }

  /**
   * 发送消息。请求生命周期属于全局 store，不随聊天页卸载而中断，
   * 因此切到首页、个人中心再回来时，回复仍会追加到同一条会话里。
   */
  async function sendMessage(content: string) {
    const text = content.trim()
    if (!text || loading.value) return

    const conversation = messages.value.slice(-8).map((item) => ({
      role: item.role,
      content: item.content,
    }))
    const runSession = session
    revision += 1
    hydrated.value = true

    messages.value.push({
      id: messageId('user'),
      role: 'user',
      content: text,
      timestamp: new Date().toISOString(),
    })

    loading.value = true
    streaming.value = false
    startStages()

    let streamMessage: ChatMessage | null = null
    const ensureStreamMessage = () => {
      if (!streamMessage) {
        streamMessage = {
          id: messageId('assistant'),
          role: 'assistant',
          content: '',
          timestamp: new Date().toISOString(),
          weather_info: null,
          itinerary: null,
          suggested_actions: [],
          rag: null,
        }
        messages.value.push(streamMessage)
        streaming.value = true
        stopStages()
      }
      return streamMessage
    }

    try {
      const response = await agentApi.chatStream(
        {
          message: text,
          context: { conversation },
        },
        {
          onDelta: (chunk) => {
            if (runSession !== session || !chunk) return
            ensureStreamMessage().content += chunk
          },
          onStatus: (stage) => {
            if (runSession !== session || !stage) return
            stopStages()
            currentStage.value = stage
          },
        },
      )
      if (runSession !== session) return

      const finalMessage = fromResponse(response)
      const target = streamMessage as ChatMessage | null
      if (target) {
        Object.assign(target, finalMessage, {
          id: target.id,
          timestamp: target.timestamp,
          content: finalMessage.content || target.content,
        })
      } else {
        messages.value.push(finalMessage)
      }
    } catch (error) {
      if (runSession === session) {
        Message.error(error instanceof Error ? error.message : 'AI 生成失败，请稍后重试')
      }
    } finally {
      if (runSession === session) {
        loading.value = false
        streaming.value = false
        stopStages()
      }
    }
  }

  async function clearHistory() {
    await agentApi.clearHistory()
    revision += 1
    messages.value = []
    hydrated.value = true
  }

  function reset() {
    session += 1
    revision += 1
    messages.value = []
    loading.value = false
    streaming.value = false
    hydrated.value = false
    hydrating.value = false
    stopStages()
  }

  return {
    messages,
    loading,
    streaming,
    hydrating,
    hydrated,
    currentStage,
    hydrate,
    sendMessage,
    clearHistory,
    reset,
  }
})
