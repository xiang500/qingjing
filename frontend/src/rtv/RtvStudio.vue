<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { lookIds } from '@/utils/look'
import { itemNumber } from './binding'
import GarmentMark from './GarmentMark.vue'
import RtvDecision from './RtvDecision.vue'
import { useRtvStudio } from './useRtvStudio'

const props = defineProps<{ itemId?: number }>()
const room = useRtvStudio(props.itemId)
const {
  mode, phase, busy, error, device, checking, note, current, second, layout, loadingId, options,
  available, selected, alternatives, nameOf, camera, original, output, shown, applied, fps, reveal,
  quality, hint, diagnostics, copyStatus,
  source, sourceUrl, recordedHere, previewUrl, result, progress, fraction, seconds, maxSeconds, canStart, target,
  linked, linkTip, lastLive,
} = room
const route = useRoute()
const board = computed(() => {
  const ids = lookIds(route.query.ids)
  if (!ids.length && props.itemId) ids.push(props.itemId)
  return { name: 'mirror', query: {
    ids: ids.length || route.query.ids != null ? ids.join(',') : undefined,
    recommendation: itemNumber(route.query.recommendation),
    draft: typeof route.query.draft === 'string' ? route.query.draft : undefined,
  } }
})
const formats = [
  { id: 'single', name: '单款成片' },
  { id: 'before', name: '原片对照' },
  { id: 'duo', name: '双款同屏' },
] as const
const isLive = computed(() => mode.value === 'live')
const locked = computed(() => (busy.value && phase.value !== 'live') || !!seconds.value)
const activeFilm = computed(() => !isLive.value && !busy.value && result.value)
const fitted = computed(() => {
  if (!isLive.value) return activeFilm.value ? activeFilm.value.pieces : []
  return lastLive.value && !locked.value ? [lastLive.value] : []
})
const info = computed(() => {
  switch (phase.value) {
    case 'connecting': return '正在连接本机'
    case 'permission': return '等待相机授权'
    case 'loading': return '正在载入「' + nameOf(loadingId.value) + '」'
    case 'live':
      if (seconds.value) return '录制原片中 · ' + seconds.value + ' 秒'
      if (hint.value === 'multiple') return applied.value ? '检测到多人，请保持单人居中' : '请单人居中，当前显示原片'
      if (!applied.value && hint.value === 'mask') return '衣物轮廓异常，当前显示原片'
      if (!applied.value) return '还没识别到合适的人物，正在显示原片'
      if (hint.value === 'full') return '请后退一点，让头顶和双脚都入镜'
      return nameOf(current.value)
    case 'upload': return '传入本机 · ' + Math.round(fraction.value * 100) + '%'
    case 'download': return '正在接收成片 · ' + Math.round(fraction.value * 100) + '%'
    case 'render': {
      const p = progress.value
      if (!p) return '正在生成'
      const step = layout.value === 'duo' ? '第 ' + p.pass + ' 款 · ' : ''
      return step + p.count + (p.total ? ' / 约 ' + p.total : '') + ' 帧'
    }
    default: return ''
  }
})
const guidance = computed(() => selected.value?.kind === 'sequence'
  ? '单人全身入镜，头顶、袖口和脚边留白。建议穿贴身低领打底，缓慢转身。'
  : '让头部、双肩和腰部完整入镜。建议穿贴身打底，避免原衣露出。')
const resultTitle = computed(() => {
  const out = result.value
  if (!out) return ''
  const labels = out.info.stats.map(stat => nameOf(stat.id))
  if (out.layout === 'before') labels.unshift('原片')
  return labels.join('  /  ')
})
function chooseFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) room.setFile(file)
}
function drop(event: DragEvent) {
  if (!busy.value && event.dataTransfer?.files[0]) room.setFile(event.dataTransfer.files[0])
}
</script>

