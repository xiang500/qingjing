import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'
import vm from 'node:vm'
import { createRequire } from 'node:module'
import * as vue from 'vue'
import * as pinia from 'pinia'
import ts from 'typescript'

const requireModule = createRequire(import.meta.url)
async function sourceModule(path, extra = {}) {
  const input = await readFile(new URL(path, import.meta.url), 'utf8')
  const output = ts.transpileModule(input, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
  }).outputText
  const exports = {}
  vm.runInNewContext(output, {
    exports, require: requireModule, AbortController, DOMException, TextDecoder,
    ReadableStream, console, crypto: globalThis.crypto, ...extra,
  }, { filename: path })
  return exports
}

function fragments(value) {
  const bytes = new TextEncoder().encode(value)
  return new ReadableStream({
    start(controller) {
      for (let i = 0; i < bytes.length; i++) controller.enqueue(bytes.subarray(i, i + 1))
      controller.close()
    },
  })
}

test('SSE accepts CRLF and split UTF-8, ignores heartbeats and ends after done', async () => {
  const { readEventStream } = await sourceModule('../src/utils/sse.ts')
  const result = []
  await readEventStream(fragments(': heartbeat\r\n\r\nevent: delta\r\ndata: 你好\r\n\r\nevent: done\r\ndata: 9\r\n\r\n'),
    (event, data) => {
      result.push([event, data])
      return event === 'done'
    })
  assert.deepEqual(result, [['delta', '你好'], ['done', '9']])
})

test('SSE preserves prior events and rejects a connection missing a terminal frame', async () => {
  const { readEventStream } = await sourceModule('../src/utils/sse.ts')
  const received = []
  await assert.rejects(() => readEventStream(fragments('event: delta\ndata: 建议\n\n'), (event, text) => {
    received.push(text)
    return event === 'done'
  }), /连接提前中断/)
  assert.deepEqual(received, ['建议'])
})

test('stopping one generation cannot erase state or cancellation of the next', async () => {
  const flights = []
  const cancels = []
  const api = {
    fetchChatSessions: async () => [],
    cancelChatTurn: async (id, authorization) => { cancels.push({id, authorization}) },
    streamChat: (payload, handlers, signal) => new Promise((resolve, reject) => {
      flights.push({payload, handlers, signal, resolve, reject})
    }),
  }
  const { useAssistantStore } = await sourceModule('../src/stores/assistant.ts', {
    require: id => id === 'vue' ? vue : id === 'pinia' ? pinia : id === '@/api/ai' ? api : requireModule(id),
    window: { localStorage: { getItem: () => 'test-session' } },
  })
  const store = useAssistantStore(pinia.createPinia())
  const shown = []
  const disposeWatch = vue.watchEffect(() => { shown.push(store.messages.at(-1)?.content) })
  const first = store.send('第一轮')
  await vue.nextTick()
  flights[0].handlers.onDelta('即时内容')
  await vue.nextTick()
  assert.equal(shown.at(-1), '即时内容')
  store.stop()
  assert.equal(flights[0].signal.aborted, true)
  const second = store.send('第二轮')
  flights[0].reject(new DOMException('stop', 'AbortError'))
  await first
  assert.equal(store.sending, true)
  flights[0].handlers.onDelta('不应写入')
  flights[1].handlers.onDelta('新轮次')
  assert.equal(store.messages.at(-1).content, '新轮次')
  store.stop()
  assert.equal(flights[1].signal.aborted, true)
  assert.equal(cancels[1].id, flights[1].payload.requestId)
  assert.equal(cancels[1].authorization, 'test-session')
  flights[1].resolve()
  await second
  disposeWatch()
})
