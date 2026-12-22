"""Constrain RTV opacity using the selected person's current DensePose and SMPL data."""
from __future__ import annotations

import cv2
import numpy as np

_CROSS = cv2.getStructuringElement(cv2.MORPH_CROSS, (3, 3))
_SHORT_SLEEVES = {"lab_03", "lab_04", "lab_07"}


def _near(points, radius, shape):
    zone = np.zeros(shape, np.uint8)
    h, w = shape
    for x, y in points:
        if -radius <= x < w + radius and -radius <= y < h + radius:
            cv2.circle(zone, (round(float(x)), round(float(y))), radius, 255, -1)
    return zone


def _occluders(parts, joints, length):
    # Hands and head may legitimately pass over clothing. A stray part label on
    # the chest must not punch a hole when both wrists are elsewhere.
    hands = cv2.inRange(parts, 3, 4)
    wrists = joints[20:22]
    if len(wrists) == 2 and np.isfinite(wrists).all():
        hands = cv2.bitwise_and(hands, _near(wrists, round(.44 * length), parts.shape))
    head = cv2.inRange(parts, 23, 24)
    head = cv2.bitwise_and(head, _near(joints[15:16], round(.37 * length), parts.shape))
    front = cv2.bitwise_or(head, hands)
    return cv2.GaussianBlur(cv2.erode(front, _CROSS), (5, 5), .8)


def _upper(matte, parts, torso, length, short):
    # A raised arm can cause the network to label a second, nearly rectangular
    # region of the black crop background as fabric. Choose by torso overlap,
    # never by colour or largest connected area.
    torso_area = cv2.countNonZero(torso)
    if torso_area < parts.size * .002:
        return None
    solid = cv2.inRange(matte, 128, 255)
    solid = cv2.morphologyEx(solid, cv2.MORPH_OPEN, _CROSS)
    count, groups = cv2.connectedComponents(solid, connectivity=8)
    votes = np.bincount(groups[torso != 0], minlength=count)
    votes[0] = 0
    if votes.max() < .10 * torso_area:
        return None
    keep = np.where(votes >= .06 * torso_area, 255, 0).astype(np.uint8)[groups]
    # A second constraint handles spill connected to the shirt by a thin bridge.
    arms = cv2.inRange(parts, 15, 18 if short else 22)
    body = cv2.bitwise_or(torso, arms)
    radius = int(np.clip(round(length * (.14 if short else .21)), 8, 34))
    envelope = cv2.dilate(body, np.ones((2 * radius + 1, 2 * radius + 1), np.uint8))
    inside = cv2.bitwise_and(keep, envelope)
    area = cv2.countNonZero(keep)
    if area > .55 * matte.size or cv2.countNonZero(inside) < .35 * area:
        return None
    # Retain the original soft alpha at sleeve edges and soften the safety limit.
    bound = cv2.bitwise_and(cv2.dilate(keep, _CROSS, iterations=2), envelope)
    return cv2.min(matte, cv2.GaussianBlur(bound, (5, 5), .9))


def _bridge_chest(layer, matte, torso, front, length, coat):
    # Only the closed coat panel and the printed tee use this repair. Preserve
    # the collar opening, sleeves, hem, hands and existing opaque print pixels.
    neck = layer.joints[12]
    axis = layer.joints[0] - neck
    across = np.array([-axis[1], axis[0]])

    def polygon(points):
        return np.rint([neck + down * axis + side * across for down, side in points]).astype(np.int32)

    zone = np.zeros_like(matte)
    bottom = .63 if coat else .86
    cv2.fillConvexPoly(zone, polygon([(.06, -.43), (.06, .43), (bottom, .37), (bottom, -.37)]), 255)
    depth = .27 if coat else .16
    cv2.fillConvexPoly(zone, polygon([(0., -.19), (0., .19), (depth, 0.)]), 0)
    zone = cv2.bitwise_and(zone, cv2.erode(torso, _CROSS))
    zone[front > 0] = 0
    if not cv2.countNonZero(cv2.bitwise_and(zone, cv2.inRange(matte, 0, 160))):
        return

    # Bridge only gaps with strong cloth on both sides in the same frame.
    radius = int(np.clip(round(length * (.26 if coat else .18)), 6, 42))
    line = np.ones((1, 2 * radius + 1), np.uint8)
    bridge = cv2.morphologyEx(matte, cv2.MORPH_CLOSE, line, borderType=cv2.BORDER_CONSTANT, borderValue=0)
    gaps = cv2.bitwise_and(zone, cv2.inRange(matte, 0, 175))
    gaps[bridge < 210] = 0
    x, y, w, h = cv2.boundingRect(gaps)
    if not w or not h:
        return
    roi = np.s_[max(0, y - radius):y + h + radius, max(0, x - radius):x + w + radius]
    alpha = matte[roi]
    trusted = (alpha >= 225) & (front[roi] == 0) & (torso[roi] != 0)
    if not trusted.any():
        return
    # Transparent RGB can be black. Recover colour from nearby actual fabric
    # before raising opacity. Never paint with old camera frames or skin pixels.
    distance, indices = cv2.distanceTransformWithLabels(
        (~trusted).astype(np.uint8), cv2.DIST_L2, 5, labelType=cv2.DIST_LABEL_PIXEL)
    fill = (gaps[roi] != 0) & (distance <= radius) & (indices > 0)
    if not fill.any():
        return
    colours = layer.bgra[roi][:, :, :3]
    palette = np.zeros((int(indices.max()) + 1, 3), np.uint8)
    palette[indices[trusted]] = colours[trusted]
    extended = cv2.GaussianBlur(palette[indices], (5, 5), 1.)
    colours[fill] = extended[fill]
    alpha[fill] = bridge[roi][fill]


def garment_matte(layer, matte, item):
    """Return a bounded mask or None so the live and film paths keep the original frame."""
    axis = layer.joints[0] - layer.joints[12]
    length = float(np.linalg.norm(axis))
    if not np.isfinite(length) or length < 12 or length > max(matte.shape):
        return None
    torso = cv2.inRange(layer.parts, 1, 2)
    if item.kind == "upper":
        matte = _upper(matte, layer.parts, torso, length, item.key in _SHORT_SLEEVES)
        if matte is None:
            return None
    elif cv2.countNonZero(cv2.inRange(matte, 128, 255)) > .80 * matte.size:
        # Full-body garments have wide, free-hanging sleeves and skirts. Never
        # trim these to the upper-body outline.
        return None
    front = _occluders(layer.parts, layer.joints, length)
    if item.key in {"coat", "lab_03"}:
        _bridge_chest(layer, matte, torso, front, length, item.key == "coat")
    return cv2.min(matte, cv2.bitwise_not(front))
