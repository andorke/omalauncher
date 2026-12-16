import contextlib
import importlib.machinery
import importlib.util
import io
import unittest
from unittest.mock import Mock, patch

from copy import deepcopy
from pathlib import Path


PACKAGE = "dev.example.launcher"
PERMISSION = "moe.shizuku.manager.permission.API_V23"
PACKAGE_DUMP = """
  Package [dev.example.launcher] (abcd):
    appId=10042
    versionCode=51 minSdk=29 targetSdk=37
    versionName=1.15.0
    flags=[ DEBUGGABLE HAS_CODE ]
    requested permissions:
      moe.shizuku.manager.permission.API_V23
    User 0: ceDataInode=345 installed=true stopped=false
      firstInstallTime=2026-01-02 03:04:05
      runtime permissions:
        android.permission.RECORD_AUDIO: granted=true, flags=[ USER_SET ]
        moe.shizuku.manager.permission.API_V23: granted=true, flags=[ USER_SET ]
        android.permission.CAMERA: granted=false, flags=[]
    User 10: ceDataInode=0 installed=false
      runtime permissions:
        android.permission.CAMERA: granted=true, flags=[]
"""


def load_module(test):
    path = Path(__file__).with_name("deploy-foss.py")
    test.assertTrue(path.is_file(), "deploy-foss.py is not implemented")
    loader = importlib.machinery.SourceFileLoader("deploy_foss", str(path))
    spec = importlib.util.spec_from_loader(loader.name, loader)
    module = importlib.util.module_from_spec(spec)
    loader.exec_module(module)
    return module


