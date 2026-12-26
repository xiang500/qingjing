<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute } from 'vue-router'
import { useAssistantStore } from '@/stores/assistant'
import { useThemeStore } from '@/stores/theme'
import { useAuthStore } from '@/stores/auth'
import ThinkingTrace from '@/components/ai/ThinkingTrace.vue'
import RecommendationCard from '@/components/ai/RecommendationCard.vue'
import type { ChatSession, LookAdjustment } from '@/types/ai'

const store = useAssistantStore()
const auth = useAuthStore()
const { messages, sessions, steps, provider, sending, loadingHistory, error, hasMessages } = storeToRefs(store)
const theme = useThemeStore()
const route = useRoute()

const draft = ref('')
const archiveCollapsed = ref(false)
const scroller = ref<HTMLElement | null>(null)

const suggestions = [
  '今天通勤 12℃，帮我配一套能直接穿的',
  '周末约会想穿得温柔一点',
  '帮我看看衣橱利用率，哪些单品该重新上场',
  '我 165cm、A 型身材，怎么穿更显高？',
]

/** 输入框占位：跟着当前季节的光线换一句问法 */
const SEASON_PLACEHOLDERS = {
  spring: '问问春日通勤怎么叠穿…',
  summer: '问问正午出门怎么穿得凉快…',
  autumn: '问问秋日通勤怎么叠穿…',
  winter: '问问雪天通勤怎么穿得暖…',
} as const

const placeholder = computed(() => SEASON_PLACEHOLDERS[theme.meta.key])

const isOffline = () => provider.value.includes('本地')

async function scrollToBottom() {
  await nextTick()
  const element = scroller.value
  if (element) {
    element.scrollTo({ top: element.scrollHeight, behavior: sending.value ? 'auto' : 'smooth' })
  }
}

watch(
  () => {
    const last = messages.value.at(-1)
    return [messages.value.length, last?.content.length, last?.recommendation, steps.value.length, error.value] as const
  },
  ([count], [previousCount]) => {
    // 更新 DOM 前判断是否还在底部，避免流式回复把正在翻看的消息顶走。
    const el = scroller.value
    if (el && count === previousCount && el.scrollHeight - el.clientHeight - el.scrollTop > 48) return
    void scrollToBottom()
  },
)

async function submit(text?: string, adjustment?: LookAdjustment) {
  const content = (text ?? draft.value).trim()
  if (!content || sending.value || loadingHistory.value) {
    return
  }
  if (!auth.isLoggedIn) {
    ElMessage.info('请先在右上角登录，登录后 AI 才能读取你的衣橱')
    return
  }
  if (text == null) draft.value = ''
  await store.send(content, false, adjustment)
}

function useSuggestion(text: string) {
  void submit(text)
}

function handleKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault()
    void submit()
  }
}

function startNewChat() {
  store.newSession()
  draft.value = ''
}

/** 重命名历史会话 */
async function renameSession(session: ChatSession) {
  try {
    const { value } = await ElMessageBox.prompt('新的会话名称', '重命名会话', {
      inputValue: session.title,
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputPattern: /\S+/,
      inputErrorMessage: '名称不能为空',
    })
    await store.renameSession(session.id, value.trim())
    ElMessage.success('会话已重命名')
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(err instanceof Error ? err.message : '重命名失败')
    }
  }
}

function retry(offline = false) {
  void store.retry(offline)
}

onBeforeUnmount(() => store.stop())

onMounted(async () => {
  void store.loadStatus()
  await store.loadSessions()
  if (route.name !== 'assistant') return
  const presetSession = route.query.session
  if (typeof presetSession === 'string' && Number(presetSession) > 0) {
    await store.openSession(Number(presetSession))
    return
  }
  const preset = route.query.q
  if (typeof preset === 'string' && preset.trim()) {
    await submit(preset)
  }
})
</script>

