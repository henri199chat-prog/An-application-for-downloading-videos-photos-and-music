"""Runs one engine command, with the slow start done ahead of time.

Usage: engine.py video|photo TOOL_ZIP [ARGUMENT...]

Loads the tool, then waits for one line on standard input: a JSON list of further arguments. The app keeps such a
process waiting, so that a pasted link is read at once instead of after Python has started and loaded everything.
"""
import contextlib
import io
import json
import os
import platform
import select
import sys

kind, tool = sys.argv[1:3]
common = sys.argv[3:]
sys.path.insert(0, tool)
# The original starts another program to find this out, which is slow on a phone.
platform.architecture = lambda *_, **__: ("64bit" if sys.maxsize > 2**32 else "32bit", "ELF")


def wanted():
    """True once the app has sent the link; from then on every preparation only delays it."""
    return bool(select.select([0], [], [], 0)[0])


def rehearse():
    """Processes a made-up video, so that everything a real one needs is loaded and looked up."""
    info = {"id": "x", "title": "x", "extractor": "x", "extractor_key": "Generic", "webpage_url": "http://127.0.0.1/",
            "formats": [{"format_id": "x", "url": "http://127.0.0.1/x.mp4", "ext": "mp4"}]}
    path = os.path.join(os.environ.get("TMPDIR", "."), "rehearsal-%d.json" % os.getpid())
    with open(path, "w") as file:
        json.dump(info, file)
    try:
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            yt_dlp.main(common + ["-J", "--load-info-json", path])
    except SystemExit:
        pass
    finally:
        os.remove(path)


def prepare():
    if kind == "photo":
        for _ in gallery_dl.extractor.extractors():
            if wanted():
                return
        return
    import importlib
    from yt_dlp.extractor import gen_extractor_classes
    for site in gen_extractor_classes():
        if wanted():
            return
        site.suitable("https://example.com/")
    for name in ("generic", "youtube", "instagram", "tiktok", "twitter", "facebook", "reddit"):
        if wanted():
            return
        importlib.import_module("yt_dlp.extractor." + name)
    if not wanted():
        rehearse()


def read_line():
    # Below sys.stdin, because the photo engine wants to set that up itself and may only do so while it is unused.
    data = b""
    while not data.endswith(b"\n"):
        part = os.read(0, 65536)
        if not part:
            break
        data += part
    return data


if kind == "video":
    import yt_dlp
else:
    import gallery_dl
    import gallery_dl.extractor
    import gallery_dl.job

try:
    prepare()
except Exception:
    pass  # The real command shows what is wrong, if anything is.
line = read_line()
if not line.strip():
    sys.exit(0)
arguments = common + json.loads(line)
if kind == "video":
    yt_dlp.main(arguments)
else:
    sys.argv = ["gallery-dl"] + arguments
    sys.exit(gallery_dl.main())
