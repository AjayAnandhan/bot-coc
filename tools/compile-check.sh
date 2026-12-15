#!/usr/bin/env bash
# Compile-checks the Android sources without Gradle/aapt2 (for quick local or CI sanity checks).
# Downloads android.jar and the OpenCV Java sources once into $CACHE, stubs the generated R class.
# Usage: tools/compile-check.sh        (exit code 0 = compiles)
set -euo pipefail
CACHE="${CACHE:-/tmp/botcoc-check}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$CACHE"
if [ ! -f "$CACHE/android.jar" ]; then
  curl -sL -o "$CACHE/android.jar" "https://raw.githubusercontent.com/Reginer/aosp-android-jar/main/android-36/android.jar"
fi
if [ ! -f "$CACHE/opencv-classes.jar" ]; then
  curl -sL -o "$CACHE/opencv-sdk.zip" "https://github.com/opencv/opencv/releases/download/4.12.0/opencv-4.12.0-android-sdk.zip"
  unzip -q -o "$CACHE/opencv-sdk.zip" 'OpenCV-android-sdk/sdk/java/src/*' -d "$CACHE/cv"
  mkdir -p "$CACHE/cv-out"
  javac --release 17 -nowarn -encoding UTF-8 -cp "$CACHE/android.jar" -d "$CACHE/cv-out" \
    $(find "$CACHE/cv" -name '*.java' | grep -v "/org/opencv/android/")
  (cd "$CACHE/cv-out" && jar cf ../opencv-classes.jar .)
  rm -f "$CACHE/opencv-sdk.zip"
fi
STUB="$CACHE/stub"; rm -rf "$STUB" "$CACHE/out"; mkdir -p "$CACHE/out"
# Stub of the aapt2-generated R class: every resource name used as R.<type>.<name> in the sources.
python3 - "$ROOT/android/src" "$STUB" <<'PY'
import re, sys, os, glob, collections
src, stub = sys.argv[1:]
pkg = None; res = collections.defaultdict(set)
for f in glob.glob(src + "/**/*.java", recursive=True):
    t = open(f, encoding="utf-8").read()
    m = re.search(r"^package\s+([\w.]+);", t, re.M)
    if m: pkg = m.group(1)
    for ty, name in re.findall(r"\bR\.(\w+)\.(\w+)", t): res[ty].add(name)
os.makedirs(os.path.join(stub, *pkg.split(".")), exist_ok=True)
body = "".join("public static final class %s {%s}" % (ty, "".join(" public static final int %s = %d;" % (n, i + 1) for i, n in enumerate(sorted(ns)))) for ty, ns in sorted(res.items()))
open(os.path.join(stub, *pkg.split("."), "R.java"), "w").write("package %s; public final class R { %s }" % (pkg, body))
PY
javac --release 17 -nowarn -encoding UTF-8 -cp "$CACHE/android.jar:$CACHE/opencv-classes.jar" -d "$CACHE/out" \
  $(find "$ROOT/android/src" "$STUB" -name '*.java')
echo "OK: $(find "$CACHE/out" -name '*.class' | wc -l) classes compiled"
