import importlib.machinery
import importlib.util
import json
from pathlib import Path
import unittest


def load_module():
    path = Path(__file__).with_name("import-pixel-launcher.py")
    if not path.is_file():
        raise ModuleNotFoundError("import-pixel-launcher.py")
    loader = importlib.machinery.SourceFileLoader("import_pixel_launcher", str(path))
    spec = importlib.util.spec_from_loader(loader.name, loader)
    mod = importlib.util.module_from_spec(spec)
    loader.exec_module(mod)
    return mod


SAMPLE_DUMPSYS = """
    	ItemInfo(id=19 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a68161
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(2,5) span(1,1) rank=0 user=UserHandle{0} title=Избранное; labelState=MANUAL)
    	ItemInfo(id=37 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a430db
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(1,4) span(1,1) rank=0 user=UserHandle{0} title=Finances; labelState=MANUAL)
    	ItemInfo(id=82 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a1e055
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(0,3) span(1,1) rank=0 user=UserHandle{0} title=Путешествия; labelState=SUGGESTED)
    	ItemInfo(id=122 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e2
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(1,3) span(1,1) rank=0 user=UserHandle{0} title=Fit; labelState=SUGGESTED)
    	ItemInfo(id=200 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e3
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(0,4) span(1,1) rank=0 user=UserHandle{0} title=Покупки; labelState=MANUAL)
    	ItemInfo(id=201 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e4
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(0,5) span(1,1) rank=0 user=UserHandle{0} title=Быт; labelState=MANUAL)
    	ItemInfo(id=202 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e5
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(1,5) span(1,1) rank=0 user=UserHandle{0} title=AI; labelState=MANUAL)
    	ItemInfo(id=203 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e6
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(3,5) span(1,1) rank=0 user=UserHandle{0} title=Работа; labelState=MANUAL)
    	ItemInfo(id=204 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e7
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(4,5) span(1,1) rank=0 user=UserHandle{0} title=Сбер; labelState=MANUAL)
    	ItemInfo(id=900 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425e8
workspace {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=5 cell(0,0) span(1,1) rank=0 user=UserHandle{0} title=Screen5Ignore; labelState=MANUAL)
    	ItemInfo(id=300 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425f0
hotseat {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=0 cell(0,0) span(1,1) rank=0 user=UserHandle{0} title=Photos; labelState=MANUAL)
    	ItemInfo(id=301 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425f1
hotseat {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=1 cell(1,0) span(1,1) rank=0 user=UserHandle{0} title=Chat; labelState=MANUAL)
    	ItemInfo(id=302 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425f2
hotseat {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=2 cell(2,0) span(1,1) rank=0 user=UserHandle{0} title=null; labelState=UNLABELED)
    	ItemInfo(id=303 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425f3
hotseat {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=3 cell(3,0) span(1,1) rank=0 user=UserHandle{0} title=Browsers; labelState=MANUAL)
    	ItemInfo(id=304 type=FOLDER container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@1a425f4
hotseat {
} targetComponent=null ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=null, user=UserHandle{0}) screen=4 cell(4,0) span(1,1) rank=0 user=UserHandle{0} title=null; labelState=UNLABELED)
    	ItemInfo(id=500 type=APP container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@7bc6f targetComponent=ComponentInfo{org.telegram.messenger/org.telegram.messenger.DefaultIcon} ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=ComponentInfo{org.telegram.messenger/org.telegram.messenger.DefaultIcon}, user=UserHandle{0}) screen=0 cell(0,0) span(1,1) rank=0 user=UserHandle{0} title=Telegram supportsMultiInstance=false nonResizeable=false)
    	ItemInfo(id=501 type=APP container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@7bc6f targetComponent=ComponentInfo{com.whatsapp/com.whatsapp.Main} ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=ComponentInfo{com.whatsapp/com.whatsapp.Main}, user=UserHandle{0}) screen=0 cell(1,0) span(1,1) rank=1 user=UserHandle{0} title=WhatsApp supportsMultiInstance=false nonResizeable=false)
    	ItemInfo(id=502 type=APP container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@7bc6f targetComponent=ComponentInfo{ai.plaud.android/ai.plaud.android.MainActivity} ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=ComponentInfo{ai.plaud.android/ai.plaud.android.MainActivity}, user=UserHandle{0}) screen=0 cell(2,0) span(1,1) rank=2 user=UserHandle{0} title=Plaud supportsMultiInstance=false nonResizeable=false)
    	ItemInfo(id=503 type=APP container=# com.android.launcher3.logger.LauncherAtom$ContainerInfo@7bc6f targetComponent=ComponentInfo{com.fatsecret.android/com.fatsecret.android.MainActivity} ResolvedTargetInfo=ResolvedTargetInfo(targetActivityComponentName=null, componentName=ComponentInfo{com.fatsecret.android/com.fatsecret.android.MainActivity}, user=UserHandle{0}) screen=0 cell(3,0) span(1,1) rank=3 user=UserHandle{0} title=FatSecret supportsMultiInstance=false nonResizeable=false)
"""

