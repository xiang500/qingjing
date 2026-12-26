export interface RtvItem {
  id: string
  name: string
  kind: 'upper' | 'sequence'
  custom: boolean
  ready: boolean
  thumb: string | null
}

export interface Device {
  version: number
  gpu: string | null
  mesa?: boolean
  liveMetrics?: boolean
  liveLayers?: boolean
  busy: boolean
  garments: RtvItem[]
  maxBytes: number
  maxSeconds: number
}

export type Layout = 'single' | 'before' | 'duo'
export interface Progress {
  type: 'progress'
  pass: number
  count: number
  applied: number
  total: number
}

export interface FilmInfo {
  type: 'file'
  width: number
  height: number
  fps: number
  bytes: number
  stats: Array<{ id: string; frames: number; applied: number }>
}

export type Preview = 'fast' | 'detail'

export interface LayerBox {
  width: number
  height: number
  x: number
  y: number
  drawWidth: number
  drawHeight: number
}

export interface FrameMetrics {
  type: 'frame'
  pipeline?: 'parallel' | 'crop' | 'standard' | 'baseline'
  layer?: LayerBox | null
  hint: '' | 'multiple' | 'full' | 'mask'
  mixed: boolean
  ms: {
    body: number
    parts: number
    mesh: number
    garment: number
    blend: number
    codec: number
    service: number
  }
}

type ResponseMessage = Progress | FilmInfo | FrameMetrics
  | { type: 'ready' | 'loading'; id: string; pass?: number }
  | { type: 'upload' | 'complete' }
  | { type: 'error'; message: string }

const host = '127.0.0.1:8788'
const unavailable = '未连接到本机 RTV。请先在显卡电脑上启动推理服务，再点重新连接。'
export const localPage = ['127.0.0.1', 'localhost', '[::1]'].includes(location.hostname)
  && ['5173', '4173'].includes(location.port)

export async function catalog(signal: AbortSignal): Promise<Device> {
  if (!localPage) throw new Error('请在推理电脑上通过 localhost:5173 或 localhost:4173 打开轻境。')
  let res: Response
  try {
    res = await fetch('http://' + host + '/v1/catalog', {
      signal, credentials: 'omit', referrerPolicy: 'no-referrer', cache: 'no-store', redirect: 'error',
    })
  } catch {
    throw new Error(unavailable)
  }
  if (!res.ok) throw new Error(unavailable)
  const info: Device = await res.json()
  if (info.version !== 1 || !Array.isArray(info.garments)) throw new Error('RTV 服务版本与当前页面不匹配。')
  return info
}

/** One consumer and one in-flight camera frame. Binary video chunks are never base64 encoded. */
export function channel(signal: AbortSignal, request: object) {
  signal.throwIfAborted()
  if (!localPage) throw new Error('请从本机轻境页面连接 RTV。')
  const socket = new WebSocket('ws://' + host + '/v1/try-on')
  socket.binaryType = 'arraybuffer'
  type Packet = ArrayBuffer | ResponseMessage
  const pending: Packet[] = []
  let reader: { resolve: (value: Packet) => void; reject: (error: Error) => void } | undefined
  let problem: Error | undefined
  let timeout: number | undefined

  function fail(error: Error) {
    problem ??= error
    window.clearTimeout(timeout)
    reader?.reject(problem)
    reader = undefined
    if (socket.readyState < WebSocket.CLOSING) socket.close()
  }
  function cancel() {
    pending.length = 0
    fail(new DOMException('已取消', 'AbortError'))
  }
  function send(data: ArrayBuffer | object) {
    signal.throwIfAborted()
    if (socket.readyState !== WebSocket.OPEN) throw problem ?? new Error(unavailable)
    socket.send(data instanceof ArrayBuffer || data instanceof Blob ? data : JSON.stringify(data))
  }
  signal.addEventListener('abort', cancel, { once: true })
  socket.onopen = () => {
    if (!signal.aborted) send(request)
  }
  socket.onmessage = event => {
    if (signal.aborted || problem) return
    try {
      const packet: Packet = event.data instanceof ArrayBuffer ? event.data : JSON.parse(event.data)
      if (!(packet instanceof ArrayBuffer) && packet.type === 'error') {
        fail(new Error(packet.message))
        return
      }
      if (reader) {
        window.clearTimeout(timeout)
        reader.resolve(packet)
        reader = undefined
      } else pending.push(packet)
    } catch {
      fail(new Error('RTV 回复格式异常，请重连。'))
    }
  }
  socket.onerror = () => fail(new Error(unavailable))
  socket.onclose = () => {
    signal.removeEventListener('abort', cancel)
    fail(new Error('RTV 连接已断开，请重新连接。'))
  }
  async function read(wait = 180_000): Promise<Packet> {
    signal.throwIfAborted()
    const packet = pending.shift()
    if (packet !== undefined) return packet
    if (problem) throw problem
    return new Promise<Packet>((resolve, reject) => {
      reader = { resolve, reject }
      timeout = window.setTimeout(() => fail(new Error('等待推理超时，请查看本机 RTV 终端。')), wait)
    })
  }
  async function upload(file: File, progress: (fraction: number) => void) {
    const step = 512 * 1024
    for (let offset = 0; offset < file.size; offset += step) {
      while (socket.bufferedAmount > step * 4) {
        signal.throwIfAborted()
        if (problem) throw problem
        await new Promise(resolve => window.setTimeout(resolve, 24))
      }
      const chunk = await file.slice(offset, offset + step).arrayBuffer()
      send(chunk)
      progress((offset + chunk.byteLength) / file.size)
    }
  }
  return { read, send, upload }
}

export type Channel = ReturnType<typeof channel>
