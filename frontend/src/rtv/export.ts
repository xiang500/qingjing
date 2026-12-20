import type { Channel, FilmInfo, Progress } from './transport'

interface Job {
  loading: (id: string) => void
  uploading: (fraction: number) => void
  receiving: (fraction: number) => void
  progress: (info: Progress) => void
  preview: (image: Blob) => void
}

export async function exportFilm(socket: Channel, source: File, job: Job) {
  const upload = await socket.read(20_000)
  if (upload instanceof ArrayBuffer || upload.type !== 'upload') throw new Error('RTV 未接受这段视频。')
  await socket.upload(source, job.uploading)
  let info: FilmInfo | undefined
  let size = 0
  const chunks: ArrayBuffer[] = []
  while (true) {
    const packet = await socket.read(300_000)
    if (packet instanceof ArrayBuffer) {
      if (info) {
        size += packet.byteLength
        if (size > info.bytes) throw new Error('收到的文件大于预计大小，已停止。')
        chunks.push(packet)
        job.receiving(size / info.bytes)
      } else {
        job.preview(new Blob([packet], { type: 'image/jpeg' }))
      }
    } else if (packet.type === 'loading') {
      job.loading(packet.id)
    } else if (packet.type === 'progress') {
      job.progress(packet)
    } else if (packet.type === 'file') {
      if (info || !(packet.bytes > 0 && packet.bytes <= 500 * 1024 * 1024)) throw new Error('成片大小异常。')
      info = packet
      job.receiving(0)
    } else if (packet.type === 'complete') {
      if (!info || size !== info.bytes) throw new Error('成片没有接收完整，请重新导出。')
      return { info, blob: new Blob(chunks, { type: 'video/mp4' }) }
    }
  }
}
