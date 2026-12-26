import type { FrameMetrics, Preview } from './transport'

interface Sample {
  ms: FrameMetrics['ms']
  hit: boolean
  start: number
  received: number
  sourceFrames?: number
  at: number
  latency: number
  capture: number
  transit: number
  paint: number
  bytes: number
}

interface Exposure {
  start: number
  sourceFrames?: number
  sent: number
  received: number
  bytes: number
}

export interface Measurement {
  mode: Preview
  mixed: boolean
  size: string
  count: number
  hits: number
  sourceFps?: number
  replies: number
  pipeline: FrameMetrics['pipeline']
  fps: number
  latency: number
  slow: number
  service: number
  stages: string
  browser: string
}

function percentile(values: number[], fraction: number) {
  values.sort((a, b) => a - b)
  return Math.round(values[Math.ceil(values.length * fraction) - 1])
}

function rate(frames: number, elapsed: number) {
  return Math.round(frames * 10_000 / Math.max(1, elapsed)) / 10
}

/** Keep timing and counters only. Never retain pixels or device identifiers. */
export class PreviewMeter {
  private samples: Sample[] = []
  private arrivals: number[] = []
  private warmup = 2
  private updated = 0

  display(hit: boolean, exposure: Exposure, mode: Preview, width: number, height: number,
    frame?: FrameMetrics): { fps: number; measurement?: Measurement } {
    const at = performance.now()
    this.arrivals = this.arrivals.filter(t => at - t < 1000)
    if (hit) this.arrivals.push(at)
    const fps = this.arrivals.length
    if (!frame) return { fps }
    if (this.warmup > 0) {
      this.warmup--
      return { fps }
    }
    const { start, sent, received, bytes, sourceFrames } = exposure
    this.samples.push({
      at, hit, start, received, sourceFrames, latency: at - start, ms: frame.ms, bytes,
      capture: sent - start, transit: Math.max(0, received - sent - frame.ms.service), paint: at - received,
    })
    if (this.samples.length > 24) this.samples.shift()
    const n = this.samples.length
    if (n < 5 || at - this.updated < 500) return { fps }
    this.updated = at
    const first = this.samples[0]
    // Count arrivals after the first timestamp, including misses. A miss still
    // consumed a service round trip even though the page showed the original.
    const windowSamples = this.samples.slice(1)
    const durations = windowSamples.map(s => s.latency)
    const hits = windowSamples.filter(s => s.hit).length
    const sourceFps = first.sourceFrames && sourceFrames && sourceFrames > first.sourceFrames
      ? rate(sourceFrames - first.sourceFrames, start - first.start) : undefined
    const median = (key: keyof FrameMetrics['ms']) => {
      // Misses can return early, before some stages are reached.
      const values = windowSamples.map(s => s.ms[key]).filter(Number.isFinite)
      return values.length ? percentile(values, .5) : '—'
    }
    const local = (key: 'capture' | 'transit' | 'paint' | 'bytes') => percentile(windowSamples.map(s => s[key]), .5)
    const measurement: Measurement = {
      mode, mixed: frame.mixed, size: '识别 ' + width + ' × ' + height, count: n - 1,
      pipeline: frame.pipeline, hits, sourceFps, replies: rate(n - 1, received - first.received),
      fps: rate(hits, at - first.at),
      latency: percentile(durations, .5), slow: percentile(durations, .9),
      service: percentile(windowSamples.map(s => s.ms.service), .5),
      browser: [
        '采集压缩 ' + local('capture'), '传输与排队约 ' + local('transit'),
        '浏览器绘制 ' + local('paint'), '每帧回传 ' + Math.round(local('bytes') / 1024) + ' KiB',
      ].join(' · '),
      stages: [
        '人体 ' + median('body'), '部位 ' + median('parts'), '网格 ' + median('mesh'),
        '衣物 ' + median('garment'), '边缘 ' + median('blend'), '解码与打包 ' + median('codec'),
      ].join(' · '),
    }
    return { fps, measurement }
  }
}

export function measurementText(data: Measurement, mesa: boolean, sequence: boolean) {
  const pipeline = data.pipeline === 'parallel' ? '网格与部位并行'
    : data.pipeline === 'baseline' ? '基准模式'
    : data.pipeline === 'crop' ? '单人全身优化' : ''
  const hint = data.hits < data.count * .8
    ? (sequence ? '多帧未生成衣物，请单人入镜并留出头顶和脚边。' : '多帧未生成衣物，请保持单人居中，肩腰完整入镜。')
    : data.sourceFps === undefined ? '无法估算输入帧率，可下载 8 秒原片对照。'
    : data.sourceFps < 15 && data.sourceFps <= data.replies * 1.25
      ? '输入帧率较低，可补光后用 Windows 相机对照。'
      : data.sourceFps > data.replies * 1.5 ? '输入快于回包，优先检查服务与传输耗时。' : ''
  return [
    ['RTV', sequence ? '全身' : '上衣', mesa ? 'Mesa' : '默认 EGL',
      data.mode === 'fast' ? '流畅' : '精细', pipeline, data.mixed ? '生成器混合精度' : '生成器常规精度', data.size].filter(Boolean).join(' · '),
    '帧/秒　相机输入估算 ' + (data.sourceFps ?? '—') + ' · 服务回包 ' + data.replies + ' · 有效试穿 ' + data.fps,
    '最近 ' + data.count + ' 帧中有 ' + data.hits + ' 帧显示衣物。' + hint,
    '采集到显示中位数 ' + data.latency + ' ms，P90 ' + data.slow + ' ms，本机推理服务中位数 ' + data.service + ' ms',
    '各环节中位数（ms）  ' + data.stages,
    data.pipeline === 'parallel' ? '网格与部位耗时可重叠，请以服务总耗时为准。' : '',
    '相机与传输（ms）  ' + data.browser,
  ].filter(Boolean).join('\n')
}
