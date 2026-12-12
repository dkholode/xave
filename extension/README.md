# Save to Xave (desktop browser extension)

Save to Xave is a Chrome extension. It saves the page in your current tab, or the text you selected, as a zip file that Xave on your phone imports.

It works in Chrome, Edge, Brave, and other browsers built on Chromium 116 or later.

## Install

1. Download or clone this repository.
2. Open `chrome://extensions` (in Edge, `edge://extensions`).
3. Turn on **Developer mode**.
4. Click **Load unpacked** and pick the `extension` folder.
5. Optional: pin **Save to Xave** to the toolbar from the puzzle-piece menu.

## Save a page

1. Open the page and let it finish loading. For a thread, scroll until the replies you want are on the page.
2. Click **Save to Xave**, or press **Alt+Shift+S**. To change the shortcut, open `chrome://extensions/shortcuts`.
3. The button shows **OK** when Chrome accepts the download to `Downloads/Xave Inbox`. It shows **!** if capture or starting the download fails. Hover over it to see why.

To save only part of a page, select the text first. Xave saves the selection under the page's title.
Select text in the article body. Xave can save a selection inside an embedded page from the same origin. If Chrome blocks access to a frame, open that page in its own tab and select the text there. Xave refuses selections in text fields.

## Move the zip to Xave

1. Use a folder sync app to copy `Downloads/Xave Inbox` to your Android device.
2. In Xave, choose **⋮ > Import > Desktop inbox > Choose folder** and select that copy. Xave checks it when you open the app, about once an hour, and while you read if the folder provider reports a change.

For a single transfer, copy the ZIP and choose **⋮ > Library files > Restore from backup**. Desktop ZIPs are unencrypted. Keep this folder private and separate from encrypted device sync.

Each zip holds one saved page. Restoring the same zip twice adds the page once, but saving a page twice makes two zips and two copies.

## What it saves

Xave on desktop uses the same capture code as the Android app, so it saves the same things:

- X posts and threads you have loaded, X Articles, Substack posts, and blog posts.
- Articles on sites without a feed, such as docs, newsletters, and news sites. Index pages and pages with too little text are refused.
- GitHub READMEs, issues, pull requests, and discussions, with each comment's author.
- Reddit posts and their loaded comments, on new and old Reddit.
- Hacker News stories and their loaded comments.
- YouTube transcripts. Open the transcript below the video's description first. The video itself isn't saved.

## Privacy

- The extension reads a page only when you click the button or press the shortcut. It asks for no access to sites in advance.
- The extension writes to Downloads. It contacts image hosts to fetch pictures and uses no Xave server.
- Images are downloaded without your cookies or sign-ins. An image the site won't share that way is left out of the zip. In Xave, open the page and choose **⋮ > Retry missing images**. Videos aren't saved.
- The zip holds the page's text, links, and images. Links with a user name or password in them are dropped.

## Limits

- On a page behind a sign-in or paywall, only the text your browser shows is saved.
- Browser pages such as `chrome://` pages and the Chrome Web Store can't be saved.
- At most 40 images are saved per page, up to 15 MB each and 32 MB in total.

## Tests

Run this from the repository root with Node.js 22.7 or later and Python 3.

```bash
node --test extension/tests/*.test.mjs
```

The capture code is a copy of `android/app/src/main/assets/capture.js`, and the tests check the two match. After changing the Android copy, run:

```bash
cp android/app/src/main/assets/capture.js extension/capture.js
```
