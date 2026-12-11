# Xave user guide

Everything Xave does, by task. For a quick start, see the [README](README.md).

- [Save a post](#save-a-post)
- [Save links for later](#save-links-for-later)
- [Import X bookmarks](#import-x-bookmarks)
- [Paid posts](#paid-posts)
- [Fix a capture](#fix-a-capture)
- [Read](#read)
- [Manage your library](#manage-your-library)
- [Back up, restore, and sign out](#back-up-restore-and-sign-out)
- [Capture limits](#capture-limits)

## Save a post

1. Paste a link to an X post or Article, a Substack post, or a blog post. Or use Share in the X or Substack app and pick **Xave**.
2. Let the page load. A single post, a thread, an X Article, a Substack post, or a blog post saves and opens by itself.

What to expect:

- A blog post saves only if its site has an RSS or Atom feed.
- A link you already saved opens your saved copy.
- A thread scrolls by itself until no more of its posts load.
- If images take more than a moment, the text opens first and the images appear once they download.
- If the post or page doesn't load, Xave tells you and saves nothing. Tap **↻** to load the page again.

### Look it over first

Touch the page before it saves, and Xave stops and waits for you. Then:

- Sign in to X if it asks. If signing in with Google or Apple doesn't work inside Xave, use your X username and password.
- Expand long posts, and scroll to load the posts you want.
- Tap **Capture**.

To always review the page and tap **Capture** yourself, choose **⋮ > Auto-save > Review the page, then tap Capture** in the library.

### Linked articles

When a post links to a Substack or blog post, Xave saves the post, then opens each link and saves the ones that are Substack or blog posts. It shows you the first of those. Links to other pages are skipped, so you see the post.

## Save links for later

- **Share to Xave later** to keep reading where you are. The link waits, and the next time you open Xave it saves every waiting link one at a time.
- A link that doesn't load, such as when you're offline, waits for the next time.
- Stopping asks whether to save the rest later or discard them.
- If you copy a link to an X or substack.com post and then open Xave, the library offers to save it.

## Import X bookmarks

1. In the library, choose **⋮ > Import X bookmarks**.
2. Sign in to X if it asks, then scroll down to load older bookmarks.
3. Tap **Choose**, check the ones you want, and tap **Import**.

During the import:

- Bookmarks already in your library are marked and can't be checked.
- Xave saves the rest one at a time and scrolls each thread to load its posts.
- When a post links to a Substack or blog post, Xave saves that post too, unless your library already has it. Links to other pages are skipped.
- Keep Xave open until it finishes. The screen stays on meanwhile.
- Anything that didn't save is listed with the reason. Tap it to open it and capture it yourself.

## Paid posts

A paid Substack or Ghost post that shows only its free part waits for you. Sign in with the link on the page to save all of it. If the free part is long enough to save, you can tap **Capture** to save just that.

## Fix a capture

If something is missing, press Back to return to the loaded page, scroll further, and capture again.

- The new capture replaces the old one. Xave asks first if the new one has fewer posts or images.
- A different post you tapped through to is saved separately.
- After Xave opens a post's links, Back returns to the library instead. Use **⋮ > Open original** to load the post again.
- **‹** returns to the library. A save that is still downloading images finishes in the background.

## Read

The reader's **⋮** menu has text size, find, theme, share link, export, open original, and delete. It adds **Retry missing images** when a save is missing some.

- Your reading position is saved.
- Text starts at your system font size.
- Tap an image to open it full screen, where you can pinch to zoom.
- A table keeps its rows and columns. Swipe a wide one sideways.
- After **Find**, **Previous / Next** step through the matches. Tap the match count to stop.
- **Export** saves a self-contained HTML file, or opens Android's Print / Save as PDF dialog if a print service is installed.
- **Theme** follows your system's dark mode by default. Choose **Light** on e-ink screens for the sharpest text.

## Manage your library

- Each item shows how far you've read it: New, a percentage, or Read. **Show unread** hides the ones you've finished.
- **⋮ > Search** finds items by their first line or author, then by their saved text, with the words around the match. An item found by its text opens with **Find** on your search, and Back returns to the same results. Back closes the search.
- To delete or export items, long-press one or use **⋮ > Select**, check the ones you want, then tap **Delete** or **Export**.
- Deleting needs no confirmation. The library offers **Undo** until you open something else.
- **Export** saves the items as one EPUB book, a chapter each, for an e-reader app.

## Back up, restore, and sign out

- **⋮ > Back up library** saves your library to one zip file.
- **⋮ > Restore from backup** adds it back, on this or another device.
- Uninstalling the app or clearing its data deletes the library.
- Xave doesn't use cloud backup. On Android 12 and later, Android's transfer to a new phone copies your library but not your sign-in.
- **⋮ > Sign out of all sites** removes every sign-in, including X and Substack, and keeps the library.

## Capture limits

### Threads and Articles

- X threads contain the loaded posts by the linked post's author. Xave does not verify reply relationships or guarantee a complete thread. Check each capture.
- Replies from other accounts aren't saved.
- Open the full reading view before capturing an X Article. Unusual Article layouts may capture incompletely.

### Blog posts

- The page must hold one post: one Substack post body, or on other blogs exactly one `<article>`. A blog's home page that lists several posts isn't saved.
- A page without `<article>` saves only when it declares itself an article (`og:type`) and marks exactly one post body, such as `.post-content` or `.prose`.
- Xave leaves out subscribe boxes and a closing subscribe link. When the site marks its post body, it also leaves out whatever follows it, such as related posts.
- Other text a site adds after every post may be saved with it.

### Images and media

- Loaded images are saved within size and time limits. Missing images are marked, and the save message counts them.
- **⋮ > Retry missing images** in the reader downloads them again without reloading the page.
- GIFs are saved and play when you tap them.
- A video keeps only its still frame, which links to the original.
- Audio and interactive widgets are not downloaded and link to the original.

### Quoted posts and links

- A quoted post is saved as a link to it, not its text. Save it separately to read it offline.
- Capturing needs internet access. Saved reading blocks scripts and network loads.
- Opening a link to X takes you back online.
- Tapping another link asks whether to save it in Xave or open it in your browser. Saving works when it leads to a Substack or blog post.
