#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
zip -q -X -FS innopolis-latex.zip thesis.tex annotation.tex ref.bib chapters/*.tex figs/*.png build.sh
docker run --rm --network none -v "$PWD:/work" -w /work texlive/texlive:latest \
  bash -ec '
    compile() { pdflatex -halt-on-error -interaction=nonstopmode "$1.tex"; }
    compile annotation
    compile annotation
    compile thesis
    biber thesis
    compile thesis
    compile thesis
  '
