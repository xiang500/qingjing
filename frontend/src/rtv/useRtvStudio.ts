import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { useRoute } from 'vue-router'
import { adoptRecommendation } from '@/api/ai'
import { fetchClothingDetail } from '@/api/clothing'
import { useAuthStore } from '@/stores/auth'
import type { Clothing } from '@/types/clothing'
import { binding, canLinkRtv, fittedPiece, itemNumber, saveBinding, type FittedPiece } from './binding'
import { catalog, channel, type Device, type FilmInfo, type FrameMetrics, type Layout, type Preview, type Progress } from './transport'
import { live } from './camera'
import { measurementText, type Measurement } from './preview'
import { exportFilm } from './export'

type Phase = 'idle' | 'connecting' | 'loading' | 'permission' | 'live' | 'upload' | 'render' | 'download'
interface Result {
  url: string
  filename: string
  layout: Layout
  info: FilmInfo
  pieces: FittedPiece[]
}

function message(error: unknown) {
  if (error instanceof DOMException) {
    if (error.name === 'NotAllowedError') return '相机权限未开启。可以在站点设置中允许访问。'
    if (error.name === 'NotFoundError') return '未找到摄像头，请改用本机视频。'
    if (error.name === 'NotReadableError') return '摄像头可能正在被其他程序使用。'
  }
  return error instanceof Error ? error.message : '试穿暂时不可用，请重新连接。'
}

