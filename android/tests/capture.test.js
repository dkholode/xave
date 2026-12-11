/* Browser-based regression tests using the actual capture script and DOM fixtures. */
const results = [];
function assert(condition, message) { if (!condition) throw new Error(message); }
function assertRuns(runs, expected) {
  const same = runs.length === expected.length && expected.every((run, i) => runs[i].text === run.text && runs[i].url === run.url && Object.keys(runs[i]).every(key => key === 'text' || key === 'url'));
  assert(same, 'Wrong runs: ' + JSON.stringify(runs));
}
function fixture(html, url = 'https://example.org/post') {
  const frame = document.createElement('iframe');
  document.body.append(frame);
  const doc = frame.contentDocument;
  doc.open(); doc.write('<!doctype html><html><body>' + html + '</body></html>'); doc.close();
  const win = frame.contentWindow;
  const location = new URL(url);
  const install = () => new Function('window', 'document', 'location', 'getComputedStyle', 'Node', 'setInterval', 'clearInterval', window.captureSource)(win, doc, location, win.getComputedStyle.bind(win), win.Node, () => 1, () => {});
  install();
  return {doc, location, install, capture: () => JSON.parse(win.__xaveCollector.capture()), summary: () => win.__xaveCollector.summary(), close: () => frame.remove()};
}
function test(name, fn) {
  try { fn(); results.push('PASS · ' + name); }
  catch (e) { results.push('FAIL · ' + name + ': ' + e.message); }
}
const paragraph = 'An article should remain readable without its navigation, ads, or scripts. '.repeat(5);
const post = (who, id, text) => `<article data-testid="tweet"><div data-testid="User-Name">${who}</div><a href="https://x.com/${who}/status/${id}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">${text}</div></article>`;
const root = '20000000000000000001';
const reply = '20000000000000000002';
// An X Article as it appears once its full reading view is open.
const xArticle = (title, body) => fixture(`<main><h1>Conversation</h1><article data-testid="twitterArticleReadView"><div data-testid="twitter-article-title">${title}</div><div data-testid="twitterArticleRichTextView">${body}</div></article></main>`, `https://x.com/alice/status/${root}`);