<template>
  <div class="flex min-h-0 min-w-0 flex-1 gap-4">
    <aside
      v-show="!archiveCollapsed"
      id="advisor-archive"
      class="glass hidden min-h-0 w-56 shrink-0 flex-col lg:flex xl:w-60"
    >
      <header class="flex min-h-16 shrink-0 items-center justify-between border-b border-ink-700/40 px-4">
        <h2 class="display text-lg text-mist-100">会话档案</h2>
        <span class="text-xs text-mist-400 tabular-nums">{{ sessions.length }} 个会话</span>
      </header>

      <div class="min-h-0 flex-1 overflow-y-auto overscroll-contain p-2">
        <ul class="space-y-1">
          <li v-for="session in sessions" :key="session.id" class="group relative">
            <button
              type="button"
              class="flex w-full items-center gap-2 rounded-[var(--radius-sm)] border py-2 pl-3 pr-8 text-left transition duration-200"
              :class="
                session.id === store.sessionId
                  ? 'border-gold-300/35 bg-gold-300/12 text-mist-100'
                  : 'border-transparent text-mist-300 hover:border-ink-700/50 hover:bg-gold-300/8 hover:text-mist-100'
              "
              :aria-current="session.id === store.sessionId ? 'true' : undefined"
              @click="store.openSession(session.id)"
            >
              <span
                class="size-1.5 shrink-0 rounded-full"
                :class="session.id === store.sessionId ? 'bg-gold-300' : 'bg-mist-500/50'"
              />
              <span class="min-w-0 flex-1 truncate text-xs">{{ session.title }}</span>
            </button>
            <button
              type="button"
              class="absolute right-2 top-1/2 grid size-6 -translate-y-1/2 place-items-center rounded-full text-mist-500 opacity-50 transition duration-200 hover:text-gold-200 focus-visible:opacity-100 group-hover:opacity-100"
              title="重命名会话"
              aria-label="重命名会话"
              @click.stop="renameSession(session)"
            >
              <svg class="size-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
                <path d="M4 20h4l10.5-10.5a2.1 2.1 0 0 0-3-3L5 17v3Z" stroke-linecap="round" stroke-linejoin="round" />
                <path d="m13.5 6.5 3 3" stroke-linecap="round" />
              </svg>
            </button>
          </li>
        </ul>

        <p v-if="sessions.length === 0" class="px-2 py-4 text-[11px] leading-relaxed text-mist-500">
          还没有历史会话。问出第一句，这里会自动留下记录。
        </p>
      </div>

      <div class="shrink-0 border-t border-ink-700/40 px-4 py-3">
        <p class="flex items-center gap-2 text-[10px] tracking-[0.16em] text-mist-500">
          <span class="size-1 rounded-full bg-gold-300/80" />
          {{ theme.meta.label }} · {{ theme.meta.light }}
        </p>
      </div>
    </aside>

    <section class="glass flex min-h-0 min-w-0 flex-1 flex-col" aria-labelledby="advisor-title">
      <header class="flex min-h-14 shrink-0 items-center gap-2 border-b border-ink-700/40 px-3 sm:min-h-16 sm:gap-3 sm:px-5">
        <button
          type="button"
          class="hidden size-9 shrink-0 place-items-center rounded-lg text-mist-300 hover:bg-gold-300/10 hover:text-gold-200 lg:grid"
          aria-controls="advisor-archive"
          :aria-expanded="!archiveCollapsed"
          :aria-label="archiveCollapsed ? '展开会话档案' : '收起会话档案'"
          :title="archiveCollapsed ? '展开会话档案' : '收起会话档案'"
          @click="archiveCollapsed = !archiveCollapsed"
        >
          <svg class="size-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
            <rect x="3" y="4" width="18" height="16" rx="3" />
            <path d="M9 4v16" />
            <path :d="archiveCollapsed ? 'm13 9 3 3-3 3' : 'm17 9-3 3 3 3'" />
          </svg>
        </button>
        <h1 id="advisor-title" class="display shrink-0 text-lg text-mist-100 sm:text-[1.35rem]">轻境穿搭顾问</h1>
        <span class="hidden min-w-0 items-center gap-1.5 text-xs text-mist-300 sm:flex" :title="provider">
          <span class="size-1.5 shrink-0 rounded-full" :class="provider ? 'bg-gold-300' : 'bg-mist-500/50'" />
          <span class="truncate">{{ provider || '正在接入模型…' }}</span>
        </span>
        <span class="ml-auto hidden shrink-0 text-xs text-mist-400 tabular-nums md:block">{{ messages.length }} 条消息</span>
        <button type="button" class="btn-primary ml-auto shrink-0 px-3 py-2 md:ml-0 md:px-4" @click="startNewChat">
          <svg class="size-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path d="M12 5v14M5 12h14" stroke-linecap="round" />
          </svg>
          新建会话
        </button>
      </header>

      <div
        ref="scroller"
        role="region"
        aria-label="对话消息"
        tabindex="0"
        class="min-h-0 flex-1 overflow-y-auto overscroll-contain px-3 py-4 sm:px-5 sm:py-5"
      >
        <!-- 空状态：季节宣言 + 快捷提问 -->
        <div v-if="!hasMessages" class="flex min-h-full flex-col items-center justify-center gap-6 py-4">
          <div class="max-w-xl text-center">
            <div class="flex justify-center">
              <span class="eyebrow">AI Stylist</span>
            </div>
            <h3 class="display mt-4 text-[1.7rem] leading-[1.35] text-mist-100 sm:text-[2rem]">
              今天穿什么，<span class="accent-text">我帮你算</span>
            </h3>
            <p class="mx-auto mt-3 max-w-md text-[13px] leading-[1.9] text-mist-400">
              先看天气、再翻你的{{ theme.meta.name }}衣橱，最后给出一套今天能直接穿的搭配。
              没有配置大模型 Key 时，本地策略引擎会跑同一套工具流程。
            </p>
          </div>

          <div class="grid w-full max-w-xl gap-3 sm:grid-cols-2">
            <button
              v-for="(item, index) in suggestions"
              :key="item"
              type="button"
              class="glass-soft group flex items-start gap-3 border border-transparent px-4 py-3 text-left transition duration-200 hover:-translate-y-0.5 hover:border-gold-300/35"
              @click="useSuggestion(item)"
            >
              <span
                class="mt-1 grid size-6 shrink-0 place-items-center rounded-full border border-gold-300/30 bg-gold-300/10 text-[10px] font-medium text-gold-200"
              >
                {{ String(index + 1).padStart(2, '0') }}
              </span>
              <span
                class="text-xs leading-relaxed text-mist-300 transition-colors duration-200 group-hover:text-mist-100"
              >
                {{ item }}
              </span>
            </button>
          </div>
        </div>

        <!-- 消息流 -->
        <div v-else class="space-y-4 sm:space-y-5">
          <template v-for="message in messages" :key="message.id">
            <div v-if="message.role === 'user'" class="flex justify-end">
              <div
                class="max-w-[90%] [overflow-wrap:anywhere] sm:max-w-[85%] rounded-[var(--radius-md)] rounded-br-[var(--radius-xs)] border border-gold-300/30 bg-gold-300/15 px-4 py-3 text-sm leading-relaxed text-mist-100 sm:text-[15px]"
              >
                {{ message.content }}
              </div>
            </div>

            <div v-else class="flex gap-2 sm:gap-3">
              <span
                class="display mt-1 hidden size-7 sm:grid shrink-0 place-items-center rounded-full border border-gold-300/30 bg-gold-300/10 text-[11px] text-gold-200"
              >
                轻
              </span>
              <div class="min-w-0 flex-1 space-y-2">
                <ThinkingTrace
                  v-if="steps.length && message === messages.at(-1)"
                  :steps="steps"
                  :active="message.streaming === true"
                />

                <div
                  v-if="message.content"
                  class="glass-soft whitespace-pre-wrap rounded-tl-[var(--radius-xs)] px-3 py-3 text-[15px] leading-[1.8] text-mist-100 [overflow-wrap:anywhere] sm:px-4 sm:text-base sm:leading-[1.8]"
                >{{ message.content }}<span
                  v-if="message.streaming"
                  class="ml-1 inline-block h-3.5 w-[2px] translate-y-0.5 animate-pulse rounded-full bg-gold-300 align-middle"
                /></div>

                <div
                  v-else-if="message.streaming"
                  class="glass-soft flex items-center gap-2 rounded-tl-[var(--radius-xs)] px-4 py-3 text-xs text-mist-500"
                >
                  <span class="size-1.5 animate-pulse rounded-full bg-gold-300" />
                  正在组织搭配…
                </div>

                <RecommendationCard
                  v-if="message.recommendation"
                  :recommendation="message.recommendation"
                  :busy="sending || loadingHistory"
                  @adjust="submit"
                  @retry="submit('换一套思路，给我另一个搭配')"
                />
              </div>
            </div>
          </template>

          <div
            v-if="error"
            class="flex flex-wrap items-start justify-between gap-3 rounded-[var(--radius-md)] border border-rose-400/30 bg-rose-400/10 px-4 py-3 text-xs leading-relaxed text-mist-200"
          >
            <span class="flex min-w-0 basis-full items-start gap-2 [overflow-wrap:anywhere] sm:flex-1">
              <svg
                class="mt-1 size-4 shrink-0 text-rose-400"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.6"
              >
                <circle cx="12" cy="12" r="9" />
                <path d="M12 8v5M12 16h.01" stroke-linecap="round" />
              </svg>
              <span>{{ error }}</span>
            </span>
            <button
              type="button"
              class="shrink-0 text-gold-300 transition-colors duration-200 hover:text-gold-200"
              @click="retry()"
            >
              重试上一条
            </button>
            <button v-if="!isOffline()" type="button" class="shrink-0 text-gold-300 hover:text-gold-200" @click="retry(true)">
              用本地策略重试
            </button>
          </div>
        </div>
      </div>

      <footer class="flex shrink-0 items-end gap-2 border-t border-ink-700/40 p-3 sm:gap-3 sm:px-5 sm:py-4">
        <textarea
          v-model="draft"
          rows="1"
          class="field-input min-h-11 min-w-0 flex-1 resize-none text-base leading-6 [field-sizing:content] [max-height:min(8rem,20dvh)]"
          :placeholder="placeholder"
          aria-label="向 AI 顾问提问"
          aria-describedby="advisor-keys"
          :disabled="sending"
          @keydown="handleKeydown"
        />
        <span id="advisor-keys" class="sr-only text-xs text-mist-400 xl:not-sr-only xl:self-center">
          Enter 发送 · Shift + Enter 换行
        </span>
        <button v-if="sending" type="button" class="btn-ghost min-h-11 shrink-0 px-4" @click="store.stop()">
          停止
        </button>
        <button
          v-else
          type="button"
          class="btn-primary min-h-11 shrink-0 px-4"
          :disabled="loadingHistory || !draft.trim()"
          @click="submit()"
        >
          发送
          <svg class="size-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path d="M12 19V5M6 11l6-6 6 6" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
      </footer>
    </section>
  </div>
</template>
