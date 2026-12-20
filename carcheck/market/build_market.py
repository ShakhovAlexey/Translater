#!/usr/bin/env python3
"""
Сводка «Рынок Израиля» из открытого реестра Минтранса (data.gov.il), для приложения «Машина по номеру».
Запускается раз в месяц в GitHub Actions; результат — market.json (несколько сотен КБ).

Что считается:
  brands  — сколько машин каждой марки на дорогах по году выпуска (частные и коммерческие до 3,5 т);
  fuel    — бензин / гибрид / электро / дизель / газ по году выпуска;
  scrap   — сколько машин каждой марки и года выпуска уже снято с дороги навсегда (для «кто живёт дольше»);
  top     — 10 самых частых моделей каждого года выпуска;
  newprice — типичная цена новой машины по годам (взвешено по числу машин) и цены по моделям;
  models  — по моделям: доля начавших в лизинге/прокате (החכר), пробег в год по последнему техосмотру (перцентили) и доля машин 12–18 лет, ещё живых.
"""
import gzip, json, re, time, urllib.parse, urllib.request, datetime, collections, sys

API = "https://data.gov.il/api/3/action/datastore_search"
ACTIVE = "053cea08-09bc-40ec-8f7a-156f0677aff3"
CANCELLED = "851ecab1-0622-4dbe-a6c7-f950cf82abf9"
OWNERS = "bb2355dc-9ec7-4f06-9c3f-3344672171da"    # история владельцев частных машин (с 2017)
PRICES = "39f455bf-6db0-4926-859d-017f34eacbcb"    # цены импортёров на новые машины, с 1996
RECALLS = "36bf1404-0be4-49d2-82dc-2f1ead4a8b93"   # невыполненные отзывные кампании по номерам
HISTORY = "56063a99-8a3e-4ff4-912e-5966c0279bad"   # пробег на последнем тесте + дата первой регистрации

# марка (начало названия производителя в реестре) → латиница; страну сборки отбрасываем
BRANDS = [
    ("פולקסווגן", "Volkswagen"), ("טויוטה", "Toyota"), ("יונדאי", "Hyundai"), ("קיה", "Kia"), ("מזדה", "Mazda"),
    ("סקודה", "Skoda"), ("מיצובישי", "Mitsubishi"), ("ניסאן", "Nissan"), ("סוזוקי", "Suzuki"), ("מרוטי סוזוקי", "Suzuki"),
    ("הונדה", "Honda"), ("סובארו", "Subaru"), ("שברולט", "Chevrolet"), ("פורד", "Ford"), ("רנו", "Renault"),
    ("פיג'ו", "Peugeot"), ("סיטרואן", "Citroen"), ("אופל", "Opel"), ("סיאט", "Seat"), ("קופרה", "Cupra"),
    ("אאודי", "Audi"), ("ב מ וו", "BMW"), ("מרצדס", "Mercedes"), ("וולבו", "Volvo"), ("לקסוס", "Lexus"),
    ("דאצ'יה", "Dacia"), ("פיאט", "Fiat"), ("ג'יפ", "Jeep"), ("טסלה", "Tesla"), ("בי ווי די", "BYD"), ("ב י ד", "BYD"),
    ("ג'ילי", "Geely"), ("צ'רי", "Chery"), ("מ.ג'י", "MG"), ("אם ג'י", "MG"), ("גרייט וול", "Great Wall"),
    ("ג'אקו", "Jaecoo"), ("אומודה", "Omoda"), ("זיקר", "Zeekr"), ("אקספנג", "Xpeng"), ("ליפמוטור", "Leapmotor"),
    ("סרס", "Seres"), ("סקיוול", "Skywell"), ("איי אם", "IM"), ("וואי", "Wey"), ("דייהטסו", "Daihatsu"),
    ("איסוזו", "Isuzu"), ("סאנגיונג", "SsangYong"), ("פורשה", "Porsche"), ("יגואר", "Jaguar"), ("לנד רובר", "Land Rover"),
    ("רובר", "Land Rover"), ("מיני", "Mini"), ("סמארט", "Smart"), ("אלפא רומיאו", "Alfa Romeo"), ("קרייזלר", "Chrysler"),
    ("דודג'", "Dodge"), ("ביואיק", "Buick"), ("ג'י.אמ.סי", "GMC"), ("אינפיניטי", "Infiniti"), ("ג'נסיס", "Genesis"),
    ("פולסטאר", "Polestar"), ("לינק", "Lynk & Co"), ("פוטון", "Foton"), ("פורתינג", "Forthing"), ("קיי ג'י מובילי", "KGM"),
    ("אס דבליו אמ", "SWM"), ("דיפאל", "Deepal"), ("קאדילאק", "Cadillac"), ("לנדרובר", "Land Rover"), ("דאציה", "Dacia"),
    ("דימלרקריזלר", "Chrysler"), ("דיימלר", "Mercedes"), ("מקסוס", "Maxus"), ("אודי", "Audi"), ("איווייס", "Aiways"),
    ("וויה", "Voyah"), ("איון", "Aion"), ("גי.איי.סי", "GAC"), ("ג'אק", "JAC"), ("מזארטי", "Maserati"), ("אוואטר", "Avatr"),
    ("ניאו", "NIO"), ("די.אס", "DS"), ("דונגפנג", "Dongfeng"), ("ג'י.איי.סי", "GAC"), ("צ'אנגאן", "Changan"), ("אורה", "ORA"),
]
BRANDS.sort(key=lambda b: -len(b[0]))