test('X Article headings, lists, and code survive; navigation and hidden text are excluded', () => {
  const f = xArticle('A useful article', `<nav>Navigation junk</nav><p>${paragraph}</p><h2>Details</h2><ul><li>First point</li></ul><pre>let x = 1;</pre><div hidden>Hidden junk</div><aside>Advert junk</aside><script type="application/json">Script junk</script>`);
  const doc = f.capture();
  assert(doc.title === 'A useful article', 'Wrong title');
  assert(doc.blocks.some(b => b.kind === 'code' && b.text.includes('let x')), 'Lost code');
  const text = JSON.stringify(doc.blocks);
  assert(text.includes('First point') && text.includes('Details'), 'Lost article blocks');
  assert(!text.includes('junk'), 'Captured page clutter');
  f.close();
});
test('X Articles use their article title and content instead of Conversation or page controls', () => {
  const f = fixture(`<main><h1>Conversation</h1><div>Outer page clutter</div><article data-testid="twitterArticleReadView"><div data-testid="twitter-article-title">Train a small classifier</div><div role="group" aria-label="Engagement"><a>825K views</a><button>Repost</button></div><div data-testid="twitterArticleRichTextView"><h1>Getting started</h1><p>${paragraph}</p><h2>Wrapping up</h2><p>Final article paragraph.</p></div></article><aside>${paragraph.repeat(3)}</aside></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === 'Train a small classifier', 'Chose page chrome or a section heading as the title');
  const text = JSON.stringify(doc.blocks);
  assert(text.includes('Final article paragraph.'), 'Lost the article ending');
  assert(!text.includes('Conversation') && !text.includes('Outer page clutter') && !text.includes('825K views'), 'Captured page controls');
  f.close();
});
test('Login pages and pages outside X without a feed produce an explicit capture error', () => {
  const login = fixture('<main><h1>Sign in</h1><p>Please sign in first.</p></main>', 'https://x.com/i/flow/login');
  assert(!!login.capture().error, 'Login page was treated as an article'); login.close();
  const blog = fixture(`<article><h1>A blog post</h1><p>${paragraph}</p></article>`);
  assert(!!blog.capture().error, 'Captured a page outside X'); blog.close();
});
const feed = '<link rel="alternate" type="application/rss+xml" href="/rss.xml">';
test('A blog post on a site with a feed saves its article without the footer or a repeated title', () => {
  const f = fixture(`${feed}<main><article><header><h1>Brute force</h1></header><div class="post-body"><p>${paragraph}</p><h2>Evidence</h2><p>Closing paragraph.</p></div><footer><a href="/about">subscribe</a></footer></article></main>`);
  assert(f.summary().article === true && f.summary().articleLength > 0, 'Did not report the blog post as loaded');
  const doc = f.capture();
  assert(doc.title === 'Brute force', 'Wrong title: ' + doc.title);
  const text = JSON.stringify(doc.blocks);
  assert(text.includes('Closing paragraph.') && text.includes('Evidence'), 'Lost post content');
  assert(!text.includes('subscribe') && !text.includes('"Brute force"'), 'Captured the footer or repeated the title');
  f.close();
});
test('A Substack post saves its body and title without subscribe widgets', () => {
  const f = fixture(`${feed}<article><div class="post-header"><h1 class="post-title">Productive friction</h1></div><div class="available-content"><div class="body markup"><p>${paragraph}</p><div class="subscription-widget-wrap"><p>Thanks for reading! Subscribe for free.</p></div><p class="button-wrapper"><a class="button" href="https://example.org/subscribe">Subscribe now</a></p><p>Last paragraph.</p></div></div></article>`, 'https://writer.substack.com/p/productive-friction');
  const doc = f.capture();
  assert(doc.title === 'Productive friction', 'Wrong title: ' + doc.title);
  const text = JSON.stringify(doc.blocks);
  assert(text.includes('Last paragraph.'), 'Lost the post ending');
  assert(!/Subscribe/.test(text), 'Captured a subscribe widget');
  f.close();
});
test('A blog post whose text loads after the page does not count as loaded until it has text', () => {
  const f = fixture(`${feed}<article><h1>Late post</h1><div class="body"></div></article>`);
  assert(f.summary().article === false, 'Counted an empty post body as loaded');
  f.doc.querySelector('.body').innerHTML = `<p>${paragraph}</p>`;
  assert(f.summary().article === true, 'Missed the post body once its text arrived');
  f.close();
});
test('Substack widget rules do not remove text from other blogs', () => {
  const f = fixture(`${feed}<article><h1>Course notes</h1><p>${paragraph}</p><p class="button-wrapper">Download the course notes.</p></article>`);
  assert(JSON.stringify(f.capture().blocks).includes('Download the course notes.'), 'Dropped a paragraph with a Substack class name');
  f.close();
});
test('A blog post at a path shaped like an X post saves as a blog post', () => {
  const f = fixture(`<link rel="alternate" type="application/rss+xml; charset=utf-8" href="/feed"><article><h1>Status report</h1><p>${paragraph}</p></article>`, 'https://example.org/team/status/7');
  const doc = f.capture();
  assert(!doc.error && doc.title === 'Status report', 'Not saved as a blog post: ' + JSON.stringify(doc));
  f.close();
});
test('Moving to another post by its query starts over with the new link', () => {
  const f = fixture(`${feed}<article><h1>A post</h1><p>${paragraph}</p></article>`, 'https://example.org/?p=1');
  f.location.href = 'https://example.org/?p=2'; f.install();
  assert(f.capture().source === 'https://example.org/?p=2', 'Kept the previous post as the source');
  f.close();
});
test('Only text a blog post saves counts toward it having loaded', () => {
  const f = fixture(`${feed}<article><h1>A title long enough to look like text on its own when counted</h1><div class="body"></div><footer>${paragraph}</footer></article>`);
  assert(f.summary().article === false, 'Counted the title and footer as the post body');
  f.close();
});
test('A blog post saves its own body, not an element marked up like an X Article inside it', () => {
  const f = fixture(`${feed}<article><h1>Outer post</h1><p>${paragraph}</p><blockquote data-article-part="body"><p>A quoted excerpt.</p></blockquote></article>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('An article should remain readable') && text.includes('A quoted excerpt.'), 'Saved only part of the post');
  f.close();
});
test('Relative links in a blog post follow its base element', () => {
  const f = fixture(`<base href="https://example.org/archive/">${feed}<article><h1>Linked</h1><p>${paragraph}<a href="further">More</a></p></article>`, 'https://example.org/posts/current');
  assert(JSON.stringify(f.capture().blocks).includes('https://example.org/archive/further'), 'Resolved a relative link against the page instead of its base');
  f.close();
});
test('A blog post shown by a route in its fragment keeps that route as its source', () => {
  const f = fixture(`${feed}<article><h1>Two</h1><p>${paragraph}</p><iframe></iframe></article>`, 'https://example.org/#/one');
  f.location.href = 'https://example.org/#/two';
  const result = f.capture();
  assert(result.source === 'https://example.org/#/two', 'Saved the post under the previous route');
  assert(result.blocks.some(b => b.url === 'https://example.org/#/two') && !JSON.stringify(result.blocks).includes('#/one'), 'Linked an embed to the previous route');
  f.close();
});
test('Notes Xave adds for unloaded embeds do not count as a blog post having loaded', () => {
  const f = fixture(`${feed}<article><h1>Embeds</h1><iframe></iframe><iframe></iframe><iframe></iframe></article>`);
  assert(f.summary().article === false, 'Counted embed notes as the post text');
  f.close();
});
test('A page holding several Substack post bodies is refused', () => {
  const body = title => `<article><h1 class="post-title">${title}</h1><div class="available-content"><div class="body markup"><p>${paragraph}</p></div></div></article>`;
  const f = fixture(feed + body('First') + body('Second'));
  assert(!!f.capture().error, 'Saved one post from a page of several');
  f.close();
});
test('A blog post keeps text inside elements marked up like X posts', () => {
  const f = fixture(`${feed}<article><h1>Wrapped</h1><p>${paragraph}</p><div data-testid="tweet"><p>Text in a wrapper.</p></div></article>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Text in a wrapper.') && !text.includes('Quoted post'), 'Replaced blog text with a quoted-post note');
  f.close();
});
test('A blog index page listing several posts is refused', () => {
  const f = fixture(`${feed}<article><h2>First</h2><p>${paragraph}</p></article><article><h2>Second</h2><p>${paragraph}</p></article>`);
  assert(!!f.capture().error && f.summary().article === false, 'Saved a list of posts as one');
  f.close();
});
// A post page without <article>, shaped like claude.dev's: its title sits in a header above its marked body.
const unwrapped = (type, bodies = 1) => fixture(`${feed}<meta property="og:type" content="${type}"><nav><a href="/">Home</a></nav>`
  + `<div class="hero"><h1>Our PRs doubled</h1><p class="standfirst">How we review.</p></div><aside><a href="#s1">Contents</a></aside>`
  + `<div class="prose"><h2>Earlier this year</h2><p>${paragraph}</p><p>Closing paragraph.</p></div>`.repeat(bodies) + '<footer>© Site</footer>', 'https://example.org/blog/our-prs');
test('A post page without an article element saves its one marked body when the page declares an article', () => {
  const f = unwrapped('article');
  assert(f.summary().article === true, 'Did not report the post as loaded');
  const doc = f.capture();
  assert(doc.title === 'Our PRs doubled', 'Wrong title: ' + doc.title);
  const text = JSON.stringify(doc.blocks);
  assert(doc.blocks.some(b => b.kind === 'heading' && b.text === 'Earlier this year') && text.includes('Closing paragraph.'), 'Lost the post body');
  assert(!/Home|Contents|© Site/.test(text), 'Captured page chrome');
  f.close();
});
test('A page without an article element is refused unless it declares an article and marks one body', () => {
  const website = unwrapped('website');
  assert(!!website.capture().error && website.summary().article === false, 'Saved a page that does not declare an article');
  website.close();
  const twoBodies = unwrapped('article', 2);
  assert(!!twoBodies.capture().error && twoBodies.summary().article === false, 'Saved a page with two post bodies');
  twoBodies.close();
});
test('A paid post without an article element waits when its paywall sits beside its marked body', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><h1>Members post</h1><div class="prose"><p>${paragraph}</p></div>`
    + `<aside class="gh-post-upgrade-cta"><p>This post is for paying subscribers only.</p><a href="#/portal/signup">Subscribe now</a></aside>`, 'https://example.org/blog/members');
  assert(f.summary().paywall === true, 'Missed the paywall beside the post body');
  f.close();
});
test('A page without an article element does not take a marked block in its footer for the post', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><main><h1>Post</h1><p>${paragraph}</p></main><footer><div class="prose"><p>${paragraph}</p></div></footer>`, 'https://example.org/blog/plain');
  assert(!!f.capture().error && f.summary().article === false, 'Saved the footer as the post');
  f.close();
});
test('A paid post without an article element waits when its paywall follows the section holding its body', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><main><section><h1>Members post</h1><div class="prose"><p>${paragraph}</p></div></section>`
    + `<div class="gh-post-upgrade-cta"><p>This post is for paying subscribers only.</p></div></main>`, 'https://example.org/blog/members');
  assert(f.summary().paywall === true, 'Missed the paywall after the section holding the post body');
  f.close();
});
test('A post body without an article element keeps its ending after a marked section inside it', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><h1>Post</h1><div itemprop="articleBody"><div class="entry-content"><p>${paragraph}</p></div><p>The concluding paragraph.</p></div>`, 'https://example.org/blog/nested');
  assert(JSON.stringify(f.capture().blocks).includes('The concluding paragraph.'), 'Dropped the end of the post body');
  f.close();
});
test('A paid post promoted beside the main content is not a paywall on a free post without an article element', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><main><h1>Free post</h1><div class="prose"><p>${paragraph}</p></div></main>`
    + `<aside><div class="post-access-cta">Members only: our next deep dive.</div></aside>`, 'https://example.org/blog/free');
  assert(f.summary().paywall === false, 'Took a sidebar promo for a paywall');
  f.close();
});
test('A paid post without an article element waits when its paywall opens as a dialog outside the main content', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><main><h1>Members post</h1><div class="prose"><p>${paragraph}</p></div></main>`
    + `<dialog class="paywall"><p>Subscribe to keep reading.</p></dialog>`, 'https://example.org/blog/members');
  f.doc.querySelector('dialog').showModal();
  assert(f.summary().paywall === true, 'Missed the paywall dialog');
  f.close();
});
test('A page that answered with an error saves nothing, and only a site check waits for the page it loads next', () => {
  const answered = (f, status, url = f.location.href) => { f.doc.defaultView.performance.getEntriesByType = () => [{responseStatus: status, name: url}]; };
  const missing = fixture(`${feed}<article><h1>Page not found</h1><p>${paragraph}</p></article>`);
  answered(missing, 404);
  assert(/404/.test(missing.capture().error || ''), 'Saved an error page: ' + JSON.stringify(missing.capture()).slice(0, 80));
  missing.close();
  const check = fixture('<p>Checking your browser before you continue.</p>');
  answered(check, 503);
  assert(check.summary().refused === false, 'Gave up on a site check before it loaded the page');
  answered(check, 404);
  assert(check.summary().refused === true, 'Waited on a missing page');
  check.close();
  const shaped = fixture(`${feed}<article><h1>Checking your browser</h1><p>${paragraph}</p></article>`);
  answered(shaped, 503);
  const waiting = shaped.summary();
  assert(waiting.article === false && waiting.paywall === false, 'Took a site check shaped like a post for a loaded post');
  shaped.close();
  const routed = fixture(`${feed}<article><h1>A post</h1><p>${paragraph}</p></article>`, 'https://example.org/blog/a-post');
  answered(routed, 404, 'https://example.org/blog/missing');
  assert(!routed.capture().error, 'Kept the error of the page it routed away from');
  routed.close();
  const trimmed = fixture(`${feed}<article><h1>Service notice</h1><p>${paragraph}</p></article>`, 'https://example.org/check');
  answered(trimmed, 404, 'https://example.org/check/?utm_source=share');
  assert(/404/.test(trimmed.capture().error || ''), 'Lost the error once the page trimmed its address');
  answered(trimmed, 503, 'https://example.org/check/?utm_source=share');
  assert(trimmed.summary().article === false, 'Took a site check that trimmed its address for a loaded post');
  trimmed.close();
});
test('A footer that is itself a members prompt is not a paywall on a free post without an article element', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><h1>Free post</h1><div class="prose"><p>${paragraph}</p></div>`
    + `<footer class="post-access-cta">Become a member for more posts.</footer>`, 'https://example.org/blog/free');
  assert(f.summary().paywall === false, 'Took the footer prompt for a paywall');
  f.close();
});
test('A Substack post without an article element looks for its paywall only beside its body', () => {
  const f = fixture(`${feed}<h1 class="post-title">Free post</h1><div class="available-content"><div class="body markup"><p>${paragraph}</p></div></div>`
    + `<div class="post-access-cta">Become a paid member of another publication.</div>`, 'https://example.substack.com/p/free');
  assert(f.summary().paywall === false, 'Took a promotion elsewhere on the page for the paywall');
  f.close();
});
test('A members prompt in the footer of a page without an article element is not a paywall', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><h1>Free post</h1><div class="prose"><p>${paragraph}</p></div>`
    + `<footer><div class="post-access-cta">Become a member for more posts.</div></footer>`, 'https://example.org/blog/free');
  assert(f.summary().paywall === false, 'Took the footer prompt for a paywall');
  f.close();
});
test('A Tailwind .prose block inside an article does not cut off the article after it', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><div class="prose"><p>${paragraph}</p></div><p>The rest of the post.</p></article>`);
  assert(JSON.stringify(f.capture().blocks).includes('The rest of the post.'), 'Dropped the article after its .prose block');
  f.close();
});
test('A blog post keeps what comes before its body but drops the subscribe line and related posts after it', () => {
  const f = fixture(`${feed}<article><header><h1>Body</h1><p class="lede">A short lede.</p></header><div class="post-body"><section><p>${paragraph}</p><p>Last real paragraph.</p></section></div><hr><p>If you liked this post, consider <a href="https://example.org/newsletter">subscribing</a>.</p><p>Here's a preview of a related post.</p><blockquote><p>Another post entirely.</p></blockquote></article>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('A short lede.') && text.includes('Last real paragraph.'), 'Lost part of the post');
  assert(!text.includes('subscribing') && !text.includes('Another post entirely'), 'Kept what the site adds after the post');
  f.close();
});
test('A blog post keeps endnotes after its body and ignores a hidden or empty body element', () => {
  const f = fixture(`${feed}<article><h1>Notes</h1><div class="post-content" hidden></div><div class="post-content"></div><div class="entry-content"><p>${paragraph}</p></div><section role="doc-endnotes"><ol><li>The first endnote.</li></ol></section><p>Related posts</p></article>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('An article should remain readable') && text.includes('The first endnote.'), 'Dropped the post or its endnotes');
  assert(!text.includes('Related posts'), 'Kept what follows the body');
  f.close();
  const wrapped = fixture(`${feed}<article><h1>Wrapped notes</h1><div class="post-body"><p>${paragraph}</p></div>Bare trailing text.<div><section class="footnotes"><p>A wrapped endnote.</p></section><p>Share this post</p></div></article>`);
  const kept = JSON.stringify(wrapped.capture().blocks);
  assert(kept.includes('A wrapped endnote.'), 'Dropped endnotes inside a wrapper');
  assert(!kept.includes('Bare trailing text.') && !kept.includes('Share this post'), 'Kept text after the body');
  wrapped.close();
  const placeholder = fixture(`${feed}<article><h1>Placeholder</h1><div aria-hidden="true"><div class="post-content">Loading</div></div><p>${paragraph}</p></article>`);
  assert(JSON.stringify(placeholder.capture().blocks).includes('An article should remain readable'), 'Took a hidden placeholder as the post body');
  placeholder.close();
});
test('A blog post drops a closing linked subscribe paragraph and signup widgets but keeps other mentions', () => {
  const f = fixture(`${feed}<article><h1>Ending</h1><p>${paragraph}</p><p>I finally unsubscribed from every list.</p><div class="kg-signup-card"><p>Join the list below.</p></div><p><a href="https://example.org/newsletter">Subscribe to my weekly newsletter</a> to get posts like this.</p></article>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('I finally unsubscribed from every list.'), 'Dropped a paragraph that only mentions subscribing');
  assert(!text.includes('weekly newsletter') && !text.includes('Join the list'), 'Kept the subscribe ending or the signup card');
  f.close();
  const ending = fixture(`${feed}<article><h1>Revenue</h1><p>${paragraph}</p><p>Subscriber revenue doubled, according to <a href="https://example.org/report">the annual report</a>.</p></article>`);
  assert(JSON.stringify(ending.capture().blocks).includes('Subscriber revenue doubled'), 'Dropped a closing paragraph whose link is not about subscribing');
  ending.close();
  const growth = fixture(`${feed}<article><h1>Forecast</h1><p>${paragraph}</p><p>Our forecast depends on <a href="/report">subscriber growth</a> in December.</p></article>`);
  assert(JSON.stringify(growth.capture().blocks).includes('Our forecast depends on'), 'Dropped a closing paragraph linking to subscriber figures');
  growth.close();
  const api = fixture(`${feed}<article><h1>Push</h1><p>${paragraph}</p><p>Call <a href="https://developer.mozilla.org/"><code>PushManager.subscribe()</code></a> after a click.</p></article>`);
  assert(JSON.stringify(api.capture().blocks).includes('after a click'), 'Dropped a closing paragraph linking to an API');
  api.close();
});
test('A paid post shows that only its free part loaded and asks for sign-in when that part is too short', () => {
  const free = fixture(`${feed}<article><h1>Free part</h1><p>${paragraph}</p><aside class="gh-post-upgrade-cta"><p>This post is for paying subscribers only.</p></aside></article>`);
  const summary = free.summary();
  assert(summary.paywall === true && summary.article === true, 'Did not report the paywall: ' + JSON.stringify(summary));
  assert(!JSON.stringify(free.capture().blocks).includes('paying subscribers'), 'Saved the paywall notice');
  free.close();
  const locked = fixture(`${feed}<article><h1 class="post-title">Locked</h1><div class="available-content"><div class="body markup"><p>One line.</p></div></div><div class="paywall" data-testid="paywall"><h2>This post is for paid subscribers</h2></div></article>`);
  assert(/Sign in/.test(locked.capture().error || ''), 'Did not ask for sign-in: ' + JSON.stringify(locked.capture()));
  locked.close();
  const open = fixture(`${feed}<article><h1>Open</h1><p>${paragraph}</p><div class="paywall" hidden>Subscribe</div><div class="paywall"></div></article><aside><div class="post-access-cta">Members get more</div></aside>`);
  assert(open.summary().paywall === false, 'Reported a paywall on a free post');
  const gate = open.doc.createElement('div');
  gate.className = 'gh-post-upgrade-cta'; gate.textContent = 'Members only from here'; gate.style.opacity = '0'; gate.setAttribute('aria-hidden', 'true');
  open.doc.querySelector('article').append(gate);
  assert(open.summary().paywall === false, 'Reported a faded-out gate as a paywall');
  gate.style.opacity = '1'; gate.removeAttribute('aria-hidden');
  assert(open.summary().paywall === true, 'Missed the gate once it showed');
  open.close();
});
test('A loaded page without a feed or with several posts reports that capture will refuse it', () => {
  const plain = fixture(`<article><h1>No feed</h1><p>${paragraph}</p></article>`);
  assert(plain.summary().refused === true, 'Did not report a page without a feed');
  Object.defineProperty(plain.doc, 'readyState', {value: 'interactive'});
  assert(plain.summary().refused === false, 'Refused a page that was still loading');
  plain.close();
  const index = fixture(`${feed}<article><p>${paragraph}</p></article><article><p>${paragraph}</p></article>`);
  assert(index.summary().refused === true, 'Did not report a list of posts');
  index.close();
  const blog = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p></article>`);
  assert(blog.summary().refused === false, 'Reported a blog post as refused');
  blog.close();
  const shell = fixture(`${feed}<main>Loading…</main>`);
  assert(shell.summary().refused === false, 'Refused a page with a feed before its post rendered');
  shell.doc.querySelector('main').innerHTML = `<article><h1>Late</h1><p>${paragraph}</p></article>`;
  assert(shell.summary().article === true, 'Missed the post once it rendered');
  shell.close();
  const x = fixture('<main><h1>Home</h1></main>', 'https://x.com/home');
  assert(x.summary().refused === false, 'Reported an X page as refused');
  x.close();
});
test('X retains exact snowflake IDs and excludes replies by other authors', () => {
  const f = fixture(post('alice', reply, 'Second post') + post('bob', '20000000000000000003', 'Unrelated reply') + post('alice', root, 'First post'), `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@alice · 2 posts', 'Wrong post count');
  const texts = doc.blocks.filter(b => b.kind === 'text').map(b => b.text);
  assert(texts.join('|') === 'First post|Second post', 'Wrong author or precision/order loss');
  f.close();
});
test('Loading status reports X Articles, loaded posts, and pages that are not posts', () => {
  const thread = fixture(post('alice', root, 'First post') + post('alice', reply, 'Second post') + post('bob', '20000000000000000003', 'Reply'), `https://x.com/alice/status/${root}`);
  thread.doc.defaultView.frameElement.style.height = '1000px';
  const t = thread.summary();
  assert(!t.article && t.status && t.posts === 2 && t.linked && t.articleLength === 0 && !t.refused && !t.paywall && !t.below, 'Wrong thread status: ' + JSON.stringify(t)); thread.close();
  const article = fixture(`<article data-testid="twitterArticleReadView"><p>${paragraph}</p></article>`, `https://x.com/alice/status/${root}`);
  assert(article.summary().article === true, 'Did not recognize an X Article'); article.close();
  const profile = fixture(post('alice', root, 'Pinned post'), 'https://x.com/alice');
  const p = profile.summary();
  assert(!p.article && !p.status && p.posts === 0 && !p.linked && p.articleLength === 0 && !p.refused && !p.paywall && !p.below, 'Treated a profile as a post: ' + JSON.stringify(p)); profile.close();
});
test('Loading status says when the last loaded post runs past the screen', () => {
  const f = fixture(post('alice', root, '<div style="height:600px">A long post</div>'), `https://x.com/alice/status/${root}`);
  const frame = f.doc.defaultView.frameElement;
  frame.style.height = '300px';
  assert(f.summary().below === true, 'Missed a post running past the screen');
  frame.style.height = '1000px';
  assert(f.summary().below === false, 'Counted a post that fits as running past the screen'); f.close();
});
test('Loading status says when the linked post has loaded and how much Article text there is', () => {
  const f = fixture(post('alice', reply, 'A later post'), `https://x.com/alice/status/${root}`);
  assert(f.summary().linked === false, 'Counted another post as the linked one');
  f.doc.body.insertAdjacentHTML('afterbegin', post('alice', root, 'The linked post'));
  assert(f.summary().linked === true, 'Missed the linked post'); f.close();
  const article = fixture(`<article data-testid="twitterArticleReadView"><p>Short opening.</p></article>`, `https://x.com/alice/status/${root}`);
  assert(article.summary().articleLength === 'Short opening.'.length, 'Wrong Article length: ' + article.summary().articleLength);
  article.doc.querySelector('p').insertAdjacentHTML('afterend', '<p>More text.</p>');
  assert(article.summary().articleLength > 'Short opening.'.length, 'Article length did not grow as text loaded'); article.close();
});
test('X refuses capture when the linked post has not loaded', () => {
  const f = fixture(post('alice', reply, 'Only a reply'), `https://x.com/alice/status/${root}`);
  assert(!!f.capture().error, 'Accepted a thread without its focal post'); f.close();
});
test('X i/web share links infer the author from the linked post', () => {
  const f = fixture(post('alice', root, 'Shared post') + post('alice', reply, 'Reply'), `https://x.com/i/web/status/${root}`);
  assert(f.capture().title === '@alice · 2 posts', 'Could not resolve shared status URL'); f.close();
});
test('X accumulates virtualized posts and replaces expanded text without duplicates', () => {
  const f = fixture(post('alice', root, 'Truncated'), `https://x.com/alice/status/${root}`);
  f.doc.body.innerHTML = post('alice', root, 'Expanded full post'); f.capture();
  f.doc.body.innerHTML = post('alice', reply, 'Newly loaded reply');
  const doc = f.capture();
  assert(doc.title === '@alice · 2 posts', 'Lost virtualized root or duplicated post');
  assert(doc.blocks.some(b => b.text === 'Expanded full post'), 'Expansion was not retained'); f.close();
});
test('A collapsed re-render never replaces an expanded post', () => {
  const f = fixture(post('alice', root, 'All of the already expanded content'), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.querySelector('[data-testid="tweetText"]').textContent = 'All of…';
  f.summary();
  const texts = f.capture().blocks.filter(b => b.kind === 'text').map(b => b.text);
  assert(texts.includes('All of the already expanded content'), 'Collapsed re-render replaced the expanded post');
  assert(!texts.includes('All of…'), 'Kept the collapsed text'); f.close();
});
test('A quoted post that loads after the post collapses does not replace the expanded text', () => {
  const f = fixture(post('alice', root, 'All of the already expanded content'), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.querySelector('[data-testid="tweetText"]').textContent = 'All of…';
  f.doc.querySelector('article').insertAdjacentHTML('beforeend', '<div data-testid="quoteTweet"><div data-testid="tweetText">Quoted words</div></div>');
  f.summary();
  const blocks = f.capture().blocks;
  assert(blocks.some(b => b.kind === 'text' && b.text === 'All of the already expanded content'), 'Collapsed text replaced the expanded text: ' + JSON.stringify(blocks));
  assert(blocks.some(b => b.text === '[Quoted post — see original]'), 'Lost the quoted post note: ' + JSON.stringify(blocks)); f.close();
});
test('A photo that loads after the post collapses is kept with the expanded text', () => {
  const f = fixture(post('alice', root, 'All of the already expanded content'), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.querySelector('[data-testid="tweetText"]').textContent = 'All of…';
  f.doc.querySelector('article').insertAdjacentHTML('beforeend', '<div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/late.jpg" alt="A late photo"></div>');
  f.summary();
  const blocks = f.capture().blocks;
  assert(blocks.some(b => b.kind === 'text' && b.text === 'All of the already expanded content'), 'Lost the expanded text: ' + JSON.stringify(blocks));
  assert(blocks.some(b => b.kind === 'image' && b.url === 'https://pbs.twimg.com/media/late.jpg'), 'Lost the late photo: ' + JSON.stringify(blocks)); f.close();
});
test('Navigating to another post resets the collector', () => {
  const f = fixture(post('alice', root, 'First thread'), `https://x.com/alice/status/${root}`);
  f.location.href = `https://x.com/bob/status/${reply}`;
  f.doc.body.innerHTML = post('bob', reply, 'Different thread'); f.install();
  const doc = f.capture();
  assert(doc.title === '@bob · 1 post' && !JSON.stringify(doc).includes('First thread'), 'Leaked posts between threads'); f.close();
});
test('A new post collects nothing until X replaces the previous post on the page', () => {
  const f = fixture(post('alice', root, 'Post A'), `https://x.com/alice/status/${root}`);
  f.summary();
  f.location.href = `https://x.com/alice/status/${reply}`; f.install(); f.summary();
  f.doc.body.innerHTML = post('alice', reply, 'Post B');
  const doc = f.capture();
  assert(doc.title === '@alice · 1 post' && !JSON.stringify(doc).includes('Post A'), 'Kept the previous post from before X rendered the new one'); f.close();
});
test('A link to the new post inside the previous post does not count as the new post loading', () => {
  const f = fixture(post('alice', root, `Post A, see <a href="/alice/status/${reply}">this</a>`), `https://x.com/alice/status/${root}`);
  f.summary();
  f.location.href = `https://x.com/alice/status/${reply}`; f.install(); f.summary();
  f.doc.body.innerHTML = post('alice', reply, 'Post B');
  const doc = f.capture();
  assert(doc.title === '@alice · 1 post' && !JSON.stringify(doc).includes('Post A'), 'A text link unlocked collection of the previous post'); f.close();
});
test('Re-injecting on the same post keeps posts X has scrolled away', () => {
  const f = fixture(post('alice', root, 'First post') + post('alice', reply, 'Second post'), `https://x.com/alice/status/${root}`);
  f.summary();
  f.location.href = `https://x.com/alice/status/${root}/photo/1?s=20`;
  f.doc.body.innerHTML = post('alice', reply, 'Second post'); f.install();
  assert(f.capture().title === '@alice · 2 posts', 'Lost posts when the URL changed on the same post'); f.close();
});
test('A shared i/web link keeps its collector when X rewrites it to the author path', () => {
  const f = fixture(post('alice', root, 'Shared post'), `https://x.com/i/web/status/${root}`);
  f.summary();
  f.location.href = `https://x.com/alice/status/${root}`;
  f.doc.body.innerHTML = ''; f.install();
  assert(f.summary().posts === 1 && !f.capture().error, 'Reset or refused the same post after a URL rewrite'); f.close();
});
test('A loaded image keeps its pixel size, so the reader can hold its space, and one still loading has none', () => {
  const photos = `<div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/loaded.jpg" alt="Loaded"></div><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/loading.jpg" alt="Loading"></div>`;
  const f = fixture(post('alice', root, 'Two photos' + photos), `https://x.com/alice/status/${root}`);
  const loaded = f.doc.querySelector('img[alt="Loaded"]');
  Object.defineProperty(loaded, 'naturalWidth', {value: 1200});
  Object.defineProperty(loaded, 'naturalHeight', {value: 800});
  const images = f.capture().blocks.filter(b => b.kind === 'image');
  const shown = images.find(b => b.text === 'Loaded'), pending = images.find(b => b.text === 'Loading');
  assert(shown && shown.width === 1200 && shown.height === 800, 'Lost the loaded size: ' + JSON.stringify(images));
  assert(pending && !('width' in pending) && !('height' in pending), 'Gave a loading image a size: ' + JSON.stringify(images));
  f.close();
});
test('X preserves image-only posts in a thread', () => {
  const photo = `<article data-testid="tweet"><a href="https://x.com/alice/status/${reply}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/test.jpg" alt="A diagram"></div></article>`;
  const f = fixture(post('alice', root, 'Thread introduction') + photo, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@alice · 2 posts', 'Dropped an image-only reply');
  assert(doc.blocks.some(b => b.kind === 'image' && b.text === 'A diagram'), 'Lost the reply image'); f.close();
});
test('X does not attribute quoted text or images to the posting author', () => {
  const quote = `<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time>Today</time></a><div data-testid="quoteTweet"><div data-testid="tweetText">Someone else said this</div><div data-testid="tweetPhoto"><img src="https://example.org/quote.jpg"></div></div></article>`;
  const f = fixture(quote, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(!JSON.stringify(doc.blocks).includes('Someone else said this'), 'Misattributed quoted text');
  assert(!doc.blocks.some(b => b.kind === 'image'), 'Captured quoted image');
  assert(doc.blocks.some(b => b.text.includes('Quoted post')), 'Missing quote placeholder'); f.close();
});
test('A quote without its own timestamp link stays unlinked', () => {
  const f = fixture(`<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Look</div><div data-testid="quoteTweet"><div data-testid="tweetText">See <a href="/carol/status/789">this</a></div></div></article>`, `https://x.com/alice/status/${root}`);
  const placeholder = f.capture().blocks.find(b => b.text === '[Quoted post — see original]');
  assert(placeholder && !placeholder.url, 'Linked the quote to a post mentioned in its text: ' + JSON.stringify(placeholder)); f.close();
});
test('A quoted post placeholder links to the quoted post', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Look at this</div><div data-testid="quoteTweet"><a href="/bob/status/30000000000000000003"><time datetime="2026-10-19">Yesterday</time></a><div data-testid="tweetText">Quoted words</div></div></article>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  const placeholder = doc.blocks.find(b => b.text === '[Quoted post — see original]');
  assert(placeholder && placeholder.url === 'https://x.com/bob/status/30000000000000000003', 'Placeholder is not linked: ' + JSON.stringify(placeholder));
  assert(!doc.blocks.some(b => b.text.includes('Quoted words')), 'Captured quoted text'); f.close();
});
test('Embedded posts inside an X Article become a linked note', () => {
  const f = xArticle('Embedded post', `<p>${paragraph}</p><article data-testid="tweet"><a href="/bob/status/30000000000000000003"><time datetime="2026-10-19">Yesterday</time></a><div data-testid="tweetText">BOB_EMBEDDED_POST</div></article>`);
  const doc = f.capture();
  assert(!doc.blocks.some(b => b.text.includes('BOB_EMBEDDED_POST')), 'Captured the embedded post text');
  const note = doc.blocks.find(b => b.text === '[Quoted post — see original]');
  assert(note && note.url === 'https://x.com/bob/status/30000000000000000003', 'Embedded post is not linked: ' + JSON.stringify(note)); f.close();
});
test('Article GIFs keep their clip, videos keep a linked poster frame, and other embeds link to the original', () => {
  const f = xArticle('Media', `<p>${paragraph}</p>`
    + '<figure><video src="https://video.twimg.com/tweet_video/LOOP.mp4" poster="https://pbs.twimg.com/tweet_video_thumb/LOOP.jpg"></video></figure>'
    + '<video src="blob:https://x.com/1234" poster="https://pbs.twimg.com/amplify_video_thumb/9/img/FRAME.jpg"></video>'
    + '<iframe src="https://www.youtube.com/embed/abc"></iframe>');
  const doc = f.capture();
  const media = doc.blocks.filter(b => b.kind === 'image' || b.text.includes('not saved offline'));
  const original = `https://x.com/alice/status/${root}`;
  assert(JSON.stringify(media) === JSON.stringify([
    {kind: 'image', url: 'https://pbs.twimg.com/tweet_video_thumb/LOOP.jpg', text: 'GIF', video: 'https://video.twimg.com/tweet_video/LOOP.mp4'},
    {kind: 'image', url: 'https://pbs.twimg.com/amplify_video_thumb/9/img/FRAME.jpg', text: 'Video not saved offline — see original', link: original},
    {kind: 'text', text: '[Embedded media not saved offline — see original]', url: original},
  ]), 'Wrong media blocks: ' + JSON.stringify(media)); f.close();
});
test('A post video keeps a poster frame linked to its post, or a linked note without one', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Watch</div>`
    + '<video src="blob:https://x.com/1" poster="https://pbs.twimg.com/media/FRAME.jpg"></video><video src="blob:https://x.com/2"></video></article>', `https://x.com/alice/status/${root}`);
  const blocks = f.capture().blocks;
  const original = `https://x.com/alice/status/${root}`;
  assert(blocks.some(b => b.kind === 'image' && b.url === 'https://pbs.twimg.com/media/FRAME.jpg' && b.link === original && !b.video), 'Poster frame missing or unlinked: ' + JSON.stringify(blocks));
  assert(blocks.some(b => b.text === '[Video not saved offline — see original]' && b.url === original), 'Video note missing or unlinked: ' + JSON.stringify(blocks)); f.close();
});
test('Links inside a post keep their destinations', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">See <a href="https://t.co/abc">example.com/research…</a> for <a href="/hashtag/x">#x</a> details</div></article>`, `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text' && b.text.startsWith('See'));
  assertRuns(block.runs, [{text: 'See '}, {text: 'example.com/research…', url: 'https://t.co/abc'}, {text: ' for '}, {text: '#x', url: 'https://x.com/hashtag/x'}, {text: ' details'}]); f.close();
  const plain = fixture(post('alice', root, 'Plain'), `https://x.com/alice/status/${root}`);
  assert(!('runs' in plain.capture().blocks.find(b => b.text === 'Plain')), 'Plain post gained runs'); plain.close();
});
// X drops a link from the end of a post's text and shows it as a card.
const card = (url, extra = '') => `<a href="${url}"${extra}><div><img src="https://pbs.twimg.com/card_img/1.jpg"></div><div><div>example.com</div><div>Why links matter</div><div>A longer description of the page…</div></div></a>`;
test('A post whose link shows as a card keeps the card as a link to the page', () => {
  const anonymous = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap">First post</div><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">4:07 PM</a></article>`
    + `<article><div>${card('https://t.co/card1')}</div><a href="https://m.x.com/alice/status/${reply}?launch_app_store=true&ct=engagement_view_post">4:08 PM</a></article></main>`, `https://x.com/alice/status/${reply}`);
  const doc = anonymous.capture();
  assert(doc.title === '@alice · 2 posts', 'Lost the post that has only a card: ' + JSON.stringify(doc));
  const linked = doc.blocks.filter(b => b.runs?.some(r => r.url === 'https://t.co/card1'));
  assert(linked.length === 1, 'Card not kept once: ' + JSON.stringify(doc.blocks));
  assertRuns(linked[0].runs, [{text: 'example.com · Why links matter', url: 'https://t.co/card1'}]);
  anonymous.close();
  const signedIn = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a>`
    + `<div data-testid="tweetText">Worth reading <a href="https://x.com/bob">@bob</a></div><div data-testid="card.wrapper"><a href="https://t.co/card2" aria-label="example.com Why links matter"><img src="https://pbs.twimg.com/card_img/2.jpg"></a>${card('https://t.co/card2')}</div></article>`, `https://x.com/alice/status/${root}`);
  const blocks = signedIn.capture().blocks;
  assert(blocks[0].text === 'Worth reading @bob', 'Card leaked into the post text: ' + blocks[0].text);
  assertRuns(blocks[1].runs, [{text: 'example.com · Why links matter', url: 'https://t.co/card2'}]);
  assert(blocks.filter(b => b.runs?.some(r => r.url === 'https://t.co/card2')).length === 1, 'Card saved twice');
  signedIn.close();
});
test('A large link card is named by its title, not the line naming its site', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap">We wrote it up.</div><a href="https://t.co/card4"><div><img src="https://pbs.twimg.com/card_img/4.jpg"></div><div><div dir="auto">Our PRs doubled / example Blog</div></div></a>`
    + `<a href="https://t.co/card4"><div>From example.com</div></a><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">4:08 PM</a></article></main>`, `https://x.com/alice/status/${root}`);
  const linked = f.capture().blocks.filter(b => b.runs?.some(r => r.url === 'https://t.co/card4'));
  assert(linked.length === 1, 'Card not kept once: ' + JSON.stringify(linked));
  assertRuns(linked[0].runs, [{text: 'Our PRs doubled / example Blog', url: 'https://t.co/card4'}]);
  f.close();
});
test('A post whose card has only images keeps the card, named by an image', () => {
  const f = fixture(`<main><article><a href="https://t.co/card5"><img src="https://pbs.twimg.com/card_img/5s.jpg"></a><a href="https://t.co/card5"><div><img alt="Chart of results" src="https://pbs.twimg.com/card_img/5.jpg"></div></a>`
    + `<a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">4:08 PM</a></article></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(!doc.error, 'Refused a post with only an image card: ' + doc.error);
  assertRuns(doc.blocks.find(b => b.runs)?.runs, [{text: 'Chart of results', url: 'https://t.co/card5'}]);
  f.close();
});
test('A card with an unlabeled image and a site line is named by the site line, not the link', () => {
  const f = fixture(`<main><article><a href="https://t.co/card6"><div><img src="https://pbs.twimg.com/card_img/6.jpg"></div></a><a href="https://t.co/card6"><div>From example.com</div></a>`
    + `<a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">4:08 PM</a></article></main>`, `https://x.com/alice/status/${root}`);
  assertRuns(f.capture().blocks.find(b => b.runs)?.runs, [{text: 'From example.com', url: 'https://t.co/card6'}]);
  f.close();
});
test('A bookmark with only a link card is listed by the card', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time>Today</time></a><div data-testid="card.wrapper">${card('https://t.co/card3')}</div></article>`, 'https://x.com/i/bookmarks');
  const listed = JSON.parse(f.doc.defaultView.__xaveCollector.bookmarks());
  assert(listed[0]?.text === 'example.com · Why links matter', 'Wrong bookmark text: ' + JSON.stringify(listed));
  f.close();
});
test('Emoji images in a post keep their alt text in its text', () => {
  const emoji = '<img alt="❤️" src="https://abs-0.twimg.com/emoji/v2/svg/2764.svg">';
  const f = fixture(post('alice', root, `I ${emoji} this`), `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text');
  assert(block && block.text === 'I ❤️ this', 'Lost the emoji: ' + JSON.stringify(block)); f.close();
});
test('A post whose only content is an emoji image is still captured', () => {
  const emoji = '<img alt="❤️" src="https://abs-0.twimg.com/emoji/v2/svg/2764.svg">';
  const f = fixture(post('alice', root, emoji), `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.blocks && doc.blocks.some(b => b.kind === 'text' && b.text === '❤️'), 'Dropped an emoji-only post: ' + JSON.stringify(doc)); f.close();
});
test('Line breaks in a post with a link survive', () => {
  const f = fixture(`<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText" style="white-space:pre-wrap">First line\n\nRead <a href="https://t.co/abc">this</a></div></article>`, `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text');
  assertRuns(block.runs, [{text: 'First line\n\nRead '}, {text: 'this', url: 'https://t.co/abc'}]); f.close();
});
test('A block inside a post with a link starts a new line, and plain text stays one run', () => {
  const f = fixture(`<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText"><span>Line one</span><div><span>Line </span><span>two </span><a href="https://t.co/abc">a.co</a></div></div></article>`, `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text');
  assertRuns(block.runs, [{text: 'Line one\nLine two '}, {text: 'a.co', url: 'https://t.co/abc'}]); f.close();
});
test('Text after a block inside a linked post starts its own line', () => {
  const f = fixture(`<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Before<div>Middle</div>After <a href="https://t.co/a">link</a></div></article>`, `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text');
  assertRuns(block.runs, [{text: 'Before\nMiddle\nAfter '}, {text: 'link', url: 'https://t.co/a'}]); f.close();
});
test('Unsafe links inside a post stay plain text', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Try <a href="https://t.co/abc">this</a> or <a href="javascript:alert(1)">that</a></div></article>`, `https://x.com/alice/status/${root}`);
  const block = f.capture().blocks.find(b => b.kind === 'text' && b.text.startsWith('Try'));
  assertRuns(block.runs, [{text: 'Try '}, {text: 'this', url: 'https://t.co/abc'}, {text: ' or that'}]); f.close();
});
test('Anonymous X articles preserve the public post and photo without test IDs', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap">Public post text</div><a href="/alice/status/${root}/photo/1"><img src="https://pbs.twimg.com/media/photo.webp"></a><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">Today</a><div data-engagement-action="like">123 likes</div></article></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@alice · 1 post', 'Anonymous post not recognized');
  assert(doc.blocks.some(b => b.text === 'Public post text'), 'Missing public text');
  assert(doc.blocks.some(b => b.kind === 'image'), 'Missing public photo');
  assert(!JSON.stringify(doc.blocks).includes('123 likes'), 'Captured engagement UI');
  assert(doc.blocks.some(b => b.url === `https://x.com/alice/status/${root}`), 'Original link is not canonical'); f.close();
});
test('Anonymous X refuses an article without a post identity', () => {
  const f = fixture('<article><div dir="auto" class="whitespace-pre-wrap">Unidentified post</div></article>', `https://x.com/alice/status/${root}`);
  assert(!!f.capture().error, 'Captured unidentified content'); f.close();
});
test('Anonymous X status pages capture an inline X Article instead of its empty post text', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap"></div><div><div data-article-part="cover"><img src="https://pbs.twimg.com/media/cover.jpg"></div><h1 data-article-part="title">What is a harness?</h1><div data-article-part="byline">6 min read</div><div data-article-part="body"><style>.x{}</style><div style="display:contents"><p>${paragraph}</p><h3>Humans use interfaces</h3><ul><li value="1">First point</li></ul></div></div></div><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">7:16 PM · Oct 22, 2026</a><div data-engagement-action="like">4.1K</div></article></main>`, `https://x.com/alice/status/${root}`);
  assert(f.summary().article === true, 'Did not recognize the inline X Article');
  const doc = f.capture();
  assert(doc.title === 'What is a harness?', 'Wrong title: ' + doc.title);
  assert(doc.blocks.find(b => b.kind === 'image')?.url === 'https://pbs.twimg.com/media/cover.jpg', 'Lost the Article cover');
  assert(doc.blocks.some(b => b.kind === 'heading' && b.text === 'Humans use interfaces'), 'Lost the article heading');
  assert(doc.blocks.some(b => b.kind === 'listItem' && b.text === 'First point'), 'Lost the article list');
  assert(!/6 min read|4\.1K|\.x\{\}/.test(JSON.stringify(doc.blocks)), 'Captured page chrome'); f.close();
});
test('X refuses a post with no readable text or images instead of saving only its timestamp', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap"></div><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">7:16 PM · Oct 22, 2026</a></article></main>`, `https://x.com/alice/status/${root}`);
  assert(f.summary().posts === 0, 'Counted an empty post as loaded');
  assert(!!f.capture().error, 'Saved a capture with no content'); f.close();
});

