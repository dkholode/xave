# Security policy

## Reporting a vulnerability

Please report security problems privately through GitHub: open the repository's
**Security** tab and choose **Report a vulnerability**. Don't open a public
issue for them.

Include the affected version, steps to reproduce, and the impact you expect.
You should get a response within a week.

## Supported versions

Security fixes go into the latest release.

## Security model

Xave captures content from X, Substack, and blogs, so it treats every page as
untrusted:

- The capture script runs in the page through `evaluateJavascript` and only
  returns data. Websites have no JavaScript bridge into the app.
- The online browser loads HTTPS pages only, and blocks mixed content, file
  access, and third-party cookies.
- Saved reading opens with JavaScript disabled, network loads blocked, and a
  Content Security Policy that permits only inline styles and the article's
  own stored images.
- Captured text is escaped, and only `http`/`https` links without embedded
  credentials are kept.
- Images are downloaded over HTTPS only, through at most five redirects. Site
  cookies are sent only to images on the captured page's own host, and never on
  to where one redirects. SVG images are shown only as images, which can't run
  scripts or load anything, and are not sent to another app when you share a
  figure. Cookies are never saved in articles or exports.
- The library and browser sessions are stored in the app's private storage.
  Cloud backup is off. Device-to-device transfer on Android 12 and later copies
  only the library, reading settings, what you follow, and links waiting to
  save, never browser data such as cookies.
  On Android 11 and earlier, nothing is backed up or transferred.
- A library backup holds only saved articles and their images. Restoring one
  treats it as untrusted: only article and image entries with the expected
  names are kept, every entry counts toward a size cap and a file count cap, an
  article that isn't valid JSON, is nested deeper than any capture, or holds
  more values than any capture is skipped, a backup cut off before its end is
  refused, existing saves are never overwritten, a restore that fails partway
  adds nothing, and library rows are rebuilt from the articles.

Reports that bypass any of these are in scope.
