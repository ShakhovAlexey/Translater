// Логика «Машины по номеру» для браузера: те же правила, что в Android-версии (Gov.kt, Ru.kt, Score.kt, Fees.kt, MyCar.kt).
import { WORDS } from './dict.js';

const API = 'https://data.gov.il/api/3/action/datastore_search';
export const RES = {
  ACTIVE: '053cea08-09bc-40ec-8f7a-156f0677aff3', EXTRA: '0866573c-40cd-4ca8-91d2-9dd2d7a492e5',
  INACTIVE: 'f6efe89a-fb3d-43a4-bb61-9bf12a9b9099', INACTIVE_NOCODE: '6f6acd03-f351-4a8f-8ecf-df792f4f573a',
  CANCELLED: '851ecab1-0622-4dbe-a6c7-f950cf82abf9', IMPORT: '03adc637-b6fe-402b-9937-7c3d3afc9140',
  HISTORY: '56063a99-8a3e-4ff4-912e-5966c0279bad', OWNERS: 'bb2355dc-9ec7-4f06-9c3f-3344672171da',
  MODELS: '142afde2-6228-49f9-8a29-9b6c3a0cbe40', PRICES: '39f455bf-6db0-4926-859d-017f34eacbcb',
  RECALLS: '36bf1404-0be4-49d2-82dc-2f1ead4a8b93',
};

// ---------- номер ----------
export const clean = s => String(s ?? '').replace(/\D/g, '');
export const validPlate = s => { const n = clean(s).length; return n >= 5 && n <= 8; };
export function pretty(s) {
  const d = clean(s);
  return d.length === 7 ? `${d.slice(0, 2)}-${d.slice(2, 5)}-${d.slice(5)}` : d.length === 8 ? `${d.slice(0, 3)}-${d.slice(3, 5)}-${d.slice(5)}` : d;
}

// ---------- даты и числа ----------
export const num = n => Math.round(n).toString().replace(/\B(?=(\d{3})+(?!\d))/g, '\u00A0');
export const today = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const utc = s => Date.UTC(+s.slice(0, 4), +s.slice(5, 7) - 1, +s.slice(8, 10));
export const isDate = s => /^\d{4}-\d{2}-\d{2}/.test(s || '') && !isNaN(utc(s));
export const daysTo = (d, from = today()) => Math.round((utc(d) - utc(from)) / 864e5);
export const addDays = (d, n) => new Date(utc(d) + Math.trunc(n) * 864e5).toISOString().slice(0, 10);
export function addMonths(d, n) {
  const y = +d.slice(0, 4), m = +d.slice(5, 7) - 1 + n, last = new Date(Date.UTC(y, m + 1, 0)).getUTCDate();
  return new Date(Date.UTC(y, m, Math.min(+d.slice(8, 10), last))).toISOString().slice(0, 10);
}
export const dmy = s => isDate(s) ? `${s.slice(8, 10)}.${s.slice(5, 7)}.${s.slice(0, 4)}` : (s || '');

// ---------- перевод ----------
const HEB = /[\u0590-\u05FF]/;
const KEYS = Object.keys(WORDS).sort((a, b) => b.length - a.length);
export function dict(s) {
  const t = String(s ?? '').trim();
  if (!t) return '';
  if (Object.hasOwn(WORDS, t)) return WORDS[t];
  if (!HEB.test(t)) return t;
  let rest = t.replace(/[()]/g, ' ').trim(); const out = [];
  while (rest) {
    const k = KEYS.find(k => rest.startsWith(k) && (rest.length === k.length || rest[k.length] === ' '));
    if (k) { out.push(WORDS[k]); rest = rest.slice(k.length).trim(); }
    else { const w = rest.split(' ')[0]; if (HEB.test(w)) return null; out.push(w); rest = rest.slice(w.length).trim(); }
  }
  return out.join(' ');
}
export const tr = s => dict(s) ?? String(s).trim();

