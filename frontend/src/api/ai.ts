import { readEventStream } from '@/utils/sse'
import type { ChatMessage, ChatMeta, ChatSession, DailyPick, LookAdjustment, Recommendation, StreamHandlers } from '@/types/ai'
import { request } from './http'

export function fetchDailyPick(city: string, occasion: string, signal: AbortSignal) {
  return request<DailyPick>({ url: '/recommendations/today', method: 'GET', params: { city, occasion }, signal })
}

function userIdHeader(): Record<string, string> {
  const token = localStorage.getItem('qj.token')
  return token ? { Authorization: `Bearer ${token}` } : {}
}

export async function fetchChatSessions(): Promise<ChatSession[]> {
  const response = await fetch('/api/ai/sessions', { headers: userIdHeader() })
  const body = await response.json()
  if (body.code !== 0) {
    throw new Error(body.msg ?? body.message ?? '会话列表加载失败')
  }
  return body.data as ChatSession[]
}

export async function fetchChatMessages(sessionId: number): Promise<ChatMessage[]> {
  const response = await fetch(`/api/ai/sessions/${sessionId}/messages`, { headers: userIdHeader() })
  const body = await response.json()
  if (body.code !== 0) {
    throw new Error(body.msg ?? body.message ?? '历史消息加载失败')
  }
  return (body.data as ChatMessage[]).map((message) => ({
    ...message,
    id: message.id ?? `${sessionId}-${Math.random()}`,
  }))
}

export async function removeChatSession(sessionId: number): Promise<void> {
  const response = await fetch(`/api/ai/sessions/${sessionId}`, { method: 'DELETE', headers: userIdHeader() })
  const body = await response.json()
  if (!response.ok || body.code !== 0) throw new Error(body.msg ?? body.message ?? '删除会话失败')
}

export interface AiStatus {
  provider: string
  remote: boolean
  tools: string[]
  knowledgeChunks: number
}

export async function fetchAiStatus(): Promise<AiStatus> {
  const response = await fetch('/api/ai/status', { headers: userIdHeader() })
  const body = await response.json()
  if (body.code !== 0) {
    throw new Error(body.msg ?? body.message ?? 'AI 状态获取失败')
  }
  return body.data as AiStatus
}

/** 查看造型板与实际试穿分开统计，保存不覆盖之前的试穿。 */
export async function adoptRecommendation(id: number, action: 'TRY_ON' | 'SAVE' | 'VIEW', clothingId?: number): Promise<void> {
  const response = await fetch(`/api/recommendations/${id}/adopt`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...userIdHeader() },
    body: JSON.stringify({ action, clothingId }),
  })
  const body = await response.json()
  if (body.code !== 0) {
    throw new Error(body.msg ?? body.message ?? '记录采纳失败')
  }
}

/** 重命名会话 */
export async function renameChatSession(id: number, title: string): Promise<void> {
  const response = await fetch(`/api/ai/sessions/${id}`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json', ...userIdHeader() },
    body: JSON.stringify({ title }),
  })
  const body = await response.json()
  if (body.code !== 0) {
    throw new Error(body.msg ?? body.message ?? '重命名失败')
  }
}

export interface StreamChatPayload {
  message: string
  adjustment?: LookAdjustment
  sessionId?: number
  scene?: string
  offline?: boolean
  requestId?: string
}

export async function cancelChatTurn(id: string, authorization: string | null): Promise<void> {
  if (!authorization) return
  await fetch("/api/ai/requests/" + id, {
    method: "DELETE", headers: { Authorization: "Bearer " + authorization }, keepalive: true,
  })
}

/**
 * 用 fetch + ReadableStream 消费 SSE。
 * EventSource 只支持 GET，而对话需要携带较长的中文消息体，因此走 POST 流式读取。
 */
export async function streamChat(
  payload: StreamChatPayload,
  handlers: StreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  const response = await fetch('/api/ai/chat/stream', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...userIdHeader() },
    body: JSON.stringify(payload),
    signal,
  })

  if (!response.ok || !response.headers.get('content-type')?.includes('text/event-stream') || !response.body) {
    let detail = ''
    if (response.headers.get('content-type')?.includes('json')) {
      const error = await response.json().catch(() => undefined)
      detail = error?.msg ?? error?.message ?? ''
    }
    throw new Error(detail || `AI 服务返回 ${response.status}，请稍后重试`)
  }

  await readEventStream(response.body, (event, raw) => {
    if (!['meta', 'status', 'delta', 'recommendation', 'done', 'error'].includes(event)) return false
    let value: Record<string, unknown>
    try {
      value = JSON.parse(raw) as Record<string, unknown>
      if (!value || typeof value !== 'object') throw new Error()
    } catch {
      throw new Error('AI 响应事件格式不正确，请重试')
    }
    switch (event) {
      case 'meta':
        if (typeof value.sessionId !== 'number' || typeof value.provider !== 'string') break
        handlers.onMeta?.(value as unknown as ChatMeta)
        return false
      case 'status':
        if (typeof value.phase !== 'string' || typeof value.text !== 'string') break
        handlers.onStatus?.({ phase: value.phase, text: value.text })
        return false
      case 'delta':
        if (typeof value.text !== 'string') break
        handlers.onDelta?.(value.text)
        return false
      case 'recommendation': {
        const recommendation = value.recommendation as Recommendation | undefined
        if (!recommendation || !Array.isArray(recommendation.items)) break
        if (recommendation.items.length) handlers.onRecommendation?.(recommendation)
        return false
      }
      case 'done':
        if (typeof value.sessionId !== 'number' || typeof value.messageId !== 'number' || !Array.isArray(value.tools)) break
        handlers.onDone?.(value as unknown as Parameters<NonNullable<StreamHandlers['onDone']>>[0])
        return true
      case 'error': {
        const message = typeof value.message === 'string' ? value.message : 'AI 生成失败，请重试'
        if (!handlers.onError) throw new Error(message)
        handlers.onError(message)
        return true
      }
    }
    throw new Error('AI 响应缺少必要字段，请重试')
  })
}
