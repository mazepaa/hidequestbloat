#!/usr/bin/env bash
set -euo pipefail
cat .ci/b64/*.txt | tr -d '\n\r ' | base64 -d | patch -p1
echo "Applied 1.5.20 dock stability patch from b64 parts"
