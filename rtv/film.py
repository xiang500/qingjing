"""Local film export. The same decoded frame index drives both sides of a comparison."""
from __future__ import annotations

import json
import math
import shutil
import subprocess
import time
from contextlib import ExitStack, contextmanager
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from threading import Event

import cv2
import numpy as np

from engine import Engine
from registry import MAX_SECONDS, Garment, StudioError


class Cancelled(Exception):
    pass


@dataclass(frozen=True)
class Clip:
    width: int
    height: int
    fps: Fraction
    estimate: int
    container: str

    @property
    def rate(self):
        return f"{self.fps.numerator}/{self.fps.denominator}"


def inspect_clip(path: Path, pair: bool) -> Clip:
    if not shutil.which("ffprobe") or not shutil.which("ffmpeg"):
        raise StudioError("视频导出需要安装 FFmpeg 和 ffprobe。")
    with path.open("rb") as src:
        header = src.read(16)
    if header[4:8] in (b"ftyp", b"wide", b"moov", b"mdat", b"free"):
        container = "mov"
    elif header[:4] == bytes.fromhex("1a45dfa3"):
        container = "matroska"
    else:
        raise StudioError("请使用 MP4、MOV 或 WebM 格式的本机视频。")
    try:
        raw = subprocess.check_output([
            "ffprobe", "-v", "error", "-protocol_whitelist", "file,pipe", "-f", container,
            "-select_streams", "v:0", "-show_entries",
            "stream=width,height,avg_frame_rate,r_frame_rate,duration:stream_tags=rotate:stream_side_data=rotation:format=duration",
            "-of", "json", str(path)
        ], stderr=subprocess.DEVNULL, timeout=20)
        data = json.loads(raw)
        stream = data["streams"][0]
        w, h = int(stream["width"]), int(stream["height"])
        rotation = next((s["rotation"] for s in stream.get("side_data_list", []) if "rotation" in s),
                        stream.get("tags", {}).get("rotate", 0))
        if abs(int(rotation)) % 180 == 90:
            w, h = h, w
        length = stream.get("duration") or data.get("format", {}).get("duration")
        seconds = 0 if length in ("N/A", None) else float(length)
        if not math.isfinite(seconds) or seconds < 0 or seconds > MAX_SECONDS + .05:
            raise StudioError(f"请先把视频裁到 {MAX_SECONDS} 秒以内。")
        if min(w, h) < 144 or max(w, h) > 4096 or w * h > 9_000_000 or max(w, h) > min(w, h) * 4:
            raise StudioError("请选择常规横屏或竖屏视频，最长边不超过 4096 像素。")
        fps = Fraction(30)
        for field in ("avg_frame_rate", "r_frame_rate"):
            value = stream.get(field)
            if value and value not in ("0/0", "N/A") and Fraction(value) > 0:
                fps = min(Fraction(30), Fraction(value)).limit_denominator(1001)
                break
        if fps < 1:
            raise StudioError("源视频帧率太低。请选择至少每秒一帧的片段。")
        scale = min(1, 1920 / max(w, h), 1080 / min(w, h), 1080 / w if pair else 1)
        return Clip(max(2, math.floor(w * scale / 2) * 2), max(2, math.floor(h * scale / 2) * 2),
                    fps, round(seconds * float(fps)), container)
    except (subprocess.SubprocessError, IndexError, KeyError, ValueError, ZeroDivisionError, TypeError) as exc:
        raise StudioError("无法读取这段视频，请用手机原片或重新导出为 MP4。") from exc


@contextmanager
def pipe(args: list[str], *, writing: bool):
    process = subprocess.Popen(
        ["ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin", "-threads", "2", *args],
        stdin=subprocess.PIPE if writing else subprocess.DEVNULL,
        stdout=subprocess.DEVNULL if writing else subprocess.PIPE,
        stderr=subprocess.DEVNULL,
    )
    channel = process.stdin if writing else process.stdout
    try:
        yield channel
        channel.close()
        if process.wait(timeout=60):
            raise StudioError("视频转换失败，请检查素材编码、磁盘空间和 FFmpeg 的 libx264 支持。")
    except (BrokenPipeError, subprocess.TimeoutExpired) as exc:
        raise StudioError("视频转换中断。请检查推理终端及剩余磁盘空间。") from exc
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()
        if not channel.closed:
            channel.close()


