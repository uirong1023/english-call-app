'use strict';
/* Pickup: English phone-call practice. UI + call engine. Talks to Android through window.Native. */

const N = window.Native;
const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => [...el.querySelectorAll(s)];
const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pad = (n) => String(n).padStart(2, '0');

/* ---------- native plumbing ---------- */
const pending = new Map();
let pid = 0;
window.__nr = (id, ok, payload) => {
  const p = pending.get(id);
  if (!p) return;
  pending.delete(id);
  ok ? p.res(payload) : p.rej(new Error(payload || 'ERROR'));
};
function nAsync(fn, ...args) {
  return new Promise((res, rej) => {
    const id = 'p' + (++pid);
    pending.set(id, { res, rej });
    try { N[fn](id, ...args); } catch (e) { pending.delete(id); rej(e); }
  });
}
const handlers = {};
window.__ne = (type, json) => {
  let d = {};
  try { d = JSON.parse(json); } catch (e) {}
  (handlers[type] || []).slice().forEach((f) => { try { f(d); } catch (e) { console.error(e); } });
};
function on(type, f) {
  (handlers[type] = handlers[type] || []).push(f);
  return () => { handlers[type] = handlers[type].filter((x) => x !== f); };
}
window.__insets = (top, bottom) => {
  document.documentElement.style.setProperty('--sat', top + 'px');
  document.documentElement.style.setProperty('--sab', bottom + 'px');
};

const db = {
  get(k, def) {
    try { const v = N.get(k); return v == null || v === '' ? def : JSON.parse(v); } catch (e) { return def; }
  },
  set(k, v) { N.set(k, JSON.stringify(v)); }
};

const DEFAULTS = { nick: '', minutes: 5, level: 'mid', slang: 'mid', rate: 1.0, captions: true, handsfree: true };
const S = Object.assign({}, DEFAULTS, db.get('settings', {}));
function saveSettings() { db.set('settings', S); }

/* ---------- small helpers ---------- */
const ICON = {
  phone: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z"/></svg>',
  end: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 9c-1.6 0-3.15.25-4.6.72v3.1c0 .39-.23.74-.56.9-.98.49-1.87 1.12-2.66 1.85-.18.18-.43.28-.7.28-.28 0-.53-.11-.71-.29L.29 13.08a.996.996 0 0 1 0-1.41C3.34 8.78 7.46 7 12 7s8.66 1.78 11.71 4.67c.18.18.29.43.29.71 0 .28-.11.53-.29.71l-2.48 2.48c-.18.18-.43.29-.71.29-.27 0-.52-.11-.7-.28a11.27 11.27 0 0 0-2.67-1.85.996.996 0 0 1-.56-.9v-3.1C15.15 9.25 13.6 9 12 9z"/></svg>',
  mic: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/></svg>',
  stop: '<svg viewBox="0 0 24 24" fill="currentColor"><rect x="7" y="7" width="10" height="10" rx="2.5"/></svg>',
  kbd: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><rect x="2.5" y="6" width="19" height="12" rx="2.5"/><path d="M6.5 10h1M10.5 10h1M14.5 10h1M18 10h-.5M7 14h10"/></svg>',
  cc: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><rect x="3" y="5" width="18" height="14" rx="3"/><path d="M10.5 10.2a2.2 2.2 0 1 0 0 3.6M16.5 10.2a2.2 2.2 0 1 0 0 3.6"/></svg>',
  bulb: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18h6M10 21h4M12 3a6 6 0 0 0-3.5 10.9c.6.4 1 1.1 1 1.9V16h5v-.2c0-.8.4-1.5 1-1.9A6 6 0 0 0 12 3z"/></svg>',
  home: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"><path d="M4 10.5 12 4l8 6.5V20a1 1 0 0 1-1 1h-4.5v-6h-5v6H5a1 1 0 0 1-1-1z"/></svg>',
  log: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/></svg>',
  gear: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M4 7h10M18 7h2M4 17h4M12 17h8"/><circle cx="16" cy="7" r="2"/><circle cx="10" cy="17" r="2"/></svg>',
  shuffle: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M16 4h4v4M4 20 20 4M20 16v4h-4M15 15l5 5M4 4l5 5"/></svg>',
  plus: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>',
  close: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M6 6l12 12M18 6 6 18"/></svg>',
  missed: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M3 7l6 6 4-4 6 6M19 11v4h-4"/></svg>',
  book: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v15H6.5A2.5 2.5 0 0 0 4 20.5zM4 20.5A2.5 2.5 0 0 0 6.5 23H20v-5"/></svg>'
};

function avatar(id, cls = '') {
  if (id === 'random') return `<span class="av rand ${cls}">${ICON.shuffle}</span>`;
  const f = FRIENDS[id] || FRIENDS.maya;
  return `<span class="av ${cls}" style="--c:${f.color};--k:${f.ink}">${f.name[0]}</span>`;
}
function whoName(id) { return id === 'random' ? '랜덤 친구' : (FRIENDS[id] || FRIENDS.maya).name; }

const DAYS = ['일', '월', '화', '수', '목', '금', '토'];
function ampm(h, m) {
  const a = h < 12 ? '오전' : '오후';
  const hh = h % 12 === 0 ? 12 : h % 12;
  return { a, t: `${hh}:${pad(m)}` };
}
function daysText(days) {
  const d = (days || []).slice().sort();
  if (d.length === 0 || d.length === 7) return '매일';
  if (d.join() === '1,2,3,4,5') return '평일';
  if (d.join() === '0,6') return '주말';
  return d.map((i) => DAYS[i]).join(' ');
}
function fmtDur(sec) { sec = Math.max(0, Math.round(sec)); return `${Math.floor(sec / 60)}:${pad(sec % 60)}`; }
function relDay(ts) {
  const d = new Date(ts), now = new Date();
  const a = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  const b = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const diff = Math.round((b - a) / 86400000);
  if (diff === 0) return '오늘';
  if (diff === 1) return '어제';
  if (diff === -1) return '내일';
  return `${d.getMonth() + 1}월 ${d.getDate()}일 ${DAYS[d.getDay()]}요일`;
}
function clock(ts) { const d = new Date(ts); const x = ampm(d.getHours(), d.getMinutes()); return `${x.a} ${x.t}`; }
function untilText(ms) {
  const m = Math.round(ms / 60000);
  if (m < 1) return '곧';
  if (m < 60) return `${m}분 뒤`;
  const h = Math.floor(m / 60), r = m % 60;
  if (h < 24) return r ? `${h}시간 ${r}분 뒤` : `${h}시간 뒤`;
  return `${Math.floor(h / 24)}일 뒤`;
}

let toastTimer;
function toast(html, ms = 2600) {
  const t = $('#toast');
  t.innerHTML = html;
  t.classList.add('in');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove('in'), ms);
}

const ERR = {
  NOKEY: 'AI 키가 아직 없다. 설정에서 넣어 줘라.',
  BADKEY: 'AI 키가 맞지 않다. 설정에서 다시 확인해 봐라.',
  QUOTA: '무료 사용량을 잠깐 다 썼다. 1분쯤 뒤에 다시 해 봐라.',
  CREDIT: 'Claude 계정에 크레딧이 없다.',
  MODEL: '모델 이름을 못 찾았다. 설정에서 모델 칸을 비우면 기본값으로 돌아간다.',
  BLOCKED: 'AI가 이 말에는 답을 안 했다. 다른 말로 해 봐라.',
  BUSY: 'AI 서버가 바쁘다. 잠깐 뒤에 다시 해 봐라.',
  NETWORK: '인터넷 연결을 확인해 봐라.',
  TIMEOUT: '답이 너무 늦게 왔다. 다시 해 봐라.',
  EMPTY: 'AI가 빈 답을 보냈다. 다시 해 봐라.',
  REGION: '이 AI가 지금 있는 곳에서는 안 된다고 한다. 설정에서 다른 AI로 바꿔 봐라.',
  HTTP: 'AI 서버가 요청을 거절했다.'
};
function errParts(e) {
  const m = String((e && e.message) || e || '');
  const i = m.indexOf('|');
  const code = (i < 0 ? m : m.slice(0, i)).trim();
  const detail = i < 0 ? '' : m.slice(i + 1).trim();
  const key = code.startsWith('HTTP') ? 'HTTP' : code;
  if (key === 'QUOTA' && /limit:\s*0\b/.test(detail)) return { text: '이 키는 무료 사용량이 0으로 막혀 있다. 설정에서 Groq로 바꿔서 써 봐라.', detail };
  return { text: ERR[key] || ('문제가 생겼다: ' + m.slice(0, 160)), detail: ERR[key] ? (key === 'HTTP' && !detail ? code : detail) : '' };
}
function errText(e) { return errParts(e).text; }
function errHtml(e) {
  const p = errParts(e);
  return esc(p.text) + (p.detail ? `<span class="errdetail">${esc(p.detail)}</span>` : '');
}

