import {spawn} from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';

const [oldPath, newPath, listPath] = process.argv.slice(2);
if (!listPath) {
  console.error('Usage: node tests/compare_pages.mjs <old capture.js> <new capture.js> <file with one URL per line>');
  process.exit(2);
}
const scripts = [oldPath, newPath].map(file => fs.readFileSync(file, 'utf8'));
const urls = [...new Set(fs.readFileSync(listPath, 'utf8').split('\n').map(line => line.trim()).filter(Boolean))];
const cache = path.join(os.homedir(), '.cache', 'xave-pages');
fs.mkdirSync(cache, {recursive: true});
const chromePath = process.env.CHROME
  || ['/Applications/Google Chrome.app/Contents/MacOS/Google Chrome', '/usr/bin/google-chrome'].find(file => fs.existsSync(file));
const userAgent = 'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/140.0.0.0 Mobile Safari/537.36';
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => process.exit(1));
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function openChrome(flags) {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'xave-compare-'));
  const child = spawn(chromePath, ['--headless=new', '--remote-debugging-port=0', '--user-data-dir=' + profile, '--no-first-run',
    '--mute-audio', '--disable-component-update', '--disable-background-networking',
    '--disable-features=OptimizationGuideModelDownloading,OptimizationHints,OptimizationHintsFetching,OptimizationTargetPrediction',
    '--user-agent=' + userAgent, ...flags, 'about:blank'], {stdio: 'ignore'});
  process.on('exit', () => child.kill());
  const portFile = path.join(profile, 'DevToolsActivePort');
  let address = [];
  for (let i = 0; i < 100 && address.length < 2; i++) {
    await sleep(100);
    if (fs.existsSync(portFile)) address = fs.readFileSync(portFile, 'utf8').split('\n');
  }
  if (address.length < 2) throw new Error('Chrome did not start');
  const socket = new WebSocket(`ws://127.0.0.1:${address[0]}${address[1]}`);
  await new Promise((resolve, reject) => { socket.onopen = resolve; socket.onerror = reject; });
  let lastId = 0;
  const waiting = new Map(), listeners = new Map();
  socket.onmessage = message => {
    const data = JSON.parse(message.data);
    if (data.id) { waiting.get(data.id)?.(data); waiting.delete(data.id); }
    else listeners.get(data.sessionId)?.(data.method, data.params);
  };
  const send = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
    const id = ++lastId;
    const timer = setTimeout(() => { waiting.delete(id); reject(new Error(method + ' timed out')); }, 30000);
    waiting.set(id, data => { clearTimeout(timer); data.error ? reject(new Error(data.error.message)) : resolve(data.result); });
    socket.send(JSON.stringify({id, method, params, sessionId}));
  });
  return {
    async withTab(work) {
      const {targetId} = await send('Target.createTarget', {url: 'about:blank'});
      const {sessionId} = await send('Target.attachToTarget', {targetId, flatten: true});
      const tab = {
        send: (method, params) => send(method, params, sessionId),
        listen: listener => listeners.set(sessionId, listener),
        async evaluate(expression) {
          const {result, exceptionDetails} = await tab.send('Runtime.evaluate', {expression, returnByValue: true, awaitPromise: true});
          if (exceptionDetails) throw new Error(exceptionDetails.exception?.description || exceptionDetails.text);
          return result.value;
        },
      };
      try {
        await tab.send('Emulation.setDeviceMetricsOverride', {width: 412, height: 824, deviceScaleFactor: 1, mobile: true});
        return await Promise.race([work(tab), sleep(60000).then(() => { throw new Error('Took over a minute'); })]);
      } finally {
        listeners.delete(sessionId);
        await send('Target.closeTarget', {targetId}).catch(() => {});
      }
    },
    async close() {
      const exited = new Promise(resolve => child.once('exit', resolve));
      child.kill();
      await exited;
      fs.rmSync(profile, {recursive: true, force: true, maxRetries: 5, retryDelay: 100});
    },
  };
}

async function eachPage(pages, tabs, work) {
  const queue = [...pages];
  await Promise.all(Array.from({length: tabs}, async () => { while (queue.length) await work(queue.shift()); }));
}

