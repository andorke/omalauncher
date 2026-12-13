import hashlib
import json
from urllib.parse import urlsplit
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
src = Path(sys.argv[1]).resolve()
out = root / "build" / "edge"
assets = root / "app/libs/edge/assets"
assets.mkdir(parents=True, exist_ok=True)
out.mkdir(parents=True, exist_ok=True)
revision = subprocess.check_output(["git", "-C", src, "rev-parse", "HEAD"], text=True).strip()
if revision != "fdcd38c2fced9721c421b4c3d84bef3326798ae8":
    sys.exit("Unexpected GigaEdge Models revision")


def bundle(name):
    target = out / name
    if target.exists():
        shutil.rmtree(target)
    subprocess.run([sys.executable, src / "releases/bundle.py", src / "products/speech" / (name + ".1.0.0"), target], check=True)
    return target


archives = {}


def pack(key, folder):
    files = {}
    with zipfile.ZipFile(out / ("edge-" + key + ".zip"), "w") as archive:
        for path in sorted(folder.rglob("*")):
            if not path.is_file() or path.name == ".DS_Store":
                continue
            name = path.relative_to(folder).as_posix()
            with path.open("rb") as stream:
                digest = hashlib.sha256()
                for block in iter(lambda: stream.read(1024 * 1024), b""):
                    if block.startswith(b"version https://git-lfs.github.com/spec/v1"):
                        sys.exit("Fetch Git LFS objects first")
                    digest.update(block)
            files[name] = [path.stat().st_size, digest.hexdigest()]
            with path.open("rb") as stream, archive.open(zipfile.ZipInfo(name), "w") as entry:
                shutil.copyfileobj(stream, entry, 1024 * 1024)
    target = out / ("edge-" + key + ".zip")
    with target.open("rb") as stream:
        archives[key] = [target.stat().st_size, hashlib.file_digest(stream, "sha256").hexdigest()]
    (assets / ("edge-" + key + ".json")).write_text(json.dumps(files, sort_keys=True))


pack("asr", bundle("recognition"))
voice = bundle("synthesis")
pack("voice_3", voice)
public = src / "huggingface/GigaEdge-Models/tts/model"
config = (voice / "tts/model/config.yaml").read_text()
shutil.rmtree(voice / "tts/model")
shutil.copytree(public, voice / "tts/model")
config = config.replace("voice_3", "voice_2").replace("voice_2: 2", "voice_2: 1")
config = config.replace("tts.vits.1.2.0", "tts.oma.voice2.1")
(voice / "tts/model/config.yaml").write_text(config)
for path in [voice / "tts/meta.json", voice / "core/config.yaml"]:
    path.write_text(path.read_text().replace("tts.vits.1.2.0", "tts.oma.voice2.1"))
pack("voice_2", voice)

base = sys.argv[2].rstrip("/") if len(sys.argv) > 2 else ""
if base:
    url = urlsplit(base)
    if url.scheme != "https" or not url.hostname or url.username or url.password or url.query or url.fragment:
        sys.exit("Use an HTTPS directory without credentials, query or fragment")
(assets / "edge-archives.json").write_text(json.dumps({"base": base, "files": archives}, sort_keys=True))
