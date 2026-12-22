import type { FrameMetrics, Preview } from './transport'

interface Sample {
  ms: FrameMetrics['ms']
  at: number
  latency: number
  capture: number
  transit: number
  paint: number
  bytes: number
}

interface Exposure {
  start: number
  sent: number
  received: number
  bytes: number
}

export interface Measurement {
  mode: Preview
  mixed: boolean
  size: string
  count: number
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

/** Keep durations only. Do not retain pixels, garment names or device identifiers. */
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
    if (!hit || !frame) return { fps }
    if (this.warmup > 0) {
      this.warmup--
      return { fps }
    }
    const { start, sent, received, bytes } = exposure
    this.samples.push({
      at, latency: at - start, ms: frame.ms, bytes,
      capture: sent - start, transit: Math.max(0, received - sent - frame.ms.service), paint: at - received,
    })
    if (this.samples.length > 24) this.samples.shift()
    const n = this.samples.length
    if (n < 5 || at - this.updated < 500) return { fps }
    this.updated = at
    const durations = this.samples.map(s => s.latency)
    const median = (key: keyof FrameMetrics['ms']) => percentile(this.samples.map(s => s.ms[key]), .5)
    const local = (key: 'capture' | 'transit' | 'paint' | 'bytes') => percentile(this.samples.map(s => s[key]), .5)
    const measurement: Measurement = {
      mode, mixed: frame.mixed, size: '识别 ' + width + ' × ' + height, count: n,
      fps: Math.round((n - 1) * 10_000 / Math.max(1, at - this.samples[0].at)) / 10,
      latency: percentile(durations, .5), slow: percentile(durations, .9),
      service: median('service'),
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
  return [
    ['RTV', sequence ? '全身' : '上衣', mesa ? 'Mesa' : '默认 EGL',
      data.mode === 'fast' ? '流畅' : '精细', data.mixed ? '生成器混合精度' : '生成器常规精度', data.size].join(' · '),
    '最近 ' + data.count + ' 个有效试穿帧，平均 ' + data.fps + ' 帧/秒',
    '采集到显示中位数 ' + data.latency + ' ms，P90 ' + data.slow + ' ms，本机推理服务中位数 ' + data.service + ' ms',
    '各环节中位数（ms）  ' + data.stages,
    '相机与传输（ms）  ' + data.browser,
  ].join('\n')
}
