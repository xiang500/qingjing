#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "$0")/env.sh"
cd "$ROOT"
for program in git ffmpeg ffprobe g++ python3; do
  command -v "$program" >/dev/null || { echo "缺少 $program，请先安装 README 中的系统依赖。" >&2; exit 1; }
done
mkdir -p "$QJ_RTV_HOME"
if [[ ! -x "$PY" ]]; then
  "${QJ_PYTHON:-python3}" -m venv "$QJ_RTV_HOME/venv"
fi
rtv="$QJ_RTV_HOME/RTV"
revision=dd165d5f55508ec98a9d6c5d105b8415f95802ec
if [[ ! -d "$rtv/.git" ]]; then
  git clone --filter=blob:none --no-checkout https://github.com/ZaiqiangWu/RTV.git "$rtv"
fi
# Skip the upstream demo videos, unrelated training data and Qt interface.
git -C "$rtv" sparse-checkout set --cone VITON composition OffscreenRenderer SMPL OpticalFlow model options util assets/smpl assets/garment_images assets/color_pattern Training Datasets DatasetGeneration Inference
git -C "$rtv" checkout --detach "$revision"
"$PY" -m pip install --upgrade 'pip>=24,<26' 'setuptools==80.9.0' 'wheel==0.45.1'
"$PY" -m pip install 'torch==2.4.0' 'torchvision==0.19.0' --index-url https://download.pytorch.org/whl/cu121
"$PY" -m pip install -r "$ROOT/requirements.txt"
"$PY" -m pip install --no-build-isolation 'detectron2 @ git+https://github.com/facebookresearch/detectron2.git@8b61e102e7708427e039ecd9691bf159f4d34e5d'
"$PY" -m pip install --no-build-isolation 'simple_romp @ git+https://github.com/ZaiqiangWu/ROMP.git@22e6ae914cd11453e7df010765d954194fd26279#subdirectory=simple_romp'
"$PY" "$ROOT/prepare.py" "$@"
echo "模型准备完毕。运行 bash start.sh 启动轻境 RTV。"
