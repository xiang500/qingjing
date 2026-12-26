"""Adapter for ZaiqiangWu/RTV. Run construction, inference and cleanup on one EGL thread."""
from __future__ import annotations

import gc
import os
import sys
from dataclasses import dataclass
from time import perf_counter

import cv2
import numpy as np

from garment_mask import garment_matte
from registry import SOURCE, WEIGHTS, Garment, StudioError
from rtv_frame import Fitting, Layer


def _edge_ramp():
    x = np.clip((np.arange(256, dtype=np.float32) - 82) / 92, 0, 1)
    return np.rint(255 * x * x * (3 - 2 * x)).astype(np.uint8)


EDGE = _edge_ramp()
KERNEL = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))


def init_source():
    if not (SOURCE / "VITON" / "viton_upperbody.py").is_file():
        raise StudioError("没有找到 RTV 引擎，请先运行安装脚本。")
    # Upstream resolves SMPL assets, DensePose config and sequence checkpoints
    # relative to its working directory. Other files in this program use absolute paths.
    os.environ.setdefault("PYOPENGL_PLATFORM", "egl")
    os.chdir(SOURCE)
    sys.path.insert(0, str(SOURCE))
    if os.environ.get("QJ_EGL") == "mesa":
        # WSL may expose a working CUDA device but no EGL_EXT_platform_device.
        # In this opt-in mode Mesa creates a surfaceless display instead.
        from OffscreenRenderer import gl_utils
        from OpenGL import EGL
        gl_utils.create_initialized_headless_egl_display = lambda: EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY)


def device_name() -> str | None:
    import torch
    return torch.cuda.get_device_name(0) if torch.cuda.is_available() else None


def frame_error(exc: Exception) -> str:
    detail = str(exc).lower()
    if "out of memory" in detail:
        return "显存不足。关闭占用显存的程序，先试上衣单款或较小的竖屏素材。"
    if "egl" in detail or "opengl" in detail or "shader" in detail:
        return "离屏渲染不可用。请查看运行说明中的 EGL 设置，或改用原生 Ubuntu。"
    if "cuda" in detail or "nvidia" in detail:
        return "CUDA 暂不可用。请检查推理电脑的 NVIDIA 驱动和 PyTorch 环境。"
    if isinstance(exc, ImportError):
        return "推理依赖缺失或版本不兼容，请在 RTV 环境重新运行安装脚本。"
    if isinstance(exc, FileNotFoundError):
        return "推理所需的模型或程序缺失，请重新准备模型。"
    return "本次处理未完成。请查看推理终端的错误信息后重试。"


@dataclass
class Overlay:
    bgra: np.ndarray
    matrix: np.ndarray

    def placement(self):
        # OpenCV maps pixel centres. Canvas drawImage uses rectangle edges.
        h, w = self.bgra.shape[:2]
        sx, sy = float(self.matrix[0, 0]), float(self.matrix[1, 1])
        return {"width": w, "height": h,
                "x": float(self.matrix[0, 2]) + .5 * (1 - sx),
                "y": float(self.matrix[1, 2]) + .5 * (1 - sy),
                "drawWidth": w * sx, "drawHeight": h * sy}

    def paint(self, original, export):
        # Offline export and older clients composite here, using the same matte.
        oh, ow = original.shape[:2]
        h, w = self.bgra.shape[:2]
        matrix = self.matrix.copy()
        bounds = matrix @ np.array([[-2, w + 2], [-2, h + 2], [1, 1]])
        left, top = np.maximum(0, np.floor(bounds[:, 0]).astype(int))
        right, bottom = np.minimum([ow, oh], np.ceil(bounds[:, 1]).astype(int))
        if right <= left or bottom <= top:
            return None
        matrix[:, 2] -= [left, top]
        alpha = cv2.extractChannel(self.bgra, 3)
        weights = cv2.cvtColor(alpha, cv2.COLOR_GRAY2BGRA)
        premul = cv2.multiply(self.bgra, weights, scale=1. / 255)
        warped = cv2.warpAffine(premul, matrix, (int(right - left), int(bottom - top)),
                                flags=cv2.INTER_CUBIC if export else cv2.INTER_LINEAR)
        opacity = cv2.extractChannel(warped, 3)
        weight = cv2.cvtColor(opacity, cv2.COLOR_GRAY2BGR)
        colour = cv2.min(cv2.cvtColor(warped, cv2.COLOR_BGRA2BGR), weight)
        output = original.copy()
        region = output[top:bottom, left:right]
        background = cv2.multiply(region, cv2.bitwise_not(weight), scale=1. / 255)
        cv2.add(colour, background, dst=region)
        return output


