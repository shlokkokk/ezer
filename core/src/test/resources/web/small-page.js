// A page just large enough for the read script: elements with attributes, text, fields and a shadow root. Every change is counted in `changes`.
const vm = require('vm'), fs = require('fs');
const [prelude, cases] = [process.argv[2], JSON.parse(fs.readFileSync(process.argv[3], 'utf8'))];

const page = () => {
  let changes = 0;
  const G = vm.createContext({ setTimeout, URL, URLSearchParams });
  G.count = () => { changes++; };
  vm.runInContext(`
    class Node {
      constructor(type) { this.at = { type, parent: null, kids: [] }; }
      get nodeType() { return this.at.type; }
      get parentNode() { return this.at.parent; }
      get childNodes() { return this.at.kids; }
      get textContent() { return this.at.kids.map((k) => (k.nodeType === 3 ? k.data : k.textContent)).join(''); }
      set textContent(t) { count(); this.at.kids = [new Text(t, this)]; }
      appendChild(n) { count(); n.at.parent = this; this.at.kids.push(n); return n; }
      querySelectorAll(selector) {
        const wanted = selector.split(',').map((s) => s.trim()), found = [];
        const fits = (el) => wanted.some((w) => w === '*' || (w[0] === '#' ? el.getAttribute('id') === w.slice(1) : el.localName === w));
        const go = (n) => n.at.kids.forEach((k) => { if (k.nodeType === 1) { if (fits(k)) found.push(k); go(k); } });
        go(this);
        return found;
      }
      querySelector(s) { return this.querySelectorAll(s)[0] || null; }
    }
    class Text extends Node {
      constructor(data, parent) { super(3); this.at.data = data; this.at.parent = parent; }
      get data() { return this.at.data; }
      set data(d) { count(); this.at.data = d; }
    }
    class Element extends Node {
      constructor(name, attrs = {}, kids = []) {
        super(1); Object.assign(this.at, { name, attrs: { ...attrs } });
        this.at.kids = kids.map((k) => (typeof k === 'string' ? new Text(k, this) : ((k.at.parent = this), k)));
      }
      get localName() { return this.at.name; }
      get shadowRoot() { return this.at.shadow || null; }
      get outerHTML() {
        const attrs = Object.entries(this.at.attrs).map(([k, v]) => ' ' + k + '="' + v + '"').join('');
        return '<' + this.at.name + attrs + '>' + this.innerHTML + '</' + this.at.name + '>';
      }
      get innerHTML() { return this.at.kids.map((k) => (k.nodeType === 3 ? k.data : k.outerHTML)).join(''); }
      set innerHTML(h) { count(); }
      get innerText() { return this.textContent; }
      get attributes() { return Object.entries(this.at.attrs).map(([name, value]) => ({ name, value })); }
      getAttribute(n) { return this.at.attrs[n] ?? null; }
      setAttribute(n, v) { count(); this.at.attrs[n] = v; }
      closest() { return null; }
      click() { count(); }
    }
    class HTMLInputElement extends Element {
      get value() { return this.at.typed ?? this.getAttribute('value') ?? ''; }
      set value(v) { count(); this.at.typed = v; }
      get defaultValue() { return this.getAttribute('value') ?? ''; }
      get type() { return this.getAttribute('type') ?? 'text'; }
      get placeholder() { return this.getAttribute('placeholder') ?? ''; }
    }
    class Document extends Node {
      constructor(kids) { super(9); this.at.kids = kids; kids.forEach((k) => { k.at.parent = this; }); }
      get title() { return 'Small page'; }
      set title(t) { count(); }
      get cookie() { return 'session=1'; }
      get implementation() { return new (class DOMImplementation { createHTMLDocument() { return new Document([]); } })(); }
      importNode(n) {
        const copy = (x) => (x.nodeType === 3 ? x.data : new x.constructor(x.localName, x.at.attrs, x.at.kids.map(copy)));
        const made = copy(n);
        return typeof made === 'string' ? new Text(made, null) : made;
      }
    }
    class Location { get href() { return 'https://a.test/'; } set href(u) { count(); } assign() { count(); } }
    const e = (name, attrs, ...kids) => new (name === 'input' ? HTMLInputElement : Element)(name, attrs, kids);
    const box = e('div', { id: 'box' });
    box.at.shadow = new Document([e('input', { type: 'password', value: 'shadow-secret' })]);
    globalThis.location = new Location();
    globalThis.document = new Document([
      e('ul', {}, e('li', { class: 'a' }, 'one'), e('li', {}, 'two')),
      e('form', { id: 'f' }, 'Sign in ', e('input', { id: 'user', value: 'sam' }), e('input', { id: 'pw', type: 'password', value: 'hunter2', placeholder: 'Password' }),
        e("input", { id: "code", autocomplete: "cc-csc", value: "482913" }), e('textarea', { id: 'card', autocomplete: 'cc-number' }, '4111 1111')),
      box,
    ]);
    for (const n of ['fetch', 'XMLHttpRequest', 'open', 'alert']) globalThis[n] = () => count();
    globalThis.fromPage = () => document.querySelector('#pw').at.attrs.type = 'text';
  `, G);
  vm.runInContext(fs.readFileSync(prelude, 'utf8'), G);
  return { G, changes: () => changes };
};

(async () => {
  const answers = {};
  for (const [name, code] of Object.entries(cases)) {
    const { G, changes } = page();
    if (name.startsWith('unmasked')) vm.runInContext('fromPage()', G);
    G.code = code;
    const ask = typeof code === 'string' ? '__ezerReadRun(code, { n: 3 }, { resultChars: 300, sleepMs: 200 })' : '__ezerRead(' + JSON.stringify(code) + ')';
    const answer = await vm.runInContext(ask, G);
    answers[name] = { ...answer, changes: changes() };
  }
  console.log(JSON.stringify(answers));
})();
