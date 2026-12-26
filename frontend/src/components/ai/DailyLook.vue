<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'
import { fetchDailyPick } from '@/api/ai'
import { useAssistantStore } from '@/stores/assistant'
import { useAuthStore } from '@/stores/auth'
import { pickRtvItem } from '@/rtv/binding'
import { dailyPreferences, occasions, saveDailyPreferences, wardrobeDate } from '@/utils/look'
import type { DailyPick, LookAdjustment } from '@/types/ai'
import LookAdjuster from './LookAdjuster.vue'
import OutfitActions from '@/components/styling/OutfitActions.vue'

const props = defineProps<{ revision: number }>()
const emit = defineEmits<{ prompt: [message: string] }>()
const auth = useAuthStore()
const assistant = useAssistantStore()
const router = useRouter()
const city = ref('上海')
const occasion = ref('日常')
const cities = ref(['上海'])
const data = shallowRef<DailyPick>()
const look = computed(() => data.value?.recommendation)
const camera = computed(() => look.value && pickRtvItem(look.value.items, auth.user?.id))
const payload = computed(() => ({
  name: look.value?.name ?? '今日穿搭', itemIds: look.value?.items.map(item => item.id) ?? [],
  occasion: data.value?.occasion, reason: look.value?.reason,
}))
const ids = computed(() => payload.value.itemIds.join(','))
const loading = ref(false)
const editing = ref(false)
const error = ref('')
let request: AbortController | undefined
let lastRefresh = 0
let timer: number | undefined

watch([city, occasion], ([place, scene]) => {
  emit('prompt', `请根据${place}现在的天气，从我的衣橱里搭一套适合今天${scene}的衣服，优先考虑最近少穿的单品。`)
}, { immediate: true })

async function load() {
  request?.abort()
  editing.value = false
  data.value = undefined
  error.value = ''
  const owner = auth.user?.id
  if (!auth.token || !owner) {
    loading.value = false
    return
  }
  const active = new AbortController()
  request = active
  loading.value = true
  try {
    const response = await fetchDailyPick(city.value, occasion.value, active.signal)
    if (active.signal.aborted || auth.user?.id !== owner) return
    data.value = response
    cities.value = response.cities
    lastRefresh = Date.now()
    saveDailyPreferences(owner, response.city, response.occasion)
  } catch (problem) {
    if (!active.signal.aborted) error.value = problem instanceof Error ? problem.message : '暂时没有读到今日搭配'
  } finally {
    if (request === active) loading.value = false
  }
}

function refreshIfNeeded() {
  if (document.hidden || loading.value || editing.value || !data.value) return
  const newDay = data.value.date !== wardrobeDate()
  if (newDay) occasion.value = '日常'
  if (newDay || Date.now() - lastRefresh > 15 * 60_000) void load()
}

watch(() => [auth.token, auth.user?.id] as const, () => {
  const defaults = dailyPreferences(auth.user?.id)
  city.value = defaults.city
  cities.value = [...new Set([city.value, '上海'])]
  occasion.value = defaults.occasion
  void load()
}, { immediate: true })
watch(() => props.revision, () => void load())
onMounted(() => {
  document.addEventListener('visibilitychange', refreshIfNeeded)
  timer = window.setInterval(refreshIfNeeded, 60_000)
})
onBeforeUnmount(() => {
  request?.abort()
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange', refreshIfNeeded)
})

async function adjust(message: string, adjustment: LookAdjustment) {
  if (!auth.token || assistant.sending || assistant.loadingHistory) return
  const token = auth.token
  const failure = await router.push({ name: 'assistant' })
  if (failure || token !== auth.token) return
  assistant.newSession()
  await assistant.send(message, false, adjustment)
}
</script>

<template>
  <section class="surface-sunken daily" aria-label="今日推荐" :aria-busy="loading">
    <header>
      <h2 class="display">今日推荐</h2>
      <div v-if="auth.isLoggedIn" class="settings">
        <select v-model="city" class="field-input" aria-label="天气城市" @change="load">
          <option v-for="value in cities" :key="value" :value="value">{{ value }}</option>
        </select>
        <select v-model="occasion" class="field-input" aria-label="今天的场合" @change="load">
          <option v-for="value in occasions" :key="value" :value="value">{{ value }}</option>
        </select>
      </div>
    </header>
    <p v-if="!auth.isLoggedIn">登录后，按你所在城市的天气、场合和最近穿过的衣服搭一套。</p>
    <div v-else-if="loading || !auth.user" role="status">
      <p>正在查看{{ city }}的天气和你的衣橱…</p>
      <div class="waiting" aria-hidden="true"><i /><i /><i /></div>
    </div>
    <div v-else-if="error" class="settings">
      <p role="alert">{{ error }}</p>
      <button class="btn-ghost" type="button" @click="load">重试</button>
    </div>
    <template v-else-if="data">
      <div class="weather" role="status">
        <b>{{ data.date.slice(5).replace('-', ' 月 ') }} 日</b>
        <span v-if="data.estimated">未获取到实时天气，按季节估算约 {{ data.temperature }} ℃</span>
        <span v-else>{{ data.city }} · {{ data.condition }} · {{ data.temperature }} ℃</span>
        <span>本地选配</span>
      </div>
      <template v-if="look">
        <p>{{ look.reason }}</p>
        <LookAdjuster :look="look" :city="data.city" :busy="assistant.sending || assistant.loadingHistory"
          @adjust="adjust" @editing="editing = $event">
          <RouterLink class="btn-ghost" :to="{ name: 'mirror', query: { ids } }">查看整套造型</RouterLink>
          <RouterLink v-if="camera" class="btn-ghost"
            :to="{ name: 'try-on', query: { ids, item: camera.id } }">查看 RTV 款式</RouterLink>
          <OutfitActions :look="payload" />
        </LookAdjuster>
      </template>
      <p v-else>{{ data.message }}</p>
    </template>
  </section>
</template>

<style scoped>
.daily { display: flex; flex-direction: column; min-width: 0; gap: .9rem; padding: var(--space-5); }
header, .settings, .weather { display: flex; align-items: center; flex-wrap: wrap; gap: .55rem; }
header { justify-content: space-between; }
h2 { font-size: 1.35rem; color: var(--c-ink); }
.settings .field-input { width: auto; max-width: 100%; padding: .45rem .8rem; font-size: .85rem; cursor: pointer; }
.settings option { background: var(--c-bg); color: var(--c-ink); }
.weather { color: var(--c-ink-2); font-size: .8rem; font-variant-numeric: tabular-nums; }
.weather b { color: var(--c-accent-strong); font-weight: 600; }
.weather span:last-child { margin-left: auto; }
p { font-size: .87rem; color: var(--c-ink-2); line-height: 1.75; overflow-wrap: anywhere; }
.waiting { display: flex; gap: .6rem; margin-top: .9rem; }
.waiting i { flex: 1; max-width: 9rem; aspect-ratio: 1.12; border-radius: var(--radius-sm); background: var(--c-line-soft); }
@media (max-width: 540px) {
  .daily { padding: var(--space-4); }
  .settings .field-input { font-size: 1rem; min-height: 44px; }
}
</style>
