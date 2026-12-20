"""Adapter for ZaiqiangWu/RTV. Run construction, inference and cleanup on one EGL thread."""
from __future__ import annotations

import gc
import os
import sys
from dataclasses import dataclass

import cv2
import numpy as np

from registry import SOURCE, WEIGHTS, Garment, StudioError


@dataclass
class Layer:
    """Intercept the upstream final composition, after all native model inference."""
    bgr: np.ndarray
    alpha: np.ndarray


def capture_layer(_raw, bgr, alpha):
    return Layer(bgr, alpha)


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


class Engine:
    def __init__(self):
        self.model = None
        self.module = None
        self.item: Garment | None = None
        self.geometry = None
        self.last_gray = self.last_mask = None
        self.missing = 0

    def reset(self):
        self.missing = 0
        self.last_gray = self.last_mask = None
        if self.item and self.item.kind == "sequence" and self.model is not None:
            self.model.viton_model.reset()
            self.model.temporal_smoothing.past_trans = None

    def close(self):
        import torch
        self.reset()
        self.item = self.module = self.model = self.geometry = None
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
        self.module = module
        self.item = item
        self.model = processor
        self.reset()

    def _edge(self, raw, alpha, export):
        # Narrow, subpixel edges retain thin hems and strands. Reproject only
        # the preceding boundary, never copy old face or garment RGB pixels.
        eroded = cv2.erode(alpha, np.ones((3, 3), np.uint8))
        values = cv2.addWeighted(alpha, .42, eroded, .58, 0)
        matte = np.clip((values.astype(np.float32) - 85) / 86, 0, 1)
        matte = matte * matte * (3 - 2 * matte)
        matte = cv2.GaussianBlur(matte, (3, 3), .64)
        if not export:
            return matte
        h, w = matte.shape
        low = (max(32, w // 4), max(32, h // 4))
        gray = cv2.cvtColor(cv2.resize(raw, low, interpolation=cv2.INTER_AREA), cv2.COLOR_BGR2GRAY)
        if self.last_gray is not None and cv2.absdiff(gray, self.last_gray).mean() < 30:
            motion = cv2.calcOpticalFlowFarneback(gray, self.last_gray, None, .5, 3, 15, 3, 5, 1.2, 0)
            flow = cv2.resize(motion, (w, h))
            flow[:, :, 0] *= w / low[0]
            flow[:, :, 1] *= h / low[1]
            flow[:, :, 0] += np.arange(w, dtype=np.float32)
            flow[:, :, 1] += np.arange(h, dtype=np.float32)[:, None]
            previous = cv2.remap(self.last_mask, flow, None, cv2.INTER_LINEAR)
            band = (matte > .015) & (matte < .985) & (np.abs(matte - previous) < .48)
            matte[band] = matte[band] * .78 + previous[band] * .22
        self.last_gray, self.last_mask = gray, matte
        return matte

    def apply(self, original: np.ndarray, export=False) -> tuple[np.ndarray, bool]:
        import torch
        if self.item is None or self.model is None:
            raise StudioError("请先选择已准备的款式。")
        oh, ow = original.shape[:2]
        ratio = min(1.0, 1024 / max(ow, oh))
        w = max(4, round(ow * ratio / 4) * 4)
        h = max(4, round(oh * ratio / 4) * 4)
        raw = original if (w, h) == (ow, oh) else cv2.resize(original, (w, h), interpolation=cv2.INTER_AREA)
        seq = self.item.kind == "sequence"
        if self.geometry != (w, h):
            # FlatRenderer owns a fixed-size EGL framebuffer.
            body = self.model.full_body if seq else self.model.upper_body
            body.flat_render = None
            self.geometry = (w, h)
            self.reset()
        # The pinned processors return raw input when pose detection fails.
        # Capture their real colour/alpha outputs so a miss cannot masquerade as a try-on.
        compose = self.module.naive_overlay_alpha
        self.module.naive_overlay_alpha = capture_layer
        try:
            with torch.no_grad():
                layer = self.model.forward(raw) if seq else self.model(raw)
        finally:
            self.module.naive_overlay_alpha = compose
        if not isinstance(layer, Layer) or np.count_nonzero(layer.alpha > 128) < w * h * .003:
            self.last_gray = self.last_mask = None
            self.missing += 1
            if self.missing >= 4:
                self.reset()
            return original, False
        self.missing = 0
        matte = self._edge(raw, layer.alpha, export)
        garment = layer.bgr
        if (w, h) != (ow, oh):
            # Leave unaltered pixels at source resolution, including the face and scenery.
            matte = cv2.resize(matte, (ow, oh), interpolation=cv2.INTER_LINEAR)
            garment = cv2.resize(garment, (ow, oh), interpolation=cv2.INTER_CUBIC)
        merged = cv2.blendLinear(garment, original, matte, 1.0 - matte)
        return merged, True
