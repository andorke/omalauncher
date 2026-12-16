from unittest import TestCase
from unittest.mock import patch
from scripts import quickstart
from scripts.quickstart import MAIN, action, compatibility, visible


class QuickstartTest(TestCase):
    def test_decisions(self):
        self.assertEqual(action(None, 1, False), "install")
        self.assertEqual(action(1, 1, True), "open")
        self.assertEqual(action(1, 2, False), "update")
        for code in (1, 2):
            with self.assertRaises(ValueError):
                action(code, 1, False)

    def test_profiles(self):
        compatibility("0", 29, "arm64-v8a,armeabi-v7a", 29)
        for args in (("10", 35, "arm64-v8a"), ("0", 28, "arm64-v8a"), ("0", 35, "x86_64")):
            with self.assertRaises(ValueError):
                compatibility(*args, 29)

    @patch("scripts.quickstart.run")
    def test_only_the_selected_phone_can_be_used(self, run):
        for state, hint in (("unauthorized", "Authorize"), ("offline", "offline"), ("", "adb devices")):
            run.return_value = "List of devices attached\nother\tdevice\nselected\t" + state
            with self.assertRaisesRegex(ValueError, hint):
                quickstart.check_device("selected")
        run.return_value = "List of devices attached\nother\toffline\nselected\tdevice"
        quickstart.check_device("selected")
        self.assertTrue(all(call.args == ("adb", "devices") for call in run.call_args_list))

    @patch("scripts.quickstart.time.sleep")
    def test_focus_may_arrive_late_or_stay_with_the_previous_launcher(self, sleep):
        primary = "Display: mDisplayId=0 (organized)\n"
        focus = "mCurrentFocus=Window{123 u0 " + MAIN + "}"
        other = focus.replace(MAIN, "com.example/.Home")
        for ready in (False, True):
            windows = iter([other, other] + [focus if ready else other] * 8)

            def shell(*args):
                return primary + next(windows) if args[-1] == "displays" else "showing=false"

            self.assertEqual(quickstart.wait_for_launcher(shell), ready)

    def test_display(self):
        primary = "Display: mDisplayId=0 (organized)\n"
        focus = "mCurrentFocus=Window{123 u0 " + MAIN + "}"
        unlocked = "  showing=false"
        self.assertTrue(visible(primary + focus, unlocked))
        self.assertFalse(visible(primary + focus, "showing=true"))
        self.assertFalse(visible(primary + focus, ""))
        self.assertFalse(visible(primary + focus, unlocked + "\n  screenState=SCREEN_STATE_OFF"))
        self.assertFalse(visible(primary + focus, unlocked + "\n  interactiveState=INTERACTIVE_STATE_SLEEP"))
        self.assertFalse(visible(primary + focus, "showing=true\n  showing=false"))
        self.assertFalse(visible(primary + focus.replace("u0", "u10"), unlocked))
        self.assertFalse(visible(primary + "Display: mDisplayId=1 (virtual)\n" + focus, unlocked))
        self.assertFalse(visible(primary + focus.replace(MAIN, "dev.omalauncher/.MainActivity"), unlocked))