test('Inline text, emphasis, and links stay in one paragraph in DIV-based articles', () => {
  const f = xArticle('Rich text', `<p>${paragraph}</p><div>Read <strong>this important</strong> sentence with <a href="/reference">a reference</a> here.</div>`);
  const doc = f.capture();
  const block = doc.blocks.find(b => b.text === 'Read this important sentence with a reference here.');
  assert(!!block, 'Split one sentence into separate paragraphs');
  assert(block.runs.some(r => r.bold && r.text === 'this important'), 'Lost emphasis');
  assert(block.runs.some(r => r.url === 'https://x.com/reference'), 'Lost or failed to resolve the inline link');
  f.close();
});
test('Excluded descendants inside paragraphs never leak into saved text', () => {
  const f = xArticle('Clean article', `<p>${paragraph}<span aria-hidden="true">HIDDEN_CONTROL</span><button>AD_CONTROL</button><span hidden>HIDDEN_ELEMENT</span><span style="display:none">CSS_HIDDEN</span> Visible ending.</p>`);
  const text = JSON.stringify(f.capture().blocks);
  assert(!/HIDDEN_CONTROL|AD_CONTROL|HIDDEN_ELEMENT|CSS_HIDDEN/.test(text), 'Captured excluded paragraph descendants');
  assert(text.includes('Visible ending.'), 'Removed readable content'); f.close();
});
test('Numbered and nested lists, heading levels, quotes, and code indentation survive', () => {
  const f = xArticle('Structure', `<p>${paragraph}</p><h2>Section</h2><h3>Detail</h3><ol start="3"><li>First step<ul><li>Nested point</li></ul></li><li value="7">Second step</li></ol><blockquote>A useful quote.</blockquote><pre>  indented\n    further</pre>`);
  const blocks = f.capture().blocks;
  assert(blocks.some(b => b.kind === 'heading' && b.level === 3 && b.text === 'Detail'), 'Lost heading hierarchy');
  assert(blocks.some(b => b.kind === 'listItem' && b.marker === '3.' && b.text === 'First step'), 'Lost ordered list start');
  assert(blocks.some(b => b.kind === 'listItem' && b.marker === '7.'), 'Lost list value');
  assert(blocks.some(b => b.kind === 'listItem' && b.depth === 2 && b.text === 'Nested point'), 'Lost nested list');
  assert(blocks.some(b => b.kind === 'quote' && b.text === 'A useful quote.'), 'Lost quote');
  assert(blocks.some(b => b.kind === 'code' && b.text.startsWith('  indented')), 'Trimmed code indentation'); f.close();
});
test('An X Article body wrapped in its own article element is still captured', () => {
  const f = fixture(`<main><article data-testid="twitterArticleReadView"><div data-testid="twitter-article-title">Wrapped</div><article><div data-testid="twitterArticleRichTextView"><p>${paragraph}</p></div></article></article></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.blocks && doc.blocks.some(b => b.kind === 'text' && b.text === paragraph.trim()), 'Lost the wrapped body: ' + JSON.stringify(doc).slice(0, 300)); f.close();
});
test('An Article cover inside the body is saved once', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap"></div><h1 data-article-part="title">Cover inside</h1><div data-article-part="body"><div data-article-part="cover"><img width="400" height="200" src="https://pbs.twimg.com/media/cover.jpg"></div><p>${paragraph}</p></div></article></main>`, `https://x.com/alice/status/${root}`);
  const covers = f.capture().blocks.filter(b => b.kind === 'image' && b.url === 'https://pbs.twimg.com/media/cover.jpg');
  assert(covers.length === 1, 'Cover saved ' + covers.length + ' times'); f.close();
});
test('Emoji images inside an X Article paragraph do not split it', () => {
  const f = xArticle('Emoji article', `<p>${paragraph}I <img alt="❤️" src="https://abs-0.twimg.com/emoji/v2/svg/2764.svg"> this.</p>`);
  const blocks = f.capture().blocks.filter(b => b.text.endsWith('I ❤️ this.'));
  assert(blocks.length === 1, 'Split the paragraph around an emoji: ' + JSON.stringify(blocks)); f.close();
});
test('A list item with several paragraphs stays one item', () => {
  const f = xArticle('List paragraphs', `<p>${paragraph}</p><ol start="3"><li><p>Intro</p><p>Continuation</p></li><li>Next</li></ol>`);
  const items = f.capture().blocks.filter(b => b.kind === 'listItem');
  assert(items.length === 2 && items[0].marker === '3.' && items[1].marker === '4.', 'Wrong list items: ' + JSON.stringify(items));
  assert(items[0].text === 'Intro\n\nContinuation', 'Split one list item: ' + JSON.stringify(items[0].text)); f.close();
});
test('Inline code keeps its spaces', () => {
  const f = xArticle('Inline code', `<p>${paragraph}Set <code>x  =  1</code> first.</p>`);
  const runs = f.capture().blocks.flatMap(b => b.runs || []);
  assert(runs.some(r => r.code && r.text === 'x  =  1'), 'Collapsed spaces in inline code: ' + JSON.stringify(runs)); f.close();
});
test('Article title is emitted once rather than repeated as a body heading', () => {
  const f = xArticle('Unique title', `<h1>Unique title</h1><p>${paragraph}</p><h2>Another heading</h2>`);
  const doc = f.capture();
  assert(doc.title === 'Unique title', 'Wrong title');
  assert(!doc.blocks.some(b => b.kind === 'heading' && b.text === doc.title), 'Duplicated title'); f.close();
});
test('Active and credential-bearing inline links are kept as inert text', () => {
  const f = xArticle('Safe links', `<p>${paragraph}<a href="javascript:alert(1)">Unsafe JS</a> <a href="https://name:secret@example.org/">Private credentials</a></p>`);
  const doc = f.capture();
  assert(doc.blocks.some(b => b.text.includes('Unsafe JS')), 'Lost the visible link text');
  assert(!doc.blocks.flatMap(b => b.runs || []).some(r => r.url), 'Retained an unsafe link'); f.close();
});
test('Explicit line breaks stay inside their paragraph', () => {
  const f = xArticle('Line breaks', `<p>${paragraph}</p><div>Before<br>After</div>`);
  assert(f.capture().blocks.some(b => b.text === 'Before\nAfter'), 'Lost the explicit line break'); f.close();
});
test('Article images that have not loaded yet are kept', () => {
  const f = xArticle('Lazy image', `<p>${paragraph}</p><img src="https://pbs.twimg.com/media/lazy.jpg" alt="A chart" loading="lazy" style="width:300px;height:200px"><img src="https://abs.twimg.com/icon.png" style="width:20px;height:20px">`);
  const images = f.capture().blocks.filter(b => b.kind === 'image');
  assert(images.length === 1 && images[0].url.endsWith('lazy.jpg'), 'Wrong images: ' + JSON.stringify(images)); f.close();
});
test('Styled spans retain emphasis without copying source styles or inventing anchor links', () => {
  const f = xArticle('Styled spans', `<p>${paragraph}</p><div>A <span style="font-weight:700">bold</span> and <span style="font-style:italic">italic</span> sentence with <a name="section">an anchor</a>.</div>`);
  const block = f.capture().blocks.find(b => b.text === 'A bold and italic sentence with an anchor.');
  assert(block && block.runs.some(r => r.bold && r.text === 'bold'), 'Lost CSS-based emphasis');
  assert(block.runs.some(r => r.italic && r.text === 'italic'), 'Lost CSS-based italics');
  assert(!block.runs.some(r => r.url), 'Invented a URL for a named anchor'); f.close();
});
test('A post with a video and a quoted post saves, though X marks its player for placement tracking', () => {
  // As X renders it: the quote is an unlabeled link box whose unlinked time comes before the post's own.
  const page = `<article data-testid="tweet"><div data-testid="User-Name">Christian</div><div data-testid="tweetText">Agents with SQL work well.</div>`
    + `<div data-testid="placementTracking"><div data-testid="videoPlayer"><video poster="https://pbs.twimg.com/ext_tw_video_thumb/1/pu/img/talk.jpg"></video></div></div>`
    + `<div role="link" tabindex="0"><div data-testid="User-Name">june <time datetime="2026-12-02">Dec 2</time></div><div data-testid="tweetText">Quoted words</div></div>`
    + `<a href="/heyglassy/status/${root}"><time datetime="2026-12-04">12:10 PM · Dec 4, 2026</time></a></article>`;
  const f = fixture(page, `https://x.com/heyglassy/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@heyglassy · 1 post', 'Refused the post: ' + JSON.stringify(doc));
  assert(doc.blocks.some(b => b.kind === 'image' && b.url.endsWith('talk.jpg')), 'Lost the video frame: ' + JSON.stringify(doc.blocks));
  assert(doc.blocks.some(b => b.kind === 'link' && b.text === '2026-12-04'), 'Dated the post by the quoted post: ' + JSON.stringify(doc.blocks));
  f.close();
});
test('A promoted post whose placement marker wraps its video is still left out', () => {
  const ad = `<article data-testid="tweet"><div data-testid="placementTracking"><div data-testid="User-Name">shop</div><div data-testid="tweetText">Buy this</div>`
    + `<div data-testid="videoPlayer"><video poster="https://pbs.twimg.com/ext_tw_video_thumb/2/pu/img/ad.jpg"></video></div>`
    + `<a href="/alice/status/${reply}"><time datetime="2026-12-04">Ad</time></a></div></article>`;
  const f = fixture(post('alice', root, 'First post') + ad, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@alice · 1 post' && !JSON.stringify(doc).includes('Buy this'), 'Kept the promoted post: ' + JSON.stringify(doc));
  f.close();
});
test('The bookmarks page lists every author\'s posts and Articles in page order, without ads or quoted posts', () => {
  const ad = `<article data-testid="tweet"><div data-testid="placementTracking"></div><a href="https://x.com/shop/status/20000000000000000009"><time>Ad</time></a><div data-testid="tweetText">Buy this</div></article>`;
  const quoting = `<article data-testid="tweet"><a href="https://x.com/carol/status/20000000000000000004"><time>Now</time></a><div data-testid="tweetText">Look at this</div>`
    + `<article><a href="https://x.com/dave/status/20000000000000000005"><time>Then</time></a><div>Quoted words</div></article></article>`;
  const article = `<article data-testid="tweet"><div data-testid="User-Name"><div dir="ltr">Erin</div><div dir="auto">@erin</div></div><a href="https://x.com/erin/status/20000000000000000006"><time>Sep 23</time></a>`
    + `<div data-testid="article-cover-image"><img src="https://pbs.twimg.com/media/cover.jpg"></div><div dir="ltr">Article</div><div dir="auto">How to train a classifier</div><div dir="auto">TLDR: the opening.</div></article>`;
  const f = fixture(post('bob', reply, 'Newest bookmark') + ad + post('alice', root, 'Older bookmark') + quoting + article, 'https://x.com/i/history');
  const listed = JSON.parse(f.doc.defaultView.__xaveCollector.bookmarks());
  assert(JSON.stringify(listed) === JSON.stringify([
    {url: `https://x.com/bob/status/${reply}`, author: 'bob', text: 'Newest bookmark', article: false},
    {url: `https://x.com/alice/status/${root}`, author: 'alice', text: 'Older bookmark', article: false},
    {url: 'https://x.com/carol/status/20000000000000000004', author: 'carol', text: 'Look at this', article: false},
    {url: 'https://x.com/erin/status/20000000000000000006', author: 'erin', text: 'How to train a classifier', article: true}]), 'Wrong bookmarks: ' + JSON.stringify(listed));
  f.close();
});
test('Bookmarks X scrolls away stay listed once, in their place, with their longest text', () => {
  const f = fixture(post('alice', root, 'Full first post') + post('bob', reply, 'Second'), 'https://x.com/i/bookmarks');
  const list = () => JSON.parse(f.doc.defaultView.__xaveCollector.bookmarks());
  list();
  f.doc.body.innerHTML = post('alice', root, 'Full…') + post('bob', reply, 'Second, expanded') + post('carol', '20000000000000000004', 'Third');
  list();
  f.doc.body.innerHTML = post('carol', '20000000000000000004', 'Third');
  const listed = list();
  assert(listed.map(b => b.text).join('|') === 'Full first post|Second, expanded|Third', 'Wrong bookmarks: ' + JSON.stringify(listed));
  f.close();
});
test('A blog post keeps a table as rows of cells, with its header cells, spans, and links', () => {
  const f = fixture(`<base href="https://example.org/archive/">${feed}<article><h1>Benchmarks</h1><p>${paragraph}</p><table><caption>Results</caption><thead><tr><th>Model</th><th>Score</th></tr></thead><tbody><tr><td>Small</td><td><a href="small">71%</a></td></tr><tr><td colspan="2">No large run</td></tr></tbody></table><p>After the table.</p></article>`, 'https://example.org/posts/bench');
  const doc = f.capture();
  const table = doc.blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table: ' + JSON.stringify(doc.blocks));
  assert(table.caption === 'Results', 'Lost the caption');
  assert(JSON.stringify(table.rows[0]) === '[{"text":"Model","header":true},{"text":"Score","header":true}]', 'Wrong header row: ' + JSON.stringify(table.rows[0]));
  assert(table.rows[1][0].text === 'Small' && !table.rows[1][0].header, 'Wrong body cell');
  assertRuns(table.rows[1][1].runs, [{text: '71%', url: 'https://example.org/archive/small'}]);
  assert(table.rows[2][0].colspan === 2 && table.rows[2].length === 1, 'Lost the column span');
  assert(table.text === 'Results\nModel\tScore\nSmall\t71%\nNo large run', 'Wrong table text: ' + JSON.stringify(table.text));
  assert(!doc.blocks.some(b => b.kind === 'text' && /Small|Model/.test(b.text)), 'Also saved the cells as paragraphs');
  assert(doc.blocks[doc.blocks.length - 1].text === 'After the table.', 'Lost the text after the table');
  f.close();
});
test('A table keeps row spans and leaves out hidden captions, rows, cells, and buttons', () => {
  const f = fixture(`${feed}<article><h1>Groups</h1><p>${paragraph}</p><table><caption style="display:none">Hidden caption</caption><tr><th>Group</th><th>Name</th><th>Score <button>Sort</button></th></tr><tr><td rowspan="2">A</td><td>Ann</td><td>9</td></tr><tr><td>Bob</td><td>7<span aria-hidden="true"> hidden note</span></td></tr><tr aria-hidden="true"><td>Ghost</td><td>Row</td><td>0</td></tr><tr><td>B</td><td>Cy</td><td hidden>Hidden cell</td><td>5</td></tr></table><img hidden src="https://example.org/pixel.png"></article>`);
  const doc = f.capture();
  const table = doc.blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table: ' + JSON.stringify(doc.blocks));
  assert(table.rows[1][0].text === 'A' && table.rows[1][0].rowspan === 2, 'Lost the row span: ' + JSON.stringify(table.rows[1]));
  assert(table.text === 'Group\tName\tScore\nA\tAnn\t9\nBob\t7\nB\tCy\t5', 'Kept hidden parts: ' + JSON.stringify(table.text));
  assert(!('caption' in table), 'Kept the hidden caption');
  f.close();
});
test('A row span counts only the shown rows of its own group', () => {
  const f = fixture(`${feed}<article><h1>Groups</h1><p>${paragraph}</p><table><thead><tr><th>Group</th><th>Name</th><th>Score</th></tr></thead><tbody><tr><td rowspan="2">A</td><td>Ann</td><td>9</td></tr><tr hidden><td>Bob</td><td>7</td></tr></tbody><tbody><tr><td rowspan="0">B</td><td>Cy</td><td>5</td></tr><tr><td>Di</td><td>4</td></tr><tr aria-hidden="true"><td>Ghost</td><td>0</td></tr><tr><td>Ed</td><td>3</td></tr></tbody><tfoot><tr><td>Total</td><td>Four</td><td>21</td></tr></tfoot></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(!('rowspan' in table.rows[1][0]), 'Spanned a hidden row: ' + JSON.stringify(table.rows[1]));
  assert(JSON.stringify(table.rows[2]) === '[{"text":"B","rowspan":3},{"text":"Cy"},{"text":"5"}]', 'Wrong span to the end of the group: ' + JSON.stringify(table.rows[2]));
  assert(table.text === 'Group\tName\tScore\nA\tAnn\t9\nB\tCy\t5\nDi\t4\nEd\t3\nTotal\tFour\t21', 'Wrong table text: ' + JSON.stringify(table.text));
  f.close();
});
test('A row span leaves out a row whose cells are all hidden, so the next row keeps its columns', () => {
  const f = fixture(`${feed}<article><h1>Groups</h1><p>${paragraph}</p><table><tr><th>Group</th><th>Name</th><th>Score</th></tr><tr><td rowspan="2">A</td><td>Ann</td><td>9</td></tr><tr><td hidden>Bob</td></tr><tr><td>B</td><td>Cy</td><td>5</td></tr></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(JSON.stringify(table.rows) === '[[{"text":"Group","header":true},{"text":"Name","header":true},{"text":"Score","header":true}],[{"text":"A"},{"text":"Ann"},{"text":"9"}],[{"text":"B"},{"text":"Cy"},{"text":"5"}]]', 'Spanned a row that was left out: ' + JSON.stringify(table.rows));
  f.close();
});
test('A table keeps an empty place for a cell the page hides but leaves room for, and spans past 50 rows', () => {
  const weeks = [...Array(51)].map((_, i) => `<tr><td>W${i + 2}</td><td>${i + 2}</td></tr>`).join('');
  const f = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><tr><th>Name</th><th>Age</th><th>Score</th></tr><tr><td>Ann</td><td style="visibility:hidden">9</td><td>76</td></tr></table><table><tr><td rowspan="52">Team</td><td>W1</td><td>1</td></tr>${weeks}</table></article>`);
  const [hidden, season] = f.capture().blocks.filter(b => b.kind === 'table');
  assert(JSON.stringify(hidden.rows[1]) === '[{"text":"Ann"},{"text":""},{"text":"76"}]', 'Moved a value under the wrong header: ' + JSON.stringify(hidden.rows[1]));
  assert(season.rows[0][0].rowspan === 52, 'Cut the row span short: ' + JSON.stringify(season.rows[0]));
  f.close();
});
test('A table leaves out a collapsed row', () => {
  const f = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><tr><th>Name</th><th>Score</th></tr><tr style="visibility:collapse"><td>secret</td><td>0</td></tr><tr><td>Ann</td><td>9</td></tr></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(table.text === 'Name\tScore\nAnn\t9', 'Kept the collapsed row: ' + JSON.stringify(table.text));
  f.close();
});
test('A table shows line breaks and indents in its page source as single spaces, but keeps its own line breaks', () => {
  const f = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><caption>Results
      from <a href="/runs">the runs</a></caption><tr><td><span>A</span>
              <span>B</span></td><td><a href="/a">A</a>
              <span>B</span></td></tr><tr><td>
        One<br>
        Two
      </td><td>Three</td></tr></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(table.caption === 'Results from the runs', 'Kept source line breaks in the caption: ' + JSON.stringify(table.caption));
  assert(table.rows[0][0].text === 'A B', 'Kept source line breaks in a cell: ' + JSON.stringify(table.rows[0][0]));
  assertRuns(table.rows[0][1].runs, [{text: 'A', url: 'https://example.org/a'}, {text: ' B'}]);
  assert(table.rows[1][0].text === 'One\nTwo', 'Wrong line break in a cell: ' + JSON.stringify(table.rows[1][0]));
  f.close();
});
test('A table cell keeps flex and grid boxes on their own lines, without an empty run between links', () => {
  const f = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><tr><td><div style="display:flex">12</div><div style="display:flex">34</div></td><td><div style="display:grid">56</div><div style="display:grid">78</div></td></tr><tr><td><a href="/a">A</a> <a href="/b"><br>B</a></td><td>C</td></tr></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(table.rows[0][0].text === '12\n34' && table.rows[0][1].text === '56\n78', 'Joined boxes: ' + JSON.stringify(table.rows[0]));
  assertRuns(table.rows[1][0].runs, [{text: 'A', url: 'https://example.org/a'}, {text: '\nB', url: 'https://example.org/b'}]);
  f.close();
});
test('Indents in the page source of a short table do not count as post text', () => {
  const f = fixture(`${feed}<article><h1>Results</h1><table>${`<tr>${`<td><span>A</span>
                    <span>B</span></td>`.repeat(3)}</tr>`.repeat(2)}</table></article>`);
  assert(f.summary().articleLength === 18 && f.summary().article === false, 'Counted source indents as text: ' + JSON.stringify(f.summary()));
  f.close();
});
test('A table of empty cells still loading does not count as post text', () => {
  const f = fixture(`${feed}<article><h1>Results</h1><table><caption>${'Scores from every run of the benchmark, '.repeat(3)}</caption>${'<tr><td></td><td></td><td></td><td></td><td></td></tr>'.repeat(30)}</table></article>`);
  assert(f.summary().articleLength === 0 && f.summary().article === false, 'Counted empty cells as loaded: ' + JSON.stringify(f.summary()));
  f.doc.querySelector('td').textContent = 'Ann';
  assert(f.summary().articleLength === 3, 'Wrong length once a cell has text: ' + f.summary().articleLength);
  f.close();
});

test('A table keeps links in its caption and leaves hidden parts out of links in its cells', () => {
  const f = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><caption>Results from <a href="/runs">the runs</a></caption><tr><th><a href="/stats">Score<span aria-hidden="true"> SORT</span></a></th><th>Name</th></tr><tr><td>9</td><td>Ann</td></tr></table></article>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table, 'Lost the table');
  assert(table.caption === 'Results from the runs', 'Wrong caption: ' + JSON.stringify(table.caption));
  assertRuns(table.captionRuns, [{text: 'Results from '}, {text: 'the runs', url: 'https://example.org/runs'}]);
  assert(table.rows[0][0].text === 'Score', 'Kept a hidden part of a link: ' + JSON.stringify(table.rows[0][0]));
  assertRuns(table.rows[0][0].runs, [{text: 'Score', url: 'https://example.org/stats'}]);
  assert(table.text === 'Results from the runs\nScore\tName\n9\tAnn', 'Wrong table text: ' + JSON.stringify(table.text));
});

test('A table with a video lays out the page, and a hidden image inside a data table does not', () => {
  const layout = fixture(`${feed}<article><h1>Clips</h1><p>${paragraph}</p><table><tr><td><video poster="https://example.org/poster.jpg" src="https://example.org/clip.mp4"></video></td><td>Watch this first.</td></tr></table></article>`);
  const blocks = layout.capture().blocks;
  assert(!blocks.some(b => b.kind === 'table'), 'Saved a layout table around a video as data');
  assert(blocks.some(b => b.kind === 'image' && b.url === 'https://example.org/poster.jpg'), 'Lost the video poster: ' + JSON.stringify(blocks));
  layout.close();
  const data = fixture(`${feed}<article><h1>Scores</h1><p>${paragraph}</p><table><tr><th>Name</th><th>Score</th></tr><tr><td>Ann<img hidden src="https://example.org/pixel.png"></td><td>9</td></tr></table></article>`);
  assert(data.capture().blocks.some(b => b.kind === 'table'), 'A hidden image turned a data table into paragraphs');
  data.close();
});
test('A table that lays out a page, around images or headings, is read as the blocks inside it', () => {
  const f = fixture(`${feed}<article><h1>Old layout</h1><table><tr><td><h2>Section</h2><p>${paragraph}</p></td><td><img src="https://example.org/side.png" width="300" height="200" alt="Side"></td></tr></table></article>`);
  const doc = f.capture();
  assert(!doc.blocks.some(b => b.kind === 'table'), 'Saved a layout table as data');
  assert(doc.blocks.some(b => b.kind === 'heading' && b.text === 'Section'), 'Lost the heading inside the layout table');
  f.close();
});
document.getElementById('results').textContent = results.join('\n');
document.title = 'Xave capture: ' + results.filter(x => x.startsWith('PASS')).length + '/' + results.length + ' passed' + (results.some(x => x.startsWith('FAIL')) ? ' FAILED' : '');
document.getElementById('summary').textContent = results.filter(x => x.startsWith('PASS')).length + '/' + results.length + ' passed';