class DeployFossTest(unittest.TestCase):
    def setUp(self):
        self.mod = load_module(self)

    def test_install_command_preserves_existing_data(self):
        self.assertEqual(
            ["adb", "-s", "SERIAL", "install", "-r", "build.apk"],
            self.mod.build_install_command("SERIAL", "build.apk"),
        )

    def test_missing_serial_is_rejected(self):
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as failure:
            self.mod.main(["--apk", "build.apk"])
        self.assertEqual(2, failure.exception.code)

    def test_install_failure_never_uninstalls_or_clears_data(self):
        commands = []

        def run(command, **kwargs):
            commands.append(command)
            return "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]"

        with self.assertRaisesRegex(self.mod.DeploymentError, "UPDATE_INCOMPATIBLE"):
            self.mod.install_apk(run, "SERIAL", "build.apk")
        self.assertEqual([["adb", "-s", "SERIAL", "install", "-r", "build.apk"]], commands)

    def test_release_requires_a_signed_build_variant_and_foss_permissions(self):
        release = "package: name='dev.omalauncher' versionCode='51'\nuses-permission: name='" + PERMISSION + "'\n"
        self.mod.validate_apk_badging(release, release=True)
        for bad in (release + "application-debuggable", release.replace(PERMISSION, "other")):
            with self.assertRaises(self.mod.DeploymentError):
                self.mod.validate_apk_badging(bad, release=True)

    def test_only_primary_display_with_our_activity_and_focus_counts(self):
        active = "Display #0 (activities from top to bottom):\n  topResumedActivity=ActivityRecord{abc u0 dev.omalauncher/.MainActivity t8}"
        focus = "  Display: mDisplayId=0 (organized)\n  mCurrentFocus=Window{abc u0 dev.omalauncher/dev.omalauncher.MainActivity}"
        self.assertTrue(self.mod.home_has_focus(active, focus))
        for activity, window in [
            (active.replace("dev.omalauncher", "other"), focus),
            (active, focus.replace("dev.omalauncher", "other")),
            (active.replace("#0", "#2"), focus),
            (active, focus.replace("=0 ", "=2 ")),
            (active.replace("u0 ", "u10 "), focus),
            ("", ""),
        ]:
            self.assertFalse(self.mod.home_has_focus(activity, window))

    def test_restore_checks_focus_again_after_android_changes_launcher(self):
        device = Mock()
        device.home_selected.return_value = True
        device.home_visible.side_effect = [True, False, False, False, True, True]
        with patch.object(self.mod.time, "sleep"):
            self.mod.restore_home(device)
        self.assertEqual(2, device.shell.call_count)
        self.assertIn("android.intent.category.HOME", device.shell.call_args.args)
        self.assertIn("-W", device.shell.call_args.args)

    def test_missing_home_role_or_hidden_window_never_reports_success(self):
        device = Mock()
        device.home_selected.return_value = False
        with self.assertRaises(self.mod.DeploymentError):
            self.mod.restore_home(device)
        device.shell.assert_not_called()
        device.home_selected.return_value = True
        device.home_visible.return_value = False
        with patch.object(self.mod.time, "sleep"), self.assertRaises(self.mod.DeploymentError):
            self.mod.restore_home(device)
        self.assertEqual(2, device.shell.call_count)

    def test_package_snapshot_reads_only_user_zero_grants(self):
        snapshot = self.mod.parse_package_dump(PACKAGE_DUMP)
        self.assertEqual(10042, snapshot["uid"])
        self.assertEqual(345, snapshot["data_inode"])
        self.assertEqual(51, snapshot["version_code"])
        self.assertEqual("2026-01-02 03:04:05", snapshot["first_install_time"])
        self.assertEqual(["android.permission.RECORD_AUDIO", PERMISSION], snapshot["runtime_grants"])

    def test_appops_snapshot_ignores_timestamps(self):
        self.assertEqual(
            {"MANAGE_EXTERNAL_STORAGE": "allow", "RECORD_AUDIO": "foreground"},
            self.mod.parse_appops("MANAGE_EXTERNAL_STORAGE: allow; time=+2s\nRECORD_AUDIO: foreground; rejectTime=+3s"),
        )

    def test_snapshot_comparison_accepts_version_and_timestamp_changes(self):
        before = self.snapshot()
        after = deepcopy(before)
        after["version_code"] = 52
        after["last_update_time"] = "later"
        self.mod.compare_snapshots(before, after)
        self.assertEqual(51, before["version_code"])

    def test_snapshot_comparison_rejects_lost_grant_or_changed_identity(self):
        changes = {
            "uid": 10043,
            "data_inode": 346,
            "first_install_time": "different installation",
            "runtime_grants": [],
            "appops": {"MANAGE_EXTERNAL_STORAGE": "ignore"},
            "accessibility": [],
            "notification_listeners": [],
            "home_role": False,
            "files": {},
        }
        for field, value in changes.items():
            with self.subTest(field=field):
                before = self.snapshot()
                after = deepcopy(before)
                after[field] = value
                with self.assertRaisesRegex(self.mod.DeploymentError, field):
                    self.mod.compare_snapshots(before, after)

    def test_apk_validation_requires_debug_foss_package(self):
        badging = "package: name='dev.omalauncher' versionCode='51'\napplication-debuggable\nuses-permission: name='" + PERMISSION + "'\n"
        self.mod.validate_apk_badging(badging)
        for invalid in [badging.replace("dev.omalauncher", "dev.other"), badging.replace("application-debuggable", ""), badging.replace(PERMISSION, "other.permission")]:
            with self.subTest(invalid=invalid), self.assertRaises(self.mod.DeploymentError):
                self.mod.validate_apk_badging(invalid)

    @staticmethod
    def snapshot():
        return {
            "uid": 10042,
            "data_inode": 345,
            "first_install_time": "2026-01-02 03:04:05",
            "version_code": 51,
            "runtime_grants": [PERMISSION],
            "appops": {"MANAGE_EXTERNAL_STORAGE": "allow"},
            "accessibility": [PACKAGE + "/.PhoneControlService"],
            "notification_listeners": [PACKAGE + "/.Listener"],
            "home_role": True,
            "files": {"files/home/layout": "abc", "files/arch/etc/os-release": "def"},
        }


