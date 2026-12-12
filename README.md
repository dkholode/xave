<p align="center">
  <img src=".github/logo.svg" width="96" alt="Xave logo">
</p>

<h1 align="center">Xave</h1>

<p align="center">
  <a href="https://github.com/dkholode/xave/actions/workflows/ci.yml"><img src="https://github.com/dkholode/xave/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/dkholode/xave/releases/latest"><img src="https://img.shields.io/github/v/release/dkholode/xave" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/dkholode/xave" alt="License"></a>
</p>

Save posts, threads, articles, PDFs and selected text to read offline on Android.

- **Offline copies.** Each save is a clean copy on your device, with no scripts and no network loads.
- **Any Android 8+ device.** Phones, tablets, and e-ink readers like the Boox Palma.
- **No account.** No server, analytics, or ads.

<p>
  <img src="screenshots/library-light.png" width="240" alt="Library showing how far each item is read">
  <img src="screenshots/reader-light.png" width="240" alt="Reading a saved blog post in the light theme">
  <img src="screenshots/reader-dark.png" width="240" alt="Reading a saved thread in the dark theme">
</p>

## Install

1. Download the latest APK from [Releases](https://github.com/dkholode/xave/releases).
2. Open it on your device and allow installs from that source.
3. If Play Protect warns about the developer, tap **More details > Install anyway**.

Xave doesn't check for updates. To hear about them, watch this repo's releases (**Watch > Custom > Releases**) or add it to [Obtainium](https://github.com/ImranR98/Obtainium). A new APK installs over the old one and keeps your library. **⋮ > About** shows the version you have.

## Use

1. Share a post from the X or Substack app and pick **Xave**, or paste a link into Xave.
2. Xave loads the page and saves it. A thread scrolls itself until all its posts load.
3. The saved copy opens in the reader.

To look the page over first, touch it before it saves. Xave waits until you tap **Capture**.

| To | Do this |
|---|---|
| Save a link without leaving the app you're in | Share it to **Xave later**. Android can save it in the background. |
| Read for 5, 15, 30, or 60 minutes | Tap **Start reading** and choose a time. |
| Turn pages on an e-reader | In the reader, choose **⋮ > Turn pages with volume keys**. |
| Save all your X bookmarks | **⋮ > Import > Import X bookmarks** |
| Save a PDF or a page from your computer | **⋮ > Import** for PDFs and the [desktop inbox](extension/README.md) |
| Read one page at a time, listen or highlight | Tap **Pages** in the reader. |
| Find a passage or your notes | **⋮ > Search passages** or **⋮ > Highlights** |
| Get new posts or edits | In the reader, choose **⋮ > Follow feed** or **Follow updates**. |
| Find something you saved | **⋮ > Search** looks through titles, authors, and saved text. |
| Hide what you've finished | Tap **Show unread** above the list. |
| Delete or export several items | Long-press one, or **⋮ > Select**. |
| Read on an e-reader app | Select items, then **Export** them as one EPUB. |
| Change text size or theme, or find text | **⋮** in the reader |
| Sync articles, notes and progress | **⋮ > Sync devices** with a shared folder and a pairing code |
| Send a one-time copy | **⋮ > Library files > Send library**, then **Library files > Restore from backup** on the other device. |

The [user guide](GUIDE.md) covers every option, paid posts, and fixing a capture that missed something.

## What gets saved

- X: single posts, threads by the post's author, and X Articles.
- Substack, blogs, docs, newsletters and news articles, including pages without feeds.
- GitHub READMEs and discussions, Reddit and Hacker News discussions, and visible YouTube transcripts.
- Images and GIFs. A video keeps its still frame, linked to the original.
- On X, quotes include the visible text and author when available. Replies by other accounts are left out.

Check each capture. Xave saves what the page loaded and can't promise a complete thread. See [capture limits](GUIDE.md#capture-limits).

## Privacy

Sign-ins stay on the device. Optional sync writes encrypted files to a folder you choose. Library exports and desktop inbox ZIPs are unencrypted. Only share them with people and services you trust. Uninstalling Xave deletes the local library. **⋮ > Sign out of all sites** removes sign-ins and keeps the library.

Xave saves pages you can already open in your browser, for personal reading. Respect content owners' rights and X's terms.

## Contributing

Bug reports, capture fixes, and pull requests are welcome. Start with [CONTRIBUTING.md](CONTRIBUTING.md), and [android/README.md](android/README.md) to build and test. Report security problems through [SECURITY.md](SECURITY.md).

## License

[Apache License 2.0](LICENSE)
