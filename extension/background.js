import {collect, focus} from './collect.js';
import {libraryZip} from './library-zip.js';

// The toolbar button and its shortcut save the page in the current tab. activeTab lets the extension read only that tab,
// and only after you ask.
chrome.action.onClicked.addListener(tab => save(tab));

async function save(tab) {
  try {
    // Text selected in an embedded frame is saved from that frame. activeTab reaches only frames from the page's own
    // origin, so when the focus ends in any other frame, no frame claims it and Xave refuses rather than save the page.
    const frames = await chrome.scripting.executeScript({target: {tabId: tab.id, allFrames: true}, func: focus});
    const focused = frames.find(frame => frame.result === 'selection' || frame.result === 'page');
    if (!focused) return show(tab, '!', "Xave can't read inside this embedded frame. Click the article outside it, then save again.");
    const frameId = focused.result === 'selection' ? focused.frameId : 0;
    const target = {tabId: tab.id, frameIds: [frameId]};
    await chrome.scripting.executeScript({target, files: ['capture.js']});
    const [{result}] = await chrome.scripting.executeScript({target, func: collect, args: [focused.result === 'selection']});
    if (result.doc.error) return show(tab, '!', result.doc.error);
    // A frame's own address can be about:srcdoc, so a selection from a frame saves under the page's title and address.
    const doc = frameId ? {...result.doc, title: tab.title || result.doc.title, source: tab.url} : result.doc;
    const images = result.images.map(data => data === null ? null : Uint8Array.from(atob(data), c => c.charCodeAt(0)));
    const zip = libraryZip(doc, images, {id: crypto.randomUUID()});
    let text = '';
    for (let i = 0; i < zip.length; i += 0x8000) text += String.fromCharCode(...zip.subarray(i, i + 0x8000));
    // A service worker can't make blob: links, so the zip downloads from a data: link.
    await chrome.downloads.download({url: 'data:application/zip;base64,' + btoa(text), filename: 'Xave Inbox/' + fileName(doc.title) + '.zip',
      conflictAction: 'uniquify', saveAs: false});
    show(tab, 'OK', 'Saving to Downloads/Xave Inbox. Connect this folder in Xave under Import, then Desktop inbox.');
  } catch (error) {
    show(tab, '!', /Cannot access|cannot be scripted/i.test(String(error?.message)) ? "Xave can't read this page." : String(error?.message || error));
  }
}

// The button shows how the save went on that tab until it loads another page; its tooltip says why.
function show(tab, badge, title) {
  chrome.action.setBadgeText({tabId: tab.id, text: badge});
  chrome.action.setBadgeBackgroundColor({tabId: tab.id, color: badge === 'OK' ? '#2e7d32' : '#c62828'});
  chrome.action.setTitle({tabId: tab.id, title: 'Xave: ' + title});
}

// Letters and digits only, so the name works on every system's file names.
const fileName = title => (title || '').toLowerCase().normalize('NFKD').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60).replace(/-+$/, '') || 'xave-save';
