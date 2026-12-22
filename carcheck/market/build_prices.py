"""
Прайс новых машин: официальные цены импортёров из Минтранса («יבואנים ומחירוני רכב חדש») на текущий и следующий модельный год,
с комплектацией, топливом, кузовом, мощностью и числом мест (из базы моделей). Плюс история изменений цен:
каждый запуск сравниваем с прошлым pricelist.json (prev/) и дописываем изменения в pricehist.json.

Выход: pricelist.json.gz, pricehist.json.gz (сжатые — телефон качает ~200 КБ вместо 1,5 МБ).
"""
import collections, datetime, gzip, json, os, sys
from build_market import fetch, brand, norm_model, show_name

PRICES = "39f455bf-6db0-4926-859d-017f34eacbcb"
MODELS = "142afde2-6228-49f9-8a29-9b6c3a0cbe40"

now = datetime.date.today()
years = [now.year, now.year + 1]

rows = []
for y in years:
    for r in fetch(PRICES, "semel_yevuan,shem_yevuan,sug_degem,tozeret_cd,tozeret_nm,degem_cd,shnat_yitzur,mehir,kinuy_mishari", filters={"shnat_yitzur": y}):
        if (r.get("mehir") or 0) < 20000: continue
        rows.append(r)

det = {}
for y in years:
    for r in fetch(MODELS, "tozeret_cd,degem_cd,shnat_yitzur,ramat_gimur,delek_nm,merkav,koah_sus,mispar_moshavim,kvuzat_agra_cd,technologiat_hanaa_nm", filters={"shnat_yitzur": y}):
        det[(r.get("tozeret_cd"), r.get("degem_cd"), r.get("shnat_yitzur"))] = r

# основной импортёр марки — у кого больше всего комплектаций этой марки
by_brand = collections.defaultdict(collections.Counter)
for r in rows: by_brand[brand(r.get("tozeret_nm"))][r.get("semel_yevuan")] += 1
main_imp = {b: c.most_common(1)[0][0] for b, c in by_brand.items()}

# на каждую комплектацию у импортёра — только самый новый модельный год
best = {}
for r in rows:
    k = (r.get("semel_yevuan"), r.get("tozeret_cd"), r.get("degem_cd"))
    if k not in best or r["shnat_yitzur"] > best[k]["shnat_yitzur"]: best[k] = r

out = []
for (imp, cd, dg), r in best.items():
    b = brand(r.get("tozeret_nm")); kin = r.get("kinuy_mishari") or ""
    mk = norm_model(b, kin)
    if not mk: continue
    d = det.get((cd, dg, r["shnat_yitzur"]), {})
    key = f"{imp}-{cd}-{dg}"
    out.append([b, mk, show_name(kin), r["shnat_yitzur"], int(r["mehir"]), (r.get("shem_yevuan") or "").strip(),
                1 if main_imp.get(b) == imp else 0, (d.get("ramat_gimur") or "").strip(), (d.get("delek_nm") or "").strip(),
                (d.get("merkav") or "").strip(), d.get("koah_sus") or 0, d.get("mispar_moshavim") or 0,
                d.get("kvuzat_agra_cd") or 0, (d.get("technologiat_hanaa_nm") or "").strip(), key, r.get("sug_degem") or ""])
out.sort(key=lambda e: (e[0], e[1], e[4]))

# подозрительные цены: импортёры иногда ошибаются при вводе (410 000 → 41 000)
import statistics
grp = collections.defaultdict(list)
for e in out: grp[(e[0], e[1])].append(e[4])
bad = 0
for e in out:
    ps = grp[(e[0], e[1])]; med = statistics.median(ps); mx = max(ps); hp = e[10] or 0
    ice = e[13] not in ("רכב חשמלי", "PLUG IN")                      # у электро мощность большая, а цена бывает низкой
    sus = (len(ps) >= 3 and e[4] < med * 0.5) or (len(ps) < 3 and e[4] < mx * 0.3) or \
          (not e[6] and e[4] < 80000) or \
          (ice and hp >= 250 and e[4] < 80000) or (ice and hp >= 400 and e[4] < 150000)
    e.append(1 if sus else 0); bad += sus
print(f"подозрительных цен: {bad}", file=sys.stderr)

# история цен: сравниваем с прошлым прайсом
month = now.strftime("%Y%m%d")   # дата изменения цены (прайс собирается каждый день)
hist = {}
if os.path.exists("prev/pricehist.json.gz"):
    hist = json.load(gzip.open("prev/pricehist.json.gz", "rt", encoding="utf-8")).get("rows", {})
prev = {}
if os.path.exists("prev/pricelist.json.gz"):
    for e in json.load(gzip.open("prev/pricelist.json.gz", "rt", encoding="utf-8")).get("rows", []): prev[e[14]] = e[4]
changed = 0
for e in out:
    h = hist.setdefault(e[14], [])
    if not h and e[14] in prev and prev[e[14]] != e[4]: h.append([month, prev[e[14]]])   # первая точка — прошлая цена
    if not h or h[-1][1] != e[4]:
        if h: changed += 1
        h.append([month, e[4]])
    hist[e[14]] = h[-24:]
live = {e[14] for e in out}
hist = {k: v for k, v in hist.items() if k in live and len(v) > 1}

fields = ["brand", "model", "name", "year", "price", "importer", "main", "trim", "fuel", "body", "hp", "seats", "agra", "tech", "key", "kind", "suspicious"]
json.dump({"v": 1, "generated": now.isoformat(), "fields": fields, "rows": out}, gzip.open("pricelist.json.gz", "wt", encoding="utf-8"),
          ensure_ascii=False, separators=(",", ":"))
json.dump({"v": 1, "generated": now.isoformat(), "rows": hist}, gzip.open("pricehist.json.gz", "wt", encoding="utf-8"),
          ensure_ascii=False, separators=(",", ":"))
print(f"прайс: {len(out)} комплектаций, изменилось цен: {changed}, с историей: {len(hist)}", file=sys.stderr)
