#!/usr/bin/env python3
import argparse
import datetime
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


EXCLUDED_TOKENS = ("plaud", "fatsecret")
SYSTEM_PANELS = {
    "drawer.owl",
    "keybar.owl",
    "strip.owl",
    ".stock-drawer.owl",
    ".stock-keybar.owl",
    ".stock-strip.owl",
}
TARGET_WIDGETS = {
    "nothing-todo.owl",
    "nothing-calendar.owl",
}
ROW_ORDER_PREFERENCE = [
    "Путешествия",
    "Fit",
    "Крипта",
    "Finances",
    "AI",
    "Часто",
    "Избранное",
    "Работа",
    "Сбер",
]


def is_excluded(title, component=""):
    hay = f"{title} {component}".lower()
    return any(tok in hay for tok in EXCLUDED_TOKENS)


def shorten_component(component):
    if "/" not in component:
        return component
    pkg, cls = component.split("/", 1)
    if cls.startswith(pkg + "."):
        return f"{pkg}/{cls[len(pkg):]}"
    return f"{pkg}/{cls}"


def parse_nexus_dumpsys(text):
    collapsed = re.sub(r"\n\s*(workspace|hotseat)\s*\{\s*\n\s*\}", r" \1 {}", text)
    screen0_folders = []
    hotseat_folders = []
    catalog = {}
    seen_ids = set()

    for line in collapsed.splitlines():
        if "ItemInfo(" not in line:
            continue
        id_m = re.search(r"id=(\d+)", line)
        type_m = re.search(r"type=([A-Z_]+)", line)
        if not id_m or not type_m:
            continue
        item_id = int(id_m.group(1))
        item_type = type_m.group(1)

        if item_type == "FOLDER":
            if item_id in seen_ids:
                continue
            seen_ids.add(item_id)
            screen_m = re.search(r"screen=(-?\d+)", line)
            cell_m = re.search(r"cell\((-?\d+),(-?\d+)\)", line)
            title_m = re.search(r"title=([^;)]+)", line)
            if not screen_m or not cell_m:
                continue
            screen = int(screen_m.group(1))
            cx, cy = int(cell_m.group(1)), int(cell_m.group(2))
            raw_title = title_m.group(1).strip() if title_m else ""
            title = "" if raw_title in ("", "null") else raw_title
            if is_excluded(title):
                continue
            if "hotseat {}" in line:
                slot = cx if cx >= 0 else screen
                hotseat_folders.append(
                    {
                        "id": item_id,
                        "slot": slot,
                        "x": slot,
                        "y": 0,
                        "title": title or f"Док #{slot + 1}",
                        "raw_title": title,
                        "apps": [],
                    }
                )
            elif "workspace {}" in line and screen == 0:
                screen0_folders.append(
                    {
                        "id": item_id,
                        "screen": screen,
                        "x": cx,
                        "y": cy,
                        "title": title or f"Папка {len(screen0_folders) + 1}",
                        "raw_title": title,
                        "apps": [],
                    }
                )
        elif item_type in ("APP", "DEEPSHORTCUT", "SHORTCUT"):
            for m in re.finditer(
                r"targetComponent=ComponentInfo\{([^}]+)\}.*?title=(.+?)(?:\s+supportsMultiInstance=|;\s*labelState=|\))",
                line,
            ):
                comp = m.group(1).strip()
                title = m.group(2).strip()
                if not title or title == "null" or is_excluded(title, comp):
                    continue
                short = shorten_component(comp)
                catalog.setdefault(title, short)
                catalog.setdefault(title.lower(), short)

    screen0_folders.sort(key=lambda f: (f["y"], f["x"]))
    hotseat_folders.sort(key=lambda f: f["slot"])
    return {
        "screen0_folders": screen0_folders,
        "hotseat_folders": hotseat_folders,
        "catalog": catalog,
    }


def parse_uiautomator_folder(xml_text):
    root = ET.fromstring(xml_text)
    labels = []
    seen = set()

    containers = [
        node
        for node in root.iter("node")
        if "folder_content" in (node.attrib.get("resource-id") or "")
    ]
    targets = containers if containers else [root]
    for container in targets:
        for node in container.iter("node"):
            res_id = node.attrib.get("resource-id") or ""
            if "folder_name" in res_id:
                continue
            cls = node.attrib.get("class") or ""
            if "TextView" not in cls:
                continue
            text = (node.attrib.get("text") or "").strip()
            if not text or is_excluded(text):
                continue
            if text not in seen:
                seen.add(text)
                labels.append(text)
    return labels