async function capture(tab, script) {
  await tab.evaluate('window.__xaveCollector?.stop(); window.__xaveCollector = undefined;');
  await tab.evaluate(script);
  return JSON.parse(await tab.evaluate(`(async () => {
    let out = window.__xaveCollector.capture();
    for (let i = 0; i < 100 && JSON.parse(out).pending; i++) {
      await new Promise(resolve => setTimeout(resolve, 50));
      out = window.__xaveCollector.capture(true);
    }
    window.__xaveCollector.stop();
    return out;
  })()`));
}

const serialize = `(() => {
  const roots = [], visit = root => root.querySelectorAll('*').forEach(el => { if (el.shadowRoot) { roots.push(el.shadowRoot); visit(el.shadowRoot); } });
  visit(document);
  const rules = sheet => { try { return [...sheet.cssRules].map(rule => rule.cssText).join('\\n'); } catch (_) { return ''; } };
  for (const root of [document, ...roots]) {
    root.querySelectorAll('style').forEach(style => { if (!style.textContent.trim() && style.sheet) style.textContent = rules(style.sheet); });
    const adopted = root.adoptedStyleSheets.map(rules).join('\\n');
    if (adopted) (root.head || root).append(Object.assign(document.createElement('style'), {textContent: adopted}));
  }
  document.querySelectorAll('meta[http-equiv="refresh" i]').forEach(meta => meta.remove());
  const images = {};
  [document, ...roots].flatMap(root => [...root.querySelectorAll('img')]).filter(img => img.naturalWidth && img.currentSrc.startsWith('http')).forEach(img => {
    const url = img.currentSrc;
    images[url] = [img.naturalWidth, img.naturalHeight];
    img.closest('picture')?.querySelectorAll('source').forEach(source => source.remove());
    img.removeAttribute('srcset');
    img.src = url;
  });
  const entry = performance.getEntriesByType('navigation')[0];
  return {url: location.href, status: entry?.name.split('#')[0] === location.href.split('#')[0] && entry.responseStatus || 200, images,
    html: (document.doctype ? '<!doctype html>' : '') + '<html' + [...document.documentElement.attributes].map(a => ' ' + a.name + '="' + a.value.replace(/&/g, '&amp;').replace(/"/g, '&quot;') + '"').join('')
      + '>' + document.documentElement.getHTML({serializableShadowRoots: true, shadowRoots: roots}) + '</html>'};
})()`;

async function loadLive(tab, url) {
  const styles = new Map(), bodies = {};
  const reads = [];
  tab.listen((method, params) => {
    if (method === 'Network.responseReceived' && params.type === 'Stylesheet') styles.set(params.requestId, params.response.url);
    if (method === 'Network.loadingFinished' && styles.has(params.requestId))
      reads.push(tab.send('Network.getResponseBody', {requestId: params.requestId})
        .then(({body, base64Encoded}) => { bodies[styles.get(params.requestId)] = base64Encoded ? Buffer.from(body, 'base64').toString() : body; }, () => {}));
  });
  await tab.send('Network.enable');
  const {errorText} = await tab.send('Page.navigate', {url});
  if (errorText) throw new Error(errorText);
  let last = null;
  for (let i = 0; i < 9; i++) {
    await sleep(i ? 1000 : 3000);
    const now = await tab.evaluate(`document.readyState + '|' + (document.body?.innerText.length || 0)`);
    if (now.startsWith('complete') && now === last) break;
    last = now;
  }
  return async () => { await Promise.all(reads); return bodies; };
}

async function loadSaved(tab, page) {
  const loaded = new Promise(resolve => tab.listen((method, params) => {
    if (method === 'Page.loadEventFired') resolve();
    if (method !== 'Fetch.requestPaused') return;
    const {requestId, request, resourceType} = params, url = request.url;
    const answer = (type, body, status = 200, headers = []) => tab.send('Fetch.fulfillRequest', {requestId, responseCode: status,
      responseHeaders: [{name: 'Content-Type', value: type}, {name: 'Access-Control-Allow-Origin', value: '*'}, ...headers],
      body: Buffer.from(body).toString('base64')}).catch(() => {});
    if (resourceType === 'Document' && url === page.url.split('#')[0])
      answer('text/html; charset=utf-8', page.html, page.status, [{name: 'Content-Security-Policy', value: "script-src 'none'"}]);
    else if (url in page.styles) answer('text/css; charset=utf-8', page.styles[url]);
    else if (url in page.images) answer('image/svg+xml', `<svg xmlns="http://www.w3.org/2000/svg" width="${page.images[url][0]}" height="${page.images[url][1]}"/>`);
    else tab.send('Fetch.failRequest', {requestId, errorReason: 'Failed'}).catch(() => {});
  }));
  await tab.send('Page.enable');
  await tab.send('Fetch.enable', {patterns: [{urlPattern: '*'}]});
  await tab.send('Page.navigate', {url: page.url});
  await Promise.race([loaded, sleep(20000).then(() => { throw new Error('The saved copy did not load'); })]);
}

