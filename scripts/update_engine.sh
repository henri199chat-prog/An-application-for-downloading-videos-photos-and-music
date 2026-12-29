#!/usr/bin/env bash
# Rebuilds the two bundled Python engines from their official PyPI wheels:
#   res/raw/ytdlp          yt-dlp      (video + audio)
#   assets/gallery-dl.zip  gallery-dl  (photos)
# The app also updates yt-dlp by itself on the phone; this only refreshes the starting version.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT

pip_get() { python3 -m pip install -q --no-deps --no-compile --target "$1" --python-version 3.12 --implementation py --abi none --platform any --only-binary=:all: "${@:2}"; }
pip_get "$tmp/v" yt-dlp yt-dlp-ejs &
pip_get "$tmp/g" gallery-dl requests urllib3 certifi idna charset-normalizer &
wait -n; wait -n

pack() { # dir, output, entry module
  python3 -I - "$@" <<'PY'
import pathlib, sys, zipfile
src, out, module = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    z.writestr("__main__.py", f"import sys\nfrom {module} import main\nsys.exit(main())\n")
    for f in sorted(src.rglob("*")):
        rel = f.relative_to(src)
        if f.is_file() and rel.parts[0] not in ("bin", "share") and "__pycache__" not in rel.parts:
            z.write(f, rel.as_posix())
PY
}
pack "$tmp/v" "$root/app/src/main/res/raw/ytdlp" yt_dlp
pack "$tmp/g" "$root/app/src/main/assets/gallery-dl.zip" gallery_dl
ls -l "$root/app/src/main/res/raw/ytdlp" "$root/app/src/main/assets/gallery-dl.zip"
