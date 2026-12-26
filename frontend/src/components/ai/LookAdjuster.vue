<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { LookAdjustment, Recommendation, RecommendationItem } from '@/types/ai'
import { catalogImage, isPhotoImage } from '@/utils/image'

const props = defineProps<{ look: Recommendation; busy?: boolean; city?: string }>()
const emit = defineEmits<{ adjust: [message: string, adjustment: LookAdjustment]; editing: [active: boolean] }>()
const editing = ref(false)
const locked = ref<number[]>([])
const preference = ref('')
watch(editing, active => emit('editing', active))
const changes = computed(() => props.look.items.filter(item => !locked.value.includes(item.id)))
const itemLabel = (item: RecommendationItem) => item.category === 'TOP' ? '上衣' : item.categoryLabel
const action = computed(() => {
  if (!changes.value.length) return '先解锁一件单品'
  if (changes.value.length === 1) return '只换' + itemLabel(changes.value[0])
  return '更换 ' + changes.value.length + ' 件'
})

watch(() => props.look, () => {
  editing.value = false
  preference.value = ''
})

function begin() {
  const { items, lockedIds } = props.look
  const first = items.find(item => item.category === 'TOP') ?? items[0]
  locked.value = lockedIds ? items.filter(item => lockedIds.includes(item.id)).map(item => item.id)
    : items.filter(item => item.id !== first?.id).map(item => item.id)
  editing.value = true
}

function toggle(id: number) {
  locked.value = locked.value.includes(id) ? locked.value.filter(value => value !== id) : [...locked.value, id]
}

function submit() {
  if (props.busy || !changes.value.length) return
  const keep = props.look.items.filter(item => locked.value.includes(item.id)).map(item => item.name)
  const request = [keep.length ? '保留' + keep.join('、') : '', '更换' + changes.value.map(itemLabel).join('、'),
    preference.value.trim()].filter(Boolean).join('，')
  emit('adjust', request, {
    itemIds: props.look.items.map(item => item.id), lockedIds: [...locked.value],
    city: props.city ?? props.look.city, occasion: props.look.occasion, preference: preference.value.trim(),
  })
  editing.value = false
}
</script>

<template>
  <div class="look-editor">
    <div class="pieces">
      <figure v-for="item in look.items" :key="item.id">
        <div class="photo-tile picture">
          <img v-if="item.imageUrl" :src="catalogImage(item.imageUrl)" :class="{ photo: isPhotoImage(item.imageUrl) }" :alt="item.name" />
          <span v-else class="on-photo">{{ item.categoryLabel }}</span>
        </div>
        <figcaption>{{ item.name }}</figcaption>
        <button v-if="editing" type="button" class="lock"
          :aria-pressed="locked.includes(item.id)" :aria-label="'锁定' + item.name" :disabled="busy" @click="toggle(item.id)">
          <svg width="14" height="14" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6"
            stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <template v-if="locked.includes(item.id)">
              <rect x="4" y="8.5" width="12" height="9" rx="2" />
              <path d="M6.5 8V6a3.5 3.5 0 017 0v2M10 12v2" />
            </template>
            <path v-else d="M3 7h13l-3-3M17 13H4l3 3" />
          </svg>
          {{ locked.includes(item.id) ? '已锁定' : '待替换' }}
        </button>
      </figure>
    </div>
    <form v-if="editing" class="editor" @submit.prevent="submit">
      <p role="status">点单品下方的按钮切换锁定，只从你的衣橱里换同类单品。</p>
      <input v-model="preference" class="field-input" maxlength="160" aria-label="局部换装偏好"
        placeholder="可选，比如亮一点、适合答辩、换成蓝色" :disabled="busy" />
      <div class="actions">
        <button class="btn-primary" type="submit" :disabled="busy || !changes.length">{{ action }}</button>
        <button class="btn-ghost" type="button" @click="editing = false">取消</button>
      </div>
    </form>
    <div v-else class="actions">
      <button type="button" class="btn-ghost" :disabled="busy" @click="begin">
        <svg width="16" height="16" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.5"
          stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 7h13l-3-3M17 13H4l3 3" /></svg>
        局部换装
      </button>
      <slot />
    </div>
  </div>
</template>

<style scoped>
.look-editor { min-width: 0; display: grid; gap: .85rem; }
.pieces { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(5rem, 100%), 1fr)); gap: .65rem; }
figure { margin: 0; min-width: 0; display: flex; flex-direction: column; gap: .35rem; max-width: 12rem; }
.picture { display: grid; place-items: center; width: 100%; aspect-ratio: 1.12; overflow: hidden; border-radius: var(--radius-sm); }
.picture img { width: 100%; height: 100%; min-height: 0; object-fit: contain; padding: .4rem; }
.picture .photo { object-fit: cover; padding: 0; }
figcaption { color: var(--c-ink-2); font-size: .78rem; line-height: 1.45; overflow-wrap: anywhere; }
.editor { display: grid; gap: .7rem; }
.editor p { color: var(--c-ink-2); font-size: .8rem; line-height: 1.65; }
.editor input { width: 100%; min-width: 0; font-size: .86rem; }
.actions { display: flex; align-items: center; gap: .5rem; flex-wrap: wrap; }
.actions :deep(.btn-ghost), .actions :deep(.btn-primary) { padding: .55rem .86rem; font-size: .8rem; }
.lock { display: inline-flex; align-items: center; justify-content: center; gap: .28rem; min-height: 2.25rem;
  margin-top: auto; padding: .32rem .2rem; border: 1px solid var(--c-accent); color: var(--c-accent-strong);
  border-radius: var(--radius-sm); background: color-mix(in oklab, var(--c-accent) 9%, transparent); font-size: .77rem; }
.lock[aria-pressed="true"] { color: var(--c-ink-2); border-color: var(--c-line); background: transparent; }
.lock:hover { border-color: var(--c-accent); color: var(--c-accent-strong); }
.lock:disabled { opacity: .6; }
@media (pointer: coarse) {
  .actions :deep(button), .lock { min-height: 44px; }
  .editor input { font-size: 1rem; }
}
</style>
