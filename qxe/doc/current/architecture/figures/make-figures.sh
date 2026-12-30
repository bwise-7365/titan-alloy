#!/usr/bin/env bash
# Regenerate figure PDFs and SVGs from their standalone TikZ sources.
#
# For every Name.tex in this directory (except houseframe.tex and any file
# without \documentclass), build
#     Name.pdf   with pdflatex
#     Name.svg   with latex + dvisvgm (glyphs converted to paths)
# but only when the output is missing or older than Name.tex or the two shared style files.
#
# Usage:  ./make-figures.sh [-f] [-n] [Name ...]
#   -f     force: rebuild everything regardless of timestamps
#   -n     dry run: list what would be rebuilt, change nothing
#   Name   restrict to the given figure(s), e.g. Clearing (no extension)
# 
#  ./make-figures.sh            # rebuild whatever is stale
#  ./make-figures.sh -n         # dry run: list what would be rebuilt
#  ./make-figures.sh -f         # force a rebuild of everything
#  ./make-figures.sh Clearing   # just one figure (no extension)
#
# Needs MiKTeX/TeX Live (pdflatex, latex, dvisvgm) on PATH.  Works in Git Bash.
# Builds happen in a temporary directory, so no .aux/.log/.dvi clutter is left.

set -u
cd "$(dirname "${BASH_SOURCE[0]}")" || exit 1

force=0
dry=0
while getopts "fn" opt; do
  case $opt in
    f) force=1 ;;
    n) dry=1 ;;
    *) echo "usage: $0 [-f] [-n] [Name ...]" >&2; exit 2 ;;
  esac
done
shift $((OPTIND - 1))

for tool in pdflatex latex dvisvgm; do
  command -v "$tool" >/dev/null 2>&1 || { echo "error: $tool not found on PATH" >&2; exit 2; }
done

# Figure list: arguments, or every standalone .tex here.
if [ $# -gt 0 ]; then
  names=("$@")
else
  names=()
  for f in *.tex; do
    [ "$f" = houseframe.tex ] && continue
    grep -q '\\documentclass' "$f" || continue
    names+=("${f%.tex}")
  done
fi

tmp=$(mktemp -d) || exit 1
trap 'rm -rf "$tmp"' EXIT
# MiKTeX on Windows wants a native-style path for -output-directory.
tmpw=$(cygpath -m "$tmp" 2>/dev/null || echo "$tmp")

# stale OUT SRC...: true if OUT is missing or older than any SRC.
stale() {
  local out=$1; shift
  [ "$force" = 1 ] && return 0
  [ -f "$out" ] || return 0
  local s
  for s in "$@"; do [ "$s" -nt "$out" ] && return 0; done
  return 1
}

skipped=0 failed=0
todo=() need_pdf_of=() need_svg_of=()

# Pass 1: decide what needs rebuilding, so progress can be reported as N/M.
for n in "${names[@]}"; do
  src="$n.tex"
  if [ ! -f "$src" ]; then echo "missing: $src" >&2; failed=$((failed + 1)); continue; fi
  p=0; s=0
  stale "$n.pdf" "$src" ../../../../../../CPVI/shared-tex/houseframe.tex ../../../../../../CPVI/shared-tex/diagram-styles.tex && p=1
  stale "$n.svg" "$src" ../../../../../../CPVI/shared-tex/houseframe.tex ../../../../../../CPVI/shared-tex/diagram-styles.tex && s=1
  if [ $p = 0 ] && [ $s = 0 ]; then skipped=$((skipped + 1)); continue; fi
  todo+=("$n"); need_pdf_of+=("$p"); need_svg_of+=("$s")
done
total=${#todo[@]}

# Pass 2: build.  N counts figures processed so far (successes and failures).
built=0 i=0
for idx in "${!todo[@]}"; do
  n=${todo[$idx]}; need_pdf=${need_pdf_of[$idx]}; need_svg=${need_svg_of[$idx]}
  src="$n.tex"
  i=$((i + 1))

  if [ $dry = 1 ]; then
    echo "would rebuild $i/$total: $n$([ $need_pdf = 1 ] && echo ' [pdf]')$([ $need_svg = 1 ] && echo ' [svg]')"
    continue
  fi

  ok=1
  if [ $need_pdf = 1 ]; then
    if pdflatex -interaction=nonstopmode -halt-on-error -output-directory="$tmpw" "$src" >"$tmp/$n.pdf.out" 2>&1 \
       && [ -f "$tmp/$n.pdf" ]; then
      cp "$tmp/$n.pdf" "$n.pdf"
    else
      echo "FAILED pdf $i/$total: $n (see below)" >&2; tail -n 15 "$tmp/$n.pdf.out" >&2; ok=0
    fi
  fi
  if [ $need_svg = 1 ] && [ $ok = 1 ]; then
    if latex -interaction=nonstopmode -halt-on-error -output-directory="$tmpw" "$src" >"$tmp/$n.dvi.out" 2>&1 \
       && (cd "$tmp" && dvisvgm --no-fonts --output="$n.svg" "$n.dvi") >"$tmp/$n.svg.out" 2>&1 \
       && [ -f "$tmp/$n.svg" ]; then
      cp "$tmp/$n.svg" "$n.svg"
    else
      echo "FAILED svg $i/$total: $n (see below)" >&2
      tail -n 15 "$tmp/$n.dvi.out" "$tmp/$n.svg.out" 2>/dev/null >&2; ok=0
    fi
  fi
  if [ $ok = 1 ]; then echo "built $i/$total: $n"; built=$((built + 1)); else failed=$((failed + 1)); fi
done

echo "done: $built built, $skipped up to date, $failed failed"
[ $failed = 0 ]