function parseJSON(text) {
  if (!text) return null;
  let t = String(text).trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim();
  try { return JSON.parse(t); } catch (e) {}
  const a = t.indexOf('{'), b = t.lastIndexOf('}');
  if (a >= 0 && b > a) { try { return JSON.parse(t.slice(a, b + 1)); } catch (e) {} }
  return null;
}
async function askAI(system, messages, opts = {}) {
  const raw = await nAsync('llm', JSON.stringify({ system, messages, json: true, maxTokens: opts.maxTokens || 600 }));
  return raw;
}

/* ---------- data ---------- */
function getSchedules() { return db.get('schedules', []); }
function setSchedules(list) { db.set('schedules', list); N.saveSchedules(JSON.stringify(list)); }
function getCalls() { return db.get('calls', []); }
function setCalls(list) { db.set('calls', list.slice(0, 40)); }
function addCall(rec) { const l = getCalls(); l.unshift(rec); setCalls(l); }
function updateCall(id, patch) { const l = getCalls(); const i = l.findIndex((c) => c.id === id); if (i >= 0) { l[i] = Object.assign(l[i], patch); setCalls(l); } }

function nextFor(slot, from) {
  const [h, m] = slot.time.split(':').map(Number);
  const days = slot.days && slot.days.length ? slot.days : [0, 1, 2, 3, 4, 5, 6];
  const d = new Date(from);
  for (let i = 0; i < 8; i++) {
    const c = new Date(d.getFullYear(), d.getMonth(), d.getDate() + i, h, m, 0, 0);
    if (c.getTime() > from && days.includes(c.getDay())) return c.getTime();
  }
  return 0;
}
function nextRing() {
  let best = null;
  for (const s of getSchedules()) {
    if (!s.on) continue;
    const t = nextFor(s, Date.now());
    if (t && (!best || t < best.at)) best = { at: t, slot: s };
  }
  return best;
}

function getMemory() {
  const m = db.get('memory', {});
  return { facts: Array.isArray(m.facts) ? m.facts : [], threads: Array.isArray(m.threads) ? m.threads : [] };
}
function setMemory(m) { db.set('memory', { facts: m.facts.slice(0, 20), threads: m.threads.slice(0, 8) }); }
function mergeMemory(next, who) {
  if (!next || typeof next !== 'object') return;
  const cur = getMemory();
  const now = Date.now();
  const keyOf = (t) => String(t).toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
  const oldF = new Map(cur.facts.map((x) => [keyOf(x.t), x]));
  const oldT = new Map(cur.threads.map((x) => [keyOf(x.t), x]));
  const facts = (Array.isArray(next.facts) ? next.facts : []).map((x) => String(typeof x === 'string' ? x : (x && x.t) || '').trim()).filter(Boolean).slice(0, 20)
    .map((t) => ({ t: t.slice(0, 140), at: (oldF.get(keyOf(t)) || {}).at || now }));
  const threads = (Array.isArray(next.threads) ? next.threads : []).map((x) => {
    const t = String(typeof x === 'string' ? x : (x && x.t) || '').trim().slice(0, 140);
    if (!t) return null;
    const old = oldT.get(keyOf(t));
    const w = x && FRIEND_IDS.includes(x.who) ? x.who : (old ? old.who : who);
    return { t, who: w, at: old ? old.at : now };
  }).filter(Boolean).slice(0, 8);
  // never let one bad reply wipe everything
  if (!facts.length && cur.facts.length > 2) return;
  setMemory({ facts, threads });
}

function addToSlangbook(list, who) {
  if (!list || !list.length) return;
  const book = db.get('slangbook', {});
  for (const s of list) {
    if (!s || !s.term) continue;
    const k = s.term.toLowerCase().trim();
    const cur = book[k] || { term: s.term, ko: '', ex: '', n: 0, who };
    cur.ko = s.ko || cur.ko;
    cur.ex = s.ex || cur.ex;
    cur.when = s.when || cur.when || '';
    cur.n = (cur.n || 0) + 1;
    cur.who = who || cur.who;
    cur.last = Date.now();
    book[k] = cur;
  }
  db.set('slangbook', book);
}

function absorbEvents() {
  let ev = [];
  try { ev = JSON.parse(N.takeEvents() || '[]'); } catch (e) {}
  for (const e of ev) {
    if (getCalls().some((c) => c.at === e.at)) continue;
    addCall({ id: 'c' + e.at, who: e.who, at: e.at, dur: 0, status: e.type === 'declined' ? 'declined' : 'missed', lines: [], seen: false });
  }
}

/* ---------- routing ---------- */
let tab = 'home';
const views = { home: renderHome, log: renderLog, settings: renderSettings };
function go(t) {
  tab = t;
  $$('#tabs button').forEach((b) => b.setAttribute('aria-current', b.dataset.t === t ? 'page' : 'false'));
  render();
  window.scrollTo(0, 0);
}
function render() {
  const v = $('#view');
  v.innerHTML = '';
  const el = document.createElement('div');
  el.className = 'view';
  v.appendChild(el);
  views[tab](el);
}

/* ---------- home ---------- */
function renderHome(el) {
  const now = new Date();
  const nx = nextRing();
  const missed = getCalls().filter((c) => c.status === 'missed' && !c.seen);
  const sch = getSchedules().slice().sort((a, b) => a.time.localeCompare(b.time));

  let nextHtml;
  if (nx) {
    const d = new Date(nx.at);
    const x = ampm(d.getHours(), d.getMinutes());
    const who = nx.slot.who;
    const ppl = who === 'random'
      ? `<span class="stack">${FRIEND_IDS.map((id) => avatar(id)).join('')}</span>`
      : `<span class="stack">${avatar(who)}</span>`;
    nextHtml = `
      <div class="card next">
        <div class="label"><span class="live"></span>다음 전화</div>
        <div class="when"><small>${x.a}</small>${x.t}</div>
        <div class="sub">${relDay(nx.at)} · ${who === 'random' ? '셋 중 한 명이 건다' : esc(whoName(who)) + '가 건다'}</div>
        <div class="row">${ppl}<span class="count" data-until="${nx.at}">${untilText(nx.at - Date.now())}</span></div>
      </div>`;
  } else {
    nextHtml = `
      <div class="card empty">
        <p class="big">아직 전화 올 시간이 없다</p>
        <p>시간을 정해 두면 그 시간에 미국 친구가 진짜 전화처럼 건다. 앱을 꺼 놔도 울린다.</p>
        <button class="btn accent" data-act="add-slot">${ICON.plus}시간 정하기</button>
      </div>`;
  }

  el.innerHTML = `
    <div class="top"><div class="wordmark">pickup<i></i></div><div class="date">${now.getMonth() + 1}월 ${now.getDate()}일 ${DAYS[now.getDay()]}요일</div></div>
    <h1 class="title">${S.nick ? esc(S.nick) + ', ' : ''}오늘도 한 통<br>받아 보자</h1>
    ${missed.length ? `<div class="missed">${ICON.missed.replace('<svg', '<svg width="20" height="20" style="color:var(--accent)"')}<div class="t"><b>부재중 ${missed.length}통</b> · ${esc(whoName(missed[0].who))} ${clock(missed[0].at)}</div><button class="btn accent small" data-call="${missed[0].who}" data-seen="1">다시 걸기</button></div>` : ''}
    ${nextHtml}
    <div class="sec-head"><h2 class="sec">친구</h2><button class="link" data-call="random">아무나 걸기</button></div>
    <div class="list">
      ${FRIEND_IDS.map((id) => {
        const f = FRIENDS[id];
        return `<div class="item">${avatar(id)}<div class="meta"><div class="name">${f.name}<span class="age">${f.age} · ${esc(f.city.split(',')[0])}</span></div><div class="desc">${esc(f.ko)}</div></div><button class="callbtn" aria-label="${f.name}에게 걸기" data-call="${id}">${ICON.phone}</button></div>`;
      }).join('')}
    </div>
    <div class="sec-head"><h2 class="sec">전화 오는 시간</h2>${sch.length ? '<button class="link" data-act="add-slot">추가</button>' : ''}</div>
    <div class="list">
      ${sch.map((s) => {
        const [h, m] = s.time.split(':').map(Number);
        const x = ampm(h, m);
        return `<div class="slot ${s.on ? '' : 'off'}" data-slot="${s.id}"><div class="tm"><small>${x.a}</small>${x.t}</div><div class="info"><b>${daysText(s.days)}</b><br>${esc(whoName(s.who))}</div><label class="switch" aria-label="켜기"><input type="checkbox" data-toggle="${s.id}" ${s.on ? 'checked' : ''}><span></span></label></div>`;
      }).join('')}
    </div>
    ${sch.length ? '' : `<button class="addslot" data-act="add-slot">${ICON.plus.replace('<svg', '<svg width="18" height="18"')}전화 올 시간 추가</button>`}
  `;

  el.addEventListener('click', (e) => {
    const c = e.target.closest('[data-call]');
    if (c) {
      if (c.dataset.seen) markMissedSeen();
      let who = c.dataset.call;
      if (who === 'random') who = FRIEND_IDS[Math.floor(Math.random() * 3)];
      startCall(who, 'outgoing');
      return;
    }
    if (e.target.closest('[data-act="add-slot"]')) { slotSheet(null); return; }
    if (e.target.closest('.switch')) return;
    const s = e.target.closest('[data-slot]');
    if (s) slotSheet(getSchedules().find((x) => x.id === s.dataset.slot));
  });
  el.addEventListener('change', (e) => {
    const t = e.target.closest('[data-toggle]');
    if (!t) return;
    const list = getSchedules();
    const s = list.find((x) => x.id === t.dataset.toggle);
    if (s) { s.on = t.checked; setSchedules(list); }
    render();
  });
}
function markMissedSeen() {
  const l = getCalls();
  l.forEach((c) => { if (c.status === 'missed') c.seen = true; });
  setCalls(l);
}
setInterval(() => {
  $$('[data-until]').forEach((e) => { e.textContent = untilText(+e.dataset.until - Date.now()); });
}, 30000);