SAMPLE_FOLDER_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" resource-id="com.google.android.apps.nexuslauncher:id/folder_content" class="android.view.ViewGroup">
    <node index="0" text="Telegram" content-desc="Telegram" class="android.widget.TextView" clickable="true" />
    <node index="1" text="WhatsApp" content-desc="WhatsApp" class="android.widget.TextView" clickable="true" />
    <node index="2" text="Plaud" content-desc="Plaud" class="android.widget.TextView" clickable="true" />
  </node>
  <node index="1" resource-id="com.google.android.apps.nexuslauncher:id/folder_name" text="Chat" class="android.widget.EditText" />
</hierarchy>
"""


class ImportPixelLauncherTest(unittest.TestCase):
    def test_parse_dumpsys_filters_screens_and_excluded_apps(self):
        mod = load_module()
        parsed = mod.parse_nexus_dumpsys(SAMPLE_DUMPSYS)
        self.assertEqual(9, len(parsed["screen0_folders"]))
        self.assertEqual(5, len(parsed["hotseat_folders"]))
        titles = [f["title"] for f in parsed["screen0_folders"]]
        self.assertNotIn("Screen5Ignore", titles)
        self.assertIn("Telegram", parsed["catalog"])
        self.assertNotIn("Plaud", parsed["catalog"])
        self.assertNotIn("FatSecret", parsed["catalog"])

    def test_parse_folder_xml_and_resolve(self):
        mod = load_module()
        parsed = mod.parse_nexus_dumpsys(SAMPLE_DUMPSYS)
        labels = mod.parse_uiautomator_folder(SAMPLE_FOLDER_XML)
        self.assertEqual(["Telegram", "WhatsApp"], labels)
        resolved, missing = mod.resolve_folder_apps(labels, parsed["catalog"])
        self.assertEqual(
            [
                {"key": "org.telegram.messenger/.DefaultIcon", "label": "Telegram"},
                {"key": "com.whatsapp/.Main", "label": "WhatsApp"},
            ],
            resolved,
        )
        self.assertEqual([], missing)

    def test_deduplicate_workspace_and_flag_short_folders(self):
        mod = load_module()
        folders = [
            {"title": "A", "apps": [{"key": "a/.A", "label": "A1"}, {"key": "b/.B", "label": "B1"}]},
            {"title": "B", "apps": [{"key": "b/.B", "label": "B1"}, {"key": "c/.C", "label": "C1"}]},
        ]
        deduped, dupes, short = mod.deduplicate_workspace(folders)
        self.assertEqual(["b/.B"], dupes)
        self.assertEqual(["B"], short)
        self.assertEqual(2, len(deduped[0]["apps"]))
        self.assertEqual(1, len(deduped[1]["apps"]))

    def test_build_layout_dock_style_and_deploy_plan(self):
        mod = load_module()
        screen0 = [
            {"title": name, "apps": [{"key": f"p{i}.a/.M", "label": f"A{i}"}, {"key": f"p{i}.b/.M", "label": f"B{i}"}]}
            for i, name in enumerate(["Путешествия", "Fit", "Крипта", "Finances", "AI", "Часто", "Избранное", "Работа", "Сбер"])
        ]
        toml = mod.build_layout_toml(screen0)
        self.assertIn("version = 1", toml)
        self.assertIn("columns = 5", toml)
        self.assertIn('folder = "Сбер"', toml)
        self.assertIn("x = 4, y = 1", toml)
        self.assertIn('widget = "nothing-todo.owl", x = 0, y = 0, w = 5, h = 3', toml)
        self.assertIn('widget = "nothing-calendar.owl", x = 0, y = 3, w = 5, h = 3', toml)
        self.assertNotIn("nothing-battery", toml)
        self.assertNotIn("nothing-quick", toml)

        hotseat = [
            {"title": "Photos", "apps": [{"key": "com.google.photos/.Main", "label": "Photos"}]},
            {"title": "Chat", "apps": [{"key": "org.telegram.messenger/.DefaultIcon", "label": "Telegram"}]},
            {"title": "Док #3", "apps": [{"key": "a.b/.C", "label": "C"}]},
            {"title": "Browsers", "apps": [{"key": "com.chrome/.Main", "label": "Chrome"}]},
            {"title": "Док #5", "apps": [{"key": "d.e/.F", "label": "F"}]},
        ]
        dock = json.loads(mod.build_dock_json(hotseat))
        self.assertEqual(1, dock["version"])
        self.assertEqual(5, len(dock["folders"]))
        self.assertEqual("Chat", dock["folders"][1]["name"])

        style = mod.build_style_toml()
        self.assertIn('appearance = "nothing"', style)
        self.assertIn("columns = 5", style)
        self.assertIn('deck = "on"', style)

        plan = mod.build_deploy_plan(["10-today.owl", "20-fetch.owl", "45-terminal.owl", "50-koi.owl", "60-owl.owl", "drawer.owl", "keybar.owl"])
        self.assertEqual(["style.toml", "widgets", "dock.json", "layout.toml"], [s["stage"] for s in plan["stages"]])
        self.assertEqual(
            {"10-today.owl", "20-fetch.owl", "45-terminal.owl", "50-koi.owl", "60-owl.owl"},
            set(plan["remove_widgets"]),
        )

    def test_pixel_10_pro_row5_folders_stay_in_workspace_not_hotseat(self):
        mod = load_module()
        home_xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node bounds="[0,0][1280,2856]" class="android.widget.FrameLayout">
    <node resource-id="com.google.android.apps.nexuslauncher:id/workspace" bounds="[0,0][1280,2320]" class="android.view.ViewGroup">
      <node content-desc="Folder: Сбер" text="Сбер" class="com.android.launcher3.folder.FolderIcon" bounds="[1000,1980][1240,2260]" />
      <node content-desc="Folder: Работа" text="Работа" class="com.android.launcher3.folder.FolderIcon" bounds="[760,1980][1000,2260]" />
    </node>
    <node resource-id="com.google.android.apps.nexuslauncher:id/hotseat" bounds="[0,2320][1280,2560]" class="android.view.ViewGroup">
      <node content-desc="Folder: Chat" text="Chat" class="com.android.launcher3.folder.FolderIcon" bounds="[260,2340][500,2540]" />
    </node>
  </node>
</hierarchy>
"""
        ws, hs = mod.collect_folder_nodes_on_home(home_xml)
        self.assertEqual(["Работа", "Сбер"], [n["title"] for n in ws])
        self.assertEqual(["Chat"], [n["title"] for n in hs])

    def test_resolve_folder_apps_rejects_short_or_ambiguous_fuzzy_matches(self):
        mod = load_module()
        catalog = {
            "Alpha One": "com.a/.One",
            "Alpha Two": "com.a/.Two",
            "СберБанк Онлайн": "ru.sberbankmobile/.Main",
        }
        resolved, missing = mod.resolve_folder_apps(["Al", "Alpha", "СберБанк Онл…"], catalog)
        self.assertEqual([{"key": "ru.sberbankmobile/.Main", "label": "СберБанк Онл…"}], resolved)
        self.assertEqual(["Al", "Alpha"], missing)

    def test_apply_deployment_force_stops_before_writing_files(self):
        mod = load_module()
        calls = []

        def fake_adb(serial, *args, input_bytes=None):
            calls.append(args)
            if any("query-activities" in a for a in args):
                return "2 activities found:\n  a/.A\n  b/.B\n"
            if any("ls -1 files/widgets" in a for a in args):
                return "10-today.owl\nmy'odd.owl\n"
            return ""

        mod.adb_output = fake_adb
        mod.time.sleep = lambda _: None
        parsed = {
            "screen0_folders": [
                {
                    "title": "Сбер",
                    "apps": [
                        {"key": "a/.A", "label": "A"},
                        {"key": "b/.B", "label": "B"},
                        {"key": "gone.pkg/.Main", "label": "Gone"},
                    ],
                }
            ],
            "hotseat_folders": [
                {"title": "Chat", "apps": [{"key": "a/.A", "label": "A"}]}
            ],
        }
        repo_root = Path(__file__).resolve().parent.parent
        result = mod.apply_deployment("SER", parsed, repo_root)
        self.assertEqual(["gone.pkg/.Main"], result["dropped_uninstalled"])
        stop_idx = next(i for i, c in enumerate(calls) if c == ("shell", "am", "force-stop", "dev.omalauncher"))
        style_idx = next(i for i, c in enumerate(calls) if "style.toml" in " ".join(c) and "cat >" in " ".join(c))
        start_idx = next(i for i, c in enumerate(calls) if c == ("shell", "am", "start", "-n", "dev.omalauncher/.MainActivity"))
        self.assertLess(stop_idx, style_idx)
        self.assertLess(style_idx, start_idx)
        self.assertTrue(any("odd.owl" in " ".join(c) and "run-as dev.omalauncher sh -c " in " ".join(c) for c in calls))


if __name__ == "__main__":
    unittest.main()
