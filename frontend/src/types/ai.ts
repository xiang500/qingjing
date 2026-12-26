/** AI 对话相关的类型定义 */

export interface RecommendationItem {
  id: number
  name: string
  category: string
  categoryLabel: string
  color?: string
  colorHex?: string
  imageUrl?: string
  wearCount?: number
  favorite?: boolean
  createdAt?: string
}

export interface Recommendation {
  name: string
  occasion?: string
  score?: number
  reason?: string
  items: RecommendationItem[]
  /** 后端落库的推荐记录 ID，用于统计采纳率 */
  recommendationId?: number
  lockedIds?: number[]
  city?: string
  adjustmentSource?: 'online' | 'local'
}

/** 单品来源、锁定范围和自然语言偏好分开发送。 */
export interface LookAdjustment {
  itemIds: number[]
  lockedIds: number[]
  preference: string
  occasion?: string
  city?: string
}

export interface DailyPick {
  date: string
  city: string
  cities: string[]
  occasion: string
  temperature: number
  condition?: string
  estimated: boolean
  message: string
  recommendation?: Recommendation | null
}

export type ChatRole = 'user' | 'assistant'

export interface ChatMessage {
  id: number | string
  role: ChatRole
  content: string
  recommendation?: Recommendation
  streaming?: boolean
}

export interface ChatSession {
  id: number
  title: string
  scene?: string
  updatedAt?: string
}

export interface ThinkingStep {
  phase: string
  text: string
}

export interface ChatMeta {
  sessionId: number
  provider: string
  tools: string[]
  knowledgeChunks?: number
}

export interface StreamHandlers {
  onMeta?: (meta: ChatMeta) => void
  onStatus?: (step: ThinkingStep) => void
  onDelta?: (text: string) => void
  onRecommendation?: (recommendation: Recommendation) => void
  onDone?: (payload: { sessionId: number; messageId: number; tools: string[] }) => void
  onError?: (message: string) => void
}