def decoder(src: Path, info: Clip, intermediate=False):
    # FFmpeg applies phone rotation before scaling. Normalize variable timestamps
    # once on the source. Intermediate frames already have the desired cadence.
    filters = f"scale={info.width}:{info.height}:flags=lanczos,setsar=1"
    if not intermediate:
        filters = f"fps={info.rate}," + filters
    return pipe(["-protocol_whitelist", "file,pipe", "-f", "mov" if intermediate else info.container,
                 "-i", str(src), "-map", "0:v:0", "-an", "-sn", "-dn", "-vf", filters,
                 "-pix_fmt", "bgr24", "-f", "rawvideo", "pipe:1"], writing=False)


def encoder(dest: Path, info: Clip, double: bool, intermediate=False):
    width = info.width * (2 if double else 1)
    return pipe(["-f", "rawvideo", "-pix_fmt", "bgr24", "-video_size", f"{width}x{info.height}",
                 "-framerate", info.rate, "-i", "pipe:0", "-an", "-c:v", "libx264", "-threads", "3",
                 "-preset", "veryfast", "-crf", "12" if intermediate else "16", "-pix_fmt", "yuv420p",
                 "-map_metadata", "-1", "-movflags", "+faststart", "-y", str(dest)], writing=True)


def read_frame(stream, info: Clip):
    size = info.width * info.height * 3
    buf = stream.read(size)
    if not buf:
        return None
    if len(buf) != size:
        raise StudioError("视频在一帧中间中断，未输出残缺的片段。")
    return np.frombuffer(buf, dtype=np.uint8).reshape(info.height, info.width, 3)


def render(engine: Engine, source: Path, destination: Path, items: list[Garment], layout: str,
           cancel: Event, report) -> dict:
    info = inspect_clip(source, layout != "single")
    temp = destination.with_name("first.mp4")
    stats = []
    for index, item in enumerate(items):
        if cancel.is_set():
            raise Cancelled
        report({"type": "loading", "id": item.key, "pass": index + 1})
        engine.select(item)
        if cancel.is_set():
            raise Cancelled
        first = layout == "duo" and index == 0
        double = layout == "before" or index == 1
        count = applied = 0
        last_report = 0
        with ExitStack() as stack:
            original = stack.enter_context(decoder(source, info))
            left = stack.enter_context(decoder(temp, info, True)) if index == 1 else None
            out = stack.enter_context(encoder(temp if first else destination, info, double, first))
            while True:
                if cancel.is_set():
                    raise Cancelled
                frame = read_frame(original, info)
                if frame is None:
                    break
                if count >= math.ceil(MAX_SECONDS * info.fps):
                    raise StudioError(f"片段超过 {MAX_SECONDS} 秒，请裁短后再导出。")
                result, hit = engine.apply(frame, export=True, interval=1. / float(info.fps))
                if left is not None:
                    a = read_frame(left, info)
                    if a is None:
                        raise StudioError("两款视频帧数不一致，已停止合成。")
                    result = np.concatenate((a, result), axis=1)
                elif layout == "before":
                    result = np.concatenate((frame, result), axis=1)
                out.write(result.tobytes())
                applied += int(hit)
                count += 1
                now = time.monotonic()
                if now - last_report > .65:
                    ratio = min(1.0, 480 / max(result.shape[:2]))
                    preview = cv2.resize(result, None, fx=ratio, fy=ratio, interpolation=cv2.INTER_AREA)
                    ok, jpeg = cv2.imencode(".jpg", preview, [cv2.IMWRITE_JPEG_QUALITY, 81])
                    report({"type": "progress", "pass": index + 1, "count": count, "applied": applied,
                            "total": info.estimate}, jpeg.tobytes() if ok else None)
                    last_report = now
            if left is not None and (count != stats[0]["frames"] or read_frame(left, info) is not None):
                raise StudioError("两款视频没有逐帧对齐，已停止合成。")
        if not count or not applied:
            raise StudioError(f"「{item.name}」没有生成有效试穿帧。请用单人、光线均匀且身体清晰的片段。")
        stats.append({"id": item.key, "frames": count, "applied": applied})
    return {"stats": stats, "fps": round(float(info.fps), 3),
            "width": info.width * (1 if layout == "single" else 2), "height": info.height}