class Engine:
    def __init__(self):
        self.model = None
        self.fit: Fitting | None = None
        self.item: Garment | None = None
        self.geometry = None
        self.last_gray = self.last_mask = None
        self.missing = 0

    def reset(self):
        self.missing = 0
        self.last_gray = self.last_mask = None
        if self.fit is not None:
            self.fit.reset()

    def close(self):
        import torch
        if self.fit is not None:
            self.fit.close()
        self.reset()
        self.item = self.fit = self.model = self.geometry = None
        gc.collect()
        if torch.cuda.is_available():
            torch.cuda.empty_cache()

    def select(self, item: Garment):
        import torch
        if not torch.cuda.is_available():
            raise StudioError("未检测到可用的 NVIDIA CUDA 显卡，请检查推理电脑的驱动和运行环境。")
        if not item.available():
            raise StudioError("所选权重未下载完整。")
        if self.item == item and self.model is not None:
            self.reset()
            return
        # The previous generator is released before allocating another one.
        self.close()
        import bev
        # MyBEV still needs vertices and joints, but the Qt demo mesh window is unused.
        bev.main.default_settings.render_mesh = False
        bev.main.default_settings.calc_smpl = True
        if item.kind == "sequence":
            from VITON import viton_fullbody_seq as module
            processor = module.FullBodySeqFrameProcessor(item.folder)
        else:
            from VITON import viton_upperbody as module

            class SingleUpper(module.FrameProcessor):
                def load_all_models(self):
                    # The demo preloads all garments in a background thread.
                    # Switch synchronously instead, once, on the EGL owner thread.
                    return

            processor = SingleUpper([item.folder], ckpt_dir=str(WEIGHTS))
            processor.switch_to_target_garment(0)
        if processor.viton_model is None:
            raise StudioError("衣物权重加载失败，本次没有生成试穿结果。")
        processor.viton_model.eval()
        torch.backends.cudnn.benchmark = False
        self.fit = Fitting(processor, item.kind == "sequence")
        self.item = item
        self.model = processor
        self.reset()

    def _stabilize(self, raw, layer, matte):
        # Follow just the matte boundary in garment coordinates. Never blend RGB
        # from a previous exposure into the face, background or fabric.
        h, w = matte.shape
        low = (w // 4, h // 4)
        inverse = layer.to_frame.copy()
        inverse[:, 2] += inverse[:, :2] @ np.array([1.5, 1.5])
        inverse[:, :2] *= 4
        patch = cv2.warpAffine(raw, inverse, low, flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP)
        gray = cv2.cvtColor(patch, cv2.COLOR_BGR2GRAY)
        if self.last_gray is not None and cv2.absdiff(gray, self.last_gray).mean() < 30:
            motion = cv2.calcOpticalFlowFarneback(gray, self.last_gray, None, .5, 3, 15, 3, 5, 1.2, 0)
            flow = cv2.resize(motion, (w, h)) * 4
            flow[:, :, 0] += np.arange(w, dtype=np.float32)
            flow[:, :, 1] += np.arange(h, dtype=np.float32)[:, None]
            previous = cv2.remap(self.last_mask, flow, None, cv2.INTER_LINEAR)
            band = (matte > 4) & (matte < 251) & (cv2.absdiff(matte, previous) < 122)
            matte[band] = cv2.addWeighted(matte, .78, previous, .22, 0)[band]
        self.last_gray, self.last_mask = gray, matte
        return matte

    def _cutout(self, original, raw, layer: Layer, export):
        # Repair tiny holes but do not extend fabric over the neckline. A mild
        # inward bias keeps thin sleeves; premultiplication avoids dark fringes.
        alpha = cv2.extractChannel(layer.bgra, 3)
        closed = cv2.morphologyEx(alpha, cv2.MORPH_CLOSE, KERNEL)
        edge = cv2.addWeighted(closed, .72, cv2.erode(alpha, KERNEL), .28, 0)
        matte = cv2.GaussianBlur(cv2.LUT(edge, EDGE), (3, 3), .56)
        if export:
            matte = self._stabilize(raw, layer, matte)
        matte = garment_matte(layer, matte, self.item)
        if matte is None:
            return None
        x, y, w, h = cv2.boundingRect(matte)
        if not w or not h:
            return None

        # The RTV crop is axis-aligned. Warp directly into the source-sized
        # clothing rectangle, without first resampling through a preview image.
        oh, ow = original.shape[:2]
        scale = np.array([ow / raw.shape[1], oh / raw.shape[0]])
        matrix = layer.to_frame.copy()
        matrix[:, :2] *= scale[:, None]
        matrix[:, 2] = (matrix[:, 2] + .5) * scale - .5
        # Count only visible garment pixels, even when the predicted crop
        # extends beyond the camera. A miss must never count towards try-on FPS.
        factors = np.array([matrix[0, 0], matrix[1, 1]])
        offset = matrix[:, 2]
        start = np.maximum(0, np.ceil((-.5 - offset) / factors).astype(int))
        end = np.minimum(matte.shape[::-1], np.ceil((np.array([ow, oh]) - .5 - offset) / factors).astype(int))
        if np.any(start >= end):
            return None
        visible = matte[start[1]:end[1], start[0]:end[0]]
        area = cv2.countNonZero(cv2.compare(visible, 128, cv2.CMP_GT)) * factors.prod()
        if area < ow * oh * .003:
            return None
        # A transparent margin keeps the canvas sampler off the fabric boundary.
        left, top = max(0, x - 2), max(0, y - 2)
        layer.bgra[:, :, 3] = matte
        patch = layer.bgra[top:y + h + 2, left:x + w + 2]
        matrix[:, 2] += matrix[:, :2] @ [left, top]
        return Overlay(patch, matrix)

    def overlay(self, original: np.ndarray, *, fast=False, export=False, interval=None) -> Overlay | None:
        import torch
        if self.item is None or self.fit is None:
            raise StudioError("请先选择已准备的款式。")
        oh, ow = original.shape[:2]
        ratio = min(1.0, 1024 / max(ow, oh))
        w = max(4, round(ow * ratio / 4) * 4)
        h = max(4, round(oh * ratio / 4) * 4)
        raw = original if (w, h) == (ow, oh) else cv2.resize(original, (w, h), interpolation=cv2.INTER_AREA)
        fast = fast and not export
        geometry = (w, h, fast, export)
        if self.geometry != geometry:
            self.geometry = geometry
            self.reset()
        with torch.no_grad():
            layer = self.fit.run(raw, fast, interval if export else None)
        start = perf_counter()
        output = self._cutout(original, raw, layer, export) if layer is not None else None
        self.fit.timings["blend"] = round((perf_counter() - start) * 1000, 1)
        if output is None:
            if layer is not None and not self.fit.hint:
                self.fit.hint = "mask"
            self.last_gray = self.last_mask = None
            self.missing += 1
            if layer is not None and fast and self.fit.mixed and self.missing >= 2:
                # A generator can yield an empty matte in FP16 without raising.
                # Retry future frames in FP32, never replay a prior good exposure.
                self.fit.mixed = False
                self.reset()
            elif self.missing >= 4:
                self.reset()
        else:
            self.missing = 0
        return output

    def apply(self, original: np.ndarray, export=False, *, fast=False, interval=None) -> tuple[np.ndarray, bool]:
        overlay = self.overlay(original, fast=fast, export=export, interval=interval)
        if overlay is None:
            return original, False
        output = overlay.paint(original, export)
        return (output, True) if output is not None else (original, False)
