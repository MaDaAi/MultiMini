import ctypes
import sys
import unittest

from multimin_backend.windows_input import _Rect, _WindowPlacement, WindowsInputBridge

from test_mouse_routing import FakeUser32, bridge

OFFSCREEN_ICON = (-32000, -32000, -31840, -31972)
SCREEN = (0, 0, 1920, 1080)
SW_SHOWMINNOACTIVE = 7
SW_SHOWNOACTIVATE = 4
SW_SHOWMAXIMIZED = 3
WPF_RESTORETOMAXIMIZED = 2


class _State:
    def __init__(self, normal, minimized=False, maximized=False):
        self.normal = tuple(normal)
        self.minimized = minimized
        self.maximized = maximized  # maximized now, or will be when restored from minimized
        self.box = None  # where a maximized window was moved/resized to (None: fills the screen)


class PlacementUser32(FakeUser32):
    """Fake user32 that tracks per-window normal/minimized/maximized state."""

    def __init__(self, states):
        super().__init__()
        self.states = states
        self.placement_sets = []
        self.show_calls = []

    def IsWindow(self, hwnd):
        return hwnd in self.states

    def current_rect(self, hwnd):
        state = self.states[hwnd]
        if state.minimized:
            return OFFSCREEN_ICON
        if state.maximized:
            return state.box or SCREEN
        return state.normal

    def GetWindowRect(self, hwnd, pointer):
        rect = ctypes.cast(pointer, ctypes.POINTER(_Rect)).contents
        rect.left, rect.top, rect.right, rect.bottom = self.current_rect(hwnd)
        return 1

    def IsIconic(self, hwnd):
        return int(self.states[hwnd].minimized)

    def IsZoomed(self, hwnd):
        state = self.states[hwnd]
        return int(state.maximized and not state.minimized)

    def GetWindowPlacement(self, hwnd, pointer):
        placement = pointer._obj
        state = self.states[hwnd]
        placement.flags = WPF_RESTORETOMAXIMIZED if (state.minimized and state.maximized) else 0
        placement.showCmd = 2 if state.minimized else (3 if state.maximized else 1)
        rc = placement.rcNormalPosition
        rc.left, rc.top, rc.right, rc.bottom = state.normal
        return 1

    def SetWindowPlacement(self, hwnd, pointer):
        placement = pointer._obj
        state = self.states[hwnd]
        rc = placement.rcNormalPosition
        state.normal = (rc.left, rc.top, rc.right, rc.bottom)
        cmd = placement.showCmd
        self.placement_sets.append((hwnd, cmd, placement.flags, state.normal))
        if cmd in (2, 6, 7):
            state.minimized = True
            state.maximized = bool(placement.flags & WPF_RESTORETOMAXIMIZED)
        elif cmd == SW_SHOWMAXIMIZED:
            state.minimized = False
            state.maximized = True
            state.box = None  # a real maximize refills the screen
        else:
            state.minimized = False
            state.maximized = False
        return 1

    def ShowWindow(self, hwnd, cmd):
        assert cmd == WindowsInputBridge.SW_RESTORE
        self.show_calls.append((hwnd, cmd))
        state = self.states[hwnd]
        if state.minimized:
            state.minimized = False  # returns to maximized if it was maximized before
        elif state.maximized:
            state.maximized = False
        return 1

    def SetWindowPos(self, hwnd, after, x, y, width, height, flags):
        state = self.states[hwnd]
        if state.maximized and not state.minimized:
            # A maximized window is moved/resized in place; its restored rect is untouched.
            left, top, right, bottom = state.box or SCREEN
            if not flags & WindowsInputBridge.SWP_NOMOVE:
                left, top, right, bottom = x, y, x + (right - left), y + (bottom - top)
            if not flags & WindowsInputBridge.SWP_NOSIZE:
                right, bottom = left + width, top + height
            state.box = (left, top, right, bottom)
            return super().SetWindowPos(hwnd, after, x, y, width, height, flags)
        left, top, right, bottom = state.normal
        if not flags & WindowsInputBridge.SWP_NOMOVE:
            left, top = x, y
            right, bottom = x + (right - state.normal[0]), y + (bottom - state.normal[1])
        if not flags & WindowsInputBridge.SWP_NOSIZE:
            right, bottom = left + width, top + height
        state.normal = (left, top, right, bottom)
        return super().SetWindowPos(hwnd, after, x, y, width, height, flags)


def make_bridge(user32, hwnd=77, preview=(10, 20, 300, 200)):
    instance = bridge(hwnd=hwnd, preview=preview)
    instance._reapply_layer_targets = lambda: None  # no real watchdog work in unit tests
    instance._start_layer_watchdog = lambda: None  # no real watchdog thread in unit tests
    instance.user32 = user32
    instance._layer_order = []
    instance._update_layer_input = lambda: None  # no visual-stack timers in unit tests
    instance.events = []
    instance.emit = instance.events.append
    return instance


