// Runs a script that may look at the page and nothing else. The script never gets hold of anything real: what it sees of the page are
// stand-ins that answer reading and refuse everything else, and no other name exists for it.
(() => {
  'use strict';
  const G = globalThis;
  if (G.__ezerReadRun) return;
__DOM__
__SELECTORS__
__CLOSED__
  const NETWORK = new Set(__NETWORK__), DENIED = new Set(__DENIED__), OPEN_PROPS = new Set(__OPEN_PROPS__);
  const METHODS = new Map(Object.entries(__METHODS__).map(([type, names]) => [type, new Set(names)])), ANYWHERE = new Set(__ANYWHERE__);
  const { MASK, read, kind, tag, secret } = dom;
  const later = G.setTimeout.bind(G);

  // Whether a script runs at all: nothing that is left of an earlier one may go on.
  let running = null;

  const refusals = new WeakMap();
  const refusal = (code, text) => { const e = new Error(code + ': ' + text); refusals.set(e, code); return e; };
  const live = () => { if (!running) throw refusal('script_ended', 'the script is over'); };
  const readOnly = (what) => { live(); throw refusal('read_only', __READ_ONLY__ + (what ? ' (' + String(what) + ')' : '')); };
  const offline = () => { live(); throw refusal('blocked_network', __NO_NETWORK__); };
  const refusing = (name) => function () { readOnly(name); };

  const hasOwn = (o, name) => Object.prototype.hasOwnProperty.call(o, name);
  const { getPrototypeOf, freeze } = Object;
  const { freezeAll, builtIn, scope, compile, lineOf } = closed(refusing('code from text'));

  const real = new WeakMap(), standIns = new WeakMap();

  // The element that a piece of text or an attribute belonged to when it was seen, because one that was taken out no longer knows.
  const homes = new WeakMap();
  const home = (n) => {
    const now = kind(n) === 2 ? read(n, 'ownerElement') : read(n, 'parentNode');
    if (now) homes.set(n, now);
    return now || homes.get(n) || null;
  };
  const isText = (n) => kind(n) === 3 || kind(n) === 4;
  const isHidden = (n) => {
    const h = home(n);
    return !!h && secret(h) && (isText(n) || read(n, 'name').toLowerCase() === 'value');
  };

  const isPlain = (o) => { const p = getPrototypeOf(o); return p === null || (o !== G && getPrototypeOf(p) === null); };
  const copyOf = (o) => Object.fromEntries(Object.entries(o).map(([k, v]) => [k, NETWORK.has(k) ? function () { offline(); } : wrap(v)]));

  // Everything that comes from the page passes here on its way to the script.
  const wrap = (v) => {
    // `document.all` says it is undefined and is not.
    if (typeof v === 'undefined') return undefined;
    if (v === null || (typeof v !== 'object' && typeof v !== 'function') || real.has(v)) return v;
    if (typeof v === 'function') return refusing(v.name);
    if (Array.isArray(v)) return v.map(wrap);
    if (Object.prototype.toString.call(v) === '[object Date]') return new Date(+v);
    if (isPlain(v)) return copyOf(v);
    // Remembers where it belongs, and whether that is a secret field, while it still knows.
    if (kind(v) === 2 || isText(v)) isHidden(v);
    let s = standIns.get(v);
    if (!s) {
      s = new Proxy({}, standInFor(v));
      real.set(s, v);
      standIns.set(v, s);
    }
    return s;
  };

  const typesOf = (o) => {
    const names = [];
    for (let p = getPrototypeOf(o); p; p = getPrototypeOf(p)) { const c = Object.getOwnPropertyDescriptor(p, 'constructor'); if (c && typeof c.value === 'function') names.push(c.value.name); }
    return names;
  };
  const known = new WeakMap();
  const mayCall = (o, name) => {
    if (o === G) return ANYWHERE.has(name);
    const p = getPrototypeOf(o);
    if (!known.has(p)) known.set(p, typesOf(o));
    return known.get(p).some((type) => METHODS.has(type) && METHODS.get(type).has(name));
  };

  const itemsOf = (o) => Array.from(o, wrap);
  const isList = (o) => o !== G && Symbol.iterator in o;
  const LISTS = {
    forEach: (o) => (f, self) => itemsOf(o).forEach((x, i) => Reflect.apply(f, self, [x, i, wrap(o)])),
    values: (o) => () => itemsOf(o).values(), keys: (o) => () => itemsOf(o).keys(), entries: (o) => () => itemsOf(o).entries(),
  };
  const BY_SELECTOR = new Set(['querySelector', 'querySelectorAll', 'closest', 'matches', 'webkitMatchesSelector']);

  const method = (o, name) => {
    if (hasOwn(LISTS, name) && isList(o)) return (...args) => { live(); return LISTS[name](o)(...args); };
    return (...args) => {
      live();
      // Turned into text once: a script could answer differently when it is asked again.
      const given = args.map((a) => (real.has(a) ? real.get(a) : a === null || typeof a !== 'object' && typeof a !== 'function' ? a : String(a)));
      if (BY_SELECTOR.has(name)) {
        given[0] = String(given[0]);
        if (selectsByValue(given[0])) throw refusal('invalid_selector', __BY_VALUE__);
      }
      const answer = dom.invoke(o, name, ...given);
      if (name.startsWith('getAttribute') && typeof answer === 'string' && answer && secret(o) && /(^|:)value$/i.test(String(given[given.length - 1]))) return MASK;
      return name === 'substringData' && isHidden(o) ? MASK : wrap(answer);
    };
  };

  const collapsed = (s) => s.replace(/[ \t\n\f\r]+/g, ' ').trim();
  const hasSecrets = (el) => dom.secretsIn(el).length > 0;
  const optionText = (o) => (hasSecrets(o) ? collapsed(dom.textOf(o)) : read(o, 'text'));
  const optionValue = (o) => (dom.attr(o, 'value') !== null || !hasSecrets(o) ? read(o, 'value') : optionText(o));

  // Properties that are made from the text inside. Undefined: the page's own answer is right.
  const madeOfText = (el, name) => {
    const t = tag(el);
    if (t === 'option') return name === 'text' ? optionText(el) : name === 'value' ? optionValue(el) : name === 'label' && !dom.attr(el, 'label') ? optionText(el) : undefined;
    if (t === 'select' && name === 'value') { const o = read(el, 'options')[read(el, 'selectedIndex')]; return o ? optionValue(o) : ''; }
    const text = (t === 'output' && (name === 'value' || name === 'defaultValue')) || (name === 'text' && (t === 'a' || t === 'title' || t === 'script'));
    return text && hasSecrets(el) ? dom.textOf(el) : undefined;
  };

  // What must not be shown as it is. Undefined: nothing to hide.
  const coveredValue = (o, name) => {
    const k = kind(o);
    if (k === 2) return ['value', 'nodeValue', 'textContent'].includes(name) && isHidden(o) ? MASK : undefined;
    if (k === 3 || k === 4) return ['data', 'nodeValue', 'textContent', 'wholeText', 'length'].includes(name) && isHidden(o) ? MASK : undefined;
    if (k !== 1 && k !== 9 && k !== 11) return undefined;
    if (k === 1) {
      if (secret(o) && !OPEN_PROPS.has(name)) {
        const own = Object.getOwnPropertyDescriptor(getPrototypeOf(o), name);
        if (own && own.get) return read(o, 'value') === '' && read(o, 'defaultValue') === '' ? undefined : MASK;
      }
      const made = madeOfText(o, name);
      if (made !== undefined) return made;
    }
    const text = dom.text(o, name);
    return text === null ? undefined : text;
  };

  const valueOf = (o, name) => {
    live();
    if (name === Symbol.iterator) return isList(o) ? () => { live(); return itemsOf(o).values(); } : undefined;
    if (typeof name === 'symbol') return undefined;
    if (NETWORK.has(name)) return function () { offline(); };
    if (DENIED.has(name)) return readOnly(name);
    if (name === 'constructor') return undefined;
    if (o === G && builtIn.has(name)) return G[name];
    if (o === G && hasOwn(given, name)) return given[name];
    if (name === 'toString' && !mayCall(o, name)) return () => { live(); return 'href' in o && !kind(o) ? String(read(o, 'href')) : Object.prototype.toString.call(o); };
    if (name === 'valueOf') return () => standIns.get(o);
    if (typeof kind(o) === 'number') { const c = coveredValue(o, name); if (c !== undefined) return c; }
    const v = o === G ? o[name] : read(o, name);
    if (typeof v !== 'function') return wrap(v);
    return mayCall(o, name) || (hasOwn(LISTS, name) && isList(o)) ? method(o, name) : refusing(name);
  };

  const standInFor = (o) => {
    const no = (t, name) => readOnly(typeof name === 'string' ? name : '');
    return {
      get: (t, name) => valueOf(o, name), has: (t, name) => { live(); return name in o; },
      ownKeys: () => { live(); return o === G ? [] : Reflect.ownKeys(o).filter((k) => typeof k === 'string'); },
      getOwnPropertyDescriptor: (t, name) => { live(); return o !== G && typeof name === 'string' && hasOwn(o, name) ? { value: valueOf(o, name), writable: true, enumerable: true, configurable: true } : undefined; },
      getPrototypeOf: () => { live(); return null; }, isExtensible: () => true,
      set: no, defineProperty: no, deleteProperty: no, setPrototypeOf: () => readOnly(), preventExtensions: () => readOnly(),
    };
  };

  // What a result looks like when it is a thing of the page and no text.
  const LONGEST = 2000;
  const shown = (o) => {
    const k = kind(o);
    if (k === 1) { const html = hasSecrets(o) ? dom.htmlOf(o) : read(o, 'outerHTML'); return html.length > LONGEST ? html.slice(0, LONGEST) + '...' : html; }
    if (k === 2) return read(o, 'name') + '=' + valueOf(o, 'value');
    if (k === 3 || k === 4) return valueOf(o, 'data');
    if (typeof k === 'number' || o === G) return Object.prototype.toString.call(o);
    if (isList(o)) return itemsOf(o);
    if (typeof o.toJSON === 'function') return copyOf(dom.invoke(o, 'toJSON'));
    return Object.fromEntries(Reflect.ownKeys(o).filter((x) => typeof x === 'string').map((x) => [x, valueOf(o, x)]));
  };
  const inJson = (key, v) => {
    if (real.has(v)) return shown(real.get(v));
    if (v instanceof Map) return Object.fromEntries(v);
    if (v instanceof Set) return [...v];
    return typeof v === 'bigint' ? String(v) : v;
  };

  const frozen = (v) => { if (v && typeof v === 'object') { Object.values(v).forEach(frozen); freeze(v); } return v; };

  let longestSleep = 0;
  const given = {
    document: wrap(document), window: wrap(G), location: wrap(G.location), state: {},
    sleep: (ms) => { live(); const run = running; return new Promise((ok, no) => later(() => (running === run ? ok() : no(refusal('script_ended', 'the script is over'))), Math.min(Math.max(Number(ms) || 0, 0), longestSleep))); },
    getComputedStyle: (el, part) => { live(); return wrap(G.getComputedStyle(real.get(el) || el, part == null ? null : String(part))); },
    matchMedia: (query) => { live(); return wrap(G.matchMedia(String(query))); },
    console: freeze(Object.fromEntries(['log', 'info', 'warn', 'error', 'debug'].map((n) => [n, () => {}]))),
    URL: G.URL, URLSearchParams: G.URLSearchParams, args: null,
  };
  freezeAll([G.URL, G.URLSearchParams].filter(Boolean));

  const names = scope((name) => (NETWORK.has(name) ? { value: function () { offline(); } } : hasOwn(given, name) ? { value: given[name] } : null));

  // An expression answers with its value, everything else with what it returns. One line is in front of an expression.
  const prepare = (code) => {
    try { return { script: compile(names, 'return (\n' + code.replace(/[;\s]+$/, '') + '\n);'), extra: 1 }; } catch (e) { return { script: compile(names, code), extra: 0 }; }
  };

  const failure = (e, extra, lines) => {
    const code = refusals.get(e);
    let text = 'the script failed';
    try { text = code ? e.message : e instanceof Error ? e.name + ': ' + e.message : e && typeof e.message === 'string' ? e.message : String(e); } catch (x) { /* a thrown thing that cannot be shown */ }
    const line = (lineOf(e) || 0) - extra;
    return { ok: false, error: code || 'script_error', message: String(text).slice(0, 1000), ...(line >= 1 && line <= lines ? { line } : {}) };
  };

  const run = async (code, args, limits) => {
    const me = running = {};
    let extra = 0;
    try {
      dom.flush();
      dom.scan(document);
      longestSleep = limits.sleepMs;
      given.args = frozen(args);
      const prepared = prepare(code);
      const { script } = prepared;
      extra = prepared.extra;
      const value = await script();
      if (running !== me) throw refusal('script_ended', 'the script is over');
      const json = JSON.stringify(value === undefined ? null : value, inJson);
      const text = json === undefined ? 'null' : json;
      return { ok: true, json: text.slice(0, limits.resultChars), truncated: text.length > limits.resultChars };
    } catch (e) {
      return failure(e, extra, code.split('\n').length);
    } finally {
      if (running === me) running = null;
    }
  };

  dom.scan(document);
  Object.defineProperty(G, '__ezerReadRun', { value: run });
  Object.defineProperty(G, '__ezerReadStop', { value: () => { running = null; } });
})();
//# sourceURL=__PRELUDE_SOURCE__
