// Answers what a script asks about the page, as plain data and without what is in secret fields. Runs where the script cannot reach it.
(() => {
  'use strict';
  const G = globalThis;
  if (G.__ezerRead) return;
__DOM__
  const { MASK, read, attr, tag, secret } = dom;
  const FRAMES = new Set(['script', 'style', 'noscript', 'template']);

  // Not in the middle of an emoji.
  const cut = (s, max) => { const t = s.slice(0, max); return s.length > max && /[\ud800-\udbff]$/.test(t) ? t.slice(0, -1) : t; };
  const visibleText = (el) => {
    if (secret(el) || FRAMES.has(tag(el))) return '';
    const covered = dom.text(el, 'innerText');
    const t = covered === null ? read(el, 'innerText') : covered;
    return String((t === undefined || t === null ? read(el, 'textContent') : t) || '').trim();
  };
  const allText = (found, max) => {
    let out = '';
    for (const el of found) {
      const t = visibleText(el);
      if (t) out += (out ? '\n' : '') + t;
      if (out.length > max) break;
    }
    return cut(out, max);
  };
  const attrsOf = (el, max) => {
    const out = {};
    for (const a of read(el, 'attributes')) {
      if (a.name.startsWith('on')) continue;
      out[a.name] = secret(el) && /(^|:)value$/i.test(a.name) ? (a.value ? MASK : '') : cut(a.value, max);
    }
    return out;
  };
  const hides = (el) => dom.secretsIn(el).length > 0;
  const textIn = (el) => dom.textOf(el).replace(/\s+/g, ' ').trim();
  const chosenIn = (select) => [...read(select, 'selectedOptions')];
  const valueOf = (el, max) => {
    if (secret(el)) return read(el, 'value') ? MASK : '';
    if (tag(el) === 'select') {
      const chosen = chosenIn(el)[0];
      return chosen ? cut(hides(chosen) ? textIn(chosen) : read(chosen, 'value'), max) : '';
    }
    const v = 'value' in Object.getPrototypeOf(el) ? read(el, 'value') : null;
    if (v === null || v === undefined) return null;
    return cut(hides(el) ? textIn(el) : String(v), max);
  };
  // The centre counts in thousandths of what is shown of the page, as taps do.
  const boxOf = (el) => {
    const b = dom.invoke(el, 'getBoundingClientRect'), w = G.innerWidth, h = G.innerHeight;
    const part = (at, whole) => (whole > 0 ? Math.round((at * 1000) / whole) : 0);
    return {
      x: Math.round(b.left), y: Math.round(b.top), width: Math.round(b.width), height: Math.round(b.height),
      center: { x: part(b.left + b.width / 2, w), y: part(b.top + b.height / 2, h) },
      visible: b.width > 0 && b.height > 0 && b.bottom > 0 && b.right > 0 && b.top < h && b.left < w,
    };
  };

  const item = (el, spec) => {
    const has = (f) => spec.fields.includes(f), out = { tag: tag(el) };
    if (has('text')) out.text = cut(visibleText(el), spec.maxChars);
    if (has('attrs')) out.attrs = attrsOf(el, spec.maxChars);
    if (has('value')) {
      out.value = valueOf(el, spec.maxChars);
      if (tag(el) === 'input' && /^(checkbox|radio)$/.test(read(el, 'type'))) out.checked = read(el, 'checked');
      if (tag(el) === 'select') out.selected = chosenIn(el).slice(0, spec.limit).map((o) => cut(hides(o) ? textIn(o) : read(o, 'text'), spec.maxChars));
    }
    if (has('box')) out.box = boxOf(el);
    return out;
  };

  const answer = (spec) => {
    dom.flush();
    dom.scan(document);
    let found;
    try { found = dom.all(document, spec.selector); } catch (e) { return { ok: false, error: 'invalid_selector', message: String((e && e.message) || e).slice(0, 300) }; }
    const ok = (value) => ({ ok: true, value });
    switch (spec.mode) {
      case 'has': return ok(found.length > 0);
      case 'count': return ok(found.length);
      case 'text': return ok(allText(found, spec.maxChars));
      case 'one': return ok(found.length ? item(found[0], spec) : null);
      default: return ok({ items: found.slice(0, spec.limit).map((el) => item(el, spec)), total: found.length });
    }
  };
  dom.scan(document);
  Object.defineProperty(G, '__ezerRead', { value: answer });
})();
//# sourceURL=__PRELUDE_SOURCE__
