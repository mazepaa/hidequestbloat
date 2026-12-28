#!/usr/bin/env bash
set -euo pipefail
if [ -f .ci/apply-1.5.20.sh ]; then
  bash .ci/apply-1.5.20.sh || true
fi
cat .ci/b64_21/*.txt | tr -d '\n\r ' | base64 -d | patch -p1
echo "Applied 1.5.21 Expanded library_shift fix"
