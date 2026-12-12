// Runs in the page, in the extension's isolated world, after capture.js. Chrome copies this function into the page, so it
// uses nothing from this module. It returns the capture and each image block's bytes as base64, or null where a fetch
// failed. Fetches send no cookies, and the page's own access rules apply, so an image another site won't share is left
// for the app to download.
export async function collect(expectSelection = false) {
  const picked = getSelection();
  const collector = window.__xaveCollector;
  let doc;
  try {
    // Chrome can report a collapsed page selection while text is selected inside a form control.
    const field = window.document?.activeElement;
    if ((field?.tagName === 'INPUT' || field?.tagName === 'TEXTAREA') && field.selectionEnd > field.selectionStart)
      return {doc: {error: "Xave can't save text selected inside a form field. Select text in the article instead."}};
    const selected = picked && !picked.isCollapsed && picked.toString().trim();
    if (expectSelection && !selected) return {doc: {error: 'The selection changed. Select the text again and retry.'}};
    doc = JSON.parse(selected ? collector.selection(window !== window.top) : collector.capture());
  } finally {
    collector.stop?.();
    delete window.__xaveCollector;
  }
  if (doc.error) return {doc};
  let remaining = 32 * 1024 * 1024;
  const fetchImage = async url => {
    try {
      const response = await fetch(url, {credentials: 'omit', signal: AbortSignal.timeout(12000)});
      if (!response.ok || !response.body) return null;
      const reader = response.body.getReader();
      const chunks = [];
      let size = 0;
      while (true) {
        const {done, value} = await reader.read();
        if (done) break;
        size += value.length;
        if (size > Math.min(remaining, 15 * 1024 * 1024)) {
          await reader.cancel();
          return null;
        }
        chunks.push(value);
      }
      if (size > remaining) return null;
      remaining -= size;
      let text = '';
      for (const data of chunks) {
        for (let i = 0; i < data.length; i += 0x8000) text += String.fromCharCode(...data.subarray(i, i + 0x8000));
      }
      return btoa(text);
    } catch (_) {
      return null;
    }
  };
  const urls = doc.blocks.filter(block => block.kind === 'image').slice(0, 40).map(block => block.url);
  const images = new Array(urls.length).fill(null);
  let next = 0;
  async function download() {
    while (next < urls.length && remaining > 0) {
      const i = next++;
      if (/^(https?:|data:image\/)/.test(urls[i] || '')) images[i] = await fetchImage(urls[i]);
    }
  }
  await Promise.all([download(), download(), download()]);
  return {doc, images};
}

// Runs in every frame of the tab that Chrome lets the extension read, before the save. Only the frame where the keyboard
// focus ends says 'selection' or 'page'. A frame the extension can't read returns nothing, so when the focus ends in one,
// every frame that answers says 'elsewhere'.
export function focus() {
  const active = document.activeElement;
  if (active?.tagName === 'IFRAME' || active?.tagName === 'FRAME') return 'elsewhere';
  for (let frame = window; frame !== frame.parent; frame = frame.parent) {
    if (frame.frameElement?.ownerDocument.activeElement !== frame.frameElement) return 'elsewhere';
  }
  const picked = getSelection();
  const field = (active?.tagName === 'INPUT' || active?.tagName === 'TEXTAREA') && active.selectionEnd > active.selectionStart;
  return field || picked && !picked.isCollapsed && picked.toString().trim() ? 'selection' : 'page';
}
