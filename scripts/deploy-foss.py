#!/usr/bin/env python3
from __future__ import annotations

import argparse
from copy import deepcopy
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
import uuid


PACKAGE = "dev.omalauncher"
MANAGER = "moe.shizuku.privileged.api"
PERMISSION = "moe.shizuku.manager.permission.API_V23"
SHIZUKU_CONFIG = "/data/user_de/0/com.android.shell/shizuku.json"
ROOT = Path(__file__).resolve().parents[1]


class DeploymentError(RuntimeError):
    pass


def run_command(command, *, input_data=None, timeout=30):
    try:
        result = subprocess.run(command, input=input_data, capture_output=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise DeploymentError(f"{command[0]}: {error}") from error
    output = result.stdout.decode("utf-8", errors="replace")
    if result.returncode:
        detail = result.stderr.decode("utf-8", errors="replace")
        raise DeploymentError(f"{command[0]} exited {result.returncode}: {(output + detail).strip()}")
    return output


def build_install_command(serial: str, apk: str) -> list[str]:
    return ["adb", "-s", serial, "install", "-r", apk]


def install_apk(run, serial, apk):
    output = run(build_install_command(serial, apk), timeout=180)
    if "Success" not in output.splitlines():
        raise DeploymentError(f"APK update failed: {output.strip()}")


def parse_package_dump(text: str) -> dict:
    section = re.search(r"^\s*User 0:(.*?)(?=^\s*User \d+:|\Z)", text, re.M | re.S)
    uid = re.search(r"\b(?:appId|userId)=(\d+)", text)
    version = re.search(r"\bversionCode=(\d+)", text)
    if not section or not uid or not version or "installed=true" not in section[1].splitlines()[0]:
        raise DeploymentError("Cannot identify the installed package in Android user 0")
    user = section[1]
    inode = re.search(r"\bceDataInode=(\d+)", user)
    installed = re.search(r"firstInstallTime=([^\r\n]+)", user)
    if not inode or not installed:
        raise DeploymentError("Cannot read the existing installation identity")
    return {
        "uid": int(uid[1]),
        "version_code": int(version[1]),
        "data_inode": int(inode[1]),
        "first_install_time": installed[1].strip(),
        "runtime_grants": sorted(set(re.findall(r"([\w.]+): granted=true\b", user))),
        "debuggable": bool(re.search(r"\bDEBUGGABLE\b", text)),
    }


def parse_appops(text: str) -> dict:
    return dict(re.findall(r"^\s*(?:Uid mode:\s*)?([A-Z][A-Z_0-9]+):\s*(allow|foreground|ignore|deny|default|errored)\b", text, re.M))


def compare_identity(before: dict, after: dict):
    for field in ("uid", "data_inode", "first_install_time"):
        if before[field] != after[field]:
            raise DeploymentError(f"Installation {field} changed; access will not be transferred")


def compare_snapshots(before: dict, after: dict):
    compare_identity(before, after)
    for field in ("runtime_grants", "accessibility", "notification_listeners"):
        missing = set(before[field]) - set(after[field])
        if missing:
            raise DeploymentError(f"Lost {field}: {', '.join(sorted(missing))}")
    for operation, mode in before["appops"].items():
        allowed = {"allow"} if mode == "allow" else {"allow", "foreground"}
        if mode in ("allow", "foreground") and after["appops"].get(operation) not in allowed:
            raise DeploymentError(f"Lost appops access: {operation}")
    if before["home_role"] and not after["home_role"]:
        raise DeploymentError("Lost home_role")
    for path, digest in before["files"].items():
        if after["files"].get(path) != digest:
            raise DeploymentError(f"User files changed: {path}")


def home_has_focus(activities, windows):
    def on_primary(dump, header, field):
        sections = re.split(r"(?m)^[ \t]*" + header + r"(\d+)\b", dump)
        for display, body in zip(sections[1::2], sections[2::2]):
            if display == "0":
                return bool(re.search(
                    r"(?m)^[ \t]*" + field + r"=[^\n]*\bu0 " + re.escape(PACKAGE) +
                    r"/(?:" + re.escape(PACKAGE) + r")?\.MainActivity(?=[\s}])", body,
                ))
        return False

    return on_primary(activities, "Display #", "topResumedActivity") and on_primary(
        windows, "Display: mDisplayId=", "mCurrentFocus",
    )


def restore_home(device):
    for _ in range(2):
        if not device.home_selected():
            raise DeploymentError("Omalauncher lost the HOME role")
        device.shell("am", "start", "-W", "--user", "0", "-a", "android.intent.action.MAIN",
                     "-c", "android.intent.category.HOME", "-n", PACKAGE + "/.MainActivity")
        previous = False
        for _ in range(4):
            time.sleep(0.5)
            visible = device.home_visible()
            if visible and previous:
                return
            previous = visible
    raise DeploymentError("APK installed, but Omalauncher did not keep focus on display 0. Check the lock screen.")


def validate_apk_badging(text, *, release=False):
    if not re.search(r"^package: name='dev\.omalauncher' ", text, re.M):
        raise DeploymentError("APK applicationId must be dev.omalauncher")
    if ("application-debuggable" in text) == release or f"uses-permission: name='{PERMISSION}'" not in text:
        variant = "fossRelease" if release else "fossDebug"
        raise DeploymentError(f"APK must be the {variant} build with Shizuku support")


def config_entries(config):
    if not isinstance(config, dict) or type(config.get("version")) is not int or config["version"] != 2 or not isinstance(config.get("packages"), list):
        raise ValueError("Only Shizuku configuration version 2 is supported")
    seen = set()
    for entry in config["packages"]:
        if not isinstance(entry, dict) or type(entry.get("uid")) is not int or type(entry.get("flags")) is not int:
            raise ValueError("Malformed Shizuku authorization entry")
        if entry["uid"] < 0 or entry["flags"] < 0 or entry["uid"] in seen:
            raise ValueError("Invalid or duplicated Shizuku UID")
        if not isinstance(entry.get("packages"), list) or not all(isinstance(p, str) for p in entry["packages"]):
            raise ValueError("Malformed Shizuku package identity")
        seen.add(entry["uid"])
    return config["packages"]


def restore_existing_grant(before: dict, current: dict, uid: int, package: str, android_granted: bool) -> dict:
    if not android_granted:
        raise ValueError("Android Shizuku permission is not granted; authorize the app in Shizuku")
    previous = config_entries(before)
    entries = config_entries(current)
    old = next((entry for entry in previous if entry["uid"] == uid), None)
    if old is None or old["packages"] != [package] or old["flags"] & 6 != 2:
        raise ValueError("No previous Shizuku authorization for this package and UID")
    if any(package in entry["packages"] and entry["uid"] != uid for entry in entries):
        raise ValueError("Shizuku package UID changed")
    existing = next((entry for entry in entries if entry["uid"] == uid), None)
    if existing is not None:
        if existing["packages"] != [package]:
            raise ValueError("Shizuku package identity changed or shares a UID")
        if existing["flags"] & 4:
            raise ValueError("Shizuku access was explicitly denied; it will not be restored")
    result = deepcopy(current)
    if existing is None:
        result["packages"].append(deepcopy(old))
    else:
        entry = next(entry for entry in result["packages"] if entry["uid"] == uid)
        entry["flags"] |= 2
    return result


def ensure_shizuku_ready(device, before):
    state = device.wait_state()
    if state == "ready":
        return []
    if state not in ("not_running", "permission_desync"):
        raise DeploymentError(f"Shizuku is {state}; access will not be automatically granted")
    changed = device.restore_authorization(before)
    actions = ["authorization_restored"] if changed else []
    if not device.server_pid() or changed or state == "permission_desync":
        device.start_server()
        actions.append("server_started")
    device.reconnect()
    actions.append("binder_delivered")
    state = device.wait_state()
    if state != "ready":
        raise DeploymentError(f"Shizuku recovery stopped at {state}; no further restarts will be attempted")
    return actions


def android_sdk():
    configured = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not configured:
        properties = ROOT / "local.properties"
        if properties.exists():
            match = re.search(r"^sdk\.dir=(.+)$", properties.read_text(), re.M)
            configured = match[1] if match else None
    if not configured or not Path(configured).is_dir():
        raise DeploymentError("Set ANDROID_HOME or sdk.dir in local.properties")
    return Path(configured)


def sdk_file(sdk, pattern):
    matches = [p for p in sdk.glob(pattern) if p.is_file()]
    if not matches:
        raise DeploymentError(f"Android SDK is missing {pattern}")
    return max(matches, key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.parent.name)))


