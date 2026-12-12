#!/usr/bin/env bash
# Builds every standalone TikZ figure of this folder:
#     Name.pdf   with pdflatex               (for \includegraphics)
#     Name.svg   with latex + dvisvgm        (glyphs converted to paths)
#     Name.png   with pdftoppm, 300 dpi
# Usage: bash build-figures.sh [Name ...]    (no names = all figures)
# Needs pdflatex, latex, dvisvgm and pdftoppm on PATH. Works in Git Bash.
# Builds happen in a temporary directory, so no .aux, .log or .dvi file is left here.

set -u
cd "$(dirname "${BASH_SOURCE[0]}")" || exit 1

if [ $# -eq 0 ]; then
  set -- $(ls *.tex | sed 's/\.tex$//')
fi

tmp=$(mktemp -d) || exit 1
trap 'rm -rf "$tmp"' EXIT
# MiKTeX on Windows wants a native-style path for -output-directory.
tmpw=$(cygpath -m "$tmp" 2>/dev/null || echo "$tmp")

for f in "$@"; do
  if ! pdflatex -interaction=nonstopmode -halt-on-error -output-directory="$tmpw" "$f.tex" \
        > "$tmp/$f.pdf.buildlog" 2>&1; then
    echo "FAILED: $f (pdflatex)"; tail -n 20 "$tmp/$f.pdf.buildlog"; continue
  fi
  cp "$tmp/$f.pdf" "$f.pdf"
  if latex -interaction=nonstopmode -halt-on-error -output-directory="$tmpw" "$f.tex" \
        > "$tmp/$f.dvi.buildlog" 2>&1 \
     && dvisvgm --no-fonts --bbox=papersize -o "$tmpw/$f.svg" "$tmpw/$f.dvi" \
        > "$tmp/$f.svg.buildlog" 2>&1; then
    cp "$tmp/$f.svg" "$f.svg"
  else
    echo "FAILED: $f (svg)"
  fi
  pdftoppm -png -r 300 -singlefile "$f.pdf" "$f"
  echo "built $f"
done
