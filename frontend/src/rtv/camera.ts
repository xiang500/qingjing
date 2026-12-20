import type { Channel } from './transport'

export interface LiveView {
  input: HTMLVideoElement
  original: HTMLCanvasElement
  output: HTMLCanvasElement
  selection: () => string
  loading: (id: string) => void
  permission: () => void
  displayed: (id: string, applied: boolean, fps: number) => void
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

function encode(frame: HTMLCanvasElement) {
  return new Promise<Blob>((resolve, reject) => frame.toBlob(blob => {
    if (blob) resolve(blob)
    else reject(new Error('相机画面编码失败。'))
  }, 'image/jpeg', .95))
}

function size(canvas: HTMLCanvasElement, w: number, h: number) {
  if (canvas.width !== w) canvas.width = w
  if (canvas.height !== h) canvas.height = h
}

export async function live(socket: Channel, first: string, signal: AbortSignal, view: LiveView) {
  let current = first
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
    const sample = document.createElement('canvas')
    const ctx = sample.getContext('2d', { alpha: false })
    const left = original.getContext('2d', { alpha: false })
    const right = output.getContext('2d', { alpha: false })
    if (!ctx || !left || !right) throw new Error('浏览器无法绘制试穿画面。')
    let lastFrame = -1, lastMotion = performance.now()
    let timestamps: number[] = []
    while (!signal.aborted) {
      const key = view.selection()
      if (current !== key) {
        view.loading(key)
        socket.send({ type: 'select', garment: key })
        await prepare(socket, key)
        current = key
        lastMotion = performance.now()
        timestamps = []
        continue
      }
      if (!stream.active) throw new Error('摄像头已断开，请重新打开。')
      if (input.readyState < 2 || !input.videoWidth || input.currentTime === lastFrame) {
        if (performance.now() - lastMotion > 7000) throw new Error('相机画面已停止，请重新打开。')
        await new Promise(resolve => window.setTimeout(resolve, 12))
        continue
      }
      lastFrame = input.currentTime
      lastMotion = performance.now()
      const factor = Math.min(1, 1024 / Math.max(input.videoWidth, input.videoHeight))
      const w = Math.round(input.videoWidth * factor / 4) * 4
      const h = Math.round(input.videoHeight * factor / 4) * 4
      size(sample, w, h)
      ctx.setTransform(-1, 0, 0, 1, w, 0)
      ctx.drawImage(input, 0, 0, w, h)
      // Wait for each reply before sampling another exposure. Never queue old poses.
      const jpeg = await encode(sample)
      signal.throwIfAborted()
      socket.send(await jpeg.arrayBuffer())
      const packet = await socket.read(120_000)
      if (!(packet instanceof ArrayBuffer) || packet.byteLength < 3) throw new Error('推理画面格式异常。')
      if (current !== view.selection()) continue
      const image = await createImageBitmap(new Blob([packet.slice(1)], { type: 'image/jpeg' }))
      try {
        signal.throwIfAborted()
        if (current !== view.selection()) continue
        if (image.width !== w || image.height !== h) throw new Error('相机和结果画幅不同，请重新打开。')
        size(original, w, h)
        size(output, w, h)
        left.drawImage(sample, 0, 0)
        right.drawImage(image, 0, 0)
        const now = performance.now()
        timestamps = timestamps.filter(t => now - t < 1000)
        timestamps.push(now)
        view.displayed(current, new Uint8Array(packet, 0, 1)[0] === 1, timestamps.length)
      } finally {
        image.close()
      }
    }
  } finally {
    signal.removeEventListener('abort', release)
    release()
  }
}