// ---------- базы Минтранса ----------
export async function search(resource, filters, limit = 50) {
  const ctl = new AbortController(), t = setTimeout(() => ctl.abort(), 30000);
  try {
    const r = await fetch(`${API}?resource_id=${resource}&limit=${limit}&filters=${encodeURIComponent(JSON.stringify(filters))}`, { signal: ctl.signal });
    if (!r.ok) throw new Error('data.gov.il ответил ' + r.status);
    const j = await r.json();
    return limit === 0 ? j.result.total : j.result.records;
  } finally { clearTimeout(t); }
}
const mem = new Map();
export async function lookup(plate, fresh = false) {
  const hit = mem.get(plate);
  if (!fresh && hit && Date.now() - hit.t < 6e5) return hit.r;
  const n = Number(plate), failed = new Set();
  const safe = async (res, f, lim, what) => {
    for (let i = 0; i < 2; i++) try { return await search(res, f, lim); } catch { /* ещё раз */ }
    failed.add(what); return [];
  };
  const by = { mispar_rechev: n };
  const [active, history, owners, recalls, extra] = await Promise.all([
    search(RES.ACTIVE, by, 1).catch(() => search(RES.ACTIVE, by, 1)), // эта база обязательна
    safe(RES.HISTORY, by, 1, 'пробег и переделки'), safe(RES.OWNERS, by, 100, 'владельцы'),
    safe(RES.RECALLS, { MISPAR_RECHEV: n }, 50, 'отзывные кампании'), safe(RES.EXTRA, by, 1, 'фаркоп')]);
  let car = active[0] || null, status = 'active';
  if (!car) {
    const alt = await Promise.all([['inactive', RES.INACTIVE], ['cancelled', RES.CANCELLED], ['import', RES.IMPORT], ['inactive', RES.INACTIVE_NOCODE]]
      .map(async ([st, res]) => [st, await safe(res, by, 1, 'реестр')]));
    const h = alt.find(a => a[1].length);
    if (!h && failed.has('реестр')) throw new Error('реестр не ответил'); // это не «номер не найден»
    car = h ? h[1][0] : null; status = h ? h[0] : 'notfound';
  }
  let model = null, prices = [];
  if (car && car.degem_cd != null) {
    const key = { tozeret_cd: +car.tozeret_cd, degem_cd: +car.degem_cd, shnat_yitzur: +car.shnat_yitzur };
    const [ms, ps] = await Promise.all([safe(RES.MODELS, key, 20, 'оснащение'), safe(RES.PRICES, key, 20, 'цена новой')]);
    const trim = String(car.ramat_gimur ?? '').trim().toUpperCase();
    model = ms.find(m => String(m.ramat_gimur ?? '').trim().toUpperCase() === trim) || ms[0] || null;
    prices = ps.map(p => Number(p.mehir)).filter(x => x > 0);
  }
  const own = owners.map(o => [Number(o.baalut_dt), String(o.baalut).trim()]).sort((a, b) => a[0] - b[0]);
  const r = { plate, car, status, extra: extra[0] || null, history: history[0] || null, owners: own, model, prices, recalls, failed: [...failed] };
  if (!failed.size) mem.set(plate, { t: Date.now(), r });
  return r;
}

