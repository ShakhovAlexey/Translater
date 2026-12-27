#!/usr/bin/env bash
# Собирает веб-версию (GitHub Pages, ветка gh-pages): страницы из carcheck/web + данные из релиза market-data.
# Ветка всегда из одного коммита, чтобы репозиторий не рос от ежедневных данных.
set -euo pipefail
cd "$(dirname "$0")"; OUT=$(mktemp -d); mkdir -p "$OUT/car/data"
cp *.html *.css *.js *.png manifest.webmanifest "$OUT/car/"
gh release download market-data -R "$REPO" -D "$OUT/car/data" -p market.json -p 'price*.json.gz' -p 'kmh-*.csv.gz'
gunzip "$OUT"/car/data/price*.json.gz
python3 -c "import json,sys;[json.load(open(f)) for f in sys.argv[1:]]" "$OUT"/car/data/*.json   # битое не публикуем
touch "$OUT/.nojekyll"
echo '<!doctype html><meta charset="utf-8"><meta http-equiv="refresh" content="0;url=car/"><title>Printix Lab</title><a href="car/">Машина по номеру</a>' > "$OUT/index.html"
cd "$OUT"; git init -q -b gh-pages; git add -A
git -c user.name="Claude" -c user.email="noreply@anthropic.com" commit -qm "Веб-версия «Машина по номеру» $(date -u +%F)"
git push -qf "https://x-access-token:${GH_TOKEN}@github.com/${REPO}.git" gh-pages
