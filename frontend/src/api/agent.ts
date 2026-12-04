/**
 * Agent 对话 API
 */
import { API_BASE, request, TOKEN_KEY } from './index'
import type { AgentResponse, ChatHistory } from '@/types'

export interface AgentMessageRequest {
  message: string
  context?: Record<string, any>
}

export interface AgentStreamHandlers {
  onDelta?: (text: string) => void
  onStatus?: (stage: string) => void
}

function parseEventBlock(block: string): { event: string; data: string } {
  let event = 'message'
  const dataLines: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  return { event, data: dataLines.join('\n') }
}

async function readError(response: Response): Promise<string> {
  try {
    const payload = await response.json()
    const detail = payload?.detail ?? payload?.message
    if (typeof detail === 'string' && detail) return detail
  } catch (error) {
    // 非 JSON 错误响应
  }
  if (response.status === 401) return '登录状态已失效，请重新登录'
  return `请求失败（HTTP ${response.status}）`
}

export const agentApi = {
  /**
   * 发送消息给 Agent（非流式，保留兼容）
   */
  chat: (data: AgentMessageRequest) =>
    request.post<AgentResponse>('/api/v1/agent/chat', data),

  /**
   * 发送消息并消费 SSE 流。
   * delta 事件逐段返回正文，done 事件返回完整元数据。
   */
  async chatStream(
    data: AgentMessageRequest,
    handlers: AgentStreamHandlers = {},
  ): Promise<AgentResponse> {
    const token = localStorage.getItem(TOKEN_KEY)
    const response = await fetch(`${API_BASE}/api/v1/agent/chat/stream`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: JSON.stringify(data),
    })

    if (!response.ok) {
      if (response.status === 401) {
        localStorage.removeItem(TOKEN_KEY)
        window.dispatchEvent(new CustomEvent('travelai:unauthorized'))
      }
      throw new Error(await readError(response))
    }
    if (!response.body) {
      throw new Error('当前浏览器不支持流式响应')
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''
    let finalResponse: AgentResponse | null = null
    let errorMessage = ''

    const handleBlock = (block: string) => {
      const { event, data } = parseEventBlock(block)
      if (!data) return
      let payload: any
      try {
        payload = JSON.parse(data)
      } catch (error) {
        return
      }
      if (event === 'delta') {
        const text = typeof payload?.text === 'string' ? payload.text : ''
        if (text) handlers.onDelta?.(text)
      } else if (event === 'status') {
        const stage = typeof payload?.stage === 'string' ? payload.stage : ''
        if (stage) handlers.onStatus?.(stage)
      } else if (event === 'done') {
        finalResponse = payload as AgentResponse
      } else if (event === 'error') {
        errorMessage = typeof payload?.message === 'string' ? payload.message : 'AI 生成失败'
      }
    }

    try {
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n')
        let boundary = buffer.indexOf('\n\n')
        while (boundary >= 0) {
          const block = buffer.slice(0, boundary)
          buffer = buffer.slice(boundary + 2)
          if (block.trim()) handleBlock(block)
          boundary = buffer.indexOf('\n\n')
        }
      }
      buffer += decoder.decode().replace(/\r\n/g, '\n')
      if (buffer.trim()) handleBlock(buffer)
    } finally {
      reader.releaseLock()
    }

    if (errorMessage) throw new Error(errorMessage)
    if (!finalResponse) throw new Error('流式响应未完成，请稍后重试')
    return finalResponse as AgentResponse
  },

  /**
   * 获取对话历史
   */
  getHistory: (params?: { limit?: number; offset?: number }) =>
    request.get<ChatHistory>('/api/v1/agent/history', params),

  /**
   * 清除对话历史
   */
  clearHistory: () => request.delete<{ message: string }>('/api/v1/agent/history'),
}

export type { AgentResponse, ChatHistory }