/* ---------- sheets ---------- */
let sheetClose = null;
function openSheet(html, mount) {
  closeSheet();
  const scrim = document.createElement('div');
  scrim.className = 'scrim';
  const sh = document.createElement('div');
  sh.className = 'sheet';
  sh.innerHTML = `<div class="grab"></div>${html}`;
  document.body.append(scrim, sh);
  requestAnimationFrame(() => { scrim.classList.add('in'); sh.classList.add('in'); });
  const close = () => {
    if (sheetClose !== close) return;
    sheetClose = null;
    scrim.classList.remove('in');
    sh.classList.remove('in');
    setTimeout(() => { scrim.remove(); sh.remove(); }, 380);
  };
  sheetClose = close;
  scrim.addEventListener('click', close);
  if (mount) mount(sh, close);
  return close;
}
function closeSheet() { if (sheetClose) { sheetClose(); return true; } return false; }

function slotSheet(slot) {
  const isNew = !slot;
  const s = slot ? JSON.parse(JSON.stringify(slot)) : { id: 's' + Date.now(), time: '21:00', days: [1, 2, 3, 4, 5], who: 'random', on: true };
  openSheet(`
    <h3>${isNew ? '전화 올 시간' : '시간 바꾸기'}</h3>
    <p class="lead">이 시간이 되면 앱을 꺼 놔도 진짜 전화처럼 울린다.</p>
    <input type="time" class="timebig" value="${s.time}">
    <div class="group" style="margin-top:22px"><h3>요일</h3>
      <div class="days">${DAYS.map((d, i) => `<button data-d="${i}" aria-pressed="${s.days.includes(i)}">${d}</button>`).join('')}</div>
      <div class="quick"><button data-q="all">매일</button><button data-q="wd">평일</button><button data-q="we">주말</button></div>
    </div>
    <div class="group"><h3>누가 걸까</h3>
      <div class="whos">${['random', ...FRIEND_IDS].map((id) => `<button data-w="${id}" aria-pressed="${s.who === id}">${avatar(id)}${id === 'random' ? '랜덤' : FRIENDS[id].name}</button>`).join('')}</div>
    </div>
    <div class="actions"><button class="btn ghost" data-x="cancel">취소</button><button class="btn accent" data-x="save">저장</button></div>
    ${isNew ? '' : '<div style="text-align:center;margin-top:12px"><button class="danger-link" data-x="del">이 시간 지우기</button></div>'}
  `, (sh, close) => {
    const sync = () => {
      $$('[data-d]', sh).forEach((b) => b.setAttribute('aria-pressed', s.days.includes(+b.dataset.d)));
      $$('[data-w]', sh).forEach((b) => b.setAttribute('aria-pressed', s.who === b.dataset.w));
    };
    sh.addEventListener('click', (e) => {
      const d = e.target.closest('[data-d]');
      if (d) { const i = +d.dataset.d; s.days = s.days.includes(i) ? s.days.filter((x) => x !== i) : [...s.days, i]; sync(); return; }
      const q = e.target.closest('[data-q]');
      if (q) { s.days = q.dataset.q === 'all' ? [0, 1, 2, 3, 4, 5, 6] : q.dataset.q === 'wd' ? [1, 2, 3, 4, 5] : [0, 6]; sync(); return; }
      const w = e.target.closest('[data-w]');
      if (w) { s.who = w.dataset.w; sync(); return; }
      const x = e.target.closest('[data-x]');
      if (!x) return;
      if (x.dataset.x === 'cancel') { close(); return; }
      const list = getSchedules();
      if (x.dataset.x === 'del') {
        setSchedules(list.filter((y) => y.id !== s.id));
        close(); render(); toast('지웠다'); return;
      }
      s.time = $('.timebig', sh).value || '21:00';
      if (!s.days.length) { toast('요일을 하나는 골라라'); return; }
      s.on = true;
      const i = list.findIndex((y) => y.id === s.id);
      if (i >= 0) list[i] = s; else list.push(s);
      setSchedules(list);
      close(); render();
      const nx = nextFor(s, Date.now());
      toast(`<b>저장</b>${relDay(nx)} ${clock(nx)}에 전화가 온다`);
      checkRingPerms();
    });
  });
}

function checkRingPerms() {
  let p = {};
  try { p = JSON.parse(N.perms()); } catch (e) {}
  if (!p.notif) {
    nAsync('askPerm', 'notif').then((r) => { if (r !== 'granted') permSheet(); }).catch(() => {});
  } else if (!p.fullscreen || !p.exact) {
    permSheet();
  }
}
function permSheet() {
  openSheet(`
    <h3>전화가 제대로 울리게 하기</h3>
    <p class="lead">아래 권한이 꺼져 있으면 정해 둔 시간에 화면이 안 켜지거나 늦게 울릴 수 있다.</p>
    <div class="list" id="permlist"></div>
    <div class="actions"><button class="btn accent" data-x="ok">확인</button></div>
  `, (sh, close) => {
    renderPerms($('#permlist', sh));
    sh.addEventListener('click', (e) => { if (e.target.closest('[data-x="ok"]')) close(); });
  });
}

/* ---------- log ---------- */
let logTab = 'calls';
function renderLog(el) {
  const calls = getCalls();
  const book = Object.values(db.get('slangbook', {})).sort((a, b) => (b.last || 0) - (a.last || 0));
  let body = '';
  if (logTab === 'calls') {
    if (!calls.length) {
      body = `<div class="blank">${ICON.log}<b>아직 통화 기록이 없다</b>첫 통화를 끝내면 여기에 피드백이 쌓인다.</div>`;
    } else {
      let lastDay = '';
      body = calls.map((c) => {
        const day = relDay(c.at);
        const head = day !== lastDay ? `<div class="daylabel">${day}</div>` : '';
        lastDay = day;
        const st = c.status === 'missed' ? '부재중' : c.status === 'declined' ? '거절함' : (c.topic ? esc(c.topic) : (c.mode === 'incoming' ? '걸려 온 전화' : '건 전화'));
        return `${head}<button class="callrow" data-c="${c.id}">${avatar(c.who)}<div class="meta"><div class="name ${c.status === 'missed' ? 'miss' : ''}">${esc(whoName(c.who))}</div><div class="desc">${st}</div></div><div class="side">${clock(c.at)}${c.dur ? '<br><span class="mono">' + fmtDur(c.dur) + '</span>' : ''}</div></button>`;
      }).join('');
    }
  } else {
    if (!book.length) {
      body = `<div class="blank">${ICON.book}<b>표현 노트가 비어 있다</b>통화에서 나온 슬랭과 일상 표현이 뜻, 쓰는 때, 예문까지 여기 모인다.</div>`;
    } else {
      body = book.map((s) => `<div class="slang"><div class="term">${esc(s.term)}${s.n > 1 ? `<span class="n">×${s.n}</span>` : ''}</div><div class="ko">${esc(s.ko)}</div>${s.when ? `<div class="when">${esc(s.when)}</div>` : ''}${s.ex ? `<div class="ex">${esc(s.ex)}</div>` : ''}<div class="who">${esc(whoName(s.who))}한테 들음</div></div>`).join('');
    }
  }
  el.innerHTML = `
    <div class="top"><div class="wordmark">기록</div></div>
    <div class="seg" style="margin:8px 0 6px"><button data-l="calls" aria-pressed="${logTab === 'calls'}">통화</button><button data-l="slang" aria-pressed="${logTab === 'slang'}">표현 노트 ${book.length ? book.length : ''}</button></div>
    <div class="list">${body}</div>`;
  el.addEventListener('click', (e) => {
    const l = e.target.closest('[data-l]');
    if (l) { logTab = l.dataset.l; render(); return; }
    const r = e.target.closest('[data-c]');
    if (!r) return;
    const c = getCalls().find((x) => x.id === r.dataset.c);
    if (!c) return;
    if (c.status === 'missed' || c.status === 'declined' || !c.lines || !c.lines.length) {
      if (c.status === 'missed') markMissedSeen();
      startCall(c.who, 'outgoing');
    } else {
      showFeedback(c, false);
    }
  });
}