class Device:
    def __init__(self, serial, report_dir, run=run_command):
        self.serial = serial
        self.report_dir = Path(report_dir)
        self.run = run

    def adb(self, *args, **kwargs):
        return self.run(["adb", "-s", self.serial, *args], **kwargs)

    def shell(self, *args, **kwargs):
        return self.adb("shell", shlex.join(args), **kwargs)

    def home_selected(self):
        return PACKAGE in self.shell("cmd", "role", "get-role-holders", "--user", "0", "android.app.role.HOME").splitlines()

    def home_visible(self):
        return home_has_focus(self.shell("dumpsys", "activity", "activities"), self.shell("dumpsys", "window", "displays"))

    def preflight(self, *, release=False):
        if self.adb("get-state").strip() != "device":
            raise DeploymentError("The selected ADB device is not connected")
        if not release and self.shell("getprop", "ro.build.version.sdk").strip() != "37":
            raise DeploymentError("This deployment recovery supports Android API 37")
        if self.shell("am", "get-current-user").strip() != "0":
            raise DeploymentError("Select Android user 0 before deploying")

    def snapshot(self):
        dump = self.shell("dumpsys", "package", PACKAGE)
        snapshot = parse_package_dump(dump)
        if not snapshot["debuggable"] or PERMISSION not in dump:
            raise DeploymentError("The existing app must be fossDebug with Shizuku support")
        package_uid = self.shell("pm", "list", "packages", "-U", "--user", "0", PACKAGE).strip()
        if package_uid != f"package:{PACKAGE} uid:{snapshot['uid']}":
            raise DeploymentError("Installed package UID is ambiguous")
        snapshot["appops"] = parse_appops(self.shell("cmd", "appops", "get", "--user", "0", PACKAGE))
        for field, setting in (("accessibility", "enabled_accessibility_services"), ("notification_listeners", "enabled_notification_listeners")):
            value = self.shell("settings", "--user", "0", "get", "secure", setting).strip()
            snapshot[field] = sorted(c for c in value.split(":") if c.split("/", 1)[0] == PACKAGE)
        snapshot["home_role"] = self.home_selected()
        script = "if [ -d files/home ]; then find files/home -type f -exec sha256sum {} +; fi; if [ -f files/arch/etc/os-release ]; then sha256sum files/arch/etc/os-release; fi"
        output = self.shell("run-as", PACKAGE, "sh", "-c", script)
        snapshot["files"] = {path: digest for digest, path in re.findall(r"^([a-f0-9]{64})\s+(.+)$", output, re.M)}
        snapshot["shizuku_config"] = self.read_config()[0]
        snapshot["server_pid"] = self.server_pid()
        return snapshot


    def phone_request(self, arguments, timeout=40):
        request_id = "deploy-shizuku-" + uuid.uuid4().hex
        prefix = "files/xdg/phone/" + request_id
        payload = b"\0".join(arg.encode("utf-8") for arg in arguments) + b"\0"
        deadline = time.monotonic() + timeout
        try:
            self.shell("run-as", PACKAGE, "tee", prefix + ".req", input_data=payload, timeout=max(0.1, min(5, timeout)))
            read = f"if [ -f {prefix}.done ]; then cat {prefix}.done; fi"
            while time.monotonic() < deadline:
                reply = self.shell("run-as", PACKAGE, "sh", "-c", read, timeout=max(0.1, min(5, deadline - time.monotonic())))
                if reply:
                    status, separator, body = reply.partition("\n")
                    if status != "ok" or not separator:
                        raise DeploymentError(f"PhoneBridge: {reply.strip()}")
                    return json.loads(body)
                time.sleep(0.2)
            raise DeploymentError(f"PhoneBridge did not answer {' '.join(arguments)} within {timeout:g}s")
        finally:
            self.shell("run-as", PACKAGE, "rm", "-f", *(prefix + suffix for suffix in (".req", ".ack", ".done")), timeout=5)

    def wait_state(self):
        deadline = time.monotonic() + 15
        state = None
        last_error = None
        while time.monotonic() < deadline:
            try:
                response = self.phone_request(["system"], timeout=min(4, deadline - time.monotonic()))
                state = response.get("shizukuState")
                if state not in (None, "not_running"):
                    return state
            except DeploymentError as error:
                last_error = error
            time.sleep(0.2)
        if state is not None:
            return state
        raise DeploymentError(f"PhoneBridge is unavailable: {last_error or 'no Shizuku state in the response'}")

    def server_pid(self):
        output = self.shell("sh", "-c", "pidof shizuku_server || true").strip()
        if output and not re.fullmatch(r"\d+", output):
            raise DeploymentError("Multiple Shizuku servers found; select and stop them in Shizuku")
        return output

    def read_config(self):
        raw = self.shell("cat", SHIZUKU_CONFIG)
        try:
            config = json.loads(raw)
        except ValueError as error:
            raise DeploymentError("Cannot read the existing Shizuku configuration") from error
        return config, raw

    def restore_authorization(self, before):
        installed = parse_package_dump(self.shell("dumpsys", "package", PACKAGE))
        for field in ("uid", "data_inode", "first_install_time"):
            if installed[field] != before[field]:
                raise DeploymentError(f"Installation {field} changed before Shizuku recovery")
        current, raw = self.read_config()
        restored = restore_existing_grant(before["shizuku_config"], current, installed["uid"], PACKAGE, PERMISSION in installed["runtime_grants"])
        if current == restored:
            return False
        metadata = self.shell("stat", "-c", "%u:%g:%a", SHIZUKU_CONFIG).strip()
        parts = metadata.split(":")
        if len(parts) != 3 or parts[:2] != ["2000", "2000"] or not re.fullmatch(r"[0-7]{3,4}", parts[2]):
            raise DeploymentError("Only the ADB-owned Shizuku configuration can be restored")
        (self.report_dir / "shizuku-config-before-repair.json").write_text(raw)
        prefix = SHIZUKU_CONFIG + ".deploy-" + uuid.uuid4().hex
        expected = prefix + ".before"
        replacement = prefix + ".new"
        try:
            self.shell("tee", expected, input_data=raw.encode("utf-8"))
            self.shell("chmod", "600", expected)
            self.shell("tee", replacement, input_data=(json.dumps(restored, separators=(",", ":")) + "\n").encode("utf-8"))
            self.shell("chmod", parts[2], replacement)
            if self.shell("stat", "-c", "%u:%g:%a", replacement).strip() != metadata:
                raise DeploymentError("Cannot preserve Shizuku configuration ownership and permissions")
            if self.read_config()[1] != raw or self.shell("stat", "-c", "%u:%g:%a", SHIZUKU_CONFIG).strip() != metadata:
                raise DeploymentError("Shizuku configuration changed during recovery; no replacement performed")
            command = "cmp -s " + shlex.quote(SHIZUKU_CONFIG) + " " + shlex.quote(expected) + " && mv " + shlex.quote(replacement) + " " + shlex.quote(SHIZUKU_CONFIG)
            self.shell("sh", "-c", command)
            if self.read_config()[0] != restored or self.shell("stat", "-c", "%u:%g:%a", SHIZUKU_CONFIG).strip() != metadata:
                raise DeploymentError("Shizuku authorization write could not be confirmed")
        finally:
            self.shell("rm", "-f", expected, replacement)
        return True

    def manager_apk(self):
        paths = self.shell("pm", "path", "--user", "0", MANAGER).splitlines()
        apks = [line.removeprefix("package:") for line in paths if line.startswith("package:") and line.endswith("/base.apk")]
        if len(apks) != 1:
            raise DeploymentError("Cannot locate the installed Shizuku APK")
        return apks[0]

    def start_server(self):
        apk = self.manager_apk()
        binary = apk.rsplit("/", 1)[0] + "/lib/arm64/libshizuku.so"
        self.shell("test", "-x", binary)
        self.shell(binary, "--apk=" + apk, timeout=30)

    def reconnect(self):
        sdk = android_sdk()
        javac = str(Path(os.environ["JAVA_HOME"]) / "bin/javac") if os.environ.get("JAVA_HOME") else shutil.which("javac")
        if not javac:
            raise DeploymentError("JDK javac is required to reconnect Shizuku")
        android = sdk_file(sdk, "platforms/android-*/android.jar")
        d8 = sdk_file(sdk, "build-tools/*/d8")
        source = ROOT / "scripts/shizuku/ReconnectShizuku.java"
        with tempfile.TemporaryDirectory(prefix="relay-", dir=self.report_dir) as temporary:
            build = Path(temporary)
            classes = build / "classes"
            dex = build / "dex"
            classes.mkdir()
            dex.mkdir()
            self.run([javac, "-source", "8", "-target", "8", "-classpath", str(android), "-d", str(classes), str(source)], timeout=60)
            self.run([str(d8), "--min-api", "31", "--lib", str(android), "--output", str(dex), str(classes / "ReconnectShizuku.class")], timeout=60)
            remote = "/data/local/tmp/omalauncher-shizuku-" + uuid.uuid4().hex + ".dex"
            try:
                self.adb("push", str(dex / "classes.dex"), remote)
                self.shell("chmod", "444", remote)
                self.shell("env", "CLASSPATH=" + remote + ":" + self.manager_apk(), "app_process", "/system/bin", "--nice-name=omalauncher-shizuku-reconnect", "ReconnectShizuku", timeout=20)
            finally:
                self.shell("rm", "-f", remote)


