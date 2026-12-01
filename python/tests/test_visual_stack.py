import unittest

from multimin_backend.windows_input import WindowsInputBridge

from test_mouse_routing import bridge

TOPMOST = WindowsInputBridge.WS_EX_TOPMOST
HWND_TOP = WindowsInputBridge.HWND_TOP
HWND_TOPMOST = WindowsInputBridge.HWND_TOPMOST
HWND_NOTOPMOST = WindowsInputBridge.HWND_NOTOPMOST


def stack_bridge(order=(77, 88, 99), target=88, original_styles=None, current_styles=None):
    instance = bridge(hwnd=target)
    instance._layer_order = list(order)
    instance._layer_layout_active = True
    instance.screenshot_selecting = False
    original_styles = original_styles or {}
    instance._layer_windows = {
        hwnd: ((0, 0, 100, 100), original_styles.get(hwnd, 0), 0, 255, 0) for hwnd in order}
    instance.user32.styles.update(current_styles or {})
    instance._raise_overlay_windows = unittest_counter()
    return instance


class unittest_counter:
    def __init__(self):
        self.calls = 0

    def __call__(self):
        self.calls += 1


class VisualStackTests(unittest.TestCase):
    def test_sources_that_were_not_topmost_are_never_made_topmost(self):
        instance = stack_bridge()
        instance._reassert_visual_stack()
        afters = [after for _hwnd, after, _flags in instance.user32.z_positions]
        self.assertTrue(afters)
        self.assertNotIn(HWND_TOPMOST, afters)
        self.assertEqual(set(afters), {HWND_TOP})

    def test_currently_topmost_but_not_originally_gets_notopmost(self):
        instance = stack_bridge(current_styles={77: TOPMOST})
        instance._reassert_visual_stack()
        positions = [(hwnd, after) for hwnd, after, _flags in instance.user32.z_positions]
        self.assertIn((77, HWND_NOTOPMOST), positions)
        self.assertEqual([h for h, after in positions if after == HWND_NOTOPMOST], [77])
        # The demotion comes before that window's own HWND_TOP placement.
        self.assertLess(positions.index((77, HWND_NOTOPMOST)), positions.index((77, HWND_TOP)))

    def test_input_target_gets_the_last_top_call(self):
        instance = stack_bridge(order=(77, 88, 99), target=88)
        instance._reassert_visual_stack()
        tops = [hwnd for hwnd, after, _flags in instance.user32.z_positions if after == HWND_TOP]
        self.assertEqual(sorted(tops), [77, 88, 99])
        self.assertEqual(tops[-1], 88)

    def test_input_target_is_last_for_each_choice_of_target(self):
        for target in (77, 88, 99):
            instance = stack_bridge(order=(77, 88, 99), target=target)
            instance._reassert_visual_stack()
            tops = [hwnd for hwnd, after, _flags in instance.user32.z_positions if after == HWND_TOP]
            self.assertEqual(tops[-1], target)
            self.assertEqual(instance.user32.z_stack[0], target)

    def test_overlay_is_not_raised_when_no_source_was_originally_topmost(self):
        instance = stack_bridge()
        instance._reassert_visual_stack()
        self.assertEqual(instance._raise_overlay_windows.calls, 0)

    def test_overlay_is_raised_once_when_a_source_was_originally_topmost(self):
        instance = stack_bridge(original_styles={99: TOPMOST})
        instance._reassert_visual_stack()
        self.assertEqual(instance._raise_overlay_windows.calls, 1)
        # An originally topmost source is not demoted.
        afters = [after for _hwnd, after, _flags in instance.user32.z_positions]
        self.assertNotIn(HWND_NOTOPMOST, afters)

    def test_nothing_happens_when_layer_layout_inactive(self):
        instance = stack_bridge(original_styles={99: TOPMOST})
        instance._layer_layout_active = False
        instance._reassert_visual_stack()
        self.assertEqual(instance.user32.z_positions, [])
        self.assertEqual(instance._raise_overlay_windows.calls, 0)

    def test_nothing_happens_while_screenshot_selecting(self):
        instance = stack_bridge(original_styles={99: TOPMOST})
        instance.screenshot_selecting = True
        instance._reassert_visual_stack()
        self.assertEqual(instance.user32.z_positions, [])
        self.assertEqual(instance._raise_overlay_windows.calls, 0)

    def test_windows_missing_from_layer_state_are_skipped(self):
        instance = stack_bridge(order=(77, 88, 99), target=88)
        del instance._layer_windows[77]
        instance._reassert_visual_stack()
        touched = {hwnd for hwnd, _after, _flags in instance.user32.z_positions}
        self.assertEqual(touched, {88, 99})


if __name__ == "__main__":
    unittest.main()
