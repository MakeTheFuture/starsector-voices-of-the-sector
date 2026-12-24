#!/usr/bin/env bash
set -euo pipefail

VERSION="${1:-0.4.1}"
GAME_VERSION="0.98.5a-RC10"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
# JDK 17 and the Starsector install can be pointed at with JDK_HOME (or JDK_BIN) and STARSECTOR_DIR.
# Otherwise a JDK 17 folder named tools/jdk17 in this repo or a sibling repo is used, then javac on PATH.
if [ -n "${JDK_BIN:-}" ]; then
  :
elif [ -n "${JDK_HOME:-}" ]; then
  JDK_BIN="$JDK_HOME/bin"
elif [ -x "$ROOT_DIR/tools/jdk17/bin/javac" ]; then
  JDK_BIN="$ROOT_DIR/tools/jdk17/bin"
elif ls -d "$ROOT_DIR"/../../*/tools/jdk17/bin/javac >/dev/null 2>&1 || ls -d "$ROOT_DIR"/../*/tools/jdk17/bin/javac >/dev/null 2>&1; then
  JDK_BIN="$(dirname "$(ls -d "$ROOT_DIR"/../*/tools/jdk17/bin/javac | head -1)")"
elif command -v javac >/dev/null 2>&1; then
  JDK_BIN="$(dirname "$(command -v javac)")"
else
  echo "ERROR: JDK 17 not found. Set JDK_HOME to your JDK 17 folder." >&2
  exit 1
fi
STARSECTOR_DIR="${STARSECTOR_DIR:-$ROOT_DIR/../starsector-linux/starsector}"
if [ ! -f "$STARSECTOR_DIR/starfarer.api.jar" ]; then
  echo "ERROR: Starsector install not found at $STARSECTOR_DIR. Set STARSECTOR_DIR to your Starsector folder." >&2
  exit 1
fi

JAVAC="$JDK_BIN/javac"
JAVA="$JDK_BIN/java"
JAR="$JDK_BIN/jar"

CP="$STARSECTOR_DIR/starfarer.api.jar:$STARSECTOR_DIR/lwjgl.jar:$STARSECTOR_DIR/lwjgl_util.jar:$STARSECTOR_DIR/log4j-1.2.9.jar:$STARSECTOR_DIR/json.jar:$STARSECTOR_DIR/mods/LunaLib/jars/LunaLib.jar"

WORK_DIR="$ROOT_DIR/build_stage"
CLASSES_MAIN="$WORK_DIR/classes_main"
CLASSES_TEST="$WORK_DIR/classes_test"
STAGE_MOD="$WORK_DIR/VoicesOfTheSector"

rm -rf "$WORK_DIR"
mkdir -p "$CLASSES_MAIN" "$CLASSES_TEST" "$STAGE_MOD/jars" "$ROOT_DIR/dist"

echo "[1/5] Checking ScriptClassLoader safety (no java.lang.reflect / java.io.File* / ByteArrayOutputStream / java.nio.file in src/)..."
FORBIDDEN_SRC='^[^*/]*(java\.lang\.reflect|java\.io\.File|java\.io\.ByteArrayOutputStream|java\.nio\.file)'
if grep -rnE "$FORBIDDEN_SRC" "$ROOT_DIR/src"; then
  echo "ERROR: Forbidden ScriptClassLoader class referenced in src/!" >&2
  exit 1
fi
echo "      source check: 0 forbidden references"

echo "[2/5] Compiling Java 17 mod sources against Starsector $GAME_VERSION jars..."
find "$ROOT_DIR/src" -name "*.java" > "$WORK_DIR/main_sources.txt"
"$JAVAC" --release 17 -cp "$CP" -d "$CLASSES_MAIN" @"$WORK_DIR/main_sources.txt"

