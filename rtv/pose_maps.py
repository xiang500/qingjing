"""Build the inputs used by the pinned RTV generators for one person only."""
from __future__ import annotations

from dataclasses import dataclass

import cv2
import numpy as np

# RTV's sequence network consumes SSDP part colours, not U/V coordinates.
# Channel order is the network's input order, not a display colour palette.
_SSDP = np.zeros((256, 3), np.uint8)
_SSDP[[1, 2, *range(5, 15), 23, 24]] = 255
_SSDP[[15, 17]] = (255, 0, 0)
_SSDP[[19, 21]] = (255, 255, 0)
_SSDP[4] = (255, 0, 255)
_SSDP[[16, 18]] = (0, 0, 255)
_SSDP[[20, 22]] = (0, 255, 255)
_SSDP[3] = (0, 255, 0)
_PART_COLOURS = _SSDP.reshape(256, 1, 3)
_TORSO_LEGS = np.zeros(256, bool)
_TORSO_LEGS[[1, 2, *range(5, 15)]] = True


def choose_person(joints, width, height, previous):
    """Prefer a visible, central torso. Keep the same torso as other people enter."""
    anchors = joints[:, [9, 12], :2].mean(axis=1) / [width, height]
    span = np.linalg.norm(joints[:, 15, :2] - joints[:, 0, :2], axis=1) / height
    valid = (np.isfinite(joints[:, :16, :2]).all(axis=(1, 2)) &
             (anchors >= 0).all(axis=1) & (anchors <= 1).all(axis=1) & (span > .055))
    if not valid.any():
        return None
    cost = np.linalg.norm(anchors - [.5, .42], axis=1) - .18 * np.minimum(span, .55)
    if previous is not None:
        distance = np.linalg.norm(anchors - previous, axis=1)
        cost += 2.5 * distance
        # A person walking past the lens must not inherit the previous outfit.
        valid &= distance < .32
        if not valid.any():
            return None
    index = int(np.argmin(np.where(valid, cost, np.inf)))
    return index, anchors[index]


def matching_box(boxes, scores, joints):
    """Match DensePose to the chosen SMPL chest instead of selecting the largest box."""
    if not len(boxes):
        return None
    size = np.maximum(1, boxes[:, 2:] - boxes[:, :2])
    chest = joints[[9, 12], :2].mean(axis=0)
    relative = (chest - boxes[:, :2]) / size
    valid = ((scores >= .25) & np.isfinite(relative).all(axis=1) &
             (relative >= -.06).all(axis=1) & (relative <= 1.06).all(axis=1))
    if not valid.any():
        return None
    points = joints[[0, 9, 12, 15], :2]
    offsets = (points[None] - boxes[:, None, :2]) / size[:, None]
    coverage = ((offsets >= -.06) & (offsets <= 1.06)).all(axis=2).mean(axis=1)
    cost = np.linalg.norm(relative - [.5, .36], axis=1) - .6 * coverage - .25 * scores
    return int(np.argmin(np.where(valid, cost, np.inf)))


@dataclass
class PoseMap:
    origin: tuple[int, int]
    labels: np.ndarray
    features: np.ndarray | None

    def crop(self, transform, size, sequence):
        # Reproject the person-sized patch directly, without two full-frame maps.
        local = transform.copy()
        local[:, 2] += local[:, :2] @ self.origin
        # Preserve the part IDs for person-bound masking and hand/head occlusion.
        parts = cv2.warpAffine(self.labels, local, size, flags=cv2.INTER_NEAREST)
        # The sequence colours depend only on the nearest part ID (including
        # black padding for ID 0). Warp once, then colourise the aligned labels.
        if sequence:
            features = cv2.applyColorMap(parts, _PART_COLOURS)
        else:
            features = cv2.warpAffine(self.features, local, size, flags=cv2.INTER_LINEAR)
        return features, parts


def person_strip(joints, width, height):
    """Keep all joints and sleeve margin. Never zoom out a distant full body."""
    if width <= height or not np.isfinite(joints).all():
        return 0, width
    # Use a stable input shape for the detector. Keep the full vertical field
    # and at least a square so ResizeShortestEdge does not shrink the person.
    left, right = joints[:, 0].min(), joints[:, 0].max()
    margin = height * .14
    if left < 0 or right >= width or right - left + 2 * margin > height:
        return 0, width
    x = int(np.clip(round((left + right - height) / 2), 0, width - height))
    return x, x + height


def extract_pose(predictor, raw, joints, sequence, *, single_full=False):
    """In landscape live video, skip empty sides using this frame's SMPL joints."""
    if sequence and single_full:
        x0, x1 = person_strip(joints, raw.shape[1], raw.shape[0])
        if x1 - x0 < raw.shape[1]:
            pose, multiple = _detect(predictor, raw[:, x0:x1], joints - [x0, 0], sequence)
            if pose is not None and not multiple:
                pose.origin = (pose.origin[0] + x0, pose.origin[1])
                return pose, False
            # A failed match or bystander needs the whole frame for disambiguation.
    return _detect(predictor, raw, joints, sequence)


def _detect(predictor, raw, joints, sequence):
    """Keep the selected box on the GPU until the generator-specific map is ready."""
    import torch
    from torch.nn import functional as F
    from densepose.converters import resample_fine_and_coarse_segm_to_bbox

    instances = predictor(raw)["instances"]
    if not instances.has("pred_densepose") or not len(instances):
        return None, False
    detections = torch.cat((instances.pred_boxes.tensor, instances.scores[:, None]), dim=1).cpu().numpy()
    boxes, scores = detections[:, :4], detections[:, 4]
    multiple = np.count_nonzero(scores >= .65) > 1
    index = matching_box(boxes, scores, joints)
    if index is None:
        return None, multiple
    x0, y0, x1, y1 = boxes[index]
    x, y = max(0, round(float(x0))), max(0, round(float(y0)))
    w = min(raw.shape[1] - x, int(x1 - x0))
    h = min(raw.shape[0] - y, int(y1 - y0))
    if w <= 1 or h <= 1:
        return None, multiple
    chart = instances.pred_densepose[index]
    parts = resample_fine_and_coarse_segm_to_bbox(chart, (x, y, w, h))
    if sequence:
        labels = parts[0].to(torch.uint8).cpu().numpy()
        features = None
    else:
        # The upper-body model needs UV. Gather both axes by part ID, without
        # 24 separate masked GPU reads and writes for each of the two axes.
        def coordinate(values):
            grid = F.interpolate(values, (h, w), mode="bilinear", align_corners=False)
            samples = grid[0].gather(0, parts).masked_fill_(parts == 0, 0)
            return samples.mul_(255).clamp_(0, 255).to(torch.uint8)

        iuv = torch.cat((parts.to(torch.uint8), coordinate(chart.u), coordinate(chart.v)))
        features = iuv.permute(1, 2, 0).contiguous().cpu().numpy()
        labels = features[:, :, 0].copy()
        features[:, :, 0] = labels.astype(np.float32) * (255 / 24)
        features[_TORSO_LEGS[labels]] = 255
    return PoseMap((x, y), labels, features), multiple
