<script setup lang="ts">
import { computed } from 'vue'
import { pickRtvItem } from '@/rtv/binding'
import { useAuthStore } from '@/stores/auth'
import { useRouter } from 'vue-router'
import type { LookAdjustment, Recommendation } from '@/types/ai'
import { dailyPreferences } from '@/utils/look'
import { downloadShareCard } from '@/utils/shareCard'
import LookAdjuster from './LookAdjuster.vue'
import OutfitActions from '@/components/styling/OutfitActions.vue'

const props = defineProps<{ recommendation: Recommendation; busy?: boolean }>()
const emit = defineEmits<{ retry: []; adjust: [message: string, adjustment: LookAdjustment] }>()

function adjust(message: string, options: LookAdjustment) {
  emit('adjust', message, { ...options, city: options.city ?? dailyPreferences(auth.user?.id).city })
}

const router = useRouter()
const auth = useAuthStore()
const cameraItem = computed(() => pickRtvItem(props.recommendation.items, auth.user?.id))

const outfit = computed(() => {
  const { name, items, recommendationId, occasion, reason, score } = props.recommendation
  return { name, recommendationId, occasion, reason, score, itemIds: items.map(item => item.id) }
})
const query = computed(() => ({ ids: outfit.value.itemIds.join(','), recommendation: outfit.value.recommendationId }))

function share() {
  const images = props.recommendation.items
    .map((item) => item.imageUrl)
    .filter((url): url is string => Boolean(url))
    .join('|')
  void router.push({
    path: '/community',
    query: {
      publish: '1',
      title: props.recommendation.name,
      content: props.recommendation.reason ?? '',
      images,
    },
  })
}

function saveCard() {
  void downloadShareCard({
    title: props.recommendation.name,
    reason: props.recommendation.reason,
    score: props.recommendation.score ?? undefined,
    occasion: props.recommendation.occasion,
    items: props.recommendation.items,
  })
}

const totalWears = () => props.recommendation.items.reduce((sum, item) => sum + (item.wearCount ?? 0), 0)
</script>

<template>
  <article class="glass-soft mt-1 overflow-hidden">
    <!-- 卡片头：AI 标签 · 套装名 · 匹配度 -->
    <header class="flex flex-wrap items-center justify-between gap-2 border-b border-ink-700/40 px-3.5 py-2.5">
      <div class="flex min-w-0 items-center gap-2">
        <span
          class="inline-flex shrink-0 items-center gap-1.5 rounded-full border border-gold-300/35 bg-gold-300/10 px-2 py-0.5 text-[10px] tracking-[0.08em] text-gold-200"
        >
          <span class="size-1 rounded-full bg-gold-300" />
          {{ recommendation.adjustmentSource === 'local' ? '本地调整' : recommendation.adjustmentSource === 'online' ? 'AI 调整' : 'AI 搭配' }}
        </span>
        <span class="min-w-0 text-sm font-medium text-mist-100 [overflow-wrap:anywhere] sm:text-[15px]">{{ recommendation.name }}</span>
        <span v-if="recommendation.occasion" class="shrink-0 text-[10px] text-mist-500">
          · {{ recommendation.occasion }}
        </span>
      </div>
      <span
        v-if="recommendation.score != null"
        class="shrink-0 rounded-full border border-gold-300/35 bg-gold-300/10 px-2 py-0.5 text-[10px] text-gold-200 tabular-nums"
      >
        匹配度 {{ recommendation.score }}
      </span>
    </header>

    <!-- 推荐理由 · 穿着数据 · 采纳操作 -->
    <div class="space-y-3 p-3.5">
      <p v-if="recommendation.reason" class="whitespace-pre-line text-sm leading-[1.8] text-mist-200 [overflow-wrap:anywhere] sm:text-[15px]">
        {{ recommendation.reason }}
      </p>

      <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-[10px] text-mist-500">
        <span>{{ recommendation.items.length }} 件单品</span>
        <span class="size-1 rounded-full bg-mist-500/40" />
        <span>推荐时累计穿着 {{ totalWears() }} 次</span>
      </div>

      <LookAdjuster :look="recommendation" :busy="busy" @adjust="adjust">
        <RouterLink class="btn-ghost" :to="{ name: 'mirror', query }">查看整套造型</RouterLink>
        <RouterLink v-if="cameraItem" class="btn-ghost"
          :to="{ name: 'try-on', query: { ...query, item: cameraItem.id } }">查看 RTV 款式</RouterLink>
        <OutfitActions :look="outfit" />
        <button type="button" class="btn-ghost" :disabled="busy" @click="emit('retry')">换一套</button>
        <button type="button" class="btn-ghost" @click="saveCard">存分享卡</button>
        <button type="button" class="btn-ghost" @click="share">分享到社区</button>
      </LookAdjuster>
    </div>
  </article>
</template>
