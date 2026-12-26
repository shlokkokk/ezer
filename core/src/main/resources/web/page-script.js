// Runs a script that acts on the page only through `ezer`. Nothing of the page is here: each call is put in a queue that the app empties,
// the app does it like any other step, and gives the answer back.
(() => {
  'use strict';
  const G = globalThis;
  if (G.__ezerRun) return;
__CLOSED__
  const { freeze } = Object;
  const shut = function () { throw new TypeError('a page script cannot run code from text and has no access to the page; use ezer'); };
  const { freezeAll, scope, compile } = closed(shut);

  const queue = [];
  let waiter = null, over = false, last = 0;
  const open = new Map();

  const send = (text) => {
    if (waiter) { const w = waiter; waiter = null; w(text); } else queue.push(text);
  };
  // Anything that cannot be sent as data fails here, in the line that asked for it.
  const call = (op, args) => new Promise((ok, no) => {
    if (over) { no(new Error('script_ended: the script is over')); return; }
    const id = (last += 1), text = JSON.stringify({ id, op, args });
    open.set(id, { ok, no });
    send(text);
  });

  const options = (o) => (o !== null && typeof o === 'object' ? o : {});
  const all = (op) => (selector, o) => { const { fields, limit, maxChars } = options(o); return call(op, { selector, fields, limit, maxChars }); };
  const plain = (v) => {
    if (typeof v === 'string') return v;
    try { const text = JSON.stringify(v); return text === undefined ? String(v) : text; } catch (e) { return String(v); }
  };

  const ezer = {
    snapshot: () => call('snapshot', {}),
    read: (o) => { const { maxChars, offset } = options(o); return call('read', { maxChars, offset }); },
    query: all('query'),
    queryAll: all('queryAll'),
    text: (selector = 'body', o) => call('text', { selector, maxChars: options(o).maxChars }),
    tap: (ref) => call('tap', { ref }),
    type: (ref, text, o) => call('type', { ref, text: typeof text === 'number' ? String(text) : text, enter: options(o).enter }),
    scroll: (direction, o) => call('scroll', { direction, amount: options(o).amount }),
    navigate: (url) => call('navigate', { url }),
    wait: (what) => {
      if (what !== null && typeof what === 'object') return call('waitText', { text: what.text, timeoutMs: what.timeoutMs });
      const ms = Number(what);
      if (!(ms >= 0)) return Promise.reject(new Error('invalid_arguments: ezer.wait needs a number of milliseconds or {text}'));
      return new Promise((ok, no) => G.setTimeout(() => (over ? no(new Error('script_ended: the script is over')) : ok(true)), Math.min(ms, __MAX_WAIT__)));
    },
    log: (...parts) => { if (!over) send(JSON.stringify({ id: 0, op: 'log', args: { text: parts.map(plain).join(' ') } })); },
  };
  freezeAll([ezer]);
  const quiet = freeze(Object.fromEntries(['log', 'info', 'warn', 'error', 'debug'].map((n) => [n, ezer.log])));
  const given = new Map([['ezer', ezer], ['console', quiet], ['eval', shut], ['Function', shut]]);
  const names = scope((name) => (given.has(name) ? { value: given.get(name) } : null));

  const inJson = (key, v) => (v instanceof Map ? Object.fromEntries(v) : v instanceof Set ? [...v] : typeof v === 'bigint' ? String(v) : v);

  const give = (name, value) => Object.defineProperty(G, name, { value });
  give('__ezerTake', () => new Promise((ok) => {
    if (queue.length) ok(queue.shift()); else if (over) ok(null); else waiter = ok;
  }));
  give('__ezerSettle', (id, r) => {
    const asked = open.get(id);
    if (!asked) return;
    open.delete(id);
    if (r.ok === false) asked.no(new Error(r.error + ': ' + (r.message || 'the call failed'))); else asked.ok(r.value);
  });
  give('__ezerEnd', () => {
    over = true;
    open.clear();
    if (waiter) { const w = waiter; waiter = null; w(null); }
  });
  give('__ezerRun', async (code) => {
    const value = await compile(names, code)();
    const text = JSON.stringify(value === undefined ? null : value, inJson);
    return text === undefined ? 'null' : text;
  });
})();
//# sourceURL=__PRELUDE_SOURCE__