def resolve_folder_apps(labels, catalog):
    resolved = []
    missing = []
    lower_map = {k.lower(): v for k, v in catalog.items()}
    seen_keys = set()
    for label in labels:
        if is_excluded(label):
            continue
        low = label.lower().strip()
        key = catalog.get(label) or lower_map.get(low)
        if not key:
            ellipsized = low.endswith("…") or low.endswith("...")
            stripped = low.rstrip("….").strip()
            min_len = 3 if ellipsized else 4
            if len(stripped) >= min_len:
                matches = {
                    v
                    for k, v in lower_map.items()
                    if k.startswith(stripped) or (len(k) >= 4 and stripped.startswith(k))
                }
                if len(matches) == 1:
                    key = next(iter(matches))
        if key:
            if key not in seen_keys:
                seen_keys.add(key)
                resolved.append({"key": key, "label": label})
        else:
            missing.append(label)
    return resolved, missing


def deduplicate_workspace(folders):
    seen = set()
    deduped = []
    duplicates = []
    short_folders = []
    for folder in folders:
        kept = []
        for app in folder.get("apps", []):
            key = app["key"]
            if key in seen:
                duplicates.append(key)
                continue
            seen.add(key)
            kept.append(app)
        entry = dict(folder)
        entry["apps"] = kept
        deduped.append(entry)
        if len(kept) < 2:
            short_folders.append(folder["title"])
    return deduped, duplicates, short_folders


def order_screen0_folders(folders):
    rank = {name: i for i, name in enumerate(ROW_ORDER_PREFERENCE)}
    return sorted(
        folders,
        key=lambda f: (rank.get(f["title"], 999), f.get("y", 0), f.get("x", 0)),
    )