/* ---------- settings ---------- */
function renderPerms(box) {
  let p = {};
  try { p = JSON.parse(N.perms()); } catch (e) {}
  const rows = [
    ['notif', '알림', '전화가 왔다는 걸 띄우려면 필요하다', p.notif],
    ['fullscreen', '잠금화면 전체 화면', '폰이 잠겨 있어도 전화 화면이 뜬다', p.fullscreen],
    ['exact', '정확한 시간 알람', '정한 시각에 딱 맞춰 울린다', p.exact],
    ['mic', '마이크', '통화할 때 내 말을 듣는다', p.mic],
    ['battery', '배터리 최적화 제외', '삼성 폰이 앱을 재워서 전화를 막는 걸 줄인다 (권장)', p.battery]
  ];
  box.innerHTML = rows.map(([k, t, d, ok]) => `<div class="perm"><div class="meta"><b>${t}</b><span>${d}</span></div>${ok ? '<span class="pill on">켜짐</span>' : `<button class="pill off" data-perm="${k}">켜기</button>`}</div>`).join('') +
    (p.stt === false ? '<div class="perm"><div class="meta"><b>음성 인식</b><span>폰에 음성 인식 앱이 없다. Google 앱을 설치하거나 키보드로 통화해라.</span></div><span class="pill off">없음</span></div>' : '');
  box.onclick = (e) => {
    const b = e.target.closest('[data-perm]');
    if (!b) return;
    const k = b.dataset.perm;
    if (k === 'mic' || k === 'notif') {
      nAsync('askPerm', k).then((r) => { if (r !== 'granted') N.openPerm('app'); renderPerms(box); }).catch(() => N.openPerm('app'));
    } else {
      N.openPerm(k);
    }
  };
}

function renderSettings(el) {
  let ai = {};
  try { ai = JSON.parse(N.aiConfig()); } catch (e) {}
  const prov = ai.provider || 'gemini';
  const P = { gemini: 'Gemini', groq: 'Groq', claude: 'Claude' }[prov] || 'Gemini';
  const has = ai['has' + P];
  const tail = ai['tail' + P];
  const model = ai['model' + P];
  const def = ai['def' + P];
  const PH = { gemini: 'AIza로 시작', groq: 'gsk_로 시작', claude: 'sk-ant-로 시작' };
  const HELP = {
    gemini: 'Google AI Studio에서 무료로 받는다. 키는 이 폰 안에만 저장되고 다른 데로 안 나간다.',
    groq: 'Groq 사이트에서 가입하면 무료 키를 준다. 카드 등록 없이 하루에 꽤 많이 쓸 수 있다. 키는 이 폰 안에만 저장된다.',
    claude: 'Claude 키는 console.anthropic.com에서 만들고, 쓴 만큼 돈이 나간다. Claude 앱 구독(Pro)과는 따로다.'
  };
  const KEYURL = { gemini: 'https://aistudio.google.com/apikey', groq: 'https://console.groq.com/keys', claude: 'https://console.anthropic.com/settings/keys' };
  let info = {};
  try { info = JSON.parse(N.info()); } catch (e) {}
  const segBtn = (k, v, label) => `<button data-set="${k}" data-v="${v}" aria-pressed="${String(S[k]) === String(v)}">${label}</button>`;

  el.innerHTML = `
    <div class="top"><div class="wordmark">설정</div></div>

    <div class="group"><h3>AI 연결</h3>
      <div class="field">
        <div class="seg"><button data-prov="gemini" aria-pressed="${prov === 'gemini'}">Gemini</button><button data-prov="groq" aria-pressed="${prov === 'groq'}">Groq</button><button data-prov="claude" aria-pressed="${prov === 'claude'}">Claude</button></div>
        <div class="help">Gemini와 Groq는 무료, Claude는 유료다. 하나가 안 되면 다른 걸로 바꿔 봐라.</div>
      </div>
      <div class="field">
        <label for="key">API 키</label>
        <div class="keyrow"><input id="key" class="input mono" type="password" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="${has ? '저장됨 · 끝자리 ' + esc(tail) : PH[prov]}"><button class="btn small" data-x="savekey">저장</button></div>
        <div class="status ${has ? 'ok' : ''}" id="aistatus"><span class="d"></span><span>${has ? '키가 저장돼 있다' : '아직 키가 없다'}</span></div>
        <div class="help">${HELP[prov]}</div>
        <div style="display:flex;gap:8px;margin-top:12px">
          <button class="btn line small" data-x="test">연결 확인</button>
          <button class="btn line small" data-x="getkey">${prov === 'claude' ? '키 만드는 곳 열기' : '무료 키 받는 곳 열기'}</button>
        </div>
      </div>
      <div class="field">
        <label for="model">모델 이름</label>
        <input id="model" class="input mono" autocomplete="off" autocapitalize="off" spellcheck="false" value="${esc(model || '')}" placeholder="${esc(def || '')}">
        <div class="help">비워 두면 기본값(${esc(def || '')})을 쓴다.</div>
      </div>
    </div>

    <div class="group"><h3>통화</h3>
      <div class="field"><label for="nick">친구들이 부를 내 영어 이름</label><input id="nick" class="input" autocomplete="off" value="${esc(S.nick)}" placeholder="예: Leo, Mina (비워도 된다)"></div>
      <div class="field"><span class="lbl">통화 길이</span><div class="seg">${segBtn('minutes', 3, '3분')}${segBtn('minutes', 5, '5분')}${segBtn('minutes', 10, '10분')}</div></div>
      <div class="field"><span class="lbl">영어 난이도</span><div class="seg">${segBtn('level', 'easy', '쉽게')}${segBtn('level', 'mid', '보통')}${segBtn('level', 'native', '원어민처럼')}</div></div>
      <div class="field"><span class="lbl">슬랭 양</span><div class="seg">${segBtn('slang', 'low', '조금')}${segBtn('slang', 'mid', '보통')}${segBtn('slang', 'high', '많이')}</div></div>
      <div class="field"><span class="lbl">말하는 속도 <span class="muted mono" id="ratev">${S.rate.toFixed(2)}×</span></span><input type="range" id="rate" min="0.7" max="1.3" step="0.05" value="${S.rate}"></div>
      <div class="field inline"><div><span class="lbl">자막 켜고 시작</span><div class="help" style="margin-top:2px">끄면 친구 말이 흐리게 보이고, 눌러야 보인다</div></div><label class="switch"><input type="checkbox" id="cap" ${S.captions ? 'checked' : ''}><span></span></label></div>
      <div class="field inline"><div><span class="lbl">손 안 대고 통화</span><div class="help" style="margin-top:2px">친구 말이 끝나면 바로 듣고, 내 말이 끝나면 바로 보낸다</div></div><label class="switch"><input type="checkbox" id="hf" ${S.handsfree ? 'checked' : ''}><span></span></label></div>
    </div>

    <div class="group"><h3>친구들이 기억하는 나</h3>
      <div class="field"><div class="memsum" id="memsum"></div>
        <button class="btn line small" data-x="mem">기억 보기</button>
        <div class="help">통화가 끝날 때마다 내가 한 얘기 중 중요한 걸 이 폰 안에만 적어 둔다. 친구들이 다음 통화에서 필요할 때 "저번에 그거 어떻게 됐어?" 하고 물어본다.</div></div>
    </div>

    <div class="group"><h3>전화가 제대로 울리려면</h3><div class="list" id="permlist"></div>
      <div class="field"><button class="btn ghost block" data-x="testring">${ICON.phone}10초 뒤에 전화 걸어 보기</button><div class="help">눌러 놓고 폰을 잠가 봐라. 화면이 켜지면서 전화가 오면 제대로 된 거다.</div></div>
    </div>

    <div class="group"><h3>음성</h3>
      <div class="field"><button class="btn line small" data-x="tts">음성 설정 열기</button><div class="help">친구 목소리가 이상하면 여기서 "Google 음성 인식 및 합성"을 고르고 영어(미국) 음성을 받아 둬라.</div></div>
    </div>

    <p class="small muted" style="margin:34px 0 0">Pickup ${esc(info.version || '')} · 대화는 AI가 친구 역할을 한다</p>
  `;

  renderPerms($('#permlist', el));
  const msum = getMemory();
  $('#memsum', el).textContent = msum.facts.length || msum.threads.length
    ? `기억 ${msum.facts.length}개 · 이어지는 얘기 ${msum.threads.length}개`
    : '아직 기억하는 게 없다';

  el.addEventListener('click', async (e) => {
    const pv = e.target.closest('[data-prov]');
    if (pv) { N.setProvider(pv.dataset.prov); render(); return; }
    const st = e.target.closest('[data-set]');
    if (st) {
      const k = st.dataset.set;
      S[k] = k === 'minutes' ? +st.dataset.v : st.dataset.v;
      saveSettings();
      $$(`[data-set="${k}"]`, el).forEach((b) => b.setAttribute('aria-pressed', b.dataset.v === st.dataset.v));
      return;
    }
    const x = e.target.closest('[data-x]');
    if (!x) return;
    const act = x.dataset.x;
    if (act === 'savekey') {
      const v = $('#key', el).value.trim();
      if (!v) { toast('키를 붙여 넣어라'); return; }
      N.setKey(prov, v);
      $('#key', el).value = '';
      toast('<b>저장</b>키를 넣었다. 연결 확인도 눌러 봐라');
      render();
    } else if (act === 'test') {
      const box = $('#aistatus', el);
      box.className = 'status';
      box.innerHTML = '<span class="d"></span><span>확인하는 중…</span>';
      try {
        const r = await askAI('Reply with only JSON: {"ok": true, "say": "a short hello"}', [{ role: 'user', text: 'ping' }], { maxTokens: 60 });
        const j = parseJSON(r);
        box.className = 'status ok';
        box.innerHTML = `<span class="d"></span><span>연결됐다. 통화해도 된다${j && j.say ? ' · "' + esc(String(j.say).slice(0, 40)) + '"' : ''}</span>`;
      } catch (err) {
        box.className = 'status bad';
        box.innerHTML = `<span class="d"></span><span>${errHtml(err)}</span>`;
      }
    } else if (act === 'getkey') {
      N.openUrl(KEYURL[prov]);
    } else if (act === 'testring') {
      N.testRing(10, 'random');
      toast('<b>10초 뒤</b>지금 폰을 잠가 봐라', 4000);
    } else if (act === 'tts') {
      N.openPerm('tts');
    } else if (act === 'mem') {
      memorySheet();
    }
  });
  $('#model', el).addEventListener('change', (e) => { N.setModel(prov, e.target.value.trim()); toast('모델 이름을 바꿨다'); });
  $('#nick', el).addEventListener('change', (e) => { S.nick = e.target.value.trim().slice(0, 20); saveSettings(); });
  $('#rate', el).addEventListener('input', (e) => { S.rate = +e.target.value; $('#ratev', el).textContent = S.rate.toFixed(2) + '×'; });
  $('#rate', el).addEventListener('change', () => saveSettings());
  $('#cap', el).addEventListener('change', (e) => { S.captions = e.target.checked; saveSettings(); });
  $('#hf', el).addEventListener('change', (e) => { S.handsfree = e.target.checked; saveSettings(); });
}

