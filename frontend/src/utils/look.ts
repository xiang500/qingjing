/** 工作台、试穿页只传衣橱 ID，回到页面后再按当前账号查询单品。 */
export function lookIds(input: unknown): number[] {
  const raw = Array.isArray(input) ? input : String(input ?? '').split(',')
  return [...new Set(raw.map(Number).filter(id => Number.isSafeInteger(id) && id > 0))].slice(0, 24)
}

export function sameLook(first: number[], second: number[]) {
  return first.length > 0 && first.length === second.length && first.every(id => second.includes(id))
}

// 上传件没有数据库 ID。只留一份浏览器内存草稿，地址栏不携带图片，切换账号即清空。
export interface BoardLayer { url: string; name: string; category: string }
let layerDraft: { key: string; owner?: number; layer: BoardLayer } | undefined

export function rememberLayer(key: string, owner: number | undefined, layer: BoardLayer | null) {
  layerDraft = layer ? { key, owner, layer } : undefined
}

export function restoreLayer(key: unknown, owner?: number) {
  return layerDraft && layerDraft.owner === owner && layerDraft.key === key ? layerDraft.layer : null
}

export function wardrobeDate() {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date())
}

export const occasions = ['日常', '校园', '答辩', '通勤', '约会', '运动', '居家']

export function dailyPreferences(owner?: number) {
  const fallback = { city: '上海', occasion: '日常' }
  if (!owner) return fallback
  try {
    const data = JSON.parse(localStorage.getItem('qj.day.v1.' + owner) || 'null')
    if (typeof data?.city === 'string' && data.city.length <= 16 && occasions.includes(data.occasion)) {
      return { city: data.city as string, occasion: data.date === wardrobeDate() ? data.occasion as string : '日常' }
    }
  } catch { /* 关闭浏览器存储时仍可在本页选城市和场合。 */ }
  return fallback
}

export function saveDailyPreferences(owner: number, city: string, occasion: string) {
  try {
    localStorage.setItem('qj.day.v1.' + owner, JSON.stringify({ city, occasion, date: wardrobeDate() }))
  } catch { /* 本页选择仍有效。 */ }
}
