import type { Clothing } from '@/types/clothing'
import type { RtvItem } from './transport'

export function itemNumber(input: unknown) {
  const id = typeof input === 'string' ? Number(input) : NaN
  return Number.isSafeInteger(id) && id > 0 ? id : undefined
}

// The self-trained model importer currently accepts upper-body garments.
export function canLinkRtv(item: { category: string }) {
  return item.category === 'TOP' || item.category === 'OUTER'
}

export function pickRtvItem<T extends { id: number; category: string; createdAt?: string }>(
  items: readonly T[], owner?: number,
) {
  const candidates = items.filter(canLinkRtv)
  return candidates.find(item => {
    const saved = binding(owner, item.id)
    return saved && (!item.createdAt || saved.created === item.createdAt)
  }) ?? candidates[0]
}

function key(owner: number, item: number) {
  return 'qj.rtv.v1.' + owner + '.' + item
}

interface Binding {
  id: string
  created: string
}

export function binding(owner?: number, item?: number): Binding | undefined {
  if (!owner || !item) return
  try {
    const value = JSON.parse(localStorage.getItem(key(owner, item)) || 'null')
    if (typeof value?.id === 'string' && typeof value?.created === 'string') return value
  } catch { /* Storage can be disabled in private browsing. */ }
}

export function saveBinding(owner: number, item: Clothing, model?: RtvItem) {
  const storage = key(owner, item.id)
  if (!model) {
    localStorage.removeItem(storage)
    return
  }
  if (!canLinkRtv(item) || !model.custom || !model.ready || model.kind !== 'upper') {
    throw new Error('上衣或外套只能关联已训练的自有上半身模型。')
  }
  localStorage.setItem(storage, JSON.stringify({ id: model.id, created: item.createdAt }))
}