function memorySheet() {
  const paint = (sh) => {
    const m = getMemory();
    const box = $('#memlist', sh);
    if (!m.facts.length && !m.threads.length) {
      box.innerHTML = '<p class="muted">아직 기억하는 게 없다. 통화를 몇 번 하면 여기 쌓인다.</p>';
      $('[data-x="wipe"]', sh).hidden = true;
      return;
    }
    box.innerHTML =
      (m.threads.length ? `<h4>이어지는 얘기</h4>${m.threads.map((x, i) => `<div class="memrow"><div class="t">${esc(x.t)}<span>${esc(whoName(x.who))}한테 · ${relDay(x.at)}</span></div><button class="x" data-del="t${i}" aria-label="지우기">${ICON.close}</button></div>`).join('')}` : '') +
      (m.facts.length ? `<h4>나에 대해</h4>${m.facts.map((x, i) => `<div class="memrow"><div class="t">${esc(x.t)}</div><button class="x" data-del="f${i}" aria-label="지우기">${ICON.close}</button></div>`).join('')}` : '');
  };
  openSheet(`<h3>친구들이 기억하는 나</h3><p class="lead">이 폰 안에만 있고, 통화할 때 친구 역할 AI에게만 같이 보낸다. 틀린 건 하나씩 지우면 된다.</p><div id="memlist" class="memlist"></div><div class="actions"><button class="btn ghost" data-x="wipe">전부 지우기</button><button class="btn accent" data-x="ok">닫기</button></div>`, (sh, close) => {
    paint(sh);
    let armed = false;
    sh.addEventListener('click', (e) => {
      const d = e.target.closest('[data-del]');
      if (d) {
        const m = getMemory();
        const k = d.dataset.del, i = +k.slice(1);
        if (k[0] === 't') m.threads.splice(i, 1); else m.facts.splice(i, 1);
        setMemory(m); paint(sh); return;
      }
      const x = e.target.closest('[data-x]');
      if (!x) return;
      if (x.dataset.x === 'ok') { close(); render(); return; }
      if (x.dataset.x === 'wipe') {
        if (!armed) { armed = true; x.textContent = '한 번 더 누르면 다 지운다'; return; }
        setMemory({ facts: [], threads: [] }); paint(sh); toast('기억을 다 지웠다'); armed = false; x.textContent = '전부 지우기';
      }
    });
  });
}

/* ---------- incoming ---------- */
let ringing = null;
function showIncoming(who, at, fromNative) {
  if (call || ringing) { N.endRing('missed'); return; }
  const f = FRIENDS[who] || FRIENDS.maya;
  closeSheet();
  const el = document.createElement('div');
  el.className = 'full incoming';
  el.style.setProperty('--c', f.color);
  el.style.setProperty('--k', f.ink);
  el.innerHTML = `
    <div class="kind">${ICON.phone}영어 전화</div>
    <div class="who">${f.name}</div>
    <div class="where">${esc(f.city)} · ${f.age}</div>
    <div class="mid"><div class="ripple"><i></i><i></i><i></i><span class="av">${f.name[0]}</span></div></div>
    <div class="answer-row">
      <button class="round decline" data-a="no"><span class="b">${ICON.end}</span>거절</button>
      <button class="round accept" data-a="yes"><span class="b">${ICON.phone}</span>받기</button>
    </div>
    <div class="hint">${esc(f.ko)}</div>`;
  document.body.appendChild(el);
  N.bars(f.ink !== '#ffffff');
  N.ring(true);
  N.keepAwake(true);
  const timeout = setTimeout(() => finish('missed'), Math.max(5000, 45000 - (Date.now() - (at || Date.now()))));
  ringing = { who, at: at || Date.now(), el, timeout };
  function finish(state) {
    if (!ringing) return;
    clearTimeout(ringing.timeout);
    N.endRing(state);
    el.remove();
    ringing = null;
    N.bars(!isDark());
    if (state === 'answered') {
      startCall(who, 'incoming');
    } else {
      N.keepAwake(false);
      N.lockMode(false);
      addCall({ id: 'c' + (at || Date.now()), who, at: at || Date.now(), dur: 0, status: state === 'declined' ? 'declined' : 'missed', lines: [], seen: state !== 'missed' });
      render();
    }
  }
  ringing.finish = finish;
  el.addEventListener('click', (e) => {
    const b = e.target.closest('[data-a]');
    if (b) finish(b.dataset.a === 'yes' ? 'answered' : 'declined');
  });
}
function isDark() { return window.matchMedia && matchMedia('(prefers-color-scheme: dark)').matches; }

