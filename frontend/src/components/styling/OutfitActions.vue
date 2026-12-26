<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { createOutfit, wearOutfit, type SaveOutfitPayload } from '@/api/outfit'
import { useAuthStore } from '@/stores/auth'
import { useWardrobeStore } from '@/stores/wardrobe'
import { wardrobeDate } from '@/utils/look'
import type { Outfit } from '@/types/clothing'

const props = defineProps<{
  look: SaveOutfitPayload
  askName?: boolean
  blocked?: string
  verify?: () => string
  disabled?: boolean
}>()
const emit = defineEmits<{ saved: [outfit: Outfit] }>()
const auth = useAuthStore()
const wardrobe = useWardrobeStore()
const pending = ref<'save' | 'wear'>()
const savedName = ref('')
const wornDate = ref('')
let disposed = false
onBeforeUnmount(() => { disposed = true })
const identity = computed(() => [auth.user?.id, props.look.recommendationId, ...props.look.itemIds].join(':'))
watch(identity, () => {
  savedName.value = ''
  wornDate.value = ''
})

async function apply(action: 'save' | 'wear') {
  if (pending.value || props.disabled) return
  if (!auth.token) return ElMessage.info('请先登录，再保存或记录搭配')
  if (props.blocked) return ElMessage.warning(props.blocked)
  if (!props.look.itemIds.length) return ElMessage.info('先选几件衣橱单品')
  if (action === 'wear' && wornDate.value === wardrobeDate()) return ElMessage.info('今天已经记录过这套搭配')
  const token = auth.token
  const key = identity.value
  const data = { ...props.look, itemIds: [...props.look.itemIds] }
  pending.value = action
  try {
    if (action === 'save' && props.askName) {
      const { value } = await ElMessageBox.prompt('给这套搭配起个名字', '保存套装', {
        confirmButtonText: '保存', cancelButtonText: '取消', inputValue: data.name,
        inputValidator: (name: string) => !!name?.trim() && name.trim().length <= 60 || '请输入 1 到 60 个字符',
      })
      data.name = value.trim()
    }
    if (disposed || token !== auth.token || key !== identity.value || props.blocked || props.disabled) return
    const issue = props.verify?.()
    if (issue) return ElMessage.warning(issue)
    let outfit: Outfit
    let notice: string
    if (action === 'wear') {
      const result = await wearOutfit({ ...data, name: savedName.value || data.name })
      outfit = result.outfit
      if (token === auth.token && key === identity.value) wornDate.value = result.date
      notice = result.alreadyRecorded ? '今天已经记录过这套搭配' : result.updatedItems
        ? `已保存并记录今天的穿搭，更新了 ${result.updatedItems} 件单品`
        : '已记录这套搭配，今天穿过的单品没有重复计数'
    } else {
      outfit = await createOutfit(data)
      notice = '已保存到「我的套装」'
    }
    if (token !== auth.token) return
    if (!disposed && key === identity.value) savedName.value = outfit.name
    if (!disposed) emit('saved', outfit)
    ElMessage.success(notice)
    if (action === 'wear') void wardrobe.refresh()
    else void wardrobe.loadSummary()
  } catch (err) {
    if (token === auth.token && err !== 'cancel' && err !== 'close') {
      ElMessage.error(err instanceof Error ? err.message : '暂时无法保存，请稍后重试')
    }
  } finally {
    pending.value = undefined
  }
}
</script>

<template>
  <button type="button" class="btn-ghost" :disabled="!!pending || disabled || !!savedName" @click="apply('save')">
    {{ pending === 'save' ? '保存中…' : savedName ? '套装已保存' : '保存套装' }}
  </button>
  <button type="button" class="btn-primary" :disabled="!!pending || disabled" @click="apply('wear')">
    {{ pending === 'wear' ? '记录中…' : wornDate === wardrobeDate() ? '今日已记录' : look.itemIds.length === 1 ? '今天穿这件' : '今天就穿这套' }}
  </button>
</template>
