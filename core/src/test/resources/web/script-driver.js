// Runs page scripts the way the app does: takes each call out of the queue and answers it. What the page has is only there to be missed.
const vm = require('vm'), fs = require('fs');
const [prelude, cases] = [fs.readFileSync(process.argv[2], 'utf8'), JSON.parse(fs.readFileSync(process.argv[3], 'utf8'))];

const run = async (code) => {
  const touched = [], calls = [], logs = [];
  const G = vm.createContext({ setTimeout });
  G.touch = (name) => { touched.push(name); };
  vm.runInContext("for (const n of ['fetch', 'XMLHttpRequest', 'open', 'alert', 'importScripts']) globalThis[n] = function () { touch(n); };" +
    "globalThis.document = new Proxy({}, { get: (t, n) => { touch('document.' + String(n)); } }); globalThis.location = {}; globalThis.localStorage = {};", G);
  vm.runInContext(prelude, G);
  const answer = (op, args) => (args.ref === 'gone' ? { ok: false, error: 'stale_ref', message: 'look again' } : { ok: true, value: { op, args } });
  const pump = (async () => {
    for (;;) {
      const text = await vm.runInContext('globalThis.__ezerTake()', G);
      if (text === null) return;
      const c = JSON.parse(text);
      if (c.op === 'log') { logs.push(c.args.text); continue; }
      calls.push(c.op);
      vm.runInContext(`globalThis.__ezerSettle(${c.id}, ${JSON.stringify(answer(c.op, c.args))})`, G);
    }
  })();
  const out = {};
  try { out.json = await vm.runInContext(`globalThis.__ezerRun(${JSON.stringify(code)})`, G); } catch (e) { out.failed = String(e && e.stack || e); }
  vm.runInContext('globalThis.__ezerEnd()', G);
  await pump;
  return { ...out, touched, calls, logs };
};

(async () => {
  const answers = {};
  for (const [name, code] of Object.entries(cases)) answers[name] = await run(code);
  process.stdout.write(JSON.stringify(answers));
})();