def deploy_release(device, apk):
    before = parse_package_dump(device.shell("dumpsys", "package", PACKAGE))
    if before["debuggable"]:
        raise DeploymentError("Release updates require an existing release installation")
    selected = device.home_selected()
    digest = hashlib.sha256()
    with apk.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    install_apk(device.run, device.serial, str(apk.resolve()))
    if selected:
        restore_home(device)
    after = parse_package_dump(device.shell("dumpsys", "package", PACKAGE))
    compare_identity(before, after)
    packages = device.shell("pm", "path", "--user", "0", PACKAGE).splitlines()
    base = next((p.removeprefix("package:") for p in packages if p.endswith("/base.apk")), None)
    if not base or device.shell("sha256sum", base).split()[:1] != [digest.hexdigest()]:
        raise DeploymentError("Installed APK does not match the release file")
    return {"ok": True, "home": "verified" if selected else "not selected", "sha256": digest.hexdigest()}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Update Omalauncher in place and verify the selected home screen")
    parser.add_argument("--release", action="store_true", help="Update a signed fossRelease without debug-only recovery")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", required=True, type=Path)
    args = parser.parse_args(argv)
    report_dir = ROOT / "research/shizuku-persistence" / (datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ-") + uuid.uuid4().hex[:8])
    if not args.release:
        report_dir.mkdir(parents=True, exist_ok=True)
    report = {"serial": args.serial, "apk": str(args.apk.resolve()), "ok": False}
    try:
        if not args.apk.is_file():
            raise DeploymentError(f"APK not found: {args.apk}")
        sdk = android_sdk()
        badging = run_command([str(sdk_file(sdk, "build-tools/*/aapt2")), "dump", "badging", str(args.apk)])
        validate_apk_badging(badging, release=args.release)
        report["apk_signature"] = run_command([str(sdk_file(sdk, "build-tools/*/apksigner")), "verify", "--print-certs", str(args.apk)])
        device = Device(args.serial, report_dir)
        device.preflight(release=args.release)
        if args.release:
            print(json.dumps(deploy_release(device, args.apk)))
            return 0
        before = device.snapshot()
        restore_existing_grant(before["shizuku_config"], before["shizuku_config"], before["uid"], PACKAGE, PERMISSION in before["runtime_grants"])
        report["before"] = before
        (report_dir / "before.json").write_text(json.dumps(before, indent=2) + "\n")
        install_apk(device.run, args.serial, str(args.apk.resolve()))
        if before["home_role"]:
            restore_home(device)
        else:
            device.shell("am", "start", "-n", PACKAGE + "/.MainActivity")
        after = device.snapshot()
        report["after"] = after
        compare_snapshots(before, after)
        report["recovery"] = ensure_shizuku_ready(device, before)
        report["shell"] = device.phone_request(["shell", "id"])
        if report["shell"].get("exitCode") != 0 or "uid=2000(shell)" not in report["shell"].get("stdout", ""):
            raise DeploymentError("Shell health check did not execute successfully as the ADB shell")
        report["after"] = device.snapshot()
        compare_snapshots(before, report["after"])
        report["shizukuState"] = "ready"
        report["ok"] = True
    except (DeploymentError, ValueError) as error:
        report["error"] = str(error)
    if args.release:
        print(json.dumps({"ok": False, "error": report["error"]}))
        return 1
    (report_dir / "result.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps({key: report[key] for key in ("ok", "error", "shizukuState", "recovery") if key in report} | {"report": str(report_dir)}))
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
