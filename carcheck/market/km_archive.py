"""
Архив пробега: Минтранс публикует только пробег на ПОСЛЕДНЕМ техосмотре и каждый месяц перезаписывает его.
Каждый месяц добавляем свежий снимок (km_snapshot.csv.gz из build_market.py) к накопленной истории,
чтобы у каждой машины со временем был пробег на всех тестах.

Хранение: 256 файлов km-000.csv.gz … km-255.csv.gz (номер % 256), строки «номер,ГГГГММДД,км».
Прошлые файлы лежат в prev/ (скачаны из релиза market-data), новые пишутся в out/.
Приложение качает только один маленький файл — тот, где лежит нужный номер.
"""
import collections, gzip, json, os, sys, datetime

N = 256
hist = collections.defaultdict(dict)          # номер -> {дата: км}
old = 0
for i in range(N):
    f = f"prev/km-{i:03d}.csv.gz"
    if not os.path.exists(f): continue
    with gzip.open(f, "rt", encoding="ascii") as fh:
        for line in fh:
            p, d, k = line.strip().split(",")
            hist[int(p)][d] = int(k); old += 1
new = 0
with gzip.open("km_snapshot.csv.gz", "rt", encoding="ascii") as fh:
    for line in fh:
        try: p, d, k = line.strip().split(","); p = int(p); k = int(k)
        except ValueError: continue
        if k <= 0: continue
        if d not in hist[p]: hist[p][d] = k; new += 1
os.makedirs("out", exist_ok=True)
shards = collections.defaultdict(list)
for p, pts in hist.items():
    for d, k in pts.items(): shards[p % N].append((p, d, k))
for i in range(N):
    with gzip.open(f"out/km-{i:03d}.csv.gz", "wt", encoding="ascii", compresslevel=9) as fh:
        for p, d, k in sorted(shards.get(i, [])): fh.write(f"{p},{d},{k}\n")
multi = sum(1 for v in hist.values() if len(v) > 1)
json.dump({"generated": datetime.date.today().isoformat(), "shards": N, "rows": old + new, "new": new, "cars": len(hist), "with_history": multi},
          open("out/km-index.json", "w"))
print(f"km archive: было {old}, добавлено {new}, машин {len(hist)}, с 2+ точками {multi}", file=sys.stderr)
