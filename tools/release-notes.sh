#!/usr/bin/env bash
# Imprime a seção de uma versão do CHANGELOG.md para as notas da release. Uso: tools/release-notes.sh 0.5.0
# Junta as linhas quebradas a 120 colunas: o GitHub mostra cada quebra de linha das notas como <br>.
set -euo pipefail
cd "$(dirname "$0")/.."
notes=$(awk -v head="## [$1]" '
  /^## \[|^\[[^]]+\]: / { on = (index($0, head) == 1); next }
  !on { next }
  /^$|^#|^- / { if (buf != "") print buf; buf = $0; if ($0 == "") print ""; next }
  { sub(/^ +/, ""); buf = (buf == "" ? $0 : buf " " $0) }
  END { if (buf != "") print buf }
' CHANGELOG.md)
[ -n "$notes" ] || { echo "CHANGELOG.md não tem a seção [$1]" >&2; exit 1; }
printf '%s\n' "$notes"