/* ---------- call engine ---------- */
let call = null;

function pickSeed(f) {
  const used = db.get('seeds_' + f.id, []);
  const fresh = f.seeds.filter((s) => !used.includes(s));
  const pool = fresh.length ? fresh : f.seeds;
  const s = pool[Math.floor(Math.random() * pool.length)];
  db.set('seeds_' + f.id, fresh.length ? [...used, s] : [s]);
  return s;
}

async function startCall(who, mode) {
  if (call) return;
  const f = FRIENDS[who] || FRIENDS.maya;
  let ai = {};
  try { ai = JSON.parse(N.aiConfig()); } catch (e) {}
  const hasKey = ai['has' + ({ gemini: 'Gemini', groq: 'Groq', claude: 'Claude' }[ai.provider] || 'Gemini')];
  if (!hasKey) {
    N.keepAwake(false); N.lockMode(false);
    openSheet(`<h3>AI 키부터 넣자</h3><p class="lead">친구가 말을 하려면 AI 키가 있어야 한다. Gemini나 Groq에서 무료로 받아서 설정에 붙여 넣으면 된다.</p><div class="actions"><button class="btn ghost" data-x="c">나중에</button><button class="btn accent" data-x="go">설정 열기</button></div>`, (sh, close) => {
      sh.addEventListener('click', (e) => { const x = e.target.closest('[data-x]'); if (!x) return; close(); if (x.dataset.x === 'go') go('settings'); });
    });
    return;
  }

  let perms = {};
  try { perms = JSON.parse(N.perms()); } catch (e) {}
  let voice = perms.stt !== false;
  if (voice && !perms.mic) {
    try { voice = (await nAsync('askPerm', 'mic')) === 'granted'; } catch (e) { voice = false; }
    if (!voice) toast('마이크가 꺼져 있어서 키보드로 통화한다', 3500);
  }

  const memory = getMemory();
  const seed = pickSeed(f);
  call = {
    id: 'c' + Date.now(), who, f, mode, at: Date.now(), started: 0,
    system: personaPrompt(f, { nick: S.nick, mode, seed, memory, minutes: S.minutes, level: S.level, slang: S.slang }),
    msgs: [], lines: [], slang: [], state: 'idle', voice, captions: S.captions,
    limit: S.minutes * 60, wrapSent: false, endPending: false, ended: false, retries: 0,
    ttsId: null, offs: []
  };
  buildCallUI();
  N.keepAwake(true);
  N.bars(false);
  document.body.classList.add('oncall');
  call.started = Date.now();
  call.tick = setInterval(tick, 1000);
  tick();

  call.offs.push(on('tts', onTts));
  call.offs.push(on('stt', onStt));

  const opener = mode === 'incoming'
    ? '[The call just connected. You called them. Say hi and get the conversation going.]'
    : '[They just called you and you picked up. Answer like a friend picking up the phone.]';
  call.msgs.push({ role: 'user', text: opener });
  aiTurn();
}

function buildCallUI() {
  const f = call.f;
  const el = document.createElement('div');
  el.className = 'full call';
  el.style.setProperty('--c', f.color);
  el.style.setProperty('--k', f.ink);
  el.style.setProperty('--c2', f.id === 'jordan' ? '#8fb0ff' : f.color);
  el.innerHTML = `
    <div class="head">${avatar(f.id)}<div><div class="nm">${f.name}</div><div class="tm" id="ctime">연결 중</div></div></div>
    <div class="bar"><i id="cbar"></i></div>
    <div class="feed" id="feed"></div>
    <div class="dock">
      <div class="state" id="cstate"></div>
      <div class="chips">
        <button class="chip" data-c="cc" aria-pressed="${call.captions}">${ICON.cc}자막</button>
        <button class="chip" data-c="hint">${ICON.bulb}뭐라고 하지?</button>
      </div>
      <div class="controls">
        <button class="ctl hang" data-c="hang" aria-label="끊기">${ICON.end}</button>
        <button class="mic" id="mic" data-c="mic" aria-label="말하기">${ICON.mic}</button>
        <button class="ctl" data-c="kbd" aria-label="키보드">${ICON.kbd}</button>
      </div>
    </div>`;
  document.body.appendChild(el);
  call.el = el;
  el.addEventListener('click', (e) => {
    const sl = e.target.closest('.sl');
    if (sl) { toast(`<b>${esc(sl.dataset.t)}</b>${esc(sl.dataset.ko)}`, 3200); N.haptic(); return; }
    const veil = e.target.closest('.msg.veil');
    if (veil) { veil.classList.remove('veil'); return; }
    const b = e.target.closest('[data-c]');
    if (!b) return;
    const c = b.dataset.c;
    if (c === 'hang') hangUp('user');
    else if (c === 'mic') micTap();
    else if (c === 'kbd') typeSheet();
    else if (c === 'hint') hintSheet();
    else if (c === 'cc') {
      call.captions = !call.captions;
      b.setAttribute('aria-pressed', call.captions);
      $$('.msg.them', call.el).forEach((m) => m.classList.toggle('veil', !call.captions));
    }
  });
}

function setState(s, text) {
  if (!call) return;
  call.state = s;
  call.el.classList.toggle('speaking', s === 'speaking');
  const mic = $('#mic', call.el);
  mic.className = 'mic' + (s === 'listening' ? ' listening' : s === 'thinking' ? ' busy' : '');
  mic.innerHTML = s === 'listening' ? ICON.stop : ICON.mic;
  mic.style.setProperty('--lv', 1);
  const name = call.f.name;
  const def = {
    thinking: `${name}가 생각하는 중`,
    speaking: `${name}가 말하는 중 · 마이크 누르면 끊고 말할 수 있다`,
    listening: S.handsfree ? '듣는 중 · 말 끝나면 알아서 보낸다' : '듣는 중 · 다 말하면 네모를 눌러라',
    idle: call.voice ? '마이크 누르고 말해라' : '키보드로 답해라'
  };
  $('#cstate', call.el).textContent = text || def[s] || '';
}

function tick() {
  if (!call || !call.started) return;
  const el = (Date.now() - call.started) / 1000;
  const t = $('#ctime', call.el);
  if (t) t.textContent = `${fmtDur(el)} / ${fmtDur(call.limit)}`;
  const b = $('#cbar', call.el);
  if (b) b.style.width = Math.min(100, (el / call.limit) * 100) + '%';
  if (el > call.limit + 90 && !call.ended) hangUp('time');
}

function feedEl() { return $('#feed', call.el); }
function scrollFeed() { const f = feedEl(); f.scrollTop = f.scrollHeight; }

function highlight(text, slang) {
  let html = esc(text);
  const terms = (slang || []).filter((s) => s && s.term).sort((a, b) => b.term.length - a.term.length);
  const done = new Set();
  for (const s of terms) {
    const t = esc(s.term);
    if (done.has(t.toLowerCase())) continue;
    const re = new RegExp('(^|[^\\w])(' + t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ')(?![\\w])', 'i');
    if (re.test(html)) {
      html = html.replace(re, (m, pre, w) => `${pre}<button class="sl" data-t="${esc(s.term)}" data-ko="${esc(s.ko || '')}">${w}</button>`);
      done.add(t.toLowerCase());
    }
  }
  return html;
}

function addLine(me, text, slang) {
  const m = document.createElement('div');
  m.className = 'msg ' + (me ? 'me' : 'them') + (!me && !call.captions ? ' veil' : '');
  m.innerHTML = me ? esc(text) : highlight(text, slang);
  feedEl().appendChild(m);
  scrollFeed();
  call.lines.push({ me, t: text });
  return m;
}
function addNote(text) {
  const m = document.createElement('div');
  m.className = 'msg note';
  m.textContent = text;
  feedEl().appendChild(m);
  scrollFeed();
}
function showTyping(on) {
  const ex = $('.typing', call.el);
  if (on && !ex) {
    const d = document.createElement('div');
    d.className = 'typing';
    d.innerHTML = '<i></i><i></i><i></i>';
    feedEl().appendChild(d);
    scrollFeed();
  } else if (!on && ex) ex.remove();
}

