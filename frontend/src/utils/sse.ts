/**
 * Parses UTF-8 server-sent events independently of network chunk boundaries.
 * A transport that closes before a complete terminal frame is reported as interrupted.
 */
export async function readEventStream(
  body: ReadableStream<Uint8Array>,
  dispatch: (event: string, data: string) => boolean,
): Promise<void> {
  const reader = body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let event = 'message'
  let data: string[] = []
  let eventSize = 0
  let terminal = false

  function accept(line: string): void {
    if (line === '') {
      if (data.length) terminal = dispatch(event, data.join('\n'))
      event = 'message'
      data = []
      eventSize = 0
      return
    }
    if (line.startsWith(':')) return
    const colon = line.indexOf(':')
    const field = colon < 0 ? line : line.slice(0, colon)
    let value = colon < 0 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) value = value.slice(1)
    if (field === 'event') event = value
    if (field === 'data') {
      eventSize += value.length + 1
      if (eventSize > 256_000) throw new Error('AI 响应超过单条事件大小限制')
      data.push(value)
    }
  }

  function drain(final: boolean): void {
    let start = 0
    for (let index = 0; index < buffer.length && !terminal; index++) {
      const char = buffer[index]
      if (char !== '\r' && char !== '\n') continue
      if (!final && char === '\r' && index === buffer.length - 1) break
      accept(buffer.slice(start, index))
      if (char === '\r' && buffer[index + 1] === '\n') index++
      start = index + 1
    }
    buffer = buffer.slice(start)
    if (buffer.length > 256_000) throw new Error('AI 响应超过单条事件大小限制')
  }

  try {
    while (!terminal) {
      const { done, value } = await reader.read()
      buffer += decoder.decode(value, { stream: !done })
      drain(done)
      if (done) break
    }
    if (!terminal) throw new Error('连接提前中断，已保留收到的内容。可以重试。')
  } finally {
    try {
      await reader.cancel()
    } catch {
      // The response may already have been aborted by the caller.
    }
    reader.releaseLock()
  }
}
