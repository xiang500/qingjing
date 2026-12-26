"""Loopback-only transport. No public file routes, account cookies or camera drivers."""
from __future__ import annotations

import asyncio
import io
import json
import logging
import os
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from threading import Event
from time import perf_counter
from urllib.parse import urlsplit

import cv2
import numpy as np
from aiohttp import WSMsgType, web
from PIL import Image

from engine import Engine, device_name, frame_error, init_source
from film import Cancelled, render
from registry import CATALOG, MAX_BYTES, MAX_SECONDS, RUNTIME, StudioError, selected

CHUNK = 512 * 1024
PORT = 8788
LOOPBACK = {"127.0.0.1", "localhost", "::1"}
log = logging.getLogger("qingjing.rtv")


def from_local(address: str) -> bool:
    try:
        origin = urlsplit(address)
        return (origin.scheme in {"http", "https"} and origin.hostname in LOOPBACK
                and not origin.username and not origin.password and not origin.query and not origin.fragment
                and not origin.path and origin.port in {5173, 4173})
    except ValueError:
        return False


@web.middleware
async def loopback_only(request, handler):
    origin = request.headers.get("Origin", "")
    if request.host not in {f"127.0.0.1:{PORT}", f"localhost:{PORT}"} or not from_local(origin):
        raise web.HTTPForbidden(text="仅支持同一台电脑的轻境页面")
    if request.method == "OPTIONS":
        response = web.Response(status=204)
    else:
        response = await handler(request)
    if not response.prepared:
        response.headers.update({
            "Access-Control-Allow-Origin": origin,
            "Access-Control-Allow-Methods": "GET, OPTIONS",
            "Access-Control-Allow-Private-Network": "true",
            "Cache-Control": "no-store",
            "Vary": "Origin",
        })
    return response


def command(msg):
    if msg.type != WSMsgType.TEXT or len(msg.data) > 2048:
        raise StudioError("未收到有效的试穿指令。")
    try:
        value = json.loads(msg.data)
    except ValueError as exc:
        raise StudioError("无法读取试穿指令。") from exc
    if not isinstance(value, dict):
        raise StudioError("指令格式错误。")
    return value


def infer_jpeg(engine: Engine, payload: bytes, fast: bool, layers: bool):
    start = perf_counter()
    with Image.open(io.BytesIO(payload), formats=["JPEG"]) as header:
        if min(header.size) < 128 or max(header.size) > 1280:
            raise StudioError("相机画面尺寸异常，请重新打开镜头。")
    frame = cv2.imdecode(np.frombuffer(payload, dtype=np.uint8), cv2.IMREAD_COLOR | cv2.IMREAD_IGNORE_ORIENTATION)
    if frame is None:
        raise StudioError("无法读取相机画面。")
    decoded = perf_counter()
    if layers:
        overlay = engine.overlay(frame, fast=fast)
        inferred = perf_counter()
        # Crop before transfer. At most 512×512×4 bytes for an upper-body
        # generator or 432×576×4 for a sequence. No second JPEG pass.
        packet = (b"\x01" + cv2.cvtColor(overlay.bgra, cv2.COLOR_BGRA2RGBA).tobytes()
                  if overlay is not None else b"\x00")
    else:
        output, hit = engine.apply(frame, fast=fast)
        inferred = perf_counter()
        ok, encoded = cv2.imencode(".jpg", output, [cv2.IMWRITE_JPEG_QUALITY, 91 if fast else 95])
        if not ok:
            raise StudioError("试穿画面编码失败。")
        packet = bytes([int(hit)]) + encoded.tobytes()
    end = perf_counter()
    # Wall-clock stages include any device waits encountered at the next CPU
    # read. No explicit CUDA synchronisation, images, or paths in diagnostics.
    pipeline = "standard"
    if fast and engine.fit.seq:
        pipeline = ("parallel" if engine.fit.mesa else "crop") if engine.fit.live_sequence else "baseline"
    metrics = {
        "type": "frame", "hint": engine.fit.hint,
        "pipeline": pipeline,
        "mixed": fast and engine.fit.mixed,
        "ms": {**engine.fit.timings,
               "codec": round(((decoded - start) + (end - inferred)) * 1000, 1),
               "service": round((end - start) * 1000, 1)},
    }
    if layers:
        metrics["layer"] = overlay.placement() if overlay is not None else None
    return packet, metrics


