import * as L from './logic.js';
import { EQUIPMENT } from './dict.js';
const { num, dmy, s, tr } = L;

// ---------- мелочи ----------
const $ = (q, e = document) => e.querySelector(q), app = $('#app');
class Raw { constructor(v) { this.v = v; } }
const raw = v => new Raw(v);
const esc = v => String(v ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const val = v => v == null || v === false ? '' : Array.isArray(v) ? v.map(val).join('') : v instanceof Raw ? v.v : esc(v);
const h = (t, ...v) => raw(t.reduce((a, x, i) => a + val(v[i - 1]) + x)); // всё чужое экранируется
const store = {
  get(k, d) { try { return JSON.parse(localStorage.getItem('car_' + k)) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem('car_' + k, JSON.stringify(v)); return true; } catch { toast('Память браузера заполнена или закрыта'); return false; } },
  del(k) { try { localStorage.removeItem('car_' + k); } catch { /* нет доступа */ } },
};
let tt; function toast(t) { const e = $('#toast'); e.textContent = t; e.classList.add('on'); clearTimeout(tt); tt = setTimeout(() => e.classList.remove('on'), 3200); }
async function copy(t) { try { await navigator.clipboard.writeText(t); return true; } catch { return false; } }
const iOS = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
const standalone = matchMedia('(display-mode: standalone)').matches || navigator.standalone;
const kv = (k, v) => v || v === 0 ? h`<div class="kv"><span>${k}</span><span>${v}</span></div>` : '';
const plate = p => h`<span class="plate"><b>IL</b><span>${L.pretty(p)}</span></span>`;
const busy = t => h`<div class="row"><i class="spin"></i><span class="grow">${t}</span></div>`;
const head = (t, back, act = '') => h`<header>${back ? h`<button class="back" data-a="back" aria-label="Назад">‹</button>` : ''}<h1>${t}</h1>${act}</header>`;
const sec = (icon, t, badge, body, tone = '') => h`<details data-k="${t}"><summary>${icon} ${t}<span class="${tone}">${badge}</span></summary><div>${body}</div></details>`;

// ---------- данные на телефоне ----------
const mine = p => store.get('mine', []).find(m => m.plate === p) || null;
const setMine = (p, ch) => store.set('mine', store.get('mine', []).map(m => m.plate === p ? { ...m, ...ch } : m));
const kmOwn = p => store.get('km_' + p, null);
const perYear = () => store.get('peryear', 15000);
const levi = p => store.get('levi_' + p, null);
const ai = p => store.get('ai_' + p, null);
const key = () => store.get('key', '');
const ref = p => { const l = levi(p); if (l) return [l.price, 'Леви Ицхак', l]; const a = ai(p); return a ? [a.mid, 'оценка ИИ', a] : null; };
const dues = m => L.dues(m, perYear(), kmOwn(m.plate));
function merge(m, r) {
  if (!r.car) return m;
  return { ...m, title: L.title(r), license: s(r.car, 'tokef_dt').slice(0, 10) || m.license, fee: L.fee(r)?.total ?? m.fee,
    recalls: r.failed.includes('отзывные кампании') ? m.recalls : r.recalls.map(x => s(x, 'SUG_TAKALA')), recallsKnown: m.recallsKnown || !r.failed.includes('отзывные кампании'), checked: Date.now() };
}
function remember(r) {
  if (!r.car) return;
  const sc = L.score(r, mine(r.plate), kmOwn(r.plate));
  store.set('hist', [{ p: r.plate, t: L.title(r), v: sc.v, tone: sc.tone, d: Date.now() }, ...store.get('hist', []).filter(x => x.p !== r.plate)].slice(0, 100));
}
const cache = {};
const load = name => cache[name] ??= fetch('data/' + name, { cache: 'no-cache' }).then(r => { if (!r.ok) throw new Error('нет данных'); return r.json(); }).catch(e => { delete cache[name]; throw e; });

// ---------- Claude ----------
const FAST = 'claude-haiku-5-5', SMART = 'claude-sonnet-5-5';
async function claude(model, system, content, max, web) {
  const k = key(); if (!k) throw new Error('нет ключа Claude — вставь его в «Настройках»');
  const body = { model, max_tokens: max, system, messages: [{ role: 'user', content }] };
  if (web) body.tools = [{ type: 'web_search_20250305', name: 'web_search', max_uses: 4, user_location: { type: 'approximate', country: 'IL' } }];
  let r; try {
    r = await fetch('https://api.anthropic.com/v1/messages', { method: 'POST', body: JSON.stringify(body),
      headers: { 'content-type': 'application/json', 'x-api-key': k, 'anthropic-version': '2023-06-01', 'anthropic-dangerous-direct-browser-access': 'true' } });
  } catch { throw new Error('нет связи с Claude'); }
  const j = await r.json().catch(() => ({}));
  if (!r.ok) {
    const m = j.error?.message || '';
    throw new Error(/credit balance/i.test(m) ? 'на ключе Claude закончились деньги. Данные Минтранса работают и без него' : r.status === 401 ? 'неверный ключ Claude' : r.status === 429 ? 'слишком много запросов, попробуй позже' : r.status === 529 ? 'ИИ перегружен, попробуй через минуту' : `ошибка ${r.status}: ${m.slice(0, 120)}`);
  }
  return j.content.filter(x => x.type === 'text').map(x => x.text).join('').trim();
}
function json(t, k) { // последний объект с нужным ключом
  let best = null;
  for (let i = t.indexOf('{'); i >= 0; i = t.indexOf('{', i + 1)) for (let e = t.indexOf('}', i); e >= 0; e = t.indexOf('}', e + 1)) {
    try { const o = JSON.parse(t.slice(i, e + 1)); if (k in o) best = o; break; } catch { /* скобка не та */ }
  }
  if (!best) throw new Error('ИИ ответил не по формату, попробуй ещё раз'); return best;
}
async function shrink(file, max, q = .85) {
  const url = URL.createObjectURL(file);
  try {
    const im = new Image(); im.src = url; await im.decode().catch(() => { throw new Error('не удалось открыть картинку'); });
    const k = Math.min(1, max / Math.max(im.naturalWidth, im.naturalHeight)), c = document.createElement('canvas');
    c.width = Math.round(im.naturalWidth * k); c.height = Math.round(im.naturalHeight * k); c.getContext('2d').drawImage(im, 0, 0, c.width, c.height);
    return c.toDataURL('image/jpeg', q);
  } finally { URL.revokeObjectURL(url); }
}
const image = async f => ({ type: 'image', source: { type: 'base64', media_type: 'image/jpeg', data: (await shrink(f, 1568)).split(',')[1] } });
async function readPlates(f) {
  const t = await claude(FAST, 'Ты читаешь автомобильные номера с фото.', [await image(f), { type: 'text', text: 'Найди на фото израильский автомобильный номер (7 или 8 цифр). Ответь только цифрами номера без дефисов. Если номеров несколько — каждый с новой строки. Если номера нет — ответь NONE.' }], 100);
  return [...new Set(t.split('\n').map(L.clean).filter(x => x.length === 7 || x.length === 8))];
}
async function readLevi(f, p) {
  const j = json(await claude(FAST, 'Ты точно читаешь цифры со скриншотов. Не выдумывай: нет числа — 0.', [await image(f), { type: 'text', text: `Это скриншот мехирона Леви Ицхака (מחירון לוי יצחק) для машины в Израиле.
Найди: номер машины (если виден), марку/модель/год, базовую цену мехирона (מחיר מחירון / מחיר בסיס) и цену с учётом пробега, рук и т. п. (מחיר מתואם / מחיר סופי / שווי הרכב). Если цена одна — это price, base = 0.
Верни ТОЛЬКО JSON: {"plate":"цифры или пусто","car":"марка модель год латиницей","base":число,"price":число}` }], 400), 'plate');
  const pr = +j.price || +j.base; if (!(pr > 0)) throw new Error('на скриншоте не нашёл цену — нужен экран с результатом Леви Ицхака');
  const got = L.clean(j.plate); if (got.length >= 7 && got !== p) throw new Error(`на скриншоте другая машина: ${L.pretty(got)}`);
  return { price: pr, base: +j.base || 0, car: String(j.car || ''), t: Date.now() };
}
async function aiPrice(r) {
  const c = r.car, m = mine(r.plate), o = kmOwn(r.plate), l = levi(r.plate), H = r.history || {}, g = k => s(c, k);
  const info = `Марка: ${g('tozeret_nm')} (${L.make(r)})\nМодель: ${g('kinuy_mishari')} ${g('degem_nm')}, комплектация: ${g('ramat_gimur')}\nГод: ${g('shnat_yitzur')}, на дороге с ${L.firstRoad(r)}\nТопливо: ${g('sug_delek_nm')}, ${s(r.model, 'nefah_manoa')} см³, ${s(r.model, 'koah_sus')} л.с.\nПробег: ${L.km(r, m, o) || 'неизвестно'} км, тест ${g('mivchan_acharon_dt')}\nРук: ${L.hands(r, m) || 'неизвестно'} (סוחר — перекупщик, не считается). Владения: ${r.owners.map(x => x.join(':')).join(', ') || 'нет данных'}\nПроисхождение: ${s(H, 'mkoriut_nm') || 'обычное'}\nПерекраска: ${+H.shnui_zeva_ind === 1}, газ: ${+H.gapam_ind === 1}, изменения конструкции: ${+H.shinui_mivne_ind === 1}\nЦена новой: ${r.prices.length ? Math.min(...r.prices) + '–' + Math.max(...r.prices) + ' ₪' : 'нет данных'}\nСтатус: ${r.status}${l ? `\nЦЕНА ЛЕВИ ИЦХАКА: ${l.price} ₪${l.base && l.base !== l.price ? ` с учётом пробега и рук (базовая ${l.base} ₪) — дай вилку вокруг неё` : ' (возможно, базовая) — главный ориентир, считай от неё'}` : ''}`;
  const sys = `Ты — эксперт по рынку подержанных автомобилей в Израиле. Сегодня ${L.today()}. Оцени рыночную цену продажи этой машины частным лицом в Израиле (в шекелях), как мехироны Леви Ицхак и Yad2: учти год, пробег (средний ~15 000 км/год), руки, лизинг/прокат, комплектацию, перекраску. Если дана цена Леви Ицхака, отходи от неё больше чем на 15–20% только с причиной в note. Проверь реальные объявления, не больше 4 запросов.
В конце выведи ТОЛЬКО JSON одной строкой: {"low": число, "high": число, "mid": число, "note": "2–3 коротких простых предложения по-русски: от чего зависит цена и что проверить"}`;
  const j = json(await claude(SMART, sys, [{ type: 'text', text: info }], 4000, true), 'mid');
  if (!(+j.mid > 0)) throw new Error('ИИ не смог назвать цену');
  return { low: +j.low || +j.mid, high: +j.high || +j.mid, mid: +j.mid, note: String(j.note || ''), t: Date.now() };
}

// ---------- экраны ----------
const LEVI_URL = iOS ? 'https://apps.apple.com/il/app/id1478184705' : 'https://play.google.com/store/search?q=' + encodeURIComponent('מחירון רכב לוי יצחק') + '&c=apps';
const flagRow = f => h`<div class="fl ${f.l === 2 ? 'bad' : f.l === 1 ? 'warn' : ''}"><i>${f.l === 2 ? '⛔' : f.l === 1 ? '⚠️' : 'ℹ️'}</i><span>${f.t}</span></div>`;

function home() {
  const ms = store.get('mine', []), hist = store.get('hist', []);
  return h`${head('Машина по номеру')}
  ${iOS && !standalone && !store.get('tip') ? h`<div class="card"><h2>Поставь как приложение</h2><p>Открой эту страницу в Safari, нажми «Поделиться» <span aria-hidden="true">⬆️</span> и выбери «На экран “Домой”».</p><button class="link" data-a="tip">Понятно</button></div>` : ''}
  ${ms.map(m => { const d = dues(m)[0], n = d && L.daysTo(d.date); return h`<a class="li" href="#/my/${m.plate}">${ph(m.plate)}<span class="grow"><span class="sm" style="color:var(--accent)">Моя машина</span><br><b>${m.title}</b>${d ? h`<br><span class="sm ${n <= 14 ? 'bad' : n <= 60 ? 'warn' : 'ok'}">${d.title}: ${L.left(n)}</span>` : ''}</span><span class="mut">›</span></a>`; })}
  <form class="row" data-f="find" style="flex-wrap:nowrap"><div class="platein"><b>IL</b><input id="pl" name="p" inputmode="numeric" autocomplete="off" placeholder="123-45-678" aria-label="Номер машины"></div><button style="border-radius:14px;min-height:60px">Найти</button></form>
  ${iOS ? h`<p class="mut sm">Номер можно снять камерой без набора: подержи палец на жёлтом поле и выбери «Сканировать текст».</p>` : ''}
  <label class="btn ghost" style="display:flex;color:var(--text);font-size:16px">📷 Номер с фото<input type="file" accept="image/*" data-i="plate" hidden></label><div id="pres"></div>
  ${hist.length ? h`<div class="row"><span class="mut grow">Проверенные машины</span>${hist.length > 1 ? h`<a class="btn link" href="#/compare">⚖️ Сравнить</a>` : ''}</div>` : h`<div class="card mut">Введи номер любой израильской машины. Покажу пробег, руки, лицензию, отзывы завода и плату за лицензию (агру). Данные из открытых баз Минтранса.</div>`}
  ${hist.map(x => h`<div class="li"><a class="grow row" style="color:inherit;text-decoration:none;flex-wrap:nowrap" href="#/car/${x.p}">${ph(x.p)}<span class="grow">${x.t}<br><span class="mut sm">${L.pretty(x.p)}${ref(x.p) ? ` · ≈ ${num(ref(x.p)[0])} ₪` : ''}</span></span>${mine(x.p) ? '' : h`<b class="${x.tone}">${x.v}</b>`}</a><button class="link" data-a="del" data-p="${x.p}" aria-label="Удалить ${x.t}">✕</button></div>`)}`;
}
const ph = p => { const i = store.get('ph_' + p); return i ? h`<img class="ph" src="${i}" alt="">` : h`<span class="ph" aria-hidden="true">🚗</span>`; };

function carView(r) {
  const p = r.plate, m = mine(p), o = kmOwn(p), c = r.car, g = k => s(c, k), M = k => s(r.model, k), pic = store.get('ph_' + p);
  const sc = L.score(r, m, o), fl = L.flags(r, m, o), bad = fl.filter(f => f.l === 2).length, w = fl.filter(f => f.l).length, unk = L.unknown(r, m, o);
  if (!c) return h`${head('Проверка', 1)}<div>${plate(p)}</div><div class="card">${fl.map(flagRow)}<p class="mut">Проверь цифры. Мотоциклов, грузовиков и совсем новых машин в этих базах может не быть.</p></div>`;
  const kmv = L.km(r, m, o), py = L.kmPerYear(r, m, o), hn = L.hands(r, m), dl = L.dealers(r), rf = ref(p), f = L.fee(r), lv = levi(p), a = ai(p);
  const eq = EQUIPMENT.map(([n, it]) => [n, it.filter(([k]) => r.model?.[k] != null && r.model[k] !== '').map(([k, t]) => [t, +r.model[k] > 0]).sort((x, y) => y[1] - x[1])]).filter(x => x[1].length);
  const ownForm = h`<form class="row" data-f="own" data-p="${p}" style="align-items:end;flex-wrap:nowrap"><label>Пробег, км<input name="km" inputmode="numeric" value="${o?.km || ''}"></label>${m && !r.owners.length ? h`<label style="flex:.6">Рук<input name="hands" inputmode="numeric" value="${m.hands || ''}"></label>` : ''}<button>Сохранить</button></form>`;
  let n = 0;
  return h`${head('Проверка', 1, m ? h`<a class="btn link" href="#/my/${p}">🔔 Сроки</a>` : h`<button class="link" data-a="mine" data-p="${p}">Это моя</button>`)}
  <label class="photo ${pic ? '' : 'no'}">${pic ? h`<img src="${pic}" alt="Фото машины">` : h`<span class="mut" style="margin-bottom:34px">Нажми, чтобы добавить фото</span>`}${plate(p)}<input type="file" accept="image/*" data-i="photo" data-p="${p}" hidden></label>
  <div class="row" style="flex-wrap:nowrap">${m ? '' : h`<div class="ring ${sc.tone}" style="--v:${sc.v}"><i>${sc.v}</i></div>`}<div class="grow"><b style="font-size:21px">${L.title(r)}</b><div class="mut">${[tr(g('ramat_gimur')), tr(g('tzeva_rechev')), tr(g('sug_delek_nm')), { 1: 'автомат', 0: 'механика' }[r.model?.automatic_ind]].filter(Boolean).join(' · ')}</div>${m ? '' : h`<b class="${sc.tone}">${sc.text}</b>`}</div></div>
  <div class="tiles"><div class="tile">Цена<b>${rf ? num(rf[0]) + ' ₪' : '—'}</b>${rf ? rf[1] : 'узнай ниже'}</div><div class="tile">Пробег<b>${kmv ? kmv >= 1000 ? Math.floor(kmv / 1000) + ' т.км' : kmv + ' км' : '—'}</b>${py ? (py / 1000).toFixed(1) + ' т.км в год' : kmv ? 'меньше года' : L.noTestYet(r) ? 'теста не было' : 'нет в базе'}</div><div class="tile">Рук<b>${hn || '—'}</b>${!hn ? 'нет в базе' : dl ? `+${dl} перекуп.` : hn === 1 ? 'один хозяин' : 'владельцев'}</div></div>
  ${m ? todoCard(m) : sc.pros.length + sc.cons.length + sc.unknown.length ? h`<div class="card">${sc.pros.map(x => h`<div class="fl ok"><b>+</b>${x}</div>`)}${sc.cons.map(x => h`<div class="fl bad"><b>–</b>${x}</div>`)}${sc.unknown.length ? h`<div class="fl warn"><b>?</b>Неизвестно: ${sc.unknown.join(', ')}</div>` : ''}</div>` : ''}
  ${m && (!kmv || !hn) ? h`<div class="card"><h2>Впиши свои данные</h2><p class="mut sm">В базе Минтранса этого нет${+c.shnat_yitzur <= 2016 ? ': машина вышла на дорогу до 2017 года' : ''}.</p>${ownForm}</div>` : ''}
  ${sec('⚠️', 'На что обратить внимание', w || (unk.length ? 'мало данных' : 'чисто'), h`${fl.map(flagRow)}${r.recalls.length ? h`<h3>Невыполненные отзывы завода</h3>${r.recalls.map(x => h`<p>• ${tr(s(x, 'SUG_TAKALA'))} (${dmy(s(x, 'TAARICH_PTICHA'))})<br><span class="mut sm" dir="auto">${s(x, 'TEUR_TAKALA')}</span></p>`)}<p class="mut sm">Чинят бесплатно у официального импортёра. Описание на иврите.</p>` : ''}`, bad ? 'bad' : w || unk.length ? 'warn' : 'ok')}
  ${sec('💰', 'Цена', rf ? num(rf[0]) + ' ₪' : '', h`<h3 style="margin-top:0">Леви Ицхак</h3>
    ${lv ? h`<p><b style="font-size:24px;color:var(--accent)">${num(lv.price)} ₪</b><br><span class="mut sm">${lv.base && lv.base !== lv.price ? `базовая ${num(lv.base)} ₪ · ` : ''}записано ${new Date(lv.t).toLocaleDateString('ru')}</span></p>` : ''}
    <p class="mut">1. Нажми кнопку: номер скопируется и откроется страница приложения Леви Ицхака. Дальше «Открыть», вставь номер${kmv ? `, пробег ${num(kmv)}` : ''}${hn ? `, рук ${hn}` : ''}.<br>2. Сделай скриншот с ценой и вернись сюда.</p>
    <button data-a="levi" data-p="${p}" style="width:100%">Открыть Леви с номером</button>
    <label class="btn ghost" style="display:flex;color:var(--text);font-size:16px;margin-top:8px">🖼 Цена со скриншота<input type="file" accept="image/*" data-i="levi" data-p="${p}" hidden></label><div data-out="levi"></div>
    <form class="row" data-f="levi" data-p="${p}" style="align-items:end;flex-wrap:nowrap;margin-top:8px"><label>или впиши цену сам, ₪<input name="v" inputmode="numeric" value="${lv?.price || ''}"></label><button>Сохранить</button></form>
    <h3>Оценка Claude</h3>${a ? h`<p><b style="font-size:20px">≈ ${num(a.mid)} ₪</b><br>вилка ${num(a.low)} – ${num(a.high)} ₪</p><p class="mut">${a.note}</p>${lv && Math.abs(a.mid - lv.price) / lv.price > .2 ? h`<p class="warn">Сильно расходится с Леви Ицхаком. Ориентируйся на Леви.</p>` : ''}` : ''}
    <div data-out="ai">${key() ? h`<button class="ghost" data-a="ai" data-p="${p}">${a ? 'Обновить' : 'Оценить'}</button>` : h`<p class="mut">Нужен ключ Claude, его вставляют в <a href="#/settings">настройках</a>.</p>`}</div>
    ${r.prices.length ? kv(`Новая в ${g('shnat_yitzur')}`, Math.min(...r.prices) === Math.max(...r.prices) ? num(r.prices[0]) + ' ₪' : `${num(Math.min(...r.prices))} – ${num(Math.max(...r.prices))} ₪`) : ''}`)}
  ${sec('🛠', 'Пробег, тест, лицензия', kmv ? Math.floor(kmv / 1000) + ' т.км' : '', h`${kv('Пробег', kmv ? `${num(kmv)} км (${L.kmSource(r, m, o)})` : L.noTestYet(r) ? 'техосмотра ещё не было' : 'нет данных')}${kv('В среднем за год', py ? num(py) + ' км' : '')}<div id="kmnote"></div>${m || !Number(r.history?.kilometer_test_aharon) ? ownForm : ''}<div id="kmh"></div>
    ${kv('Последний тест', L.noTestYet(r) ? 'ещё не было' : dmy(g('mivchan_acharon_dt')))}${kv('Лицензия до', dmy(g('tokef_dt')))}${f ? h`${kv('Агра в год', `${num(f.annual)} + радио ${L.RADIO} = ${num(f.total)} ₪`)}<p class="mut sm">Агра — ежегодная плата за лицензию. Таблица Минтранса с 01.04.2026${f.outdated ? ', могла обновиться' : ''}.</p>` : ''}${kv('Шины', [...new Set([g('zmig_kidmi'), g('zmig_ahori')].filter(Boolean))].join(' / '))}${kv('Фаркоп', tr(s(r.extra, 'grira_nm')))}`)}
  ${sec('👥', 'Владельцы', hn ? `рук: ${hn}` : '', r.owners.length ? h`${r.owners.map(([d, t]) => { const dt = `${String(d % 100).padStart(2, '0')}.${Math.floor(d / 100)}`; return t === 'סוחר' ? kv('с ' + dt, 'перекупщик') : kv(`${++n}. с ${dt}`, tr(t)); })}${dl ? h`<p class="mut sm">Перекупщик рукой не считается: машина у него стоит на продаже.</p>` : ''}` : h`<p class="mut">${hn ? `Вписано тобой: ${hn}.` : 'Нет данных: база есть только для машин с 2017 года.'}</p>`)}
  ${sec('🚗', 'Машина и оснащение', tr(g('ramat_gimur')), h`${kv('Марка', L.make(r))}${kv('Сборка', L.country(r))}${kv('Модель', [...new Set([g('kinuy_mishari'), g('degem_nm')].filter(Boolean))].join(' · '))}${kv('На дороге с', dmy(s(r.history, 'rishum_rishon_dt')) || g('moed_aliya_lakvish'))}${kv('Кузов', tr(M('merkav')))}${kv('Владение сейчас', tr(g('baalut')))}${kv('VIN', g('misgeret') || g('shilda'))}${kv('Объём', +M('nefah_manoa') ? M('nefah_manoa') + ' см³' : '')}${kv('Мощность', +M('koah_sus') ? M('koah_sus') + ' л.с.' : '')}${kv('Двигатель', g('degem_manoa'))}${kv('Подушек', +M('mispar_kariot_avir') || '')}${kv('Безопасность', M('ramat_eivzur_betihuty') ? M('ramat_eivzur_betihuty') + ' из 8' : '')}${eq.map(([t, it]) => h`<h3>${t}</h3>${it.map(([x, y]) => h`<div class="fl ${y ? '' : 'mut'}"><b class="${y ? 'ok' : 'bad'}">${y ? '✓' : '✗'}</b>${x}</div>`)}`)}`)}
  <details data-k="Спрос" data-lazy="demand"><summary>📈 Спрос на модель<span></span></summary><div>${busy('Считаю по реестру…')}</div></details>
  <p class="mut sm" style="text-align:center">Источник: открытые базы Минтранса (data.gov.il). Имени владельца там нет.</p>`;
}
function todoCard(m) {
  const ds = dues(m), t = L.todo(m, ds), urgent = t.filter(x => x.l);
  return h`<div class="card"><h2>${urgent.length ? 'Пора сделать' : '✅ Срочного нет'}</h2>${!urgent.length && ds[0] ? h`<p>Ближайшее: ${ds[0].title.toLowerCase()}, ${dmy(ds[0].date)} — ${L.left(L.daysTo(ds[0].date))}</p>` : ''}${t.map(x => x.l ? flagRow(x) : h`<div class="fl mut"><i>✏️</i>${x.t}</div>`)}<a class="btn" style="margin-top:8px" href="#/my/${m.plate}">Сроки и оплата</a></div>`;
}

function myList() {
  const ms = store.get('mine', []);
  return h`${head('Моя машина')}${ms.length ? ms.map(m => h`<a class="li" href="#/my/${m.plate}">${ph(m.plate)}<span class="grow"><b>${m.title}</b><br>${plate(m.plate)}</span><span class="mut">›</span></a>`) : h`<div class="card"><p>Найди свою машину по номеру и нажми «Это моя». Здесь появятся сроки лицензии, теста, страховки и ТО.</p><a class="btn" href="#/">Найти машину</a></div>`}`;
}
function myView(p, state = '') {
  const m = mine(p); if (!m) return h`${head('Моя машина', 1)}<div class="card">Эта машина больше не отмечена как твоя.</div>`;
  const by = Object.fromEntries(dues(m).map(d => [d.kind, d])), o = kmOwn(p);
  const due = d => { const n = L.daysTo(d.date); return h`<div class="row"><div class="grow"><b style="font-size:20px">до ${dmy(d.date)}</b><br><b class="${n <= 14 ? 'bad' : n <= 60 ? 'warn' : 'ok'}">${L.left(n)}</b></div>${n >= 0 ? h`<button class="link" data-a="cal" data-p="${p}" data-kind="${d.kind}">В календарь</button>` : ''}</div>`; };
  const lic = by.license, ln = lic && L.daysTo(lic.date), from = lic && L.addDays(lic.date, -60);
  return h`${head('Моя машина', 1, h`<a class="btn link" href="#/car/${p}">Карточка</a>`)}<div class="row">${plate(p)}<b class="grow">${m.title}</b></div>
  <div class="card"><h2>📄 Лицензия и тест</h2>${lic ? h`${due(lic)}${kv('Агра в год', m.fee ? num(m.fee) + ' ₪' : '')}<p class="mut">${ln < 0 ? 'Не езди, пока не оформишь: штраф, и страховка может не сработать. Оплати агру, потом тест. Чтобы доехать до теста, спроси в Минтрансе продление на 48 часов.' : ln > 60 ? `Платить и делать тест можно с ${dmy(from)} — не раньше чем за 60 дней.` : 'Уже можно. Сначала оплати агру, потом запишись на тест; нужна действующая страховка.'}</p>` : h`<p class="mut">В реестре нет даты лицензии.</p>`}<div class="row"><a class="btn ghost" target="_blank" rel="noopener" href="https://www.gov.il/he/service/car_licence_renewal">Оплатить</a><a class="btn ghost" target="_blank" rel="noopener" href="https://www.gov.il/he/service/vehicle_authorized_licensing_agency">Где пройти тест</a></div></div>
  <div class="card"><h2>🏭 Отзывы завода</h2>${m.recalls?.length ? h`${m.recalls.map(x => h`<div class="warn">• ${tr(x)}</div>`)}<p class="mut sm">Чинят бесплатно у официального импортёра.</p>` : m.recallsKnown ? h`<span class="ok">Невыполненных нет ✓</span>` : h`<span class="mut">База не ответила, проверю позже</span>`}</div>
  <div class="card"><h2>🛡 Страховка</h2>${by.insurance ? due(by.insurance) : ''}<label>Действует до<input type="date" data-m="insurance" data-p="${p}" value="${m.insurance || ''}"></label></div>
  <div class="card"><h2>🏁 Пробег сейчас</h2><form class="row" data-f="own" data-p="${p}" style="align-items:end;flex-wrap:nowrap"><label>Пробег, км<input name="km" inputmode="numeric" value="${o?.km || ''}"></label><button>Сохранить</button></form>${o ? h`<p class="mut sm">Вписано ${dmy(o.date)}</p>` : ''}</div>
  <div class="card"><h2>🔧 ТО</h2>${by.service ? due(by.service) : h`<p class="mut">Впиши последнее ТО — посчитаю следующее.</p>`}<div class="row" style="flex-wrap:nowrap;align-items:end"><label>Последнее<input type="date" data-m="serviceDate" data-p="${p}" value="${m.serviceDate || ''}"></label><label>На пробеге<input inputmode="numeric" data-m="serviceKm" data-p="${p}" value="${m.serviceKm || ''}"></label></div><div class="row" style="flex-wrap:nowrap;align-items:end;margin-top:8px"><label>Каждые, км<input inputmode="numeric" data-m="everyKm" data-p="${p}" value="${m.everyKm || ''}"></label><label>Месяцев<input inputmode="numeric" data-m="everyMonths" data-p="${p}" value="${m.everyMonths || ''}"></label></div></div>
  <div class="card"><p class="mut">${state || (m.checked ? 'Сверено с Минтрансом ' + new Date(m.checked).toLocaleString('ru', { dateStyle: 'short', timeStyle: 'short' }) : 'Ещё не сверено')}</p><p class="mut sm">Веб-версия сама не напоминает, поэтому добавь сроки в календарь: он напомнит за 30, 7 и 1 день.</p><button class="link" data-a="sync" data-p="${p}">Сверить сейчас</button><button class="link mut" data-a="unmine" data-p="${p}">Это больше не моя машина</button></div>`;
}

function help() {
  const tow = store.get('tow', '');
  const r = (i, t, d, n, sos) => h`<div class="help"><i>${i}</i><span><b>${t}</b><br><span class="mut sm">${d}</span></span><a class="btn ${sos ? 'sos' : ''}" href="tel:${n}">${n}</a></div>`;
  const map = q => 'https://www.google.com/maps/search/?api=1&query=' + encodeURIComponent(q);
  return h`${head('Помощь на дороге')}<div class="warn">Сначала безопасность: аварийка, жилет, все выходят за отбойник.</div>
  <div class="card"><h2>Экстренные</h2>${r('🚓', 'Полиция', 'Авария или опасность на дороге', '100', 1)}${r('🚑', 'Скорая (МАДА)', 'Есть пострадавшие', '101', 1)}${r('🚒', 'Пожарные', 'Огонь или человек зажат в машине', '102', 1)}</div>
  <div class="card"><h2>Застрял в дороге</h2>${r('🤝', 'Едидим (ידידים)', 'Бесплатно: прокол, аккумулятор, топливо, закрытая машина. Не работают в шаббат и праздники', '1230')}<a class="btn link" target="_blank" rel="noopener" href="https://wa.me/972772021230">Написать им в WhatsApp</a>${r('🛣', 'Нетивей Исраэль', 'Помощь на междугородних дорогах, круглосуточно', '*2120')}${r('6️⃣', 'Шоссе 6', 'Диспетчерская платного шоссе', '*6116')}</div>
  <div class="card"><h2>Мой эвакуатор</h2>${tow ? r('🚛', 'По страховке', 'Номер из твоего полиса', tow) : ''}<form class="row" data-f="tow" style="align-items:end;flex-wrap:nowrap"><label>Телефон из полиса (שירותי דרך וגרירה)<input name="v" type="tel" value="${tow}"></label><button>Сохранить</button></form></div>
  <div class="card"><h2>Рядом</h2><div class="row"><a class="btn ghost" target="_blank" rel="noopener" href="${map('מוסך')}">🔧 Автосервис</a><a class="btn ghost" target="_blank" rel="noopener" href="${map("פנצ'ריה")}">🔩 Шиномонтаж</a></div></div>`;
}

function settings() {
  return h`${head('Настройки')}
  <div class="card"><h2>Ключ Claude (не обязательно)</h2><p class="mut">Нужен, чтобы читать номер с фото, цену со скриншота Леви Ицхака и делать оценку цены. Всё остальное работает без него.</p><form data-f="key"><label>Ключ (sk-ant-…)<input name="v" type="password" autocomplete="off" value="${key()}"></label><button style="margin-top:8px">Сохранить и проверить</button></form><p id="kst" class="mut"></p><p class="mut sm">Хранится только в этом браузере и уходит только в Claude. Каждый запрос платный, списывается с твоего ключа. Друзьям свой ключ не давай.</p></div>
  <div class="card"><h2>Мой пробег в год</h2><label>Км в год, для расчёта ТО<input inputmode="numeric" data-peryear value="${perYear()}"></label></div>
  <div class="card"><h2>О приложении</h2><p class="mut">Источники: открытые базы Минтранса Израиля (data.gov.il). Твои машины и записи хранятся только в этом браузере. Если очистить данные сайта, они пропадут.</p><p class="mut sm">Веб-версия 1.0 · Printix Lab</p></div>`;
}

const cmpSel = new Set();
function comparePick() {
  const hist = store.get('hist', []);
  return h`${head('Сравнить', 1)}<p class="mut">Выбери 2–3 машины</p>${hist.map(x => h`<label class="li" style="font-size:16px;color:var(--text)"><input type="checkbox" data-cmp="${x.p}" ${cmpSel.has(x.p) ? raw('checked') : ''} style="width:24px;min-height:24px;flex:none;margin:0"><span class="grow">${x.t}<br><span class="mut sm">${L.pretty(x.p)}</span></span></label>`)}<button data-a="cmp" ${cmpSel.size < 2 ? raw('disabled') : ''}>Сравнить</button>`;
}
function compareView(rs) {
  const x = rs.filter(r => r.car), o = p => [mine(p), kmOwn(p)];
  const rows = [['Оценка', r => L.score(r, ...o(r.plate)).v, 1], ['Год', r => +r.car.shnat_yitzur, 1], ['Пробег, км', r => L.km(r, ...o(r.plate)), -1], ['Км в год', r => Math.round(L.kmPerYear(r, ...o(r.plate)) || 0) || null, -1], ['Рук', r => L.hands(r, mine(r.plate)) || null, -1], ['Цена, ₪', r => ref(r.plate)?.[0], -1], ['Агра, ₪', r => L.fee(r)?.total, -1], ['Л.с.', r => +s(r.model, 'koah_sus') || null, 1], ['Подушек', r => +s(r.model, 'mispar_kariot_avir') || null, 1], ['Безопасность', r => +s(r.model, 'ramat_eivzur_betihuty') || null, 1]];
  return h`${head('Сравнение', 1)}<div class="card scroll"><table><tr><th></th>${x.map(r => h`<th><a href="#/car/${r.plate}">${L.title(r)}</a></th>`)}</tr>${rows.map(([t, f, dir]) => { const v = x.map(f), k = v.filter(y => y != null), best = k.length > 1 && new Set(k).size > 1 ? (dir > 0 ? Math.max(...k) : Math.min(...k)) : null; return h`<tr><td class="mut">${t}</td>${v.map(y => h`<td class="${y != null && y === best ? 'ok' : ''}">${y == null ? '—' : t === 'Год' ? y : num(y)}</td>`)}</tr>`; })}<tr><td class="mut">Минусы</td>${x.map(r => h`<td>${L.score(r, ...o(r.plate)).cons.join('; ') || 'нет'}</td>`)}</tr></table></div><p class="mut sm">Зелёным отмечено лучшее. «Рук» и «Пробег» без данных стоит спросить у продавца.</p>`;
}

// ---------- рынок ----------
const mk = { tab: 'israel', year: null, q: '', pq: '', max: '', imp: '', n: 40 };
const bars = (list, unit = '') => { const mx = Math.max(...list.map(x => x[1])); return list.map(([t, v, href, tone]) => h`<${raw(href ? 'a' : 'div')} class="bar" ${href ? h`href="${href}"` : ''}><span>${t}</span><i style="width:${Math.max(1, v / mx * 100)}%;${tone ? `background:${tone}` : ''}"></i><em>${num(v)}${unit}</em></${raw(href ? 'a' : 'div')}>`); };
const mlink = k => '#/model/' + encodeURIComponent(k);
const FU = [['petrol', 'бензин', '#FFC400'], ['hybrid', 'гибрид', '#5AA9FF'], ['ev', 'электро', '#4CD27A'], ['diesel', 'дизель', '#8A9BAD'], ['lpg', 'газ', '#B07CFF'], ['other', 'другое', '#5b6570']];
const tabs = () => h`<div class="tabs">${[['israel', 'Израиль'], ['price', 'Прайс новых']].map(([k, t]) => h`<button data-a="mtab" data-v="${k}" aria-pressed="${mk.tab === k}">${t}</button>`)}</div>`;
function marketView(d) {
  const ys = Object.keys(d.top).sort().reverse(), y = mk.year && d.top[mk.year] ? mk.year : ys[0], tot = {};
  for (const b in d.brands) { const n = d.brands[b][y]; if (n) tot[L.origin(b)] = (tot[L.origin(b)] || 0) + n; }
  const sum = Object.values(tot).reduce((a, b) => a + b, 0) || 1, fy = Object.keys(d.fuel).filter(k => k >= 2014).sort().reverse();
  const sv = Object.entries(d.models).filter(([, m]) => m.surv && m.surv[0] + m.surv[1] >= 1000).map(([k, m]) => [k, m.surv[0] * 100 / (m.surv[0] + m.surv[1])]).sort((a, b) => b[1] - a[1]);
  return h`${head('Рынок')}${tabs()}<div class="card"><h2>Найти модель</h2><input data-mq type="search" placeholder="Например, Elantra" value="${mk.q}" aria-label="Модель"><div id="mres">${modelSearch(d)}</div></div>
  <div class="card"><div class="row"><h2 class="grow" style="margin:0">Топ моделей по году выпуска</h2><select data-year aria-label="Год" style="width:100px">${ys.map(x => h`<option ${x === y ? raw('selected') : ''}>${x}</option>`)}</select></div>${bars(d.top[y].map(([k, n]) => [L.modelName(d, k), n, mlink(k)]))}<p class="mut sm">Сколько таких машин ${y} года сейчас ездит.</p></div>
  <div class="card"><h2>Откуда машины ${y} года</h2>${bars(Object.entries(tot).sort((a, b) => b[1] - a[1]).map(([k, n]) => [k, n * 100 / sum]), ' %')}<p class="mut sm">По стране бренда, не сборки.</p></div>
  <div class="card"><h2>На чём ездят, по году выпуска</h2><div class="row sm">${FU.slice(0, 4).map(([, t, c]) => h`<span><b style="color:${c}">■</b> ${t}</span>`)}</div>${fy.map(k => { const f = d.fuel[k], t = Object.values(f).reduce((a, b) => a + b, 0); return h`<div class="bar" style="grid-template-columns:40px 1fr auto"><span>${k}</span><div class="stack">${FU.map(([q, , c]) => f[q] ? h`<i style="width:${f[q] * 100 / t}%;background:${c}"></i>` : '')}</div><em>электро ${Math.round((f.ev || 0) * 100 / t)} %</em></div>`; })}</div>
  <div class="card"><h2>Кто живёт дольше</h2><p class="mut sm">Сколько процентов машин ${d.surv_years[0]}–${d.surv_years[1]} годов выпуска ещё на дорогах.</p>${bars(sv.slice(0, 10).map(([k, v]) => [L.modelName(d, k), v, mlink(k), 'var(--ok)']), ' %')}<h3>Реже всего доживают</h3>${bars(sv.slice(-7).reverse().map(([k, v]) => [L.modelName(d, k), v, mlink(k), 'var(--bad)']), ' %')}</div>
  <p class="mut sm" style="text-align:center">Всего активных машин: ${num(d.total_active)}. Данные на ${dmy(d.generated)}.</p>`;
}
function modelSearch(d) {
  const q = mk.q.trim().toUpperCase(); if (q.length < 2) return '';
  const k = Object.keys(d.models).filter(x => q.split(/\s+/).every(w => (L.modelName(d, x) + ' ' + x).toUpperCase().includes(w))).sort((a, b) => d.models[b].n - d.models[a].n).slice(0, 12);
  return k.length ? k.map(x => h`<a class="bar" style="grid-template-columns:1fr auto;min-height:44px" href="${mlink(x)}"><span>${L.modelName(d, x)}</span><em>${num(d.models[x].n)} на дорогах ›</em></a>`) : h`<p class="mut">Не нашёл такую модель.</p>`;
}
function modelView(d, k) {
  const m = d.models[k]; if (!m) return h`${head('Модель', 1)}<div class="card">Нет данных по этой модели.</div>`;
  const y = Object.entries(m.y || {}).filter(([a]) => a >= 2008).reverse(), sv = m.surv && m.surv[0] + m.surv[1] >= 100 ? m.surv[0] * 100 / (m.surv[0] + m.surv[1]) : null, ls = m.lease && m.lease[1] ? m.lease[0] * 100 / m.lease[1] : null;
  return h`${head(L.modelName(d, k), 1)}<div class="card">${kv('На дорогах', num(m.n))}${kv('Средний пробег', m.km ? `${num(m.km[2])} км в год` : '')}${kv('Обычно', m.km ? `${num(m.km[1])}–${num(m.km[3])} км в год` : '')}${kv('Были в лизинге или прокате', ls == null ? '' : Math.round(ls) + ' %')}${kv(`Дожили с ${d.surv_years[0]}–${d.surv_years[1]}`, sv == null ? '' : Math.round(sv) + ' %')}${kv('С невыполненным отзывом', m.rc_cars ? num(m.rc_cars) + ' машин' : '')}</div>
  ${m.price && Object.keys(m.price).length ? h`<div class="card"><h2>Цена новой по годам</h2>${bars(Object.entries(m.price).reverse().map(([a, p]) => [a, p[0]]), ' ₪')}<p class="mut sm">Самая дешёвая комплектация у импортёра.</p></div>` : ''}
  ${y.length ? h`<div class="card"><h2>Сколько ездит, по году выпуска</h2>${bars(y)}</div>` : ''}`;
}
function priceRows(pl, hs) {
  const q = mk.pq.trim().toUpperCase().split(/\s+/).filter(Boolean), g = {};
  for (const r of pl.rows) {
    if (r[16] || (mk.max && r[4] > mk.max) || (mk.imp === 'main' && !r[6]) || (mk.imp === 'par' && r[6])) continue;
    const t = r[2].toUpperCase().startsWith(r[0].toUpperCase()) ? r[2] : r[0] + ' ' + r[2]; if (!q.every(w => t.toUpperCase().includes(w))) continue;
    (g[r[0] + '|' + r[1]] ??= { t, r: [] }).r.push(r);
  }
  const l = Object.values(g).map(x => ({ ...x, min: Math.min(...x.r.map(r => r[4])) })).sort((a, b) => a.min - b.min);
  const chg = r => { const c = hs.rows[r[14]]; return c?.length > 1 ? [c.at(-2)[1], c.at(-1)[1], c.at(-1)[0]] : null; };
  return h`<p class="mut">Моделей: ${l.length}</p>${l.slice(0, mk.n).map(x => h`<details><summary>${x.t}<span style="color:var(--text)">от ${num(x.min)} ₪</span></summary><div>${x.r.sort((a, b) => a[4] - b[4]).slice(0, 40).map(r => { const c = chg(r); return h`<p><b>${num(r[4])} ₪</b> · ${tr(r[7])} · ${r[3]}<br><span class="mut sm">${[tr(r[8]), r[10] ? r[10] + ' л.с.' : '', r[11] ? r[11] + ' мест' : ''].filter(Boolean).join(' · ')}<br><span class="${r[6] ? '' : 'warn'}">${r[6] ? 'официальный импортёр' : 'параллельный импорт'}</span></span>${c ? h`<br><span class="sm ${c[1] < c[0] ? 'ok' : 'bad'}">${c[1] < c[0] ? '↓ подешевела' : '↑ подорожала'}: было ${num(c[0])} ₪</span>` : ''}</p>`; })}</div></details>`)}${l.length > mk.n ? h`<button class="ghost" data-a="more">Показать ещё</button>` : ''}`;
}
const priceView = (pl, hs) => h`${head('Рынок')}${tabs()}<div class="card"><h2>Официальные цены новых машин</h2><input data-pq type="search" placeholder="Марка или модель" value="${mk.pq}" aria-label="Марка или модель"><div class="row" style="flex-wrap:nowrap;margin-top:8px"><label>Цена до, ₪<input inputmode="numeric" data-pmax value="${mk.max}"></label><label>Кто ввозит<select data-pimp>${[['', 'все'], ['main', 'официальный'], ['par', 'параллельный']].map(([v, t]) => h`<option value="${v}" ${mk.imp === v ? raw('selected') : ''}>${t}</option>`)}</select></label></div><p class="mut sm" style="margin-top:8px">Прайс Минтранса на ${dmy(pl.generated)}. У дилера может быть скидка, доставка и оформление отдельно.</p></div><div id="pl" style="display:grid;gap:8px">${priceRows(pl, hs)}</div>`;

// ---------- переходы ----------
const NAV = [['', '🔎', 'Проверка'], ['market', '📊', 'Рынок'], ['my', '🚗', 'Моя'], ['help', '🆘', 'Помощь'], ['settings', '⚙️', 'Настройки']];
let turn = 0, depth = 0, cur = null;
const paint = v => { app.innerHTML = val(v); };
function repaintCar(r) { // не сворачиваем открытые разделы и не прыгаем
  const open = [...app.querySelectorAll('details[open]')].map(d => d.dataset.k), y = scrollY; paint(carView(r));
  app.querySelectorAll('details').forEach(d => { if (open.includes(d.dataset.k)) d.open = true; }); scrollTo(0, y); after(r);
}
async function route() {
  const my = ++turn, [sec0 = '', arg = ''] = location.hash.replace(/^#\/?/, '').split('/'), a = decodeURIComponent(arg); cur = null;
  const top = sec0 === 'car' || sec0 === 'compare' ? '' : sec0 === 'model' ? 'market' : sec0;
  $('#nav').innerHTML = NAV.map(([k, i, t]) => val(h`<a href="#/${k}" ${k === top ? raw('aria-current="page"') : ''}><i aria-hidden="true">${i}</i>${t}</a>`)).join('');
  const show = v => { if (my === turn) { paint(v); return true; } };
  const fail = (t, e) => show(h`${head(t, 1)}<div class="card"><p class="bad">Не получилось загрузить: ${e.message === 'Failed to fetch' || e.message === 'Load failed' ? 'нет связи' : e.message}.</p><button data-a="retry">Повторить</button></div>`);
  if (sec0 === 'car' && L.validPlate(a)) {
    const p = L.clean(a); show(h`${head('Проверка', 1)}<div>${plate(p)}</div>${busy('Ищу в базах Минтранса…')}`);
    try { const r = await L.lookup(p); if (my !== turn) return; if (mine(p)) setMine(p, merge(mine(p), r)); remember(r); cur = r; paint(carView(r)); after(r); } catch (e) { fail('Проверка', e); }
  } else if (sec0 === 'my' && a) {
    show(myView(a)); const m = mine(a); if (m && Date.now() - (m.checked || 0) > 6 * 36e5) sync(a, my);
  } else if (sec0 === 'my') show(myList());
  else if (sec0 === 'help') show(help());
  else if (sec0 === 'settings') show(settings());
  else if (sec0 === 'compare' && a) {
    show(h`${head('Сравнение', 1)}${busy('Загружаю машины…')}`);
    try { show(compareView(await Promise.all(a.split(',').filter(L.validPlate).slice(0, 3).map(p => L.lookup(p))))); } catch (e) { fail('Сравнение', e); }
  } else if (sec0 === 'compare') show(comparePick());
  else if (sec0 === 'market' || sec0 === 'model') {
    if (!cache['market.json'] || mk.tab === 'price') show(h`${head('Рынок', sec0 === 'model')}${busy('Загружаю данные…')}`);
    try {
      if (sec0 === 'market' && mk.tab === 'price') { const [p, q] = await Promise.all([load('pricelist.json'), load('pricehist.json')]); show(priceView(p, q)); }
      else { const d = await load('market.json'); show(sec0 === 'model' ? modelView(d, a) : marketView(d)); }
    } catch (e) { fail('Рынок', e); }
  } else show(home());
}
async function sync(p, my = turn) {
  if (my === turn) paint(myView(p, 'Сверяю с Минтрансом…'));
  let st = ''; try { const r = await L.lookup(p, true); if (mine(p)) setMine(p, merge(mine(p), r)); } catch { st = 'Минтранс не ответил, данные прежние'; }
  if (my === turn && !app.contains(document.activeElement?.closest?.('input'))) paint(myView(p, st));
}
async function after(r) { // то, что догружается: обычный пробег модели и история пробега
  if (!r.car) return;
  const my = turn, m = mine(r.plate), o = kmOwn(r.plate), py = L.kmPerYear(r, m, o);
  load('market.json').then(d => { const k = L.marketModel(d, r), e = $('#kmnote'); if (my !== turn || !k || !e) return; const mm = d.models[k], q = py && L.kmPercent(mm.km, py); e.innerHTML = val(h`${mm.km ? h`<p class="mut sm">Обычно у этой модели ${num(mm.km[1])}–${num(mm.km[3])} км в год.${q ? ` У ${q} % таких машин пробег меньше.` : ''}</p>` : ''}<p class="sm"><a href="${mlink(k)}">Всё о модели на рынке</a></p>`); }).catch(() => {});
  try {
    const f = await fetch(`data/kmh-${String(Number(r.plate) % 64).padStart(2, '0')}.csv.gz`); if (!f.ok || !globalThis.DecompressionStream) return;
    const t = await new Response(f.body.pipeThrough(new DecompressionStream('gzip'))).text(), pre = Number(r.plate) + ',';
    const l = t.split('\n').filter(x => x.startsWith(pre)).map(x => x.trim().split(',')).map(x => [x[1], +x[2]]).sort((a, b) => a[0] < b[0] ? -1 : 1), e = $('#kmh');
    if (my !== turn || !e || l.length < 2) return;
    e.innerHTML = val(h`<h3>История по техосмотрам</h3>${l.map(([d, k], i) => h`<div class="kv ${i && k < l[i - 1][1] - 500 ? 'bad' : ''}"><span>${d.slice(6)}.${d.slice(4, 6)}.${d.slice(0, 4)}</span><span>${num(k)} км${i && k < l[i - 1][1] - 500 ? ' — меньше, чем раньше. Возможно, скручен' : ''}</span></div>`)}`);
  } catch { /* истории нет — не страшно */ }
}
async function demand(r, box) {
  const name = s(r.car, 'kinuy_mishari'); if (!name) { box.textContent = 'Нет названия модели.'; return; }
  const k = name.length >= 4 && /\p{L}/u.test(name) ? { kinuy_mishari: name } : { kinuy_mishari: name, tozeret_cd: +r.car.tozeret_cd };
  try {
    const own = ['פרטי', 'השכרה', 'ליסינג', 'החכר', 'חברה'];
    const [all, dead, ...o] = await Promise.all([L.search(L.RES.ACTIVE, k, 0), L.search(L.RES.CANCELLED, k, 0), ...own.map(b => L.search(L.RES.ACTIVE, { ...k, baalut: b }, 0))]);
    box.innerHTML = val(h`${kv('На дорогах', num(all))}${kv('Снято навсегда', num(dead))}${kv('Частные', all ? Math.round(o[0] * 100 / all) + ' %' : '')}${kv('Лизинг, прокат, фирмы', all ? Math.round((o[1] + o[2] + o[3] + o[4]) * 100 / all) + ' %' : '')}<p>${all > 30000 ? 'Очень популярная: продать будет легко.' : all > 10000 ? 'Популярная.' : all > 2000 ? 'Средняя популярность.' : 'Редкая: покупателя придётся поискать, запчасти могут быть дороже.'}</p>`);
  } catch { box.innerHTML = val(h`<p class="bad">База не ответила. Закрой раздел и открой ещё раз.</p>`); return false; }
}

// ---------- действия ----------
const act = {
  back() { if (depth > 1) history.back(); else location.hash = '#/'; },
  retry: route, tip() { store.set('tip', 1); route(); },
  del(e) { const p = e.dataset.p; store.set('hist', store.get('hist', []).filter(x => x.p !== p)); route(); toast('Удалено из списка'); },
  mine(e) { const p = e.dataset.p; if (!cur) return; if (!mine(p)) store.set('mine', [...store.get('mine', []), merge({ plate: p, title: '', license: '', fee: 0, recalls: [], insurance: '', serviceDate: '', serviceKm: 0, everyKm: 15000, everyMonths: 12, hands: 0 }, cur)]); remember(cur); location.hash = '#/my/' + p; },
  unmine(e) { store.set('mine', store.get('mine', []).filter(m => m.plate !== e.dataset.p)); location.hash = '#/my'; },
  sync(e) { sync(e.dataset.p); },
  async levi(e) { const p = e.dataset.p, c = copy(p); window.open(LEVI_URL, '_blank', 'noopener'); toast(await c ? `Номер ${L.pretty(p)} скопирован` : 'Номер не скопировался, введи вручную'); },
  async ai(e) { const p = e.dataset.p, out = e.parentElement, my = turn; out.innerHTML = val(busy('Claude смотрит рынок, до минуты…')); try { store.set('ai_' + p, await aiPrice(cur)); if (my === turn) repaintCar(cur); } catch (x) { if (my === turn) out.innerHTML = val(h`<p class="bad">Не получилось: ${x.message}</p><button class="ghost" data-a="ai" data-p="${p}">Повторить</button>`); } },
  async cal(e) {
    const m = mine(e.dataset.p), d = dues(m).find(x => x.kind === e.dataset.kind); if (!d) return;
    const text = d.kind === 'license' ? 'Сначала оплатить агру, потом пройти тест. Можно не раньше чем за 60 дней.' : '';
    const f = new File([L.ics(`${d.title}: ${m.title}`, d.date, text, m.plate)], 'srok.ics', { type: 'text/calendar' });
    const a = document.createElement('a'); a.href = URL.createObjectURL(f); a.download = f.name; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 6e4); toast('Открой файл и нажми «Добавить»');
  },
  mtab(e) { mk.tab = e.dataset.v; route(); },
  async more() { mk.n += 40; redoPrice(); },
  cmp() { location.hash = '#/compare/' + [...cmpSel].join(','); },
};
async function redoPrice() { const [p, q] = await Promise.all([load('pricelist.json'), load('pricehist.json')]); const e = $('#pl'); if (e) e.innerHTML = val(priceRows(p, q)); }
document.addEventListener('click', e => { const b = e.target.closest('[data-a]'); if (b) act[b.dataset.a]?.(b); });
document.addEventListener('submit', async e => {
  const f = e.target, k = f.dataset.f; if (!k) return; e.preventDefault(); document.activeElement?.blur?.(); const v = new FormData(f), p = f.dataset.p, int = n => +L.clean(v.get(n)) || 0;
  if (k === 'find') { const x = L.clean(v.get('p')); if (L.validPlate(x)) location.hash = '#/car/' + x; else toast('В номере 7 или 8 цифр'); }
  if (k === 'own') { if (int('km')) store.set('km_' + p, { km: int('km'), src: 'вписано вручную', date: L.today() }); else store.del('km_' + p); if (v.has('hands')) setMine(p, { hands: int('hands') }); toast('Сохранено'); if (cur) { remember(cur); repaintCar(cur); } else paint(myView(p)); }
  if (k === 'levi') { if (int('v')) store.set('levi_' + p, { price: int('v'), base: 0, t: Date.now() }); else store.del('levi_' + p); toast('Сохранено'); repaintCar(cur); }
  if (k === 'tow') { store.set('tow', String(v.get('v')).replace(/[^\d*+-]/g, '').slice(0, 16)); toast('Сохранено'); route(); }
  if (k === 'key') { const x = String(v.get('v')).trim(); if (x) store.set('key', x); else store.del('key'); const st = $('#kst'); if (!x) { st.textContent = 'Ключ удалён'; return; } st.textContent = 'Проверяю…'; try { await claude(FAST, 'Ответь одним словом.', [{ type: 'text', text: 'ок?' }], 10); st.textContent = '✅ Ключ работает'; } catch (x2) { st.textContent = '❌ ' + x2.message; } }
});
document.addEventListener('input', e => {
  const t = e.target;
  if (t.id === 'pl' && t.name) { const atEnd = t.selectionStart === t.value.length, x = L.pretty(L.clean(t.value).slice(0, 8)); if (atEnd) t.value = x; }
  if (t.matches('[data-mq]')) { mk.q = t.value; load('market.json').then(d => { $('#mres').innerHTML = val(modelSearch(d)); }); }
  if (t.matches('[data-pq]')) { mk.pq = t.value; mk.n = 40; redoPrice(); }
  if (t.matches('[data-pmax]')) { mk.max = +L.clean(t.value) || ''; mk.n = 40; redoPrice(); }
});
document.addEventListener('change', async e => {
  const t = e.target, p = t.dataset.p;
  if (t.matches('[data-year]')) { mk.year = t.value; const y = scrollY; await route(); scrollTo(0, y); }
  if (t.matches('[data-pimp]')) { mk.imp = t.value; mk.n = 40; redoPrice(); }
  if (t.matches('[data-peryear]')) { store.set('peryear', +L.clean(t.value) || 15000); toast('Сохранено'); }
  if (t.dataset.m) { setMine(p, { [t.dataset.m]: t.type === 'date' ? t.value : +L.clean(t.value) || 0 }); const y = scrollY; paint(myView(p)); scrollTo(0, y); }
  if (t.dataset.cmp) { if (t.checked && cmpSel.size >= 3) { t.checked = false; toast('Не больше трёх'); } else { t.checked ? cmpSel.add(t.dataset.cmp) : cmpSel.delete(t.dataset.cmp); $('[data-a=cmp]').disabled = cmpSel.size < 2; } }
  const f = t.files?.[0]; if (!f) return; const kind = t.dataset.i, my = turn; t.value = '';
  if (kind === 'photo') try { if (store.set('ph_' + p, await shrink(f, 900, .72)) && my === turn) repaintCar(cur); } catch (x) { toast(x.message); }
  if (kind === 'plate') { const out = $('#pres'); if (!key()) { out.innerHTML = val(h`<p class="warn">Для чтения с фото нужен ключ Claude в <a href="#/settings">настройках</a>.${iOS ? ' Без ключа сними номер через «Сканировать текст» в жёлтом поле.' : ''}</p>`); return; }
    out.innerHTML = val(busy('Читаю номер…')); try { const l = await readPlates(f); if (my !== turn) return; if (l.length === 1) location.hash = '#/car/' + l[0]; else out.innerHTML = val(l.length ? h`<p>Какой номер?</p><div class="row">${l.map(x => h`<a href="#/car/${x}">${plate(x)}</a>`)}</div>` : h`<p class="warn">Номер не нашёл. Сними ближе или введи вручную.</p>`); } catch (x) { if (my === turn) out.innerHTML = val(h`<p class="bad">Не получилось: ${x.message}</p>`); } }
  if (kind === 'levi') { const out = $('[data-out=levi]'); if (!key()) { out.innerHTML = val(h`<p class="warn">Для чтения скриншота нужен ключ Claude в <a href="#/settings">настройках</a>. Без ключа впиши цену ниже.</p>`); return; }
    out.innerHTML = val(busy('Читаю цену…')); try { const x = await readLevi(f, p); store.set('levi_' + p, x); if (my === turn) { repaintCar(cur); toast(`Леви Ицхак: ${num(x.price)} ₪`); } } catch (x) { if (my === turn) out.innerHTML = val(h`<p class="bad">Не получилось: ${x.message}</p>`); } }
});
document.addEventListener('toggle', async e => { const d = e.target; if (d.dataset?.lazy === 'demand' && d.open && cur && !d.dataset.done) { d.dataset.done = 1; if (await demand(cur, d.lastElementChild) === false) delete d.dataset.done; } }, true);
addEventListener('hashchange', () => { depth++; route(); scrollTo(0, 0); });
depth = 1; route();
if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js').catch(() => {});
