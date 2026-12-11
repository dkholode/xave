/* Runs only in the online browser. No native JS bridge is exposed to websites. */
(() => {
  const xSite = host => /(^|\.)(x|twitter)\.com$/i.test(host);
  // Same post, same collector: photo overlays and query changes keep posts that X has scrolled out of the page.
  // Off X the query can name the post, as in WordPress's /?p=123.
  const pageKey = href => {
    const url = new URL(href);
    if (!xSite(url.hostname)) return url.origin + url.pathname + url.search;
    const match = url.pathname.match(/^\/(?:[^/]+|i\/web)\/status(?:es)?\/(\d+)/);
    return match ? 'status:' + match[1] : url.origin + url.pathname;
  };
  if (window.__xaveCollector) {
    if (window.__xaveCollector.key === pageKey(location.href)) return;
    window.__xaveCollector.stop();
  }
  const source = location.href;
  const key = pageKey(source);
  const isX = xSite(location.hostname);
  const substackBody = '.available-content .body.markup';
  // Off X, only blog posts save: the page must declare an RSS or Atom feed. Substack marks its post body;
  // other blogs wrap a post page in one <article>, while their index pages list several.
  const hasFeed = () => !!document.querySelector('link[rel~="alternate"][href][type^="application/rss+xml"], link[rel~="alternate"][href][type^="application/atom+xml"]');
  const severalPosts = () => document.querySelectorAll(substackBody).length > 1
    || !document.querySelector(substackBody) && document.querySelectorAll('article').length > 1;
  // A page off X that answered with an error status holds no post while it still shows the address that answered, since a
  // blog can route to another post in place. A site's check of the browser answers 403, 429, or 503, then loads the page
  // in its place, so that page may still lead to one.
  // A site can trim tracking parameters and a trailing slash from its address as it loads, which keeps the same page.
  const route = href => {
    const url = new URL(href);
    const query = url.search.slice(1).split('&').filter(p => p && !/^(utm_[^=]*|fbclid|gclid|showWelcomeOnShare)(=|$)/.test(p)).join('&');
    return url.origin + url.pathname.replace(/\/+$/, '') + (query ? '?' + query : '') + (/^#!?\//.test(url.hash) ? url.hash : '');
  };
  const httpStatus = () => {
    const entry = isX ? null : window.performance?.getEntriesByType?.('navigation')[0];
    return entry?.name && route(entry.name) === route(location.href) ? entry.responseStatus || 0 : 0;
  };
  const checking = () => [403, 429, 503].includes(httpStatus());
  // A post page without an <article>, such as claude.dev's, still declares itself an article in its Open Graph type,
  // while its index pages declare a website. Its post is then the one element marked as the post body, where .prose
  // also counts: it is how Tailwind's typography plugin styles post text.
  const declaresArticle = () => document.querySelector('meta[property="og:type"]')?.content.trim().toLowerCase() === 'article';
  function blogPost() {
    if (isX || !hasFeed()) return null;
    const articles = document.querySelectorAll('article');
    const bodies = document.querySelectorAll(substackBody);
    if (bodies.length) return bodies.length === 1 ? bodies[0] : null;
    if (articles.length || !declaresArticle()) return articles.length === 1 ? articles[0] : null;
    const marked = outermost([...document.querySelectorAll(blogBody + ', .prose')].filter(el => visible(el) && el.innerText.trim() && !el.closest(pageChrome)));
    return marked.length === 1 ? marked[0] : null;
  }
  // Blogs mark their post body with these classes. What follows the body in the post, such as a subscribe line, related
  // posts, or comments, is the site's, not the post's, except for endnotes.
  const blogBody = '[itemprop="articleBody"], .e-content, .entry-content, .post-content, .post-body, .article-content, .gh-content';
  // A page's footer and navigation belong to the site, so a post body or paywall there isn't the post's.
  const pageChrome = 'nav, footer, [role="navigation"], [role="contentinfo"]';
  // Nested matches, such as .entry-content inside .post-content, are one body.
  const outermost = els => els.filter(b => !els.some(outer => outer !== b && outer.contains(b)));
  const endnotes = '[role="doc-endnotes"], .footnotes, #footnotes';
  // Substack and Ghost show these in place of the rest of a paid or members-only post.
  const paywall = '.paywall, [data-testid="paywall"], .gh-post-upgrade-cta, .post-access-cta';
  const signupWidgets = paywall + ', .kg-signup-card, .wp-block-jetpack-subscriptions, #mc_embed_signup';
  // Only a gate that shows text counts. Substack's sits beside the body, within the post's <article>. On another page
  // without one, a gate anywhere counts but one that is or sits in the page's footer or navigation, or sits in a sidebar,
  // where a prompt is the site's own.
  // A theme may keep a gate in place but faded out or hidden from screen readers until it applies.
  const shownGate = el => {
    for (let e = el; e; e = e.parentElement) if (e.getAttribute('aria-hidden') === 'true' || getComputedStyle(e).opacity === '0') return false;
    return el.getClientRects().length > 0 && !!el.innerText.trim();
  };
  const paywalled = post => {
    const scope = post.closest('article') || (post.matches(substackBody) ? post : null);
    if (scope) return [...scope.querySelectorAll(paywall)].some(shownGate);
    return [...document.querySelectorAll(paywall)]
      .some(gate => (post.contains(gate) || !gate.closest(pageChrome) && !gate.parentElement?.closest('aside')) && shownGate(gate));
  };
  const status = isX && location.pathname.match(/^\/(?:([^/]+)|i\/web)\/status(?:es)?\/(\d+)/);
  const posts = new Map();
  let last = null;
  let author = status && status[1] && !['i', 'web'].includes(status[1]) ? status[1].toLowerCase() : '';
  const clean = s => (s || '').replace(/\u00a0/g, ' ').trim();
  // display:contents wrappers have no boxes of their own but still show their children.
  const visible = el => !!(el.getClientRects().length || getComputedStyle(el).display === 'contents')
    && !['hidden', 'collapse'].includes(getComputedStyle(el).visibility);
  // A loaded image's pixel size lets the reader hold its space while the saved copy downloads.
  const image = el => ({kind: 'image', url: el.currentSrc || el.src,
    text: el.alt || 'Image', ...(el.naturalWidth > 0 && el.naturalHeight > 0 ? {width: el.naturalWidth, height: el.naturalHeight} : {})});
  // X plays a GIF from one mp4 file, which is kept. A video streams from a blob: URL, so only its poster frame is kept,
  // linked to the original. A video without a poster stays a linked note.
  function media(video, link) {
    const clip = [video.currentSrc || video.src, ...[...video.querySelectorAll('source')].map(s => s.src)]
      .find(src => /^https:\/\/video\.twimg\.com\/tweet_video\/[^?#]+\.mp4(\?|$)/.test(src || ''));
    const poster = /^https:/.test(video.poster) ? video.poster : '';
    if (clip && poster) return {kind: 'image', url: poster, text: 'GIF', video: clip};
    if (poster) return {kind: 'image', url: poster, text: 'Video not saved offline — see original', link};
    return {kind: 'text', text: '[Video not saved offline — see original]', url: link};
  }
  const emoji = el => (el.currentSrc || el.src || '').includes('/emoji/') && !!el.alt;
  // Only web links without credentials stay links; javascript: and user:pass@ links fall back to plain text.
  const safeLink = (href, from = source) => {
    try {
      const link = new URL(href, from);
      return /^https?:$/.test(link.protocol) && !link.username && !link.password ? link.href : null;
    } catch (_) { return null; }
  };
  // Runs keep link destinations for the app to render. Like innerText they skip hidden text, and X shows post text pre-wrapped, so line breaks stay.
  // skip names parts a page keeps for itself, such as buttons, which a table's cells leave out, inside links too.
  // collapse shows source line breaks and indents as single spaces, as the browser does, for text that isn't pre-wrapped.
  function textRuns(el, from = source, skip = null, collapse = false) {
    const runs = [];
    const add = (text, url) => {
      let last = runs[runs.length - 1];
      if (collapse && last) {
        if (/[ \n]$/.test(last.text)) text = text.replace(/^ /, '');
        if (text.startsWith('\n')) last.text = last.text.replace(/ $/, '');
        if (!last.text) { runs.pop(); last = runs[runs.length - 1]; }
      }
      if (!text) return;
      if (last && last.url === url) last.text += text;
      else runs.push(url ? {text, url} : {text});
    };
    const walk = (node, linked) => {
      if (node.nodeType === Node.TEXT_NODE) { add((collapse ? node.textContent.replace(/[ \t\n\r\f]+/g, ' ') : node.textContent).replace(/\u00a0/g, ' '), linked); return; }
      if (node.nodeType !== Node.ELEMENT_NODE || !visible(node) || skip && node.matches(skip)) return;
      if (node.tagName === 'IMG') { if (emoji(node)) add(node.alt, linked); return; }
      if (node.tagName === 'BR') { add('\n', linked); return; }
      // innerText breaks the line around each block box, and `text` comes from innerText, so runs match it. Table cells also
      // count flex and grid boxes, as innerText does; other text keeps the narrower rule its X fixtures cover.
      const block = (collapse ? /^(block|list-item|flex|grid|flow-root|table)$/ : /^(block|list-item)$/).test(getComputedStyle(node).display);
      const newLine = () => { if (block && runs.length && !runs[runs.length - 1].text.endsWith('\n')) add('\n', linked); };
      newLine();
      const url = node.tagName === 'A' && node.hasAttribute('href') ? safeLink(node.getAttribute('href'), from) : null;
      if (url && !skip) add(node.innerText.replace(/\u00a0/g, ' '), url);
      else node.childNodes.forEach(child => walk(child, url || linked));
      newLine();
    };
    el.childNodes.forEach(child => walk(child));
    while (runs.length && !runs[0].text.trim()) runs.shift();
    while (runs.length && !runs[runs.length - 1].text.trim()) runs.pop();
    if (runs.length) {
      runs[0].text = runs[0].text.trimStart();
      runs[runs.length - 1].text = runs[runs.length - 1].text.trimEnd();
    }
    return runs;
  }

  // A post is named by its own timestamp link; links in its text, quoted posts, and ads don't count.
  function identify(card) {
    const own = selector => [...card.querySelectorAll(selector)].filter(el =>
      el.closest('article') === card && !el.closest('[data-testid="quoteTweet"]'));
    // X's video player is marked for placement tracking too, so a marker means an ad unless it holds only a video.
    if ([...card.querySelectorAll('[data-testid="placementTracking"]')].some(el => !el.querySelector('video, [data-testid="videoPlayer"]')
        || el.querySelector('[data-testid="User-Name"], [data-testid="tweetText"]'))
      || /\b(Ad|Promoted)\b/.test(card.querySelector('[data-testid="socialContext"]')?.innerText || '')) return null;
    // A quoted post can show its own unlinked time first, so the post's time is the first one inside a status link.
    const linked = own('time').find(el => /\/status\/\d+/.test(el.closest('a')?.getAttribute('href') || ''));
    const time = linked || own('time')[0];
    // Anonymous X pages use semantic articles and timestamp links, without test IDs.
    const timestamp = linked?.closest('a') || own('a[href*="ct=engagement_view_post"]')[0];
    const link = timestamp ? new URL(timestamp.getAttribute('href'), source).href : '';
    const match = link.match(/\/([^/]+)\/status\/(\d+)/);
    return match ? {card, own, time, timestamp, match} : null;
  }

  // Only the quote's timestamp link names it. Links in its text can point anywhere, so without one the note stays unlinked.
  function quotePlaceholder(quote) {
    const quoted = quote.querySelector('time')?.closest('a');
    const quotedMatch = quoted && new URL(quoted.getAttribute('href'), source).href.match(/\/([^/]+)\/status\/(\d+)/);
    const placeholder = {kind:'text', text:'[Quoted post — see original]'};
    if (quotedMatch) placeholder.url = 'https://x.com/' + quotedMatch[1] + '/status/' + quotedMatch[2];
    return placeholder;
  }

  // X drops a link from the end of a post's text and shows it as a card, often several anchors to one t.co link: an
  // image, its site and title, or a "From site" line. The longest text names the link, as its first two lines, so the
  // title wins; anchors without text fall back to their label. A card with neither is named by its image's description,
  // or else its link.
  function cards(own, text) {
    const found = new Map(), unnamed = new Map();
    own('a[href]').forEach(a => {
      const url = safeLink(a.getAttribute('href'));
      if (!url || new URL(url).hostname !== 't.co' || text?.contains(a) || !visible(a)) return;
      const label = clean(a.innerText).split(/\s*\n\s*/).filter(Boolean).slice(0, 2).join(' · ') || clean(a.getAttribute('aria-label'));
      if (!found.has(url)) { found.set(url, ''); unnamed.set(url, url); }
      if (label.length > found.get(url).length) found.set(url, label);
      const described = clean(a.querySelector('img[alt]')?.alt);
      if (described && unnamed.get(url) === url) unnamed.set(url, described);
    });
    return [...found].map(([url, label]) => { const name = label || unnamed.get(url); return {kind: 'text', text: name, runs: [{text: name, url}]}; });
  }

  // Your bookmarks page lists posts by many authors. Each is kept once, in page order, as X scrolls it away.
  const listing = isX && /^\/i\/(?:bookmarks(?:\/\d+)?|history)\/?$/.test(location.pathname);
  const bookmarks = new Map();
  function scanBookmarks() {
    // A quoted post can render as an article of its own inside the post that quotes it.
    [...document.querySelectorAll('article')].filter(card => !card.parentElement?.closest('article')).map(identify).filter(Boolean)
      .forEach(({own, match}) => {
        // An X Article's card shows its cover, then its title as the first text outside the author's name.
        const article = !!own('[data-testid="article-cover-image"]').length;
        const title = article ? clean(own('[dir="auto"]').find(el => !el.closest('[data-testid="User-Name"], [data-testid="tweetText"]')
          && clean(el.innerText))?.innerText) : '';
        const words = own('[data-testid="tweetText"], [dir="auto"].whitespace-pre-wrap')[0];
        const text = title || clean(words?.innerText) || cards(own, words)[0]?.text || '';
        const kept = bookmarks.get(match[2]);
        if (!kept || text.length > kept.text.length)
          bookmarks.set(match[2], {url: 'https://x.com/' + match[1] + '/status/' + match[2], author: match[1], text, article});
      });
  }

  function scan() {
    if (listing && pageKey(location.href) === key) { scanBookmarks(); return; }
    if (!isX || !status || pageKey(location.href) !== key) return;
    const found = [...document.querySelectorAll('article')].map(identify).filter(Boolean);
    // Right after navigating to another post, X still shows the previous one, so wait until this post is on the page.
    if (!posts.has(status[2]) && !found.some(post => post.match[2] === status[2])) return;
    found.forEach(({card, own, time, timestamp, match}) => {
      if (match[2] === status[2]) author = match[1].toLowerCase();
      if (!author || match[1].toLowerCase() !== author) return;
      const text = own('[data-testid="tweetText"], [dir="auto"].whitespace-pre-wrap')[0];
      const blocks = [];
      let body = null;
      // Empty text doesn't count, so a post X renders without readable content is refused instead of saved blank.
      if (text && visible(text) && !text.closest('[data-testid="quoteTweet"]')) {
        const runs = textRuns(text);
        // innerText drops emoji alt text, so a post with emoji images takes its text from the runs.
        const words = [...text.querySelectorAll('img')].some(emoji) ? clean(runs.map(run => run.text).join('')) : clean(text.innerText);
        if (words) {
          // Only posts with a real link carry runs, so every other post keeps the plain text block.
          body = {kind: 'text', text: words};
          if (runs.some(run => run.url)) body.runs = runs;
          blocks.push(body);
        }
      }
      // Photo containers inside quoted posts are deliberately excluded.
      own('[data-testid="tweetPhoto"] img, a[href*="/status/' + match[2] + '/photo/"] img').forEach(img => {
        if (visible(img)) blocks.push(image(img));
      });
      const original = 'https://x.com/' + match[1] + '/status/' + match[2];
      own('video').forEach(video => { if (visible(video)) blocks.push(media(video, original)); });
      blocks.push(...cards(own, text));
      const quote = card.querySelector('[data-testid="quoteTweet"], article');
      if (quote) blocks.push(quotePlaceholder(quote));
      if (!blocks.length) return;
      blocks.push({kind: 'link', text: time?.dateTime || clean(timestamp.innerText) || 'Original post', url: original});
      // X re-renders a post scrolled out of view collapsed behind "Show more", so the longer text already captured
      // takes the place of the newer render's.
      const kept = posts.get(match[2])?.body;
      if (kept && (!body || body.text.length < kept.text.length)) {
        if (body) blocks[0] = kept; else blocks.unshift(kept);
        body = kept;
      }
      posts.set(match[2], {id: match[2], blocks, body});
      last = card;
    });
  }

  function article() {
    const xArticle = isX ? document.querySelector('[data-testid="twitterArticleReadView"]') : null;
    // Anonymous status pages render the Article inline, marked by data-article-part instead of test IDs.
    const xBody = isX ? document.querySelector('[data-testid="twitterArticleRichTextView"], [data-article-part="body"]') : null;
    const root = isX ? xArticle || xBody : blogPost();
    const substack = root.matches(substackBody);
    // Substack's title sits above its post body, outside root, as does the title of a post without <article>: the page's
    // only h1.
    const h1s = document.querySelectorAll('h1');
    const heading = isX ? document.querySelector('[data-testid="twitter-article-title"], [data-article-part="title"]')
      : substack ? document.querySelector('h1.post-title') : root.tagName !== 'ARTICLE' && h1s.length === 1 ? h1s[0] : null;
    const title = clean(heading?.innerText || root.querySelector('h1')?.innerText || document.title);
    // A blog can switch posts in place (a hash route or pushState), so its links follow the page as it is now.
    const here = isX ? source : location.href;
    // Relative links resolve as the page resolves them, which a <base> element changes.
    const base = document.querySelector('base[href]') ? document.baseURI : here;
    const blocks = [];
    const excluded = 'nav,footer,aside,script,style,noscript,form,button,[role="navigation"],[hidden],[aria-hidden="true"]'
      + (isX ? '' : ',' + signupWidgets) + (substack ? ',.subscription-widget-wrap,.button-wrapper' : '');
    // A hidden or empty match is a theme's leftover.
    const shown = el => { const hidden = el.closest(excluded); return !(hidden && root.contains(hidden)) && visible(el) && el.innerText.trim(); };
    // A root that is itself the marked body, on a page without <article>, holds only the post, so none of it is cut.
    const bodies = outermost(isX || substack || root.tagName !== 'ARTICLE' ? [] : [...root.querySelectorAll(blogBody)].filter(shown));
    const body = bodies.length === 1 ? bodies[0] : null;
    let pending = [], pendingContext = {}, skippedTitle = false;
    let lastListBlock = null, lastListContext = null;
    function flush() {
      while (pending.length && !pending[0].text.trim()) pending.shift();
      while (pending.length && !pending[pending.length-1].text.trim()) pending.pop();
      if (pending.length) {
        pending[0].text = pending[0].text.trimStart();
        pending[pending.length-1].text = pending[pending.length-1].text.trimEnd();
        const text = pending.map(r => r.text).join('');
        if (text && pendingContext === lastListContext && blocks[blocks.length-1] === lastListBlock) {
          lastListBlock.text += '\n\n' + text;
          lastListBlock.runs.push({text: '\n\n'}, ...pending);
        } else if (text) {
          blocks.push({...pendingContext, text, runs: pending});
          if (pendingContext.kind === 'listItem') { lastListBlock = blocks[blocks.length-1]; lastListContext = pendingContext; }
        }
      }
      pending = [];
    }
    function append(text, marks, context) {
      if (!text) return;
      if (!pending.length) pendingContext = context;
      const last = pending[pending.length-1];
      if (last && ['bold','italic','code','url'].every(key => last[key] === marks[key])) last.text += text;
      else pending.push({...marks, text});
    }
    // A table of data keeps its rows and columns. One that lays out the page, around images, media, headings, lists,
    // code, or another table, is read as the blocks inside it. Only the parts the page shows count, but a cell the page
    // hides and still leaves room for stays as an empty cell, so the cells after it keep their columns.
    const showsPart = el => visible(el) && !el.closest(excluded);
    const dataTable = node => ![...node.querySelectorAll('table, img, video, audio, iframe, h1, h2, h3, h4, h5, h6, ul, ol, pre, blockquote')].some(showsPart)
      && [...node.rows].some(row => showsPart(row) && [...row.cells].filter(showsPart).length > 1);
    function table(node) {
      const cells = new Map([...node.rows].map(row => [row, showsPart(row) ? [...row.cells].filter(cell => cell.getClientRects().length) : []]));
      // Each group counts its kept rows once, as running totals, so a span is one subtraction even in a long table.
      const totals = new Map();
      const keptBefore = group => {
        if (!totals.has(group)) { const sums = [0]; for (const row of group.rows) sums.push(sums[sums.length - 1] + (cells.get(row).length ? 1 : 0)); totals.set(group, sums); }
        return totals.get(group);
      };
      const rows = [...node.rows].filter(row => cells.get(row).length).map(row => cells.get(row).map(cell => {
        const runs = showsPart(cell) ? textRuns(cell, base, excluded, true) : [];
        const kept = {text: clean(runs.map(run => run.text).join(''))};
        if (runs.some(run => run.url)) kept.runs = runs;
        if (cell.tagName === 'TH') kept.header = true;
        if (cell.colSpan > 1) kept.colspan = cell.colSpan;
        // A span counts the kept rows it covers in its own group, and 0 covers the rest of the group.
        if (cell.rowSpan !== 1) {
          const sums = keptBefore(row.parentElement), from = row.sectionRowIndex, end = sums.length - 1;
          const down = sums[cell.rowSpan === 0 ? end : Math.min(from + cell.rowSpan, end)] - sums[from];
          if (down > 1) kept.rowspan = down;
        }
        return kept;
      }));
      const captionRuns = node.caption && showsPart(node.caption) ? textRuns(node.caption, base, excluded, true) : [];
      const caption = clean(captionRuns.map(run => run.text).join(''));
      // The cells as text, a row to a line, so search reads the table too.
      const text = [caption, ...rows.map(row => row.map(cell => cell.text).join('\t'))].filter(Boolean).join('\n');
      return {kind: 'table', rows, ...(caption ? {caption} : {}), ...(captionRuns.some(run => run.url) ? {captionRuns} : {}), text};
    }
    const inNotes = node => !!(node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement)?.closest(endnotes);
    function walk(node, context = {kind:'text'}, marks = {}) {
      // The header and cover image before the body stay; everything after it but endnotes goes.
      if (body && !inNotes(node) && (body.compareDocumentPosition(node) & (Node.DOCUMENT_POSITION_FOLLOWING | Node.DOCUMENT_POSITION_CONTAINED_BY))
          === Node.DOCUMENT_POSITION_FOLLOWING) {
        if (node.nodeType === Node.ELEMENT_NODE && node.querySelector(endnotes)) node.childNodes.forEach(child => walk(child, context, marks));
        return;
      }
      if (node.nodeType === Node.TEXT_NODE) {
        append(marks.code ? node.textContent : node.textContent.replace(/\s+/g, ' '), marks, context);
        return;
      }
      if (node.nodeType !== Node.ELEMENT_NODE || node.matches(excluded) || !visible(node)) return;
      if (xArticle && (node.matches('[data-testid="twitter-article-title"]')
          || node.getAttribute('role') === 'group' && !xBody?.contains(node))) return;
      if (isX && node !== root && !node.contains(xBody) && node.matches('article, [data-testid="tweet"], [data-testid="quoteTweet"]')) { flush(); blocks.push(quotePlaceholder(node)); return; }
      const tag = node.tagName;
      if (/^H[1-6]$/.test(tag) && !skippedTitle && clean(node.innerText) === title) { skippedTitle = true; return; }
      if (tag === 'IMG') {
        if (emoji(node)) { append(node.alt, marks, context); return; }
        // naturalWidth stays 0 until a lazy image loads, so an unloaded one is judged by its layout width instead.
        flush(); if (node.naturalWidth >= 120 || node.naturalWidth === 0 && node.getBoundingClientRect().width >= 120) blocks.push(image(node)); return;
      }
      if (tag === 'VIDEO') { flush(); blocks.push(media(node, here)); return; }
      if (tag === 'IFRAME' || tag === 'AUDIO') {
        flush(); blocks.push({kind:'text', text:'[Embedded media not saved offline — see original]', url: here}); return;
      }
      if (tag === 'BR') { append('\n', marks, context); return; }
      if (tag === 'PRE') {
        flush(); blocks.push({kind:'code', text:node.innerText.replace(/^\n|\n$/g, '')}); return;
      }
      if (tag === 'TABLE' && dataTable(node)) { flush(); blocks.push(table(node)); return; }
      if (tag === 'UL' || tag === 'OL') {
        flush();
        let number = Number(node.getAttribute('start')) || 1;
        const depth = Number(context.depth || 0) + 1;
        [...node.children].forEach(li => {
          if (li.tagName !== 'LI') return;
          if (li.hasAttribute('value')) number = Number(li.getAttribute('value')) || number;
          walk(li, {kind:'listItem', depth, marker:tag === 'OL' ? (number++) + '.' : '•'});
          flush();
        });
        return;
      }
      let next = context;
      if (/^H[1-6]$/.test(tag)) next = {kind:'heading', level:Math.max(2,Number(tag[1]))};
      if (tag === 'BLOCKQUOTE') next = {kind:'quote'};
      const boundary = /^(P|DIV|SECTION|ARTICLE|MAIN|BLOCKQUOTE|LI|H[1-6]|TR|TD|TH)$/.test(tag)
        || /^(block|flex|grid|table-row)$/.test(getComputedStyle(node).display);
      if (boundary) flush();
      const style = {...marks};
      const computed = getComputedStyle(node);
      if (Number(computed.fontWeight) >= 600 || computed.fontWeight === 'bold') style.bold = true;
      if (computed.fontStyle === 'italic') style.italic = true;
      if (tag === 'STRONG' || tag === 'B') style.bold = true;
      if (tag === 'EM' || tag === 'I') style.italic = true;
      if (tag === 'CODE') style.code = true;
      if (tag === 'A' && node.hasAttribute('href')) try {
        const link = new URL(node.getAttribute('href'), base);
        if (/^https?:$/.test(link.protocol) && !link.username && !link.password) style.url = link.href;
      } catch (_) { }
      node.childNodes.forEach(child => walk(child, next, style));
      if (boundary) flush();
    }
    if (isX && !xArticle) {
      const cover = document.querySelector('[data-article-part="cover"] img');
      if (cover && !root.contains(cover)) blocks.push(image(cover));
    }
    walk(root); flush();
    // A blog post often ends with the author asking you to subscribe, as a paragraph whose link starts with the invitation,
    // as in "Subscribe to my newsletter". "Subscriber growth" and code such as PushManager.subscribe() don't count.
    while (!isX && blocks[blocks.length-1]?.kind === 'text'
        && blocks[blocks.length-1].runs?.some(r => r.url && !r.code && /^subscrib(e|ing)\b/i.test(r.text.trim()))) blocks.pop();
    return {title, blocks};
  }

  const articleView = '[data-testid="twitterArticleReadView"], [data-testid="twitterArticleRichTextView"], [data-article-part="body"]';
  // Text capture keeps, without titles, page clutter, or images, so loading and saving judge the same thing. Off X the
  // notes Xave adds for embeds don't count either, so a post of unloaded embeds waits for its text. A table counts only
  // its cells, not its caption or the tabs and line breaks between them, so a table of empty cells still loading waits too.
  const readable = result => result.blocks.filter(b => isX ? b.kind !== 'image' : b.kind === 'code' || b.kind === 'table' || b.runs)
    .map(b => b.kind === 'table' ? b.rows.flat().map(cell => cell.text).join('') : b.text || '').join('').length;
  // Polled by the app so the capture screen can say how much of the thread has loaded, and so it can
  // save without a tap once the linked post or the Article's text stops changing.
  function summary() {
    if (pageKey(location.href) !== key) return {article: false, status: false, posts: 0, linked: false, articleLength: 0, below: false};
    scan();
    const view = isX && document.querySelector(articleView);
    // A blog post counts once it holds the text capture() needs, so auto-save waits for text that loads after the page.
    const post = !isX && blogPost();
    const blogText = post ? readable(article()) : 0;
    // A post taller than the screen can hide the start of the next one, which X loads only once it scrolls into view.
    const below = !!last && last.isConnected && last.getBoundingClientRect().bottom > window.innerHeight;
    // A site's check can look like a post, so nothing saves or stops for a paywall until the page it loads arrives.
    const waiting = checking();
    return {article: (!!view || blogText >= 100) && !waiting, status: !!status, posts: posts.size, linked: !!status && posts.has(status[2]),
      articleLength: view ? view.innerText.length : blogText,
      // Once a page off X has loaded, a missing feed or a list of posts won't change, so capture can say so now. A
      // page with a feed but no post yet may still render one, so it waits.
      refused: !isX && !post && document.readyState === 'complete' && (!hasFeed() || severalPosts()) && !waiting,
      paywall: !!post && !waiting && paywalled(post), httpStatus: httpStatus(), below};
  }

  function capture() {
    if (pageKey(location.href) !== key) return JSON.stringify({error:'The page changed. Reload it, then tap Capture.'});
    if (httpStatus() >= 400) return JSON.stringify({error: 'This page returned error ' + httpStatus() + ' and has nothing to save.'});
    if (!isX && !blogPost()) return JSON.stringify({error:'Xave saves X, Substack, and blog posts from sites with an RSS feed.'});
    scan();
    if (status && !document.querySelector(articleView)) {
      if (!posts.has(status[2])) return JSON.stringify({error: 'The linked post isn\'t loaded. Open it, then try again.'});
      // Snowflake IDs sort chronologically without floating-point precision loss.
      const ordered = [...posts.values()].sort((a,b) => a.id.length-b.id.length || a.id.localeCompare(b.id));
      return JSON.stringify({title: '@' + author + ' · ' + ordered.length + (ordered.length === 1 ? ' post' : ' posts'),
        source, blocks: ordered.flatMap((p,i) => i ? [{kind:'divider'}, ...p.blocks] : p.blocks)});
    }
    if (isX && !document.querySelector(articleView)) return JSON.stringify({error:'Open a post or an X Article, then try again.'});
    const result = article();
    if (readable(result) < 100 && !isX && paywalled(blogPost()))
      return JSON.stringify({error:'Subscribers only. Sign in on the page, then tap Capture.'});
    if (readable(result) < 100)
      return JSON.stringify({error:'Not enough text to save. Wait for the page to load, then try again.'});
    // A blog keeps no state between polls, so its source is the page as it is now, including a route in its fragment.
    return JSON.stringify({...result, source: isX ? source : location.href});
  }
  scan();
  const timer = setInterval(scan, 800);
  window.addEventListener('pagehide', () => clearInterval(timer), {once:true});
  const listed = () => { scan(); return JSON.stringify([...bookmarks.values()]); };
  window.__xaveCollector = {capture, summary, bookmarks: listed, source, key, stop: () => clearInterval(timer)};
})();
