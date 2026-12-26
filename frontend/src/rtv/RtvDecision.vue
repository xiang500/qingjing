<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { fetchClothingByIds } from '@/api/clothing'
import { useAuthStore } from '@/stores/auth'
import { lookIds, sameLook } from '@/utils/look'
import { catalogImage } from '@/utils/image'
import type { CategoryCode, Clothing } from '@/types/clothing'
import OutfitActions from '@/components/styling/OutfitActions.vue'
import WardrobeChoice from './WardrobeChoice.vue'
import { belongsToPiece, itemNumber, type FittedPiece } from './binding'

const props = defineProps<{ pieces: FittedPiece[]; linked: string }>()
const emit = defineEmits<{ pick: [id: string] }>()
const route = useRoute()
const auth = useAuthStore()
const choice = ref(0)
const active = computed(() => props.pieces[choice.value])
const original = computed(() => {
  const fromBoard = lookIds(route.query.ids)
  const target = itemNumber(route.query.item)
  return fromBoard.length || !target ? fromBoard : [target]
})
const rows = shallowRef<Clothing[]>([])
const loading = ref(false)
const problem = ref('')
const selected = ref<number>()
const manual = shallowRef<Clothing>()
let generation = 0

function pick(index: number) {
  if (!props.pieces[index]?.applied) return
  choice.value = index
  emit('pick', props.pieces[index].id)
}

const matches = computed(() => rows.value.filter(row => belongsToPiece(auth.user?.id, row, active.value)))
const item = computed(() => manual.value ?? matches.value.find(row => row.id === selected.value))
const initial = computed<CategoryCode>(() => {
  const target = rows.value.find(row => row.id === itemNumber(route.query.item))
  if (target?.category === 'OUTER') return 'OUTER'
  return rows.value.some(row => row.category === 'DRESS' && original.value.includes(row.id)) ? 'DRESS' : 'TOP'
})
const outfit = computed(() => {
  const picked = item.value
  if (!picked) return []
  const byId = new Map(rows.value.map(row => [row.id, row]))
  const old = original.value.map(id => byId.get(id)).filter((row): row is Clothing => !!row)
  const next = old.filter(row => row.category !== picked.category)
  const index = old.findIndex(row => row.category === picked.category)
  next.splice(index < 0 ? 0 : index, 0, picked)
  return next
})
const ids = computed(() => outfit.value.map(row => row.id))
const payload = computed(() => ({
  name: (manual.value ? '我的搭配 · ' : '试穿 · ') + (item.value?.name ?? '我的搭配').slice(0, 48),
  itemIds: ids.value,
  recommendationId: sameLook(original.value, ids.value) ? itemNumber(route.query.recommendation) : undefined,
}))

async function load() {
  const seq = ++generation
  const piece = active.value
  const owner = auth.user?.id
  selected.value = undefined
  manual.value = undefined
  rows.value = []
  problem.value = ''
  loading.value = false
  if (!piece?.applied || !owner || route.query.draft) return
  loading.value = true
  try {
    const wanted = [...new Set([...original.value, ...piece.clothingIds])]
    const found: Clothing[] = []
    for (let i = 0; i < wanted.length; i += 24) {
      found.push(...await fetchClothingByIds(wanted.slice(i, i + 24)))
      if (seq !== generation || auth.user?.id !== owner) return
    }
    if (original.value.some(id => !found.some(row => row.id === id))) {
      problem.value = '原搭配中有单品已移除，请回工作台重新选择。'
      return
    }
    rows.value = found
    const target = itemNumber(route.query.item)
    if (matches.value.length === 1) selected.value = matches.value[0].id
    else if (matches.value.some(row => row.id === target)) selected.value = target
  } catch (err) {
    if (seq === generation) problem.value = err instanceof Error ? err.message : '暂时无法读取衣橱'
  } finally {
    if (seq === generation) loading.value = false
  }
}

function verify() {
  if (!item.value || (!manual.value && !belongsToPiece(auth.user?.id, item.value, active.value))) {
    return '关联已变化，请重新试穿。'
  }
  if (outfit.value.some(row => row.category === 'DRESS') &&
      outfit.value.some(row => row.category === 'TOP' || row.category === 'BOTTOM')) {
    return '连衣裙不能与上下装同时入选。请换一件，或回工作台调整原搭配。'
  }
  return ''
}

watch(() => props.pieces, pieces => {
  choice.value = Math.max(0, pieces.findIndex(piece => piece.applied))
}, { immediate: true, flush: 'sync' })
watch([active, () => props.linked, () => auth.user?.id], () => void load(), { immediate: true })
function storageChanged(event: StorageEvent) {
  if (!event.key || event.key.startsWith('qj.rtv.v1.')) void load()
}
onMounted(() => window.addEventListener('storage', storageChanged))
onBeforeUnmount(() => {
  generation++
  window.removeEventListener('storage', storageChanged)
})
</script>

