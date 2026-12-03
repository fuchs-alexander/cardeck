#!/usr/bin/env python3
"""Compile the production task-parser patterns with macOS ICU, not Python/Java regex."""
import ctypes
import pathlib
import re
import sys

source = pathlib.Path(__file__).resolve().parents[1] / (
    "app/src/main/java/io/github/shaonialife/cardeck/input/ClaudeAssistantTaskRelay.kt"
)
icu = ctypes.CDLL("/usr/lib/libicucore.A.dylib")
icu.uregex_open.argtypes = [
    ctypes.POINTER(ctypes.c_uint16), ctypes.c_int32, ctypes.c_uint32,
    ctypes.c_void_p, ctypes.POINTER(ctypes.c_int32),
]
icu.uregex_open.restype = ctypes.c_void_p
icu.uregex_close.argtypes = [ctypes.c_void_p]
failures = 0
patterns = re.findall(r'Regex\(\s*"""(.*?)"""', source.read_text(), re.S)
assert patterns, "No production patterns found"
for index, pattern in enumerate(patterns, 1):
    pattern = pattern.replace("${uid / 100000}", "0").replace("$id", "348")
    assert "$" not in pattern.rstrip("$"), "Unhandled Kotlin interpolation"
    encoded = pattern.encode("utf-16-le")
    units = (ctypes.c_uint16 * (len(encoded) // 2)).from_buffer_copy(encoded)
    status = ctypes.c_int32(0)
    compiled = icu.uregex_open(units, len(units), 0, None, ctypes.byref(status))
    if status.value > 0 or not compiled:
        failures += 1
        print(f"FAIL pattern {index}: ICU status={status.value}")
    if compiled:
        icu.uregex_close(compiled)
print(f"ICU patterns: {len(patterns)}, failed: {failures}")
sys.exit(bool(failures))
