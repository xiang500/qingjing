<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { fetchClothingPage } from '@/api/clothing'
import { catalogImage } from '@/utils/image'
import { CATEGORY_LABELS, type CategoryCode, type Clothing } from '@/types/clothing'

const props = defineProps<{ current?: number; initial: CategoryCode }>()
const emit = defineEmits<{ choose: [item: Clothing] }>()
const open = ref(false)
const categories: CategoryCode[] = ['TOP', 'OUTER', 'DRESS']
const category = ref<CategoryCode>(props.initial)
const rows = shallowRef<Clothing[]>([])
const loading = ref(false)
const error = ref('')
const page = ref(1)
const pages = ref(1)
let sequence = 0

async function load(number = 1) {
  const seq = ++sequence
  page.value = number
  loading.value = true
  error.value = ''
  try {
    const data = await fetchClothingPage({ category: category.value, page: number, size: 8 })
    if (seq !== sequence) return
    rows.value = data.records
    pages.value = Math.ceil(data.total / 8)
  } catch (problem) {
    if (seq === sequence) error.value = problem instanceof Error ? problem.message : '衣橱加载失败'
  } finally {
    if (seq === sequence) loading.value = false
  }
}

function choose(row: Clothing) {
  emit('choose', row)
  open.value = false
}

watch(open, visible => { if (visible) void load(page.value) })
onBeforeUnmount(() => { sequence++ })
</script>

<template>
  <div class="picker">
    <div class="controls">
      <button class="btn-ghost" type="button" :aria-expanded="open" @click="open = !open">
        {{ open ? '收起' : current ? '另选一件' : '从我的衣橱选一件' }}
      </button>
      <template v-if="open">
        <button v-for="type in categories" :key="type" class="chip" type="button"
          :aria-pressed="category === type" @click="category = type; load(1)">{{ CATEGORY_LABELS[type] }}</button>
      </template>
    </div>
    <template v-if="open">
      <p v-if="loading" role="status">正在读取衣橱…</p>
      <div v-else-if="error" class="controls">
        <p role="alert">{{ error }}</p>
        <button class="btn-ghost" type="button" @click="load(1)">重试</button>
      </div>
      <p v-else-if="!rows.length">还没有{{ CATEGORY_LABELS[category] }}，可以先看看其他分类。</p>
      <template v-else>
        <div class="choices">
          <button v-for="row in rows" :key="row.id" type="button" :aria-pressed="row.id === current" @click="choose(row)">
            <img v-if="row.imageUrl" :src="catalogImage(row.imageUrl)" alt="" />
            <span>{{ row.name }}</span>
          </button>
        </div>
        <div v-if="pages > 1" class="controls">
          <button class="btn-ghost" type="button" :disabled="page <= 1" @click="load(page - 1)">上一页</button>
          <span>{{ page }} / {{ pages }}</span>
          <button class="btn-ghost" type="button" :disabled="page >= pages" @click="load(page + 1)">下一页</button>
        </div>
      </template>
    </template>
  </div>
</template>

<style scoped>
.picker { display: grid; gap: .75rem; }
.controls { display: flex; align-items: center; flex-wrap: wrap; gap: .5rem; }
.choices { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(8.5rem, 100%), 1fr)); gap: .5rem; }
.choices button { display: flex; align-items: center; gap: .5rem; text-align: left; padding: .45rem;
  border: 1px solid var(--c-line); border-radius: var(--radius-sm); overflow-wrap: anywhere; }
.choices button:hover, button[aria-pressed="true"] { color: var(--c-accent-strong); border-color: var(--c-accent); }
button[aria-pressed="true"] { background: color-mix(in oklab, var(--c-accent) 12%, transparent); font-weight: 600; }
img { width: 2.6rem; height: 3rem; object-fit: contain; background: var(--c-bg-2); border-radius: var(--radius-xs); }
</style>