// ---------- факты. mine — запись «Моей машины» или null, kmOwn — {km, src, date} вписанный пробег ----------
export const s = (j, k) => { const v = j?.[k]; return v == null || String(v).trim() === '' || v === 'null' ? '' : String(v).trim(); };
const DEALER = 'סוחר';
export const dealers = r => r.owners.filter(o => o[1] === DEALER).length;
export const hands = (r, mine) => r.owners.length ? r.owners.length - dealers(r) : (mine?.hands || 0);
const testKm = r => Number(r.history?.kilometer_test_aharon) || 0;
export function noTestYet(r) {
  if (testKm(r) > 0) return false;
  const t = s(r.car, 'mivchan_acharon_dt').slice(0, 10), reg = s(r.history, 'rishum_rishon_dt').slice(0, 10);
  if (t && t === reg) return true;
  const [y, m] = s(r.car, 'moed_aliya_lakvish').split('-');
  return t.length >= 7 && !!m && t.slice(0, 7) === `${y}-${m.padStart(2, '0')}`;
}
const useOwn = (r, mine, kmOwn) => kmOwn && (testKm(r) === 0 || (mine && kmOwn.km >= testKm(r)));
export const km = (r, mine, kmOwn) => useOwn(r, mine, kmOwn) ? kmOwn.km : testKm(r) || null;
export const kmSource = (r, mine, kmOwn) => useOwn(r, mine, kmOwn) ? kmOwn.src : testKm(r) ? 'тест Минтранса' : '';
export function firstRoad(r) {
  const reg = s(r.history, 'rishum_rishon_dt'); if (isDate(reg)) return reg.slice(0, 10);
  const m = s(r.car, 'moed_aliya_lakvish').match(/(\d{4})-(\d{1,2})/);
  if (m) return `${m[1]}-${String(Math.min(12, Math.max(1, +m[2]))).padStart(2, '0')}-01`;
  const y = Number(r.car?.shnat_yitzur); return y > 1900 ? `${y}-07-01` : null;
}
export function kmPerYear(r, mine, kmOwn) {
  const k = km(r, mine, kmOwn), f = firstRoad(r); if (!k || !f) return null;
  const own = useOwn(r, mine, kmOwn), t = s(r.car, 'mivchan_acharon_dt');
  const end = own ? kmOwn.date : isDate(t) ? t.slice(0, 10) : today(); // пробег с теста делим на срок до теста
  const y = daysTo(end, f) / 365.25; return y > 0.5 ? k / y : null;
}
export function make(r) {
  const t = s(r.model, 'tozar'); if (t) return tr(t);
  const full = s(r.car, 'tozeret_nm'), country = s(r.car, 'tozeret_eretz_nm') || s(r.model, 'tozeret_eretz_nm'), w = full.split(' ').filter(Boolean);
  const last = w.at(-1);
  if (country && full.endsWith(country)) return tr(full.slice(0, -country.length).trim());
  if (w.length > 1 && dict(last) != null && dict(last) !== last) return tr(w.slice(0, -1).join(' '));
  return tr(full);
}
export function country(r) {
  const e = s(r.car, 'tozeret_eretz_nm') || s(r.model, 'tozeret_eretz_nm'); if (e) return tr(e);
  const l = s(r.car, 'tozeret_nm').split(' ').at(-1), d = dict(l); return d && d !== l ? d : '';
}
export const title = r => r.car ? [make(r), tr(s(r.car, 'kinuy_mishari') || s(r.car, 'degem_nm')), s(r.car, 'shnat_yitzur')].filter(Boolean).join(' ') : 'Номер ' + pretty(r.plate);
export function unknown(r, mine, kmOwn) {
  if (!r.car) return [];
  const o = [];
  if (!km(r, mine, kmOwn) && !noTestYet(r)) o.push('пробег');
  if (!hands(r, mine)) o.push('число рук');
  if (r.failed.includes('отзывные кампании')) o.push('отзывные кампании');
  return o;
}
export function flags(r, mine, kmOwn) {
  const f = [], add = (l, t) => f.push({ l, t });
  if (r.status === 'notfound') add(2, 'Номер не найден в базах Минтранса');
  if (r.status === 'cancelled') add(2, 'Машина снята с дороги окончательно (ביטול סופי)' + (s(r.car, 'bitul_dt') ? ' — ' + dmy(s(r.car, 'bitul_dt')) : ''));
  if (r.status === 'inactive') add(2, 'Машина не активна в реестре (не на ходу или снята с учёта)');
  if (r.status === 'import') add(1, 'Личный импорт: ' + (tr(s(r.car, 'sug_yevu')) || 'да'));
  const lic = s(r.car, 'tokef_dt'); if (isDate(lic) && daysTo(lic) < 0) add(2, 'Лицензия на машину просрочена с ' + dmy(lic));
  const types = new Set(r.owners.map(o => o[1])), org = s(r.history, 'mkoriut_nm');
  if (types.has('השכרה') || org === 'השכרה') add(1, 'Была в прокате (השכרה)');
  if (types.has('החכר') || org === 'החכר') add(1, 'Была в лизинге (ליסינג)');
  if (org && org !== 'השכרה' && org !== 'החכר') add(1, 'Происхождение: ' + tr(org));
  const h = hands(r, mine); if (h >= 4) add(1, 'Много владельцев: ' + h);
  const py = kmPerYear(r, mine, kmOwn), fr = firstRoad(r), yrs = fr ? -daysTo(fr) / 365.25 : 0;
  if (py > 25000) add(1, `Большой пробег: ~${num(py)} км в год`);
  else if (py && py < 7000 && yrs > 3) add(0, `Маленький пробег: ~${num(py)} км в год — проверь, что он правдивый`);
  const H = r.history || {};
  if (+H.shnui_zeva_ind === 1) add(1, 'Цвет меняли (перекраска)');
  if (+H.shinui_mivne_ind === 1) add(1, 'Были изменения в конструкции (שינוי מבנה)');
  if (+H.gapam_ind === 1) add(1, 'Ставили газ (LPG)');
  if (+H.shinui_zmig_ind === 1) add(0, 'Меняли размер шин');
  if (r.recalls.length) add(1, 'Не выполнено отзывных кампаний (ריקול): ' + r.recalls.length);
  const u = unknown(r, mine, kmOwn);
  if (r.failed.length) add(0, `Сейчас не ответили базы: ${r.failed.join(', ')}. Открой машину ещё раз позже.`);
  if (u.length) add(0, `Неизвестно: ${u.join(', ')}. ` + (mine ? 'Впиши их выше.' : 'Спроси у продавца и проверь документы.'));
  if (!f.some(x => x.l > 0) && !u.length && r.car) add(0, 'Явных красных флагов в открытых базах нет');
  return f.sort((a, b) => b.l - a.l);
}
const short = t => t.split(':')[0].split(' — ')[0].slice(0, 60);
export function score(r, mine, kmOwn) {
  if (!r.car) return null;
  let v = 100; const pros = [], cons = [], fl = flags(r, mine, kmOwn);
  for (const f of fl) if (f.l) { v -= f.l === 2 ? 25 : 10; cons.push(short(f.t)); }
  const h = hands(r, mine), u = unknown(r, mine, kmOwn), py = kmPerYear(r, mine, kmOwn);
  if (h === 1) pros.push('Одна рука');
  if (h > 3) v -= Math.min(20, (h - 3) * 5);
  if (noTestYet(r)) pros.push('Почти новая, ещё без техосмотра');
  if (py && py < 13000) pros.push(`Пробег ниже среднего (~${Math.round(py / 1000)} т.км/год)`);
  if (!u.length && !r.recalls.length && !fl.some(f => f.l)) pros.push('Чисто по базам Минтранса');
  if (r.model && ['bakarat_shyut_adaptivit_ind', 'bakarat_stiya_menativ_ind', 'zihuy_beshetah_nistar_ind', 'matzlemat_reverse_ind', 'halon_bagg_ind'].filter(k => +r.model[k] === 1).length >= 4) pros.push('Богатое оснащение');
  const red = fl.some(f => f.l === 2);
  v = Math.max(0, Math.min(v, red ? 59 : u.length ? 79 : 100));
  const [text, tone] = u.length && v >= 60 ? ['Мало данных — проверь сам', 'warn'] : v >= 80 ? ['Хороший вариант', 'ok'] : v >= 60 ? ['Смотреть, но торговаться', 'warn'] : v >= 40 ? ['Много вопросов', 'orange'] : ['Лучше пропустить', 'bad'];
  return { v, text, tone, pros: pros.slice(0, 3), cons: [...new Set(cons)].slice(0, 4), unknown: u };
}

