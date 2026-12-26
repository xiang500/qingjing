import type { Channel, FrameMetrics, LayerBox, Preview } from './transport'
import { PreviewMeter, type Measurement } from './preview'

export interface LiveView {
  input: HTMLVideoElement
  original: HTMLCanvasElement
  output: HTMLCanvasElement
  selection: () => string
  loading: (id: string) => void
  permission: () => void
  preview: () => Preview
  displayed: (id: string, applied: boolean, fps: number, hint: FrameMetrics['hint'], stats?: Measurement) => void
}

async function prepare(socket: Channel, key: string) {
  const loading = await socket.read(20_000)
  if (loading instanceof ArrayBuffer || loading.type !== 'loading' || loading.id !== key) {
    throw new Error('无法确认当前款式。')
  }
  const ready = await socket.read(300_000)
  if (ready instanceof ArrayBuffer || ready.type !== 'ready' || ready.id !== key) {
    throw new Error('模型尚未就绪。')
  }
}

function encode(frame: HTMLCanvasElement, fast: boolean) {
  return new Promise<Blob>((resolve, reject) => frame.toBlob(blob => {
    if (blob) resolve(blob)
    else reject(new Error('相机画面编码失败。'))
  }, 'image/jpeg', fast ? .92 : .95))
}

function size(canvas: HTMLCanvasElement, w: number, h: number) {
  if (canvas.width !== w) canvas.width = w
  if (canvas.height !== h) canvas.height = h
}

function decode(packet: ArrayBuffer, layer: LayerBox | null | undefined): Promise<ImageBitmap | null> {
  if (!new Uint8Array(packet, 0, 1)[0]) return Promise.resolve(null)
  if (layer === undefined) {
    // A service started before the update still sends a full JPEG.
    return createImageBitmap(new Blob([new Uint8Array(packet, 1)], { type: 'image/jpeg' }))
  }
  if (!layer || !Number.isInteger(layer.width) || !Number.isInteger(layer.height) ||
      layer.width < 1 || layer.height < 1 || layer.width > 512 || layer.height > 576 ||
      packet.byteLength !== 1 + layer.width * layer.height * 4 ||
      ![layer.x, layer.y, layer.drawWidth, layer.drawHeight].every(Number.isFinite) ||
      layer.drawWidth <= 0 || layer.drawHeight <= 0) {
    throw new Error('衣物图层与相机画幅不匹配，请重新连接。')
  }
  const bytes = new Uint8ClampedArray(packet, 1)
  return createImageBitmap(new ImageData(bytes, layer.width, layer.height))
}

