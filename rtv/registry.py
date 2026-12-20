"""A garment is selected by its registered ID, never a path from the browser."""
from __future__ import annotations

import base64
import json
import os
import re
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

HERE = Path(__file__).resolve().parent
RUNTIME = Path(os.environ.get("QJ_RTV_HOME", Path.home() / ".local/share/qingjing-rtv")).expanduser().resolve()
SOURCE = RUNTIME / "RTV"
WEIGHTS = SOURCE / "rtv_ckpts"
MANIFEST = json.loads((HERE / "garments.json").read_text(encoding="utf-8"))
MAX_BYTES = 250 * 1024 * 1024
MAX_SECONDS = 60


class StudioError(Exception):
    """A message suitable for displaying locally without a traceback or private paths."""


@dataclass(frozen=True)
class Garment:
    key: str
    folder: str
    name: str
    kind: str
    size: int | None = None
    sha256: str | None = None

    @property
    def checkpoint(self) -> Path:
        return WEIGHTS / self.folder / "latest_net_G.pth"

    def available(self) -> bool:
        if not self.checkpoint.is_file():
            return False
        size = self.checkpoint.stat().st_size
        return size == self.size if self.size is not None else size > 1_000_000

    def public(self) -> dict:
        return {"id": self.key, "name": self.name, "kind": self.kind, "ready": self.available(),
                "thumb": thumbnail(self.key), "custom": self.key not in MANIFEST["garments"]}


@lru_cache(maxsize=48)
def thumbnail(key: str) -> str | None:
    path = SOURCE / "assets" / "garment_images" / (key + "_white_bg.jpg")
    if not path.is_file():
        return None
    import io
    from PIL import Image
    with Image.open(path) as image:
        image.thumbnail((240, 280))
        out = io.BytesIO()
        image.convert("RGB").save(out, format="JPEG", quality=87)
    return "data:image/jpeg;base64," + base64.b64encode(out.getvalue()).decode("ascii")


def read_garments() -> dict[str, Garment]:
    catalog = {k: Garment(key=k, **spec) for k, spec in MANIFEST["garments"].items()}
    extra = HERE / "garments.local.json"
    if extra.is_file():
        for key, name in json.loads(extra.read_text(encoding="utf-8-sig")).items():
            if key in catalog or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}", key):
                raise ValueError("Invalid or duplicate local garment ID")
            if not isinstance(name, str) or not 1 <= len(name.strip()) <= 50:
                raise ValueError("Each local garment needs a name")
            catalog[key] = Garment(key, key, name.strip(), "upper")
    return catalog


CATALOG = read_garments()


def selected(key: object) -> Garment:
    if not isinstance(key, str) or key not in CATALOG:
        raise StudioError("找不到这件已训练的衣物，请刷新款式列表。")
    item = CATALOG[key]
    if not item.available():
        raise StudioError("这件衣物还没有完整权重，请先在推理电脑上准备模型。")
    return item
