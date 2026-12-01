import threading
import time
import unittest
from unittest import mock

from multimin_backend.windows_input import WindowsInputBridge

from test_window_placement import PlacementUser32, _State, layout, make_bridge

SW_SHOWNOACTIVATE = 4


def laid_out(state, **extra):
    """Bridge with one window laid out at (10, 20, 300, 200); no watchdog thread is started."""
    user32 = PlacementUser32({77: state})
    instance = make_bridge(user32)
    instance.__dict__.pop("_reapply_layer_targets", None)  # use the real method
    instance._frame_margins = lambda hwnd: (0, 0, 0, 0)
    instance.set_layer_layout(layout(**extra))
    return user32, instance


class MakeNormalTests(unittest.TestCase):
    def setUp(self):
        self.instance = make_bridge(PlacementUser32({}))

    def test_maximized_window_filling_its_box_is_not_touched(self):
        user32 = PlacementUser32({77: _State((120, 90, 920, 690), maximized=True)})
        user32.states[77].box = (10, 20, 310, 220)  # already sits exactly on the box
        instance = make_bridge(user32)
        instance._frame_margins = lambda hwnd: (0, 0, 0, 0)
        instance._make_normal(77, 10, 20, 300, 200)
        self.assertEqual(user32.placement_sets, [])
        self.assertEqual(user32.show_calls, [])
        self.assertEqual(user32.placements, [])
        self.assertTrue(user32.states[77].maximized)

    def test_maximized_window_not_matching_box_is_placed_into_it(self):
        user32 = PlacementUser32({77: _State((120, 90, 920, 690), maximized=True)})
        instance = make_bridge(user32)
        instance._frame_margins = lambda hwnd: (0, 0, 0, 0)
        instance._make_normal(77, 10, 20, 300, 200)
        self.assertEqual(user32.placement_sets, [(77, SW_SHOWNOACTIVATE, 0, (10, 20, 310, 220))])
        self.assertEqual(user32.show_calls, [])
        self.assertFalse(user32.states[77].maximized)

    def test_maximized_keep_size_only_restores_iconic(self):
        user32 = PlacementUser32({77: _State((120, 90, 920, 690), maximized=True)})
        instance = make_bridge(user32)
        instance._make_normal(77, 10, 20)
        self.assertEqual(user32.placement_sets, [])
        self.assertEqual(user32.show_calls, [])
        self.assertEqual(user32.placements, [])
        self.assertTrue(user32.states[77].maximized)
        user32.states[77].minimized = True
        instance._make_normal(77, 10, 20)
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertEqual(user32.placement_sets, [])
        self.assertEqual(user32.placements, [])

    def test_normal_window_is_untouched(self):
        user32 = PlacementUser32({77: _State((120, 90, 920, 690))})
        instance = make_bridge(user32)
        instance._make_normal(77, 10, 20, 300, 200)
        self.assertEqual(user32.placement_sets, [])
        self.assertEqual(user32.show_calls, [])
        self.assertEqual(user32.states[77].normal, (120, 90, 920, 690))

    def test_minimized_window_is_only_restored(self):
        user32 = PlacementUser32({77: _State((120, 90, 920, 690), minimized=True, maximized=True)})
        instance = make_bridge(user32)
        instance._make_normal(77, 40, 50)
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertEqual(user32.placement_sets, [])
        self.assertEqual(user32.placements, [], "positioning is left to the caller")
        state = user32.states[77]
        self.assertFalse(state.minimized)
        self.assertTrue(state.maximized)


