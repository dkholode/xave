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
  // A lone <article> can also be a card on an index. Look for a feed or an explicit article declaration.
  const feedLink = 'link[rel~="alternate"][href][type^="application/rss+xml"], link[rel~="alternate"][href][type^="application/atom+xml"]';
  const hasFeed = () => !!document.querySelector(feedLink);
  // The browser keeps this list between lookups, so a page of a thousand comments is searched once, not once a comment.
  const bases = document.getElementsByTagName('base');
  const pageBase = (here = location.href) => [...bases].some(base => base.hasAttribute('href')) ? document.baseURI : here;
  // A save off X names the first web feed its page declares, so the app can follow the site.
  const feedOf = () => {
    const feed = [...document.querySelectorAll(feedLink)].map(link => safeLink(link.getAttribute('href'), pageBase())).find(Boolean);
    return feed ? {feed} : {};
  };
  // The read time a publisher states for its post: from its byline, an X Article's byline, a Twitter card label, its Article
  // JSON-LD, or a word count it publishes, at the 200 words a minute the app estimates with. Without one the app estimates
  // from the saved text. A byline in a sidebar or another post's <article>, or JSON-LD for an article other than this
  // page's, may belong to another post, so it counts for none.
  const readTime = post => {
    const stated = text => Number(/^[\s•·—–|]*(?:(?:est(?:imated|\.)? )?read(?:ing)? time:? ?)?(\d{1,4}) ?min(?:ute)?s?(?: read)?$/i
      .exec(clean(text).replace(/\s+/g, ' '))?.[1]) || 0;
    const fromWords = count => count > 0 ? Math.max(1, Math.round(count / 200)) : 0;
    // WordPress lists other posts, each with its own read time, in .wp-block-post entries that need not be <article>s.
    const ownBylines = selector => [...document.querySelectorAll(selector)].filter(el => {
      const owner = el.closest('article, .wp-block-post');
      return !el.closest('aside') && (!post || !owner || owner.contains(post) || post.contains(el));
    });
    const byline = selector => ownBylines(selector).map(el => stated(el.innerText)).find(m => m > 0) || 0;
    if (isX) {
      // X can leave an Article's byline unmarked, so any line of the Article's header that names a read time can state it.
      // A timestamp, a quoted post, or what follows the Article's text is not its byline.
      const body = document.querySelector('[data-testid="twitterArticleRichTextView"], [data-article-part="body"]');
      const view = document.querySelector('[data-testid="twitterArticleReadView"]') || body?.closest('article');
      const header = el => !el.contains(body) && body.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_PRECEDING
        && el.closest('article') === body.closest('article') && !el.closest('aside, time') && !el.querySelector('aside, time, article');
      const minutes = view && body ? [...view.querySelectorAll('*')].filter(el => /\bread\b/i.test(el.textContent) && header(el))
        .map(el => /\bread\b/i.test(el.innerText) ? stated(el.innerText) : 0).find(m => m > 0) || 0 : 0;
      return minutes > 0 ? {readMinutes: minutes} : {};
    }
    const label = [...document.querySelectorAll('meta[name^="twitter:label"]')].find(m => /\bread(ing)? time\b/i.test(m.content));
    const data = label && document.querySelector(`meta[name="twitter:data${label.name.slice(13)}"]`)?.content;
    const items = [...document.querySelectorAll('script[type="application/ld+json"]')]
      .flatMap(s => { try { return [JSON.parse(s.textContent)]; } catch (_) { return []; } }).flat(Infinity)
      .flatMap(item => [item, ...[].concat(item?.['@graph'] || [])]);
    const articles = items.filter(item => [].concat(item?.['@type']).some(t => /^(Article|BlogPosting|NewsArticle)$/.test(t)));
    const canonical = document.querySelector('link[rel="canonical"][href]');
    const here = [location.href, canonical && safeLink(canonical.getAttribute('href'), pageBase())].filter(Boolean).map(route);
    // A JSON-LD property can hold a list, and a link as a node with an @id or url. An @id starting _: names no page.
    const links = value => [].concat(value ?? []).flatMap(v => typeof v === 'string' ? [v] : [].concat(v?.['@id'] ?? [], v?.url ?? []))
      .filter(name => typeof name === 'string' && !name.startsWith('_:'));
    const names = item => [...links(item.url), ...links(item['@id']), ...links(item.mainEntityOfPage)]
      .map(name => safeLink(name, location.href)).filter(Boolean).map(route);
    // An article that names another page is another post's, and one of two that name nothing may be either.
    const candidates = articles.filter(item => names(item).every(name => here.includes(name)));
    const own = candidates.length === 1 ? candidates[0] : null;
    const iso = /^PT(?=\d)(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/.exec(own?.timeRequired || '');
    // Substack keeps its post's data, word count included, in a JSON script that names the post by its slug.
    let substack = null;
    try {
      let preloads = JSON.parse(document.querySelector('script#preloads-json')?.textContent || 'null');
      if (typeof preloads === 'string') preloads = JSON.parse(preloads);
      if (preloads?.post && location.pathname.replace(/\/+$/, '') === '/p/' + preloads.post.slug) substack = preloads.post;
    } catch (_) { }
    const minutes = byline('[data-testid="storyReadTime"], .byline-reading-time, .gh-article-meta-length, .wp-block-post-time-to-read, .yoast-reading-time__wrapper')
      || stated(data)
      || (iso ? Number(iso[1] || 0) * 60 + Number(iso[2] || 0) + Math.ceil(Number(iso[3] || 0) / 60) : 0)
      || fromWords(Number(own?.wordCount)) || fromWords(Number(substack?.wordcount));
    return minutes > 0 ? {readMinutes: minutes} : {};
  };
  // A theme can give a post's header an <article> of its own, which holds no post.
  const postArticles = () => [...document.querySelectorAll('article')].filter(a => [...a.children].some(child => child.tagName !== 'HEADER'));
  const severalPosts = () => document.querySelectorAll(substackBody).length > 1
    || !document.querySelector(substackBody) && postArticles().length > 1;
  // What a site adds to a post: its comments, the related posts and share buttons WordPress plugins put in the post's own
  // body, and Nature's job ads.
  const comments = '.comments, #comments, .comment, .comment-list, .commentlist';
  const extras = comments + ', [class*="relatedposts" i], [class*="related-posts" i], [class*="related_posts" i], [class*="related-stories" i], [class*="related-articles" i], .yarpp, .yarpp-related, .crp_related, .wp_rp_wrap, .sharedaddy, .js-jobs-career-wrapper';
  const plugins = '.jp-relatedposts, .yarpp-related, .crp_related, .rp4wp-related-posts, .wp_rp_wrap, .sharedaddy, .js-jobs-career-wrapper';
  const heading = el => el.querySelector('h1, h2, h3, h4, h5, h6');
  // A card for another post: its heading links to another page of the site. Another query, as a live blog's updates have,
  // is still the same page.
  const elsewhere = link => {
    const page = url => url.origin === location.origin ? url.pathname.replace(/\/+$/, '') : null;
    const to = link && safeLink(link.getAttribute('href'), pageBase());
    return !!to && ![null, page(location)].includes(page(new URL(to)));
  };
  const card = article => {
    const title = heading(article);
    return !!title && [title.closest('a[href]'), ...title.querySelectorAll('a[href]')].some(elsewhere);
  };
  // The lists of the site's other stories a post holds, each a label such as "More from the site" with little but links to
  // other pages of the site. Links without such a label may be the post's own, such as a series.
  const storyLabel = /^(more\b|related\b|latest\b|the latest\b|recent (posts|articles|stories|news)|recommended\b|most (read|popular|viewed)|popular (posts|articles|stories|on|in|now)|trending\b|read (next|more|also)|up next|keep reading|you (may|might) (also )?(like|enjoy)|see also)/i;
  function otherStories(root) {
    // The page's own indentation is not text.
    const size = el => el.textContent.replace(/\s+/g, '').length;
    // A plain sentence that introduces the post's own links, such as "More details here", is no label.
    const labels = [...root.querySelectorAll('h1, h2, h3, h4, h5, h6, strong, b, div, span')]
      .filter(el => (!el.matches('div, span') || !el.childElementCount && !el.closest('p')) && size(el) <= 60 && storyLabel.test(clean(el.textContent)) && !el.closest('a'));
    const lists = [];
    labels.forEach(label => {
      const stories = els => els.flatMap(el => el.matches('a[href]') ? [el] : [...el.querySelectorAll('a[href]')]).filter(elsewhere);
      // Bylines and dates may sit between the links, but no text of the post's own.
      const only = (els, extra) => stories(els).reduce((sum, a) => sum + size(a), 0) >= .6 * (els.reduce((sum, el) => sum + size(el), 0) - extra);
      const others = el => [...el.querySelectorAll('h1, h2, h3, h4, h5, h6')].some(h => h !== label && !h.contains(label) && !h.closest('a') && !h.querySelector('a'));
      let box = label, list = [label];
      for (let up = label.parentElement; up && up !== root && !others(up) && (size(up) === size(label) || only([up], size(label))); up = up.parentElement) box = up;
      if (stories([box]).length > 1) list = [box];
      else for (let next = box.nextElementSibling; next && stories([next]).length && only([next], 0); next = next.nextElementSibling) list.push(next);
      // A post that is mostly links is a list itself.
      if (stories(list).length > 1 && list.reduce((sum, el) => sum + size(el), 0) * 3 < size(root)) lists.push(...(list[0] === label ? [box, ...list.slice(1)] : list));
    });
    return lists;
  }
  // The site's own lines: Medium's tags and reading time, and an ad's label. Other sites' tags, reading times and comment
  // counts stay, as an author can write the same ones.
  const mediumTag = '[href*="source=post_page---header_tags"], [href*="source=post_page---footer_tags"]';
  const labels = [
    ['[data-testid="storyReadTime"]', /^\d+[ -]min(ute)?s? read$/i],
    ['[data-testid="ad-label"], [class*="adunit" i] *', /^advertisement$/i],
  ];
  const inline = el => /^(inline|contents)/.test(getComputedStyle(el).display);
  const pictured = el => !!el.querySelector('img, picture, video, audio, iframe') || [...el.querySelectorAll('svg')].some(svg => svg.getBoundingClientRect().width >= 120);
  function siteLines(root) {
    const words = /[\p{L}\p{N}]/u, base = pageBase();
    // Medium's blogs sit on its subdomains. A link from another site to one of its tags is the author's.
    const ownTag = a => {
      const to = safeLink(a.getAttribute('href'), base);
      return !!to && ('.' + location.hostname).endsWith('.' + new URL(to).hostname);
    };
    // Medium marks its authors' paragraphs and list items as selectable.
    const structures = '[data-selectable-paragraph], h1, h2, h3, h4, h5, h6, [role="heading"], ol, dl, figure, blockquote, q, table, pre, code, kbd, samp';
    const marks = new Set([...root.querySelectorAll(mediumTag)].filter(ownTag)
      .concat(...labels.map(([selector, text]) => [...root.querySelectorAll(selector)].filter(el => text.test(clean(el.textContent)))))
      .filter(el => !el.closest(structures) && !el.querySelector(structures) && !pictured(el)));
    const marked = el => { while (el && el !== root && !marks.has(el)) el = el.parentElement; return marks.has(el); };
    // Only the marks between a site's links can sit beside them: a row of stars is a rating.
    const alone = new Map();
    const only = el => {
      if (!alone.has(el)) alone.set(el, holdsOnly(el));
      return alone.get(el);
    };
    const holdsOnly = el => {
      const texts = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
      while (texts.nextNode()) if (/[^\s\u200b,.:;\u00b7\u2022|\/#&\u2013\u2014-]/.test(texts.currentNode.data) && !marked(texts.currentNode.parentElement)) return false;
      return true;
    };
    // An inline element shares its line, as does one in a row with other words. A row can hold a byline beside a reading
    // time or an ad's label, which are the site's wherever they sit, unless the row has words of its own.
    const shares = el => {
      if (inline(el)) return true;
      let row = el.parentElement;
      while (getComputedStyle(row).display === 'contents') row = row.parentElement;
      const {display, flexDirection} = getComputedStyle(row);
      if (!/grid/.test(display) && !(/flex/.test(display) && !/column/.test(flexDirection))) return false;
      return el.querySelector(mediumTag) || el.matches(mediumTag) ? !only(row)
        : [...row.childNodes].some(node => node.nodeType === Node.TEXT_NODE && words.test(node.data));
    };
    // The whole line goes, with the commas between its links, unless it holds more than them.
    const lines = new Map();
    return [...marks].flatMap(el => {
      let line = el.closest('ul, ol') || el.closest('p, td') || el;
      if (!root.contains(line)) line = el;
      while (line !== root && shares(line)) line = line.parentElement;
      if (!lines.has(line)) lines.set(line, !only(line) ? null : line === root || pictured(line) || line.querySelector(structures) ? [] : [line]);
      const whole = lines.get(line);
      return !whole ? [] : whole.length ? whole : [el];
    });
  }
  // Medium's signup box, by its whole text. Other wording can be a tutorial's, and other text in the box the author's.
  const mediumLead = /^get .{1,100}['\u2019]s? stories in your inbox$/i;
  const mediumRest = /^\s*join medium for free to get updates from this writer\.\s*(subscribe\s*)*(remember me for faster sign in)?$/i;
  function signupBoxes(root) {
    const seen = new Set();
    return [...root.querySelectorAll('input[placeholder*="email" i]')].filter(field => !field.closest('figure, blockquote')).flatMap(field => {
      let box = field.parentNode;
      while (box !== root && !seen.has(box) && !/inbox/.test(box.textContent)) { seen.add(box); box = box.parentNode; }
      if (box === root || seen.has(box)) return [];
      seen.add(box);
      const lead = clean(box.querySelector('h1, h2, h3, h4')?.textContent), text = clean(box.textContent);
      return mediumLead.test(lead) && mediumRest.test(text.replace(lead, '')) && !pictured(box) ? [box] : [];
    });
  }
  // One page of a post split over several links to its other pages. The first page may have no number, so on a numbered
  // page a link back to the bare address counts when it is named 1 or as the page before.
  const split = post => {
    const bare = path => path.replace(/\/+$/, ''), paged = url => new URLSearchParams(url.search).getAll('page').find(n => /^\d+$/.test(n));
    const here = bare(location.pathname.replace(/(\/page)?\/\d{1,2}\/?$/, ''));
    const numbered = here !== bare(location.pathname) || !!paged(location);
    return [...post.querySelectorAll('a[href]'), ...document.querySelectorAll(`link[rel~="${numbered ? 'prev' : 'next'}"][href]`)].some(a => {
      const back = numbered && (a.matches('[rel~="prev"]') || /^\W*((page )?1|prev(ious)?( page)?)\W*$/i.test(clean(a.textContent)));
      // Resolving every link of a long post is slow.
      if (!back && !/(^|\/)\d{1,2}\/?([?#]|$)|[?&]page=\d/.test(a.getAttribute('href'))) return false;
      const url = new URL(safeLink(a.getAttribute('href'), pageBase()) || location.href);
      if (url.origin !== location.origin || !url.pathname.startsWith(here)
          || bare(url.pathname) === bare(location.pathname) && paged(url) === paged(location)) return false;
      const rest = url.pathname.slice(here.length);
      // Posts can have numbers for addresses, and lead to the next in the page's head.
      return !a.matches('link[rel~="prev"]') && /^(\/page)?\/\d{1,2}\/?$/.test(rest) || !bare(rest) && (paged(url) || back);
    });
  };
  // The post among a page's several <article>s, when the others are comments, sit beside the page's content, or are cards.
  // Anything else, such as a live blog's updates or a roundup's items, may be part of the post, so the page then holds none.
  function mainArticle() {
    // A site's front page can hold an introduction beside its posts.
    const canonical = document.querySelector('link[rel="canonical"][href]');
    if ([location.href, canonical && safeLink(canonical.getAttribute('href'), pageBase())].some(url => url && route(url) === location.origin)) return null;
    const aside = extras + ', aside, ' + pageChrome;
    const all = postArticles().filter(a => !a.closest(aside));
    const outer = outermost(all), candidates = outer.filter(a => !card(a)), post = candidates[0];
    if (candidates.length !== 1 || split(post)) return null;
    // What a post keeps folded away counts too, but not its scripts.
    const chars = el => clean(el.textContent).length;
    const length = els => outermost(els).reduce((sum, el) => sum + chars(el) - [...el.querySelectorAll('script, style, noscript')].reduce((n, code) => n + chars(code), 0), 0);
    const within = (el, others) => others.filter(other => other !== el && el.contains(other));
    const nested = within(post, all);
    const own = length([post]) - length([...nested, ...post.querySelectorAll(extras)]);
    // A post that mostly holds other articles is a list of them.
    if (own < 3 * length(nested) || own < 10 * length(nested.filter(a => !card(a)))) return null;
    // One with more text around it than in it is only part of the page's post, or a card beside it.
    const around = outermost([...document.querySelectorAll('p, pre, blockquote, ' + blogBody + ', .prose')]
      .filter(el => !all.some(a => a.contains(el)) && !el.closest(aside) && visible(el)))
      .reduce((sum, el) => sum + length([el]) - length(within(el, [...all, ...el.querySelectorAll(extras)])), 0);
    if (own <= around) return null;
    const plain = text => clean(text).toLowerCase().replace(/\s+/g, ' ').replace(/[\u2018\u2019]/g, "'").replace(/[\u201c\u201d]/g, '"');
    const name = plain(heading(post)?.textContent);
    const titled = !!name && [document.title, document.querySelector('meta[property="og:title"]')?.content].some(title => plain(title).includes(name));
    // The title can sit outside the post. A lone card can look the same, but isn't this long.
    return titled || outer.length === 1 && own >= 1500 ? post : null;
  }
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
  const bloggerPost = () => /^blogger$/i.test(document.querySelector('meta[name="generator"]')?.content.trim())
    && /^\/(\d{4}\/\d{2}|p)\/[^/]+\.html$/.test(location.pathname);
  const openedPost = () => bloggerPost() && [...document.querySelectorAll('.viewitem-content')].find(visible);
  // A post page without an <article>, such as claude.dev's, still declares itself an article in its Open Graph type,
  // while its index pages declare a website. Its post is then the one element marked as the post body, where .prose
  // also counts: it is how Tailwind's typography plugin styles post text.
  const declaresArticle = () => bloggerPost() || document.querySelector('meta[property="og:type"]')?.content.trim().toLowerCase() === 'article';
  function blogPost() {
    if (isX || !hasFeed() && !declaresArticle()) return null;
    const articles = postArticles();
    const bodies = document.querySelectorAll(substackBody);
    if (bodies.length) return bodies.length === 1 ? bodies[0] : null;
    if (articles.length || !declaresArticle()) return articles.length === 1 ? articles[0] : mainArticle();
    const marked = outermost([...(openedPost() || document).querySelectorAll(blogBody + ', .prose')].filter(el => visible(el) && el.innerText.trim() && !el.closest(pageChrome)));
    return marked.length === 1 ? marked[0] : null;
  }
  // Blogs mark their post body with these classes. What follows the body in the post, such as a subscribe line, related
  // posts, or comments, is the site's, not the post's, except for endnotes.
  const blogBody = '[itemprop="articleBody"], .e-content, .entry-content, .post-content, .post-body, .article-content, .gh-content';
  // A page's footer and navigation belong to the site, so a post body or paywall there isn't the post's.
  const pageChrome = 'nav, footer, [role="navigation"], [role="contentinfo"]';
  // Nested matches, such as .entry-content inside .post-content, are one body.
  const outermost = els => {
    const all = new Set(els), inside = el => !!el && (all.has(el) || inside(el.parentElement));
    return els.filter(b => !inside(b.parentElement));
  };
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
  // News sites without a feed name their gates in their own words, and Google asks a paid article to declare itself not
  // free, which it does even for a subscriber, who then decides whether to save. A news post beside others may have both a
  // feed and such a gate or declaration.
  const meteredGate = '[class*="paywall" i], [id*="paywall" i], [class*="regwall" i], [id*="registration-wall" i], [class*="access-wall" i]';
  const declaredPaid = () => [...document.querySelectorAll('script[type="application/ld+json"]')].some(s => /"isAccessibleForFree"\s*:\s*"?false/i.test(s.textContent));
  const paid = post => {
    const marked = post === blogPost();
    // Widening a post doesn't change whether it is paid.
    if (paywalled(marked ? post : firstPick)) return true;
    const beside = severalPosts();
    if (marked && !beside) return false;
    // A site can also name the box around a whole article for its paywall, or a listed story's label.
    const other = gate => beside && (gate.closest('a, li') || gate.innerText.length * 2 >= post.innerText.length);
    return declaredPaid()
      || [...document.querySelectorAll(meteredGate)].some(gate => !gate.closest(pageChrome) && !gate.parentElement?.closest('aside') && shownGate(gate) && !other(gate));
  };
  // Comments and related posts beside a post found by its text. A highlighted comment in code is neither, nor is a section
  // on comments that links to itself.
  const widgets = extras + ', .related-content, [class*="__related-content"]';
  const widget = el => el.matches(widgets) && !el.closest('pre, code') && !(el.id && el.querySelector(`a[href="#${CSS.escape(el.id)}"]`));
  const inWidget = el => { const near = el.closest(widgets); return !!near && widget(near); };
  // The best element readablePost() found, and the one it widened to the whole article: the same, unless the best held only
  // comments.
  let firstPick = null, core = null;
  // A page with neither a feed nor an article declaration can still hold one article: the element whose paragraphs, list
  // items, and code hold the most text, as Readability scores it, with its <article> if it has one. Too little text, or
  // headings that link to other pages, as an index's do, mean it holds none.
  function readablePost() {
    if (isX || severalPosts()) return null;
    const parts = [...document.querySelectorAll('p, pre, li, blockquote, td')].filter(el => !(el.matches('td') && el.querySelector('table, p, li, pre'))
        && !el.closest(pageChrome + ', aside, form, header') && visible(el))
      .map(el => ({el, length: clean(el.innerText).length, linked: [...el.querySelectorAll('a')].reduce((sum, a) => sum + clean(a.innerText).length, 0)}))
      .filter(({length, linked}) => length >= 25 && linked <= length / 2);
    const pick = from => {
      const scores = new Map();
      from.forEach(({el, length}) => {
        const score = 1 + Math.min(length / 100, 3);
        [el.parentElement, el.parentElement?.parentElement].forEach((up, i) => {
          if (up && up !== document.body && up !== document.documentElement) scores.set(up, (scores.get(up) || 0) + score / (i + 1));
        });
      });
      let best = null;
      scores.forEach((score, el) => { if (!best || score > scores.get(best)) best = el; });
      return best && (best.closest('article') || best);
    };
    const size = (el, from) => from.reduce((sum, part) => el.contains(part.el) ? sum + part.length : sum, 0);
    const base = pageBase(), here = location.href.split('#')[0];
    const holds = (el, from) => !!el && from.filter(part => el.contains(part.el)).length >= 3 && size(el, from) >= 500
      && [...el.querySelectorAll('h1 a[href], h2 a[href], h3 a[href], h4 a[href]')]
        .filter(a => (from === parts || !inWidget(a)) && (safeLink(a.getAttribute('href'), base) || here).split('#')[0] !== here).length < 3;
    const root = pick(parts);
    if (!holds(root, parts)) return null;
    firstPick = core = root;
    let saved = article(core);
    if (readable(saved) < 100) return core;
    // Comments can hold more text than the post above them.
    const box = root.closest(comments);
    // An article can have a section of its own named "comments". Readers' comments have nearly all their text in parts
    // named for them too, or come with an empty box to reply in.
    const prose = parts.filter(({el}) => box?.contains(el) && !el.matches('pre') && !el.querySelector('p, pre, li, blockquote, td'));
    const inComment = ({el}) => { const near = el.closest('[class*="comment" i]'); return near !== box && box.contains(near); };
    const discussion = () => !box.matches('.comments, #comments') || size(box, prose.filter(inComment)) > 0.9 * size(box, prose)
      || [...box.querySelectorAll('textarea:is([id*="comment" i], [name*="comment" i])')].some(field => !field.value.trim());
    if (box && widget(box) && discussion()) {
      const others = parts.filter(({el}) => !inWidget(el)), post = pick(others);
      if (!holds(post, others) || !(post.compareDocumentPosition(box) & Node.DOCUMENT_POSITION_FOLLOWING)) return null;
      core = post;
      saved = article(core);
      if (readable(saved) < 100) return null;
    }
    let entry = core;
    while (entry && !heading(entry)) entry = entry.parentElement;
    const listed = el => el !== entry && el.tagName === entry.tagName && card(el) && heading(el).tagName === heading(entry).tagName;
    if (entry && card(entry) && [...entry.parentElement.children].some(listed)) return null;
    const own = parts.filter(({el}) => core.contains(el) || !inWidget(el));
    // article() skips some elements, such as buttons and hidden ones, which can sit between the core and one around it.
    const keeps = el => {
      const whole = article(el), text = whole.blocks.filter(b => b.kind !== 'image').map(b => b.text).join('\n');
      let from = 0;
      return readable(whole) >= 100 && saved.blocks.every(b => {
        if (b.kind === 'image') return true;
        const at = text.indexOf(b.text, from);
        if (at >= 0) from = at + b.text.length;
        return at >= 0;
      });
    };
    // An article can be split over elements side by side, each a section of it, so the best one holds only part of the
    // text. The element around them is the article when it holds at least a fifth more.
    let post = core;
    if (core.tagName !== 'ARTICLE') for (let up = core.parentElement; up && up !== document.body; up = up.parentElement)
      if (size(up, own) >= 1.2 * size(post, own) && holds(up, own) && keeps(up)) post = up;
    return post;
  }

  // Some sites hold a post with its comments, or a video's transcript, instead of one article. sitePage() returns what such a
  // page saves, null while it has nothing yet, {error} when only you can load it, and undefined on any other page.
  const host = location.hostname.replace(/^(www|old|m)\./, '');
  function sitePage() {
    if (isX) return undefined;
    const path = location.pathname;
    if (host === 'github.com') return gitHub(path);
    if (host === 'reddit.com' && /^\/r\/[^/]+\/comments\//.test(path)) return reddit();
    if (host === 'news.ycombinator.com' && path === '/item') return hackerNews();
    if (host === 'youtube.com' && path === '/watch') return youTube();
    if (host === 'developer.mozilla.org' && path.includes('/docs/')) {
      const sections = [...document.querySelectorAll('main#content section.content-section:not(.article-footer)')]
        .filter(section => !section.parentElement.closest('section.content-section'));
      if (sections.length) return {title: clean(document.querySelector('main#content h1')?.innerText || document.title),
        blocks: sections.flatMap(section => article(section, {part: true}).blocks)};
    }
    return undefined;
  }
  // Each entry is a post or reply, under a line naming its author and, for a reply, whom it answers. A divider separates them.
  function thread(title, entries, lead = []) {
    const blocks = [...lead], authors = [];
    entries.forEach(({author, date, depth = 0, body}) => {
      const content = body ? article(body, {part: true}).blocks : [];
      if (!content.length) return;
      const parent = depth > 0 ? authors[depth - 1] : '';
      depth = Number.isSafeInteger(depth) && depth >= 0 ? Math.min(depth, authors.length) : 0;
      authors.length = depth;
      authors[depth] = author;
      const name = (author || 'Unknown') + (parent ? ', replying to ' + parent : '');
      if (blocks.length > lead.length) blocks.push({kind: 'divider'});
      blocks.push({kind: 'text', text: name + (date ? ' · ' + date : ''), runs: [{text: name, bold: true}, ...(date ? [{text: ' · ' + date}] : [])]});
      blocks.push(...content);
    });
    return {title, blocks};
  }
  // A README renders as one article on its repository's page. Issues, pull requests, and discussions render each comment as
  // a markdown body, under a header holding its author, which a mention inside the body never is. A discussion's comment
  // header links its author only as a user, and a reply nests in its comment. A commit that references an issue shows its
  // message as a markdown body inside the commit's link, and is not a comment.
  function gitHub(path) {
    const repo = path.match(/^\/([^/]+)\/([^/]+)(\/(issues|pull|discussions)\/\d+)?/);
    if (!repo) return undefined;
    if (!repo[3]) {
      const readme = [...document.querySelectorAll('#readme article.markdown-body, article.markdown-body')].filter(visible);
      return readme.length === 1 ? {title: repo[1] + '/' + repo[2], blocks: article(readme[0], {part: true}).blocks} : undefined;
    }
    const header = (box, selector) => [...box.querySelectorAll(selector)].find(el => !el.closest('.markdown-body'));
    const authorLink = 'a.author, [data-testid="issue-body-header-author"], [data-testid="avatar-link"], a[data-hovercard-type="user"]';
    const entries = outermost([...document.querySelectorAll('.markdown-body')].filter(body => visible(body) && !body.closest('a'))).map(body => {
      let box = body.parentElement;
      while (box && !header(box, authorLink)) box = box.parentElement;
      const link = box && header(box, authorLink);
      return {body, author: (clean(link?.innerText) || clean(link?.querySelector('img[alt]')?.alt)).replace(/^@/, ''),
        depth: body.closest('.js-nested-comment-container') ? 1 : 0,
        date: (box && header(box, 'relative-time[datetime], time[datetime]')?.getAttribute('datetime') || '').slice(0, 10)};
    });
    // A pull request's title has only a generated class name.
    const title = '[data-testid="issue-title"], .js-issue-title, bdi.markdown-title, h1 [class*="markdownTitle"]';
    return thread(clean(document.querySelector(title)?.innerText) || clean(document.title), entries);
  }
  // New Reddit names a post's and each comment's author in attributes; old Reddit nests each reply inside its parent.
  // Reddit's mobile site folds a comment, with its replies, into a details element. The query its browser check adds
  // to a thread's address is no part of the thread, so its source is the thread's path.
  function reddit() {
    const post = document.querySelector('shreddit-post');
    const old = document.querySelector('#siteTable .thing.link');
    const href = post?.getAttribute('content-href') || old?.querySelector('a.title')?.getAttribute('href');
    const target = href && safeLink(href, location.href);
    const lead = target && !/^(?:www\.|old\.|m\.)?reddit\.com$/.test(new URL(target).hostname)
      ? [{kind: 'link', text: target, url: target}] : [];
    const source = location.origin + location.pathname;
    if (post) return {source, ...thread(clean(post.getAttribute('post-title')) || clean(document.title), [
      {author: clean(post.getAttribute('author')), body: post.querySelector('[slot="text-body"]')},
      ...[...document.querySelectorAll('shreddit-comment')].map(comment => ({author: clean(comment.getAttribute('author')),
        depth: Number(comment.getAttribute('depth')) || 0,
        body: [...comment.querySelectorAll('[slot="comment"]')].find(slot => slot.closest('shreddit-comment') === comment)}))], lead)};
    if (!old) return null;
    return {source, ...thread(clean(old.querySelector('a.title')?.innerText) || clean(document.title), [
      {author: clean(old.querySelector('.tagline .author')?.innerText), body: old.querySelector('.usertext-body .md')},
      ...[...document.querySelectorAll('.commentarea .thing.comment')].map(comment => {
        let depth = 0;
        for (let up = comment.parentElement; up; up = up.parentElement) if (up.matches('.thing.comment')) depth++;
        return {author: clean(comment.querySelector(':scope > .entry .author')?.innerText), depth, body: comment.querySelector(':scope > .entry .usertext-body .md')};
      })], lead)};
  }
  // A story links to its article elsewhere; an Ask HN post links to itself and holds text instead. Indents nest replies.
  // Signed out, an author is only a link to their profile, without the class it has for a signed-in reader.
  function hackerNews() {
    const story = document.querySelector('.fatitem');
    if (!story) return null;
    const link = story.querySelector('.titleline > a');
    const url = link && safeLink(link.getAttribute('href'), location.href);
    const user = '.hnuser, a[href^="user?id="]';
    return thread(clean(link?.innerText) || clean(document.title), [
      {author: clean(story.querySelector(user)?.innerText), body: story.querySelector('.toptext')},
      ...[...document.querySelectorAll('tr.athing.comtr')].map(row => ({author: clean(row.querySelector(user)?.innerText),
        depth: Number(row.querySelector('td.ind')?.getAttribute('indent')) || 0, body: row.querySelector('.commtext')}))],
      url && new URL(url).hostname !== location.hostname ? [{kind: 'link', text: url, url}] : []);
  }
  // A video saves only the transcript its page shows, which you open below the description. Its lines group into a
  // paragraph a minute, or less at a chapter, each opening with a link to that moment. YouTube renders it in either of two
  // panels.
  function youTube() {
    const id = new URL(location.href).searchParams.get('v');
    if (!id) return undefined;
    const video = 'https://www.youtube.com/watch?v=' + encodeURIComponent(id);
    const header = 'ytd-transcript-section-header-renderer, timeline-chapter-view-model';
    const segment = 'ytd-transcript-segment-renderer, transcript-segment-view-model';
    const parts = [...document.querySelectorAll(header + ', ' + segment)].filter(visible);
    if (!parts.some(part => part.matches(segment))) return {error: "Open the video's transcript below its description, then try again."};
    const blocks = [{kind: 'text', text: '[Video not saved offline — see original]', url: video}];
    const channel = clean(document.querySelector('ytd-watch-metadata ytd-channel-name a')?.innerText);
    if (channel) blocks.push({kind: 'text', text: channel});
    let paragraph = null, start = 0;
    parts.forEach(part => {
      if (part.matches(header)) { blocks.push({kind: 'heading', level: 2, text: clean(part.innerText)}); paragraph = null; return; }
      const stamp = clean(part.querySelector('.segment-timestamp, .ytwTranscriptSegmentViewModelTimestamp')?.innerText);
      const words = clean(part.querySelector('.segment-text, [role="text"]')?.innerText);
      if (!words) return;
      const seconds = stamp.split(':').reduce((total, n) => total * 60 + (Number(n) || 0), 0);
      if (!paragraph || seconds - start >= 60) {
        start = seconds;
        paragraph = {kind: 'text', text: stamp, runs: [{text: stamp, url: video + '&t=' + seconds + 's'}, {text: ''}]};
        blocks.push(paragraph);
      }
      paragraph.text += ' ' + words;
      paragraph.runs[1].text += ' ' + words;
    });
    return {title: clean(document.querySelector('ytd-watch-metadata h1')?.innerText) || clean(document.title).replace(/ - YouTube$/, ''), blocks};
  }
  const status = isX && location.pathname.match(/^\/(?:([^/]+)|i\/web)\/status(?:es)?\/(\d+)/);
  const posts = new Map();
  const clicked = new Map();
  const run = new Set();
  let shown = [];
  const opened = new Map();
  let opening = false;
  let threadEnd = null;
  let last = null;
  const drawnAt = new WeakMap();
  const loadingSigns = () => [...document.querySelectorAll('[role="progressbar"]')].filter(bar => visible(bar) && !bar.closest('article'));
  let filling = false;
  let lastShown = null;
  const steps = [];
  let canStep = false;
  let polled = 0;
  let author = status && status[1] && !['i', 'web'].includes(status[1]) ? status[1].toLowerCase() : '';
  const clean = s => (s || '').replace(/\u00a0/g, ' ').trim();
  // display:contents wrappers have no boxes of their own but still show their children.
  const visible = el => !!(el.getClientRects().length || getComputedStyle(el).display === 'contents')
    && !['hidden', 'collapse'].includes(getComputedStyle(el).visibility);
  // A note that only a screen reader gets, clipped to nothing: that a link opens a new tab, how to enlarge a Medium image, or
  // a recipe's checkbox. Other clipped text can be all that says what a graphic shows, such as "4 out of 5 stars".
  const readerNote = /^([\s\p{P}\p{S}]*(this |external )?(link )?((will )?opens? )?(in )?(an? )?new (browser )?(tab|window)[\s\p{P}\p{S}]*|press enter or click to view image in full size|\u25a2)$/iu;
  // A link that shows only an icon can have "New tab" as its name, so a note about a new tab needs other words beside it, and a
  // shortcut's keys don't name it.
  const named = note => {
    const link = note.closest('a[href]'), texts = link && document.createTreeWalker(link, NodeFilter.SHOW_TEXT);
    while (texts?.nextNode()) if (/[\p{L}\p{N}]/u.test(texts.currentNode.data) && !note.contains(texts.currentNode)
      && !texts.currentNode.parentElement.closest('[aria-hidden="true"], [hidden], svg, kbd') && !shut(texts.currentNode.parentElement) && visible(texts.currentNode.parentElement)) return true;
    return false;
  };
  const shut = el => {
    const style = getComputedStyle(el), box = el.getBoundingClientRect(), sides = (style.clip.match(/-?[\d.]+px/g) || []).map(parseFloat);
    return /^(absolute|fixed)$/.test(style.position) && (sides.length === 4 && sides[2] - sides[0] <= 1 && sides[1] - sides[3] <= 1
      || /^inset\((50|100)%\)/.test(style.clipPath) || box.width <= 1 && box.height <= 1 && style.overflow !== 'visible');
  };
  const clipped = el => {
    if (el.childElementCount) return false;
    const note = clean(el.textContent);
    return readerNote.test(note) && shut(el) && (!/new /i.test(note) || named(el));
  };
  // X shows a post's pictures small and names the size in their address, which also serves a larger one.
  const large = src => /^https:\/\/pbs\.twimg\.com\/media\//.test(src) ? src.replace(/([?&]name=)[^&#]*/, '$1large') : src;
  const loadingEagerly = img => !img.complete && !img.naturalWidth && img.loading !== 'lazy';
  // A loaded image's pixel size lets the reader hold its space while the saved copy downloads. One still on its way has the
  // size its page declares.
  const image = el => {
    const [width, height] = loadingEagerly(el) ? ['width', 'height'].map(side => Number(el.getAttribute(side))).map(size => size > 1 ? size : 0) : [el.naturalWidth, el.naturalHeight];
    return {kind: 'image', url: large(el.currentSrc || el.src), text: el.alt || 'Image', ...(width > 0 && height > 0 ? {width, height} : {})};
  };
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
  // An SVG figure saves as a PNG drawn from a copy of it. The copy carries each part's colors and type as the page
  // computed them, since an SVG drawn on its own loses the page's stylesheet, and the CSS variables a chart colors itself
  // with. Drawing takes a moment, so capture() asks the app to wait while it runs; drawn holds each result, or null for
  // a figure that couldn't be drawn, for the capture that started it.
  let drawn = new WeakMap();
  const svgSpace = 'http://www.w3.org/2000/svg';
  const drawStyles = ['fill', 'fill-opacity', 'fill-rule', 'stroke', 'stroke-width', 'stroke-opacity', 'stroke-dasharray',
    'stroke-dashoffset', 'stroke-linecap', 'stroke-linejoin', 'stroke-miterlimit', 'opacity', 'color', 'stop-color',
    'stop-opacity', 'clip-path', 'mask', 'marker-start', 'marker-mid', 'marker-end', 'paint-order', 'vector-effect',
    'transform', 'transform-origin', 'transform-box',
    'shape-rendering', 'visibility', 'font-family', 'font-size', 'font-weight', 'font-style', 'font-variant-numeric',
    'letter-spacing', 'text-anchor', 'dominant-baseline', 'text-decoration'];
  // Geometry a stylesheet can give a shape, by the shapes it applies to.
  const geometry = {rect: ['x', 'y', 'width', 'height', 'rx', 'ry'], image: ['x', 'y', 'width', 'height'], svg: ['x', 'y', 'width', 'height'],
    circle: ['cx', 'cy', 'r'], ellipse: ['cx', 'cy', 'rx', 'ry'], path: ['d']};
  // The paints a <use> passes on to what it places, and the mark that shows a definition inheriting them.
  const passed = ['fill', 'stroke', 'color'], mark = 'rgb(1, 2, 3)';
  const clear = color => !color || color === 'transparent' || /^rgba\(.*,\s*0\)$/.test(color);
  function draw(svg) {
    // A drawing that finishes after its capture gave up on it lands in that capture's results, not the next one's.
    const into = drawn;
    if (into.has(svg)) return;
    into.set(svg, undefined);
    try {
      const box = svg.getBoundingClientRect();
      const copy = svg.cloneNode(true);
      const parts = [svg, ...svg.querySelectorAll('*')], copies = [copy, ...copy.querySelectorAll('*')];
      // A definition draws only where a <use> places it, inheriting that placement's paints, so it keeps only the styles
      // it sets itself: what it inherits computes from <defs>, not from the placement. A mark set on its container for a
      // moment tells the paints it inherits from those it sets, even to the value it would inherit anyway.
      const inherits = new Map();
      svg.querySelectorAll('defs, symbol').forEach(box => {
        const before = box.getAttribute('style');
        passed.forEach(name => box.style.setProperty(name, mark, 'important'));
        box.querySelectorAll('*').forEach(part => {
          const style = getComputedStyle(part);
          inherits.set(part, new Set(passed.filter(name => style.getPropertyValue(name) === mark)));
        });
        if (before === null) box.removeAttribute('style'); else box.setAttribute('style', before);
      });
      const unseen = [];
      parts.forEach((part, i) => {
        const style = getComputedStyle(part), out = copies[i];
        if (style.display === 'none' && !part.matches('defs, symbol')) { unseen.push(out); return; }
        const from = part !== svg && part.closest('defs, symbol') && getComputedStyle(part.parentElement), own = inherits.get(part);
        [...out.attributes].forEach(a => { if (/^on/i.test(a.name)) out.removeAttribute(a.name); });
        [...drawStyles, ...(part === svg ? [] : geometry[part.localName] || [])].forEach(name => {
          const value = style.getPropertyValue(name);
          if (own?.has(name) || from && !(own && passed.includes(name)) && value === from.getPropertyValue(name)) return;
          // A reference such as fill: url("#fade") computes to the page's address, which the copy can't reach.
          out.style.setProperty(name, value.replace(/url\("[^"#]*#/g, 'url("#'));
        });
      });
      unseen.forEach(out => out.remove());
      copy.querySelectorAll('script, style, foreignObject').forEach(out => out.remove());
      copy.setAttribute('width', box.width);
      copy.setAttribute('height', box.height);
      // The page's background shows through a chart's gaps, and the saved image keeps it.
      let paper = '#fff';
      for (let el = svg; el; el = el.parentElement) { const color = getComputedStyle(el).backgroundColor; if (!clear(color)) { paper = color; break; } }
      const picture = new Image();
      picture.onload = () => {
        try {
          // As sharp as the screen shows it, and at least twice its size, within a size a save can carry.
          const scale = Math.min(Math.max(2, window.devicePixelRatio || 1), 2400 / box.width, Math.sqrt(4e6 / (box.width * box.height)));
          const canvas = document.createElement('canvas');
          canvas.width = Math.round(box.width * scale);
          canvas.height = Math.round(box.height * scale);
          const context = canvas.getContext('2d');
          context.fillStyle = paper;
          context.fillRect(0, 0, canvas.width, canvas.height);
          context.drawImage(picture, 0, 0, canvas.width, canvas.height);
          into.set(svg, {url: canvas.toDataURL('image/png'), width: canvas.width, height: canvas.height});
        } catch (_) { into.set(svg, null); }
      };
      picture.onerror = () => into.set(svg, null);
      picture.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(copy));
    } catch (_) { into.set(svg, null); }
  }
  // A chart hidden from screen readers is described by the labelled wrapper that speaks for it.
  const describe = svg => clean(svg.getAttribute('aria-label') || svg.querySelector(':scope > title')?.textContent
    || svg.parentElement?.closest('[role="img"]')?.getAttribute('aria-label')) || 'Image';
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
      const {display, opacity} = getComputedStyle(node);
      if (node.tagName === 'IMG') { if (emoji(node)) add(node.alt, linked); return; }
      // X leaves the parts of a long address it doesn't show in the link, see-through.
      if (!collapse && opacity === '0') return;
      if (node.tagName === 'BR') { add('\n', linked); return; }
      // A block box starts a line, as in innerText, except in the inline box a signed-in page puts around each @name. Table
      // cells also count flex and grid boxes, as innerText does; other text keeps the narrower rule its X fixtures cover.
      const block = collapse ? /^(block|list-item|flex|grid|flow-root|table)$/.test(display)
        : /^(block|list-item)$/.test(display) && getComputedStyle(node.parentElement).display !== 'inline-flex';
      const newLine = () => { if (block && runs.length && !runs[runs.length - 1].text.endsWith('\n')) add('\n', linked); };
      newLine();
      const url = node.tagName === 'A' && node.hasAttribute('href') ? safeLink(node.getAttribute('href'), from) : null;
      node.childNodes.forEach(child => walk(child, url || linked));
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

  // Signed-in pages mark a quoted post only as a link holding an author's name and a time, words, or a photo, and anonymous ones as a
  // link holding an <article>. A link with a name alone is a profile's card.
  const quoteBox = '[data-testid="quoteTweet"], article [role="link"]:not(a):is(:has([data-testid="User-Name"]):has(time, [data-testid="tweetText"], [data-testid="tweetPhoto"]), :has(article))';
  // A post is named by its own timestamp link; links in its text, quoted posts, and ads don't count.
  function identify(card) {
    if (card.parentElement?.closest(quoteBox)) return null;
    const quotes = [...card.querySelectorAll(quoteBox)];
    const own = selector => [...card.querySelectorAll(selector)].filter(el =>
      el.closest('article') === card && !quotes.some(quote => quote.contains(el)));
    // X's video player is marked for placement tracking too, so a marker means an ad unless it holds only a video.
    if ([...card.querySelectorAll('[data-testid="placementTracking"]')].some(el => !el.querySelector('video, [data-testid="videoPlayer"]')
        || el.querySelector('[data-testid="User-Name"], [data-testid="tweetText"]'))
      || /\b(Ad|Promoted)\b/.test(card.querySelector('[data-testid="socialContext"]')?.innerText || '')) return null;
    // A quoted post can show its own unlinked time first, so the post's time is the first one inside a status link.
    const linked = own('time').find(el => /\/status\/\d+/.test(el.closest('a')?.getAttribute('href') || ''));
    const time = linked || own('time')[0];
    // Anonymous X pages use semantic articles and timestamp links, without test IDs. On a desktop they have no time element
    // either: the linked post's time link marks the current page, and a reply's has an id ending in -time.
    const timestamp = linked?.closest('a') || own('a[href*="ct=engagement_view_post"]')[0]
      || own('a[href*="/status/"][aria-current="page"]')[0] || own('a[href*="/status/"][id$="-time"]')[0];
    const link = timestamp ? new URL(timestamp.getAttribute('href'), source).href : '';
    const match = link.match(/\/([^/]+)\/status\/(\d+)/);
    return match ? {card, own, time, timestamp, match} : null;
  }

  // innerText drops emoji alt text, and shows the address parts X hides, so a post's words are read from its runs.
  const wordsOf = (el, runs = textRuns(el)) => clean(runs.map(run => run.text).join(''));
  // An anonymous page keeps the button that opens a long post in the post's text, with only its label to tell it from a
  // button that does something else.
  const moreIn = text => [...text?.querySelectorAll(':scope > button') || []].find(b => visible(b) && /^show more$/i.test(clean(b.innerText)));
  const without = (label, words) => label && words.endsWith(label) ? words.slice(0, -label.length).trimEnd() : words;
  const quoteSizes = new WeakMap();
  // The quote's timestamp link names it, or the link an anonymous page lays over it, or that of a photo by its author. Links in
  // its text can point anywhere, so without one of these the note stays unlinked.
  function quoteBlocks(quote, from = source) {
    const post = link => link && new URL(link.getAttribute('href'), source).href.match(/\/([^/]+)\/status\/(\d+)/);
    // A post the quoted one quotes isn't its author's.
    const who = quote.querySelector('[data-testid="User-Name"]');
    const nested = [...quote.querySelectorAll(quoteBox)].concat([...quote.querySelectorAll('article')]
      .filter(a => quote.contains(a.parentElement.closest('article')) || who && !a.contains(who)));
    const own = selector => [...quote.querySelectorAll(selector)].filter(el => !nested.some(inner => inner.contains(el)));
    // A display name can hold an @ too, but the handle comes after it.
    const named = [...(own('[data-testid="User-Name"]')[0]?.innerText || '').matchAll(/@(\w{1,15})/g)].pop()?.[1];
    const pictured = post(own('[data-testid="tweetPhoto"]')[0]?.closest('a[href*="/status/"]'));
    const quotedMatch = post(own('time')[0]?.closest('a') || own('a[href*="ct=engagement_view_post"]')[0] || own('a[href*="/status/"][id$="-time"]')[0])
      || (named && pictured?.[1].toLowerCase() === named.toLowerCase() ? pictured : null);
    const placeholder = {kind:'text', text:'[Quoted post — see original]'};
    quoteSizes.set(placeholder, clean(quote.innerText).length);
    if (quotedMatch) placeholder.url = 'https://x.com/' + quotedMatch[1] + '/status/' + quotedMatch[2];
    // The quote's own words are kept with its author's handle, from its link or else its name line, for withQuotes() to
    // move out of the blocks, which hold only the words of the posts' own author.
    const words = own('[data-testid="tweetText"], [dir="auto"].whitespace-pre-wrap')[0];
    const text = words && visible(words) ? without(clean(moreIn(words)?.innerText), wordsOf(words)) : '';
    const handle = quotedMatch ? quotedMatch[1] : named;
    // Its pictures are marked as the quote's, so the reader draws them with its words. X can lay a video's still over it.
    const file = src => src.replace(/^https:\/\/[^/]+|[?#].*$|\.\w+(?=$|[?#])/g, '');
    const stills = own('video').filter(visible).map(video => file(video.poster));
    const pictures = own('img[src^="https://pbs.twimg.com/media/"], video').filter(el => visible(el) && !(el.tagName === 'IMG' && stills.includes(file(el.src))))
      .map(el => ({...(el.tagName === 'VIDEO' ? media(el, placeholder.url || from) : image(el)), ofQuote: true}));
    // A quote can be only a picture, which still says whose it is.
    if (text || handle && pictures.length) placeholder.quoted = {...(handle ? {author: handle} : {}), text, ...(placeholder.url ? {url: placeholder.url} : {})};
    return [placeholder, ...pictures];
  }
  // A saved document lists quoted posts in quotes, and each placeholder names its own by its index there as quote.
  const withQuotes = doc => {
    const quotes = [];
    const blocks = doc.blocks.map(({quoted, ...block}) => quoted ? (quotes.push(quoted), {...block, quote: quotes.length - 1}) : block);
    return {...doc, blocks, ...(quotes.length ? {quotes} : {})};
  };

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
        const text = title || (words ? wordsOf(words) : '') || cards(own, words)[0]?.text || '';
        const kept = bookmarks.get(match[2]);
        if (!kept || text.length > kept.text.length)
          bookmarks.set(match[2], {url: 'https://x.com/' + match[1] + '/status/' + match[2], author: match[1], text, article});
      });
  }

  // A post nothing has loaded of yet but its button and link.
  const bare = post => post.cut && post.blocks.length === 1;
  function scan() {
    if (listing && pageKey(location.href) === key) { scanBookmarks(); return; }
    if (!isX || !status || pageKey(location.href) !== key) return;
    const found = [...document.querySelectorAll('article')].map(identify).filter(Boolean);
    // Right after navigating to another post, X still shows the previous one, so wait until this post is on the page.
    if (!posts.has(status[2]) && !found.some(post => post.match[2] === status[2])) return;
    filling = false;
    lastShown = found.at(-1)?.card;
    found.forEach(({card, own, time, timestamp, match}) => {
      if (match[2] === status[2]) author = match[1].toLowerCase();
      if (!author || match[1].toLowerCase() !== author) return;
      const reached = card.getBoundingClientRect().top < window.innerHeight;
      if (!drawnAt.has(card)) drawnAt.set(card, Date.now());
      filling ||= reached && (Date.now() - drawnAt.get(card) < 600 || [...card.querySelectorAll('img')].some(img => !img.complete || !img.currentSrc)
        || !!card.querySelector('[role="progressbar"], [data-testid="tweetPhoto"]:not(:has(img, video)), [data-testid="videoPlayer"]:not(:has(video)), video:not([poster])')
        || [...card.querySelectorAll('video[poster*="/tweet_video_thumb/"]')].some(video => !media(video).video));
      const text = own('[data-testid="tweetText"], [dir="auto"].whitespace-pre-wrap')[0];
      const blocks = [];
      let body = null;
      // X cuts a long post until its button is clicked.
      const more = own('button[data-testid="tweet-text-show-more-link"]').find(visible) || moreIn(text);
      const label = more && text?.contains(more) ? clean(more.innerText) : '';
      // Empty text doesn't count, so a post X renders without readable content is refused instead of saved blank.
      if (text && visible(text) && !text.closest('[data-testid="quoteTweet"]')) {
        const runs = textRuns(text);
        const words = without(label, wordsOf(text, runs));
        if (label && runs.length) { const end = runs[runs.length - 1]; end.text = without(label, end.text); if (!end.text) runs.pop(); }
        if (words) {
          // Only posts with a real link carry runs, so every other post keeps the plain text block.
          body = {kind: 'text', text: words};
          if (runs.some(run => run.url)) body.runs = runs;
          blocks.push(body);
        }
      }
      // Photos inside a quoted post belong to the quote. Anonymous X on a desktop shows a photo beside its
      // link instead of inside it.
      const photo = 'a[href*="/status/' + match[2] + '/photo/"]';
      const videos = own('video').filter(visible);
      own('[data-testid="tweetPhoto"] img, ' + photo + ' img, :has(> ' + photo + ') img[src^="https://pbs.twimg.com/media/"]').forEach(img => {
        if (visible(img) && !videos.some(video => video.poster && video.poster === (img.currentSrc || img.src))) blocks.push(image(img));
      });
      const original = 'https://x.com/' + match[1] + '/status/' + match[2];
      videos.forEach(video => blocks.push(media(video, original)));
      blocks.push(...cards(own, text));
      const quote = card.querySelector(quoteBox + ', article');
      if (quote) blocks.push(...quoteBlocks(quote, original));
      // A post can show its button before its words, or lose it as they load.
      if (!blocks.length && !more && !posts.get(match[2])?.cut) { filling ||= reached; return; }
      blocks.push({kind: 'link', text: time?.dateTime || clean(timestamp.innerText) || 'Original post', url: original});
      // X re-renders a post scrolled out of view collapsed behind "Show more", so the longer text already captured
      // takes the place of the newer render's.
      const before = posts.get(match[2]), kept = before?.body;
      // The button can go before or after the rest of the text comes, so a post is cut until it has more text than its button came with.
      const cutAt = before?.cutAt ?? (more && body ? body.text.length : null);
      if (kept && (!body || body.text.length < kept.text.length)) {
        if (body) blocks[0] = kept; else blocks.unshift(kept);
        body = kept;
      }
      // A button without any text means the words are still to come, even once the click takes the button away.
      const cut = cutAt !== null ? body.text.length <= cutAt : !body && (!!before?.cut || !!more);
      posts.set(match[2], {id: match[2], blocks, body, original, cutAt, cut});
      filling ||= reached && cut;
      last = card;
      // X can draw the button anew while it loads the text, so a post's button isn't clicked each time it's drawn, but
      // again if the first click came before any text, or after a while, as X can redraw the post cut before its text comes.
      const {at, times, bare} = clicked.get(match[2]) ?? {at: 0, times: 0};
      if (cut && more && (bare && body || times < 3 && Date.now() - at >= 1500)) {
        clicked.set(match[2], {at: Date.now(), times: times + 1, bare: !body});
        more.click();
      }
    });
    const boxes = found.map(post => post.card.getBoundingClientRect()).sort((a, b) => a.top - b.top);
    let end = Math.min(boxes[0]?.top ?? 0, steps.length ? 0 : Infinity);
    boxes.forEach(({top, bottom}) => {
      filling ||= end < window.innerHeight && top - end > 60;
      end = Math.max(end, bottom);
    });
    filling ||= loadingSigns().some(bar => { const {top, bottom} = bar.getBoundingClientRect(); return bottom > 0 && top < 2 * window.innerHeight; });
    openThread(found);
  }

  function openThread(found) {
    const cells = [...document.querySelectorAll('[data-testid="cellInnerDiv"]')];
    const rowsBetweenConversations = cells.filter(cell => !cell.querySelector('article, button, [role="progressbar"]') && !clean(cell.innerText));
    const follows = (a, b) => a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING;
    const own = post => post.match[1].toLowerCase() === author;
    const apart = (a, b) => a.match[2] !== status[2] && rowsBetweenConversations.some(row => follows(a.card, row) && follows(row, b.card));
    const jumped = (opening || run.has(shown.at(-1))) && shown.some(id => run.has(id)) && !shown.includes(found[0]?.match[2]);
    const groups = [];
    found.forEach((post, i) => {
      if (!i || !own(post) || !own(found[i - 1]) || apart(found[i - 1], post)) groups.push([]);
      groups.at(-1).push(post.match[2]);
    });
    groups.forEach((ids, i) => {
      if (ids.some(id => id === status[2] || run.has(id)) || !i && jumped && own(found[0])) ids.forEach(id => run.add(id));
    });
    if (found.length) shown = found.map(({match}) => match[2]);
    threadEnd = found.findLast(({match}) => run.has(match[2]))?.card;
    const newer = id => [...run].filter(other => BigInt(other) > BigInt(id)).length;
    cells.filter(cell => !cell.querySelector('article')).forEach(cell => {
      const above = found.findLast(({card}) => follows(card, cell));
      const id = above?.match[2];
      if (!run.has(id)) return;
      const buttons = cell.querySelectorAll('button');
      const press = buttons.length === 1 && !opened.has(id);
      if (press) opened.set(id, {at: Date.now()});
      if (opened.has(id) && (buttons.length || cell.querySelector('[role="progressbar"]'))) opened.get(id).seen = newer(id);
      if (press) {
        if (above.card.getBoundingClientRect().top < 0) above.card.scrollIntoView({block: 'nearest'});
        buttons[0].click();
      }
    });
    opening = [...opened].some(([id, {at, seen}]) => newer(id) === seen && Date.now() - at < 10000);
  }

  // A part, such as a comment, is read as it is: no title, no X post rules, and nothing cut after a body.
  function article(given = null, {part = false, figures = null, final = false} = {}) {
    const xArticle = isX && !part ? document.querySelector('[data-testid="twitterArticleReadView"]') : null;
    // Anonymous status pages render the Article inline, marked by data-article-part instead of test IDs.
    const xBody = isX && !part ? document.querySelector('[data-testid="twitterArticleRichTextView"], [data-article-part="body"]') : null;
    const root = given || (isX ? xArticle || xBody : blogPost() || readablePost());
    // Widening a post doesn't change its title: a heading around it can name the site.
    const titled = !isX && !part && root !== blogPost() && core || root;
    const substack = titled.matches(substackBody);
    // Substack's title sits above its post body, outside root, as does the title of a post without <article>: the page's
    // only h1. A post without an h1 of its own, where that h1 names the site or book, is titled by its first heading when
    // the tab's title holds it.
    const h1s = part ? [] : document.querySelectorAll('h1');
    const several = !isX && !part && !substack && postArticles().length > 1;
    const h1 = titled.querySelector('h1'), inTitle = h => document.title.toLowerCase().includes(clean(h.innerText).toLowerCase());
    const lead = !isX && !part && !substack && (!h1 || several && !inTitle(h1)) && [...titled.querySelectorAll('h2, h3')].find(h => visible(h) && clean(h.innerText));
    const named = lead && inTitle(lead) ? lead : null;
    const ownTitle = !isX && !part && bloggerPost() && [...(openedPost() || document).querySelectorAll('.post-title, .entry-title')]
      .find(h => clean(h.innerText) && ![h.closest('a[href]'), ...h.querySelectorAll('a[href]')].some(elsewhere));
    const heading = isX ? document.querySelector('[data-testid="twitter-article-title"], [data-article-part="title"]')
      : substack ? document.querySelector('h1.post-title') : ownTitle || named || (titled.tagName !== 'ARTICLE' && h1s.length === 1 ? h1s[0] : null);
    // An animated heading can put each letter in a box, and so on a line, of its own, and keep its text in a label.
    const words = h => h && (/^\S\n/.test(h.innerText) && h.getAttribute('aria-label') || h.innerText);
    const title = part ? '' : clean(words(heading) || words(h1) || document.title);
    // A blog can switch posts in place (a hash route or pushState), so its links follow the page as it is now.
    const here = isX ? source : location.href;
    // Relative links resolve as the page resolves them, which a <base> element changes.
    const base = pageBase(here);
    const blocks = [];
    // The post among several <article>s leaves out these extras, and the cards and lists of other stories it holds. So does
    // the element around a post found by its text, which can hold more than the post.
    const byText = !isX && !part && !several && root !== blogPost(), widened = byText && root !== core;
    const cards = several || widened ? [...root.querySelectorAll('article')].filter(card).concat(otherStories(root)) : [];
    // A post the page declares leaves out the boxes a plugin adds to it, too. A class such as "related-articles" can be the
    // author's own.
    // The site's own text goes only from the final save, since which post readablePost() picks must not depend on it.
    const site = new Set(isX || !final ? [] : siteLines(root).concat(signupBoxes(root), several || byText ? [] : [...root.querySelectorAll(plugins)].filter(widget)));
    let cut = -1;
    if (widened) cards.push(...[...root.querySelectorAll(widgets)].filter(widget));
    // Authors put tips and side notes in an <aside> beside their paragraphs. A site's own boxes are mostly links, sit apart
    // from the paragraphs, or have a name for what they hold. A pull quote repeats the article's own words. Starlight docs mark their notes, so those stay wherever they are.
    const size = el => clean(el.innerText).length;
    // A step in a list often has its words right in the item, without a paragraph.
    const inItem = el => { const item = el.closest('li, dd'); return item && item !== root && root.contains(item) && size(item) > size(el); };
    const notes = new Set(isX ? [] : root.querySelectorAll('aside:not(.starlight-aside)'));
    const asides = new Set([...notes].filter(aside =>
      /newsletter|promo|sponsor|(?:^|[\s_-])ecom|pull-?quote|related|authors?\b(?!-(?:note|tip|comment)s?\b)|after-entry|affiliate|(?:^|\s)discuss(?:\s|$)/i.test(aside.className + ' ' + aside.id)
      || aside.matches(meteredGate) || aside.querySelector(meteredGate + ', [class*="pullquote" i], [class*="pull-quote" i], input[type="email"]') || ![...aside.parentElement.children].some(el => el.tagName === 'P' && size(el)) && !inItem(aside)
      || [...aside.querySelectorAll('a')].reduce((sum, link) => sum + size(link), 0) > .7 * size(aside)));
    // Tom's Hardware hides most of an article's text from screen readers while it shows on the page.
    const excluded = 'nav,footer,' + (isX ? 'aside,' : '') + '.sl-heading-wrapper > .sl-anchor-link,script,style,noscript,form,button,[role="navigation"],[hidden],[aria-hidden="true"]:not(.kiosq-b)'
      + (isX ? '' : ',' + signupWidgets) + (several ? ',' + extras : '') + (byText ? ',' + meteredGate : '') + (substack ? ',.subscription-widget-wrap,.button-wrapper' : '');
    const skipped = excluded + ',aside:not(.starlight-aside)';
    // A button can hold a question that opens its answer.
    const questions = several ? [...root.querySelectorAll('button')].filter(b => {
      const asked = b.querySelector('h2, h3, h4, h5, h6') || b.closest('h2, h3, h4, h5, h6');
      return asked && clean(b.innerText) && clean(asked.innerText) === clean(b.innerText);
    }) : [];
    // A hidden or empty match is a theme's leftover.
    const shown = el => { const hidden = el.closest(skipped); return !(hidden && root.contains(hidden)) && visible(el) && el.innerText.trim(); };
    // A root that is itself the marked body, on a page without <article>, holds only the post, so none of it is cut.
    const bodies = outermost(part || isX || substack || root.tagName !== 'ARTICLE' ? [] : [...root.querySelectorAll(several ? blogBody + ', #article-body' : blogBody)].filter(el => shown(el) && (!several || el.closest('article') === root)));
    const body = bodies.length === 1 ? bodies[0] : null;
    let pending = [], pendingContext = {}, skippedTitle = false;
    let lastListBlock = null, lastListContext = null, itemNotes = null;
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
    const showsPart = el => { const hidden = el.closest(excluded); return !(hidden && root.contains(hidden)) && visible(el); };
    const dataTable = node => ![...node.querySelectorAll('table, img, video, audio, iframe, h1, h2, h3, h4, h5, h6, ul, ol, pre, blockquote')].some(el => {
        // A table's cells leave out their asides.
        const aside = el.closest('aside:not(.starlight-aside)');
        return showsPart(el) && !(aside && node.contains(aside));
      })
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
        const runs = showsPart(cell) ? textRuns(cell, base, skipped, true) : [];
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
      const captionRuns = node.caption && showsPart(node.caption) ? textRuns(node.caption, base, skipped, true) : [];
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
      // A figure's labels aren't prose, so a figure SVG is a picture and nothing else, splitting the text around it alike
      // in summary() and capture(). Only a capture keeps it, in a block figures pairs with it to fill once drawn. A chart
      // can hide from screen readers behind a wrapper that speaks for it. HTML inside an SVG doesn't draw, so such an SVG
      // stays text.
      if (!part && node.namespaceURI === svgSpace && node.localName === 'svg' && visible(node) && node.getBoundingClientRect().width >= 120
          && !node.querySelector('foreignObject') && (!node.matches(excluded) || node.parentElement?.closest('[role="img"], figure'))) {
        flush();
        lastListBlock = null;
        if (figures) { const block = {kind: 'image', text: describe(node)}; blocks.push(block); figures.push({node, block}); }
        return;
      }
      if (node.nodeType !== Node.ELEMENT_NODE || node.matches(excluded) && !questions.includes(node) || asides.has(node) || cards.includes(node) && !(widened && core.contains(node)) || !visible(node)) return;
      // Marked, since a site can show its asides before the rest of the page: only the text and pictures beside them tell
      // how much of an article a capture has.
      if (notes.has(node)) {
        // One in a list item comes after it, so the item stays whole under its one marker.
        if (itemNotes) { itemNotes.push(node); return; }
        notes.delete(node);
        flush();
        const from = blocks.length, outerCut = cut;
        walk(node, context, marks);
        flush();
        cut = outerCut;
        blocks.slice(from).forEach(block => { block.aside = true; });
        return;
      }
      if (site.has(node) || final && !isX && clipped(node)) {
        if (site.has(node) && !/^inline/.test(getComputedStyle(node).display)) flush();
        cut = site.has(node) && !pending.length ? blocks.length - 1 : blocks.length;
        // A note can be all that keeps its link's words apart from the next link's.
        const after = document.createTreeWalker(root, NodeFilter.SHOW_TEXT), link = node.closest('a');
        after.currentNode = node.lastChild || node;
        if (link && !site.has(node) && after.nextNode() && /^[\p{L}\p{N}]/u.test(after.currentNode.data)
          && ![null, link].includes(after.currentNode.parentElement.closest('a'))) append(' ', marks, context);
        return;
      }
      if (xArticle && (node.matches('[data-testid="twitter-article-title"]')
          || node.getAttribute('role') === 'group' && !xBody?.contains(node))) return;
      if (isX && !part && node !== root && !node.contains(xBody) && node.matches('article, [data-testid="tweet"], ' + quoteBox)) { flush(); blocks.push(...quoteBlocks(node)); return; }
      const tag = node.tagName;
      if (/^H[1-6]$/.test(tag) && !skippedTitle && clean(node.innerText) === title) { skippedTitle = true; return; }
      // A post titled by its tab, such as "Post - Site", can have either name in an h1 above it.
      if (tag === 'H1' && widened && !core.contains(node) && clean(node.innerText) && title.includes(clean(node.innerText))) return;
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
      const pre = tag === 'PRE' ? node : tag === 'MDN-CODE-EXAMPLE' && node.shadowRoot?.querySelector('pre');
      if (pre) {
        // Code folded away in a closed <details> has no innerText.
        flush(); blocks.push({kind:'code', text:(pre.innerText || (pre.closest('details:not([open])') ? pre.textContent : '')).replace(/^\n|\n$/g, '')}); return;
      }
      if (tag === 'TABLE' && dataTable(node)) { flush(); blocks.push(table(node)); return; }
      if (tag === 'UL' || tag === 'OL') {
        flush();
        let number = Number(node.getAttribute('start')) || 1;
        const depth = Number(context.depth || 0) + 1;
        [...node.children].forEach(li => {
          if (li.matches('ul, ol')) walk(li, {depth});
          if (li.tagName !== 'LI') return;
          if (li.hasAttribute('value')) number = Number(li.getAttribute('value')) || number;
          const outer = itemNotes, inside = itemNotes = [];
          walk(li, {kind:'listItem', depth, marker:tag === 'OL' ? (number++) + '.' : '•'});
          flush();
          itemNotes = null;
          inside.forEach(note => walk(note));
          itemNotes = outer;
        });
        return;
      }
      let next = context;
      if (/^H[1-6]$/.test(tag)) next = {kind:'heading', level:Math.max(2,Number(tag[1]))};
      if (tag === 'BLOCKQUOTE') next = {kind:'quote'};
      const boundary = /^(P|DIV|SECTION|ARTICLE|MAIN|BLOCKQUOTE|LI|H[1-6]|TR|TD|TH|SUMMARY)$/.test(tag)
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
    if (isX && !part && !xArticle) {
      const cover = document.querySelector('[data-article-part="cover"] img');
      if (cover && !root.contains(cover)) blocks.push(image(cover));
    }
    walk(root); flush();
    // A blog post often ends with the author asking you to subscribe, as a paragraph whose link starts with the invitation,
    // as in "Subscribe to my newsletter". "Subscriber growth" and code such as PushManager.subscribe() don't count.
    // Nor does a paragraph that only reads so because the site's text around it, or a note in it, went. An aside can follow it.
    for (let end = blocks.length - 1; !isX && !part && end > cut; end--) {
      if (blocks[end].aside) continue;
      if (blocks[end].kind !== 'text' || !blocks[end].runs?.some(r => r.url && !r.code && /^subscrib(e|ing)\b/i.test(r.text.trim()))) break;
      blocks.splice(end, 1);
    }
    // The line under a post's title sits above its body. It carries no runs, so it doesn't count as loaded text.
    if (final && !isX && !part) {
      // An <article> without its title in it is named by the tab, which can add the site's name after the title above it.
      const underTitle = el => {
        const above = [...document.querySelectorAll('h1, h2, h3')].filter(h => h !== el && visible(h) && h.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING).pop();
        const name = clean(above?.innerText);
        return name === title || !!name && above === h1s[0] && h1s.length === 1 && title.startsWith(name) && /^\s*(?:[|·•–—]|[:-]\s)/.test(title.slice(name.length));
      };
      const lines = [...document.querySelectorAll(substack ? '.post-header .subtitle, .dt-post-header-subtitle' : '.standfirst')].filter(el => !root.contains(el)
        && !el.closest('a, aside, ' + pageChrome) && [null, root.closest('article')].includes(el.closest('article')) && visible(el) && (substack || underTitle(el))
        && el.compareDocumentPosition(root) & Node.DOCUMENT_POSITION_FOLLOWING);
      const line = lines.length === 1 ? clean(lines[0].innerText) : '';
      if (/[\p{L}\p{N}]/u.test(line) && clean(blocks.find(b => b.kind === 'text')?.text) !== line) blocks.unshift({kind: 'text', text: line, aside: true});
    }
    return {title, blocks};
  }
  const articleView = '[data-testid="twitterArticleReadView"], [data-testid="twitterArticleRichTextView"], [data-article-part="body"]';
  // Text capture keeps, without titles, page clutter, or images, so loading and saving judge the same thing. Off X the
  // notes Xave adds for embeds don't count either, so a post of unloaded embeds waits for its text. A table counts only
  // its cells, not its caption or the tabs and line breaks between them, so a table of empty cells still loading waits too.
  // A quote counts as much as the page shows of it.
  const readable = result => result.blocks.filter(b => isX ? b.kind !== 'image' : !b.aside && (b.kind === 'code' || b.kind === 'table' || b.runs))
    .reduce((sum, b) => sum + Math.max(quoteSizes.get(b) || 0, (b.kind === 'table' ? b.rows.flat().map(cell => cell.text).join('') : b.text || '').length), 0);
  const tracker = img => !img.matches('[srcset], [sizes], picture img') && img.getBoundingClientRect().width < 2 && /^[01]px$/.test(img.computedStyleMap().get('width'))
    && (/^\s*[01](px)?\s*$/.test(img.getAttribute('width') || '') || img.style.width === '1px');
  const pictureMayStillCome = img => {
    if (!img.complete && (img.onload || img.onerror)) return true;
    if (tracker(img)) return false;
    if (!img.complete && (img.matches('[srcset], picture img') || !visible(img))) return true;
    const natural = img.naturalWidth, width = img.getBoundingClientRect().width;
    return !img.complete && width < 120 || !img.matches('[src], [srcset]') || natural > 0 && natural < 120 && width >= 120
      || (natural < 120 || /^data:/.test(img.currentSrc || img.src)) && [...img.attributes].some(({name}) => /^data-.*(src|original)/.test(name));
  };
  const postMayStillChange = post => {
    const deferredScriptsRan = !!window.performance.getEntriesByType('navigation')[0]?.domContentLoadedEventEnd;
    const asyncModuleMayImport = [...document.querySelectorAll('script[type="module"]')].some(script => script.async);
    const undrawnDiagram = post.querySelector('.mermaid:not([data-processed])');
    if (!deferredScriptsRan || asyncModuleMayImport || undrawnDiagram) return true;
    if (typeof window.onload === 'function' || typeof document.onreadystatechange === 'function') return true;
    if (document.querySelector(paywall + ', ' + meteredGate) || declaredPaid()) return true;
    if ([...document.styleSheets].some(sheet => !sheet.href && [...sheet.cssRules].some(rule => 'styleSheet' in rule))) return true;
    const styled = new Set([...document.styleSheets].map(sheet => sheet.ownerNode));
    const answered = new Set(window.performance.getEntriesByType('resource').map(entry => entry.name));
    return [...post.querySelectorAll('img')].some(pictureMayStillCome) || [...document.querySelectorAll('script[src]:not([nomodule]), '
      + 'link[href]:is([rel~="stylesheet"], [rel~="modulepreload"], [rel~="preload"]:not([as="image"], [as="font"]))')]
      .some(el => el.matches('[rel~="stylesheet"]') ? !styled.has(el) : (!el.src || /^$|(java|ecma|live|j)script|^module$/i.test(el.type)) && !answered.has(el.src || el.href));
  };
  // Polled by the app so the capture screen can say how much of the thread has loaded, and so it can
  // save without a tap once the linked post or the Article's text stops changing.
  function summary(asked = Date.now()) {
    if (pageKey(location.href) !== key) return {article: false, status: false, posts: 0, linked: false, articleLength: 0, below: false};
    scan();
    const view = isX && document.querySelector(articleView);
    // A blog post counts once it holds the text capture() needs, so auto-save waits for text that loads after the page.
    const site = sitePage();
    const post = !isX && site === undefined && (blogPost() || readablePost());
    const found = site?.blocks ? site : post ? article(post, {final: true}) : null;
    const blogText = found ? readable(found) : 0;
    // A post taller than the screen can hide the start of the next one, which X loads only once it scrolls into view.
    const pastScreen = card => !!card && card.isConnected && card.getBoundingClientRect().bottom > window.innerHeight;
    const below = pastScreen(last);
    const onward = pastScreen(threadEnd) && !filling;
    polled = Math.max(asked, Date.now() - 600);
    const due = onward ? 0 : Math.max(0, ...steps.map((at, i) => at > Date.now() ? 0 : at + 1000 * (steps.length - i)));
    const hold = due - polled > 100;
    canStep = !hold;
    const loading = !!last && last === lastShown && loadingSigns().some(bar => last.compareDocumentPosition(bar) & Node.DOCUMENT_POSITION_FOLLOWING);
    // A site's check can look like a post, so nothing saves or stops for a paywall until the page it loads arrives.
    const waiting = checking(), response = httpStatus();
    const shown = (!!view || blogText >= 100) && !waiting && response < 400;
    const loaded = document.readyState === 'complete';
    return {article: shown, status: !!status, posts: posts.size, linked: !!status && posts.has(status[2]) && !bare(posts.get(status[2])),
      loaded, early: !loaded && (!post || !shown || postMayStillChange(post)),
      articleLength: view ? view.innerText.length : blogText,
      // Even a 404 can carry the site's feed and article markup. Only wait for a post on a successful page.
      refused: !isX && loaded && !waiting
        && (response >= 400 || site === undefined && !post && ((!hasFeed() && !declaresArticle()) || severalPosts())),
      paywall: !!post && !waiting && response < 400 && paid(post), httpStatus: response, below, opening, loading, hold, again: onward ? 250 : hold ? Math.min(250, Math.max(0, due - Date.now())) : 1000};
  }

  function step() {
    if (!canStep) return;
    canStep = false;
    steps.push(polled);
    if (steps.length > 3) steps.shift();
    window.scrollBy(0, window.innerHeight);
  }

  // Figures still drawing hold a capture this long at most, then it saves without them. The app asks again while they
  // draw and gets the document read when the capture started, so its text and pictures show the page at one moment;
  // any other capture starts afresh, drawing its figures as the page shows them then.
  let drawUntil = 0, held = null;
  // How long a capture waits for the rest of a cut post, which X can fail to load.
  let openUntil = 0;
  function capture(again) {
    if (again && held) return finish(Date.now() >= drawUntil);
    if (!again) { openUntil = Date.now() + 3000; clicked.clear(); }
    held = null;
    drawn = new WeakMap();
    if (pageKey(location.href) !== key) return JSON.stringify({error:'The page changed. Reload it, then tap Capture.'});
    if (httpStatus() >= 400) return JSON.stringify({error: 'This page returned error ' + httpStatus() + ' and has nothing to save.'});
    const site = sitePage();
    if (site?.error) return JSON.stringify({error: site.error});
    if (site !== undefined) {
      if (!site || readable(site) < 100) return JSON.stringify({error:'Not enough text to save. Wait for the page to load, then try again.'});
      return JSON.stringify({source: location.href, ...site, ...feedOf()});
    }
    const post = !isX && (blogPost() || readablePost());
    if (!isX && !post) return JSON.stringify({error:"Xave couldn't find a single article on this page."});
    scan();
    if (status && !document.querySelector(articleView)) {
      if (!posts.has(status[2])) return JSON.stringify({error: 'The linked post isn\'t loaded. Open it, then try again.'});
      if (Date.now() < openUntil && [...posts.values()].some(p => p.cut)) return JSON.stringify({pending: true});
      if (bare(posts.get(status[2]))) return JSON.stringify({error: 'The linked post isn\'t loaded. Open it, then try again.'});
      const shown = p => p.cut ? [...(p.body ? [p.body] : []), {kind: 'text', text: '[Post cut off — see original]', url: p.original}, ...p.blocks.slice(p.body ? 1 : 0)] : p.blocks;
      // Snowflake IDs sort chronologically without floating-point precision loss.
      const ordered = [...posts.values()].sort((a,b) => a.id.length-b.id.length || a.id.localeCompare(b.id));
      return JSON.stringify(withQuotes({title: '@' + author + ' · ' + ordered.length + (ordered.length === 1 ? ' post' : ' posts'),
        source, ...(ordered.some(p => p.cut) ? {cut: true} : {}), blocks: ordered.flatMap((p,i) => i ? [{kind:'divider'}, ...shown(p)] : shown(p))}));
    }
    if (isX && !document.querySelector(articleView)) return JSON.stringify({error:'Open a post or an X Article, then try again.'});
    const figures = [];
    const result = article(post || null, {figures, final: true});
    if (readable(result) < 100 && !isX && paid(post))
      return JSON.stringify({error:'Subscribers only. Sign in on the page, then tap Capture.'});
    if (readable(result) < 100)
      return JSON.stringify({error:'Not enough text to save. Wait for the page to load, then try again.'});
    // A blog keeps no state between polls, so its source is the page as it is now, including a route in its fragment.
    held = {doc: {...result, source: isX ? source : location.href, ...(isX ? {} : feedOf()), ...readTime(post && post !== blogPost() ? core : post)}, figures};
    figures.forEach(({node}) => draw(node));
    drawUntil = Date.now() + 4000;
    return finish(false);
  }
  // The held capture with its figures filled in, once all are drawn or, late, with those that were; a figure that
  // couldn't be drawn leaves no block.
  function finish(late) {
    const {doc, figures} = held;
    if (!late && figures.some(({node}) => drawn.get(node) === undefined)) return JSON.stringify({pending: true});
    held = null;
    figures.forEach(({node, block}) => Object.assign(block, drawn.get(node)));
    doc.blocks = doc.blocks.filter(block => block.kind !== 'image' || block.url);
    return JSON.stringify(withQuotes(doc));
  }
  scan();
  const timer = setInterval(scan, 800);
  window.addEventListener('pagehide', () => clearInterval(timer), {once:true});
  const listed = () => { scan(); return JSON.stringify([...bookmarks.values()]); };
  window.__xaveCollector = {capture, summary, step, bookmarks: listed, source, key, stop: () => clearInterval(timer)};
})();
