"""Synthetic regression cases for the shared preview and export compositor."""
import unittest
from threading import Event, get_ident
from unittest.mock import MagicMock, patch

import cv2
import numpy as np

from engine import Engine
from pose_maps import PoseMap, _SSDP, extract_pose, person_strip
from registry import CATALOG
from rtv_frame import Fitting, Layer, mesh_scale


class FullBodyPreviewTest(unittest.TestCase):
    def setUp(self):
        self.frame = np.zeros((448, 800, 3), np.uint8)
        self.joints = np.full((22, 2), [450, 190], np.float32)
        self.joints[20:22, 0] = [335, 565]

    def test_crop_and_restore_subject_coordinates(self):
        left, right = person_strip(self.joints, 800, 448)
        self.assertEqual((left, right), (226, 674))
        pose = PoseMap((42, 7), np.ones((10, 10), np.uint8), None)
        with patch("pose_maps._detect", return_value=(pose, False)) as detect:
            result, many = extract_pose(None, self.frame, self.joints, True, single_full=True)
            view, joints = detect.call_args.args[1:3]
            self.assertEqual(view.shape, (448, 448, 3))
            np.testing.assert_array_equal(joints + [left, 0], self.joints)
            self.assertEqual(result.origin, (268, 7))
            self.assertFalse(many)

    def test_wide_sleeves_or_uncertain_pose_keep_full_frame(self):
        for miss in [(None, False), (None, True)]:
            with patch("pose_maps._detect", return_value=miss) as detect:
                extract_pose(None, self.frame, self.joints, True, single_full=True)
                self.assertEqual(detect.call_count, 2)
                self.assertIs(detect.call_args.args[1], self.frame)
        self.joints[20:22, 0] = [80, 720]
        self.assertEqual(person_strip(self.joints, 800, 448), (0, 800))
        self.assertEqual(person_strip(self.joints, 448, 800), (0, 448))

    def test_single_warp_preserves_sequence_colours_and_padding(self):
        labels = np.arange(25, dtype=np.uint8).reshape(5, 5)
        pose = PoseMap((0, 0), labels, None)
        transform = np.array([[1.4, 0., 1.7], [0., 1.4, 2.1]])
        features, parts = pose.crop(transform, (12, 11), True)
        old = cv2.warpAffine(_SSDP[labels], transform, (12, 11), flags=cv2.INTER_NEAREST)
        np.testing.assert_array_equal(features, old)
        np.testing.assert_array_equal(features, _SSDP[parts])

    def test_mesa_overlaps_one_exposure_without_moving_egl(self):
        fitting = Fitting.__new__(Fitting)
        fitting.mesa = fitting.live_sequence = True
        fitting.pose_worker = fitting.anchor = None
        fitting.timings = {}
        self.addCleanup(fitting.close)
        owner = get_ident()
        parts_started, rendered = Event(), Event()
        pose, raster = object(), object()

        def parts(raw, joints, crop):
            self.assertIs(raw, self.frame)
            self.assertIs(joints, self.joints)
            self.assertNotEqual(get_ident(), owner)
            parts_started.set()
            self.assertTrue(rendered.wait(2))
            return pose, False, 4.

        def mesh(*args):
            self.assertEqual(get_ident(), owner)
            self.assertTrue(parts_started.wait(2))
            rendered.set()
            return raster

        fitting._parts, fitting._mesh = parts, mesh
        self.assertEqual(fitting._parts_and_mesh(self.frame, self.joints, MagicMock(), 0, True, True),
                         (pose, False, raster))
        fitting.close()
        self.assertIsNone(fitting.pose_worker)


class CompositionTest(unittest.TestCase):
    def setUp(self):
        self.engine = Engine()
        self.raw = np.full((512, 512, 3), 190, np.uint8)
        self.pixels = np.zeros((512, 512, 4), np.uint8)
        self.pixels[172:343, 185:327] = [32, 36, 40, 255]
        self.parts = np.zeros((512, 512), np.uint8)
        self.parts[178:340, 193:319] = 1
        self.points = np.full((22, 2), [256, 222], np.float32)
        self.points[0] = [256, 338]
        self.points[12] = [256, 178]
        self.points[15] = [256, 141]
        self.points[16:18] = [[194, 185], [318, 185]]
        self.points[20:22] = [[98, 90], [406, 100]]

    def render(self, key="lab_03", export=False):
        self.engine.item = CATALOG[key]
        layer = Layer(self.pixels.copy(), self.parts, self.points, np.eye(2, 3))
        overlay = self.engine._cutout(self.raw, self.raw, layer, export)
        return None if overlay is None else overlay.paint(self.raw, export)

    def test_raised_arms_keep_shirt_but_remove_detached_black_background(self):
        self.pixels[:110, :, 3] = 255
        self.pixels[:, :110, 3] = 255
        self.pixels[-120:, :, 3] = 255
        self.parts[150:194, 132:194] = 15
        self.pixels[150:194, 132:202] = [30, 30, 30, 255]
        for export in (False, True):
            frame = self.render(export=export)
            self.assertIsNotNone(frame)
            np.testing.assert_array_equal(frame[50, 50], self.raw[50, 50])
            np.testing.assert_array_equal(frame[254, 254], [32, 36, 40])
            np.testing.assert_array_equal(frame[175, 160], [30, 30, 30])

    def test_connected_spill_cannot_paint_the_room(self):
        self.pixels[200:264, :197] = [0, 0, 0, 255]
        frame = self.render()
        self.assertIsNotNone(frame)
        np.testing.assert_array_equal(frame[230, 50], self.raw[230, 50])

    def test_saturated_or_unanchored_layer_is_a_miss(self):
        self.pixels[:, :, 3] = 255
        self.assertIsNone(self.render())
        self.pixels[:, :, 3] = 0
        self.pixels[:100, :100, 3] = 255
        self.assertIsNone(self.render())

    def test_coat_gap_closes_without_painting_neck_or_real_hand(self):
        self.pixels[160:206, 245:267] = 0
        self.pixels[200:230, 270:298] = 0
        self.parts[232:258, 208:237] = 3
        self.points[20] = [220, 252]
        frame = self.render("coat")
        np.testing.assert_array_equal(frame[184, 256], self.raw[184, 256])
        np.testing.assert_array_equal(frame[246, 220], self.raw[246, 220])
        self.assertLess(int(frame[214, 280].max()), 75)
        self.assertGreater(int(frame[214, 280].min()), 16)

    def test_preserve_print_and_wide_sleeves(self):
        self.pixels[218:240, 235:276] = [235, 224, 202, 255]
        self.parts[219:239, 238:272] = 4  # Both wrists are above the head.
        np.testing.assert_array_equal(self.render()[230, 250], [235, 224, 202])
        self.pixels[200:325, 35:197] = [114, 148, 192, 255]
        np.testing.assert_array_equal(self.render("han")[278, 54], [114, 148, 192])

    def test_mesh_and_pose_have_same_focal_scale_after_mesa_resize(self):
        for w, h, mw, mh in [(800, 600, 640, 480), (1024, 576, 1024, 576),
                             (800, 452, 640, 360), (600, 800, 480, 640)]:
            x, y = mesh_scale(w, h, mw, mh)
            self.assertAlmostEqual(mh * x * w / mw, max(w, h))
            self.assertAlmostEqual(mh * y * h / mh, max(w, h))


if __name__ == "__main__":
    unittest.main()
