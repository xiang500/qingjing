"""Download only selected RTV checkpoints. No camera access or model execution."""
from __future__ import annotations

import hashlib
import os
import sys
from pathlib import Path
from urllib.request import Request, urlopen

from registry import CATALOG, MANIFEST, SOURCE, StudioError

DENSEPOSE = "https://dl.fbaipublicfiles.com/densepose/densepose_rcnn_R_50_FPN_s1x/165712039/model_final_162be9.pkl"
BEV = "https://github.com/ZaiqiangWu/ROMP/releases/download/V2.0/"
BODY_FILES = ("ROMP.pkl", "smpl_packed_info.pth", "smpla_packed_info.pth", "smil_packed_info.pth", "BEV.pth")


def digest(path: Path) -> str:
    sha = hashlib.sha256()
    with path.open("rb") as fp:
        for chunk in iter(lambda: fp.read(1024 * 1024), b""):
            sha.update(chunk)
    return sha.hexdigest()


def download(url: str, dest: Path, expected: str | None = None, size: int | None = None):
    if dest.is_file() and (digest(dest) == expected if expected else dest.stat().st_size > 100_000):
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_name(dest.name + ".partial")
    start = part.stat().st_size if part.exists() and expected else 0
    if size and start >= size:
        start = 0
    headers = {"User-Agent": "Qingjing-RTV/1"}
    if start:
        headers["Range"] = f"bytes={start}-"
    print("准备", dest.parent.name, dest.name, flush=True)
    with urlopen(Request(url, headers=headers), timeout=120) as response:
        if response.headers.get_content_type() == "text/html":
            raise StudioError(f"{dest.name} 的下载地址返回了网页，未使用此文件。")
        mode = "ab" if start and response.status == 206 else "wb"
        received = 0
        with part.open(mode) as out:
            while block := response.read(1024 * 1024):
                out.write(block)
                received += len(block)
                if size and received % (64 * 1024 * 1024) == 0:
                    print(f"  {out.tell() * 100 / size:.0f}%", flush=True)
        length = response.headers.get("Content-Length")
        if length and received != int(length):
            raise StudioError(f"{dest.name} 下载中断，请重新运行。")
    if (size and part.stat().st_size != size) or part.stat().st_size < 100_000:
        raise StudioError(f"{dest.name} 下载不完整，请重新运行。")
    if expected and digest(part) != expected:
        part.unlink(missing_ok=True)
        raise StudioError(f"{dest.name} 与作者发布的文件不符，已丢弃本次下载。")
    os.replace(part, dest)


def main():
    keys = sys.argv[1:] or ["coat", "han", "lab_03"]
    if keys == ["all"]:
        keys = list(MANIFEST["garments"])
    if not all(k in MANIFEST["garments"] for k in keys):
        raise StudioError("请选择 all 或以下 ID 中的一个或多个 " + " ".join(MANIFEST["garments"]))
    if not (SOURCE / "VITON" / "viton_upperbody.py").is_file():
        raise StudioError("请先用 bash setup.sh 安装 RTV 源码及依赖。")
    for key in keys:
        garment = CATALOG[key]
        url = (f"https://huggingface.co/{MANIFEST['source']}/resolve/{MANIFEST['revision']}/"
               f"{garment.folder}/latest_net_G.pth")
        download(url, garment.checkpoint, garment.sha256, garment.size)
    for filename in BODY_FILES:
        download(BEV + filename, Path.home() / ".romp" / filename)
    # Use the same cache and URL as upstream's DensePose DefaultPredictor.
    from detectron2.utils.file_io import PathManager
    PathManager.get_local_path(DENSEPOSE)


if __name__ == "__main__":
    try:
        main()
    except StudioError as exc:
        raise SystemExit(str(exc)) from exc