// ---------- агра: официальная таблица Минтранса с 01.04.2026, меняется каждый год 1 апреля ----------
const FEES = { 1: [849, 972, 1109, 1266], 2: [1076, 1230, 1404, 1610], 3: [1297, 1487, 1698, 1941], 4: [1422, 1674, 1968, 2315], 5: [1490, 1802, 2184, 2651], 6: [1585, 2117, 2823, 3764], 7: [1840, 2627, 3753, 5364] };
export const RADIO = 135;
export function fee(r) {
  const t = s(r.car, 'sug_degem'); if (!r.car || (t && t !== 'P' && t !== 'M')) return null;
  const g = Math.trunc(Number(r.model?.kvuzat_agra_cd)), y = Number(r.car.shnat_yitzur);
  if (!FEES[g] || !(y > 1900)) return null;
  const annual = FEES[g][y >= 2024 ? 3 : y >= 2021 ? 2 : y >= 2017 ? 1 : 0];
  return { group: g, year: y, annual, total: annual + RADIO, outdated: today() > '2027-03-31' };
}

// ---------- моя машина ----------
export function nextService(m, perYear, odo) {
  if (!isDate(m.serviceDate)) return null;
  const c = [];
  if (m.everyMonths > 0) c.push(addMonths(m.serviceDate, m.everyMonths));
  if (m.everyKm > 0 && perYear > 0) {
    if (odo && m.serviceKm > 0 && odo.km >= m.serviceKm && odo.date >= m.serviceDate) c.push(addDays(odo.date, (m.serviceKm + m.everyKm - odo.km) * 365 / perYear));
    else c.push(addDays(m.serviceDate, m.everyKm * 365 / perYear));
  }
  return c.sort()[0] || null;
}
export function dues(m, perYear, odo) {
  const o = [], n = nextService(m, perYear, odo);
  if (isDate(m.license)) o.push({ kind: 'license', title: 'Лицензия и тест', date: m.license });
  if (isDate(m.insurance)) o.push({ kind: 'insurance', title: 'Страховка', date: m.insurance });
  if (n) o.push({ kind: 'service', title: 'ТО', date: n });
  return o.sort((a, b) => a.date < b.date ? -1 : 1);
}
export const left = d => d < 0 ? `просрочено на ${-d} дн.` : d === 0 ? 'сегодня последний день' : d === 1 ? 'остался 1 день' : `осталось ${d} дн.`;
const SOON = { license: 60, insurance: 30, service: 14 };
export function todo(m, ds, now = today()) {
  const o = [];
  for (const d of ds) {
    const n = daysTo(d.date, now); if (n > SOON[d.kind]) continue;
    const t = d.kind === 'license' ? (n < 0 ? `Лицензия и тест просрочены на ${-n} дн. (с ${dmy(d.date)}). Оплати агру и пройди тест, до этого не езди` : `Оплати агру и пройди тест до ${dmy(d.date)} — ${left(n)}`)
      : d.kind === 'insurance' ? (n < 0 ? `Страховка закончилась ${dmy(d.date)} — без неё ездить нельзя` : `Продли страховку до ${dmy(d.date)} — ${left(n)}`)
      : n < 0 ? `ТО просрочено: было нужно ${dmy(d.date)}` : `Пора на ТО: ${dmy(d.date)}`;
    o.push({ l: n <= 14 ? 2 : 1, t });
  }
  if (m.recalls?.length) o.push({ l: 1, t: `Сделай отзыв завода (${m.recalls.length}) — бесплатно у импортёра` });
  if (!m.insurance) o.push({ l: 0, t: 'Впиши, до какого числа страховка' });
  if (!m.serviceDate) o.push({ l: 0, t: 'Впиши последнее ТО' });
  return o.sort((a, b) => b.l - a.l);
}
export function ics(titleText, date, text, plate) {
  const d = x => x.replace(/-/g, ''), e = x => x.replace(/([\\;,])/g, '\\$1').replace(/\n/g, '\\n');
  const alarm = n => `BEGIN:VALARM\r\nACTION:DISPLAY\r\nDESCRIPTION:${e(titleText)}\r\nTRIGGER:-P${n}D\r\nEND:VALARM\r\n`;
  return `BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Printix Lab//CarCheck//RU\r\nBEGIN:VEVENT\r\nUID:${plate}-${d(date)}-${titleText.length}@carcheck\r\nDTSTAMP:${new Date().toISOString().replace(/[-:]|\.\d+/g, '')}\r\nDTSTART;VALUE=DATE:${d(date)}\r\nDTEND;VALUE=DATE:${d(addDays(date, 1))}\r\nSUMMARY:${e(titleText)}\r\nDESCRIPTION:${e(text)}\r\n${alarm(30)}${alarm(7)}${alarm(1)}END:VEVENT\r\nEND:VCALENDAR\r\n`;
}

