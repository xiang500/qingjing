"""Per-frame RTV adapter. EGL and the recurrent generator stay on the owner thread."""
from __future__ import annotations

import logging
import math
import os
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from time import perf_counter

import cv2
import numpy as np

from pose_maps import choose_person, extract_pose


@dataclass
class Layer:
    bgra: np.ndarray
    parts: np.ndarray
    joints: np.ndarray
    to_frame: np.ndarray


def mesh_scale(width, height, mw, mh):
    # ROMP/BEV projects onto a square padded to the longer camera side.
    # RTV's 60-degree vertical GL field of view uses the framebuffer height.
    # Account for the pixel scale on both axes, including Mesa size rounding.
    side = max(width, height)
    return side * mw / (width * mh), side / height


class Fitting:
    def __init__(self, processor, sequence):
        from detectron2.data.transforms import ResizeShortestEdge

        self.processor = processor
        self.seq = sequence
        self.size = (processor.roi_width, processor.roi_height) if sequence else (512, 512)
        self.body = processor.full_body if sequence else processor.upper_body
        self.predictor = processor.densepose_extractor.predictor
        self.native_resize = self.predictor.aug
        self.live_resize = ResizeShortestEdge([448, 448], 768)
        self.box_head = self.predictor.model.roi_heads.box_predictor
        self.native_limit = self.box_head.test_topk_per_image
        self.native_score = self.box_head.test_score_thresh
        self.mesa = os.environ.get("QJ_EGL") == "mesa"
        self.live_sequence = sequence and os.environ.get("QJ_RTV_BASELINE") != "1"
        self.pose_worker = None
        self.mesh_size = None
        self.mixed = True
        self.timings = {}
        self.hint = ""
        self.reset()

    def reset(self):
        self.anchor = self.crop = self.last_time = None
        if self.seq:
            self.processor.viton_model.reset()

    def close(self):
        if self.pose_worker is not None:
            self.pose_worker.shutdown(wait=True)
            self.pose_worker = None

    def _transform(self, joints, now, interval):
        w, h = self.size
        if self.seq:
            center = joints[0]
            extent = np.linalg.norm(joints[15] - joints[[10, 11]].mean(axis=0)) * 1.4
        else:
            center = .8 * joints[9] + .2 * joints[12]
            extent = np.linalg.norm(joints[15] - joints[0]) * 2.9
        if not np.isfinite(extent) or extent < 16:
            return None

        # Smooth centre and scale in pixels. A fixed 90% history at 3 FPS
        # would trail a moving person for seconds. Offline uses the clip clock.
        crop = np.array([*center, extent], dtype=np.float64)
        if self.crop is not None:
            elapsed = interval if interval is not None else now - self.last_time
            drift = np.linalg.norm(crop - self.crop) / max(1, self.crop[2])
            history = math.exp(-max(.001, elapsed) / .20) * max(0., 1. - 6. * drift)
            crop = self.crop * history + crop * (1. - history)
        self.crop, self.last_time = crop, now
        x, y, extent = crop
        sx, sy = (w - 1) / (extent * w / h), (h - 1) / extent
        return np.array([[sx, 0., (w - 1) / 2 - sx * x],
                         [0., sy, (h - 1) / 2 - sy * y]], dtype=np.float64)

    def _mesh(self, vertices, width, height, fast):
        # Mesa rasterises on the CPU. Only shrink the intermediate framebuffer,
        # and carry its pixel centres into the original camera coordinate system.
        scale = min(1., 640 / max(width, height)) if self.mesa and fast else 1.
        mw, mh = [max(4, round(v * scale / 4) * 4) for v in (width, height)]
        if self.mesh_size != (mw, mh):
            self.body.flat_render = None
            self.mesh_size = (mw, mh)
        # Scale camera coordinates including translation, leaving the original
        # SMPL result, depth ordering and the renderer's texture map untouched.
        sx, sy = mesh_scale(width, height, mw, mh)
        vertices *= np.asarray([sx, sy, -1.], dtype=vertices.dtype)
        return self.body.render(vertices, height=mh, width=mw)

    def _align_mesh(self, mesh, width, height, transform):
        mw, mh = self.mesh_size
        if (mw, mh) != (width, height):
            rx, ry = width / mw, height / mh
            transform = transform @ np.array([[rx, 0, .5 * (rx - 1)],
                                               [0, ry, .5 * (ry - 1)], [0, 0, 1]])
        return cv2.warpAffine(mesh, transform, self.size,
                              flags=cv2.INTER_NEAREST if self.seq else cv2.INTER_LINEAR)

    def _parts(self, raw, joints, single_full):
        import torch

        # torch.no_grad is thread-local. Never carry over a previous frame's parts.
        started = perf_counter()
        with torch.no_grad():
            pose, multiple = extract_pose(self.predictor, raw, joints, self.seq, single_full=single_full)
        return pose, multiple, (perf_counter() - started) * 1000

    def _parts_and_mesh(self, raw, joints, params, index, fast, single):
        height, width = raw.shape[:2]
        optimise = fast and self.live_sequence
        crop = optimise and single and self.anchor is not None

        def vertices():
            return (params["verts"][index] + params["cam_trans"][index]).detach().cpu().numpy()

        if optimise and self.mesa:
            # Finish the pose readback before dispatching DensePose to CUDA.
            # Only this frame can be in flight, and the EGL context never moves.
            points = vertices()
            if self.pose_worker is None:
                self.pose_worker = ThreadPoolExecutor(max_workers=1, thread_name_prefix="rtv-parts")
            pending = self.pose_worker.submit(self._parts, raw, joints, crop)
            try:
                started = perf_counter()
                mesh = self._mesh(points, width, height, fast)
                mesh_ms = (perf_counter() - started) * 1000
            except Exception:
                self.close()  # Join even if Mesa failed before model cleanup.
                raise
            try:
                pose, multiple, parts_ms = pending.result()
            except RuntimeError as error:
                # Some CUDA extensions require the original inference thread.
                # Only retry the stateless detector, never the recurrent generator.
                self.close()
                if "out of memory" in str(error).lower():
                    raise
                logging.getLogger(__name__).warning("部位识别并行执行失败，改用串行全图模式。")
                self.live_sequence = False
                pose, multiple, parts_ms = self._parts(raw, joints, False)
        else:
            pose, multiple, parts_ms = self._parts(raw, joints, crop)
            started = perf_counter()
            mesh = self._mesh(vertices(), width, height, fast) if pose is not None else None
            mesh_ms = (perf_counter() - started) * 1000
        self.timings["parts"] = round(parts_ms, 1)
        self.timings["mesh"] = round(mesh_ms, 1)
        return pose, multiple, mesh

    def _generate(self, mesh, features, fast):
        import torch

        # Upload a single packed byte tensor. RTV reverses only the mesh channels.
        packed = np.concatenate((mesh[:, :, ::-1], features), axis=2)
        inputs = torch.from_numpy(packed).cuda().permute(2, 0, 1).unsqueeze(0)
        inputs = inputs.float().div_(127.5).sub_(1.)
        generator = self.processor.viton_model
        if fast and self.mixed:
            try:
                with torch.autocast("cuda", dtype=torch.float16):
                    target = generator.forward(inputs)
            except torch.cuda.OutOfMemoryError:
                raise
            except RuntimeError:
                # A custom generator may have an operator without an FP16 path.
                # Never reuse a partially updated recurrent state.
                self.mixed = False
                if self.seq:
                    generator.reset()
                target = generator.forward(inputs)
        else:
            target = generator.forward(inputs)
        # Full-body alpha is in [-1, 1], upper-body alpha is already in [0, 1].
        bgra = target[0, [2, 1, 0, 3]].float()
        bgra[:3].add_(1.).mul_(127.5)
        if self.seq:
            bgra[3].add_(1.).mul_(127.5)
        else:
            bgra[3].mul_(255.)
        return bgra.clamp_(0, 255).to(torch.uint8).permute(1, 2, 0).contiguous().cpu().numpy()

    def run(self, raw, fast, interval):
        start = perf_counter()
        self.timings = {}
        self.hint = ""
        height, width = raw.shape[:2]
        params = self.processor.smpl_regressor.forward(raw, False)
        if params is None:
            self.timings["body"] = round((perf_counter() - start) * 1000, 1)
            return None
        poses = params["pj2d_org"][:, :22, :2].detach().cpu().numpy()
        choice = choose_person(poses, width, height, self.anchor)
        after_body = perf_counter()
        self.timings["body"] = round((after_body - start) * 1000, 1)
        if choice is None:
            return None
        index, anchor = choice
        joints = poses[index]
        # Limit work before the DensePose head runs, not just when decoding its output.
        # Keep several candidates so the central person can beat a nearer bystander.
        self.predictor.aug = self.live_resize if fast else self.native_resize
        self.box_head.test_topk_per_image = 4 if fast else self.native_limit
        self.box_head.test_score_thresh = max(.35, self.native_score) if fast else self.native_score
        pose, multiple, raster = self._parts_and_mesh(raw, joints, params, index, fast, len(poses) == 1)
        if multiple or len(poses) > 1:
            self.hint = "multiple"
        elif self.seq and (joints[15, 1] < .07 * height or joints[[10, 11], 1].max() > .97 * height):
            self.hint = "full"
        if pose is None:
            # Do not generate a loose garment from a skeleton and a blank/other person's map.
            return None
        align_start = perf_counter()
        transform = self._transform(joints, start, interval)
        if transform is None:
            return None
        self.anchor = anchor
        features, parts = pose.crop(transform, self.size, self.seq)
        local_joints = joints @ transform[:, :2].T + transform[:, 2]
        mesh = self._align_mesh(raster, width, height, transform)
        after_mesh = perf_counter()
        self.timings["mesh"] = round(self.timings["mesh"] + (after_mesh - align_start) * 1000, 1)
        bgra = self._generate(mesh, features, fast)
        self.timings["garment"] = round((perf_counter() - after_mesh) * 1000, 1)
        return Layer(bgra, parts, local_joints, cv2.invertAffineTransform(transform))
