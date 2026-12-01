import ctypes
import unittest

from multimin_backend.windows_input import _Rect, WindowsInputBridge

from test_keep_size_alignment import SizedUser32
from test_mouse_routing import bridge

WINDOW = (0, 0, 1000, 600)
VISIBLE = (7, 0, 993, 593)  # typical Windows 10/11 invisible 7 px side/bottom borders


class FakeDwmapi:
    """Writes a visible frame rect through the passed pointer, like DwmGetWindowAttribute."""

    def __init__(self, visible=VISIBLE, result=0):
        self.visible = visible
        self.result = result
        self.calls = []

    def DwmGetWindowAttribute(self, hwnd, attribute, pointer, size):
        self.calls.append((hwnd, attribute, size))
        if self.result == 0:
            rect = pointer._obj
            rect.left, rect.top, rect.right, rect.bottom = self.visible
        return self.result


def make_bridge(visible=VISIBLE, result=0, window=WINDOW, dwm=True):
    instance = bridge(hwnd=77, preview=(100, 50, 800, 450))
    instance.user32 = SizedUser32(rect=window)
    instance._layer_order = []
    instance._update_layer_input = lambda: None
    instance.events = []
    instance.emit = instance.events.append
    if dwm:
        instance._dwmapi = FakeDwmapi(visible, result)
    return instance


def item(**extra):
    base = {"hwnd": 77, "x": 100, "y": 50, "width": 800, "height": 450, "opacity": 100}
    base.update(extra)
    return [base]


class FrameMarginsTests(unittest.TestCase):
    def test_margins_are_visible_frame_minus_window_rect(self):
        instance = make_bridge()
        self.assertEqual(instance._frame_margins(77), (7, 0, 7, 7))
        hwnd, attribute, size = instance._dwmapi.calls[0]
        self.assertEqual((hwnd, attribute, size), (77, 9, ctypes.sizeof(_Rect)))

    def test_dwm_failure_gives_zero_margins(self):
        self.assertEqual(make_bridge(result=0x80070005)._frame_margins(77), (0, 0, 0, 0))

    def test_out_of_range_margins_give_zero(self):
        too_big = make_bridge(visible=(100, 0, 900, 600))
        self.assertEqual(too_big._frame_margins(77), (0, 0, 0, 0))
        negative = make_bridge(visible=(-5, 0, 1000, 600))
        self.assertEqual(negative._frame_margins(77), (0, 0, 0, 0))

    def test_window_rect_failure_gives_zero(self):
        instance = make_bridge()
        instance.user32 = SizedUser32(succeed=False)
        self.assertEqual(instance._frame_margins(77), (0, 0, 0, 0))

    def test_layer_layout_outsets_window_by_margins(self):
        instance = make_bridge()
        instance.set_layer_layout(item())
        placement = instance.user32.placements[-1]
        self.assertEqual(placement[:5], (77, 93, 50, 814, 457))
        self.assertTrue(placement[5] & WindowsInputBridge.SWP_NOZORDER)
        self.assertFalse(placement[5] & WindowsInputBridge.SWP_NOSIZE)

    def test_layer_layout_keep_size_moves_with_no_resize(self):
        instance = make_bridge()
        instance.set_layer_layout(item(keep_size=True))
        placement = instance.user32.placements[-1]
        self.assertEqual(placement[:3], (77, 93, 50))
        self.assertTrue(placement[5] & WindowsInputBridge.SWP_NOSIZE)

    def test_align_target_window_outsets_by_margins(self):
        instance = make_bridge()
        instance._align_target_window(77, (100, 50, 800, 450))
        self.assertEqual(instance.user32.placements[-1][:5], (77, 93, 50, 814, 457))
        self.assertEqual(instance.events, [])

    def test_align_keep_size_reports_visible_size_and_keeps_outer_size(self):
        instance = make_bridge()
        instance._align_target_window(77, (100, 50, 800, 450), True)
        self.assertEqual(instance._mouse_target_rect, (100, 50, 986, 593))
        placement = instance.user32.placements[-1]
        self.assertEqual(placement[:5], (77, 93, 50, 1000, 600))

    def test_without_dwmapi_and_fake_hwnd_margins_are_zero_and_nothing_raises(self):
        instance = make_bridge(dwm=False)
        self.assertNotIn("_dwmapi", instance.__dict__)
        self.assertEqual(instance._frame_margins(77), (0, 0, 0, 0))
        instance.set_layer_layout(item())
        self.assertEqual(instance.user32.placements[-1][:5], (77, 100, 50, 800, 450))


if __name__ == "__main__":
    unittest.main()
