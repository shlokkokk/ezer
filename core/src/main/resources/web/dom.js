// Reading a page without showing what is in its secret fields. Defines `dom`. Runs in a world of its own, where the page cannot change
// any function, but a form or document can still hide its own properties behind fields of the same name: so properties are read from the prototype.
const dom = (() => {
  const MASK = __MASK__, TYPES = new Set(__SECRET_TYPES__), PURPOSES = new Set(__SECRET_PURPOSES__);
  const ELEMENT = 1, TEXT = 3, CDATA = 4, COMMENT = 8;

  const read = (o, name) => { const p = Object.getPrototypeOf(o); return p && name in p ? Reflect.get(p, name, o) : o[name]; };
  const invoke = (o, name, ...args) => Reflect.apply(read(o, name), o, args);
  const kind = (n) => read(n, 'nodeType');
  const tag = (n) => (kind(n) === ELEMENT ? read(n, 'localName') : '');
  const attr = (el, name) => invoke(el, 'getAttribute', name);
  const all = (root, selector) => [...invoke(root, 'querySelectorAll', selector)];
  const kids = (n) => [...read(n, 'childNodes')];
  const inert = invoke(read(document, 'implementation'), 'createHTMLDocument', '');

  const isType = (s) => TYPES.has(String(s || '').trim().toLowerCase());
  const isPurpose = (s) => String(s || '').toLowerCase().split(/\s+/).some((p) => PURPOSES.has(p));
  const isField = (el) => tag(el) === 'input' || tag(el) === 'textarea';

  // A field that was secret once stays secret, also when "show password" makes it a plain one.
  const ever = new WeakSet();
  const secret = (el) => {
    if (!isField(el)) return false;
    flush();
    if (ever.has(el)) return true;
    const now = (tag(el) === 'input' && isType(attr(el, 'type'))) || isPurpose(attr(el, 'autocomplete'));
    if (now) ever.add(el);
    return now;
  };

  const contentOf = (el) => (tag(el) === 'template' ? read(el, 'content') : null) || null;
  const frameOf = (el) => { try { return el.contentDocument || null; } catch (e) { return null; } };

  const watched = new WeakSet();
  const learn = (records) => {
    for (const r of records) {
      if (r.type === 'attributes') {
        if (isField(r.target) && (r.attributeName === 'type' ? isType(r.oldValue) : isPurpose(r.oldValue))) ever.add(r.target);
        note(r.target);
      } else for (const n of r.addedNodes) if (kind(n) === ELEMENT) { note(n); scan(n); }
    }
  };
  const observer = typeof MutationObserver === 'function' ? new MutationObserver(learn) : null;
  const flush = () => { if (observer) { const r = observer.takeRecords(); if (r.length) learn(r); } };
  const note = (el) => {
    if (isField(el)) secret(el);
    for (const root of [read(el, 'shadowRoot'), contentOf(el), /^(iframe|frame|object)$/.test(tag(el)) ? frameOf(el) : null]) if (root) scan(root);
  };
  // Goes through everything once to know which fields are secret now.
  const scan = (root) => {
    if (observer && kind(root) !== ELEMENT && !watched.has(root)) {
      watched.add(root);
      observer.observe(root, { subtree: true, childList: true, attributes: true, attributeOldValue: true, attributeFilter: ['type', 'autocomplete'] });
    }
    for (const el of all(root, '*')) note(el);
  };

  const secretsIn = (node) => {
    const found = [];
    const look = (root) => {
      for (const el of all(root, 'input,textarea')) if (secret(el)) found.push(el);
      for (const t of all(root, 'template')) { const c = contentOf(t); if (c) look(c); }
    };
    if (kind(node) === ELEMENT && secret(node)) found.push(node);
    if (kind(node) === ELEMENT && contentOf(node)) look(contentOf(node));
    look(node);
    return found;
  };

  // A copy in a document that shows nothing, loads nothing and runs nothing, with the secrets covered.
  const covered = (node) => {
    const copy = invoke(inert, 'importNode', node, true);
    const work = [[node, copy]];
    while (work.length) {
      const [a, b] = work.pop();
      if (kind(a) === ELEMENT && secret(a)) {
        if (tag(a) === 'textarea') { if (read(b, 'textContent')) b.textContent = MASK; } else if (attr(b, 'value')) invoke(b, 'setAttribute', 'value', MASK);
        continue;
      }
      const from = kids(a), to = kids(b);
      if (from.length !== to.length) throw new Error('the page changed while it was read');
      from.forEach((k, i) => { if (kind(k) === ELEMENT) work.push([k, to[i]]); });
      if (kind(a) === ELEMENT && contentOf(a)) work.push([contentOf(a), contentOf(b)]);
    }
    return copy;
  };

  const escaped = (s) => s.replace(/&/g, '&amp;').replace(/\u00a0/g, '&nbsp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  const htmlOf = (n) => {
    if (kind(n) === ELEMENT) return read(covered(n), 'outerHTML');
    if (kind(n) === COMMENT) return '<!--' + read(n, 'data') + '-->';
    return kind(n) === TEXT || kind(n) === CDATA ? escaped(read(n, 'data')) : '';
  };
  const textOf = (n) => {
    if (kind(n) === ELEMENT) return read(covered(n), 'textContent');
    return kind(n) === TEXT || kind(n) === CDATA ? read(n, 'data') : '';
  };

  const tight = (s) => String(s).replace(/\s+/g, '').toLowerCase();
  // What is drawn has no text of text areas in it, except inside a list of options.
  const drawn = (el, name, secrets) => {
    const areas = secrets.filter((s) => tag(s) === 'textarea');
    const shown = read(el, name);
    if (!areas.length) return shown;
    const has = tight(shown);
    const leaks = invoke(el, 'closest', 'option,select') || areas.some((a) => [read(a, 'textContent'), read(a, 'value')].some((t) => t && has.includes(tight(t))));
    return leaks ? textOf(el) : shown;
  };

  const TEXTS = new Set(['textContent', 'innerText', 'outerText', 'innerHTML', 'outerHTML']);
  // Null when there is nothing to cover, so that the page's own answer is right.
  const text = (node, name) => {
    if (!TEXTS.has(name) || read(node, name) == null) return null;
    const secrets = secretsIn(node);
    if (!secrets.length) return null;
    if (name === 'innerText' || name === 'outerText') return drawn(node, name, secrets);
    if (kind(node) === ELEMENT) return read(covered(node), name);
    return kids(node).map(name === 'innerHTML' ? htmlOf : textOf).join('');
  };

  return { MASK, read, invoke, kind, tag, attr, all, secret, secretsIn, scan, flush, text, textOf, htmlOf };
})();
