// Builds the zip Xave's "Restore backup" imports: library/<id>.json, then images/<id>/<n>.<ext>, then the empty
// backup-complete entry, which Xave requires last. Entries are stored uncompressed, with sizes and CRC in each local
// header, since Android reads the zip as a stream.

// Xave reads image files by their first bytes' type, and anything else stays out of the zip.
const types = [
  ['png', [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]],
  ['jpg', [0xff, 0xd8, 0xff]],
  ['gif', [0x47, 0x49, 0x46, 0x38]],
  ['webp', [0x52, 0x49, 0x46, 0x46, null, null, null, null, 0x57, 0x45, 0x42, 0x50]],
];
const imageType = bytes => types.find(([, magic]) => bytes.length >= magic.length && magic.every((b, i) => b === null || bytes[i] === b))?.[0];
// The app's own limits: 8 MB for an article, 15 MB and 40 files for its images.
const ARTICLE_BYTES = 8 * 1024 * 1024, IMAGE_BYTES = 15 * 1024 * 1024, IMAGES = 40;

const crcTable = Array.from({length: 256}, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});
const crc32 = bytes => {
  let c = 0xffffffff;
  for (const b of bytes) c = crcTable[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
};

/**
 * doc is what capture.js returned. images holds the bytes fetched for each image block in order, or null where the fetch
 * failed; the app downloads those later. id is the article's lowercase UUID.
 */
export function libraryZip(doc, images, {id, now = new Date()}) {
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(id)) throw new Error('Bad article id');
  const source = new URL(doc.source);
  if (!/^https?:$/.test(source.protocol)) throw new Error('Xave saves web pages only');
  source.username = source.password = '';
  const files = [];
  let n = 0;
  const blocks = doc.blocks.map(block => {
    if (block.kind !== 'image') return block;
    const bytes = images[n++];
    const type = bytes && n <= IMAGES && bytes.length <= IMAGE_BYTES && imageType(bytes);
    if (!type) return block;
    const saved = {...block, file: (n - 1) + '.' + type};
    // An inline image is a file now, so its payload need not stay in the article, as in the app.
    if (saved.url?.startsWith('data:')) delete saved.url;
    files.push([`images/${id}/${saved.file}`, bytes]);
    return saved;
  });
  const savedAt = new Intl.DateTimeFormat(undefined, {dateStyle: 'medium', timeStyle: 'short'}).format(now);
  const article = new TextEncoder().encode(JSON.stringify({...doc, source: source.href, blocks, savedAt}));
  if (article.length > ARTICLE_BYTES) throw new Error('This page is too large for Xave');
  return zip([[`library/${id}.json`, article, now], ...files, ['backup-complete', new Uint8Array()]]);
}

function zip(entries) {
  const local = [], central = [];
  let offset = 0;
  for (const [name, data, time] of entries) {
    const path = new TextEncoder().encode(name);
    const crc = crc32(data);
    const when = time || new Date(1980, 0, 1);
    const dosTime = when.getHours() << 11 | when.getMinutes() << 5 | when.getSeconds() >> 1;
    const dosDate = (when.getFullYear() - 1980) << 9 | (when.getMonth() + 1) << 5 | when.getDate();
    // The extended timestamp field carries the save time in UTC, which Xave shows as the article's save date.
    const extra = time ? bytes([[0x5455, 2], [5, 2], [1, 1], [Math.floor(time.getTime() / 1000), 4]]) : new Uint8Array();
    const shared = [[20, 2], [0x0800, 2], [0, 2], [dosTime, 2], [dosDate, 2], [crc, 4], [data.length, 4], [data.length, 4], [path.length, 2], [extra.length, 2]];
    const header = bytes([[0x04034b50, 4], ...shared]);
    local.push(header, path, extra, data);
    central.push(bytes([[0x02014b50, 4], [20, 2], ...shared, [0, 2], [0, 2], [0, 2], [0, 4], [offset, 4]]), path, extra);
    offset += header.length + path.length + extra.length + data.length;
  }
  const size = central.reduce((sum, part) => sum + part.length, 0);
  const end = bytes([[0x06054b50, 4], [0, 2], [0, 2], [entries.length, 2], [entries.length, 2], [size, 4], [offset, 4], [0, 2]]);
  const out = new Uint8Array(offset + size + end.length);
  let at = 0;
  for (const part of [...local, ...central, end]) { out.set(part, at); at += part.length; }
  return out;
}

// Little-endian fields, each [value, width in bytes].
function bytes(fields) {
  const out = new Uint8Array(fields.reduce((sum, [, width]) => sum + width, 0));
  let at = 0;
  for (const [value, width] of fields) for (let i = 0; i < width; i++) out[at++] = Math.floor(value / 2 ** (8 * i)) & 0xff;
  return out;
}
