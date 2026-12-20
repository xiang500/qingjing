# Sourced by the Linux and WSL entry points. Keep builds and models on Linux storage.
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
export QJ_RTV_HOME="${QJ_RTV_HOME:-$HOME/.local/share/qingjing-rtv}"
export CUDA_VISIBLE_DEVICES="${CUDA_VISIBLE_DEVICES:-0}"
export PYOPENGL_PLATFORM=egl
if [[ "${QJ_EGL:-}" == "mesa" ]]; then
  # CUDA still runs the networks. Only the intermediate mesh uses Mesa.
  export EGL_PLATFORM=surfaceless
  export LIBGL_ALWAYS_SOFTWARE=1
fi
export MAX_JOBS="${MAX_JOBS:-2}"
export OMP_NUM_THREADS="${OMP_NUM_THREADS:-2}"
export PYTHONNOUSERSITE=1
export PYTHONDONTWRITEBYTECODE=1
export MPLBACKEND=Agg
export PATH="$QJ_RTV_HOME/venv/bin:$PATH"
PY="$QJ_RTV_HOME/venv/bin/python"