class ReapplyTests(unittest.TestCase):
    def test_maximized_window_is_unmaximized_into_box_by_layout(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700), maximized=True))
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))
        self.assertFalse(user32.states[77].maximized)
        self.assertEqual(user32.placement_sets, [(77, SW_SHOWNOACTIVATE, 0, (10, 20, 310, 220))])
        self.assertEqual(user32.show_calls, [])

    def test_window_that_became_maximized_again_is_placed_again(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700), maximized=True))
        user32.states[77].maximized = True  # the app maximized itself again
        user32.states[77].box = None
        count, sets = len(user32.placements), len(user32.placement_sets)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placement_sets), sets + 1)
        self.assertEqual(user32.placement_sets[-1][1:], (SW_SHOWNOACTIVATE, 0, (10, 20, 310, 220)))
        self.assertEqual(len(user32.placements), count + 1)
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))
        self.assertFalse(user32.states[77].maximized)

    def test_correctly_placed_window_is_left_alone_after_layout(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700), maximized=True))
        count, sets = len(user32.placements), len(user32.placement_sets)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count)
        self.assertEqual(len(user32.placement_sets), sets)
        self.assertEqual(user32.show_calls, [])

    def test_minimized_window_is_restored_and_placed_again(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700), maximized=True))
        user32.states[77].minimized = True  # the user minimized it again
        count = len(user32.placements)
        instance._reapply_layer_targets()
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertEqual(len(user32.placements), count + 1)
        self.assertFalse(user32.states[77].minimized)
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))

    def test_window_resized_back_to_old_size_is_placed_again(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700)))
        user32.states[77].normal = (200, 150, 1000, 700)  # app restored its old rect
        count = len(user32.placements)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count + 1)
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))

    def test_correctly_placed_window_is_left_alone(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700)))
        self.assertEqual(user32.current_rect(77), (10, 20, 310, 220))
        count, sets = len(user32.placements), len(user32.placement_sets)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count)
        self.assertEqual(len(user32.placement_sets), sets)

    def test_keep_size_window_only_replaced_when_iconic(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700)), keep_size=True)
        user32.states[77].normal = (500, 400, 900, 600)  # drifted, but keep_size ignores it
        count = len(user32.placements)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count)
        user32.states[77].maximized = True  # maximized is left alone too
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count)
        self.assertEqual(user32.show_calls, [])
        user32.states[77].minimized = True
        instance._reapply_layer_targets()
        self.assertGreater(len(user32.placements), count)
        self.assertEqual(user32.show_calls, [(77, WindowsInputBridge.SW_RESTORE)])
        self.assertFalse(user32.states[77].minimized)

    def test_nothing_happens_after_restore(self):
        user32, instance = laid_out(_State((200, 150, 1000, 700), maximized=True))
        instance._restore_layer_windows()
        user32.states[77].maximized = True
        count, sets = len(user32.placements), len(user32.placement_sets)
        instance._reapply_layer_targets()
        self.assertEqual(len(user32.placements), count)
        self.assertEqual(len(user32.placement_sets), sets)
        self.assertTrue(user32.states[77].maximized)

    def test_layout_starts_one_daemon_watchdog(self):
        user32 = PlacementUser32({77: _State((200, 150, 1000, 700))})
        instance = make_bridge(user32)
        del instance._start_layer_watchdog  # use the real method
        with mock.patch.object(threading, "Thread") as thread:
            instance.set_layer_layout(layout())
        self.assertEqual(thread.call_count, 1)
        self.assertTrue(thread.call_args.kwargs["daemon"])
        thread.return_value.start.assert_called_once_with()


class WatchdogTests(unittest.TestCase):
    def test_watchdog_reapplies_repeatedly_and_stops_when_layout_ends(self):
        instance = make_bridge(PlacementUser32({}))
        del instance._start_layer_watchdog  # use the real method
        calls = []
        instance._reapply_layer_targets = lambda: calls.append(time.monotonic())
        instance._exclusive_input = True
        instance._layer_layout_active = True
        instance._start_layer_watchdog()
        thread = instance.__dict__["_layer_watchdog"]
        self.assertTrue(thread.daemon)
        time.sleep(0.7)
        self.assertGreaterEqual(len(calls), 2)
        instance._start_layer_watchdog()  # another kick reuses the running thread
        self.assertIs(instance.__dict__["_layer_watchdog"], thread)
        instance._layer_layout_active = False
        thread.join(1.5)
        self.assertFalse(thread.is_alive())


if __name__ == "__main__":
    unittest.main()