def layout(hwnd=77, x=10, y=20, width=300, height=200, **extra):
    item = {"hwnd": hwnd, "x": x, "y": y, "width": width, "height": height, "opacity": 100}
    item.update(extra)
    return [item]


class LayerPlacementTests(unittest.TestCase):
    def test_minimized_normal_window_is_restored_placed_and_reminimized(self):
        original = (200, 150, 1000, 700)
        user32 = PlacementUser32({77: _State(original, minimized=True)})
        instance = make_bridge(user32)
        instance.set_layer_layout(layout())
        state = user32.states[77]
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertFalse(state.minimized or state.maximized)
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))
        self.assertEqual(user32.placement_sets, [])
        instance._restore_layer_windows()
        self.assertTrue(state.minimized)
        self.assertEqual(state.normal, original)
        self.assertEqual(user32.placement_sets[-1][1], SW_SHOWMINNOACTIVE)

    def test_minimized_from_maximized_is_restored_to_maximized_placed_and_reminimized(self):
        original = (200, 150, 1000, 700)
        user32 = PlacementUser32({77: _State(original, minimized=True, maximized=True)})
        instance = make_bridge(user32)
        instance.set_layer_layout(layout())
        state = user32.states[77]
        self.assertFalse(state.minimized)
        self.assertFalse(state.maximized, "it returns to maximized, then leaves it into the box")
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertEqual(user32.placement_sets, [(77, SW_SHOWNOACTIVATE, 0, (10, 20, 310, 220))])
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))

        instance._restore_layer_windows()
        self.assertTrue(state.minimized)
        self.assertEqual(state.normal, original)
        self.assertTrue(state.maximized, "it was maximized before being minimized, so it restores to maximized")
        self.assertNotEqual(user32.current_rect(77)[:2], (10, 20))
        # Layout placed it once into the box; the exit restore puts it back to minimized.
        self.assertEqual(len(user32.placement_sets), 2)
        self.assertEqual(user32.placement_sets[-1][1], SW_SHOWMINNOACTIVE)
        # Nothing may park the window at the off-screen icon position as a real rectangle.
        self.assertTrue(all(call[1] > -32000 for call in user32.placements))
        self.assertNotIn(77, instance.__dict__["_saved_placements"])

    def test_normal_window_gets_original_rect_back_without_activation(self):
        original = (300, 250, 1100, 850)
        user32 = PlacementUser32({77: _State(original)})
        instance = make_bridge(user32)
        instance.set_layer_layout(layout())
        self.assertEqual(user32.states[77].normal, (10, 20, 310, 220))
        instance._restore_layer_windows()
        state = user32.states[77]
        self.assertEqual(state.normal, original)
        self.assertFalse(state.minimized or state.maximized)
        self.assertEqual(user32.placement_sets[-1][1], SW_SHOWNOACTIVATE)
        # Only a z-order change follows the placement; it must not move or resize.
        last = user32.placements[-1]
        self.assertTrue(last[5] & WindowsInputBridge.SWP_NOMOVE and last[5] & WindowsInputBridge.SWP_NOSIZE)
        self.assertEqual(user32.z_positions[-1][1], WindowsInputBridge.HWND_NOTOPMOST)

    def test_maximized_window_is_unmaximized_into_box_for_layout_and_maximized_on_restore(self):
        original = (120, 90, 920, 690)
        user32 = PlacementUser32({77: _State(original, maximized=True)})
        instance = make_bridge(user32)
        instance._frame_margins = lambda hwnd: (7, 0, 7, 7)
        instance.set_layer_layout(layout())
        state = user32.states[77]
        self.assertFalse(state.maximized, "a maximized window not filling its box leaves maximized")
        self.assertEqual(user32.show_calls, [])
        # One SetWindowPlacement straight into the box, then SetWindowPos with the
        # preview box outset by the invisible frame margins.
        self.assertEqual(user32.placement_sets, [(77, SW_SHOWNOACTIVATE, 0, (10, 20, 310, 220))])
        self.assertEqual(user32.placements[0][:5], (77, 3, 20, 314, 207))
        self.assertEqual(user32.current_rect(77), (3, 20, 317, 227))
        instance._restore_layer_windows()
        self.assertTrue(state.maximized)
        self.assertFalse(state.minimized)
        self.assertEqual(state.normal, original)
        self.assertEqual(len(user32.placement_sets), 2)
        self.assertEqual(user32.placement_sets[-1][1], SW_SHOWMAXIMIZED)
        self.assertEqual(user32.current_rect(77), SCREEN)

    def test_set_multitask_off_clears_leftover_placements(self):
        user32 = PlacementUser32({77: _State((200, 150, 1000, 700), minimized=True)})
        instance = make_bridge(user32)
        instance._save_placement(77)
        self.assertIn(77, instance.__dict__["_saved_placements"])
        instance._restore_layer_windows = lambda: None
        instance._release_mouse_buttons = lambda: None
        instance._unregister_hotkeys = lambda: None
        instance._set_click_through = lambda _enabled: None
        instance._overlay_hwnd = 0
        instance.set_multitask(False, False)
        self.assertEqual(instance.__dict__.get("_saved_placements", {}), {})


