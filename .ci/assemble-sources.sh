#!/usr/bin/env bash
set -euo pipefail
assemble() {
  local name="$1" dest="$2"
  local dir=".ci/src/$name"
  cat "$dir"/*.b64 | tr -d '\n\r ' | base64 -d > "$dest"
  echo "assembled $dest ($(wc -c < "$dest") bytes)"
}
assemble QuestHooks app/src/main/java/dev/hidequestbloat/QuestHooks.java
assemble SettingsActivity app/src/main/java/dev/hidequestbloat/SettingsActivity.java
