"""Synthetic regression cases for the shared preview and export compositor."""
import unittest

import numpy as np

from engine import Engine
from registry import CATALOG
from rtv_frame import Layer, mesh_scale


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
