// Runs the text of a script so that it can reach nothing but the language itself and the names it is given. Defines `closed`.
const closed = (shut) => {
  const makeFunction = G.Function, BUILT_IN = __BUILT_IN__, SOURCE = __SOURCE__;
  // The language itself is shared with the script, so nobody may change it. This also closes the ways from any function to one that runs text.
  const { getPrototypeOf, freeze, defineProperty } = Object;
  const asyncFunction = getPrototypeOf(async function () {}).constructor;
  for (const f of [function () {}, async function () {}, function* () {}, async function* () {}]) defineProperty(getPrototypeOf(f), 'constructor', { value: shut });
  const freezeAll = (start) => {
    const work = [...start], done = new Set();
    while (work.length) {
      const o = work.pop();
      if (o === null || (typeof o !== 'object' && typeof o !== 'function') || done.has(o)) continue;
      done.add(o);
      for (const key of Reflect.ownKeys(o)) {
        const d = Reflect.getOwnPropertyDescriptor(o, key);
        if (d) work.push(d.value, d.get, d.set);
      }
      work.push(getPrototypeOf(o));
      freeze(o);
    }
  };
  const iterators = [[][Symbol.iterator](), ''[Symbol.iterator](), new Map()[Symbol.iterator](), new Set()[Symbol.iterator](), ''.matchAll(/x/g), (function* () {})(), (async function* () {})()];
  const language = ['Object', 'Function', 'Array', 'String', 'Number', 'Boolean', 'Symbol', 'BigInt', 'Math', 'JSON', 'Date', 'RegExp', 'Error', 'Promise', 'Proxy', 'Reflect',
    'Map', 'Set', 'WeakMap', 'WeakSet', 'Iterator', 'Intl', ...BUILT_IN].filter((n) => n in G);
  freezeAll([...language.map((n) => G[n]), ...iterators, async function () {}]);
  const builtIn = new Set(BUILT_IN.filter((n) => n in G));

  // Every name a script uses is looked up here, so there is no way to one that is missing.
  const scope = (find) => new Proxy({}, {
    has: () => true,
    get: (t, name) => {
      if (typeof name === 'symbol') return undefined;
      const found = find(name);
      if (found) return found.value;
      return builtIn.has(name) ? G[name] : undefined;
    },
    set: (t, name) => { throw new TypeError(String(name) + ' cannot be set: declare your own names with let or const'); },
    deleteProperty: () => false,
  });

  // The first line of the body is the fifth of the whole: the browser puts two lines of its own in front.
  const LINES_BEFORE = 4;
  const inside = (names, body) => makeFunction('names', 'with (names) { return async function () {\n"use strict";\n' + body + '\n}; }\n//# sourceURL=' + SOURCE)(names);
  const alone = (body) => asyncFunction('"use strict";\n' + body);
  // First alone, so that nothing in it can close the function around it.
  const compile = (names, body) => { alone(body); return inside(names, body); };

  const lineOf = (e) => {
    const stack = String(e && e.stack), at = stack.indexOf(SOURCE + ':');
    const line = at < 0 ? NaN : parseInt(stack.slice(at + SOURCE.length + 1), 10) - LINES_BEFORE;
    return line >= 1 ? line : null;
  };

  return { freezeAll, builtIn, scope, compile, lineOf };
};
