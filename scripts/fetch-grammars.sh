#!/usr/bin/env bash
# Puts the tree-sitter runtime and grammars used for syntax checking into the app's assets.
set -euo pipefail
dest="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets/checker"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
npm install --no-audit --no-fund --ignore-scripts web-tree-sitter@0.20.8 tree-sitter-wasms@0.1.12 >/dev/null
cp node_modules/web-tree-sitter/tree-sitter.js node_modules/web-tree-sitter/tree-sitter.wasm "$dest/"
for lang in python javascript typescript tsx java c cpp c_sharp go rust php css yaml toml bash swift; do
  cp "node_modules/tree-sitter-wasms/out/tree-sitter-$lang.wasm" "$dest/"
done
du -sh "$dest"
