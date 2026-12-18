#!/usr/bin/env python3
"""
Сводка «Рынок Израиля» из открытого реестра Минтранса (data.gov.il), для приложения «Машина по номеру».
Запускается раз в месяц в GitHub Actions; результат — market.json (несколько сотен КБ).

Что считается:
  brands  — сколько машин каждой марки на дорогах по году выпуска (частные и коммерческие до 3,5 т);
  fuel    — бензин / гибрид / электро / дизель / газ по году выпуска;
  scrap   — сколько машин каждой марки и года выпуска уже снято с дороги навсегда (для «кто живёт дольше»).
"""
import json, time, urllib.parse, urllib.request, datetime, collections, sys

API = "https://data.gov.il/api/3/action/datastore_search"
ACTIVE = "053cea08-09bc-40ec-8f7a-156f0677aff3"
CANCELLED = "851ecab1-0622-4dbe-a6c7-f950cf82abf9"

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
    brands = collections.defaultdict(lambda: collections.Counter())   # brand -> year -> n (на дорогах)
    fuel = collections.defaultdict(lambda: collections.Counter())     # year -> fuel -> n
    private = collections.Counter()                                   # year -> n частных (sug_degem P)
    for r in fetch(ACTIVE, "tozeret_nm,shnat_yitzur,sug_delek_nm,sug_degem"):
        y = r.get("shnat_yitzur") or 0
        if y < y0: continue
        b = brand(r.get("tozeret_nm"))
        brands[b][y] += 1
        fuel[y][FUEL.get((r.get("sug_delek_nm") or "").strip(), "other")] += 1
        if r.get("sug_degem") == "P": private[y] += 1
    scrap = collections.defaultdict(lambda: collections.Counter())    # brand -> year -> n (снято навсегда)
    for r in fetch(CANCELLED, "tozeret_nm,shnat_yitzur"):
        y = r.get("shnat_yitzur") or 0
        if y < y0: continue
        scrap[brand(r.get("tozeret_nm"))][y] += 1

    keep = [b for b, c in sorted(brands.items(), key=lambda kv: -sum(kv[1].values())) if sum(c.values()) >= 300]
    out = {
        "generated": now.isoformat(),
        "source": "data.gov.il — реестр Минтранса (активные и снятые с дороги)",
        "years": [y0, now.year],
        "brands": {b: {str(y): n for y, n in sorted(brands[b].items())} for b in keep},
        "scrap": {b: {str(y): n for y, n in sorted(scrap[b].items())} for b in keep if b in scrap},
        "fuel": {str(y): dict(c) for y, c in sorted(fuel.items())},
        "private": {str(y): n for y, n in sorted(private.items())},
        "total_active": sum(sum(c.values()) for c in brands.values()),
    }
    with open("market.json", "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("ok, brands:", len(keep), file=sys.stderr)


if __name__ == "__main__":
    main()
