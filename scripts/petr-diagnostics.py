#!/usr/bin/env python3
import argparse
import json
import os
import subprocess
import sys
from pathlib import Path


URI = "content://dev.omalauncher.diagnostics/v1/snapshot"


def read_snapshot(serial):
    result = subprocess.run(
        ["adb", "-s", serial, "exec-out", "content", "read", "--uri", URI],
        capture_output=True, timeout=30, check=True,
    )
    try:
        data = json.loads(result.stdout)
    except ValueError:
        raise ValueError("Снимок недоступен. Проверьте подключение, разблокировку и версию Foss.") from None
    if not isinstance(data, dict) or data.get("schema") != 1 or data.get("journal_included") is not False:
        raise ValueError("Неизвестный формат диагностики.")
    tasks = data.get("task_diagnostics")
    if not isinstance(tasks, dict) or tasks.get("schema") != 1 or not isinstance(tasks.get("events"), list):
        raise ValueError("Повреждён журнал дел.")
    calls = data.get("calls")
    if not isinstance(calls, list) or not all(isinstance(c, dict) and isinstance(c.get("events"), list)
                                              and "journal" not in c for c in calls):
        raise ValueError("Повреждён журнал звонков.")
    return data


def write_snapshot(path, payload):
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(payload)
    except BaseException:
        path.unlink(missing_ok=True)
        raise


def main():
    parser = argparse.ArgumentParser(description="Снимок звонков и дел Петра без текста и аудио.")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"), help="Устройство из adb devices")
    parser.add_argument("--output", type=Path, help="Новый файл. По умолчанию JSON уходит в stdout")
    args = parser.parse_args()
    if not args.serial:
        parser.error("Укажите --serial или ANDROID_SERIAL.")
    try:
        data = read_snapshot(args.serial)
        payload = (json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n").encode()
        if args.output is None:
            sys.stdout.buffer.write(payload)
        else:
            write_snapshot(args.output, payload)
            tasks = data["task_diagnostics"]
            print(f"Звонков {len(data['calls'])}, событий дел {len(tasks['events'])}.")
            if tasks.get("gap") or data.get("unavailable_calls"):
                print("В журнале есть пропуски.", file=sys.stderr)
    except FileExistsError:
        parser.exit(1, "Файл уже существует. Выберите другой путь.\n")
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