export function useRtvStudio(itemId?: number) {
  const mode = ref<'live' | 'film'>('live')
  const phase = ref<Phase>('idle')
  const busy = computed(() => phase.value !== 'idle')
  const error = ref('')
  const device = shallowRef<Device>()
  const checking = ref(false)
  const note = ref('')
  const current = ref('')
  const second = ref('')
  const layout = ref<Layout>('single')
  const loadingId = ref('')
  const options = computed(() => device.value?.garments ?? [])
  const available = computed(() => options.value.filter(item => item.ready))
  const selected = computed(() => options.value.find(item => item.id === current.value))
  const alternatives = computed(() => available.value.filter(item => item.id !== current.value))
  const nameOf = (id: string) => options.value.find(item => item.id === id)?.name ?? id
  const camera = ref<HTMLVideoElement>()
  const original = ref<HTMLCanvasElement>()
  const output = ref<HTMLCanvasElement>()
  const shown = ref(false)
  const applied = ref(false)
  const fps = ref(0)
  const quality = ref<Preview>('fast')
  const previewMode = () => device.value?.liveMetrics ? quality.value : 'detail'
  const hint = ref<FrameMetrics['hint']>('')
  const measurement = shallowRef<Measurement>()
  const copyStatus = ref('')
  const diagnostics = computed(() => measurement.value
    ? measurementText(measurement.value, !!device.value?.mesa, selected.value?.kind === 'sequence')
    : '')
  const reveal = ref(0)
  const source = shallowRef<File>()
  const sourceUrl = ref('')
  const recordedHere = ref(false)
  const previewUrl = ref('')
  const result = shallowRef<Result>()
  const lastLive = shallowRef<FittedPiece>()
  const progress = shallowRef<Progress>()
  const fraction = ref(0)
  const seconds = ref(0)
  const maxBytes = computed(() => device.value?.maxBytes ?? 250 * 1024 * 1024)
  const maxSeconds = computed(() => device.value?.maxSeconds ?? 60)
  const canStart = computed(() => !!device.value?.gpu && !checking.value && !busy.value && !!selected.value?.ready &&
    (mode.value === 'live' || (!!source.value && (layout.value !== 'duo' ||
      alternatives.value.some(item => item.id === second.value)))))
  const auth = useAuthStore()
  const route = useRoute()
  const target = shallowRef<Clothing>()
  const linked = ref('')
  const linkTip = ref('')
  let reported = false
  let check: AbortController | undefined
  let task: AbortController | undefined
  let disposed = false
  let recorder: MediaRecorder | undefined
  let clock: number | undefined
  let frameExpiry: number | undefined

  async function refresh() {
    if (busy.value) return
    check?.abort()
    const active = new AbortController()
    check = active
    checking.value = true
    note.value = ''
    const timeout = window.setTimeout(() => active.abort(), 5000)
    try {
      const info = await catalog(active.signal)
      if (check !== active || disposed) return
      device.value = info
      const match = info.garments.find(g => g.custom && g.ready && g.id === linked.value)
      current.value = match?.id ?? available.value.find(g => g.id === current.value)?.id ?? available.value[0]?.id ?? ''
      lastLive.value = undefined
      second.value = alternatives.value[0]?.id ?? ''
      if (!info.gpu) note.value = '推理服务已连接，但没有可用的 CUDA 显卡。'
      else if (!available.value.length) note.value = '没有就绪的衣物，请在推理电脑上准备权重。'
      else if (info.busy) note.value = '显卡有任务在运行，完成后可开始试穿。'
      if (linked.value && !match) linkTip.value = '这件衣服关联的权重当前不可用。下方为其他已训练款。'
    } catch (problem) {
      if (check !== active || disposed) return
      device.value = undefined
      note.value = message(problem)
    } finally {
      window.clearTimeout(timeout)
      if (check === active) checking.value = false
    }
  }

  async function loadItem() {
    if (!itemId) return
    if (!auth.token) {
      linkTip.value = '请登录后关联衣橱单品。当前可试穿已训练款。'
      return
    }
    try {
      const row = await fetchClothingDetail(itemId)
      if (disposed || row.id !== itemId) return
      if (!canLinkRtv(row)) {
        linkTip.value = '自有款仅支持关联上衣和外套。当前可试穿已训练款。'
        return
      }
      target.value = row
      const saved = binding(auth.user?.id, itemId)
      if (!saved || saved.created !== row.createdAt) return
      linked.value = saved.id
      const match = available.value.find(g => g.id === saved.id && g.custom)
      if (match && !busy.value) choose(match.id)
      else if (device.value && !match) linkTip.value = '对应的自有款尚未准备好。这里显示的是其他已训练款。'
    } catch {
      if (!disposed) linkTip.value = '衣橱单品读取失败，仍可选择已训练款。'
    }
  }

  function link(unlink = false) {
    if (!auth.user || !target.value || busy.value) return
    if (!unlink && !selected.value?.custom) return
    try {
      saveBinding(auth.user.id, target.value, unlink ? undefined : selected.value)
      lastLive.value = undefined
      linked.value = unlink ? '' : current.value
      linkTip.value = unlink ? '已解除本机关联。' : '已在本机为这件衣物记住专属权重。'
    } catch {
      linkTip.value = '无法保存，请检查浏览器是否允许本地存储。'
    }
  }

  function onApplied(id: string) {
    const rec = itemNumber(route.query.recommendation)
    if (reported || !rec || !itemId || !auth.user || !target.value || linked.value !== id ||
        !options.value.some(g => g.id === id && g.custom)) return
    const saved = binding(auth.user.id, itemId)
    if (saved?.id !== id || saved.created !== target.value.createdAt) return
    reported = true
    void adoptRecommendation(rec, 'TRY_ON', itemId).catch(() => { reported = false })
  }

  function clearStats() {
    window.clearTimeout(frameExpiry)
    fps.value = 0
    measurement.value = undefined
    hint.value = ''
    copyStatus.value = ''
  }

  function setPreview(value: Preview) {
    if (!device.value?.liveMetrics || value === quality.value || seconds.value ||
        (busy.value && phase.value !== 'live')) return
    quality.value = value
    applied.value = false
    clearStats()
  }

  async function copyStats() {
    const text = diagnostics.value
    if (!text) return
    try {
      await navigator.clipboard.writeText(text)
      copyStatus.value = '已复制耗时数据'
    } catch {
      copyStatus.value = '请选中上方文字手动复制'
    }
  }

  function choose(id: string) {
    if (current.value === id || (busy.value && phase.value !== 'live') || seconds.value) return
    if (!available.value.some(g => g.id === id)) return
    const previous = current.value
    clearStats()
    current.value = id
    lastLive.value = undefined
    if (second.value === id || !second.value) second.value = previous || alternatives.value[0]?.id || ''
    applied.value = false
    if (phase.value === 'live') {
      loadingId.value = id
      phase.value = 'loading'
      shown.value = false
    }
  }

  function discardResult() {
    if (result.value) URL.revokeObjectURL(result.value.url)
    result.value = undefined
  }

  function setFile(file?: File, captured = false) {
    if (busy.value) return
    error.value = ''
    if (file && (!file.size || file.size > maxBytes.value || !/\.(mp4|mov|webm|m4v)$/i.test(file.name))) {
      error.value = '请选择不超过 250 MB 的 MP4、MOV 或 WebM 视频。'
      return
    }
    if (sourceUrl.value) URL.revokeObjectURL(sourceUrl.value)
    discardResult()
    source.value = file
    sourceUrl.value = file ? URL.createObjectURL(file) : ''
    recordedHere.value = !!file && captured
    if (file) mode.value = 'film'
  }

  function preview(blob?: Blob) {
    if (previewUrl.value) URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = blob ? URL.createObjectURL(blob) : ''
  }

  function stopRecording() {
    window.clearInterval(clock)
    seconds.value = 0
    if (recorder && recorder.state !== 'inactive') recorder.stop()
    recorder = undefined
  }

  function stop() {
    stopRecording()
    const old = task
    task = undefined
    old?.abort()
    phase.value = 'idle'
    progress.value = undefined
    fraction.value = reveal.value = 0
    clearStats()
    applied.value = shown.value = false
    preview()
    for (const canvas of [original.value, output.value]) {
      if (canvas) canvas.width = canvas.height = 1
    }
  }

  function useMode(next: 'film' | 'live') {
    if (mode.value === next || busy.value) return
    error.value = ''
    mode.value = next
  }

  // Record the original camera stream so multiple outfits use exactly the same motion.
  // The input has no audio track. The video is sent to the local GPU only on explicit export.
  function record() {
    const stream = camera.value?.srcObject
    const active = task
    if (phase.value !== 'live' || !active || !(stream instanceof MediaStream) || seconds.value) return
    if (source.value || result.value) {
      error.value = '请先到「视频成片」下载需要的原片和成片，再移除上次的原片。'
      return
    }
    if (typeof MediaRecorder === 'undefined') {
      error.value = '此浏览器不支持录制，仍可在视频模式选择本机原片。'
      return
    }
    try {
      const mime = ['video/webm;codecs=vp8', 'video/webm', 'video/mp4'].find(m => MediaRecorder.isTypeSupported(m))
      if (!mime) throw new Error('不支持录制格式，请改用本机视频。')
      const recording = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 8_000_000 })
      const now = new Date()
      const stamp = [now.getFullYear(), now.getMonth() + 1, now.getDate(), now.getHours(),
        now.getMinutes(), now.getSeconds()].map(value => String(value).padStart(2, '0')).join('')
      const parts: Blob[] = []
      recording.ondataavailable = event => { if (event.data.size) parts.push(event.data) }
      recording.onstop = () => {
        if (task !== active || disposed) return
        if (!parts.length) {
          error.value = '浏览器没有录到画面，请保持页面可见后再试。'
          return
        }
        const actual = recording.mimeType || parts[0].type || mime
        const ext = actual.startsWith('video/mp4') ? 'mp4' : 'webm'
        const file = new File(parts, 'lightness-original-' + stamp + '.' + ext, { type: actual })
        stop()
        setFile(file, true)
      }
      recording.onerror = () => {
        recording.onstop = null
        stopRecording()
        error.value = '本机录制中断，请换用上传原片。'
      }
      recording.start(500)
      recorder = recording
      seconds.value = 8
      clock = window.setInterval(() => {
        if (--seconds.value <= 0) stopRecording()
      }, 1000)
    } catch (problem) {
      error.value = message(problem)
    }
  }

  function snapshot() {
    if (!output.value || !applied.value || phase.value !== 'live') return
    const key = current.value
    output.value.toBlob(blob => {
      if (!blob || disposed) return
      const anchor = document.createElement('a')
      anchor.href = URL.createObjectURL(blob)
      anchor.download = 'lightness-' + key + '.png'
      anchor.click()
      window.setTimeout(() => URL.revokeObjectURL(anchor.href), 2000)
    }, 'image/png')
  }

  async function start() {
    if (!canStart.value) return
    error.value = ''
    const active = new AbortController()
    task = active
    const first = current.value
    const kind = layout.value
    const file = source.value
    phase.value = 'connecting'
    function loading(id: string) {
      loadingId.value = id
      phase.value = 'loading'
      progress.value = undefined
      shown.value = false
      preview()
    }
    try {
      if (mode.value === 'live') {
        lastLive.value = undefined
        if (!camera.value || !original.value || !output.value) throw new Error('预览画面未就绪。')
        const socket = channel(active.signal, {
          type: 'live', garment: first, preview: previewMode(), metrics: !!device.value?.liveMetrics,
          layers: !!device.value?.liveLayers,
        })
        await live(socket, first, active.signal, {
          input: camera.value, original: original.value, output: output.value,
          selection: () => current.value,
          preview: previewMode,
          loading,
          permission: () => { phase.value = 'permission' },
          displayed: (id, hit, rate, framing, stats) => {
            phase.value = 'live'
            shown.value = true
            fps.value = rate
            if (hit) {
              window.clearTimeout(frameExpiry)
              frameExpiry = window.setTimeout(() => { fps.value = 0 }, 1000)
            }
            hint.value = framing
            if (stats) measurement.value = stats
            applied.value = hit
            if (hit && id === current.value) {
              if (lastLive.value?.id !== id) lastLive.value = fittedPiece(auth.user?.id, options.value, id, true)
              onApplied(id)
            }
          },
        })
      } else if (file) {
        const socket = channel(active.signal, {
          type: 'film', garment: first, second: second.value, layout: kind, bytes: file.size,
        })
        const film = await exportFilm(socket, file, {
          loading,
          uploading: value => { phase.value = 'upload'; fraction.value = value },
          receiving: value => { phase.value = 'download'; fraction.value = value },
          progress: value => { phase.value = 'render'; progress.value = value },
          preview,
        })
        active.signal.throwIfAborted()
        discardResult()
        result.value = {
          url: URL.createObjectURL(film.blob), info: film.info, layout: kind,
          pieces: film.info.stats.map(s => fittedPiece(auth.user?.id, options.value, s.id, s.applied > 0)),
          filename: 'lightness-' + kind + '-' + film.info.stats.map(s => s.id).join('-') + '.mp4',
        }
        for (const item of film.info.stats) if (item.applied) onApplied(item.id)
      }
    } catch (problem) {
      if (task === active && !active.signal.aborted) error.value = message(problem)
    } finally {
      if (task === active) stop()
    }
  }

  function hideCamera() {
    if (document.hidden && mode.value === 'live' && busy.value) stop()
  }
  onMounted(() => {
    document.addEventListener('visibilitychange', hideCamera)
    window.addEventListener('pagehide', stop)
    void refresh()
    void loadItem()
  })
  onBeforeUnmount(() => {
    disposed = true
    check?.abort()
    document.removeEventListener('visibilitychange', hideCamera)
    window.removeEventListener('pagehide', stop)
    stop()
    setFile()
  })
  return {
    mode, phase, busy, error, device, checking, note, current, second, layout, loadingId, options,
    available, selected, alternatives, nameOf, camera, original, output, shown, applied, fps, reveal,
    quality, setPreview, hint, diagnostics, copyStatus, copyStats,
    source, sourceUrl, recordedHere, previewUrl, result, progress, fraction, seconds, maxSeconds, canStart, target,
    linked, linkTip, lastLive, refresh, choose, link, setFile, discardResult, useMode, start, stop, record, snapshot,
  }
}