echo "      Checking compiled classes with javap for forbidden class references..."
JAVAP="$JDK_BIN/javap"
FORBIDDEN_BYTECODE='java/lang/reflect/|java/io/File[A-Za-z]*[;. ]|java/io/ByteArrayOutputStream|java/nio/file/'
BAD=0
while IFS= read -r cls; do
  if "$JAVAP" -v -p "$cls" | grep -E "$FORBIDDEN_BYTECODE" >/dev/null; then
    echo "ERROR: forbidden class referenced in compiled $cls" >&2
    "$JAVAP" -v -p "$cls" | grep -E "$FORBIDDEN_BYTECODE" | head -5 >&2
    BAD=1
  fi
done < <(find "$CLASSES_MAIN" -name "*.class")
if [ "$BAD" -ne 0 ]; then
  exit 1
fi
echo "      bytecode check: 0 forbidden references"

echo "[3/5] Compiling and running Java unit test suite..."
find "$ROOT_DIR/test" -name "*.java" > "$WORK_DIR/test_sources.txt"
"$JAVAC" --release 17 -cp "$CP:$CLASSES_MAIN" -d "$CLASSES_TEST" @"$WORK_DIR/test_sources.txt"
(cd "$ROOT_DIR" && "$JAVA" -cp "$CP:$CLASSES_MAIN:$CLASSES_TEST" com.makethefuture.voicesofthesector.VoiceoverTestSuite)

echo "[4/5] Packaging jars/VoicesOfTheSector.jar..."
"$JAR" cf "$STAGE_MOD/jars/VoicesOfTheSector.jar" -C "$CLASSES_MAIN" .

echo "[5/5] Assembling release zip (bundling src/, LICENSE, README, LunaSettings, graphics/, and the Voice Engine)..."
cp "$ROOT_DIR/mod_info.json" "$STAGE_MOD/"
cp "$ROOT_DIR/LICENSE" "$STAGE_MOD/"
cp "$ROOT_DIR/THIRD_PARTY_NOTICES.md" "$STAGE_MOD/"
cp "$ROOT_DIR/README.md" "$STAGE_MOD/"
mkdir -p "$STAGE_MOD/docs"
cp "$ROOT_DIR/docs/TECHNICAL.md" "$STAGE_MOD/docs/"
cp -R "$ROOT_DIR/data" "$STAGE_MOD/"
cp -R "$ROOT_DIR/graphics" "$STAGE_MOD/"
cp -R "$ROOT_DIR/src" "$STAGE_MOD/"

mkdir -p "$STAGE_MOD/sidecar"
cp "$ROOT_DIR/sidecar/pyproject.toml" "$ROOT_DIR/sidecar/constraints.txt" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/server.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/console_quiet.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/job_queue.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/pronunciations.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/voice_catalog.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/cache.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/ignore_store.py" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/radio_fx.py" "$STAGE_MOD/sidecar/"
cp -R "$ROOT_DIR/sidecar/bundled_voice_refs" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/start_voice_engine.bat" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/reset_voice_engine.bat" "$STAGE_MOD/sidecar/"
cp "$ROOT_DIR/sidecar/start_voice_engine.ps1" "$STAGE_MOD/sidecar/"
cp -R "$ROOT_DIR/sidecar/backends" "$STAGE_MOD/sidecar/"
cp -R "$ROOT_DIR/sidecar/config" "$STAGE_MOD/sidecar/"
rm -f "$STAGE_MOD/sidecar/config/ignored_lines.json"
find "$STAGE_MOD/sidecar" -name "__pycache__" -type d -exec rm -rf {} +

ZIP_PATH="$ROOT_DIR/dist/VoicesOfTheSector-${VERSION}-${GAME_VERSION}.zip"
rm -f "$ZIP_PATH"
python3 - "$WORK_DIR" "$ZIP_PATH" <<'PY'
import os, sys, zipfile
work_dir, zip_path = sys.argv[1], sys.argv[2]
root = os.path.join(work_dir, "VoicesOfTheSector")
with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zf:
    for dirpath, _, filenames in os.walk(root):
        for fn in sorted(filenames):
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, work_dir)
            zf.write(full, rel)
PY

rm -rf "$WORK_DIR"
echo "Built: $ZIP_PATH"
ls -lh "$ZIP_PATH"
