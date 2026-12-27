#!/usr/bin/env bash
# Скачивает vosk-model-small-ru-0.22 (~50 МБ) и распаковывает ПЛОСКО:
# models/vosk-model-small-ru-0.22/{conf,graph,hmm_model}/... (без вложенных папок).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/models/vosk-model-small-ru-0.22"
STAGING="$ROOT/models/_staging"
ZIP="$ROOT/models/vosk-model-small-ru-0.22.zip"
URL="https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"

if [[ -d "$DEST/conf" && -d "$DEST/graph" ]]; then
  echo "Модель уже на месте: $DEST"; exit 0
fi
mkdir -p "$ROOT/models"
[[ -f "$ZIP" ]] || { echo "Скачивание $URL ..."; curl -L -o "$ZIP" "$URL"; }
rm -rf "$STAGING"; mkdir -p "$STAGING"
python3 -c "import zipfile,sys; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])" "$ZIP" "$STAGING"
SOURCE="$STAGING/vosk-model-small-ru-0.22"; [[ -d "$SOURCE" ]] || SOURCE="$STAGING"
rm -rf "$DEST"; mkdir -p "$DEST"; cp -r "$SOURCE/." "$DEST/"
rm -rf "$STAGING"
[[ -d "$DEST/conf" && -d "$DEST/graph" ]] || { echo "Нет conf/ или graph/ в $DEST" >&2; exit 1; }
echo "Готово: $DEST"