<template>
  <section class="page-stack studio-page">
    <header class="line title-row">
      <div>
        <h1 class="display">RTV 真人试穿</h1>
        <p>实时看上身，也能用同一段动作对比两套穿搭。</p>
      </div>
      <nav class="action-row" aria-label="搭配工作台和衣橱">
        <RouterLink class="btn-ghost" :to="board">{{ board.query.ids || board.query.draft ? '回到原搭配' : '搭配工作台' }}</RouterLink>
        <RouterLink class="btn-ghost" to="/">返回衣橱</RouterLink>
      </nav>
    </header>

    <div class="studio-grid">
      <section class="glass workbench" aria-label="真人试穿画面">
        <div class="line toolbar">
          <div class="segments" role="group" aria-label="画面来源">
            <button type="button" :aria-pressed="isLive" :disabled="busy" @click="room.useMode('live')">实时相机</button>
            <button type="button" :aria-pressed="!isLive" :disabled="busy" @click="room.useMode('film')">视频成片</button>
          </div>
          <span class="device"><i :class="{ connected: device?.gpu }" />
            {{ checking ? '正在连接' : device?.gpu || (device ? '未检测到 CUDA' : '本机未连接') }}
            <span v-if="device?.mesa">· Mesa</span>
          </span>
        </div>
        <div class="screen" @dragover.prevent @drop.prevent="drop">
          <video ref="camera" class="sensor" playsinline muted aria-hidden="true" />
          <div v-show="isLive && shown" class="pair">
            <canvas ref="output" aria-label="RTV 试穿画面" />
            <canvas ref="original" :style="{ clipPath: 'inset(0 ' + (100 - reveal) + '% 0 0)' }" aria-hidden="true" />
            <i v-if="reveal > 0 && reveal < 100" :style="{ left: reveal + '%' }" aria-hidden="true" />
          </div>
          <video v-if="activeFilm && result" :key="result.url" class="film" :src="result.url"
            controls playsinline preload="metadata" aria-label="已生成的试穿视频" />
          <video v-else-if="!isLive && sourceUrl && !busy" :key="sourceUrl" class="film"
            :src="sourceUrl" controls muted playsinline preload="metadata" aria-label="本机原片" />
          <img v-else-if="!isLive && busy && previewUrl" class="film" :src="previewUrl" alt="当前处理帧" />
          <div v-else-if="!shown" class="stage-message">
            <template v-if="busy">
              <span class="working" aria-hidden="true" />
              <strong>{{ info }}</strong>
              <p>{{ phase === 'permission' ? '确认浏览器中的相机权限。' : '首次载入模型需要一些时间。' }}</p>
            </template>
            <template v-else-if="!isLive">
              <svg width="58" height="58" viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true">
                <rect x="5" y="9" width="38" height="30" rx="5"/><path d="M19 17l12 7-12 7zM5 16h6m-6 8h6m-6 8h6m26-16h6m-6 8h6m-6 8h6"/>
              </svg>
              <strong>拖入一段原片</strong>
              <p>MP4、MOV 或 WebM，最长 {{ maxSeconds }} 秒，最大 250 MB。</p>
            </template>
            <template v-else-if="!device?.gpu || !selected">
              <GarmentMark class="illustration" id="coat" />
              <strong>{{ checking ? '正在查找 RTV' : device?.gpu ? '等待衣物权重' : '连接本机试穿服务' }}</strong>
              <p>{{ checking ? '只连接此电脑的本地端口。' : note }}</p>
              <button v-if="!checking" type="button" class="reconnect" @click="room.refresh">重新连接 RTV</button>
            </template>
            <template v-else>
              <div v-if="selected.thumb" class="hero-photo">
                <img :src="selected.thumb" :class="{ sample: !selected.custom }" :alt="selected.name" />
              </div>
              <GarmentMark v-else class="illustration" :id="current" />
              <strong>{{ selected.name }}</strong>
              <p>{{ selected.thumb ? '衣物参考图' : '款式示意图' }} · {{ guidance }}</p>
            </template>
          </div>

          <div v-if="shown || (busy && previewUrl)" class="screen-note">
            <span>{{ info }}</span>
            <span v-if="shown" title="最近一秒实际显示的有效试穿帧">试穿 {{ fps }} 帧 / 秒</span>
            <span v-else-if="progress">已试穿 {{ progress.applied }} 帧</span>
          </div>
        </div>

        <div class="controls">
          <template v-if="isLive">
            <div v-if="device?.liveMetrics && device.gpu" class="line preview-settings">
              <div class="segments" role="group" aria-label="相机预览画质">
                <button type="button" :disabled="locked" :aria-pressed="quality === 'fast'"
                  @click="room.setPreview('fast')">流畅预览</button>
                <button type="button" :disabled="locked" :aria-pressed="quality === 'detail'"
                  @click="room.setPreview('detail')">精细预览</button>
              </div>
              <span>只影响预览和截图，录制保留原片</span>
            </div>
            <p v-else-if="device?.gpu">当前服务没有预览档位。更新本机 RTV 源码并重启推理服务后，刷新页面即可使用。</p>
            <label v-if="shown" class="reveal">
              <span>原片</span>
              <input v-model.number="reveal" type="range" min="0" max="100" aria-label="拖动分界线，调整左侧原片的显示比例" />
              <span>试穿</span>
            </label>
            <div class="buttons">
              <button v-if="!busy" class="btn-primary" type="button" :disabled="!canStart" @click="room.start">开启相机</button>
              <template v-if="shown">
                <button class="btn-primary" type="button" :disabled="!!seconds || !applied" @click="room.record">
                  {{ seconds ? '还剩 ' + seconds + ' 秒' : '录 8 秒原片' }}
                </button>
                <button class="btn-ghost" type="button" :disabled="!applied" @click="room.snapshot">保存试穿图</button>
              </template>
              <button v-if="busy" class="btn-ghost" type="button" @click="room.stop">{{ shown ? '关闭相机' : '取消' }}</button>
            </div>
            <p v-if="seconds">请保持页面可见，录满 8 秒会自动切换到「视频成片」，届时可下载原片。</p>
            <p v-else-if="shown">{{ guidance }} 拖动滑块比较同一帧。</p>
            <p v-else-if="!busy">开启后，镜头画面仅送到这台电脑的 RTV 服务，不录音。离开页面会关闭相机。</p>
            <details v-if="shown && device?.liveMetrics" class="metrics">
              <summary>查看耗时明细</summary>
              <template v-if="diagnostics">
                <p class="figures">{{ diagnostics }}</p>
                <div class="line">
                  <button type="button" class="text-button" @click="room.copyStats">复制耗时数据</button>
                  <span role="status">{{ copyStatus || '只复制以上文字，不含相机画面' }}</span>
                </div>
              </template>
              <p v-else>正在采集有效试穿帧，前两帧用于预热。请站在画面中央。</p>
            </details>
          </template>
          <template v-else>
            <div v-if="recordedHere && source && sourceUrl" class="recorded-source line">
              <div>
                <b>相机原片 · {{ source.name.endsWith('.mp4') ? 'MP4' : 'WebM' }}</b>
                <p>原片暂存在本页。刷新、离开或更换前请先下载。</p>
              </div>
              <a class="btn-ghost" :href="sourceUrl" :download="source.name">下载原片</a>
            </div>
            <div v-if="activeFilm && result" class="finished">
              <div class="line">
                <b>{{ resultTitle }}</b>
                <a class="btn-primary" :href="result.url" :download="result.filename">下载 MP4</a>
              </div>
              <p>{{ result.info.width }} × {{ result.info.height }} · {{ result.info.fps }} 帧 / 秒 · 静音</p>
              <p v-for="stat in result.info.stats" :key="stat.id">
                {{ nameOf(stat.id) }} · {{ stat.applied }} / {{ stat.frames }} 帧已试穿
                <span v-if="stat.frames !== stat.applied">，其余帧保留原片</span>
              </p>
            </div>
            <template v-if="!busy">
              <div class="buttons">
                <label class="btn-ghost file">
                  <input type="file" accept=".mp4,.mov,.m4v,.webm" class="sr-only" @change="chooseFile" />
                  {{ source ? '更换原片' : '选择本机视频' }}
                </label>
                <span v-if="source" class="filename" :title="source.name">{{ source.name }}</span>
                <button v-if="source" class="text-button" type="button" @click="room.setFile()">移除原片</button>
              </div>
              <div class="formats" role="group" aria-label="导出画面布局">
                <button v-for="format in formats" :key="format.id" type="button"
                  :disabled="format.id === 'duo' && available.length < 2"
                  :aria-pressed="layout === format.id" @click="layout = format.id">
                  <span :class="['layout-symbol', format.id]" aria-hidden="true"><i /><i v-if="format.id !== 'single'" /></span>
                  {{ format.name }}
                </button>
              </div>
              <label v-if="layout === 'duo'" class="line other">
                <span>左侧 · {{ selected?.name }}</span>
                <select v-model="second" aria-label="右侧第二件衣服">
                  <option v-for="row in alternatives" :key="row.id" :value="row.id">右侧 · {{ row.name }}</option>
                </select>
              </label>
              <div class="buttons">
                <button type="button" class="btn-primary" :disabled="!canStart" @click="room.start">
                  {{ result ? '重新生成' : '生成试穿视频' }}
                </button>
                <button v-if="result" class="text-button" type="button" @click="room.discardResult">回看原片</button>
              </div>
              <p v-if="result">成片只保留在当前页面。更换原片、重新生成或离开前请先下载。</p>
              <p v-else>点击生成后才把原片送到本机 RTV。输出静音 MP4，最高 30 帧 / 秒。双款同屏需要两件已就绪的衣物。</p>
            </template>
            <div v-else class="line">
              <div class="render-info">
                <b>{{ info }}</b>
                <progress v-if="progress?.total" :value="progress.count" :max="progress.total" aria-label="本款处理进度" />
                <progress v-else-if="phase === 'upload' || phase === 'download'" :value="fraction" max="1" aria-label="本机传输进度" />
                <progress v-else aria-label="正在准备" />
              </div>
              <button type="button" class="btn-ghost" @click="room.stop">取消生成</button>
            </div>
          </template>
          <p v-if="error" class="alert" role="alert">{{ error }}</p>
          <p v-if="note && (!isLive || (device?.gpu && selected))" role="status">{{ note }}</p>
        </div>
        <RtvDecision v-if="fitted.length" :pieces="fitted" :linked="linked" @pick="room.choose" />
      </section>

      <aside class="glass wardrobe">
        <div class="line">
          <h2>已训练款</h2>
          <button type="button" class="text-button" :disabled="busy || checking" @click="room.refresh">
            {{ checking ? '连接中…' : '重新连接' }}
          </button>
        </div>
        <div v-if="target || linkTip" class="binding">
          <b v-if="target">来自衣橱 · {{ target.name }}</b>
          <p v-if="linked && linked === current && selected?.custom">本机已关联这件衣物的专属权重。</p>
          <p v-else-if="target">下方展示独立的训练款。仅在所选自有模型确实用这件衣服训练时关联。</p>
          <p v-if="linkTip" role="status">{{ linkTip }}</p>
          <div class="buttons" v-if="target">
            <button v-if="selected?.custom && linked !== current" class="text-button" type="button" :disabled="busy" @click="room.link()">关联所选自有款</button>
            <button v-if="linked" class="text-button" type="button" :disabled="busy" @click="room.link(true)">解除关联</button>
            <RouterLink class="text-button" :to="board">在造型板查看搭配</RouterLink>
          </div>
        </div>

        <template v-if="options.length">
          <p>{{ available.length }} / {{ options.length }} 款就绪 · {{ guidance }}</p>
          <div class="pieces">
            <button v-for="g in options" :key="g.id" type="button" class="piece"
              :aria-pressed="current === g.id" :disabled="locked || !g.ready" @click="room.choose(g.id)">
              <span class="piece-art">
                <img v-if="g.thumb" :src="g.thumb" :class="{ sample: !g.custom }" alt="" />
                <GarmentMark v-else :id="g.id" />
              </span>
              <span class="piece-name">{{ g.name }}</span>
              <small>{{ !g.ready ? '未下载' : g.custom ? '自有款' : g.kind === 'sequence' ? '全身 · 连续帧' : '上半身' }}</small>
            </button>
          </div>
          <p>线稿为款式示意。试穿不会自动消除原衣，请以实际画面为准。</p>
        </template>
        <div v-else class="offline">
          <h3>在显卡电脑上开始</h3>
          <ol>
            <li>首次使用，在 Ubuntu 或 WSL2 中打开项目的 <code>rtv</code> 目录，运行 <code>bash setup.sh</code>。</li>
            <li>运行 <code>bash start.sh</code>，保持窗口打开。</li>
            <li>在同一台电脑上打开轻境，点「重新连接」。</li>
          </ol>
          <p>RTV 仅支持已训练的款式。普通衣橱照片可在搭配工作台组合成套。</p>
        </div>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.studio-page { gap: var(--space-4); }