const savedPath = url => path.join(cache, crypto.createHash('sha256').update(url).digest('hex') + '.json.gz');
const readSaved = url => JSON.parse(zlib.gunzipSync(fs.readFileSync(savedPath(url))));
const writeSaved = (url, page) => fs.writeFileSync(savedPath(url), zlib.gzipSync(JSON.stringify(page)));
const comparable = doc => JSON.stringify(doc, (key, value) => typeof value === 'string' && value.startsWith('data:') ? 'data:' : value);
const results = new Map(), failures = new Map();
const started = Date.now();

const unsaved = urls.filter(url => !fs.existsSync(savedPath(url)));
const liveOnly = urls.filter(url => fs.existsSync(savedPath(url)) && readSaved(url).exact === false);
if (unsaved.length || liveOnly.length) {
  const chrome = await openChrome([]);
  await eachPage([...unsaved, ...liveOnly], 10, url => chrome.withTab(async tab => {
    const styles = await loadLive(tab, url);
    const docs = [await capture(tab, scripts[0]), await capture(tab, scripts[1])];
    results.set(url, docs);
    if (unsaved.includes(url)) writeSaved(url, {...await tab.evaluate(serialize), styles: await styles(), live: docs.map(comparable)});
  }).catch(error => failures.set(url, error.message)));
  await chrome.close();
}

const replayable = urls.filter(url => !failures.has(url) && !liveOnly.includes(url));
if (replayable.length) {
  const chrome = await openChrome(['--host-resolver-rules=MAP * ~NOTFOUND']);
  await eachPage(replayable, 6, async url => {
    const page = readSaved(url);
    try {
      const docs = await chrome.withTab(async tab => {
        await loadSaved(tab, page);
        return [await capture(tab, scripts[0]), await capture(tab, scripts[1])];
      });
      const exact = page.exact ?? docs.every((doc, i) => comparable(doc) === page.live[i]);
      if (page.exact === undefined) writeSaved(url, {...page, live: undefined, exact});
      if (exact) results.set(url, docs);
      else if (!results.has(url)) failures.set(url, 'Its saved copy reads differently. Run again to compare it live');
    } catch (error) {
      if (!results.has(url)) failures.set(url, error.message);
    }
  });
  await chrome.close();
}

const live = [...results.keys()].filter(url => readSaved(url).exact === false).length;
const unread = [...results.values()].filter(docs => docs.every(doc => doc.error)).length;
let changed = 0;
for (const url of urls.filter(url => results.has(url))) {
  const [before, after] = results.get(url);
  if (JSON.stringify(before) === JSON.stringify(after)) continue;
  changed++;
  console.log('\n' + url);
  if (before.error !== after.error) console.log(`  result: ${before.error || 'saved'} -> ${after.error || 'saved'}`);
  const lines = doc => (doc.blocks || []).map(block => `${block.kind}: ${block.text || ''}`);
  const [was, is] = [lines(before), lines(after)];
  const lost = was.filter(line => !is.includes(line)), gained = is.filter(line => !was.includes(line));
  lost.forEach(line => console.log('  - ' + line.slice(0, 200)));
  gained.forEach(line => console.log('  + ' + line.slice(0, 200)));
  if (before.error === after.error && !lost.length && !gained.length) console.log('  same text, but its links, pictures, formatting or details changed');
}
failures.forEach((reason, url) => console.log(`\nNot compared: ${url} (${reason})`));
console.log(`\n${results.size} of ${urls.length} pages compared in ${((Date.now() - started) / 1000).toFixed(1)} s, ${changed} changed, ${unread} saved by neither version, ${live} compared live because their saved copy reads differently`);
process.exit(failures.size ? 1 : 0);