def assign_two_row_coords(folders):
    ordered = order_screen0_folders(folders)
    total = len(ordered)
    if total == 9:
        coords = [
            (0, 0),
            (1, 0),
            (2, 0),
            (3, 0),
            (0, 1),
            (1, 1),
            (2, 1),
            (3, 1),
            (4, 1),
        ]
    else:
        coords = [(i % 5, i // 5) for i in range(total)]
    result = []
    for folder, (x, y) in zip(ordered, coords):
        entry = dict(folder)
        entry["grid_x"] = x
        entry["grid_y"] = y
        result.append(entry)
    return result


def toml_escape(text):
    return text.replace("\\", "\\\\").replace('"', '\\"')


def build_layout_toml(screen0_folders):
    placed = assign_two_row_coords(screen0_folders)
    lines = [
        "version = 1",
        "columns = 5",
        "",
        "[[page]]",
        "tiles = [",
    ]
    for folder in placed:
        apps = folder.get("apps", [])
        if len(apps) >= 2:
            app_list = ", ".join(f'"{toml_escape(a["key"])}"' for a in apps)
            title = toml_escape(folder["title"])
            lines.append(
                f'  {{ folder = "{title}", apps = [{app_list}], x = {folder["grid_x"]}, y = {folder["grid_y"]} }},'
            )
        elif len(apps) == 1:
            lines.append(
                f'  {{ app = "{toml_escape(apps[0]["key"])}", x = {folder["grid_x"]}, y = {folder["grid_y"]} }},'
            )
    lines.extend(
        [
            "]",
            "",
            "[[page]]",
            "tiles = [",
            '  { widget = "nothing-todo.owl", x = 0, y = 0, w = 5, h = 3 },',
            '  { widget = "nothing-calendar.owl", x = 0, y = 3, w = 5, h = 3 },',
            "]",
            "",
        ]
    )
    return "\n".join(lines)


def build_dock_json(hotseat_folders):
    payload = {
        "version": 1,
        "folders": [
            {
                "name": f.get("title") or f"Док #{i + 1}",
                "apps": [{"key": a["key"], "label": a["label"]} for a in f.get("apps", [])],
            }
            for i, f in enumerate(hotseat_folders[:5])
        ],
    }
    return json.dumps(payload, ensure_ascii=False, indent=2) + "\n"


def build_style_toml():
    return (
        'version = 1\n'
        'theme = "nothing-dark"\n'
        'appearance = "nothing"\n'
        "\n"
        "[accent]\n"
        'source = "system"\n'
        "\n"
        "[wallpaper]\n"
        'pattern = "auto"\n'
        "\n"
        "[home]\n"
        "app-tiles = false\n"
        "recent-apps = true\n"
        "columns = 5\n"
        "\n"
        "[widgets]\n"
        "border-width = 1\n"
        "\n"
        "[screens]\n"
        "border-width = 1\n"
        "\n"
        "[icons]\n"
        "monochrome = true\n"
        'look = "auto"\n'
        "\n"
        "[corners]\n"
        "scale = 1\n"
        "\n"
        "[agent]\n"
        'deck = "on"\n'
        'deck-mode = "split"\n'
        'status-pos = "bottom"\n'
    )


def build_deploy_plan(existing_widgets):
    keep = SYSTEM_PANELS | TARGET_WIDGETS
    remove = sorted(
        name
        for name in existing_widgets
        if name.endswith(".owl") and name not in keep and not name.startswith(".")
    )
    return {
        "remove_widgets": remove,
        "stages": [
            {"stage": "style.toml", "target": "files/style/style.toml"},
            {
                "stage": "widgets",
                "install": ["nothing-todo.owl", "nothing-calendar.owl", "strip.owl"],
                "remove": remove,
            },
            {"stage": "dock.json", "target": "files/home/dock.json"},
            {"stage": "layout.toml", "target": "files/home/layout.toml"},
        ],
    }


def adb_cmd(serial, *args):
    cmd = ["adb"]
    if serial:
        cmd.extend(["-s", serial])
    cmd.extend(args)
    return cmd


def adb_output(serial, *args, input_bytes=None):
    res = subprocess.run(
        adb_cmd(serial, *args),
        input=input_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=True,
    )
    return res.stdout.decode("utf-8", errors="replace")


def parse_bounds(bounds_str):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds_str or "")
    if not m:
        return None
    x0, y0, x1, y1 = map(int, m.groups())
    return (x0, y0, x1, y1, (x0 + x1) // 2, (y0 + y1) // 2)


def dump_ui_xml(serial):
    adb_output(serial, "shell", "uiautomator", "dump", "/sdcard/pixel_ui_dump.xml")
    return adb_output(serial, "shell", "cat", "/sdcard/pixel_ui_dump.xml")


def collect_folder_nodes_on_home(xml_text):
    root = ET.fromstring(xml_text)
    workspace_nodes = []
    hotseat_nodes = []
    has_hotseat_container = any(
        "hotseat" in (n.attrib.get("resource-id") or "") for n in root.iter("node")
    )
    screen_h = 0
    for n in root.iter("node"):
        b = parse_bounds(n.attrib.get("bounds"))
        if b is not None and b[3] > screen_h:
            screen_h = b[3]
    if screen_h <= 0:
        screen_h = 2400
    hotseat_cutoff = int(screen_h * 0.84)

    def walk(node, in_hotseat):
        res_id = node.attrib.get("resource-id") or ""
        hot = in_hotseat or ("hotseat" in res_id)
        desc = (node.attrib.get("content-desc") or "").strip()
        text = (node.attrib.get("text") or "").strip()
        cls = node.attrib.get("class") or ""
        bounds = parse_bounds(node.attrib.get("bounds"))
        is_folder = (
            "FolderIcon" in cls
            or desc.startswith("Folder")
            or desc.startswith("Папка")
            or ("folder" in res_id and bounds is not None and (bounds[2] - bounds[0]) > 80)
        )
        if is_folder and bounds is not None:
            clean_title = re.sub(r"^(?:Folder|Папка)\s*[:：]?\s*", "", desc).strip() or text
            item = {
                "title": clean_title,
                "desc": desc,
                "bounds": bounds,
                "cx": bounds[4],
                "cy": bounds[5],
            }
            if hot or (not has_hotseat_container and bounds[5] > hotseat_cutoff):
                hotseat_nodes.append(item)
            else:
                workspace_nodes.append(item)
            return
        for child in list(node):
            walk(child, hot)

    walk(root, False)
    workspace_nodes.sort(key=lambda n: (n["cy"] // 150, n["cx"]))
    hotseat_nodes.sort(key=lambda n: n["cx"])
    return workspace_nodes, hotseat_nodes


def scan_folders_via_uiautomator(serial, parsed):
    adb_output(
        serial,
        "shell",
        "am",
        "start",
        "-W",
        "-n",
        "com.google.android.apps.nexuslauncher/.NexusLauncherActivity",
    )
    time.sleep(1.0)
    home_xml = dump_ui_xml(serial)
    ws_nodes, hs_nodes = collect_folder_nodes_on_home(home_xml)

    def read_open_folder_labels():
        all_labels = []
        seen = set()
        for _ in range(4):
            folder_xml = dump_ui_xml(serial)
            page_labels = parse_uiautomator_folder(folder_xml)
            added = 0
            for lbl in page_labels:
                if lbl not in seen:
                    seen.add(lbl)
                    all_labels.append(lbl)
                    added += 1
            if added == 0 or "folder_page_indicator" not in folder_xml:
                break
            adb_output(serial, "shell", "input", "swipe", "820", "1200", "220", "1200", "220")
            time.sleep(0.4)
        return all_labels

    def scan_group(targets, nodes):
        used = set()
        for folder in targets:
            match = None
            raw = folder.get("raw_title") or ""
            if raw:
                for ni, node in enumerate(nodes):
                    if ni not in used and node["title"].lower() == raw.lower():
                        match = (ni, node)
                        break
            if match is None:
                for ni, node in enumerate(nodes):
                    if ni not in used:
                        match = (ni, node)
                        break
            if match is None:
                continue
            ni, node = match
            used.add(ni)
            adb_output(serial, "shell", "input", "tap", str(node["cx"]), str(node["cy"]))
            time.sleep(0.65)
            labels = read_open_folder_labels()
            resolved, missing = resolve_folder_apps(labels, parsed["catalog"])
            folder["apps"] = resolved
            folder["scanned_labels"] = labels
            folder["missing_labels"] = missing
            adb_output(serial, "shell", "input", "keyevent", "KEYCODE_BACK")
            time.sleep(0.45)

    scan_group(parsed["screen0_folders"], ws_nodes)
    scan_group(parsed["hotseat_folders"], hs_nodes)
    return parsed


def run_as_sh(serial, script, input_bytes=None):
    return adb_output(
        serial,
        "shell",
        f"run-as dev.omalauncher sh -c {shlex.quote(script)}",
        input_bytes=input_bytes,
    )


def write_app_file_atomic(serial, rel_path, content_bytes):
    parent = str(Path(rel_path).parent)
    tmp_path = f"{rel_path}.tmp"
    run_as_sh(
        serial,
        f"mkdir -p {shlex.quote(parent)} && cat > {shlex.quote(tmp_path)} && mv {shlex.quote(tmp_path)} {shlex.quote(rel_path)}",
        input_bytes=content_bytes,
    )


def parse_query_activities(text):
    installed = set()
    for line in text.splitlines():
        s = line.strip()
        if "/" in s and " " not in s and not s.startswith("#"):
            installed.add(shorten_component(s))
    return installed


def filter_installed_apps(folders, installed_keys):
    if not installed_keys:
        return folders, []
    filtered = []
    dropped = []
    for folder in folders:
        kept = []
        for app in folder.get("apps", []):
            key = app["key"]
            if key in installed_keys:
                kept.append(app)
            else:
                dropped.append(key)
        entry = dict(folder)
        entry["apps"] = kept
        filtered.append(entry)
    return filtered, dropped


def query_installed_components(serial):
    raw = adb_output(
        serial,
        "shell",
        "cmd",
        "package",
        "query-activities",
        "--brief",
        "-a",
        "android.intent.action.MAIN",
        "-c",
        "android.intent.category.LAUNCHER",
    )
    return parse_query_activities(raw)


def apply_deployment(serial, parsed, repo_root):
    installed_keys = query_installed_components(serial)
    live_screen0, dropped_screen0 = filter_installed_apps(parsed["screen0_folders"], installed_keys)
    live_hotseat, dropped_hotseat = filter_installed_apps(parsed["hotseat_folders"], installed_keys)
    deduped, dupes, short = deduplicate_workspace(live_screen0)
    ts = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    backup_dir = f"files/home/.backup-{ts}"
    q_backup = shlex.quote(backup_dir)
    run_as_sh(
        serial,
        f"mkdir -p {q_backup} files/style files/widgets/.removed files/home && "
        f"(cp -f files/home/layout.toml {shlex.quote(backup_dir + '/layout.toml')} 2>/dev/null || true) && "
        f"(cp -f files/home/dock.json {shlex.quote(backup_dir + '/dock.json')} 2>/dev/null || true) && "
        f"(cp -f files/style/style.toml {shlex.quote(backup_dir + '/style.toml')} 2>/dev/null || true)",
    )

    adb_output(serial, "shell", "am", "force-stop", "dev.omalauncher")
    time.sleep(0.4)

    existing_raw = run_as_sh(serial, "ls -1 files/widgets 2>/dev/null || true")
    existing = [l.strip() for l in existing_raw.splitlines() if l.strip()]
    plan = build_deploy_plan(existing)

    write_app_file_atomic(serial, "files/style/style.toml", build_style_toml().encode("utf-8"))

    examples = repo_root / "app" / "src" / "main" / "assets" / "widgets" / "examples"
    for src_name, dst_name in [
        ("nothing-todo.owl", "files/widgets/nothing-todo.owl"),
        ("nothing-calendar.owl", "files/widgets/nothing-calendar.owl"),
        ("pixel-dock-strip.owl", "files/widgets/strip.owl"),
    ]:
        data = (examples / src_name).read_bytes()
        write_app_file_atomic(serial, dst_name, data)

    for stale in plan["remove_widgets"]:
        q_src = shlex.quote(f"files/widgets/{stale}")
        q_dst = shlex.quote(f"files/widgets/.removed/{stale}")
        run_as_sh(serial, f"mv -f {q_src} {q_dst} 2>/dev/null || true")

    run_as_sh(serial, "rm -f files/home/errors.txt files/style/errors.txt 2>/dev/null || true")
    write_app_file_atomic(
        serial,
        "files/home/dock.json",
        build_dock_json(live_hotseat).encode("utf-8"),
    )
    write_app_file_atomic(
        serial,
        "files/home/layout.toml",
        build_layout_toml(deduped).encode("utf-8"),
    )

    adb_output(serial, "shell", "am", "force-stop", "dev.omalauncher")
    time.sleep(0.35)
    adb_output(serial, "shell", "am", "start", "-n", "dev.omalauncher/.MainActivity")
    return {
        "backup_dir": backup_dir,
        "duplicates_skipped": dupes,
        "dropped_uninstalled": dropped_screen0 + dropped_hotseat,
        "short_folders": short,
        "plan": plan,
    }


def main():
    parser = argparse.ArgumentParser(description="Import Pixel Launcher Screens 0-3 into Omalauncher Nothing layout.")
    parser.add_argument("--serial", default=None)
    parser.add_argument("--scan-folders", action="store_true")
    parser.add_argument("--dump-only", default=None)
    parser.add_argument("--from-dump", default=None)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parent.parent

    if args.from_dump:
        parsed = json.loads(Path(args.from_dump).read_text(encoding="utf-8"))
    else:
        raw = adb_output(
            args.serial,
            "shell",
            "dumpsys",
            "activity",
            "com.google.android.apps.nexuslauncher/.NexusLauncherActivity",
        )
        parsed = parse_nexus_dumpsys(raw)
        if args.scan_folders:
            parsed = scan_folders_via_uiautomator(args.serial, parsed)

    if args.dump_only:
        out = Path(args.dump_only)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(parsed, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    deduped, dupes, short = deduplicate_workspace(parsed["screen0_folders"])
    summary = {
        "screen0_folders": [(f["title"], len(f.get("apps", []))) for f in deduped],
        "hotseat_folders": [(f["title"], len(f.get("apps", []))) for f in parsed["hotseat_folders"]],
        "duplicates_skipped": dupes,
        "short_folders": short,
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))

    if args.dry_run or not args.apply:
        print("\n--- layout.toml preview ---")
        print(build_layout_toml(deduped))
        print("--- dock.json preview ---")
        print(build_dock_json(parsed["hotseat_folders"]))
        return 0

    result = apply_deployment(args.serial, parsed, repo_root)
    print("\n--- deployed ---")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
