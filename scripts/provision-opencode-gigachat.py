#!/usr/bin/env python3
import argparse
import getpass
import json
import os
import subprocess
import sys


def read_credentials(args):
    if args.from_stdin:
        raw = sys.stdin.read().strip()
        if ":" in raw and not raw.startswith("{"):
            login, password = raw.split(":", 1)
            return login.strip(), password
        data = json.loads(raw)
        return str(data["login"]).strip(), str(data["password"])
    login = os.environ.get("GIGACHAT_LOGIN", "").strip()
    password = os.environ.get("GIGACHAT_PASSWORD", "")
    if not login:
        login = input("GigaChat login: ").strip()
    if not password:
        password = getpass.getpass("GigaChat password: ")
    return login, password


def main():
    parser = argparse.ArgumentParser(description="Provision OpenCode GigaChat credentials into debug Omalauncher")
    parser.add_argument("--serial", required=True, help="ADB device serial")
    parser.add_argument("--contour", choices=["prod", "ift"], default="prod")
    parser.add_argument("--model", default="GigaChat-4-708B-A41B")
    parser.add_argument("--no-default", action="store_true")
    parser.add_argument("--from-stdin", action="store_true", help="Read JSON {login,password} or login:password from stdin")
    args = parser.parse_args()

    login, password = read_credentials(args)
    if not login or not password:
        print("Empty login or password", file=sys.stderr)
        return 2

    payload = json.dumps(
        {
            "login": login,
            "password": password,
            "enabled": True,
            "contour": args.contour,
            "defaultModel": args.model,
            "setAsDefault": not args.no_default,
        },
        ensure_ascii=False,
    ).encode("utf-8")

    push = subprocess.run(
        [
            "adb",
            "-s",
            args.serial,
            "shell",
            "run-as dev.omalauncher sh -c 'umask 077 && cat > no_backup/gigachat-import.json'",
        ],
        input=payload,
        capture_output=True,
        timeout=20,
    )
    if push.returncode != 0:
        print(push.stderr.decode("utf-8", "replace"), file=sys.stderr)
        return push.returncode

    trigger = subprocess.run(
        [
            "adb",
            "-s",
            args.serial,
            "shell",
            "am",
            "start",
            "-n",
            "dev.omalauncher/.MainActivity",
            "--ez",
            "sync_gigachat",
            "true",
        ],
        capture_output=True,
        text=True,
        timeout=20,
    )
    if trigger.returncode != 0:
        print(trigger.stderr, file=sys.stderr)
        return trigger.returncode
    print("Provisioned encrypted GigaChat config (staging file auto-removed on import).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
