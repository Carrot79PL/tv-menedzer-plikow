#!/bin/bash
# Skleja podgląd dokumentów (viewer-src/doc.js + biblioteki z npm) do app/src/main/assets/doc
set -e; cd "$(dirname "$0")"; W="${1:?podaj folder z node_modules}"; O="$PWD/../app/src/main/assets/doc"
cp doc.js "$W/entry.js"; (cd "$W" && node_modules/.bin/esbuild entry.js --bundle --minify --format=iife --platform=browser --target=chrome110 --legal-comments=eof --log-level=warning --outfile="$O/doc.js")
cp index.html doc.css "$O/"; ls -l "$O/doc.js"