class ShizukuGrantTest(unittest.TestCase):
    def setUp(self):
        self.mod = load_module(self)
        self.assertTrue(hasattr(self.mod, "restore_existing_grant"), "Shizuku grant restoration is not implemented")
        self.entry = {"uid": 10042, "flags": 2, "packages": [PACKAGE], "extra": "keep"}
        self.before = {"version": 2, "packages": [deepcopy(self.entry)]}
        self.other = {"uid": 10043, "flags": 2, "packages": ["dev.example.other"], "unknown": [1, 2]}
        self.current = {"version": 2, "packages": [deepcopy(self.other)], "unknown": {"keep": True}}

    def restore(self, **kwargs):
        return self.mod.restore_existing_grant(
            kwargs.get("before", self.before), kwargs.get("current", self.current),
            10042, PACKAGE, kwargs.get("android_granted", True),
        )

    def test_restores_only_previous_grant_and_preserves_unrelated_data(self):
        original = deepcopy(self.current)
        result = self.restore()
        self.assertEqual([self.other, self.entry], result["packages"])
        self.assertEqual({"keep": True}, result["unknown"])
        self.assertEqual(original, self.current)

    def test_existing_grant_requires_no_write(self):
        self.current["packages"].append(deepcopy(self.entry))
        self.assertEqual(self.current, self.restore())

    def test_preserves_other_flag_bits_when_restoring_unset_permission(self):
        self.current["packages"].append({"uid": 10042, "flags": 16, "packages": [PACKAGE], "current": "keep"})
        self.assertEqual({"uid": 10042, "flags": 18, "packages": [PACKAGE], "current": "keep"}, self.restore()["packages"][-1])

    def test_refuses_revoked_android_permission(self):
        with self.assertRaises(ValueError):
            self.restore(android_granted=False)

    def test_refuses_missing_or_denied_previous_authorization(self):
        for entries in [[], [{"uid": 10042, "flags": 0, "packages": [PACKAGE]}], [{"uid": 10042, "flags": 4, "packages": [PACKAGE]}]]:
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                self.restore(before={"version": 2, "packages": entries})

    def test_refuses_explicit_denial_in_current_config(self):
        for flags in [4, 6]:
            current = {"version": 2, "packages": [{"uid": 10042, "flags": flags, "packages": [PACKAGE]}]}
            with self.subTest(flags=flags), self.assertRaises(ValueError):
                self.restore(current=current)

    def test_refuses_changed_uid_or_another_package_in_same_uid(self):
        variants = [
            [{"uid": 10044, "flags": 2, "packages": [PACKAGE]}],
            [{"uid": 10042, "flags": 0, "packages": ["dev.example.different"]}],
            [{"uid": 10042, "flags": 0, "packages": [PACKAGE, "dev.example.shared"]}],
        ]
        for entries in variants:
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                self.restore(current={"version": 2, "packages": entries})

    def test_refuses_unknown_or_malformed_configuration(self):
        variants = [{"version": 3, "packages": []}, {"version": 2, "packages": None}, {"version": 2, "packages": [self.entry, self.entry]}, {"version": 2, "packages": [{"uid": 10042, "flags": "2", "packages": [PACKAGE]}]}]
        for current in variants:
            with self.subTest(current=current), self.assertRaises(ValueError):
                self.restore(current=current)


class RecoveryDevice:
    def __init__(self, states, alive=True, changed=False):
        self.states = iter(states)
        self.alive = alive
        self.changed = changed
        self.calls = []

    def wait_state(self):
        self.calls.append("state")
        return next(self.states)

    def server_pid(self):
        self.calls.append("pid")
        return "1234" if self.alive else ""

    def restore_authorization(self, before):
        self.calls.append("authorization")
        return self.changed

    def start_server(self):
        self.calls.append("start")

    def reconnect(self):
        self.calls.append("reconnect")


class ShizukuRecoveryTest(unittest.TestCase):
    def setUp(self):
        self.mod = load_module(self)
        self.assertTrue(hasattr(self.mod, "ensure_shizuku_ready"), "Shizuku recovery is not implemented")

    def test_ready_server_is_not_restarted_or_reauthorized(self):
        device = RecoveryDevice(["ready"])
        self.assertEqual([], self.mod.ensure_shizuku_ready(device, {}))
        self.assertEqual(["state"], device.calls)

    def test_missing_binder_on_live_server_only_reconnects(self):
        device = RecoveryDevice(["not_running", "ready"])
        self.assertEqual(["binder_delivered"], self.mod.ensure_shizuku_ready(device, {}))
        self.assertNotIn("start", device.calls)

    def test_stopped_server_starts_once(self):
        device = RecoveryDevice(["not_running", "ready"], alive=False)
        self.assertEqual(["server_started", "binder_delivered"], self.mod.ensure_shizuku_ready(device, {}))
        self.assertEqual(1, device.calls.count("start"))

    def test_desync_reloads_existing_authorization_once(self):
        device = RecoveryDevice(["permission_desync", "ready"], changed=True)
        self.assertEqual(["authorization_restored", "server_started", "binder_delivered"], self.mod.ensure_shizuku_ready(device, {}))
        self.assertEqual(1, device.calls.count("start"))

    def test_refusal_is_not_automatically_reauthorized(self):
        device = RecoveryDevice(["permission_required"])
        with self.assertRaises(self.mod.DeploymentError):
            self.mod.ensure_shizuku_ready(device, {})
        self.assertEqual(["state"], device.calls)

    def test_failed_reconnection_stops_without_restart_loop(self):
        device = RecoveryDevice(["not_running", "not_running"])
        with self.assertRaisesRegex(self.mod.DeploymentError, "not_running"):
            self.mod.ensure_shizuku_ready(device, {})
        self.assertEqual(1, device.calls.count("reconnect"))
        self.assertNotIn("start", device.calls)


if __name__ == "__main__":
    unittest.main()
