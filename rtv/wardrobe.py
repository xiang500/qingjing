"""Optional local import and training of an upper-body RTV model, outside the browser."""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from registry import CATALOG, HERE, SOURCE, WEIGHTS, StudioError


def path(value: str) -> Path:
    return Path(value).expanduser().resolve()


def train(args) -> Path:
    if not args.video.is_file() or not args.masks.is_dir() or not any(args.masks.glob("*.png")):
        raise StudioError("训练需要原始穿衣视频和对应的逐帧 PNG 掩码目录。")
    dataset = SOURCE / "PerGarmentDatasets" / args.key
    checkpoints = SOURCE / "checkpoints" / args.key
    if dataset.exists() or checkpoints.exists():
        raise StudioError("已存在同名数据或训练结果。请使用新 ID，或用 import 登记已有权重。")
    subprocess.run([sys.executable, "DatasetGeneration/upperbody_dataset_generation.py",
                    "--video_path", str(args.video), "--mask_dir", str(args.masks), "--dataset_name", args.key],
                   cwd=SOURCE, check=True)
    subprocess.run([sys.executable, "Training/upperbody_training.py", "--model", "pix2pixHD_RGBA",
                    "--input_nc", "6", "--output_nc", "4", "--batchSize", str(args.batch_size),
                    "--img_size", "512", "--dataset_path", str(dataset), "--name", args.key,
                    "--niter", "80", "--niter_decay", "80", "--no_html"], cwd=SOURCE, check=True)
    return checkpoints / "latest_net_G.pth"


def register(args, weights: Path):
    if not weights.is_file() or weights.stat().st_size < 1_000_000:
        raise StudioError("没有找到完整的上衣生成器权重。")
    directory = WEIGHTS / args.key
    target = directory / "latest_net_G.pth"
    photo = SOURCE / "assets" / "garment_images" / (args.key + "_white_bg.jpg")
    if target.exists() or (args.photo and photo.exists()):
        raise StudioError("同名文件已经存在，请使用不同的 ID。")
    directory.mkdir(parents=True, exist_ok=True)
    # Do not deserialize weights during registration. Only accept models from the team.
    with tempfile.TemporaryDirectory(dir=directory) as stage:
        copy = Path(stage) / "model.pth"
        shutil.copyfile(weights, copy)
        os.replace(copy, target)
    config = HERE / "garments.local.json"
    try:
        if args.photo:
            shutil.copyfile(args.photo, photo)
        values = json.loads(config.read_text(encoding="utf-8-sig")) if config.exists() else {}
        values[args.key] = args.name.strip()
        with tempfile.TemporaryDirectory(dir=HERE) as stage:
            tmp = Path(stage) / "items.json"
            tmp.write_text(json.dumps(values, ensure_ascii=False, indent=2), encoding="utf-8")
            os.replace(tmp, config)
    except Exception:
        target.unlink(missing_ok=True)
        if args.photo:
            photo.unlink(missing_ok=True)
        raise
    print("已登记", args.key, "。重新启动 RTV，进入对应衣橱单品即可关联。")


def main():
    parser = argparse.ArgumentParser(description="轻境 RTV 自有上衣")
    sub = parser.add_subparsers(dest="action", required=True)
    for action in ("train", "import"):
        child = sub.add_parser(action)
        child.add_argument("--key", required=True, help="唯一名称，例如 team_jacket")
        child.add_argument("--name", required=True)
        child.add_argument("--photo", type=path, help="可选的正面 JPG 缩略图")
        if action == "import":
            child.add_argument("--weights", type=path, required=True)
        else:
            child.add_argument("--video", type=path, required=True)
            child.add_argument("--masks", type=path, required=True)
            child.add_argument("--batch-size", type=int, choices=(1, 2, 4), default=1)
    args = parser.parse_args()
    if not (SOURCE / "VITON").is_dir():
        raise StudioError("请先执行 bash setup.sh。")
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}", args.key) or args.key in CATALOG:
        raise StudioError("请使用新的英文或数字 ID，可以包含下划线和短横线。")
    if not 1 <= len(args.name.strip()) <= 50:
        raise StudioError("衣服名称需要 1 至 50 个字符。")
    if (SOURCE / "assets" / "garment_images" / (args.key + "_white_bg.jpg")).exists():
        raise StudioError("该 ID 已用作上游样衣标识，请为队伍自有款换一个 ID。")
    if args.photo:
        from PIL import Image
        with Image.open(args.photo, formats=["JPEG"]) as image:
            if max(image.size) > 4096:
                raise StudioError("缩略图最长边请控制在 4096 像素以内。")
    register(args, train(args) if args.action == "train" else args.weights)


if __name__ == "__main__":
    try:
        main()
    except StudioError as exc:
        raise SystemExit(str(exc)) from exc
