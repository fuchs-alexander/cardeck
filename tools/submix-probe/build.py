#!/usr/bin/env python3
"""Host-only compilation and tests. Never calls adb or changes a device."""
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[2]
SOURCE = Path(__file__).resolve().parent
OUT = ROOT / "build/submix-probe"
JAVA = Path(os.environ.get("JAVA_HOME", "/opt/homebrew/opt/openjdk@17"))
SDK = Path(os.environ.get("ANDROID_HOME", "/Users/afuchs/Library/Android/sdk"))
ANDROID_JAR = SDK / "platforms/android-34/android.jar"
CLASSES = OUT / "classes"
CLASSES.mkdir(parents=True, exist_ok=True)


def run(*command):
    subprocess.run([str(arg) for arg in command], check=True)


run(JAVA / "bin/javac", "--release", "8", "-cp", ANDROID_JAR, "-d", CLASSES,
    *sorted(SOURCE.glob("*.java")))
for test in ("ProbeConfigTest", "PcmStatsTest"):
    run(JAVA / "bin/java", "-cp", CLASSES,
        "io.github.shaonialife.cardeck.diagnostics." + test)

device_classes = [
    path for path in sorted(CLASSES.rglob("*.class"))
    if not path.name.endswith("Test.class")
]
output = OUT / "submix-probe.jar"
run(JAVA / "bin/java", "-cp", SDK / "build-tools/35.0.0/lib/d8.jar",
    "com.android.tools.r8.D8", "--min-api", "31", "--lib", ANDROID_JAR,
    "--output", output, *device_classes)
print("Standalone DEX:", output)
