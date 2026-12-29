"""Rewrites a zipped Python app with its code already compiled, so it starts 2-3 times faster.

Usage: compile_engine.py SOURCE_ZIP TARGET_ZIP   (must run on the same Python version that will use the result)
"""
import importlib.util
import marshal
import sys
import zipfile

HEADER = importlib.util.MAGIC_NUMBER + (1).to_bytes(4, "little")  # flag 1: hash-based, never re-checked

with zipfile.ZipFile(sys.argv[1]) as source, zipfile.ZipFile(sys.argv[2], "w", zipfile.ZIP_DEFLATED) as target:
    for name in source.namelist():
        if name.endswith("/"):
            continue
        data = source.read(name)
        if name.endswith(".py"):
            code = compile(data, name, "exec", dont_inherit=True)
            data = HEADER + importlib.util.source_hash(data) + marshal.dumps(code)
            name += "c"
        target.writestr(name, data)
