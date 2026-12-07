// SurveyHub patient renderer: draws any survey from its JSON definition
// (config/surveys/<CODE>.json), checks the answers, and hands each finished
// survey to the app. No framework and no build step: edit and reload.
//
// On the tablet, `window.AndroidKiosk` is the native bridge (KioskBridge.kt).
// In a desktop browser (tools/preview.py) a stand-in bridge is used instead,
// configured from the URL: ?surveys=PDSS,CSHQ&lang=ko

(function () {
  'use strict';

  // ── Bridge ────────────────────────────────────────────────────────────────
  const bridge = window.AndroidKiosk || previewBridge();

  function previewBridge() {
    const q = new URLSearchParams(location.search);
    return {
      sessionJson: () => JSON.stringify({
        patientId: 'PREVIEW', patientName: 'Preview Patient',
        lang: q.get('lang') || 'en',
        languages: (q.get('languages') || 'en,ko').split(','),
        surveys: (q.get('surveys') || 'PDSS').split(','),
      }),
      saveSurvey: (code, json) => { console.log('saveSurvey', code, json); return '{}'; },
      goHome: () => location.reload(),
    };
  }

  const session = JSON.parse(bridge.sessionJson());
  const state = {
    lang: session.lang || 'en',
    index: 0,
    defs: {},            // code → definition
    answers: {},         // code → { itemId: value }
    showErrors: false,
  };

  // ── Helpers ───────────────────────────────────────────────────────────────
  const $app = document.getElementById('app');

  function t(key, vars) {
    const table = window.SH_I18N[state.lang] || window.SH_I18N.en;
    let s = table[key] || window.SH_I18N.en[key] || key;
    Object.entries(vars || {}).forEach(([k, v]) => { s = s.replace('{' + k + '}', v); });
    return s;
  }

  /** A {lang: text} map in the current language (falls back to English, then anything). */
  function tx(map) {
    if (!map) return '';
    return map[state.lang] || map.en || Object.values(map)[0] || '';
  }

  function el(tag, attrs, ...children) {
    const e = document.createElement(tag);
    Object.entries(attrs || {}).forEach(([k, v]) => {
      if (k === 'class') e.className = v;
      else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
      else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
    });
    children.flat().forEach(c => { if (c != null) e.append(c.nodeType ? c : String(c)); });
    return e;
  }

  const code = () => session.surveys[state.index];
  const def = () => state.defs[code()];
  const ans = () => (state.answers[code()] = state.answers[code()] || {});

  function optionsFor(d, item) {
    return item.options || (item.scale && d.scales && d.scales[item.scale] && d.scales[item.scale].options) || [];
  }

  function answerable(d) {
    return d.sections.flatMap(s => s.items).filter(i => i.type !== 'note');
  }

  // ── Validation (mirrors SurveyScoring.kt on the Hub) ─────────────────────
  function numberProblem(item, v) {
    if (v === undefined || v === '' || (item.noneOption && v === item.noneOption.value)) return null;
    const n = parseInt(v, 10);
    if (item.max != null && n > item.max) return t('tooHigh', { max: item.max });
    if (item.min != null && n < item.min) return t('tooLow', { min: item.min });
    return null;
  }

  function problems(d, a) {
    const missing = answerable(d).filter(i => i.required !== false && (a[i.id] === undefined || a[i.id] === ''));
    const ranges = answerable(d).filter(i => i.type === 'number' && numberProblem(i, a[i.id]));
    const over = (d.constraints || []).filter(c =>
      c.items.reduce((s, id) => s + (parseInt(a[id], 10) || 0), 0) > c.maxSum);
    return { missing, ranges, over };
  }

  // ── Rendering ─────────────────────────────────────────────────────────────
  function render() {
    const d = def();
    const a = ans();
    const p = problems(d, a);
    const badIds = new Set(state.showErrors ? [...p.missing, ...p.ranges].map(i => i.id) : []);
    const overIds = new Set(p.over.flatMap(c => c.items));
    const total = session.surveys.length;

    $app.replaceChildren(
      el('header', { class: 'top' },
        el('div', { class: 'progress' }, t('surveyOf', { n: state.index + 1, total })),
        languageSwitch()),
      el('h1', {}, tx(d.title)),
      d.instructions && tx(d.instructions) ? el('p', { class: 'instructions' }, tx(d.instructions)) : null,
      d.license && d.license.textIncluded === false ? el('p', { class: 'licensed' }, t('licensedNotice')) : null,
      ...d.sections.map(s => el('section', {},
        tx(s.title) ? el('h2', {}, tx(s.title)) : null,
        ...s.items.map(item => renderItem(d, item, a, badIds.has(item.id), overIds.has(item.id))))),
      el('div', { class: 'messages' },
        ...p.over.map(c => el('div', { class: 'error' }, '⚠ ' + t('over', { label: tx(c.label) || c.id }))),
        state.showErrors && p.missing.length ? el('div', { class: 'error' }, t('missing', { n: p.missing.length })) : null),
      el('nav', { class: 'bottom' },
        el('button', { class: 'secondary', onclick: back, disabled: state.index === 0 }, t('back')),
        el('button', { class: 'primary', onclick: next }, state.index === total - 1 ? t('finish') : t('next'))),
    );
  }

  function languageSwitch() {
    const langs = session.languages || [];
    if (langs.length < 2) return null;
    return el('div', { class: 'lang' },
      ...langs.map(l => el('button', {
        class: l === state.lang ? 'chip on' : 'chip',
        onclick: () => { state.lang = l; render(); },
      }, l.toUpperCase())));
  }

  function renderItem(d, item, a, bad, over) {
    if (item.type === 'note') return el('div', { class: 'note' }, tx(item.text));
    const label = [item.number, tx(item.text)].filter(Boolean).join(' ') || '#' + item.id;
    const set = v => {
      if (v === undefined || v === '') delete a[item.id]; else a[item.id] = v;
      render();
    };
    const card = el('div', { class: 'item' + (bad ? ' bad' : '') + (over ? ' over' : ''), 'data-item': item.id },
      el('div', { class: 'q' }, label));
    const v = a[item.id];

    switch (item.type) {
      case 'choice':
        card.append(el('div', { class: 'options' }, ...optionsFor(d, item).map(o =>
          el('button', { class: 'opt' + (v === o.value ? ' on' : ''), onclick: () => set(o.value) },
            tx(o.label) || o.value))));
        break;
      case 'multi': {
        const picked = v ? v.split(',') : [];
        const max = item.maxSelect || Infinity;
        if (item.maxSelect) card.append(el('div', { class: 'hint' }, t('chooseUpTo', { n: item.maxSelect })));
        card.append(el('div', { class: 'options' }, ...optionsFor(d, item).map(o => {
          const on = picked.includes(o.value);
          return el('button', {
            class: 'opt' + (on ? ' on' : ''),
            disabled: !on && picked.length >= max,
            onclick: () => {
              const next = on ? picked.filter(x => x !== o.value) : [...picked, o.value];
              const order = optionsFor(d, item).map(x => x.value);
              set(next.sort((x, y) => order.indexOf(x) - order.indexOf(y)).join(','));
            },
          }, tx(o.label) || o.value);
        })));
        break;
      }
      case 'number':
      case 'text': {
        const isNone = item.noneOption && v === item.noneOption.value;
        const input = el('input', {
          type: 'text',
          inputmode: item.type === 'number' ? 'numeric' : 'text',
          value: isNone ? '' : (v || ''),
          disabled: isNone,
          onchange: e => {
            const raw = item.type === 'number' ? e.target.value.replace(/\D/g, '') : e.target.value.trim();
            set(raw);
          },
        });
        const row = el('div', { class: 'inputs' }, input, tx(item.unit) ? el('span', { class: 'unit' }, tx(item.unit)) : null);
        if (item.noneOption) {
          row.append(el('label', { class: 'none' },
            el('input', { type: 'checkbox', checked: isNone, onchange: e => set(e.target.checked ? item.noneOption.value : '') }),
            ' ' + (tx(item.noneOption.label) || item.noneOption.value)));
        }
        card.append(row);
        const range = item.type === 'number' ? numberProblem(item, v) : null;
        if (range) card.append(el('div', { class: 'error' }, range));
        break;
      }
      case 'time':
        card.append(el('div', { class: 'inputs' },
          el('input', { type: 'time', value: v || '', onchange: e => set(e.target.value) })));
        break;
      case 'duration': {
        const total = v ? parseInt(v, 10) : NaN;
        const h = el('input', { type: 'text', inputmode: 'numeric', class: 'short', value: isNaN(total) ? '' : Math.floor(total / 60) });
        const m = el('input', { type: 'text', inputmode: 'numeric', class: 'short', value: isNaN(total) ? '' : total % 60 });
        const update = () => {
          const hh = parseInt(h.value.replace(/\D/g, ''), 10);
          const mm = parseInt(m.value.replace(/\D/g, ''), 10);
          set(isNaN(hh) && isNaN(mm) ? '' : String((hh || 0) * 60 + (mm || 0)));
        };
        h.addEventListener('change', update);
        m.addEventListener('change', update);
        card.append(el('div', { class: 'inputs' }, h, el('span', { class: 'unit' }, t('hours')), m, el('span', { class: 'unit' }, t('minutes'))));
        break;
      }
    }
    return card;
  }

  // ── Navigation ────────────────────────────────────────────────────────────
  function back() {
    if (state.index === 0) return;
    state.index -= 1;
    state.showErrors = false;
    render();
    window.scrollTo(0, 0);
  }

  function next() {
    const p = problems(def(), ans());
    if (p.missing.length || p.ranges.length || p.over.length) {
      state.showErrors = true;
      render();
      const first = $app.querySelector('.item.bad, .item.over');
      if (first) first.scrollIntoView({ behavior: 'smooth', block: 'center' });
      return;
    }
    const last = state.index === session.surveys.length - 1;
    if (last && !window.confirm(t('confirmFinish'))) return;
    bridge.saveSurvey(code(), JSON.stringify({ lang: state.lang, answers: ans() }), false);
    if (last) return done();
    state.index += 1;
    state.showErrors = false;
    render();
    window.scrollTo(0, 0);
  }

  function done() {
    $app.replaceChildren(el('div', { class: 'done' },
      el('h1', {}, t('doneTitle')),
      el('p', {}, t('doneBody')),
      el('button', { class: 'primary big', onclick: () => bridge.goHome() }, t('doneButton')),
      el('p', { class: 'hint' }, t('doneHint'))));
  }

  // Hardware back button (wired from MainActivity): previous survey, never exit.
  window.shBack = back;

  // ── Start ─────────────────────────────────────────────────────────────────
  Promise.all(session.surveys.map(c =>
    fetch('../surveys/' + encodeURIComponent(c) + '.json')
      .then(r => { if (!r.ok) throw new Error(c); return r.json(); })
      .then(d => { state.defs[c] = d; })
      .catch(() => { throw new Error(c); })))
    .then(render)
    .catch(e => $app.replaceChildren(el('p', { class: 'error' }, t('loadError', { code: e.message }))));
})();
