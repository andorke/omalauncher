import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import zipfile

PACKAGE = "dev.gooselauncher"
MAIN = PACKAGE + "/dev.omalauncher.MainActivity"
LIBS = {"libproot.so", "libproot-loader.so", "libsherpa-onnx-jni.so", "libwlbridge.so"}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def run(*args, timeout=60):
    result = subprocess.run(args, timeout=timeout, capture_output=True, text=True)
    require(result.returncode == 0, f"{Path(args[0]).name} failed. Check the device, authorization, APK and SDK.")
    return result.stdout.strip()


def sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def tools_dir():
    sdk = Path(os.getenv("ANDROID_HOME") or os.getenv("ANDROID_SDK_ROOT") or Path.home() / "Library/Android/sdk")
    versions = sorted((sdk / "build-tools").glob("*"), key=lambda p: [int(x) for x in re.findall(r"\d+", p.name)], reverse=True)
    for folder in versions:
        if all((folder / binary).is_file() for binary in ("aapt2", "apksigner")):
            return folder
    raise ValueError("Install Android SDK Build Tools and set ANDROID_HOME.")


def inspect_apk(path, tools, certificate):
    require(re.fullmatch("[0-9a-f]{64}", certificate), "Expected a SHA-256 certificate fingerprint.")
    signers = run(tools / "apksigner", "verify", "--print-certs", path)
    found = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$", signers, re.M)
    require(found == [certificate], "Signing certificate mismatch. Keep the existing app.")
    data = run(tools / "aapt2", "dump", "badging", path)
    info = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", data, re.M)
    minimum = re.search(r"^(?:minSdkVersion|sdkVersion):'(\d+)'", data, re.M)
    require(info and minimum and info[1] == PACKAGE, "Wrong application ID or unknown version.")
    require("launchable-activity: name='dev.omalauncher.MainActivity'" in data, "Unexpected launcher component.")
    with zipfile.ZipFile(path) as apk:
        require(all(apk.getinfo("lib/arm64-v8a/" + lib).file_size > 0 for lib in LIBS), "Missing native libraries.")
    return int(info[2]), info[3], int(minimum[1])


def action(installed, code, identical):
    if installed is None:
        return "install"
    if identical:
        return "open"
    require(installed < code, "Installed version is newer or the version code was reused. No replacement.")
    return "update"


def check_device(serial):
    require(serial, "Choose an authorized device explicitly with --serial.")
    rows = (line.split() for line in run("adb", "devices").splitlines())
    states = [row[1] for row in rows if len(row) >= 2 and row[0] == serial]
    require(len(states) == 1, "Check adb devices and select one connected phone with --serial.")
    require(states[0] != "unauthorized", "Authorize this computer on the selected phone, then retry.")
    require(states[0] != "offline", "The selected phone is offline. Reconnect it and retry.")
    require(states[0] == "device", "Check USB debugging and access to the selected phone.")


def visible(displays, policy):
    if re.findall(r"^\s*showing=(\w+)\s*$", policy, re.M) != ["false"]:
        return False
    if re.search(r"^\s*(screenState=(?!SCREEN_STATE_ON\b)|interactiveState=(?!INTERACTIVE_STATE_AWAKE\b))", policy, re.M):
        return False
    primary = re.search(r"Display: mDisplayId=0\b(.*?)(?:Display: mDisplayId=|\Z)", displays, re.S)
    return bool(primary and re.search(
        r"mCurrentFocus=Window\{[^\n]*\bu0 " + re.escape(MAIN) + r"[\s}]", primary[1]))


def wait_for_launcher(shell):
    for attempt in range(10):
        if attempt:
            time.sleep(0.5)
        if visible(shell("dumpsys", "window", "displays"), shell("dumpsys", "window", "policy")):
            return True
    return False


def compatibility(user, sdk, abi, minimum):
    require(user == "0", "Only the owner profile is supported. Switch to it first.")
    require(sdk >= minimum and "arm64-v8a" in abi.split(","), "Requires Android API %s and arm64-v8a." % minimum)


def execute(args, report):
    cert = args.certificate_sha256.lower().replace(":", "")
    tools = tools_dir()
    with tempfile.TemporaryDirectory() as tmp:
        apk = Path(tmp) / "candidate.apk"
        shutil.copyfile(args.apk, apk)
        digest = sha(apk)
        require(digest == args.sha256.lower(), "APK SHA-256 mismatch. Download the trusted artifact again.")
        code, name, minimum = inspect_apk(apk, tools, cert)
        report.update(version=name, code=code, package=PACKAGE)
        if args.verify_only:
            report.update(verified=True)
            return True
        check_device(args.serial)
        adb = ["adb", "-s", args.serial]

        def shell(*cmd):
            return run(*adb, "shell", *cmd)

        compatibility(shell("am", "get-current-user"), int(shell("getprop", "ro.build.version.sdk")),
                      shell("getprop", "ro.product.cpu.abilist"), minimum)
        local = Path(tmp) / "installed.apk"

        def pull():
            paths = shell("pm", "path", "--user", "0", PACKAGE).splitlines()
            require(len(paths) == 1 and paths[0].endswith("/base.apk"), "Expected a standalone APK.")
            run(*adb, "pull", paths[0].removeprefix("package:"), local, timeout=180)

        installed = None
        match = False
        if "package:" + PACKAGE in shell("pm", "list", "packages", "--user", "0", PACKAGE).splitlines():
            pull()
            installed = inspect_apk(local, tools, cert)[0]
            match = sha(local) == digest
        else:
            require("package:" + PACKAGE not in shell("pm", "list", "packages", "-u", PACKAGE).splitlines(),
                    "Package present for another user or archived. Check Android app settings.")
        decision = action(installed, code, match)
        report.update(action=decision, installed=False, visible=False, linux="unknown", agent="unknown")
        if decision != "open":
            flags = ["-r"] if decision == "update" else []
            output = run(*adb, "install", "--user", "0", *flags, apk, timeout=180)
            require("Success" in output, "Android declined installation. Check device policy.")
            pull()
            require(sha(local) == digest, "Installed APK differs from the verified artifact.")
        report.update(installed=True)
        shell("am", "start", "-W", "--user", "0", "-n", MAIN)
        if wait_for_launcher(shell):
            report.update(visible=True, next="Continue on the phone. If asked, choose a theme and whether to install Linux.")
            return True
        report.update(error="Unlock the phone and open GooseLauncher on its main display.")
        return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--serial")
    parser.add_argument("--sha256", required=True)
    parser.add_argument("--certificate-sha256", required=True)
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    report = {"ok": False}
    try:
        report["ok"] = execute(args, report)
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.TimeoutExpired) as exc:
        report["error"] = str(exc)
    print(json.dumps(report, ensure_ascii=False))
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