class AlignPlacementTests(unittest.TestCase):
    def test_keep_size_on_minimized_window_uses_restored_normal_size(self):
        user32 = PlacementUser32({77: _State((200, 150, 1180, 730), minimized=True)})  # 980x580 normal
        instance = make_bridge(user32, preview=(300, 200, 640, 360))
        instance._align_target_window(77, (300, 200, 640, 360), True)
        self.assertEqual(user32.placements[-1][:5], (77, 300, 200, 980, 580))
        self.assertEqual(instance._mouse_target_rect, (300, 200, 980, 580))
        self.assertFalse(user32.states[77].minimized)
        self.assertEqual(instance.events, [])
        self.assertEqual(user32.placement_sets, [], "keep_size never changes the window state")

    def test_restore_aligned_window_puts_minimized_window_back(self):
        original = (200, 150, 1180, 730)
        user32 = PlacementUser32({77: _State(original, minimized=True, maximized=True)})
        instance = make_bridge(user32, preview=(300, 200, 640, 360))
        instance._align_target_window(77, (300, 200, 640, 360), False)
        state = user32.states[77]
        self.assertFalse(state.minimized)
        self.assertFalse(state.maximized, "restored, then un-maximized into the preview box")
        self.assertEqual(user32.placement_sets, [(77, SW_SHOWNOACTIVATE, 0, (300, 200, 940, 560))])
        instance._restore_aligned_window()
        self.assertTrue(state.minimized)
        self.assertEqual(state.normal, original)
        self.assertEqual(user32.placement_sets[-1][1], SW_SHOWMINNOACTIVE)
        self.assertTrue(all(call[1] > -32000 for call in user32.placements))


class PlacementBookkeepingTests(unittest.TestCase):
    def test_saving_twice_keeps_the_first_placement(self):
        original = (200, 150, 1000, 700)
        user32 = PlacementUser32({77: _State(original)})
        instance = make_bridge(user32)
        instance._save_placement(77)
        user32.states[77].normal = (5, 5, 105, 105)  # window moved by MultiMini meanwhile
        instance._save_placement(77)
        saved = instance.__dict__["_saved_placements"][77]
        rc = saved.rcNormalPosition
        self.assertEqual((rc.left, rc.top, rc.right, rc.bottom), original)
        self.assertTrue(instance._restore_placement(77))
        self.assertEqual(user32.states[77].normal, original)
        self.assertFalse(instance._restore_placement(77), "placement is consumed by the first restore")

    # ctypes.wintypes.LONG is 8 bytes on Linux/macOS; the struct is only used on Windows.
    @unittest.skipUnless(sys.platform == "win32", "WINDOWPLACEMENT layout is Windows-only")
    def test_placement_struct_is_sized_for_the_api(self):
        self.assertEqual(ctypes.sizeof(_WindowPlacement), 44)


class RectFallbackTests(unittest.TestCase):
    def test_fake_without_get_window_placement_restores_saved_rect(self):
        user32 = FakeUser32()  # reports (1000, 500, 2000, 1500) and has no GetWindowPlacement
        self.assertFalse(hasattr(user32, "GetWindowPlacement"))
        instance = make_bridge(user32)
        instance.set_layer_layout(layout())
        instance._restore_layer_windows()
        expected = (77, 1000, 500, 1000, 1000, WindowsInputBridge.SWP_NOACTIVATE | WindowsInputBridge.SWP_FRAMECHANGED)
        self.assertEqual(user32.placements[-1], expected)

    def test_fake_without_get_window_placement_restores_aligned_rect(self):
        user32 = FakeUser32()
        instance = make_bridge(user32, preview=(300, 200, 640, 360))
        instance._align_target_window(77, (300, 200, 640, 360), False)
        instance._restore_aligned_window()
        self.assertEqual(user32.placements[-1][:5], (77, 1000, 500, 1000, 1000))


if __name__ == "__main__":
    unittest.main()