<template>
  <section class="decision" aria-label="试穿后选款">
    <div v-if="pieces.length > 1" class="compare" role="group" aria-label="选中喜欢的一边">
      <button v-for="(piece, index) in pieces" :key="piece.id" type="button" :aria-pressed="choice === index"
        :disabled="!piece.applied" @click="pick(index)">
        <span>{{ index === 0 ? '左侧' : '右侧' }} · {{ piece.name }}</span>
        <small>{{ !piece.applied ? '没有有效帧' : choice === index ? '已选中' : '选这件' }}</small>
      </button>
    </div>
    <h3 v-else>这次试穿 · {{ active.name }}</h3>
    <div class="response" aria-live="polite">
      <p v-if="!active.applied">没有有效试穿帧，换段原片再试。</p>
      <p v-else-if="!auth.user">登录后可以从自己的衣橱选款。独立样衣只用于试穿对比。</p>
      <p v-else-if="route.query.draft">原搭配含临时上传件，请先回工作台处理，再保存或记录穿着。</p>
      <p v-else-if="loading">正在核对衣橱单品…</p>
      <div v-else-if="problem" class="actions">
        <p>{{ problem }}</p>
        <button class="btn-ghost" type="button" @click="load">重新读取</button>
      </div>
      <template v-else>
        <template v-if="!matches.length">
          <p>{{ active.custom ? '本次试穿没有匹配到已关联单品。' : '这是独立样衣。' }}可以参考它，手动选一件自己的衣服。只保存衣橱单品，不会自动关联或计作同款试穿。</p>
          <WardrobeChoice :key="active.id" :current="manual?.id" :initial="initial" @choose="manual = $event" />
        </template>
        <label v-else-if="matches.length > 1" class="actions">确认对应单品
          <select v-model.number="selected" class="field-input">
            <option :value="undefined" disabled>选一件衣橱单品</option>
            <option v-for="row in matches" :key="row.id" :value="row.id">{{ row.name }} · #{{ row.id }}</option>
          </select>
        </label>
        <template v-if="item">
          <p v-if="verify()">{{ verify() }}</p>
          <template v-else>
            <ul class="lineup" aria-label="将要保存的衣物">
              <li v-for="row in outfit" :key="row.id" :class="{ picked: row.id === item.id }">
                <img v-if="row.imageUrl" :src="catalogImage(row.imageUrl)" alt="" />
                <span>{{ row.name }}<small>{{ row.id !== item.id ? '保留' : manual ? '手动选择' : '试穿同款' }}</small></span>
              </li>
            </ul>
            <p>保存只收进「我的套装」。确认今天穿了才记录穿着，已记过的单品不重复计数。</p>
            <div class="actions">
              <OutfitActions :look="payload" ask-name :verify="verify" />
              <RouterLink class="btn-ghost" :to="{ name: 'mirror', query: {
                ids: ids.join(','), recommendation: payload.recommendationId } }">带到工作台</RouterLink>
            </div>
          </template>
        </template>
      </template>
    </div>
  </section>
</template>

<style scoped>
.decision { display: grid; gap: .7rem; border-top: 1px solid var(--c-line); padding: var(--space-4); }
h3 { font-size: .98rem; font-weight: 600; color: var(--c-ink); }
.compare { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .6rem; }
.compare button { display: flex; align-items: center; flex-wrap: wrap; justify-content: space-between; gap: .35rem;
  border-radius: var(--radius-sm); padding: .75rem; border: 1px solid var(--c-line-strong); font-size: .85rem;
  text-align: left; color: var(--c-ink-2); overflow-wrap: anywhere; }
.compare button:hover, .compare [aria-pressed="true"] { border-color: var(--c-accent); color: var(--c-accent-strong); }
.compare [aria-pressed="true"] { background: color-mix(in oklab, var(--c-accent) 11%, transparent); font-weight: 600; }
.compare button:disabled { cursor: not-allowed; opacity: .6; }
.response { display: grid; gap: .7rem; min-width: 0; color: var(--c-ink-2); font-size: .82rem; line-height: 1.6; }
.actions, .lineup, li { display: flex; align-items: center; gap: .6rem; }
.actions, .lineup { flex-wrap: wrap; }
li { min-width: 0; padding: .35rem .7rem .35rem .35rem; }
li span { overflow-wrap: anywhere; }
li.picked { color: var(--c-accent-strong); }
small { display: block; font-size: .75rem; }
img { width: 3rem; height: 3.3rem; border-radius: var(--radius-sm); object-fit: contain; background: var(--c-bg-2); }
select { max-width: 100%; width: auto; }
</style>
