import { computed, reactive, ref } from 'vue'
import { defineStore } from 'pinia'
import { cancelChatTurn, fetchAiStatus, fetchChatMessages, fetchChatSessions, renameChatSession, streamChat } from '@/api/ai'
import type { ChatMessage, ChatSession, LookAdjustment, ThinkingStep } from '@/types/ai'

function token(): string | null {
  try {
    return window.localStorage.getItem('qj.token')
  } catch {
    return null
  }
}

function randomId(): string | undefined {
  if (!globalThis.crypto?.getRandomValues) return undefined
  const bytes = globalThis.crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}

export const useAssistantStore = defineStore('assistant', () => {
  const messages = ref<ChatMessage[]>([])
  const sessions = ref<ChatSession[]>([])
  const sessionId = ref<number | undefined>()
  const steps = ref<ThinkingStep[]>([])
  const provider = ref('')
  const sending = ref(false)
  const loadingHistory = ref(false)
  const error = ref('')
  let active: { cancel: AbortController, message: ChatMessage, requestId?: string, authorization: string | null } | null = null
  let messageSequence = 0
  let historySequence = 0
  let sessionsSequence = 0
  let statusSequence = 0
  let accountGeneration = 0
  let lastAdjustment: LookAdjustment | undefined

  const hasMessages = computed(() => messages.value.length > 0)
  const lastUserMessage = computed(() => {
    for (let i = messages.value.length - 1; i >= 0; i--) {
      if (messages.value[i].role === 'user') return messages.value[i].content
    }
    return ''
  })

  async function loadStatus() {
    const auth = token()
    if (!auth) return
    const seq = ++statusSequence
    try {
      const status = await fetchAiStatus()
      if (seq === statusSequence && token() === auth && !active) provider.value = status.provider
    } catch { /* The next response also announces its provider. */ }
  }

  async function loadSessions() {
    const auth = token()
    const seq = ++sessionsSequence
    if (!auth) {
      sessions.value = []
      return
    }
    try {
      const list = await fetchChatSessions()
      if (seq === sessionsSequence && token() === auth) sessions.value = list
    } catch { /* Keep the current list if refreshing fails. */ }
  }

  async function openSession(id: number) {
    stop(false)
    lastAdjustment = undefined
    const seq = ++historySequence
    sessionId.value = id
    loadingHistory.value = true
    messages.value = []
    steps.value = []
    error.value = ''
    try {
      const history = await fetchChatMessages(id)
      if (historySequence === seq) messages.value = history
    } catch (err) {
      if (historySequence === seq) error.value = err instanceof Error ? err.message : '历史消息加载失败'
    } finally {
      if (historySequence === seq) loadingHistory.value = false
    }
  }

  function newSession() {
    stop(false)
    lastAdjustment = undefined
    historySequence++
    loadingHistory.value = false
    sessionId.value = undefined
    messages.value = []
    steps.value = []
    error.value = ''
  }

  async function send(text: string, offline = false, adjustment?: LookAdjustment) {
    const question = text.trim()
    if (!question || sending.value || loadingHistory.value) return
    lastAdjustment = adjustment
    error.value = ''
    steps.value = []
    statusSequence++

    const userMessage: ChatMessage = { id: `u-${++messageSequence}`, role: 'user', content: question }
    const assistantMessage = reactive<ChatMessage>({
      id: `a-${++messageSequence}`, role: 'assistant', content: '', streaming: true,
    })
    messages.value.push(userMessage, assistantMessage)
    const turn = { cancel: new AbortController(), message: assistantMessage,
      requestId: globalThis.crypto?.randomUUID?.() ?? randomId(), authorization: token() }
    active = turn
    sending.value = true
    const current = () => active === turn

    function showError(message: string) {
      if (!current()) return
      error.value = message
      assistantMessage.streaming = false
      if (!assistantMessage.content) assistantMessage.content = '这次没能完成回答。你可以重试。'
    }

    try {
      await streamChat(
        { message: question, sessionId: sessionId.value, scene: 'WARDROBE', requestId: turn.requestId,
          adjustment, ...(offline && { offline: true }) },
        {
          onMeta: (meta) => {
            if (!current()) return
            sessionId.value = meta.sessionId
            provider.value = meta.provider
          },
          onStatus: (step) => {
            if (current() && !steps.value.some(item => item.phase === step.phase)) steps.value.push(step)
          },
          onDelta: (delta) => {
            if (current()) assistantMessage.content += delta
          },
          onRecommendation: (recommendation) => {
            if (current()) assistantMessage.recommendation = recommendation
          },
          onError: showError,
          onDone: () => {
            if (!current()) return
            assistantMessage.streaming = false
            void loadSessions()
          },
        },
        turn.cancel.signal,
      )
    } catch (err) {
      if (!turn.cancel.signal.aborted) showError(err instanceof Error ? err.message : '生成失败，请稍后重试')
    } finally {
      if (current()) {
        assistantMessage.streaming = false
        active = null
        sending.value = false
      }
    }
  }

  function stop(showNotice = true) {
    const turn = active
    if (!turn) return
    active = null
    sending.value = false
    turn.message.streaming = false
    if (showNotice) turn.message.content += (turn.message.content ? '\n\n' : '') + '（已停止生成）'
    turn.cancel.abort()
    if (turn.requestId) void cancelChatTurn(turn.requestId, turn.authorization).catch(() => {})
  }

  async function retry(offline = false) {
    if (lastUserMessage.value && !sending.value) await send(lastUserMessage.value, offline, lastAdjustment)
  }

  async function renameSession(id: number, title: string) {
    const generation = accountGeneration
    await renameChatSession(id, title)
    if (generation !== accountGeneration) return
    const session = sessions.value.find(item => item.id === id)
    if (session) session.title = title
  }

  function reset() {
    newSession()
    accountGeneration++
    sessionsSequence++
    statusSequence++
    sessions.value = []
    provider.value = ''
  }

  return {
    messages, sessions, sessionId, steps, provider, sending, loadingHistory, error, hasMessages, lastUserMessage,
    loadStatus, loadSessions, openSession, newSession, send, stop, retry, renameSession, reset,
  }
})