// ---------- рынок ----------
export function normModel(brand, kinuy) { // то же правило, что norm_model() в carcheck/market/build_market.py
  const al = t => t.replace(/[^A-Z0-9]/g, ''), toks = kinuy.toUpperCase().match(/[A-Z0-9.]+/g) || [], bw = al(brand.toUpperCase()), out = [];
  toks.forEach((t, i) => { if (i === 0 && toks.length > 1 && al(t) === bw) return; if (t === 'FL' || /^\d\.\d+$/.test(t)) return; out.push(t); });
  if (out.length && al(out[0]).startsWith(bw) && al(out[0]).length > bw.length) out[0] = al(out[0]).slice(bw.length);
  return al(out.join(''));
}
export function marketModel(d, r) {
  const cd = +r.car?.tozeret_cd, k = s(r.car, 'kinuy_mishari'); if (!k) return null;
  return Object.keys(d.models).find(x => (d.models[x].cd || []).includes(cd) && x.split('|')[1] === normModel(x.split('|')[0], k)) || null;
}
export function modelName(d, key) { const [b, k] = key.split('|'), n = d.models[key]?.name || k; return n.toUpperCase().startsWith(b.toUpperCase()) ? n : `${b} ${n}`; }
export function kmPercent(k, py) {
  const q = [10, 25, 50, 75, 90]; if (!k) return null;
  if (py <= k[0]) return Math.max(1, Math.min(10, Math.trunc(py * 10 / Math.max(1, k[0])))); if (py >= k[4]) return 95;
  for (let i = 0; i < 4; i++) if (py <= k[i + 1]) return Math.trunc(q[i] + (q[i + 1] - q[i]) * (py - k[i]) / Math.max(1, k[i + 1] - k[i]));
  return 95;
}
const ORIGIN = {
  'Япония': 'Toyota Mazda Mitsubishi Nissan Suzuki Honda Subaru Lexus Daihatsu Isuzu Infiniti'.split(' '), 'Корея': 'Hyundai Kia Genesis SsangYong KGM'.split(' '),
  'Китай': 'Chery BYD Geely MG Jaecoo Omoda Zeekr Xpeng Leapmotor Seres Skywell IM Wey ORA GAC Aion JAC Maxus Deepal Avatr NIO Voyah Polestar Changan Dongfeng Foton Forthing Aiways SWM'.split(' ').concat('Great Wall', 'Lynk & Co'),
  'США': 'Ford Chevrolet Tesla Jeep Chrysler Dodge Buick GMC Cadillac'.split(' '),
};
export const origin = b => Object.keys(ORIGIN).find(k => ORIGIN[k].includes(b)) || 'Европа';