FUEL = {"בנזין": "petrol", "דיזל": "diesel", "חשמל": "ev", "חשמל/בנזין": "hybrid", "חשמל/דיזל": "hybrid", 'גפמ"': "lpg", "גפ\"מ": "lpg"}


def brand(name):
    n = (name or "").strip()
    for he, lat in BRANDS:
        if n.startswith(he):
            return lat
    return n.split(" ")[0] if n else "?"


def norm_model(brand_lat, kinuy):
    """Одна модель — один ключ: «MAZDA 3», «MAZDA3», «3» → «3»; «CX-5»/«CX5» → «CX5»; без «FL» и объёма мотора.
    То же правило повторено в приложении (Israel.norm), менять вместе."""
    toks = re.findall(r"[A-Z0-9.]+", (kinuy or "").upper())
    bw = re.sub(r"[^A-Z0-9]", "", brand_lat.upper())
    out = []
    for i, t in enumerate(toks):
        if i == 0 and len(toks) > 1 and re.sub(r"[^A-Z0-9]", "", t) == bw: continue
        if t == "FL" or re.fullmatch(r"\d\.\d+", t): continue
        out.append(t)
    if out and re.sub(r"[^A-Z0-9]", "", out[0]).startswith(bw) and len(re.sub(r"[^A-Z0-9]", "", out[0])) > len(bw):
        out[0] = re.sub(r"[^A-Z0-9]", "", out[0])[len(bw):]          # «MAZDA3» → «3»
    return re.sub(r"[^A-Z0-9]", "", "".join(out))


def model_key(tozeret_nm, kinuy):
    b = brand(tozeret_nm)
    k = norm_model(b, kinuy)
    return (b + "|" + k) if k else None


def show_name(kinuy):
    t = " ".join(w for w in (kinuy or "").upper().split() if w != "FL" and not re.fullmatch(r"\d\.\d+", w))
    return t


def pct(sorted_vals, q):
    return sorted_vals[min(len(sorted_vals) - 1, int(q * len(sorted_vals)))]


def fetch(res, fields, page=32000):
    """Все строки ресурса, только нужные поля, постранично."""
    off, total = 0, None
    while total is None or off < total:
        q = urllib.parse.urlencode({"resource_id": res, "fields": fields, "limit": page, "offset": off})
        for attempt in range(6):
            try:
                d = json.load(urllib.request.urlopen(API + "?" + q, timeout=300))["result"]
                break
            except Exception as e:
                print("retry", off, e, file=sys.stderr); time.sleep(10 * (attempt + 1))
        else:
            raise SystemExit("data.gov.il не отвечает")
        total = d["total"]
        yield from d["records"]
        off += page
        print(f"{res[:8]} {min(off, total)}/{total}", file=sys.stderr)


