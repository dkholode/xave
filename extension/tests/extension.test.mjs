// Run from the repository root with node --test extension/tests/*.test.mjs
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {mkdtempSync, readFileSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {collect, focus} from '../collect.js';
import {libraryZip} from '../library-zip.js';

const id = '0f8e2a52-7c1d-4e3b-9a6f-2b4c8d1e5f70';
const now = new Date('2026-12-11T15:04:00Z');
const jpeg = Uint8Array.from([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3]);
const png = Uint8Array.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 9]);
const html = new TextEncoder().encode('<script>alert(1)</script>');
const doc = () => ({title: 'A post', source: 'https://example.org/post', feed: 'https://example.org/rss.xml', blocks: [
  {kind: 'image', url: 'https://example.org/a.jpg', text: 'A'},
  {kind: 'text', text: 'Words', runs: [{text: 'Words'}]},
  {kind: 'image', url: 'data:image/png;base64,iVBORw0KGgo=', text: 'Inline'},
  {kind: 'image', url: 'https://example.org/page.jpg', text: 'Not an image'},
]});

// Python's zipfile is an independent reader: it checks each entry's CRC and returns names in archive order.
function unzip(bytes) {
  const dir = mkdtempSync(join(tmpdir(), 'xave-zip-'));
  const file = join(dir, 'save.zip');
  writeFileSync(file, bytes);
  const script = 'import json, sys, zipfile\nz = zipfile.ZipFile(sys.argv[1])\nassert z.testzip() is None\n'
    + 'print(json.dumps([[i.filename, z.read(i).hex()] for i in z.infolist()]))';
  return JSON.parse(execFileSync('python3', ['-I', '-c', script, file], {encoding: 'utf8'}))
    .map(([name, hex]) => [name, Buffer.from(hex, 'hex')]);
}

test('A save zips as one library article, its images, and the completion marker last', () => {
  const entries = unzip(libraryZip(doc(), [jpeg, png, html], {id, now}));
  assert.deepEqual(entries.map(([name]) => name), [`library/${id}.json`, `images/${id}/0.jpg`, `images/${id}/1.png`, 'backup-complete']);
  assert.deepEqual([...entries[1][1]], [...jpeg]);
  assert.deepEqual([...entries[2][1]], [...png]);
  assert.equal(entries[3][1].length, 0);
  const saved = JSON.parse(entries[0][1].toString('utf8'));
  assert.equal(saved.title, 'A post');
  assert.equal(saved.feed, 'https://example.org/rss.xml');
  assert.equal(typeof saved.savedAt, 'string');
  assert.deepEqual(saved.blocks.filter(b => b.kind === 'image'), [
    {kind: 'image', url: 'https://example.org/a.jpg', text: 'A', file: '0.jpg'},
    {kind: 'image', text: 'Inline', file: '1.png'},
    {kind: 'image', url: 'https://example.org/page.jpg', text: 'Not an image'},
  ]);
});

test('A save drops credentials from its source and refuses a page that is not on the web', () => {
  const entries = unzip(libraryZip({...doc(), source: 'https://me:secret@example.org/post'}, [], {id, now}));
  assert.equal(JSON.parse(entries[0][1].toString('utf8')).source, 'https://example.org/post');
  assert.throws(() => libraryZip({...doc(), source: 'file:///Users/me/notes.html'}, [], {id, now}));
  assert.throws(() => libraryZip(doc(), [], {id: '../escape', now}));
});

test('The extension runs the same capture script as the Android app', () => {
  const root = new URL('../../', import.meta.url);
  assert.equal(readFileSync(new URL('extension/capture.js', root), 'utf8'), readFileSync(new URL('android/app/src/main/assets/capture.js', root), 'utf8'));
});

// collect() runs in the page, so the test gives it the page's collector, selection, and fetch.
function page({selected = '', images = {}}) {
  const requests = [];
  globalThis.window = {__xaveCollector: {
    capture: () => JSON.stringify(doc()),
    selection: () => JSON.stringify({title: 'A post', source: 'https://example.org/post', blocks: [{kind: 'text', text: selected}]}),
  }};
  globalThis.getSelection = () => ({isCollapsed: !selected, toString: () => selected});
  globalThis.fetch = async (url, options) => {
    requests.push({url, credentials: options?.credentials});
    const body = images[url];
    return body ? new Response(body, {status: 200}) : new Response('missing', {status: 404});
  };
  return requests;
}