async function aiTurn() {
  if (!call || call.ended) return;
  const me = call;
  setState('thinking');
  showTyping(true);
  let out = null, err = null;
  for (let attempt = 0; attempt < 2 && !out; attempt++) {
    try {
      const raw = await askAI(me.system, me.msgs.slice(-30), { maxTokens: 400 });
      out = parseJSON(raw);
      if (!out || !out.say) {
        const plain = String(raw || '').replace(/[{}"]/g, '').trim();
        out = plain ? { say: plain, slang: [], end: false } : null;
      }
    } catch (e) {
      err = e;
      if (/QUOTA|BUSY|TIMEOUT|EMPTY/.test(e.message) && attempt === 0) await sleep(1500);
      else break;
    }
  }
  if (call !== me || me.ended) return;
  showTyping(false);
  if (!out) {
    const ep = errParts(err);
    addNote(ep.text + (ep.detail ? '\n' + ep.detail : ''));
    setState('idle', '다시 말하거나 키보드로 보내 봐라');
    return;
  }
  const say = String(out.say).replace(/\s+/g, ' ').trim();
  const slang = Array.isArray(out.slang) ? out.slang.filter((s) => s && s.term && say.toLowerCase().includes(String(s.term).toLowerCase())) : [];
  me.msgs.push({ role: 'assistant', text: say });
  addLine(false, say, slang);
  for (const s of slang) if (!me.slang.some((x) => x.term.toLowerCase() === s.term.toLowerCase())) me.slang.push({ term: s.term, ko: s.ko || '' });
  if (out.end === true) me.endPending = true;
  setState('speaking');
  me.ttsId = N.speak(say, me.who, S.rate);
}

function onTts(d) {
  if (!call || call.ended || d.id !== call.ttsId) return;
  if (d.state === 'done' || d.state === 'error') {
    call.ttsId = null;
    if (d.state === 'error' && d.code === -100) addNote('폰 음성(TTS)이 아직 준비가 안 됐다. 자막으로 읽어라.');
    if (call.endPending) { setTimeout(() => hangUp('friend'), 900); return; }
    afterFriendSpoke();
  } else if (d.state === 'stopped') {
    call.ttsId = null;
  }
}
function afterFriendSpoke() {
  if (!call || call.ended) return;
  if (call.voice && S.handsfree) startListening();
  else setState('idle');
}

function startListening() {
  if (!call || call.ended) return;
  call.partial = null;
  setState('listening');
  N.listen();
}
function liveBubble(text) {
  if (!call.partial) {
    call.partial = document.createElement('div');
    call.partial.className = 'msg me live';
    feedEl().appendChild(call.partial);
  }
  call.partial.textContent = text || '…';
  scrollFeed();
}
function dropLive() { if (call && call.partial) { call.partial.remove(); call.partial = null; } }

function onStt(d) {
  if (!call || call.ended) return;
  if (d.type === 'rms' && call.state === 'listening') {
    const lv = 1 + Math.max(0, Math.min(10, d.v)) / 22;
    $('#mic', call.el).style.setProperty('--lv', lv.toFixed(2));
  } else if (d.type === 'begin') {
    liveBubble('');
  } else if (d.type === 'partial' && call.state === 'listening') {
    if (d.text) liveBubble(d.text);
  } else if (d.type === 'final') {
    const text = (d.text || '').trim();
    dropLive();
    if (!text) { listenAgainOrIdle('안 들렸다. 마이크 누르고 다시 말해 봐라'); return; }
    call.retries = 0;
    userSaid(text);
  } else if (d.type === 'error') {
    dropLive();
    const c = d.code;
    if (c === 5) return; // cancelled on purpose
    if (c === 6 || c === 7) { listenAgainOrIdle('안 들렸다. 마이크 누르고 다시 말해 봐라'); return; }
    if (c === 8) { setTimeout(() => { if (call && call.state === 'listening') N.listen(); }, 400); return; }
    if (c === 9) { call.voice = false; setState('idle', '마이크 권한이 없다. 키보드로 답해라'); return; }
    if (c === 12 || c === 13) { call.voice = false; setState('idle', '이 폰에서 영어 음성 인식을 못 쓴다. 키보드로 답해라'); return; }
    if (c === -1) { call.voice = false; setState('idle', '음성 인식 앱이 없다. 키보드로 답해라'); return; }
    setState('idle', '음성 인식이 끊겼다. 마이크 다시 눌러라');
  }
}
function listenAgainOrIdle(msg) {
  if (S.handsfree && call.retries < 1) { call.retries++; startListening(); return; }
  call.retries = 0;
  setState('idle', msg);
}

function userSaid(text) {
  if (!call || call.ended) return;
  addLine(true, text);
  let msg = text;
  const elapsed = (Date.now() - call.started) / 1000;
  if (!call.wrapSent && elapsed >= call.limit - 40) {
    call.wrapSent = true;
    msg += '\n[Time is almost up. Start wrapping up naturally now and say goodbye within your next one or two turns.]';
  } else if (call.wrapSent && elapsed >= call.limit + 30) {
    msg += '\n[Out of time. Say a quick, warm goodbye now and set end to true.]';
  }
  call.msgs.push({ role: 'user', text: msg });
  aiTurn();
}

function micTap() {
  if (!call || call.ended) return;
  if (!call.voice) { typeSheet(); return; }
  if (call.state === 'listening') { N.stopListen(); setState('thinking', '알아듣는 중'); return; }
  if (call.state === 'thinking') return;
  if (call.state === 'speaking') { N.stopSpeak(); call.ttsId = null; if (call.endPending) { hangUp('friend'); return; } }
  call.retries = 0;
  startListening();
}

function typeSheet() {
  if (!call) return;
  if (call.state === 'listening') N.cancelListen();
  if (call.state === 'speaking') { N.stopSpeak(); call.ttsId = null; }
  dropLive();
  if (call.state !== 'thinking') setState('idle', '키보드로 답하는 중');
  openSheet(`<h3>영어로 써서 보내기</h3><p class="lead">쓴 문장은 내가 말한 걸로 친다.</p><textarea class="input" id="tx" rows="3" style="height:auto;padding:12px 14px;resize:none" placeholder="Type what you want to say" autocapitalize="sentences"></textarea><div class="actions"><button class="btn accent block" data-x="send">보내기</button></div>`, (sh, close) => {
    const tx = $('#tx', sh);
    setTimeout(() => tx.focus(), 250);
    sh.addEventListener('click', (e) => {
      if (!e.target.closest('[data-x="send"]')) return;
      const v = tx.value.trim();
      if (!v) return;
      close();
      if (call && call.state !== 'thinking') userSaid(v);
    });
  });
}

async function hintSheet() {
  if (!call) return;
  const me = call;
  const recent = me.lines.slice(-8).map((l) => `${l.me ? 'Student' : me.f.name}: ${l.t}`).join('\n') || `${me.f.name} just picked up.`;
  openSheet(`<h3>이렇게 말해 봐라</h3><p class="lead">하나 골라서 소리 내서 말하면 된다.</p><div id="hints"><div class="sk" style="width:80%"></div><div class="sk" style="width:55%"></div><div class="sk" style="width:70%;margin-top:26px"></div><div class="sk" style="width:45%"></div></div>`, async (sh, close) => {
    try {
      const raw = await askAI(hintPrompt(me.f, { level: S.level }), [{ role: 'user', text: recent }], { maxTokens: 300 });
      const j = parseJSON(raw);
      const opts = (j && j.options) || [];
      if (!opts.length) throw new Error('EMPTY');
      $('#hints', sh).innerHTML = opts.slice(0, 3).map((o, i) => `<div class="phrase" style="flex-direction:column;align-items:flex-start;gap:2px"><div class="en" style="font-size:18px">${esc(o.en)}</div><div class="ko" style="text-align:left">${esc(o.ko)}</div><button class="btn line small" style="margin-top:8px" data-say="${i}">이걸로 보내기</button></div>`).join('');
      sh.addEventListener('click', (e) => {
        const b = e.target.closest('[data-say]');
        if (!b) return;
        close();
        if (call === me && me.state !== 'thinking') {
          if (me.state === 'listening') N.cancelListen();
          if (me.state === 'speaking') { N.stopSpeak(); me.ttsId = null; }
          dropLive();
          userSaid(opts[+b.dataset.say].en);
        }
      });
    } catch (err) {
      $('#hints', sh).innerHTML = `<p class="muted">${errHtml(err)}</p>`;
    }
  });
}

function hangUp(by) {
  if (!call || call.ended) return;
  const me = call;
  me.ended = true;
  clearInterval(me.tick);
  me.offs.forEach((f) => f());
  N.stopSpeak();
  N.cancelListen();
  N.keepAwake(false);
  N.lockMode(false);
  closeSheet();
  document.body.classList.remove('oncall');
  const dur = me.started ? (Date.now() - me.started) / 1000 : 0;
  const rec = { id: me.id, who: me.who, at: me.at, dur, status: 'done', mode: me.mode, lines: me.lines, slang: me.slang, fb: null, topic: '' };
  addCall(rec);
  addToSlangbook(me.slang, me.who);
  me.el.remove();
  call = null;
  N.bars(!isDark());
  showFeedback(rec, true);
}

/* ---------- feedback ---------- */
let fbEl = null;
function closeFeedback() { if (fbEl) { fbEl.remove(); fbEl = null; render(); return true; } return false; }

function showFeedback(rec, fresh) {
  closeFeedback();
  const f = FRIENDS[rec.who] || FRIENDS.maya;
  const el = document.createElement('div');
  el.className = 'full fb';
  fbEl = el;
  const said = rec.lines.filter((l) => l.me).length;
  el.innerHTML = `
    <div class="bar2"><span class="small muted">${relDay(rec.at)} ${clock(rec.at)}</span><button class="close" data-x="close" aria-label="닫기">${ICON.close}</button></div>
    <div class="hero">${avatar(f.id)}<div><div class="t">${fresh ? '통화 끝' : esc(rec.topic || f.name + '와 통화')}</div><div class="s">${f.name} · <span class="mono">${fmtDur(rec.dur)}</span> · 내가 ${said}번 말함</div></div></div>
    <div id="fbbody"></div>
    ${rec.lines.length ? '<button class="toggle-tr" data-x="tr">대화 전체 보기</button><div class="transcript" id="tr" hidden></div>' : ''}
    <div style="margin-top:30px"><button class="btn accent block" data-x="again">${ICON.phone}${f.name}에게 다시 걸기</button></div>`;
  document.body.appendChild(el);
  const body = $('#fbbody', el);
  if (rec.fb) paintFeedback(body, rec.fb);
  else if (said === 0) body.innerHTML = '<div class="note">이번엔 거의 말을 안 해서 피드백할 게 없다. 다음엔 한 문장이라도 먼저 던져 봐라.</div>';
  else loadFeedback(rec, body);

  el.addEventListener('click', (e) => {
    const sl = e.target.closest('.sl');
    const x = e.target.closest('[data-x]');
    if (!x) return;
    if (x.dataset.x === 'close') closeFeedback();
    else if (x.dataset.x === 'again') { closeFeedback(); startCall(f.id, 'outgoing'); }
    else if (x.dataset.x === 'retry') loadFeedback(rec, body);
    else if (x.dataset.x === 'tr') {
      const tr = $('#tr', el);
      tr.hidden = !tr.hidden;
      x.textContent = tr.hidden ? '대화 전체 보기' : '대화 접기';
      if (!tr.hidden && !tr.childElementCount) tr.innerHTML = rec.lines.map((l) => `<div class="ln ${l.me ? 'me' : ''}"><b>${l.me ? '나' : f.name}</b>${esc(l.t)}</div>`).join('');
    }
  });
}

async function loadFeedback(rec, body) {
  const f = FRIENDS[rec.who] || FRIENDS.maya;
  body.innerHTML = `<div class="note"><div class="sk" style="width:92%"></div><div class="sk" style="width:76%"></div><div class="sk" style="width:58%"></div></div><h4>더 자연스럽게</h4><div class="sk" style="width:64%"></div><div class="sk" style="width:84%"></div><div class="sk" style="width:50%"></div>`;
  const mem = getMemory();
  const transcript = rec.lines.map((l) => `${l.me ? 'Me' : f.name}: ${l.t}`).join('\n') +
    '\n\n---\nWhat the friends already remember (friend ids: ' + FRIEND_IDS.join(', ') + '; this call was with ' + f.id + '):\n' +
    JSON.stringify({ facts: mem.facts.map((x) => x.t), threads: mem.threads.map((x) => ({ t: x.t, who: x.who })) });
  try {
    const raw = await askAI(feedbackPrompt(f, { level: S.level }), [{ role: 'user', text: transcript }], { maxTokens: 1500 });
    const fb = parseJSON(raw);
    if (!fb || !fb.note) throw new Error('EMPTY');
    if (!rec.memDone && fb.memory) { mergeMemory(fb.memory, rec.who); rec.memDone = true; }
    const fbSave = Object.assign({}, fb);
    delete fbSave.memory;
    updateCall(rec.id, { fb: fbSave, topic: String(fb.topic || '').slice(0, 60), memDone: !!rec.memDone });
    rec.fb = fb;
    addToSlangbook((fb.slang || []).map((s) => ({ term: s.term, ko: s.ko, ex: s.ex, when: s.when })).filter((s) => !rec.slang.some((x) => x.term.toLowerCase() === String(s.term || '').toLowerCase())), rec.who);
    // enrich examples for terms already counted during the call
    const book = db.get('slangbook', {});
    for (const s of fb.slang || []) { const k = String(s.term || '').toLowerCase().trim(); if (!book[k]) continue; if (s.ex && !book[k].ex) book[k].ex = s.ex; if (s.when && !book[k].when) book[k].when = s.when; if (s.ko) book[k].ko = s.ko; }
    db.set('slangbook', book);
    if (fbEl && body.isConnected) paintFeedback(body, fb);
  } catch (err) {
    if (body.isConnected) body.innerHTML = `<div class="note">${errHtml(err)}</div><button class="btn line small" style="margin-top:12px" data-x="retry">다시 만들기</button>`;
  }
}

function paintFeedback(body, fb) {
  const fixes = (fb.fixes || []).filter((x) => x && x.better);
  const slang = (fb.slang || []).filter((x) => x && x.term);
  const phrases = (fb.phrases || []).filter((x) => x && x.en);
  body.innerHTML = `
    <div class="note">${esc(fb.note)}</div>
    ${fixes.length ? `<h4>더 자연스럽게</h4>${fixes.map((x) => `<div class="fix">${x.said ? `<div class="said">${esc(x.said)}</div>` : ''}<div class="better">${esc(x.better)}</div>${x.why ? `<div class="why">${esc(x.why)}</div>` : ''}</div>`).join('')}` : ''}
    ${slang.length ? `<h4>오늘 나온 표현</h4>${slang.map((s) => `<div class="slang"><div class="term">${esc(s.term)}</div><div class="ko">${esc(s.ko)}</div>${s.when ? `<div class="when">${esc(s.when)}</div>` : ''}${s.ex ? `<div class="ex">${esc(s.ex)}</div>` : ''}</div>`).join('')}` : ''}
    ${phrases.length ? `<h4>써먹을 표현</h4>${phrases.map((p) => `<div class="phrase"><div class="en">${esc(p.en)}</div><div class="ko">${esc(p.ko)}</div></div>`).join('')}` : ''}`;
}

/* ---------- launch, back, resume ---------- */
function handleLaunch(json) {
  let d = null;
  try { d = typeof json === 'string' ? JSON.parse(json) : json; } catch (e) {}
  if (!d || !d.action) return;
  if (d.action === 'ring') showIncoming(d.who, d.at, true);
  else if (d.action === 'answer') { closeFeedback(); startCall(d.who, 'incoming'); }
}
on('launch', handleLaunch);
on('ringend', () => {
  if (ringing) { clearTimeout(ringing.timeout); ringing.el.remove(); ringing = null; N.keepAwake(false); N.lockMode(false); N.bars(!isDark()); }
  absorbEvents();
  render();
});
on('resume', () => { absorbEvents(); if (!call && !ringing && !fbEl) render(); });
on('pause', () => { if (call && call.state === 'listening') N.cancelListen(); });

window.__back = () => {
  if (closeSheet()) return true;
  if (ringing) return true;
  if (call) { hangUp('user'); return true; }
  if (closeFeedback()) return true;
  if (tab !== 'home') { go('home'); return true; }
  return false;
};

function boot() {
  $('#tabs').innerHTML = `<div class="inner">
    <button data-t="home" aria-current="page">${ICON.home}홈</button>
    <button data-t="log">${ICON.log}기록</button>
    <button data-t="settings">${ICON.gear}설정</button></div>`;
  $('#tabs').addEventListener('click', (e) => { const b = e.target.closest('[data-t]'); if (b) go(b.dataset.t); });
  N.bars(!isDark());
  absorbEvents();
  render();
  N.ready();
  const l = N.consumeLaunch();
  if (l) handleLaunch(l);
  // keep the native alarm in step with what's saved here
  N.saveSchedules(JSON.stringify(getSchedules()));
}
boot();