export async function live(socket: Channel, first: string, signal: AbortSignal, view: LiveView) {
  let current = first
  let mode = view.preview()
  let painting = Promise.resolve()
  let paintError: Error | undefined
  view.loading(current)
  await prepare(socket, current)
  signal.throwIfAborted()
  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia) {
    throw new Error('请从本机 localhost 打开页面，并允许相机权限。')
  }
  view.permission()
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: false, video: { facingMode: 'user', width: { ideal: 1280 }, height: { ideal: 960 }, frameRate: { ideal: 30 } },
  })
  const { input, original, output } = view
  const release = () => {
    stream.getTracks().forEach(track => track.stop())
    if (input.srcObject === stream) input.srcObject = null
  }
  signal.addEventListener('abort', release, { once: true })
  try {
    signal.throwIfAborted()
    input.srcObject = stream
    await input.play()
    // The returned layer can decode while the other slot captures a new pose.
    // At most one server request and one local display operation are outstanding.
    const slots = [document.createElement('canvas'), document.createElement('canvas')]
    const upload = document.createElement('canvas')
    const reduced = upload.getContext('2d', { alpha: false })
    const left = original.getContext('2d', { alpha: false })
    const right = output.getContext('2d', { alpha: false })
    if (!left || !right || !reduced) throw new Error('浏览器无法绘制试穿画面。')
    let slot = 0, lastFrame = -1, lastMotion = performance.now()
    let meter = new PreviewMeter()

    while (!signal.aborted) {
      if (paintError) throw paintError
      const key = view.selection()
      const profile = view.preview()
      if (current !== key || mode !== profile) {
        await painting
        if (paintError) throw paintError
        if (current !== key) {
          view.loading(key)
          socket.send({ type: 'select', garment: key })
          await prepare(socket, key)
          current = key
        }
        if (mode !== profile) {
          socket.send({ type: 'preview', preview: profile })
          mode = profile
        }
        meter = new PreviewMeter()
        lastMotion = performance.now()
        continue
      }
      if (!stream.active) throw new Error('摄像头已断开，请重新打开。')
      // The video element keeps counting source frames while RTV is busy.
      // currentTime is only a fallback for deduplication, never a frame counter.
      const sourceFrames = input.getVideoPlaybackQuality?.().totalVideoFrames
      const exposure = sourceFrames || input.currentTime
      if (input.readyState < 2 || !input.videoWidth || !input.videoHeight || exposure === lastFrame) {
        if (performance.now() - lastMotion > 7000) throw new Error('相机画面已停止，请重新打开。')
        await new Promise(resolve => window.setTimeout(resolve, 8))
        continue
      }
      lastFrame = exposure
      const started = performance.now()
      lastMotion = started
      const fast = profile === 'fast'
      const sourceScale = Math.min(1, 1280 / Math.max(input.videoWidth, input.videoHeight))
      const sw = Math.round(input.videoWidth * sourceScale / 4) * 4
      const sh = Math.round(input.videoHeight * sourceScale / 4) * 4
      const factor = Math.min(1, (fast ? 800 : 1024) / Math.max(sw, sh))
      const w = Math.round(sw * factor / 4) * 4
      const h = Math.round(sh * factor / 4) * 4
      const sample = slots[slot]
      const ctx = sample.getContext('2d', { alpha: false })
      if (!ctx) throw new Error('浏览器无法采集相机画面。')
      size(sample, sw, sh)
      ctx.setTransform(-1, 0, 0, 1, sw, 0)
      ctx.drawImage(input, 0, 0, sw, sh)
      // The original and the inference input must come from one exposure.
      if (factor < 1) {
        size(upload, w, h)
        reduced.drawImage(sample, 0, 0, w, h)
      }
      const stale = () => signal.aborted || view.selection() !== key || view.preview() !== profile
      const jpeg = await encode(factor < 1 ? upload : sample, fast)
      if (stale()) continue
      const sent = performance.now()
      socket.send(jpeg)
      const reply = await socket.read(120_000)
      const metrics = !(reply instanceof ArrayBuffer) && reply.type === 'frame' ? reply : undefined
      const packet = metrics ? await socket.read(120_000) : reply
      const received = performance.now()
      if (!(packet instanceof ArrayBuffer) || !packet.byteLength || new Uint8Array(packet, 0, 1)[0] > 1) {
        throw new Error('推理画面格式异常。')
      }
      if (stale()) continue
      await painting
      if (paintError) throw paintError
      if (stale()) continue
      slot = 1 - slot
      const layer = metrics?.layer
      painting = decode(packet, layer).then(image => {
        try {
          if (stale()) return
          if (image && !layer && (image.width !== w || image.height !== h)) {
            throw new Error('相机和结果画幅不同，请重新打开。')
          }
          size(original, sw, sh)
          size(output, sw, sh)
          left.drawImage(sample, 0, 0)
          if (image && layer) {
            right.drawImage(sample, 0, 0)
            right.drawImage(image, layer.x * sw / w, layer.y * sh / h,
              layer.drawWidth * sw / w, layer.drawHeight * sh / h)
          } else {
            right.drawImage(image ?? sample, 0, 0, sw, sh)
          }
          const exposureTimes = { start: started, sent, received, bytes: packet.byteLength, sourceFrames }
          const { fps, measurement } = meter.display(!!image, exposureTimes, profile, w, h, metrics)
          view.displayed(key, !!image, fps, metrics?.hint ?? '', measurement)
        } finally {
          image?.close()
        }
      }).catch((error: unknown) => {
        paintError = error instanceof Error ? error : new Error('无法显示试穿结果。')
      })
    }
  } finally {
    signal.removeEventListener('abort', release)
    release()
    await painting
  }
}