test('Collecting a page captures it and fetches each image without credentials, leaving gaps for those that fail', async () => {
  const requests = page({images: {'https://example.org/a.jpg': jpeg, 'data:image/png;base64,iVBORw0KGgo=': png}});
  const {doc: saved, images} = await collect();
  assert.equal(saved.title, 'A post');
  assert.deepEqual(images.map(data => data && [...Buffer.from(data, 'base64')]), [[...jpeg], [...png], null]);
  assert.ok(requests.every(request => request.credentials === 'omit'), JSON.stringify(requests));
});

test('Collecting a page with selected text saves only the selection', async () => {
  page({selected: 'Just this sentence.'});
  const {doc: saved} = await collect();
  assert.deepEqual(saved.blocks, [{kind: 'text', text: 'Just this sentence.'}]);
});

test('A selection cleared during capture never saves the entire page', async () => {
  page({});
  const {doc: saved} = await collect(true);
  assert.ok(saved.error);
  assert.equal(saved.blocks, undefined);
});

test('A selection in a form field never saves the surrounding article', async () => {
  page({});
  window.document = {activeElement: {tagName: 'TEXTAREA', selectionStart: 2, selectionEnd: 9}};
  const {doc: saved} = await collect();
  assert.ok(saved.error);
  assert.equal(saved.blocks, undefined);
});

test('A one-time capture leaves no active collector on the tab', async () => {
  page({});
  await collect();
  assert.equal(window.__xaveCollector, undefined);
});

// focus() runs in each frame Chrome lets the extension read. The test builds the frames the way the DOM links them.
function frames(...selected) {
  const top = {document: {}};
  top.parent = top;
  let parent = top;
  const chain = [top];
  for (let i = 1; i < selected.length; i++) {
    const frame = {parent, document: {}};
    frame.frameElement = {tagName: 'IFRAME', ownerDocument: parent.document};
    parent.document.activeElement = frame.frameElement;
    chain.push(frame);
    parent = frame;
  }
  chain.forEach((frame, i) => {
    frame.document.activeElement ??= {tagName: 'BODY'};
    frame.getSelection = () => ({isCollapsed: !selected[i], toString: () => selected[i]});
  });
  return chain;
}

function inFrame(frame) {
  globalThis.window = frame;
  window.document = frame.document;
  globalThis.document = frame.document;
  globalThis.getSelection = frame.getSelection;
  return focus();
}

test('Text selected in a same-origin frame is found in that frame, not the page around it', () => {
  const [top, article] = frames('', 'Just this sentence.');
  assert.equal(inFrame(top), 'elsewhere');
  assert.equal(inFrame(article), 'selection');
});

test('A focused frame with nothing selected leaves the whole page to save', () => {
  const [top, video] = frames('', '');
  assert.equal(inFrame(top), 'elsewhere');
  assert.equal(inFrame(video), 'page');
  assert.equal(inFrame(frames('')[0]), 'page');
});

test('A frame that lost focus to its parent does not claim a stale selection', () => {
  const [top, article] = frames('Page text.', 'Old frame text.');
  top.document.activeElement = {tagName: 'BODY'};
  assert.equal(inFrame(top), 'selection');
  assert.equal(inFrame(article), 'elsewhere');
});

test('A frame whose parent hides it from the extension never claims the focus', () => {
  const [, ad] = frames('', 'Ad copy.');
  ad.frameElement = null;
  assert.equal(inFrame(ad), 'elsewhere');
});

test('A selection inside a focused frame\'s text field counts, so the field refusal runs there', () => {
  const [, comments] = frames('', '');
  comments.document.activeElement = {tagName: 'TEXTAREA', selectionStart: 2, selectionEnd: 9};
  assert.equal(inFrame(comments), 'selection');
});
