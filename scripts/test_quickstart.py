from unittest import TestCase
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

    def test_display(self):
        primary = "Display: mDisplayId=0 (organized)\n"
        focus = "mCurrentFocus=Window{123 u0 " + MAIN + "}"
        unlocked = "  showing=false"
        self.assertTrue(visible(primary + focus, unlocked))
        self.assertFalse(visible(primary + focus, "showing=true"))
        self.assertFalse(visible(primary + focus, ""))
        self.assertFalse(visible(primary + focus.replace("u0", "u10"), unlocked))
        self.assertFalse(visible(primary + "Display: mDisplayId=1 (virtual)\n" + focus, unlocked))
        self.assertFalse(visible(primary + focus.replace(MAIN, "dev.omalauncher/.MainActivity"), unlocked))