.line, .buttons, .device, .reveal, .screen-note { display: flex; align-items: center; gap: var(--space-3); }
.line, .screen-note { justify-content: space-between; }
.line, .buttons { flex-wrap: wrap; }
.title-row h1 { font-size: clamp(1.7rem, 3vw, 2.35rem); color: var(--c-ink); line-height: 1.35; letter-spacing: -.025em; }
.studio-page p, .offline ol { color: var(--c-ink-3); font-size: .83rem; line-height: 1.75; }
.title-row p { margin-top: var(--space-1); }
.studio-grid { display: grid; gap: var(--space-4); grid-template-columns: minmax(0, 1fr) minmax(18rem, 22rem); align-items: start; }
.workbench, .wardrobe { min-width: 0; border-radius: var(--radius-lg); overflow: hidden; }
.toolbar { padding: var(--space-3) var(--space-4); }
.segments { display: flex; padding: var(--space-1); background: var(--c-line-soft); border-radius: var(--radius-sm); }
.segments button, .formats button { font-size: .84rem; font-weight: 550; color: var(--c-ink-2); border-radius: var(--radius-xs); padding: var(--space-2) var(--space-3); }
.segments button[aria-pressed="true"] { background: var(--c-bg-2); color: var(--c-accent-strong); box-shadow: 0 1px 3px var(--c-line-soft); }
.device { font-size: .76rem; color: var(--c-ink-3); gap: var(--space-2); }
.device i { width: .48rem; height: .48rem; background: var(--c-muted); border-radius: 50%; }
.device .connected { background: #35a280; }
.screen {
  height: clamp(20rem, 58svh, 46rem); position: relative; display: grid; place-items: center;
  background: #151c20; color: #faf8f2; overflow: hidden; isolation: isolate;
}
.sensor { position: absolute; width: 1px; height: 1px; opacity: 0; pointer-events: none; }
.pair { position: relative; display: grid; max-width: 100%; max-height: 100%; min-height: 0; min-width: 0; }
.pair canvas { grid-area: 1 / 1; width: 100%; height: 100%; max-height: clamp(20rem, 58svh, 46rem); min-height: 0; min-width: 0; object-fit: contain; }
.pair i { position: absolute; inset-block: 0; width: 2px; background: #fff9ef; box-shadow: 0 0 4px #1119; }
.film { position: absolute; inset: 0; height: 100%; width: 100%; object-fit: contain; }
.stage-message { padding: var(--space-5); display: grid; gap: var(--space-3); place-items: center; text-align: center; max-width: 27rem; }
.stage-message strong { font-size: 1.25rem; font-weight: 550; }
.stage-message p { color: #cfdbda; }
.illustration { height: clamp(6.5rem, 21svh, 14rem); color: #d2c4a8; }
.reconnect { font-size: .86rem; color: #f1d6ac; text-underline-offset: .32em; text-decoration: underline; }
.hero-photo { width: clamp(9rem, 24svh, 17rem); aspect-ratio: 1; border-radius: var(--radius-md); overflow: hidden; background: white; }
.hero-photo img, .piece-art img { width: 100%; height: 100%; object-fit: contain; }
img.sample { transform: scale(1.48) translateY(-7%); }
.working { width: 2.5rem; height: 2.5rem; border-radius: 50%; border: 2px solid #647575; border-top-color: #fff4d9; animation: spin 1.25s linear infinite; }
@keyframes spin { to { transform: rotate(1turn); } }
@media (prefers-reduced-motion: reduce) { .working { animation: none; } }
.screen-note { position: absolute; inset: auto 0 0; padding: var(--space-6) var(--space-4) var(--space-3); background: linear-gradient(transparent, rgb(6 12 15 / .8)); font-size: .83rem; pointer-events: none; }
.screen-note span:last-child { flex-shrink: 0; }
.controls, .wardrobe { display: grid; padding: var(--space-4); gap: var(--space-3); }
.reveal { font-size: .8rem; color: var(--c-ink-2); }
.reveal input { min-width: 0; flex: 1; accent-color: var(--c-accent); cursor: ew-resize; }
.preview-settings, .metrics { font-size: .79rem; color: var(--c-ink-3); }
.preview-settings button:disabled { opacity: .62; cursor: not-allowed; }
.metrics { border-top: 1px solid var(--c-line-soft); padding-top: var(--space-2); }
.metrics summary { color: var(--c-ink-2); cursor: pointer; width: fit-content; }
.metrics .figures { user-select: text; white-space: pre-line; font-variant-numeric: tabular-nums; margin-block: var(--space-2); }
.file { cursor: pointer; }
.file:focus-within, .studio-page button:focus-visible { outline: 2px solid var(--c-accent); outline-offset: 2px; }
.filename { font-size: .8rem; flex: 1; text-overflow: ellipsis; overflow: hidden; white-space: nowrap; min-width: 5rem; }
.recorded-source { padding: var(--space-3); background: var(--c-accent-softer); border-radius: var(--radius-sm); }
.recorded-source b { color: var(--c-ink); font-size: .89rem; }
.recorded-source a { flex-shrink: 0; }
.formats { display: grid; grid-template-columns: repeat(3, 1fr); gap: var(--space-2); }
.formats button { display: flex; justify-content: center; align-items: center; gap: var(--space-2); border: 1px solid var(--c-line); }
.formats button[aria-pressed="true"], .piece[aria-pressed="true"] { border-color: var(--c-accent); background: var(--c-accent-softer); color: var(--c-accent-strong); }
.layout-symbol { display: flex; width: 1.45rem; height: 1.1rem; border: 1px solid currentColor; gap: 2px; padding: 2px; border-radius: 3px; }
.layout-symbol i { flex: 1; background: currentColor; opacity: .72; }
.layout-symbol.before i:first-child { opacity: .25; }
.other { font-size: .84rem; }
.other select { color: var(--c-ink); background: var(--c-bg-2); padding: var(--space-2); border: 1px solid var(--c-line); border-radius: var(--radius-xs); max-width: 100%; }
.finished, .binding { padding-block: var(--space-3); border-block: 1px solid var(--c-line); font-size: .91rem; }
.controls p.alert { color: var(--c-ink); padding: var(--space-3); background: var(--c-line-soft); border-inline-start: 3px solid var(--c-accent); }
.render-info { display: grid; gap: var(--space-2); flex: 1; font-size: .85rem; }
.render-info progress { accent-color: var(--c-accent); width: 100%; height: .65rem; }

.text-button { font-size: .8rem; line-height: 2; color: var(--c-accent-strong); }
.wardrobe h2 { font-size: 1.05rem; font-weight: 600; }
.pieces { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-2); }
.piece { min-width: 0; text-align: left; padding: var(--space-2); border-radius: var(--radius-sm); border: 1px solid transparent; display: grid; color: var(--c-ink); }
.piece:hover:not(:disabled) { border-color: var(--c-accent); }
.piece-art { display: grid; place-items: center; border-radius: var(--radius-xs); overflow: hidden; background: #fff; color: #616967; height: 6.5rem; }
.piece-art img { min-height: 0; max-height: 6.5rem; }
.piece-art svg { height: 5.5rem; }
.piece-name { margin-top: var(--space-2); font-size: .82rem; line-height: 1.35; overflow-wrap: anywhere; }
.piece small { color: var(--c-ink-3); font-size: .71rem; }
.piece:disabled:not([aria-pressed="true"]), .formats button:disabled, .text-button:disabled { opacity: .55; cursor: not-allowed; }
.offline h3 { color: var(--c-ink); font-size: .95rem; }
.offline ol { list-style: decimal; padding-left: 1.3rem; margin-block: var(--space-3); }
.offline li + li { margin-top: var(--space-2); }
.offline code { color: var(--c-ink); background: var(--c-line-soft); padding: .12em .3em; }
@media (max-width: 850px) {
  .studio-grid { grid-template-columns: minmax(0, 1fr); }
  .pieces { display: flex; overflow-x: auto; scroll-snap-type: x proximity; }
  .piece { flex: 0 0 8.5rem; scroll-snap-align: start; }
  .screen { height: clamp(19rem, 50svh, 34rem); }
  .pair canvas { max-height: clamp(19rem, 50svh, 34rem); }
}
@media (max-width: 520px) {
  .title-row, .toolbar, .buttons { gap: var(--space-2); }
  .controls, .wardrobe, .toolbar { padding: var(--space-3); }
  .segments button, .formats button, .buttons > .btn-primary, .buttons > .btn-ghost { padding: var(--space-2); font-size: .8rem; }
  .formats button { flex-direction: column; }
  .device { font-size: .72rem; }
  .stage-message { padding: var(--space-4); }
}
</style>