class Studio:
    def __init__(self):
        self.executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="rtv-egl")
        self.engine = Engine()
        self.busy = asyncio.Lock()
        self.device = None

    async def run(self, fn, *args):
        return await asyncio.get_running_loop().run_in_executor(self.executor, fn, *args)

    async def startup(self, _app):
        init_source()
        self.device = await self.run(device_name)
        (RUNTIME / "jobs").mkdir(exist_ok=True, parents=True, mode=0o700)

    async def shutdown(self, _app):
        await self.run(self.engine.close)
        self.executor.shutdown(wait=True, cancel_futures=True)

    async def catalog(self, _request):
        return web.json_response({
            "version": 1, "gpu": self.device, "busy": self.busy.locked(),
            "liveMetrics": True, "liveLayers": True, "mesa": os.environ.get("QJ_EGL") == "mesa",
            "garments": [item.public() for item in CATALOG.values()],
            "maxBytes": MAX_BYTES, "maxSeconds": MAX_SECONDS,
        })

    async def live(self, ws, start):
        fast = start.get("preview") == "fast"
        metrics = start.get("metrics") is True
        layers = metrics and start.get("layers") is True

        async def change(garment):
            item = selected(garment)
            await ws.send_json({"type": "loading", "id": item.key})
            await self.run(self.engine.select, item)
            await ws.send_json({"type": "ready", "id": item.key})

        await change(start.get("garment"))
        while not ws.closed:
            msg = await ws.receive(timeout=90)
            if msg.type == WSMsgType.BINARY:
                reply, timing = await self.run(infer_jpeg, self.engine, msg.data, fast, layers)
                if metrics:
                    await ws.send_json(timing)
                await ws.send_bytes(reply)
            elif msg.type == WSMsgType.TEXT:
                data = command(msg)
                if data.get("type") == "preview" and data.get("preview") in ("fast", "detail"):
                    fast = data["preview"] == "fast"
                elif data.get("type") == "select":
                    await change(data.get("garment"))
                else:
                    raise StudioError("未知的相机指令。")
            else:
                break

    async def export(self, ws, data):
        items = [selected(data.get("garment"))]
        layout = data.get("layout")
        if layout not in ("single", "before", "duo"):
            raise StudioError("请选择单款、原片对照或双款对照。")
        if layout == "duo":
            other = selected(data.get("second"))
            if other == items[0]:
                raise StudioError("双款对照需要两件不同的衣服。")
            items.append(other)
        size = data.get("bytes")
        if type(size) is not int or size <= 0 or size > MAX_BYTES:
            raise StudioError("请使用不超过 250 MB 的非空视频。")

        with tempfile.TemporaryDirectory(prefix="film-", dir=RUNTIME / "jobs") as folder:
            source, output = Path(folder) / "input.bin", Path(folder) / "output.mp4"
            await ws.send_json({"type": "upload"})
            received = 0
            with source.open("wb") as f:
                while received < size:
                    msg = await ws.receive(timeout=60)
                    if msg.type != WSMsgType.BINARY:
                        raise Cancelled
                    if not msg.data or len(msg.data) > CHUNK or received + len(msg.data) > size:
                        raise StudioError("视频分块异常，请重新选择原片。")
                    f.write(msg.data)
                    received += len(msg.data)
            summary = await self.render_job(ws, source, output, items, layout)
            total = output.stat().st_size
            if not 0 < total <= MAX_BYTES * 2:
                raise StudioError("输出文件过大或为空。请缩短片段后重试。")
            await ws.send_json({"type": "file", "bytes": total, **summary})
            with output.open("rb") as f:
                while chunk := f.read(CHUNK):
                    await ws.send_bytes(chunk)
            await ws.send_json({"type": "complete"})

    async def render_job(self, ws, source, output, items, layout):
        loop = asyncio.get_running_loop()
        cancel = Event()
        updates = asyncio.Queue(maxsize=3)

        def enqueue(status, preview):
            if not cancel.is_set():
                if updates.full():
                    updates.get_nowait()
                updates.put_nowait((status, preview))

        def report(status, preview=None):
            loop.call_soon_threadsafe(enqueue, status, preview)

        work = loop.run_in_executor(self.executor, render, self.engine, source, output, items, layout, cancel, report)
        disconnected = asyncio.create_task(ws.receive())
        try:
            while not work.done():
                await asyncio.wait([work, disconnected], timeout=.20, return_when=asyncio.FIRST_COMPLETED)
                if disconnected.done() or ws.closed:
                    raise Cancelled
                while not updates.empty():
                    status, preview = updates.get_nowait()
                    await ws.send_json(status)
                    if preview:
                        await ws.send_bytes(preview)
            return await work
        finally:
            cancel.set()
            disconnected.cancel()
            # The worker must stop writing before its private temporary directory is released.
            await asyncio.gather(disconnected, work, return_exceptions=True)

    async def session(self, request):
        ws = web.WebSocketResponse(max_msg_size=3 * 1024 * 1024, compress=False)
        await ws.prepare(request)
        try:
            start = command(await ws.receive(timeout=12))
            if not self.device:
                raise StudioError("本机没有可用的 CUDA 显卡。请在配有 NVIDIA 显卡的电脑上运行 RTV。")
            if self.busy.locked():
                raise StudioError("显卡正在处理另一个任务，请稍后重试。")
            async with self.busy:
                try:
                    if start.get("type") == "live":
                        await self.live(ws, start)
                    elif start.get("type") == "film":
                        await self.export(ws, start)
                    else:
                        raise StudioError("未知的试穿模式。")
                finally:
                    await self.run(self.engine.close)
        except (Cancelled, ConnectionError):
            pass
        except Exception as exc:
            if isinstance(exc, StudioError):
                message = str(exc)
            elif isinstance(exc, asyncio.TimeoutError):
                message = "长时间没有收到画面，请重新连接。"
            else:
                log.exception("RTV job failed")
                message = frame_error(exc)
            if not ws.closed:
                try:
                    await ws.send_json({"type": "error", "message": message})
                except ConnectionError:
                    pass
        finally:
            await ws.close()
        return ws


def main():
    app = web.Application(middlewares=[loopback_only])
    studio = Studio()
    app.on_startup.append(studio.startup)
    app.on_cleanup.append(studio.shutdown)
    app.router.add_get("/v1/catalog", studio.catalog)
    app.router.add_options("/v1/catalog", studio.catalog)
    app.router.add_get("/v1/try-on", studio.session)
    web.run_app(app, host="127.0.0.1", port=PORT, access_log=None)


if __name__ == "__main__":
    main()
