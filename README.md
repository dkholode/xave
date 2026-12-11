<p align="center">
  <img src=".github/logo.svg" width="96" alt="Xave logo">
</p>

<h1 align="center">Xave</h1>

<p align="center">
  <a href="https://github.com/dkholode/xave/actions/workflows/ci.yml"><img src="https://github.com/dkholode/xave/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/dkholode/xave/releases/latest"><img src="https://img.shields.io/github/v/release/dkholode/xave" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/dkholode/xave" alt="License"></a>
</p>

Xave is an Android app for saving X posts, threads, and Articles, plus
Substack and blog posts, to read offline. Open a post in its built-in browser, capture what it loaded, and keep a
clean, script-free copy on your device. It runs on Android 8 or later, including
phones, tablets, and e-ink devices such as the Boox Palma.

<p>
  <img src="screenshots/library-light.png" width="240" alt="Library showing how far each item is read">
  <img src="screenshots/reader-light.png" width="240" alt="Reading a saved blog post in the light theme">
  <img src="screenshots/reader-dark.png" width="240" alt="Reading a saved thread in the dark theme">
</p>

## Install

Download the latest APK from
[Releases](https://github.com/dkholode/xave/releases), open it on your device,
and allow installation from that source when prompted. Google Play Protect may
warn that it doesn't recognize the developer; choose **More details >
Install anyway** to continue. To build it yourself, see
[android/README.md](android/README.md).

### Updates

Xave doesn't check for updates itself. To hear about new versions, watch this
repository's releases on GitHub (**Watch > Custom > Releases**), or add the
repository to [Obtainium](https://github.com/ImranR98/Obtainium). A new APK
installs over the old one and keeps your library. **⋮ > About** in the library
shows the version you have.

## Use

1. Paste a link to an X post or Article, a Substack post, or a blog post, or use
   Share in the X or Substack app and pick Xave. A blog post saves only if its
   site has an RSS or Atom feed. A link you already saved opens your saved copy.
   To keep reading where you are, pick **Xave later** instead. The link waits,
   and the next time you open Xave it saves every waiting link one at a time,
   the way bookmarks import. A link that doesn't load, such as when you're
   offline, waits for the next time. Stopping asks whether to save the rest
   later or discard them. If you copy a link to an X or substack.com post and
   then open Xave, the library offers to save it.
2. Let the page load. A single post, a thread, an X Article, a Substack post,
   or a blog post saves and opens by itself. A thread scrolls by itself until
   no more of its posts load. If its images take more than a moment to
   download, the text opens first and they appear once they download.
   If the post doesn't load, or the page can't load at all, Xave tells you and
   saves nothing. Tap **↻** to load the page again.
   When a post links to a Substack or blog post, Xave saves the post, then
   opens each link and saves the ones that are Substack or blog posts, and
   shows you the first of those. Links to other pages are skipped, so you see
   the post.
3. A paid Substack or Ghost post that shows only its free part waits for you:
   sign in with the link on the page to save all of it. If the free part is
   long enough to save, you can tap **Capture** to save just that.
4. Touch the page before it saves to look it over first: Xave stops and waits
   for you. Sign in to X if it asks, expand long posts, scroll to load the posts
   you want, then tap **Capture**. Replies from other accounts aren't saved. If
   signing in with Google or Apple doesn't work inside Xave, sign in with your X
   username and password.
5. If something is missing, press Back to return to the loaded page, scroll
   further, and capture again. The new capture replaces the old one, after
   asking if it has fewer posts or images. A different post you tapped through
   to is saved separately. After Xave opens a post's links, Back returns to
   the library instead; use **⋮ > Open original** to load the post again.
   **‹** returns to the library, and a save that is still downloading images
   finishes in the background.
6. In the reader, the **⋮** menu has text size, find, theme, share link,
   export, open original, and delete, plus retry missing images when a save
   is missing some. Your reading position is saved. Text starts at your system
   font size. Tap an image to open it full screen, where you can pinch to zoom.
   A table keeps its rows and columns; swipe a wide one sideways. After
   **Find**, **Previous / Next** step through the matches; tap the match count
   to stop.
   **Export** saves a self-contained HTML file or opens Android's
   Print / Save as PDF dialog, if a print service is installed.
7. **⋮ > Search** in the library finds saved items by their first line or
   author, then by their saved text, with the words around the match. An item
   found by its text opens with **Find** on your search, and Back returns to
   the same results. Back closes the search. Each item shows how far you've
   read it: New, a percentage, or Read. **Show unread** hides the ones you've
   finished. To delete or export items, long-press one or use **⋮ > Select**,
   check the ones you want, then tap **Delete** or **Export**. Deleting needs
   no confirmation: the library then offers **Undo** until you open something
   else. **Export** saves the items as one EPUB book, a chapter each, for an
   e-reader app.
8. To always look over the page and tap **Capture** yourself, choose
   **⋮ > Auto-save** in the library, then **Review the page, then tap Capture**.
9. To save your X bookmarks in one go, choose **⋮ > Import X bookmarks** in the
   library. Sign in to X if it asks, scroll down to load older bookmarks, then
   tap **Choose**. Check the ones you want and tap **Import**. Bookmarks
   already in your library are marked and can't be checked. Xave saves the
   rest one at a time and scrolls each thread to load its posts. When a post
   links to a Substack or blog post, Xave opens that link next and saves the
   post it leads to, unless your library already has it. Links to other pages
   are skipped. Keep Xave open until it finishes; the screen stays on
   meanwhile. Anything that didn't save is listed with the reason. Tap it to
   open it and capture it yourself.

**Theme**, in the **⋮** menu, follows your system's dark mode by default. Choose
**Light** on e-ink screens for the sharpest text.

## Capture limits

- X threads contain the loaded posts by the linked post's author. Xave does not
  verify reply relationships or guarantee a complete thread. Check each capture.
- Open the full reading view before capturing an X Article. Unusual Article
  layouts may capture incompletely.
- A blog post's page must hold one post: one Substack post body, or on other
  blogs exactly one `<article>`, so a blog's home page that lists several
  posts isn't saved. A page without `<article>` saves only when it declares
  itself an article (`og:type`) and marks exactly one post body, such as
  `.post-content` or `.prose`. Xave leaves out subscribe boxes and a closing subscribe
  link, and, when the site marks its post body, whatever follows it, such as
  related posts. Other text a site adds after every post may be saved with it.
- Loaded images are saved within size and time limits. Missing images are
  marked, and the save message counts them. **⋮ > Retry missing images** in
  the reader downloads them again without reloading the page. GIFs are saved
  and play when you tap them. A video keeps only its still frame, which links
  to the original. Audio and interactive widgets are not downloaded and link to
  the original.
- A quoted post is saved as a link to it, not its text. Save it separately to
  read it offline.
- Capturing needs internet access. Saved reading blocks scripts and network
  loads. Opening a link to X takes you back online. Tapping another link asks
  whether to save it in Xave, which works when it leads to a Substack or blog
  post, or open it in your browser.

## Privacy

Your library and sign-ins stay on your device. Xave has no account, server,
analytics, or ads, and it doesn't use cloud backup. On Android 12 and later,
Android's transfer to a new phone copies your library but not your sign-in.
Uninstalling the app or clearing its data deletes the library. **⋮ > Back up
library** saves it to one zip file, and **⋮ > Restore from backup** adds it back on
this or another device. **⋮ > Sign out of all sites** removes every sign-in,
including X and Substack, and keeps the library.

Xave saves pages you can already open in your own browser, for your personal
reading. Respect content owners' rights and X's terms.

## Contributing

Bug reports, X capture fixes, and pull requests are welcome. See
[CONTRIBUTING.md](CONTRIBUTING.md). To report a security problem, see
[SECURITY.md](SECURITY.md).

## License

[Apache License 2.0](LICENSE)