def main():
    now = datetime.date.today()
    y0 = now.year - 30
    surv_years = range(now.year - 18, now.year - 11)                   # машины 12–18 лет
    brands = collections.defaultdict(lambda: collections.Counter())   # brand -> year -> n (на дорогах)
    fuel = collections.defaultdict(lambda: collections.Counter())     # year -> fuel -> n
    private = collections.Counter()                                   # year -> n частных (sug_degem P)
    model_ids, model_names, model_cds = {}, [], []                    # "Brand|KINUY" -> idx
    on_road = collections.Counter()                                   # idx -> n на дорогах
    alive_old = collections.Counter()                                 # idx -> n машин 12–18 лет на дорогах
    combo_n = collections.Counter()                                   # (tozeret_cd, degem_cd, год) -> машин на дорогах
    combo_m = {}                                                      # (tozeret_cd, degem_cd, год) -> idx модели
    model_year = collections.defaultdict(collections.Counter)         # год -> idx -> n
    names = collections.defaultdict(collections.Counter)            # idx -> написание -> n
    raw = collections.defaultdict(collections.Counter)              # idx -> точное написание в реестре -> n
    plates = {}                                                       # номер -> idx * 100000 + день теста
    d0 = datetime.date(1990, 1, 1).toordinal()

    def mid(key, cd):
        i = model_ids.get(key)
        if i is None:
            i = model_ids[key] = len(model_names); model_names.append(key); model_cds.append(set())
        if cd: model_cds[i].add(cd)
        return i

    for r in fetch(ACTIVE, "mispar_rechev,tozeret_cd,degem_cd,tozeret_nm,kinuy_mishari,shnat_yitzur,sug_delek_nm,sug_degem,mivchan_acharon_dt"):
        y = r.get("shnat_yitzur") or 0
        if y < y0: continue
        b = brand(r.get("tozeret_nm"))
        brands[b][y] += 1
        fuel[y][FUEL.get((r.get("sug_delek_nm") or "").strip(), "other")] += 1
        if r.get("sug_degem") == "P": private[y] += 1
        key = model_key(r.get("tozeret_nm"), r.get("kinuy_mishari"))
        if not key: continue
        i = mid(key, r.get("tozeret_cd"))
        on_road[i] += 1
        model_year[y][i] += 1
        cb = (r.get("tozeret_cd"), r.get("degem_cd"), y)
        combo_n[cb] += 1; combo_m[cb] = i
        names[i][show_name(r.get("kinuy_mishari"))] += 1
        raw[i][(r.get("kinuy_mishari") or "").strip()] += 1
        if y in surv_years: alive_old[i] += 1
        t = (r.get("mivchan_acharon_dt") or "")[:10]
        if len(t) == 10:
            try: plates[r["mispar_rechev"]] = i * 100000 + datetime.date.fromisoformat(t).toordinal() - d0
            except ValueError: pass

    scrap = collections.defaultdict(lambda: collections.Counter())    # brand -> year -> n (снято навсегда)
    dead_old = collections.Counter()                                  # idx -> n машин 12–18 лет, снятых
    for r in fetch(CANCELLED, "tozeret_nm,kinuy_mishari,shnat_yitzur"):
        y = r.get("shnat_yitzur") or 0
        if y < y0: continue
        scrap[brand(r.get("tozeret_nm"))][y] += 1
        if y in surv_years:
            key = model_key(r.get("tozeret_nm"), r.get("kinuy_mishari"))
            if key: dead_old[mid(key, None)] += 1

    kmy = collections.defaultdict(list)                               # idx -> [км в год]
    snap = gzip.open("km_snapshot.csv.gz", "wt", encoding="ascii")    # номер,дата теста,пробег — для архива пробега (km_archive.py)
    for r in fetch(HISTORY, "mispar_rechev,kilometer_test_aharon,rishum_rishon_dt"):
        v = plates.get(r.get("mispar_rechev")); km = r.get("kilometer_test_aharon") or 0
        reg = (r.get("rishum_rishon_dt") or "")[:10]
        if v is None or km <= 0 or len(reg) != 10: continue
        try: days = v % 100000 + d0 - datetime.date.fromisoformat(reg).toordinal()
        except ValueError: continue
        snap.write(f"{r.get('mispar_rechev')},{datetime.date.fromordinal(v % 100000 + d0).strftime('%Y%m%d')},{km}\n")
        if days < 300: continue                                       # меньше года — шум
        per_year = km * 365.25 / days
        if 500 <= per_year <= 100000: kmy[v // 100000].append(int(per_year))
    # первый владелец: החכר (лизинг/прокат) или частник
    snap.close()
    first = {}                                                        # номер -> дата*2 + (1 если החכר)
    for r in fetch(OWNERS, "mispar_rechev,baalut_dt,baalut"):
        n = r.get("mispar_rechev"); dt = r.get("baalut_dt") or 0
        if n not in plates or not dt: continue
        v = dt * 2 + (1 if (r.get("baalut") or "").strip() == "החכר" else 0)
        if n not in first or v // 2 < first[n] // 2: first[n] = v
    lease = collections.Counter(); owned = collections.Counter()      # idx -> начали в החכר / всего с историей
    for n, v in first.items():
        i = plates[n] // 100000
        owned[i] += 1; lease[i] += v % 2
    first.clear()

    # невыполненные отзывные кампании: по модели — какие и у скольких машин
    rc = collections.defaultdict(dict)                                # idx -> recall_id -> [тип, узел, текст, дата, машин]
    rc_cars = collections.defaultdict(set)                            # idx -> номера с хотя бы одной кампанией
    for r in fetch(RECALLS, "MISPAR_RECHEV,RECALL_ID,SUG_RECALL,SUG_TAKALA,TEUR_TAKALA,TAARICH_PTICHA"):
        n = r.get("MISPAR_RECHEV")
        if n not in plates: continue
        i = plates[n] // 100000; rid = r.get("RECALL_ID")
        e = rc[i].get(rid)
        if e is None:
            e = rc[i][rid] = [(r.get("SUG_RECALL") or "").strip(), (r.get("SUG_TAKALA") or "").strip(),
                              " ".join((r.get("TEUR_TAKALA") or "").split())[:180], (r.get("TAARICH_PTICHA") or "")[:10], 0]
        e[4] += 1; rc_cars[i].add(n)
    plates.clear()

    # цены новых машин: соединяем с реестром по (производитель, код модели, год)
    price_rows = collections.defaultdict(list)                        # (idx, год) -> цены комплектаций
    weighted = collections.defaultdict(list)                          # год -> [(цена, машин)]
    for r in fetch(PRICES, "tozeret_cd,degem_cd,shnat_yitzur,mehir"):
        cb = (r.get("tozeret_cd"), r.get("degem_cd"), r.get("shnat_yitzur")); pr = r.get("mehir") or 0
        if pr < 20000 or pr > 3000000: continue
        if cb in combo_m: price_rows[(combo_m[cb], cb[2])].append(pr)
        if combo_n.get(cb): weighted[cb[2]].append((pr, combo_n[cb]))

    def wmedian(pairs):
        pairs.sort(); half = sum(w for _, w in pairs) / 2; acc = 0
        for p_, w in pairs:
            acc += w
            if acc >= half: return p_


    models = {}
    all_km = []
    for i, key in enumerate(model_names):
        m = {}
        vals = sorted(kmy.get(i, []))
        all_km += vals
        if len(vals) >= 200:
            m["km"] = [pct(vals, q) for q in (0.1, 0.25, 0.5, 0.75, 0.9)]
            m["kn"] = len(vals)
        a, d = alive_old[i], dead_old[i]
        if a + d >= 1000: m["surv"] = [a, d]
        if owned[i] >= 300: m["lease"] = [lease[i], owned[i]]
        m["y"] = {str(y): n for y, n in sorted((yy, c[i]) for yy, c in model_year.items() if c.get(i))}
        m["raw"] = [k for k, _ in raw[i].most_common(6) if k]
        if rc.get(i):
            m["rc_cars"] = len(rc_cars[i])
            m["rc"] = sorted(rc[i].values(), key=lambda e: -e[4])[:6]
        pr = {str(y): [min(v), sorted(v)[len(v) // 2]] for (j, y), v in price_rows.items() if j == i}
        if pr: m["price"] = dict(sorted(pr.items()))
        if m and on_road[i] >= 500:
            m["n"] = on_road[i]; m["cd"] = sorted(model_cds[i])
            m["name"] = names[i].most_common(1)[0][0] if names[i] else key.split("|")[1]
            models[key] = m
    all_km.sort()

    keep = [b for b, c in sorted(brands.items(), key=lambda kv: -sum(kv[1].values())) if sum(c.values()) >= 300]
    out = {
        "v": 4,                                   # версия формата; приложение ждёт не ниже Israel.NEED_V
        "generated": now.isoformat(),
        "source": "data.gov.il — реестр Минтранса (активные, снятые с дороги, пробег на техосмотре)",
        "years": [y0, now.year],
        "surv_years": [surv_years[0], surv_years[-1]],
        "brands": {b: {str(y): n for y, n in sorted(brands[b].items())} for b in keep},
        "scrap": {b: {str(y): n for y, n in sorted(scrap[b].items())} for b in keep if b in scrap},
        "fuel": {str(y): dict(c) for y, c in sorted(fuel.items())},
        "private": {str(y): n for y, n in sorted(private.items())},
        "total_active": sum(sum(c.values()) for c in brands.values()),
        "km_all": [pct(all_km, q) for q in (0.1, 0.25, 0.5, 0.75, 0.9)] if all_km else [],
        "models": models,
        "newprice": {str(y): wmedian(v) for y, v in sorted(weighted.items()) if sum(w for _, w in v) >= 2000},
        "top": {str(y): [[model_names[i], n] for i, n in c.most_common(10)]
                for y, c in sorted(model_year.items()) if y >= now.year - 20},
    }
    with open("market.json", "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("ok, brands:", len(keep), "models:", len(models), file=sys.stderr)


if __name__ == "__main__":
    main()
