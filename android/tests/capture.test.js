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
  return {doc, location, install, capture: again => JSON.parse(win.__xaveCollector.capture(again)), summary: () => win.__xaveCollector.summary(), close: () => frame.remove()};
}
function test(name, fn) {
  try { fn(); results.push('PASS · ' + name); }
  catch (e) { results.push('FAIL · ' + name + ': ' + e.message); }
}
// A test that waits, such as for a figure to draw; the results show once every one of them finishes.
const running = [];
function testAsync(name, fn) {
  running.push(fn().then(() => results.push('PASS · ' + name), e => results.push('FAIL · ' + name + ': ' + e.message)));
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
test('Login pages and pages without a feed or article declaration produce an explicit capture error', () => {
  const login = fixture('<main><h1>Sign in</h1><p>Please sign in first.</p></main>', 'https://x.com/i/flow/login');
  assert(!!login.capture().error, 'Login page was treated as an article'); login.close();
  const blog = fixture(`<article><h1>A blog post</h1><p>${paragraph}</p></article>`);
  assert(!!blog.capture().error, 'Captured a page outside X'); blog.close();
});
const feed = '<link rel="alternate" type="application/rss+xml" href="/rss.xml">';
test('A page declaring itself an article can save its single post without a feed', () => {
  const f = fixture(`<meta property="og:type" content="article"><article><h1>Writing an index</h1><p>${paragraph}</p></article>`);
  assert(f.summary().article && !f.summary().refused, 'Auto-save refused a declared article');
  assert(f.capture().title === 'Writing an index', 'Lost the article without an RSS feed');
  f.close();
});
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
// What a page clips to nothing, as sites do with text only a screen reader gets.
const clippedStyle = 'position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0,0,0,0)';
const queuesPost = body => fixture(`<meta property="og:type" content="article"><article><h1>Queues</h1>${body}</article>`, 'https://example.org/blog/queues');
const saved = f => { const doc = f.capture(); f.close(); assert(!doc.error, 'Refused the post: ' + doc.error); return doc.blocks.map(b => b.text); };
const has = (texts, ...wanted) => wanted.forEach(text => assert(texts.includes(text), `Lost "${text}": ` + JSON.stringify(texts)));
const lacks = (texts, ...unwanted) => unwanted.forEach(text => assert(!texts.some(t => t.includes(text)), `Saved "${text}"`));
test('Text only a screen reader gets is left out and does not split its paragraph', () => {
  const texts = saved(queuesPost(`<p>${paragraph}</p><p><a href="/guide">Guide<span style="${clippedStyle}">(opens in a new tab)</span></a><a href="/lab">Lab</a></p><p>Read <a href="https://example.com/paper">the paper<span style="${clippedStyle}">(opens a new tab)</span></a> for detail.</p><p>Two <a href="https://example.com/p">paper<span style="${clippedStyle}">(opens a new tab)</span></a>s.</p><span style="${clippedStyle}">Press enter or click to view image in full size</span><p><span style="${clippedStyle}">▢</span> Two mangoes</p>`));
  has(texts, 'Guide Lab', 'Read the paper for detail.', 'Two papers.');
  lacks(texts, 'opens a new tab', 'Press enter', '▢');
  assert(texts.some(t => t.includes('Two mangoes')), 'Lost the line beside a clipped checkbox');
});
test('A signup box inside a post is left out, but not a section that ends in a signup form', () => {
  const texts = saved(queuesPost(`<p>${paragraph}</p><div><div><h2>Get Ada's stories in your&nbsp;inbox</h2></div><p>Join Medium for free to get updates from this writer.</p><input placeholder="Enter your email"><button>Subscribe</button><label><input type="checkbox"><p>Remember me for faster sign in</p></label></div><section><h2>Get started</h2><p>Install the queue first.</p><form><input type="email"><button>Subscribe</button></form></section>`));
  lacks(texts, 'stories in', 'Join Medium', 'Remember me');
  has(texts, 'Get started', 'Install the queue first.');
});
test('A declared post leaves out the related stories and share buttons a plugin adds', () => {
  const texts = saved(queuesPost(`<p>${paragraph.repeat(3)}</p><div class="sharedaddy"><p>Send to a friend</p><a href="/share">Mail</a></div><div class="jp-relatedposts"><h3>Related</h3><ul><li><a href="/one">Another story</a> <span>By Ada Li</span></li><li><a href="/two">A third story</a></li><li><a href="/three">A fourth story</a></li></ul></div>`));
  lacks(texts, 'Send to a friend', 'Another story');
});
test('Sections of the author\'s named like related stories or comments are kept', () => {
  const links = '<li><a href="/a">Tracking herons</a></li><li><a href="/b">Finding nests</a></li><li><a href="/c">Reading tides</a></li>';
  const texts = saved(queuesPost(`<p>${paragraph.repeat(4)}</p><section class="related-articles"><h2>My other walks</h2><ul>${links}</ul></section><section id="comments"><h2>Style the box</h2><p>It grows with its text</p><form><textarea></textarea></form></section>`));
  has(texts, 'My other walks', 'Tracking herons', 'It grows with its text');
});
// A link with the address Medium gives its own tags.
const mediumTag = name => `<a href="/tag/${name}?source=post_page---footer_tags--1">${name}</a>`;
test('Tags, reading times and comment counts of other sites are kept', () => {
  const texts = saved(queuesPost(`<p>${paragraph}</p><ul class="post-tags"><li><a rel="tag" href="/tag/python">Python</a></li></ul><div class="reading-time">8 min read</div><p><a href="#comments">3 comments</a></p>`));
  has(texts, 'Python', '8 min read', '3 comments');
});
test('A Medium tag is kept beside the author\'s words, and so is what stands beside one', () => {
  const row = (name, style) => `<div style="${style}"><span>I like</span><div>${mediumTag(name)}</div></div>`;
  const texts = saved(queuesPost(`<p>${paragraph}</p><p>I file these under ${mediumTag('birds')} now.</p>${row('grid', 'display:grid;grid-template-columns:1fr 1fr')}${row('flex', 'display:flex')}<div style="display:flex"><span>I like</span><div style="display:contents">${mediumTag('wrapped')}</div></div>`
    + `<div>See <span style="display:inline-block">${mediumTag('bugs')}</span> first, <span style="display:contents">${mediumTag('jobs')}</span> later.</div><h2>${mediumTag('hills')}</h2><ol><li>${mediumTag('larks')}</li></ol><p><code>...</code> ${mediumTag('yaml')}</p><p>${mediumTag('rated')} ★★★☆☆</p>`
    + `<ul><li><a href="/guide">Field guide</a></li><li>${mediumTag('ducks')}</li></ul><p>${mediumTag('played')}<iframe src="https://www.youtube.com/embed/abc" width="300" height="200"></iframe></p><div><a href="/tag/x?source=post_page---header_tags--1"><h3>Coves</h3></a></div><div role="heading">${mediumTag('dunes')}</div><p data-selectable-paragraph>${mediumTag('Social')}</p><p><a href="https://medium.com/tag/coast?source=post_page---header_tags--1">Coast</a></p>`));
  has(texts, 'I file these under birds now.', 'grid', 'flex', 'wrapped', 'hills', 'larks', '...', 'rated ★★★☆☆', 'ducks', 'Coves', 'dunes', 'Social', 'Coast');
  assert(texts.some(t => t.includes('bugs')) && texts.some(t => t.includes('jobs')), 'Lost a tag inside a sentence');
  assert(texts.some(t => t.includes('not saved offline')), 'Lost a player beside a tag');
  lacks(texts, 'yaml');
});
testAsync('A drawing in the same box as Medium\'s signup form is saved', async () => {
  const f = queuesPost(`<p>${paragraph}</p><div><svg width="300" height="100"><rect width="300" height="100"/></svg><h2>Get Ada's stories in your inbox</h2><p>Join Medium for free to get updates from this writer.</p><input placeholder="Enter your email"></div>`);
  const doc = await drawnCapture(f);
  assert(doc.blocks.some(b => b.kind === 'image'), 'Lost the drawing');
  f.close();
});
test('A line of the author\'s that reads like a site label is kept', () => {
  const texts = saved(queuesPost(`<p>${paragraph}</p><p>Share</p><p>5 min read</p><p>Advertisement</p><div data-testid="storyReadTime">Read time is a guess</div><div class="adunit"><p>Built as one unit</p></div><div style="display:flex">About <span data-testid="storyReadTime">4 min read</span></div><p data-testid="storyReadTime"><code>9 min read</code></p>`));
  has(texts, 'Share', '5 min read', 'Advertisement', 'Read time is a guess', 'Built as one unit', '4 min read', '9 min read');
});
testAsync('A rating drawn beside a Medium tag is saved', async () => {
  const rated = queuesPost(`<p>${paragraph}</p><p><svg width="160" height="20"><rect width="160" height="20"/></svg>${mediumTag('rated')}</p>`);
  const doc = await drawnCapture(rated);
  assert(doc.blocks.some(b => b.kind === 'image'), 'Lost the rating: ' + JSON.stringify(doc.blocks).slice(0, 300));
  rated.close();
});
test('Clipped text that says what a graphic shows is kept', () => {
  const hidden = text => `<span style="${clippedStyle}">${text}</span>`;
  const texts = saved(queuesPost(`<p>${paragraph}</p><p>Mine: <i aria-hidden="true">★★</i>${hidden('2 out of 5 stars (opens in a new tab)')}</p><p>Gate: <i aria-hidden="true">●</i>${hidden('Open')}</p><p><a href="https://example.com/t">Map <svg width="16" height="16"></svg>${hidden('東京都 (opens in a new tab)')}</a></p><ol><li><svg width="16" height="16"></svg>${hidden('New tab')}</li></ol><p><a href="https://example.com/n"><span aria-hidden="true">Plus</span>${hidden('New window')}</a></p><p><a href="https://example.com/m"><span aria-hidden="true">+</span>${hidden('In a new tab')}${hidden('(opens in new window)')}</a></p><p><a href="/new">${hidden('New browser tab')} <kbd>Ctrl+T</kbd></a></p><ul><li>${hidden('☐')} Read</li><li>${hidden('☑')} Submit</li></ul><p>Step one</p><div>▢</div>`));
  has(texts, '2 out of 5 stars (opens in a new tab)', '東京都 (opens in a new tab)', 'Open', 'New tab', 'New window', '▢');
  for (const text of ['In a new tab', 'New browser tab', '☐']) assert(texts.some(t => t.includes(text)), 'Lost ' + text);
});
test('A closing sentence with a "subscribe" link is kept when the tags after it, or a note in it, go', () => {
  const texts = saved(queuesPost(`<p>${paragraph}</p><p>Call <a href="/api/subscribe">subscribe</a> before the worker starts.</p><div>${mediumTag('API')}</div>`));
  has(texts, 'Call subscribe before the worker starts.');
  lacks(texts, 'API');
  const closing = saved(queuesPost(`<p>${paragraph}</p><p>First <a href="/cal">subscribe to the calendar</a>.</p><div>${mediumTag('API')}</div><p><a href="/news">Subscribe to my newsletter</a></p>`));
  has(closing, 'First subscribe to the calendar.');
  lacks(closing, 'newsletter');
  has(saved(queuesPost(`<p>${paragraph}</p><p>You must <a href="https://example.com/cal">subscribe to the calendar<span style="${clippedStyle}">(opens in a new tab)</span></a> first.</p>`)), 'You must subscribe to the calendar first.');
  has(saved(queuesPost(`<p>${paragraph}</p><p>Please <a href="/cal">subscribe to the calendar</a> first.</p><a href="https://example.com/share"><svg width="16" height="16"></svg><span style="${clippedStyle}">(opens in a new window)</span></a>`)), 'Please subscribe to the calendar first.');
  lacks(saved(queuesPost(`<div>${mediumTag('API')}</div><p>${paragraph}</p><p><a href="/subscribe">Subscribe to my newsletter</a></p>`)), 'Subscribe');
});
test('The site\'s text does not decide which sections make up the post', () => {
  const hidden = `<p aria-hidden="true">${paragraph.slice(0, 160)}</p>`.repeat(5);
  has(saved(fixture(`<meta property="og:type" content="article"><main><h1>Queues</h1><section><p>An introduction that says a few words about queues and the workers that empty them.</p><div>${mediumTag('Message queues')}</div><div>${mediumTag('Background workers')}</div>${hidden}</section><section><p>The second part holds the rest.</p><p>${paragraph.repeat(3)}</p><p>${paragraph}</p></section></main>`, 'https://example.org/blog/queues')), 'The second part holds the rest.');
});
test('Only Medium\'s own signup box goes, not a tutorial\'s or the text around one', () => {
  const form = '<input placeholder="Your email"><button>Subscribe</button>', medium = '<h2>Get Ada\'s stories in your inbox</h2><p>Join Medium for free to get updates from this writer.</p>';
  const texts = saved(queuesPost(`<p>${paragraph}</p><section><h2>Join our newsletter</h2><p>Paste the token.</p>${form}</section><section><p>Get it here.</p>${medium}${form}</section><section>${medium}${form}<h5>Correction</h5></section><section>${medium.replace('Get Ada\'s stories in', 'Write to')}${form}</section><figure>${medium.replace('Ada', 'Mira')}${form}</figure>`));
  has(texts, 'Join our newsletter', 'Paste the token.', 'Get it here.', 'Correction', 'Write to your inbox', 'Get Mira\'s stories in your inbox');
});
test('Medium\'s tags and reading time, and an ad\'s label, are left out', () => {
  const texts = saved(queuesPost(`<div><a href="/tag/python?source=post_page---header_tags--1">Python</a></div><div style="display:flex"><div>Ada Li</div><div data-testid="storyReadTime">7 min read</div></div><p>${paragraph}</p><section>It failed.<div class="adUnit"><span>Advertisement</span></div>Then it worked.<div class="sharedaddy" style="display:contents"><div>Post it</div></div>Now it runs.</section><p>${paragraph}</p><div style="display:flex;flex-direction:column"><div>Filed in May.</div><div>${mediumTag('Lists')}, ${mediumTag('Maps')}</div></div>`));
  has(texts, 'Filed in May.', 'Ada Li', 'It failed.', 'Then it worked.', 'Now it runs.');
  assert(!texts.includes(','), 'Left the comma between two tags');
  lacks(texts, 'Python', '7 min read', 'Advertisement', 'Lists', 'Maps');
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
test('A tip between the paragraphs of a post stays, and a box of links, a signup, or one apart from them goes', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><aside><svg width="20" height="20"></svg><div><strong>Tip:</strong> Try <a href="/plan">plan mode</a> first.</div></aside>`
    + `<p>${paragraph}</p><aside><h2>Related stories</h2><a href="/one">How the first agent learned to test its own work</a></aside><p>${paragraph}</p><aside class="newsletter-widget">Get our weekly mail</aside>`
    + `<aside id="sponsor-box">A word from our sponsor</aside><aside class="discuss">Thoughts? <a href="/r">Discuss this page</a></aside><aside><div class="pull-quote__text">A line said twice</div></aside><aside><div id="paywall-overlay">Subscribe to read on</div></aside><table><tr><td>One<aside>Cell note</aside></td><td>Two</td></tr></table>`
    + `<div><aside><p>Join our community of readers.</p></aside></div></article>`, 'https://example.org/blog/tips');
  const doc = f.capture();
  assert(doc.blocks.some(b => b.text === 'Tip: Try plan mode first.'), 'Lost the tip: ' + JSON.stringify(doc.blocks));
  assert(doc.blocks.filter(b => b.aside).map(b => b.text).join() === 'Tip: Try plan mode first.', 'Did not tell the tip from the post: ' + JSON.stringify(doc.blocks));
  assert(!/Related stories|first agent|weekly mail|community|our sponsor|Discuss this|said twice|read on|Cell note/.test(JSON.stringify(doc.blocks)), 'Saved a site box');
  f.close();
});
test('A tip inside a list step comes after the step, which stays whole', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><ol><li><p>Install the tool.</p><aside>Tip: Use the beta.</aside><p>Restart.</p></li><li><p>Run it.</p></li></ol></article>`, 'https://example.org/blog/steps');
  const steps = f.capture().blocks.slice(1).map(b => [b.marker || '', b.text, !!b.aside].join('|')).join(); f.close();
  assert(steps === '1.|Install the tool.\n\nRestart.|false,|Tip: Use the beta.|true,2.|Run it.|false', 'Wrong steps: ' + steps);
});
test('The closing invitation to subscribe goes when an aside follows it', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><p><a href="/subscribe">Subscribe to my newsletter</a> for more.</p><aside>Thanks to Dana for reading drafts.</aside></article>`, 'https://example.org/blog/thanks');
  const texts = f.capture().blocks.map(b => b.text); f.close();
  assert(texts.length === 2 && texts[1] === 'Thanks to Dana for reading drafts.', 'Wrong ending: ' + JSON.stringify(texts.slice(1)));
});
test('A tip in a list step without paragraphs stays', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><ol><li>Install the tool.<aside class="note recommended-settings">Use the beta.</aside></li><li>Run it.</li></ol><ul><li><aside>Our other sites</aside></li></ul></article>`, 'https://example.org/blog/steps');
  const steps = f.capture().blocks.slice(1).map(b => [b.marker || '', b.text, !!b.aside].join('|')).join(); f.close();
  assert(steps === '1.|Install the tool.|false,|Use the beta.|true,2.|Run it.|false', 'Wrong steps: ' + steps);
});
const blogger = (body, url) => fixture(`${feed}<meta content="blogger" name="generator"><title>A blog: Moving house</title><h1><a href="/">A blog</a></h1>
  <div class="post hentry"><h3 class="post-title">Moving house</h3><div class="post-body entry-content">${body}</div></div>
  <div class="comments" id="comments"><ol>${`<li>Reader. ${paragraph}</li>`.repeat(12)}</ol></div>`, url);
test('A Blogger post without paragraphs saves its text and not the longer comments under it', () => {
  const f = blogger(`We packed the boxes on Friday.<br><br>${paragraph}<br><br>The new flat has a garden.`, 'https://ada.blogspot.com/2012/11/moving-house.html');
  assert(f.summary().article, 'The page does not save by itself');
  const doc = f.capture(), text = doc.blocks.map(b => b.text).join('\n');
  assert(doc.title.includes('Moving house'), 'Wrong title: ' + doc.title);
  assert(text.startsWith('We packed the boxes on Friday.') && text.endsWith('The new flat has a garden.'), 'Wrong text: ' + text);
  f.close();
});
test('A Blogger post opened over the list of other posts is the one that saves', () => {
  const post = (name, body) => `<div class="article hentry"><h1 class="title entry-title"><a href="/2012/11/${name}.html">${name}</a></h1><div class="article-content entry-content" itemprop="articleBody">${body}</div></div>`;
  const f = fixture(`${feed}<meta content="blogger" name="generator"><title>Garden | A blog</title><div id="main">${post('Kitchen', `New tiles. ${paragraph}`)}${post('Garden', `Roses again. ${paragraph}`)}</div>
    <div class="viewitem-content">${post('Garden', `Roses again. ${paragraph}`)}</div>`, 'https://ada.blogspot.com/2012/11/Garden.html');
  const doc = f.capture();
  assert(doc.title === 'Garden', 'Wrong title: ' + doc.title);
  assert(doc.blocks?.length === 1 && doc.blocks[0].text.startsWith('Roses again.'), 'Wrong text: ' + JSON.stringify(doc));
  f.close();
});
test('A Blogger post is not titled after another post its theme lists above it', () => {
  const f = fixture(`${feed}<meta content="blogger" name="generator"><title>A blog: Moving house</title><h1><a href="/">A blog</a></h1>
    <h2 class="post-title"><a href="/2012/10/old-flat.html">The old flat</a></h2>
    <div class="post"><h3 class="post-title"><a href="/2012/11/moving-house.html">Moving house</a></h3><div class="post-body">Boxes. ${paragraph}</div></div>`, 'https://ada.blogspot.com/2012/11/moving-house.html?m=1');
  const title = f.capture().title;
  assert(title === 'Moving house', 'Wrong title: ' + title);
  f.close();
});
test('A Blogger list that shows a single post is not that post', () => {
  for (const path of ['', '2012/11/', 'search/label/moving']) {
    const f = blogger(`We packed the boxes on Friday.<br><br>${paragraph}`, 'https://ada.blogspot.com/' + path);
    assert(!(f.capture().blocks || []).some(b => b.text.includes('We packed the boxes')), 'Saved a list as a post: /' + path);
    f.close();
  }
});
test('A site box in a table cell does not break the table up', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><table><tr><td>Plan<aside class="related"><h4>Read next</h4></aside></td><td>Price</td></tr><tr><td>Pro</td><td>$20</td></tr></table></article>`, 'https://example.org/blog/prices');
  const table = f.capture().blocks.find(b => b.kind === 'table'); f.close();
  assert(table?.text === 'Plan\tPrice\nPro\t$20', 'Wrong table: ' + table?.text);
});
test('A label in a note after the closing invitation does not bring the invitation back', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><p><a href="/subscribe">Subscribe to my newsletter</a> for more.</p><aside>Thanks to <a href="https://example.com/">Dana<span style="position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0,0,0,0)">(opens in a new tab)</span></a> for reading drafts of this.</aside></article>`, 'https://example.org/blog/thanks');
  const texts = f.capture().blocks.map(b => b.text); f.close();
  assert(texts.length === 2 && texts[1] === 'Thanks to Dana for reading drafts of this.', 'Wrong ending: ' + JSON.stringify(texts.slice(1)));
});
test('A note the author names as theirs stays, and the box about the author goes', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><aside class="author-note">I was wrong about this.</aside><p>${paragraph}</p><aside class="authors-note">So was Dana.</aside><p>${paragraph}</p><aside class="author-bio">Lee writes about tools.</aside></article>`, 'https://example.org/blog/notes');
  const notes = f.capture().blocks.filter(b => b.aside).map(b => b.text).join('|'); f.close();
  assert(notes === 'I was wrong about this.|So was Dana.', 'Wrong notes: ' + notes);
});
test('A related story in an aside does not replace the post around it', () => {
  const f = fixture(`${feed}<article><h1>Post</h1><p>${paragraph}</p><aside class="related"><div class="post-content"><p>Another story.</p></div></aside><p>The conclusion.</p></article>`, 'https://example.org/blog/related');
  assert(JSON.stringify(f.capture().blocks).includes('The conclusion.'), 'Lost the end of the post');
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
test('A post whose theme puts its header in an article of its own saves its body', () => {
  const f = fixture(`${feed}<meta property="og:type" content="article"><article><header><h1>Weekly Update 533</h1><span>08 December 2026</span></header></article>`
    + `<main><article><section class="post"><p>${paragraph}</p><p>Closing paragraph.</p></section></article></main>`, 'https://example.org/weekly-update-533/');
  assert(f.summary().article === true && f.summary().refused === false, 'Wrong summary: ' + JSON.stringify(f.summary()));
  const doc = f.capture();
  assert(JSON.stringify(doc.blocks.map(b => b.text)) === JSON.stringify([paragraph.trim(), 'Closing paragraph.']), 'Wrong post: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
test('A post titled by a lower heading is not named after the site or book in the page\'s only h1', () => {
  for (const [top, tab] of [['<div id="smallhead"><h1><a href="/">My Weblog</a></h1></div>', 'What Is Ownership?'], ['<div class="menu-bar"><h1 class="menu-title">The Book</h1></div>', 'What is Ownership? - The Book']]) {
    const f = fixture(`${feed}${top}<div class="entry"><main><h2>What Is Ownership?</h2><p>${paragraph}</p><h2>The Stack</h2><p>${paragraph}</p><p>${paragraph}</p></main></div>`, 'https://example.org/book/ownership.html');
    f.doc.title = tab;
    const doc = f.capture();
    assert(doc.title === 'What Is Ownership?', 'Wrong title under ' + tab + ': ' + doc.title);
    assert(JSON.stringify(doc.blocks.filter(b => b.kind === 'heading').map(b => b.text)) === JSON.stringify(['The Stack']), 'Repeated the title or lost a heading: ' + JSON.stringify(doc.blocks.filter(b => b.kind === 'heading')));
    f.close();
  }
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
  assert(missing.summary().refused === true, 'A missing page with an RSS feed kept auto-save waiting');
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
test('A loaded page with neither feed nor article declaration, or several posts, reports refusal', () => {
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
function clocked(fn) {
  const real = Date.now, start = real();
  let at = 0;
  Date.now = () => start + at;
  try { fn(ms => { at = ms; }); } finally { Date.now = real; }
}
const third = '20000000000000000003';
const scrolling = (html, height = 500) => {
  const f = fixture(html, `https://x.com/alice/status/${root}`), win = f.doc.defaultView;
  win.frameElement.style.height = height + 'px';
  return {...f, win, screens: () => win.scrollY / win.innerHeight, poll: () => { const status = f.summary(); win.__xaveCollector.step(); return status; }};
};
const tall = (height, text = 'Post') => `<div style="height:${height}px">${text}</div>`;
test('A thread scrolls one screen for each time its posts are read', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(2000)));
  at(5000); f.summary(); f.win.__xaveCollector.step(); f.win.__xaveCollector.step();
  assert(f.screens() === 1, 'Scrolled past posts not read yet: ' + f.screens());
  f.poll();
  assert(f.screens() === 2, 'Did not scroll on: ' + f.screens()); f.close();
}));
test('A thread passes a post that never loads once a second has gone by', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(600)) + post('alice', reply, '') + post('alice', third, tall(3000)));
  at(5000); f.poll();
  at(5300); f.poll();
  assert(f.screens() === 1, 'Scrolled past a post still loading: ' + f.screens());
  at(6000); f.poll();
  assert(f.screens() === 2, 'Held a post that never loads: ' + f.screens()); f.close();
}));
test('A thread scrolls on when the device clock is set back', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(600)) + post('alice', reply, '') + post('alice', third, tall(3000)));
  at(5000); f.poll();
  at(-85000);
  assert(f.poll().hold === false && f.screens() === 2, 'Held until the clock caught up: ' + f.screens()); f.close();
}));
test('A screen is timed from when the app asked, not from a late answer', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(600)) + post('alice', reply, '') + post('alice', third, tall(3000))), app = f.win.__xaveCollector;
  at(5500); app.summary(Date.now() - 500); app.step();
  at(6000); f.poll();
  assert(f.screens() === 2, 'Held the thread for its late answer: ' + f.screens()); f.close();
}));
test('An answer that comes late does not cut short the second a loading screen gets', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(600)) + post('alice', reply, '') + post('alice', third, tall(3000))), app = f.win.__xaveCollector;
  const poll = (now, asked) => { at(now); app.summary(Date.now() - now + asked); app.step(); return f.screens(); };
  assert(poll(9000, 4000) === 1, 'Did not scroll a loaded post');
  assert(poll(9100, 9100) === 1, 'Took an old question as time the screen had');
  assert(poll(9500, 9000) === 1, 'Counted the wait for this answer');
  assert(poll(9500, 9500) === 2, 'Held it longer than a second'); f.close();
}));
test('A screen still loading gets back the seconds the screens before it did not take', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(1600)) + post('alice', reply, '') + post('alice', third, tall(3000)));
  at(5000); f.poll(); at(5250); f.poll(); at(5500); f.poll();
  assert(f.screens() === 3, 'Held a thread that had loaded: ' + f.screens());
  at(7700);
  assert(f.poll().again < 1000, 'Waited longer than the time left');
  assert(f.screens() === 3, 'Gave the post less than its share of three seconds: ' + f.screens());
  at(7950); f.poll();
  assert(f.screens() === 4, 'Held it longer than a second a screen: ' + f.screens()); f.close();
}));
test('A thread does not wait for a post it has not scrolled to', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(900)) + post('alice', reply, 'Second <div data-testid="tweetPhoto"></div>') + post('alice', third, tall(3000)));
  at(5000);
  assert(f.poll().again < 1000, 'Waited for a photo below the screen'); f.close();
}));
test('A thread gives posts just drawn a moment for what they do not show yet', () => clocked(at => {
  const f = scrolling(post('alice', root, tall(3000)));
  at(300); assert(f.summary().again === 1000, 'Went on right after the post was drawn');
  at(700); assert(f.summary().again < 1000, 'Held a post drawn a while ago'); f.close();
}));
test('A post that stays cut has its button pressed again after a while, three times at most', () => clocked(at => {
  const f = fixture(post('alice', root, 'It rose from</div><button data-testid="tweet-text-show-more-link" onclick="this.value++">Show more</button><div>'), `https://x.com/alice/status/${root}`);
  const button = f.doc.querySelector('button'), presses = ms => { at(ms); f.summary(); return Number(button.value); };
  assert(presses(0) === 1 && presses(1000) === 1, 'Pressed again at once: ' + button.value);
  assert(presses(1600) === 2 && presses(3200) === 3, 'Did not press again: ' + button.value);
  assert(presses(60000) === 3, 'Kept pressing: ' + button.value); f.close();
}));
test('A post whose text comes after three presses of its button is opened once more', () => clocked(at => {
  const f = fixture(post('alice', root, '</div><button data-testid="tweet-text-show-more-link" onclick="this.value++">Show more</button><div>'), `https://x.com/alice/status/${root}`);
  const button = f.doc.querySelector('button'), presses = ms => { at(ms); f.summary(); return Number(button.value); };
  presses(0); presses(1600); assert(presses(3200) === 3, 'Pressed ' + button.value + ' times before the text');
  f.doc.querySelector('[data-testid="tweetText"]').textContent = 'It rose from';
  assert(presses(3500) === 4, 'Left the post cut');
  assert(presses(60000) === 4, 'Kept pressing: ' + button.value); f.close();
}));
test('A photo without a plain address is kept beside a video without a picture', () => {
  const f = fixture(post('alice', root, 'Text'), `https://x.com/alice/status/${root}`);
  f.doc.querySelector('article').insertAdjacentHTML('beforeend', '<div data-testid="tweetPhoto"><img srcset="data:image/svg+xml,%3Csvg/%3E" width="20" height="20"></div><video width="20" height="20"></video>');
  assert(f.capture().blocks.filter(b => b.kind === 'image').length === 1, 'Dropped the photo'); f.close();
});
test('Loading status says when X shows more of a thread on its way', () => {
  const bar = '<div role="progressbar">Loading</div>';
  const under = html => { const f = fixture(html, `https://x.com/alice/status/${root}`), {loading} = f.summary(); f.close(); return loading; };
  assert(under(post('alice', root, 'First') + bar) === true, 'Missed the sign after the last post');
  assert(under(post('alice', root, 'First')) === false, 'Saw a sign on a page without one');
  assert(under(post('alice', root, 'First') + bar.replace('<div', '<div hidden')) === false, 'Counted a hidden sign');
  assert(under(bar + post('alice', root, 'First')) === false, 'Counted a bar above the thread');
  assert(under(post('alice', root, 'First' + bar)) === false, "Counted a post's own bar");
  assert(under(post('alice', root, 'First') + post('bob', reply, 'Reply') + bar) === false, 'Counted more replies as more of the thread');
});
testAsync('Loading status lets a thread scroll on only once all it shows has loaded', async () => {
  const onward = f => { let again; clocked(at => { at(5000); ({again} = f.summary()); }); return again < 1000; };
  const thread = shown => {
    const f = fixture(post('alice', root, 'First') + post('alice', reply, `Second</div>${shown}<div style="height:600px">`), `https://x.com/alice/status/${root}`);
    f.doc.defaultView.frameElement.style.height = '300px';
    return f;
  };
  const whole = thread('');
  assert(onward(whole), 'Held a loaded thread back');
  whole.doc.defaultView.frameElement.style.height = '1000px';
  assert(!onward(whole), 'Scrolled on with nothing loaded below'); whole.close();
  const cut = thread('<button data-testid="tweet-text-show-more-link">Show more</button>');
  assert(!onward(cut), 'Scrolled past a post still cut');
  const words = cut.doc.querySelectorAll('[data-testid="tweetText"]')[1];
  words.textContent = 'Second and the rest'; cut.doc.querySelector('button').remove();
  assert(onward(cut), 'Held back after the rest of the post came'); cut.close();
  const pictured = thread('<div data-testid="tweetPhoto"></div>'), photo = pictured.doc.querySelector('[data-testid="tweetPhoto"]');
  assert(!onward(pictured), 'Scrolled past a photo not on the page yet');
  const img = pictured.doc.createElement('img');
  photo.append(img);
  assert(!onward(pictured), 'Scrolled past a photo without an address yet');
  const loaded = new Promise(resolve => { img.onload = resolve; });
  img.src = 'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" width="200" height="100"/>';
  assert(!onward(pictured), 'Scrolled past a photo still loading');
  await loaded;
  assert(onward(pictured), 'Held back after the photo loaded'); pictured.close();
  const gif = thread('<div data-testid="videoPlayer"><img src="data:image/gif;base64,R0lGODlhAQABAAAAACw="></div>'), still = gif.doc.querySelector('img');
  await still.decode().catch(() => {});
  assert(!onward(gif), "Scrolled past a video's still before its video");
  const video = gif.doc.createElement('video');
  still.replaceWith(video);
  assert(!onward(gif), 'Scrolled past a video without its picture');
  video.poster = 'https://pbs.twimg.com/tweet_video_thumb/GIF.jpg';
  assert(!onward(gif), 'Scrolled past a GIF without its clip');
  video.src = 'https://video.twimg.com/tweet_video/GIF.mp4';
  assert(onward(gif), 'Held back after the clip came');
  video.removeAttribute('src'); video.poster = 'https://pbs.twimg.com/ext_tw_video_thumb/VIDEO.jpg';
  assert(onward(gif), 'Held back for a video, which has no clip to save'); gif.close();
  const blank = fixture(post('alice', root, 'First') + '<div style="height:150px"></div>' + post('alice', reply, '<div style="height:600px">Third</div>'), `https://x.com/alice/status/${root}`);
  blank.doc.defaultView.frameElement.style.height = '300px';
  assert(!onward(blank), 'Scrolled past a post not drawn yet'); blank.close();
  for (const [where, height] of [['on screen', 0], ['on the next screen', 350]]) {
    const gap = fixture(post('alice', root, `<div style="height:${height}px">First</div>`) + '<div role="progressbar" style="height:40px"></div>' + post('alice', reply, '<div style="height:900px">Later</div>'), `https://x.com/alice/status/${root}`);
    gap.doc.defaultView.frameElement.style.height = '300px';
    assert(!onward(gap), 'Scrolled past a gap X is still loading posts into, ' + where);
    gap.doc.querySelector('[role="progressbar"]').remove();
    assert(onward(gap), 'Held back after the gap filled, ' + where); gap.close();
  }
  const empty = fixture(post('alice', root, 'First') + post('alice', reply, '') + post('alice', '20000000000000000003', '<div style="height:600px">Third</div>'), `https://x.com/alice/status/${root}`);
  empty.doc.defaultView.frameElement.style.height = '300px';
  assert(!onward(empty), 'Scrolled past a post with nothing in it yet'); empty.close();
});
test('A GIF saves once while X still shows its picture beside it', () => {
  const f = fixture(post('alice', root, 'Text'), `https://x.com/alice/status/${root}`);
  f.doc.querySelector('article').insertAdjacentHTML('beforeend', '<div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/PHOTO.jpg" width="20" height="20"></div>'
    + '<div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/tweet_video_thumb/LOOP.jpg" width="20" height="20">'
    + '<video src="https://video.twimg.com/tweet_video/LOOP.mp4" poster="https://pbs.twimg.com/tweet_video_thumb/LOOP.jpg"></video></div>');
  const saved = JSON.stringify(f.capture().blocks.filter(b => b.kind === 'image').map(b => [b.url, b.video || 'no clip']));
  assert(saved === JSON.stringify([['https://pbs.twimg.com/media/PHOTO.jpg', 'no clip'],
    ['https://pbs.twimg.com/tweet_video_thumb/LOOP.jpg', 'https://video.twimg.com/tweet_video/LOOP.mp4']]), 'Saved ' + saved); f.close();
});
const cell = html => `<div data-testid="cellInnerDiv">${html}</div>`;
const showReplies = cell(`<button onclick="this.closest('body').dataset.pressed = (+this.closest('body').dataset.pressed || 0) + 1; this.parentElement.innerHTML = '<div role=progressbar>Loading</div>'">Mostrar respuestas</button>`);
const fourth = '20000000000000000004', fifth = '20000000000000000005';
test('A thread slows down where it ends, though its author replies again further down', () => {
  for (const [tallPost, expected] of [[root, true], [fifth, false]]) clocked(at => {
    const height = id => tall(id === tallPost ? 900 : 100);
    const f = scrolling(cell(post('alice', root, height(root))) + cell(post('alice', reply, height(reply))) + cell('') + cell(post('bob', fourth, tall(100))) + cell(post('alice', fifth, height(fifth))));
    f.summary(); at(5000);
    const {below, again} = f.summary(); f.close();
    assert(below && again < 1000 === expected, 'Wrong pace with post ' + tallPost + ' past the screen: ' + JSON.stringify({below, again}));
  });
});
const pressed = f => +f.doc.body.dataset.pressed || 0;
test('A thread X cuts short opens the rest of itself once, and says it is opening until the posts come', () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell('') + cell(post('alice', reply, 'Second')) + showReplies + cell(post('bob', fifth, 'Nice')), `https://x.com/alice/status/${root}`);
  assert(f.summary().opening && pressed(f) === 1, 'Left the rest of the thread hidden');
  assert(f.summary().opening && pressed(f) === 1, 'Stopped waiting while the posts were loading');
  f.doc.querySelector('[role="progressbar"]').parentElement.outerHTML = cell(post('alice', third, 'Third')) + showReplies;
  assert(f.summary().opening && pressed(f) === 2, 'Left the next part of the thread hidden');
  f.doc.querySelector('[role="progressbar"]').parentElement.outerHTML = cell(post('alice', fourth, 'Fourth'));
  const done = f.summary();
  assert(!done.opening && done.posts === 4 && pressed(f) === 2, 'Kept waiting after the thread opened: ' + JSON.stringify(done)); f.close();
});
test("A thread keeps waiting when someone else's reply shows before the hidden posts do", () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  const sign = f.doc.querySelector('[role="progressbar"]').parentElement;
  sign.innerHTML = '';
  sign.insertAdjacentHTML('afterend', cell(post('bob', fifth, 'Nice')));
  assert(f.summary().opening, 'Took the reply for the hidden posts');
  sign.outerHTML = cell(post('alice', reply, 'Second'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed'); f.close();
});
test("A thread keeps waiting when X removes someone else's reply before showing the hidden posts", () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies + cell(post('bob', fifth, 'Nice')), `https://x.com/alice/status/${root}`);
  f.summary();
  const sign = f.doc.querySelector('[role="progressbar"]').parentElement;
  sign.nextElementSibling.remove();
  sign.innerHTML = '';
  assert(f.summary().opening, 'Took the missing reply for the hidden posts');
  sign.outerHTML = cell(post('alice', reply, 'Second'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed'); f.close();
});
test('A thread scrolled past its button opens the hidden posts below the last one, not above the screen', () => {
  const f = fixture(cell(post('alice', root, 'First')) + '<div style="height: 3000px"></div>', `https://x.com/alice/status/${root}`);
  const shared = f.doc.querySelector('article');
  f.doc.defaultView.scrollTo(0, 1000);
  assert(shared.getBoundingClientRect().bottom < 0, 'The post was still on screen');
  f.doc.body.firstElementChild.insertAdjacentHTML('afterend', showReplies);
  f.summary();
  assert(pressed(f) === 1 && Math.abs(shared.getBoundingClientRect().top) < 1, 'Left the hidden posts to open out of sight'); f.close();
});
test('Opening a thread leaves you where you are in a post taller than the screen', () => {
  const f = fixture(cell(post('alice', root, '<div style="height: 2000px">First</div>')) + '<div style="height: 3000px"></div>', `https://x.com/alice/status/${root}`);
  f.doc.defaultView.scrollTo(0, 1000);
  f.doc.body.firstElementChild.insertAdjacentHTML('afterend', showReplies);
  f.summary();
  assert(pressed(f) === 1 && f.doc.defaultView.scrollY === 1000, 'Moved you to ' + f.doc.defaultView.scrollY); f.close();
});
test('A thread opens its next part when a reply below it stays on screen', () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies + cell(post('bob', fifth, 'Nice')), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', third, 'Third')) + cell(post('alice', fourth, 'Fourth')) + showReplies + cell(post('bob', fifth, 'Nice'));
  f.summary();
  assert(pressed(f) === 2, 'Left the next part of the thread hidden'); f.close();
});
test('A thread keeps waiting between X removing its loading sign and showing the posts', () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.insertAdjacentHTML('beforeend', cell(post('alice', fifth, 'Thanks, all')));
  f.summary();
  const sign = f.doc.querySelector('[role="progressbar"]').parentElement;
  sign.innerHTML = '';
  assert(f.summary().opening, 'Went on before the posts showed');
  sign.outerHTML = cell(post('alice', reply, 'Second'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed'); f.close();
});
test('A thread opens the rest of itself after X removes its first posts', () => {
  const f = fixture(cell(post('Alice', root, 'First')) + cell(post('Alice', reply, 'Second')), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.firstElementChild.remove();
  f.doc.body.insertAdjacentHTML('beforeend', cell(post('Alice', third, 'Third')) + showReplies);
  assert(f.summary().opening && pressed(f) === 1, 'Lost track of the thread'); f.close();
});
test('A thread opens the rest of itself after X swaps every post on screen for later ones', () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('alice', reply, 'Second')), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', third, 'Third')) + cell(post('alice', fourth, 'Fourth')) + showReplies;
  assert(f.summary().opening && pressed(f) === 1, 'Lost track of the thread'); f.close();
});
test('A thread keeps waiting when X removes the post above its button before showing the hidden posts', () => {
  const start = cell(post('alice', root, 'First')) + cell('') + cell(post('alice', reply, 'Second'));
  const f = fixture(start + cell(post('alice', third, 'Third')) + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = start;
  assert(f.summary().opening, 'Took the posts already there for the hidden ones');
  f.doc.body.innerHTML = cell(post('alice', third, 'Third')) + cell(post('alice', fourth, 'Fourth'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed'); f.close();
});
test('A thread keeps waiting when X fills in an earlier post before showing the hidden posts', () => {
  const first = cell(post('alice', root, 'First')) + cell(''), last = cell(post('alice', third, 'Third'));
  const f = fixture(first + last + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = first + cell(post('alice', reply, 'Second')) + last;
  assert(f.summary().opening, 'Took the earlier post for the hidden ones');
  f.doc.body.insertAdjacentHTML('beforeend', cell(post('alice', fourth, 'Fourth')));
  assert(!f.summary().opening, 'Kept waiting after the posts showed'); f.close();
});
test("A thread keeps waiting when one of two replies below it goes before the hidden posts show", () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies + cell(post('bob', fifth, 'Nice')) + cell(post('carol', '20000000000000000006', 'Agreed')), `https://x.com/alice/status/${root}`);
  f.summary();
  const sign = f.doc.querySelector('[role="progressbar"]').parentElement;
  sign.nextElementSibling.remove();
  sign.innerHTML = '';
  assert(f.summary().opening, 'Took the other reply for the hidden posts');
  sign.outerHTML = cell(post('alice', reply, 'Second'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed');
  f.doc.body.innerHTML = cell(post('carol', '20000000000000000006', 'Agreed'));
  assert(!f.summary().opening, 'Waited again once the thread was behind it'); f.close();
});
test("A commenter's conversation stays hidden right after the thread opened", () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', root, 'First')) + cell(post('alice', reply, 'Second')) + cell('') + cell(post('bob', third, 'Why?'));
  assert(!f.summary().opening, 'Kept waiting after the posts showed');
  f.doc.body.innerHTML = cell(post('alice', fourth, 'Because')) + showReplies;
  assert(!f.summary().opening && pressed(f) === 1, "Opened a commenter's conversation"); f.close();
});
test("Someone else's conversation stays hidden when X swaps the whole thread for it", () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('alice', reply, 'Second')), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = cell(post('bob', third, 'Why?')) + showReplies;
  assert(!f.summary().opening && pressed(f) === 0, "Opened someone else's conversation"); f.close();
});
test("A conversation the author starts below the thread stays hidden", () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell('') + cell(post('alice', reply, 'Second')) + cell('') + cell(post('alice', third, 'One more thing')) + showReplies, `https://x.com/alice/status/${root}`);
  assert(!f.summary().opening && pressed(f) === 0, 'Opened another conversation'); f.close();
});
test('A thread opens the next part when X shows it from the bottom up', () => {
  const f = fixture(cell(post('alice', root, 'First')) + showReplies, `https://x.com/alice/status/${root}`), below = cell('') + cell(post('bob', '20000000000000000006', 'Nice'));
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', fourth, 'Fourth')) + below;
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', reply, 'Second')) + cell(post('alice', third, 'Third')) + showReplies + cell(post('alice', fourth, 'Fourth')) + below;
  f.summary();
  assert(pressed(f) === 2, 'Left the next part of the thread hidden'); f.close();
});
test("A thread opens the rest of itself when X first shows only the replies below it, then swaps in the hidden posts", () => {
  const start = cell(post('alice', root, 'First')) + cell('') + cell(post('alice', reply, 'Second'));
  const f = fixture(start + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = start + cell('') + cell(post('alice', fifth, 'Thanks, all')) + cell('') + cell(post('bob', '20000000000000000006', 'Nice'));
  assert(f.summary().opening, "Took the author's later reply for the hidden posts");
  f.doc.body.innerHTML = cell(post('alice', third, 'Third')) + cell(post('alice', fourth, 'Fourth')) + showReplies;
  assert(f.summary().opening && pressed(f) === 2, 'Lost track of the thread'); f.close();
});
test("A commenter's conversation stays hidden once X removes the commenter's post", () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('bob', third, 'Why?')) + cell(post('alice', fourth, 'Because')) + showReplies, `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.firstElementChild.remove();
  f.doc.body.firstElementChild.remove();
  assert(!f.summary().opening && pressed(f) === 0, "Opened a commenter's conversation");
  f.doc.body.innerHTML = cell(post('alice', fifth, 'Agreed')) + showReplies;
  assert(!f.summary().opening && pressed(f) === 0, "Opened a later commenter's conversation"); f.close();
});
test("A commenter's conversation stays hidden when X swaps the thread and the comment for the author's answer", () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('bob', third, 'Why?')), `https://x.com/alice/status/${root}`);
  f.summary();
  f.doc.body.innerHTML = cell(post('alice', fourth, 'Because')) + showReplies;
  assert(!f.summary().opening && pressed(f) === 0, "Opened a commenter's conversation"); f.close();
});
test("Hidden replies in someone else's conversation stay hidden, even after the author answers there", () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('alice', reply, 'Second')) + cell(post('bob', third, 'Why?')) + cell(post('alice', fourth, 'Because')) + showReplies,
    `https://x.com/alice/status/${root}`);
  assert(!f.summary().opening && pressed(f) === 0, "Opened a commenter's conversation"); f.close();
});
test('Opening a thread presses nothing else on the page', () => {
  const press = `<button onclick="this.closest('body').dataset.pressed = 1">Press</button>`;
  for (const [where, next] of [["the thread's own post", post('alice', reply, 'Second').replace('</article>', press + '</article>')], ['an account to follow', press + press]]) {
    const f = fixture(cell(post('alice', root, 'First')) + cell(next), `https://x.com/alice/status/${root}`);
    assert(!f.summary().opening && pressed(f) === 0, 'Pressed a button in ' + where); f.close();
  }
});
test('A thread scrolls on while X loads its next posts by itself', () => {
  const f = fixture(cell(post('alice', root, 'First')) + cell(post('alice', reply, 'Second')) + cell('<div role="progressbar">Loading</div>'), `https://x.com/alice/status/${root}`);
  assert(!f.summary().opening, 'Waited for posts that only scrolling loads'); f.close();
});
test('A thread presses a button X never answers once, then stops waiting', () => {
  const ignored = cell(`<button onclick="this.closest('body').dataset.pressed = (+this.closest('body').dataset.pressed || 0) + 1">Show replies</button>`);
  for (const button of [showReplies, ignored]) {
    const f = fixture(cell(post('alice', root, 'First')) + button, `https://x.com/alice/status/${root}`);
    const now = Date.now;
    try {
      const start = now();
      assert(f.summary().opening, 'Did not wait at all');
      Date.now = () => start + 9000;
      assert(f.summary().opening, 'Gave up on a slow connection');
      Date.now = () => start + 11000;
      assert(!f.summary().opening, 'Still waiting');
      assert(pressed(f) === 1, 'Pressed ' + pressed(f) + ' times');
    } finally { Date.now = now; f.close(); }
  }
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
test('Anonymous X on a desktop names each post by its time link, which has no time element', () => {
  const head = who => `<a href="/${who}" aria-current="page"><div dir="auto">${who}</div></a>`;
  const f = fixture(`<main><article>${head('alice')}<div dir="auto" lang="en" class="whitespace-pre-wrap"><span>First post</span></div><span><a href="/alice/status/${root}" aria-current="page">2:50 PM · Mar 21, 2026</a></span></article>`
    + `<article role="none"><a href="/bob">bob</a><span><a id="r1-time" href="/bob/status/20000000000000000003">Mar 22</a></span><div dir="auto" class="whitespace-pre-wrap">Other author</div></article>`
    + `<article role="none"><a href="/alice">alice</a><span><a id="r2-time" href="/alice/status/${reply}">Mar 23</a></span><div dir="auto" class="whitespace-pre-wrap">Second post</div><a href="/alice/status/${reply}/photo/1"><span>View media</span></a></article></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(doc.title === '@alice · 2 posts', 'Wrong title: ' + JSON.stringify(doc).slice(0, 160));
  const lines = doc.blocks.map(b => b.kind === 'divider' ? '---' : b.kind === 'link' ? b.text + ' ' + b.url : b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['First post', `2:50 PM · Mar 21, 2026 https://x.com/alice/status/${root}`, '---', 'Second post', `Mar 23 https://x.com/alice/status/${reply}`]), 'Wrong thread: ' + JSON.stringify(lines));
  f.close();
});
test('Anonymous X on a desktop keeps a photo shown beside its media link, not inside it', () => {
  const f = fixture(`<main><article><a href="/alice"><img src="https://pbs.twimg.com/profile_images/1/a_normal.jpg" alt="@alice"></a><div><div inert=""><div data-slot="xds-context-menu-trigger"><img alt="Image" src="https://pbs.twimg.com/media/abc?format=jpg&amp;name=large"></div></div>`
    + `<a href="/alice/status/${root}/photo/1"><span>View media</span></a></div><span><a href="/alice/status/${root}" aria-current="page">2:02 PM · Mar 21, 2026</a></span></article></main>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  assert(JSON.stringify(doc.blocks.map(b => b.kind + ' ' + b.url)) === JSON.stringify(['image https://pbs.twimg.com/media/abc?format=jpg&name=large', `link https://x.com/alice/status/${root}`]), 'Wrong post: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
test('Anonymous X status pages capture an inline X Article instead of its empty post text', () => {
  const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap"></div><div><div data-article-part="cover"><img src="https://pbs.twimg.com/media/cover.jpg"></div><h1 data-article-part="title">What is a harness?</h1><div data-article-part="byline">6 min read</div><div data-article-part="body"><style>.x{}</style><div style="display:contents"><p>${paragraph}</p><h3>Humans use interfaces</h3><ul><li value="1">First point</li></ul></div></div></div><a href="https://m.x.com/alice/status/${root}?launch_app_store=true&ct=engagement_view_post">7:16 PM · Oct 22, 2026</a><div data-engagement-action="like">4.1K</div></article></main>`, `https://x.com/alice/status/${root}`);
  assert(f.summary().article === true, 'Did not recognize the inline X Article');
  const doc = f.capture();
  assert(doc.title === 'What is a harness?', 'Wrong title: ' + doc.title);
  assert(doc.blocks.find(b => b.kind === 'image')?.url === 'https://pbs.twimg.com/media/cover.jpg', 'Lost the Article cover');
  assert(doc.blocks.some(b => b.kind === 'heading' && b.text === 'Humans use interfaces'), 'Lost the article heading');
  assert(doc.blocks.some(b => b.kind === 'listItem' && b.text === 'First point'), 'Lost the article list');
  assert(!/6 min read|4\.1K|\.x\{\}/.test(JSON.stringify(doc.blocks)), 'Captured page chrome');
  assert(doc.readMinutes === 6, 'Wrong X Article read time: ' + doc.readMinutes); f.close();
});
test('An X Article takes its read time only from a labelled line of its header', () => {
  const minutes = (header, after = '') => {
    const f = fixture(`<main><article><div dir="auto" class="whitespace-pre-wrap"></div><div><h1 data-article-part="title">Timed</h1>${header}<div data-article-part="body"><p>${paragraph}</p></div>${after}</div></article></main>`, `https://x.com/alice/status/${root}`);
    const doc = f.capture(); f.close();
    return doc.readMinutes;
  };
  assert(minutes('<div><time>5 min</time> · <span>4 min read</span></div>') === 4, 'Took a timestamp as the read time');
  const unlabelled = minutes('<div><span>5 min</span></div>');
  assert(unlabelled === undefined, 'Took an unlabelled time as the read time: ' + unlabelled);
  const aside = minutes('<aside><span>8 min read</span></aside>');
  assert(aside === undefined, 'Took the read time of an aside: ' + aside);
  for (const excluded of ['aside', 'time', 'article']) {
    const wrapped = minutes(`<div><${excluded}><span>8 min read</span></${excluded}></div><span>4 min read</span>`);
    assert(wrapped === 4, `Took the read time of a wrapped ${excluded}: ` + wrapped);
  }
  const quoted = minutes('<article><span>7 min read</span></article>');
  assert(quoted === undefined, 'Took the read time of a quoted post: ' + quoted);
  const after = minutes('', '<div><span>9 min read</span></div>');
  assert(after === undefined, 'Took a read time from after the Article: ' + after);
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
test('A list placed straight inside another list, with no item around it, is kept one level down', () => {
  const f = fixture(`${feed}<article><h1>Packing</h1><p>${paragraph}</p><ol><li>Tent</li><ul><li>Pegs</li></ul><li>Stove</li></ol></article>`);
  const blocks = f.capture().blocks.slice(-3).map(b => [b.kind, b.text, b.marker, b.depth].join('|'));
  assert(blocks.join('\n') === 'listItem|Tent|1.|1\nlistItem|Pegs|•|2\nlistItem|Stove|2.|1', 'Wrong list: ' + blocks.join('\n'));
  f.close();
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
test('A table stays a table on a site that wraps every page in a form', () => {
  const f = fixture(`${feed}<form><article><h1>Scores</h1><p>${paragraph}</p><table><tr><th>Name</th><th>Score</th></tr><tr><td>Ann</td><td>9</td></tr></table></article></form>`);
  const table = f.capture().blocks.find(b => b.kind === 'table');
  assert(table?.text === 'Name\tScore\nAnn\t9', 'Lost the rows and columns: ' + JSON.stringify(f.capture().blocks));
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
test('A captured page names the RSS or Atom feed it declares, and only a web feed without credentials', () => {
  const rss = fixture(`${feed}<article><h1>Fed</h1><p>${paragraph}</p></article>`, 'https://example.org/blog/fed');
  assert(rss.capture().feed === 'https://example.org/rss.xml', 'Wrong feed: ' + rss.capture().feed);
  rss.close();
  const atom = fixture(`<link rel="alternate" type="application/atom+xml" href="https://user:pw@example.org/atom">${feed}<article><h1>Fed</h1><p>${paragraph}</p></article>`);
  assert(atom.capture().feed === 'https://example.org/rss.xml', 'Kept a feed with credentials: ' + atom.capture().feed);
  atom.close();
  const x = fixture(post('alice', root, 'No feed on X'), `https://x.com/alice/status/${root}`);
  assert(!('feed' in x.capture()), 'Gave an X thread a feed');
  x.close();
});
test('A blog post keeps the read time its publisher states, and gets none it cannot tie to the post', () => {
  const minutes = (head, url) => {
    const f = fixture(`${feed}${head}<article><h1>Timed</h1><p>${paragraph}</p></article>`, url);
    const doc = f.capture(); f.close();
    return doc.readMinutes;
  };
  const posting = (url, time) => `{"@type": "BlogPosting", "url": "${url}"${time ? `, "timeRequired": "${time}"` : ''}}`;
  assert(minutes('<span data-testid="storyReadTime">5 min read</span>') === 5, 'Wrong Medium read time');
  assert(minutes('<span class="byline-reading-time"><span>•</span> 1 min read</span>') === 1, 'Wrong Ghost read time');
  assert(minutes('<span class="gh-article-meta-length"><span>—</span> 4 min read</span>') === 4, 'Wrong Ghost Source read time');
  assert(minutes('<div class="wp-block-post-time-to-read">6 minutes</div>') === 6, 'Wrong WordPress read time');
  assert(minutes('<p class="yoast-reading-time__wrapper"><span>Estimated reading time: </span><span>7</span><span> minutes</span></p>') === 7, 'Wrong Yoast read time');
  assert(minutes('<span class="byline-reading-time"></span><span class="byline-reading-time">3 min read</span>') === 3, 'Stopped at an empty byline');
  assert(minutes('<meta name="twitter:label1" content="Written by"><meta name="twitter:data1" content="Ann"><meta name="twitter:label2" content="Est. reading time"><meta name="twitter:data2" content="8 minutes">') === 8, 'Wrong Twitter card read time');
  assert(minutes('<script type="application/ld+json">{"@graph": [{"@type": "WebPage", "timeRequired": "PT3M"}, {"@type": "BlogPosting", "timeRequired": "PT1H5M"}]}</script>') === 65, 'Wrong JSON-LD read time');
  assert(minutes('<script type="application/ld+json">{"@type": "BlogPosting", "timeRequired": "PT4M30S"}</script>') === 5, 'Wrong JSON-LD read time in seconds');
  assert(minutes('<script type="application/ld+json">{"@type": "Article", "wordCount": 1000}</script>') === 5, 'Wrong JSON-LD word count read time');
  assert(minutes(`<script type="application/ld+json">[${posting('https://example.org/related', 'PT14M')}, ${posting('https://example.org/post', 'PT4M')}]</script>`) === 4, 'Missed the read time of the article the page names');
  const preloads = (slug, words) => `<script id="preloads-json" type="application/json">${JSON.stringify(JSON.stringify({post: {slug, wordcount: words}}))}</script>`;
  assert(minutes(preloads('timed', 3290), 'https://writer.substack.com/p/timed') === 16, 'Wrong Substack word count read time');
  const otherPost = minutes(preloads('other', 3290), 'https://writer.substack.com/p/timed');
  assert(otherPost === undefined, 'Took the word count of another Substack post: ' + otherPost);
  const none = minutes('<p>A 5 min read about patience.</p><span class="byline-reading-time">A quick read</span>');
  assert(none === undefined, 'Took a read time the page does not state: ' + none);
  const negative = minutes('<span class="byline-reading-time">-5 min read</span>');
  assert(negative === undefined, 'Took a negative read time: ' + negative);
  const related = minutes('<script type="application/ld+json">[{"@type": "BlogPosting", "headline": "Related", "timeRequired": "PT14M"}, {"@type": "BlogPosting", "headline": "Timed", "timeRequired": "PT4M"}]</script>');
  assert(related === undefined, 'Took a read time from one of several articles the page declares: ' + related);
  const untimed = minutes(`<script type="application/ld+json">[${posting('https://example.org/related', 'PT12M')}, ${posting('https://example.org/post')}]</script>`);
  assert(untimed === undefined, 'Gave an untimed article the read time of a related one: ' + untimed);
  const elsewhere = minutes(`<script type="application/ld+json">${posting('/related', 'PT18M')}</script>`);
  assert(elsewhere === undefined, 'Took the read time of the one article the page declares for another page: ' + elsewhere);
  const page = minutes('<script type="application/ld+json">{"@type": "BlogPosting", "mainEntityOfPage": {"@type": "WebPage", "url": "https://example.org/other"}, "timeRequired": "PT19M"}</script>');
  assert(page === undefined, 'Took the read time of an article whose page object names another page: ' + page);
  for (const shape of ['"url": ["/other"]', '"url": {"@id": "/other"}', '"mainEntityOfPage": [{"url": "/other"}]']) {
    const listed = minutes(`<script type="application/ld+json">{"@type": "Article", ${shape}, "timeRequired": "PT18M"}</script>`);
    assert(listed === undefined, `Took the read time of an article naming another page as ${shape}: ` + listed);
  }
  assert(minutes('<script type="application/ld+json">{"@type": "Article", "@id": "_:b0", "timeRequired": "PT2M"}</script>') === 2, 'Read a blank node as another page');
  const fragment = minutes('<script type="application/ld+json">[{"@type": "BlogPosting", "@id": "#related", "timeRequired": "PT14M"}, {"@type": "BlogPosting"}]</script>');
  assert(fragment === undefined, 'Took the read time of a related article that names only a fragment: ' + fragment);
  const loop = minutes('<ul class="wp-block-post-template"><li class="wp-block-post"><a href="/other">Other post</a><span class="wp-block-post-time-to-read">12 minutes</span></li></ul>');
  assert(loop === undefined, 'Took the read time of a post WordPress lists beside it: ' + loop);
  const nested = minutes('<script type="application/ld+json">{"@type": "Article", "mainEntityOfPage": {"url": ["/other"]}, "timeRequired": "PT18M"}</script>');
  assert(nested === undefined, 'Took the read time of an article whose page node lists another page: ' + nested);
  const sidebar = minutes('<aside><a href="/other">Other post</a><span class="byline-reading-time">6 min read</span></aside>');
  assert(sidebar === undefined, 'Took the read time of a post in the sidebar: ' + sidebar);
});
test('A quoted post keeps its text and author beside the thread, referenced from its placeholder', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">alice</div><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Look at this</div><div data-testid="quoteTweet"><div data-testid="User-Name">Bob Builder @bob</div><a href="/bob/status/30000000000000000003"><time datetime="2026-10-19">Yesterday</time></a><div data-testid="tweetText">Quoted <a href="https://example.org/q">words</a></div></div></article>`, `https://x.com/alice/status/${root}`);
  const doc = f.capture();
  const placeholder = doc.blocks.find(b => b.text === '[Quoted post — see original]');
  assert(placeholder && placeholder.quote === 0, 'Placeholder does not reference its quote: ' + JSON.stringify(placeholder));
  assert(placeholder.url === 'https://x.com/bob/status/30000000000000000003', 'Placeholder is not linked: ' + JSON.stringify(placeholder));
  assert(!doc.blocks.some(b => b.text.includes('Quoted words')), 'Captured quoted text');
  assert(JSON.stringify(doc.quotes) === JSON.stringify([{author: 'bob', text: 'Quoted words', url: 'https://x.com/bob/status/30000000000000000003'}]), 'Wrong quotes: ' + JSON.stringify(doc.quotes));
  f.close();
  const unlinked = fixture(`<article data-testid="tweet"><a href="https://x.com/alice/status/${root}"><time datetime="2026-10-20">Today</time></a><div data-testid="tweetText">Look</div><div data-testid="quoteTweet"><div data-testid="User-Name">Carol @carol</div><div data-testid="tweetText">Unlinked words</div></div></article>`, `https://x.com/alice/status/${root}`);
  assert(JSON.stringify(unlinked.capture().quotes) === JSON.stringify([{author: 'carol', text: 'Unlinked words'}]), 'Wrong unlinked quote: ' + JSON.stringify(unlinked.capture().quotes));
  unlinked.close();
  const plain = fixture(post('alice', root, 'No quote'), `https://x.com/alice/status/${root}`);
  assert(!('quotes' in plain.capture()), 'Added quotes to a thread without any');
  plain.close();
});
// Signed-in X as of December 2026: a quote is a link holding its author's name, with no test ID or time link of its own.
const signedIn = (id, text, extra = '') => `<article data-testid="tweet"><div data-testid="User-Name">Alice @alice</div><div><div data-testid="tweetText" dir="auto">${text}</div>${extra}</div><a href="/alice/status/${id}"><time datetime="2026-12-04">Today</time></a></article>`;
const threadUrl = `https://x.com/alice/status/${root}`;
test('A quote on a signed-in page keeps its words and picture apart from the post quoting it', () => {
  const quote = '<div role="link" tabindex="0"><div data-testid="User-Name">June @june<div><time>Dec 4</time></div></div><div data-testid="tweetText">June wrote this</div><a href="/june/status/30000000000000000003/photo/1"><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/JUNE?format=jpg&name=small"></div></a></div>';
  const f = fixture(signedIn(root, 'Alice wrote this', quote), threadUrl), doc = f.capture(); f.close();
  assert(!doc.blocks.some(b => b.text.includes('June wrote')), 'Gave the quote to its quoter: ' + JSON.stringify(doc.blocks));
  const pictures = doc.blocks.filter(b => b.kind === 'image');
  assert(pictures.length === 1 && pictures[0].url === 'https://pbs.twimg.com/media/JUNE?format=jpg&name=large' && pictures[0].ofQuote === true, 'Lost the picture or whose it is: ' + JSON.stringify(pictures));
  assert(JSON.stringify(doc.quotes) === JSON.stringify([{author: 'june', text: 'June wrote this', url: 'https://x.com/june/status/30000000000000000003'}]), 'Wrong quote: ' + JSON.stringify(doc.quotes));
});
// How a signed-in page draws an @name, and a long link with the parts of its address it hides.
const nameBox = who => `<div style="display:inline-flex"><span style="display:block"><a href="/${who}">@${who}</a></span></div>`;
const longLink = '<a href="https://t.co/abc" style="position:relative"><span aria-hidden="true" style="position:absolute;opacity:0">https://</span>example.org/essays/beyond-<span aria-hidden="true" style="position:absolute;opacity:0">retrieval?lang=en</span><span aria-hidden="true">…</span></a>';
test('Names and long links on a signed-in page stay in their line, as X shows them', () => {
  const f = fixture(signedIn(root, `<span>Work at </span>${nameBox('bob')}<span> with </span>${nameBox('carol')}<span>.\n\nRead </span>${longLink}<span>\nThe end</span>`).replace('dir="auto"', 'dir="auto" style="white-space:pre-wrap"'), threadUrl);
  const block = f.capture().blocks.find(b => b.kind === 'text'); f.close();
  assert(block.text === 'Work at @bob with @carol.\n\nRead example.org/essays/beyond-…\nThe end', 'Wrong text: ' + JSON.stringify(block.text));
  assertRuns(block.runs, [{text: 'Work at '}, {text: '@bob', url: 'https://x.com/bob'}, {text: ' with '}, {text: '@carol', url: 'https://x.com/carol'},
    {text: '.\n\nRead '}, {text: 'example.org/essays/beyond-…', url: 'https://t.co/abc'}, {text: '\nThe end'}]);
});
test('Names and long links in a quote on a signed-in page stay in their line', () => {
  const quote = `<div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText"><span>Ask </span>${nameBox('bob')}<span> about </span>${longLink}</div></div>`;
  const f = fixture(signedIn(root, 'Alice wrote this', quote), threadUrl), doc = f.capture(); f.close();
  assert(doc.quotes[0].text === 'Ask @bob about example.org/essays/beyond-…', 'Wrong quote: ' + JSON.stringify(doc.quotes));
});
test('A bookmark on a signed-in page lists names and long links in their line', () => {
  const f = fixture(signedIn(root, `<span>Ask </span>${nameBox('bob')}<span> about </span>${longLink}`), 'https://x.com/i/bookmarks');
  const listed = JSON.parse(f.doc.defaultView.__xaveCollector.bookmarks()); f.close();
  assert(listed[0]?.text === 'Ask @bob about example.org/essays/beyond-…', 'Wrong bookmark text: ' + JSON.stringify(listed));
});
test('A quote does not take the words or picture of a post it quotes, and its handle is not read from its name', () => {
  const photo = (who, id, name) => `<a href="/${who}/status/${id}/photo/1"><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/${name}?format=jpg&name=small"></div></a>`;
  const inner = `<div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">June wrote this</div>${photo('june', '30000000000000000003', 'JUNE')}</div>`;
  const bare = `<article><div data-testid="tweetText">June wrote this</div>${photo('june', '30000000000000000003', 'JUNE')}</article>`;
  const quote = `<div role="link"><div data-testid="User-Name"><span>Bob @work</span> <span>@bob</span></div><time>Dec 4</time>${photo('bob', '30000000000000000004', 'BOB')}${inner}${bare}</div>`;
  const f = fixture(signedIn(root, 'Alice wrote this', quote), threadUrl), doc = f.capture(); f.close();
  assert(!/June wrote|JUNE/.test(JSON.stringify(doc)), 'Gave a nested quote to the quote around it: ' + JSON.stringify(doc));
  assert(doc.blocks.some(b => b.ofQuote && b.url.includes('BOB')) && doc.blocks.some(b => b.url === 'https://x.com/bob/status/30000000000000000004'), 'Lost the quote or its link: ' + JSON.stringify(doc.blocks));
});
test('A quote inside a short signed-in X Article is kept as a quote and counts as its text', () => {
  const words = 'June wrote this. '.repeat(8).trim();
  const f = xArticle('Notes', `<p>Read this.</p><div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">${words} <img alt="🎉" src="https://abs-0.twimg.com/emoji/v2/svg/1f389.svg"></div></div>`);
  const doc = f.capture(); f.close();
  assert(!doc.blocks?.some(b => b.text.includes('June wrote')) && doc.quotes?.[0].author === 'june', 'Gave the quote to the Article: ' + JSON.stringify(doc));
  assert(doc.quotes[0].text === words + ' 🎉', 'Lost the emoji: ' + doc.quotes[0].text);
  const brief = xArticle('Notes', `<p>${'An intro of some length. '.repeat(4).slice(0, 89)}</p><div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">Great!</div></div>`);
  assert(!brief.capture().error, 'Refused an Article for its short quote'); brief.close();
  const named = xArticle('Notes', `<p>${'x'.repeat(70)}</p><div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">The measure passed.</div></div>`);
  assert(!named.capture().error, 'Refused an Article whose text and quote are long enough together'); named.close();
});
test('A quoted video is saved once, as a still that links to the post showing it', () => {
  const quote = '<div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><video poster="https://pbs.twimg.com/media/CLIP.jpg"></video><img src="https://pbs.twimg.com/media/CLIP?format=jpg&name=small"></div>';
  const f = fixture(signedIn(root, 'First') + signedIn(reply, 'Watch this', quote), threadUrl), doc = f.capture(); f.close();
  const stills = doc.blocks.filter(b => b.ofQuote);
  assert(stills.length === 1 && stills[0].link === `https://x.com/alice/status/${reply}`, 'Wrong stills: ' + JSON.stringify(stills));
});
test('A profile card in a post is not a quote and does not hide the quote after it', () => {
  const cards = '<div role="link"><div data-testid="User-Name">Carol @carol</div></div><div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">June wrote this</div></div>';
  const f = fixture(signedIn(root, 'Meet Carol', cards), threadUrl), doc = f.capture(); f.close();
  assert(doc.quotes?.length === 1 && doc.quotes[0].author === 'june', 'Lost the quote: ' + JSON.stringify(doc));
});
test('A post with no words of its own does not take the words it quotes', () => {
  const f = fixture(`<article data-testid="tweet"><div data-testid="User-Name">Alice @alice</div><div role="link" tabindex="0"><div data-testid="User-Name">June @june</div><div data-testid="tweetText">June wrote this</div></div><a href="/alice/status/${root}"><time datetime="2026-12-04">Today</time></a></article>`, threadUrl);
  const doc = f.capture(); f.close();
  assert(!doc.blocks.some(b => b.text.includes('June wrote')), 'Gave the quote to its quoter: ' + JSON.stringify(doc.blocks));
  assert(doc.quotes?.[0].author === 'june' && doc.quotes[0].text === 'June wrote this', 'Lost the quote: ' + JSON.stringify(doc.quotes));
});
test('An anonymous page saves a post that quotes another', () => {
  const link = (who, id) => `<a href="https://m.x.com/${who}/status/${id}?launch_app_store=true&ct=engagement_view_post">Dec 4</a>`;
  const words = text => `<div dir="auto" class="whitespace-pre-wrap"><span>${text}</span></div>`;
  const f = fixture(`<article>${words('Alice wrote this')}<div role="link">${link('june', '30000000000000000003')}<article><div dir="auto">June</div>${words('June wrote this')}</article></div>${link('alice', root)}</article>`, threadUrl);
  const doc = f.capture(); f.close();
  assert(doc.blocks?.[0].text === 'Alice wrote this', 'Did not save the post: ' + JSON.stringify(doc));
  assert(JSON.stringify(doc.quotes) === JSON.stringify([{author: 'june', text: 'June wrote this', url: 'https://x.com/june/status/30000000000000000003'}]), 'Wrong quote: ' + JSON.stringify(doc.quotes));
});
test('A quote of only a picture or video keeps its author', () => {
  const photo = '<a href="/june/status/30000000000000000003/photo/1"><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/JUNE?format=jpg&name=small"></div></a>';
  const video = '<video style="width:200px;height:200px" poster="https://pbs.twimg.com/amplify_video_thumb/1/img/A.jpg"></video>';
  for (const media of [photo, video]) {
    const f = fixture(signedIn(root, 'Alice wrote this', `<div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time>${media}</div>`), threadUrl);
    const doc = f.capture(); f.close();
    const at = doc.blocks.findIndex(b => b.quote === 0);
    assert(doc.quotes?.[0].author === 'june' && doc.blocks[at + 1].ofQuote, 'Lost whose picture it is: ' + JSON.stringify(doc));
  }
});
test('A quote of only a photo without a time is not the poster\'s', () => {
  const f = fixture(signedIn(root, 'Alice wrote this', '<div role="link"><div data-testid="User-Name">June @june</div><div data-testid="tweetPhoto"><img src="https://pbs.twimg.com/media/JUNE?format=jpg&name=small"></div></div>'), threadUrl);
  const doc = f.capture(); f.close();
  assert(doc.quotes?.[0].author === 'june' && doc.blocks.find(b => b.kind === 'image').ofQuote, 'Gave the photo to its quoter: ' + JSON.stringify(doc));
});
test('An anonymous quote on a desktop is named by its time link', () => {
  const words = text => `<div dir="auto" class="whitespace-pre-wrap"><span>${text}</span></div>`;
  const f = fixture(`<article>${words('Alice wrote this')}<div role="link"><article>${words('June wrote this')}<a id="q-time" href="/june/status/30000000000000000003">Dec 4</a></article></div><a href="/alice/status/${root}" aria-current="page">Dec 5</a></article>`, threadUrl);
  const doc = f.capture(); f.close();
  assert(doc.quotes?.[0].author === 'june', 'Lost the author: ' + JSON.stringify(doc.quotes));
});
test('An anonymous quote is saved without the button of its long post', () => {
  const link = (who, id) => `<a href="https://m.x.com/${who}/status/${id}?ct=engagement_view_post">Dec 4</a>`;
  const words = (text, more = '') => `<div dir="auto" class="whitespace-pre-wrap"><span>${text}</span>${more}</div>`;
  const f = fixture(`<article>${words('Alice wrote this')}<div role="link">${link('june', '30000000000000000003')}<article>${words('June wrote', '<button>Show more</button>')}</article></div>${link('alice', root)}</article>`, threadUrl);
  const doc = f.capture(); f.close();
  assert(doc.quotes[0].text === 'June wrote', 'Kept the button: ' + doc.quotes[0].text);
});
test('A quote does not link to the post of another author whose photo it shows', () => {
  const f = fixture(signedIn(root, 'Alice wrote this', '<div role="link"><div data-testid="User-Name">June @june</div><time>Dec 3</time><div data-testid="tweetText">June wrote</div><a href="/carol/status/30000000000000000003/photo/1"><div data-testid="tweetPhoto"><img width="220" height="220" src="https://pbs.twimg.com/media/CAROL?name=small"></div></a></div>'), threadUrl);
  const doc = f.capture(); f.close();
  assert(doc.quotes[0].author === 'june' && !doc.quotes[0].url, 'Linked to another post: ' + JSON.stringify(doc.quotes));
});
const wait = ms => new Promise(done => setTimeout(done, ms));
// As the app does, asks again while the capture is pending.
const settled = async f => {
  let doc = f.capture();
  for (let i = 0; doc.pending && i < 60; i++) { await wait(100); doc = f.capture(true); }
  f.close();
  return doc;
};
const showMore = `<button data-testid="tweet-text-show-more-link" onclick="setTimeout(() => document.querySelector('[data-testid=tweetText]').textContent = 'It rose from 7.5% to 30%.', 200); this.remove()">Show more</button>`;
testAsync('A long post X cuts is opened and saved whole', async () => {
  const f = fixture(signedIn(root, 'It rose from 7.5% to', showMore), threadUrl);
  const texts = (await settled(f)).blocks.map(b => b.text);
  assert(texts[0] === 'It rose from 7.5% to 30%.' && !texts.some(t => t.includes('cut off')), 'Saved a cut post: ' + JSON.stringify(texts));
});
testAsync('A long post X draws cut again is opened again', async () => {
  const f = fixture(signedIn(root, 'It rose from 7.5% to', `<button data-testid="tweet-text-show-more-link" onclick="this.value++; if (this.value > 2) document.querySelector('[data-testid=tweetText]').textContent = 'It rose from 7.5% to 30%.'">Show more</button>`), threadUrl);
  const doc = await settled(f);
  assert(doc.blocks[0].text === 'It rose from 7.5% to 30%.' && !doc.cut, 'Left the post cut: ' + JSON.stringify(doc));
});
testAsync('A post that stays cut says so and leaves out the button on it', async () => {
  const f = fixture(`<article><div dir="auto" class="whitespace-pre-wrap"><span>It rose from 7.5% to</span><button>Show more</button></div><a href="/alice/status/${root}"><time datetime="2026-12-04">Today</time></a></article>`, threadUrl);
  const doc = await settled(f), blocks = doc.blocks;
  assert(doc.cut === true, 'Did not mark the capture incomplete');
  assert(blocks[0].text === 'It rose from 7.5% to', 'Wrong words: ' + JSON.stringify(blocks));
  assert(blocks[1].text === '[Post cut off — see original]' && blocks[1].url === threadUrl, 'Did not say the post is cut: ' + JSON.stringify(blocks));
});
testAsync('A long post whose button outlasts the wait for its text is not marked cut off', async () => {
  const f = fixture(signedIn(root, 'It rose from 7.5% to', `<button data-testid="tweet-text-show-more-link" onclick="document.querySelector('[data-testid=tweetText]').textContent = 'It rose from 7.5% to 30%.'">Show more</button>`), threadUrl);
  const doc = await settled(f);
  assert(doc.blocks[0].text === 'It rose from 7.5% to 30%.' && !doc.cut && !JSON.stringify(doc).includes('cut off'), 'Marked a whole post cut off: ' + JSON.stringify(doc));
});
testAsync('A cut post with a link does not end with its button', async () => {
  const f = fixture(`<article><div dir="auto" class="whitespace-pre-wrap"><span>See <a href="https://t.co/x">the bill</a> and</span><button>Show more</button></div><a href="/alice/status/${root}"><time datetime="2026-12-04">Today</time></a></article>`, threadUrl);
  const runs = (await settled(f)).blocks[0].runs.map(run => run.text).join('|');
  assert(runs === 'See |the bill| and', 'Wrong words: ' + runs);
});
testAsync('A cut post keeps its own words that match its button', async () => {
  const f = fixture(`<article><div dir="auto" class="whitespace-pre-wrap"><span>To read it all <img alt="👉" src="https://abs-0.twimg.com/emoji/v2/svg/1f449.svg"> click Show more</span><button>Show more</button></div><a href="/alice/status/${root}"><time datetime="2026-12-04">Today</time></a></article>`, threadUrl);
  const text = (await settled(f)).blocks[0].text;
  assert(text === 'To read it all 👉 click Show more', 'Wrong words: ' + text);
});
test('A post drawn before its text saves once the text is there', () => {
  const f = fixture(signedIn(root, '', '<button data-testid="tweet-text-show-more-link">Show more</button><div data-testid="tweetPhoto"><img style="width:200px;height:200px" src="https://pbs.twimg.com/media/CARD?name=small"></div>'), threadUrl);
  f.summary();
  f.doc.querySelector('[data-testid=tweetText]').textContent = 'All of it';
  f.doc.querySelector('button').remove();
  const doc = f.capture(); f.close();
  assert(doc.blocks?.[0].text === 'All of it' && !doc.cut, 'Did not save it: ' + JSON.stringify(doc));
});
const photographed = '<div data-testid="tweetPhoto"><img style="width:200px;height:200px" src="https://pbs.twimg.com/media/CARD?name=small"></div>';
testAsync('A long post whose text comes only once its button is clicked is saved whole', async () => {
  const f = fixture(signedIn(root, '', showMore + photographed), threadUrl);
  const doc = await settled(f);
  assert(doc.blocks?.[0].text === 'It rose from 7.5% to 30%.' && !doc.cut, 'Did not wait for its text: ' + JSON.stringify(doc));
});
testAsync('A post whose text never comes says so', async () => {
  const f = fixture(signedIn(root, '', '<button data-testid="tweet-text-show-more-link">Show more</button>' + photographed), threadUrl);
  const doc = await settled(f);
  assert(doc.cut === true && doc.blocks[0].text === '[Post cut off — see original]' && doc.blocks[1].kind === 'image', 'Saved it without a word: ' + JSON.stringify(doc));
});
testAsync('A reply that shows only its button at first is opened, and one that stays so is marked', async () => {
  const reply = button => signedIn('20000000000000000002', '', button).replace('data-testid="tweetText"', 'data-testid="tweetText" class="reply"');
  const opens = fixture(signedIn(root, 'First') + reply(`<button data-testid="tweet-text-show-more-link" onclick="setTimeout(() => document.querySelector('.reply').textContent = 'All of the reply', 200); this.remove()">Show more</button>`), threadUrl);
  const stays = fixture(signedIn(root, 'First') + reply('<button data-testid="tweet-text-show-more-link">Show more</button>'), threadUrl);
  const [whole, cut] = (await Promise.all([settled(opens), settled(stays)])).map(doc => doc.blocks.map(b => b.text));
  assert(whole.includes('All of the reply') && !whole.some(t => t?.includes('cut off')), 'Lost the reply: ' + JSON.stringify(whole));
  assert(cut.includes('[Post cut off — see original]'), 'Left the reply out without a word: ' + JSON.stringify(cut));
});
testAsync('A linked post that shows only its button is not saved', async () => {
  const f = fixture(signedIn(root, '', '<button data-testid="tweet-text-show-more-link">Show more</button>'), threadUrl);
  assert(!f.summary().linked, 'Took it for loaded');
  assert((await settled(f)).error, 'Saved an empty post');
});
test('A button X keeps hidden does not mark a post cut', () => {
  const f = fixture(signedIn(root, 'All of it', '<button hidden data-testid="tweet-text-show-more-link">Show more</button>'), threadUrl);
  const doc = f.capture(); f.close();
  assert(!doc.pending && !doc.cut && doc.blocks[0].text === 'All of it', 'Marked a whole post cut off: ' + JSON.stringify(doc));
});
test('Only the button that opens a long post is pressed', () => {
  const f = fixture(`<article><div dir="auto" class="whitespace-pre-wrap"><span>All of it</span><button onclick="this.dataset.pressed = 1">Translate post</button></div><a href="/alice/status/${root}"><time datetime="2026-12-04">Today</time></a></article>`, threadUrl);
  const doc = f.capture(), pressed = f.doc.querySelector('[data-pressed]'); f.close();
  assert(!pressed && !doc.pending && !JSON.stringify(doc).includes('cut off'), 'Took another button for it: ' + JSON.stringify(doc));
});
test('A picture X shows small is saved from its large version', () => {
  const picture = src => `<div data-testid="tweetPhoto"><img style="width:200px;height:200px" src="${src}"></div>`;
  const f = fixture(signedIn(root, 'Cards', picture('https://pbs.twimg.com/media/CARD?format=png&name=small') + picture('https://example.org/a.png?name=small')), threadUrl);
  const urls = f.capture().blocks.filter(b => b.kind === 'image').map(b => b.url); f.close();
  assert(JSON.stringify(urls) === JSON.stringify(['https://pbs.twimg.com/media/CARD?format=png&name=large', 'https://example.org/a.png?name=small']), 'Wrong links: ' + urls);
});
test('The line under a title is saved above the post', () => {
  const substack = fixture(`${feed}<article><div class="post-header"><h1 class="post-title">Friction</h1><h3 class="subtitle">Six patterns for judgment.</h3></div><div class="available-content"><div class="body markup"><p>${paragraph}</p></div></div></article>`, 'https://example.org/p/friction');
  assert(substack.capture().blocks[0].text === 'Six patterns for judgment.', 'Lost the Substack subtitle'); substack.close();
  const newer = fixture(`${feed}<article><p class="dt-post-header-subtitle">Seven more patterns.</p><h1 class="post-title">Friction</h1><div class="available-content"><div class="body markup"><p>${paragraph}</p></div></div></article>`, 'https://example.org/p/friction');
  assert(newer.capture().blocks[0].text === 'Seven more patterns.', 'Lost the subtitle in Substack\'s newer header'); newer.close();
  const declared = body => fixture(`<meta property="og:type" content="article"><div><h1>Reviews</h1><p class="standfirst">Reverts fell by two thirds.</p></div><div class="prose">${body}</div><div><p>Next post</p></div>`);
  const f = declared(`<p>${paragraph}</p>`);
  assert(f.capture().blocks[0].text === 'Reverts fell by two thirds.', 'Lost the standfirst'); f.close();
  // The tab can name the site after the title, or the site before the post, whose name isn't the post's title.
  for (const [name, tab, kept] of [['Tools', 'Tools | Example', true], ['Tools', 'Tools|Example', true], ['Example', 'Tools | Example', false]]) {
    const above = fixture(`${feed}<header><h1>${name}</h1><p class="standfirst">What we use.</p></header><article><p>${paragraph}</p></article>`, 'https://example.org/blog/tools');
    above.doc.title = tab;
    assert((above.capture().blocks[0].text === 'What we use.') === kept, 'Wrong line under ' + name); above.close();
  }
  const repeated = declared(`<p>Reverts fell by two thirds.</p><p>${paragraph}</p>`);
  assert(repeated.capture().blocks.filter(b => b.text === 'Reverts fell by two thirds.').length === 1, 'Saved the line twice'); repeated.close();
  const teaser = fixture(`<meta property="og:type" content="article"><div><h1>School budget</h1><h3>Fire downtown</h3><p class="standfirst">Crews worked all night.</p></div><div class="prose"><p>${paragraph}</p></div>`);
  assert(!JSON.stringify(teaser.capture().blocks).includes('Crews'), 'Took the line under another title'); teaser.close();
  const loading = declared('<p>Loading</p>');
  loading.doc.querySelector('.standfirst').textContent = paragraph;
  assert(!loading.summary().article, 'Took the line under the title for the loaded post'); loading.close();
});
const essay = [1, 2, 3].map(n => `<p>Paragraph ${n}. ${paragraph}</p>`).join('');
const longComments = count => `<div class="comments">${Array.from({length: count}, (_, i) => `<p class="comment-text">Comment ${i + 1}. ${paragraph}${paragraph}</p>`).join('')}</div>`;
test('A page without a feed saves its one readable article and leaves out the page around it', () => {
  const f = fixture(`<header><nav><a href="/">Home</a></nav></header><main><h1>Why plain text lasts</h1><div class="byline">By Dana</div><div class="story">${essay}</div><aside><p>${'Sidebar promo text that should not count. '.repeat(3)}</p></aside></main><footer><p>${'Footer text about the site and its owners. '.repeat(3)}</p></footer>`, 'https://example.org/2026/plain-text');
  const summary = f.summary();
  assert(summary.article === true && summary.refused === false && summary.paywall === false, 'Wrong summary: ' + JSON.stringify(summary));
  const doc = f.capture();
  assert(doc.title === 'Why plain text lasts', 'Wrong title: ' + doc.title);
  const text = JSON.stringify(doc.blocks);
  assert(text.includes('Paragraph 1.') && text.includes('Paragraph 3.'), 'Lost the article: ' + text.slice(0, 120));
  assert(!/Home|Sidebar promo|Footer text/.test(text), 'Captured the page around the article');
  assert(!('feed' in doc), 'Named a feed the page does not declare');
  f.close();
});
test('A page without a feed that lists posts, or holds too little text, is refused', () => {
  const cards = [1, 2, 3, 4].map(n => `<div class="card"><h2><a href="/posts/${n}">Post ${n}</a></h2><p>${paragraph}</p></div>`).join('');
  const index = fixture(`<main><h1>Blog</h1><div class="posts">${cards}</div></main>`, 'https://example.org/blog');
  assert(index.summary().refused === true && index.summary().article === false, 'Did not refuse an index: ' + JSON.stringify(index.summary()));
  assert(!!index.capture().error, 'Saved an index page');
  index.close();
  const anchors = fixture(`<main><h1>Guide</h1>${[1, 2, 3].map(n => `<h2 id="s${n}"><a href="#s${n}">Section ${n}</a></h2><p>${paragraph}</p>`).join('')}</main>`, 'https://example.org/guide');
  assert(!anchors.capture().error, 'Took headings linked to their own sections for an index');
  anchors.close();
});
const section = (name, count) => `<section><h2>${name}</h2>${Array.from({length: count}, (_, i) => `<p>${name} ${i + 1}. ${paragraph}</p>`).join('')}</section>`;
test('An article split into sections saves its introduction and every section', () => {
  const f = fixture(`<main><h1>Feature toggles</h1><div class="paper"><p>Introduction. ${paragraph}</p>${section('History', 6)}${section('Categories', 2)}${section('Closing', 1)}</div></main>`
    + `<div class="promo"><p>${'About this site and the people who run it. '.repeat(3)}</p></div>`, 'https://example.org/articles/toggles');
  assert(f.summary().articleLength > 3500, 'Counted only part of the article: ' + f.summary().articleLength);
  const doc = f.capture(), text = JSON.stringify(doc.blocks);
  assert(doc.title === 'Feature toggles', 'Wrong title: ' + doc.title);
  assert(doc.blocks[0].text.startsWith('Introduction.'), 'Lost the introduction');
  assert(doc.blocks.filter(b => b.kind === 'heading').map(b => b.text).join(',') === 'History,Categories,Closing', 'Lost a section');
  assert(text.includes('History 6.') && text.includes('Categories 2.') && text.includes('Closing 1.'), 'Lost section text');
  assert(!text.includes('About this site'), 'Captured the page around the article');
  f.close();
});
test('A split article keeps its own title under the site\'s or book\'s name', () => {
  for (const [top, tab, title, kept] of [['The Book', 'What Is Ownership? - The Book', 'What Is Ownership?', 'The Book,The Stack,Moving'],
    ['My Weblog', 'Notes on moving house | My Weblog', 'Notes on moving house | My Weblog', 'What Is Ownership?,The Stack,Moving']]) {
    const f = fixture(`<main><h1>${top}</h1>${section('What Is Ownership?', 3)}${section('The Stack', 1)}<section><h1>Moving</h1><p>${paragraph}</p></section></main>`, 'https://example.org/book/ownership.html');
    f.doc.title = tab;
    const doc = f.capture(), headings = doc.blocks.filter(b => b.kind === 'heading').map(b => b.text).join(',');
    assert(doc.title === title, 'Wrong title under ' + tab + ': ' + doc.title);
    assert(headings === kept, 'Lost a section or repeated the title: ' + headings);
    f.close();
  }
});
test('A split article inside an element named for its paywall still saves when tapped', () => {
  const f = fixture(`<main><h1>Scoop</h1><div class="lead"><p>Lead. ${paragraph}</p><p>More lead. ${paragraph}</p></div><div class="paywall-content">${section('Report', 3)}</div></main>`, 'https://news.example.org/scoop');
  assert(f.summary().paywall === true, 'Did not wait for a tap');
  const doc = f.capture();
  assert(!doc.error && JSON.stringify(doc.blocks).includes('Report 3.'), 'Lost the article: ' + JSON.stringify(doc).slice(0, 120));
  f.close();
});
test('An article beside a list of other posts saves without the list', () => {
  const more = [1, 2, 3].map(n => `<div><h3><a href="/posts/${n}">Other post ${n}</a></h3><p>${paragraph}</p></div>`).join('');
  const f = fixture(`<main><h1>Why plain text lasts</h1><div class="story">${essay}</div><div class="more">${more}</div></main>`, 'https://example.org/2026/plain-text');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Paragraph 3.') && !text.includes('Other post'), 'Saved the wrong part of the page: ' + text.slice(0, 120));
  f.close();
});
test('A page without a feed saves its post, not the longer comments under it', () => {
  const comments = Array.from({length: 12}, (_, i) => `<p class="comment-text">Comment ${i + 1}. ${paragraph}</p>`).join('');
  const f = fixture(`<main><div class="page"><h1>Why plain text lasts</h1><div class="story">${essay}</div><div class="comments">${comments}</div></div></main>`, 'https://example.org/2026/plain-text');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Paragraph 1.') && text.includes('Paragraph 3.'), 'Lost the post');
  assert(!text.includes('Comment 1.'), 'Saved the comments');
  f.close();
});
test('A page without a feed saves its post when only a reply form marks the longer comments under it', () => {
  const f = fixture(`<main><div class="page"><h1>Why plain text lasts</h1><div class="story">${essay}</div><section id="comments"><form><textarea name="comment"></textarea></form><div>${`<p>Reader. ${paragraph}</p>`.repeat(12)}</div></section></div></main>`, 'https://example.org/2026/plain-text');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Paragraph 3.') && !text.includes('Reader.'), 'Saved the comments');
  f.close();
});
test('A split article with a few comments under it saves every section', () => {
  const f = fixture(`<main class="has-related-content"><h1>Feature toggles</h1><div class="paper">${section('History', 2)}${section('Closing', 1)}<div class="comments"><p>Comment 1. ${paragraph}</p><p>Comment 2. ${paragraph}</p></div></div></main>`, 'https://example.org/articles/toggles');
  const text = JSON.stringify(f.capture().blocks || '');
  assert(text.includes('History 2.') && text.includes('Closing 1.'), 'Lost a section: ' + text.slice(0, 120));
  f.close();
});
test('A list of posts with comments under some of them is refused', () => {
  const posts = [3, 1, 1].map((count, n) => `<div><h2><a href="/posts/${n}">Post ${n}</a></h2>${`<p>${paragraph}</p>`.repeat(count)}${n ? `<p class="comments">${paragraph}</p>` : ''}</div>`).join('');
  const f = fixture(`<main><h1>Blog</h1><div class="posts">${posts}</div></main>`, 'https://example.org/blog');
  assert(!!f.capture().error, 'Saved one post of a list');
  f.close();
});
test('A list whose first post shows more of its text than the others is refused', () => {
  const list = (count, n) => `<div><h2><a href="/posts/${n}">Post ${n}</a></h2>${`<p>${paragraph}</p>`.repeat(count)}</div>`;
  const boxed = (count, n) => `<div><h2><a href="/posts/${n}">Post ${n}</a></h2><div>${`<p>${paragraph}</p>`.repeat(count)}</div></div>`;
  for (const entry of [list, boxed]) for (const counts of [[3, 1, 1], [3, 1], [5, 1, 1, 1, 1]]) {
    const f = fixture(`<main><h1>Blog</h1><div class="posts">${counts.map(entry).join('')}</div></main>`, 'https://example.org/blog');
    assert(!!f.capture().error && f.summary().refused, 'Saved one post of a list of ' + counts);
    f.close();
  }
});
test('An article under its site\'s linked name saves beside a list of recent posts', () => {
  const f = fixture(`<div><h1><a href="/">The Weblog</a></h1><h2>Why plain text lasts</h2><div>${essay}</div></div><div><h3><a href="/posts/2">Post 2</a></h3><p>${paragraph}</p></div>`, 'https://example.org/2026/plain-text');
  assert(JSON.stringify(f.capture().blocks || '').includes('Paragraph 3.'), 'Refused the article');
  f.close();
});
test('A post Xave can\'t read is refused, not replaced by the comments under it', () => {
  const f = fixture(`<main><h1>Why plain text lasts</h1><div>Opening. ${paragraph}</div><div>Ending. ${paragraph}</div>${longComments(5)}</main>`, 'https://example.org/2026/plain-text');
  assert(!!f.capture().error && f.summary().refused, 'Saved the comments as the post');
  f.close();
  const unread = fixture(`<main><div class="story" aria-hidden="true">${essay}</div>${longComments(5)}</main>`, 'https://example.org/2026/plain-text');
  assert(!!unread.capture().error, 'Saved the comments under a post it cannot read');
  unread.close();
});
test('A story in a wrapper marked hidden but shown keeps its text', () => {
  const f = fixture(`<main><h1>Why plain text lasts</h1><div class="lead"><p>Lead. ${paragraph}</p></div><div hidden style="display:block"><div class="story">${essay}</div></div></main>`, 'https://example.org/2026/plain-text');
  assert(JSON.stringify(f.capture().blocks).includes('Paragraph 3.'), 'Lost the story');
  f.close();
});
test('A sectioned Substack post without a feed waits when a paywall sits beside its body', () => {
  const f = fixture(`<main><h1>Paid post</h1><div class="available-content"><div class="body markup">${section('Opening', 1)}${section('Report', 3)}</div></div><div data-testid="paywall">Subscribe to read on</div></main>`, 'https://letters.example.org/p/paid');
  assert(f.summary().paywall === true, 'Did not wait for a tap');
  f.close();
});
test('A short closing section saves when longer comments follow the article', () => {
  const f = fixture(`<main><h1>Feature toggles</h1><div class="paper">${section('History', 6)}${section('Closing', 1)}${longComments(6)}</div></main>`, 'https://example.org/articles/toggles');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('History 6.') && text.includes('Closing 1.'), 'Lost a section: ' + text.slice(0, 120));
  f.close();
});
test('A paid preview waits when a paywall sits beside it and longer comments follow', () => {
  const f = fixture(`<main><article><h1>Paid post</h1>${essay}</article><div data-testid="paywall">Subscribe to read on</div>${longComments(5)}</main>`, 'https://letters.example.org/p/paid');
  assert(f.summary().paywall === true, 'Did not wait for a tap');
  f.close();
});
test('An article body named for having related posts saves', () => {
  const f = fixture(`<article><h1>Why plain text lasts</h1><div class="entry-content has-related-posts">${essay}</div></article>`, 'https://example.org/2026/plain-text');
  assert(JSON.stringify(f.capture().blocks || '').includes('Paragraph 3.'), 'Lost the story');
  f.close();
});
test('A split article leaves out the related posts and lists of stories between its sections', () => {
  const links = [1, 2, 3].map(n => `<li><a href="/posts/${n}">Another story from the site, number ${n}</a></li>`).join('');
  const related = [1, 2, 3].map(n => `<h3><a href="/more/${n}">Related post ${n}</a></h3>`).join('');
  const f = fixture(`<main><h1>Feature toggles</h1>${section('History', 3)}<div><h4>More from the site</h4><ul>${links}</ul></div>${section('Closing', 2)}<div class="related-content">${related}</div></main>`, 'https://example.org/articles/toggles');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('History 3.') && text.includes('Closing 2.'), 'Lost a section');
  assert(!/Another story|Related post/.test(text), 'Saved links to other posts');
  f.close();
});
test('A split article about comments keeps its comments section and the comments in its code', () => {
  const f = fixture(`<main><h1>SQL syntax</h1>${section('Numbers', 4)}<section id="comments"><h2>Comments<a href="#comments">¶</a></h2><p>Start one with <code><span class="token comment">--</span></code>. ${paragraph}</p></section>${section('Strings', 2)}</main>`, 'https://docs.example.org/sql/syntax');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Strings 2.') && text.includes('Start one with') && text.includes('--'), 'Lost the section on comments or its code');
  f.close();
});
test('A free split article saves without a tap when a prompt sits in the sidebar', () => {
  const f = fixture(`<main><h1>Report</h1><div class="lead"><p>Lead. ${paragraph}</p></div><div class="story">${essay}</div><aside><div class="post-access-cta">Members get more</div></aside></main>`, 'https://news.example.org/report');
  assert(f.summary().articleLength > 1400 && f.summary().paywall === false, 'Waits for a tap: ' + JSON.stringify(f.summary()));
  f.close();
});
const aboutSite = count => `<div class="about">${`<p>About this site and the people who run it. ${paragraph}</p>`.repeat(count)}</div>`;
test('A short article with comments in it is not replaced by other text on the page', () => {
  const f = fixture(`<main><article><h1>Short note</h1><p>First. ${paragraph}</p><p>Second. ${paragraph}</p><div class="comments"><p>${paragraph}</p><p>${paragraph}</p></div></article></main>${aboutSite(3)}`, 'https://example.org/note');
  const text = JSON.stringify(f.capture().blocks || '');
  assert(text.includes('First.') && text.includes('Second.') && !text.includes('About this site'), 'Saved the wrong part: ' + text.slice(0, 120));
  f.close();
});
test('Widening an article keeps a section on comments that the page already saved', () => {
  const f = fixture(`<main><h1>SQL syntax</h1><div class="overview">${`<p>Overview. ${paragraph}</p>`.repeat(4)}<section id="comments"><h2>Comments</h2><p>Two dashes start one. ${paragraph}</p></section></div>${section('Strings', 2)}</main>`, 'https://docs.example.org/sql/syntax');
  const text = JSON.stringify(f.capture().blocks);
  assert(text.includes('Strings 2.') && text.includes('Two dashes start one.'), 'Lost a section');
  f.close();
});
test('An article whose longest section is on comments is not replaced by the section before it', () => {
  for (const example of ['<pre><code><span class="token comment">-- one</span></code></pre>', '<p>Start one with <span class="comment">--</span>, on any line.</p>', '<form><textarea name="comment-example">SELECT 1 -- one</textarea></form>', '<form><textarea name="feedback"></textarea></form>',
    `<div class="comment-example"><p>${paragraph}</p><pre><code>SELECT name, price -- the columns to show, which can be any in the table\nFROM products;</code></pre></div>`,
    `<ol class="comment-examples">${'<li><pre><code>SELECT name, price -- the columns to show, which can be any in the table\nFROM products;</code></pre></li>'.repeat(9)}</ol>`,
    `<div class="comment-notes">${`<p>${paragraph}</p>`.repeat(8)}</div>`]) {
    const f = fixture(`<main><h1>SQL syntax</h1>${section('Strings', 3)}<section id="comments"><h2>Comments</h2>${Array.from({length: 5}, (_, i) => `<p>Dashes ${i + 1}. ${paragraph}</p>`).join('')}${example}</section></main>`, 'https://docs.example.org/sql/syntax');
    const text = JSON.stringify(f.capture().blocks);
    assert(text.includes('Dashes 1.') && text.includes('Dashes 5.') && (!example.includes('SELECT name') || text.includes('FROM products')), 'Lost the section on comments beside ' + example + ': ' + text.slice(0, 120));
    f.close();
  }
});
test('An article whose text is a table caption still saves beside other text', () => {
  const f = fixture(`<main><h1>Results</h1><blockquote><table><caption>${`<p>Caption. ${paragraph}</p>`.repeat(3)}</caption><tr><td>1</td><td>2</td></tr></table></blockquote><div class="note"><p>${paragraph}</p></div></main>`, 'https://example.org/results');
  assert(!f.capture().error, 'Refused a page that was saved');
  f.close();
});
test('Image descriptions that repeat an article\'s text do not stand in for it', () => {
  const lines = [1, 2, 3].map(n => `Step ${n}. ${paragraph.trim()}`);
  const f = fixture(`<main><h1>Setup</h1><div aria-hidden="true"><div class="story">${lines.map(line => `<p>${line}</p>`).join('')}</div></div><div>${lines.map((line, i) => `<img src="https://example.org/${i}.png" alt="${line}" width="600" height="400">`).join('')}</div>${section('After', 1)}</main>`, 'https://example.org/setup');
  const doc = f.capture();
  assert(!doc.error && doc.blocks.some(b => b.kind === 'text' && b.text.startsWith('Step 3.')), 'Lost the text: ' + JSON.stringify(doc).slice(0, 160));
  f.close();
});
test('A story inside a button keeps its text beside other text', () => {
  const f = fixture(`<main><h1>Why plain text lasts</h1><div class="lead"><p>Lead. ${paragraph}</p><p>Lead. ${paragraph}</p></div><button><div class="story">${essay}</div></button></main>`, 'https://example.org/2026/plain-text');
  assert(JSON.stringify(f.capture().blocks).includes('Paragraph 3.'), 'Lost the story');
  f.close();
});
test('Text hidden from screen readers does not let the text beside it save as the article', () => {
  const f = fixture(`<main><h1>Preview</h1><div class="story"><p>A short introduction to it.</p>${`<p aria-hidden="true">${paragraph}</p>`.repeat(3)}</div>${aboutSite(1)}</main>`, 'https://example.org/preview');
  assert(!!f.capture().error, 'Saved the text beside the story');
  f.close();
});
test('A widened article does not take the read time of a card it leaves out', () => {
  const f = fixture(`<main><h1>Feature toggles</h1>${section('History', 3)}${section('Closing', 2)}<article><h3><a href="/other">Other post</a></h3><span class="byline-reading-time">42 min read</span></article></main>`, 'https://example.org/articles/toggles');
  const doc = f.capture();
  assert(JSON.stringify(doc.blocks).includes('Closing 2.') && !('readMinutes' in doc), 'Took another post\'s read time: ' + doc.readMinutes);
  f.close();
});
test('An article whose body is named for its related posts is not replaced by, or joined to, a section about the site', () => {
  const f = fixture(`<main><h1>Why plain text lasts</h1><div class="entry-content has-related-posts">${essay}<p>Paragraph 4. ${paragraph}</p></div></main>${aboutSite(3)}`, 'https://example.org/2026/plain-text');
  const text = JSON.stringify(f.capture().blocks || '');
  assert(text.includes('Paragraph 4.') && !text.includes('About this site'), 'Saved the wrong part: ' + text.slice(0, 120));
  f.close();
});
test('An article written in plain divs with comments under it is not replaced by a section about the site', () => {
  const f = fixture(`<main><div class="page"><h1>Why plain text lasts</h1><div>Opening. ${paragraph}</div><div>Ending. ${paragraph}</div><div class="comments">${`<p>${paragraph}</p>`.repeat(5)}</div></div></main>${aboutSite(3)}`, 'https://example.org/2026/plain-text');
  const doc = f.capture();
  assert(!doc.error && !JSON.stringify(doc.blocks).includes('About this site'), 'Refused it, or saved a section about the site as the article');
  f.close();
});
test('Comments with nothing to read do not let the text beside them save', () => {
  const f = fixture(`<main><div class="story">${essay}</div><div class="comments" aria-hidden="true">${`<p>${paragraph}${paragraph}</p>`.repeat(5)}</div></main>`, 'https://example.org/2026/plain-text');
  assert(!!f.capture().error, 'Saved a page that was refused');
  f.close();
});
test('An MDN reference includes its introduction, later examples and code inside the example element', () => {
  const f = fixture('<main id="content"><div><h1>Article elements</h1>'
    + '<section class="content-section"><p>An article represents a self-contained composition.</p></section></div>'
    + '<div><section class="content-section"><h2>Usage</h2><ul><li>' + paragraph + '</li><li>' + paragraph + '</li><li>' + paragraph + '</li></ul></section>'
    + '<section class="content-section"><h2>Examples</h2><mdn-code-example></mdn-code-example></section>'
    + '<section class="content-section article-footer"><p>Leave feedback</p></section></div></main>', 'https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/article');
  f.doc.querySelector('mdn-code-example').attachShadow({mode:'open'}).innerHTML = '<button>Copy</button><pre>&lt;article&gt;News&lt;/article&gt;</pre>';
  const doc = f.capture();
  assert(doc.title === 'Article elements' && doc.blocks[0].text === 'An article represents a self-contained composition.', 'Lost the introduction');
  assert(doc.blocks.filter(b => b.kind === 'heading').map(b => b.text).join(',') === 'Usage,Examples', 'Lost a section');
  assert(doc.blocks.some(b => b.kind === 'code' && b.text === '<article>News</article>'), 'Lost the code');
  assert(!JSON.stringify(doc.blocks).includes('Leave feedback'), 'Included the site footer');
  f.close();
});

test('A docs page without a feed saves its headings, lists, and code', () => {
  const f = fixture(`<nav class="sidebar"><ul><li><a href="/install">Installing the command line tool</a></li><li><a href="/config">Configuring the command line tool</a></li></ul></nav>`
    + `<main><article><h1>Configuration</h1><p>${paragraph}</p><h2>Options</h2><ul><li>timeout: how long to wait for a response before giving up</li><li>retries: how many times to retry a request that failed</li></ul>`
    + `<pre><code>timeout = 30\nretries = 3</code></pre><p>Each option can also come from the environment, which wins over the file.</p></article></main><footer>Edit this page</footer>`, 'https://docs.example.org/guide/configuration');
  const doc = f.capture();
  assert(doc.title === 'Configuration', 'Wrong title: ' + JSON.stringify(doc).slice(0, 120));
  assert(doc.blocks.some(b => b.kind === 'code' && b.text === 'timeout = 30\nretries = 3'), 'Lost the code');
  assert(doc.blocks.some(b => b.kind === 'listItem' && b.text.startsWith('retries')), 'Lost the list');
  assert(!JSON.stringify(doc.blocks).includes('Installing the command line tool'), 'Captured the docs navigation');
  f.close();
});
test('Starlight section links do not repeat the heading when read aloud', () => {
  const f = fixture(`<meta property="og:type" content="article"><main><h1>Guide</h1><div class="sl-markdown-content"><p>${paragraph}</p>`
    + `<div class="sl-heading-wrapper level-h2"><h2 id="setup">Setup</h2><a class="sl-anchor-link" href="#setup">`
    + `<span class="sr-only" data-pagefind-ignore>Section titled “Setup”</span></a></div><p>${paragraph}</p><p>${paragraph}</p></div></main>`);
  const blocks = f.capture().blocks;
  assert(blocks.some(b => b.kind === 'heading' && b.text === 'Setup'), 'Lost the heading');
  assert(!JSON.stringify(blocks).includes('Section titled'), 'Repeated the hidden link label');
  f.close();
});

test('A Starlight docs note is saved with the page', () => {
  const f = fixture(`<meta property="og:type" content="article"><main><h1>Upgrading</h1><div class="sl-markdown-content"><p>${paragraph}</p>`
    + `<aside aria-label="Caution" class="starlight-aside starlight-aside--caution"><p class="starlight-aside__title" aria-hidden="true">Caution</p>`
    + `<div class="starlight-aside__content"><p>Back up the library folder before you upgrade.</p></div></aside><p>${paragraph}</p><p>${paragraph}</p></div></main>`, 'https://docs.example.org/guides/upgrading/');
  assert(JSON.stringify(f.capture().blocks).includes('Back up the library folder'), 'Lost the note: ' + JSON.stringify(f.capture()).slice(0, 160));
  f.close();
});
test('A newsletter laid out in tables saves its text without the header and footer tables', () => {
  const f = fixture(`<table id="bodyTable"><tr><td><table id="templateHeader"><tr><td><a href="https://example.org/view">View this email in your browser</a></td></tr></table>`
    + `<table id="templateBody"><tr><td class="mcnTextContent"><h1>November update</h1>${essay}</td></tr></table>`
    + `<table id="templateFooter"><tr><td><p>${'You are receiving this because you signed up. '.repeat(2)}<a href="https://example.org/unsubscribe">Unsubscribe</a></p></td></tr></table></td></tr></table>`, 'https://us1.campaign-archive.com/?u=abc&id=def');
  const doc = f.capture();
  assert(doc.title === 'November update' && JSON.stringify(doc.blocks).includes('Paragraph 3.'), 'Lost the newsletter: ' + JSON.stringify(doc).slice(0, 160));
  assert(!/View this email|Unsubscribe|receiving this/.test(JSON.stringify(doc.blocks)), 'Captured the email chrome');
  f.close();
});
test('A page without a feed waits on a paywall the page shows or declares', () => {
  const gate = fixture(`<main><article><h1>Scoop</h1>${essay}<div class="article-paywall-overlay">Subscribe to continue reading</div></article></main>`, 'https://news.example.org/scoop');
  assert(gate.summary().paywall === true, 'Missed a paywall gate');
  gate.close();
  const declared = fixture(`<script type="application/ld+json">{"@type": "NewsArticle", "isAccessibleForFree": false}</script><main><article><h1>Scoop</h1>${essay}</article></main>`, 'https://news.example.org/scoop');
  assert(declared.summary().paywall === true, 'Missed a paywall the page declares');
  declared.close();
});
const author = (name, time) => `<a class="author" href="/${name}">${name}</a> commented <relative-time datetime="${time}">on Nov 2</relative-time>`;
const ghComment = (name, time, body) => `<div class="timeline-comment"><div class="timeline-comment-header">${author(name, time)}</div><div class="comment-body markdown-body">${body}</div></div>`;
test('A GitHub README saves its rendered text under the repository name', () => {
  const f = fixture(`<header><nav><a href="/pulls">Pull requests</a></nav></header><main><div class="file-navigation"><a href="/alice/tool/tree/main/src">src</a></div>`
    + `<div id="readme"><article class="markdown-body entry-content" itemprop="text"><div class="markdown-heading"><h1>tool</h1><a class="anchor" aria-label="Permalink: tool" href="#tool"><svg></svg></a></div><p>${paragraph}</p><pre><code>npm install tool</code></pre></article></div>`
    + `<div class="Layout-sidebar"><h2>About</h2><p>${'A sidebar description of the repository. '.repeat(3)}</p></div></main>`, 'https://github.com/alice/tool');
  assert(f.summary().article === true, 'Did not report the README as loaded');
  const doc = f.capture();
  assert(doc.title === 'alice/tool', 'Wrong title: ' + doc.title);
  assert(doc.blocks.some(b => b.kind === 'code' && b.text === 'npm install tool'), 'Lost the README');
  assert(!/sidebar description|Pull requests|"src"/.test(JSON.stringify(doc.blocks)), 'Captured the repository page around the README');
  f.close();
});
test('A GitHub issue or discussion saves its title and each comment under its author', () => {
  const page = `<h1><bdi class="js-issue-title markdown-title">Crash on start</bdi> <span>#7</span></h1><div class="js-discussion">`
    + ghComment('bob', '2026-11-02T10:00:00Z', `<p>It crashes. ${paragraph}</p><p>Mentioning <a class="user-mention" data-hovercard-type="user" href="/carol">@carol</a>.</p>`)
    + ghComment('alice', '2026-11-03T09:00:00Z', '<p>Fixed in 1.2.</p>')
    + '<div hidden><div class="markdown-body"><p>Unsent draft</p></div></div></div>';
  for (const url of ['https://github.com/alice/tool/issues/7', 'https://github.com/alice/tool/discussions/7']) {
    const f = fixture(page, url);
    const doc = f.capture();
    assert(doc.title === 'Crash on start', 'Wrong title at ' + url + ': ' + doc.title);
    const lines = doc.blocks.map(b => b.kind === 'divider' ? '---' : b.text);
    assert(JSON.stringify(lines) === JSON.stringify(['bob · 2026-11-02', 'It crashes. ' + paragraph.trim(), 'Mentioning @carol.', '---', 'alice · 2026-11-03', 'Fixed in 1.2.']), 'Wrong comments at ' + url + ': ' + JSON.stringify(lines));
    assert(doc.blocks[0].runs[0].bold === true, 'Author is not set apart: ' + JSON.stringify(doc.blocks[0]));
    f.close();
  }
});
test('A GitHub discussion names each comment by its own header, and a reply whom it answers', () => {
  const box = (name, time, body, replies = '') => `<div class="timeline-comment"><h2 class="timeline-comment-header-text"><a data-hovercard-type="user" href="/${name}">${name}</a> <relative-time datetime="${time}">on Nov 2</relative-time></h2>`
    + `<div class="comment-body markdown-body">${body}</div>${replies}</div>`;
  const f = fixture(`<h1><span class="js-issue-title markdown-title">Globs and paths</span></h1><div class="gh-header-meta"><a class="author" href="/opener">opener</a> started this conversation</div>`
    + box('opener', '2026-11-02T10:00:00Z', `<p>${paragraph}</p>`)
    + box('helper', '2026-11-03T10:00:00Z', '<p>Use a glob.</p>', `<div class="js-nested-comment-container">${box('opener', '2026-11-04T10:00:00Z', '<p>Thanks.</p>')}</div>`)
    + box('third', '2026-11-11T10:00:00Z', '<p>Same here.</p>'), 'https://github.com/alice/tool/discussions/9');
  const lines = f.capture().blocks.map(b => b.kind === 'divider' ? '---' : b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['opener · 2026-11-02', paragraph.trim(), '---', 'helper · 2026-11-03', 'Use a glob.', '---', 'opener, replying to helper · 2026-11-04', 'Thanks.', '---', 'third · 2026-11-11', 'Same here.']),
    'Wrong discussion: ' + JSON.stringify(lines));
  f.close();
});
test('A GitHub issue leaves out the messages of commits that reference it', () => {
  const f = fixture(`<h1><bdi data-testid="issue-title">Crash on start</bdi></h1>` + ghComment('bob', '2026-11-02T10:00:00Z', `<p>${paragraph}</p>`)
    + `<ol><li><a href="/carol">carol</a> referenced this issue <a href="/carol/fork/commit/abc123"><div class="markdown-body">Stop the demo script asserting a count</div></a></li></ol>`, 'https://github.com/alice/tool/issues/7');
  const lines = f.capture().blocks.map(b => b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['bob · 2026-11-02', paragraph.trim()]), 'Saved a commit message as a comment: ' + JSON.stringify(lines));
  f.close();
});
test('A GitHub comment that holds another rendered body saves once, under its own author', () => {
  const f = fixture(`<h1><bdi class="markdown-title">Crash on start</bdi></h1>` + ghComment('bob', '2026-11-02T10:00:00Z', `<p>${paragraph}</p><section><div class="markdown-body"><p>From the linked file.</p></div></section>`), 'https://github.com/alice/tool/issues/7');
  const lines = f.capture().blocks.map(b => b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['bob · 2026-11-02', paragraph.trim(), 'From the linked file.']), 'Wrong comment: ' + JSON.stringify(lines));
  f.close();
});
test('Relative links in a comment follow the page\'s base element', () => {
  const f = fixture(`<base href="https://github.com/alice/tool/wiki/"><h1><bdi class="markdown-title">Crash on start</bdi></h1>` + ghComment('bob', '2026-11-02T10:00:00Z', `<p>${paragraph}<a href="setup">Setup</a></p>`), 'https://github.com/alice/tool/issues/7');
  const link = f.capture().blocks.flatMap(b => b.runs || []).find(run => run.text === 'Setup');
  assert(link?.url === 'https://github.com/alice/tool/wiki/setup', 'Wrong link: ' + JSON.stringify(link));
  f.close();
});
test('A GitHub pull request is titled by its heading, not the browser tab', () => {
  const f = fixture(`<h1><span class="f1 markdownTitle__a1b2c3">Handle recursive types</span><span class="sr-only"> - #20</span></h1>` + ghComment('bob', '2026-11-02T10:00:00Z', `<p>${paragraph}</p>`), 'https://github.com/alice/tool/pull/20');
  f.doc.title = 'Handle recursive types by bob · Pull Request #20 · alice/tool';
  assert(f.capture().title === 'Handle recursive types', 'Wrong title: ' + f.capture().title);
  f.close();
});
test('Reddit link posts keep the linked story ahead of the discussion', () => {
  const f = fixture('<shreddit-post post-title="A story" content-href="https://example.org/story"></shreddit-post>'
    + '<shreddit-comment author="reader"><p slot="comment">' + 'A useful discussion. '.repeat(10) + '</p></shreddit-comment>',
    'https://www.reddit.com/r/books/comments/abc/story/');
  const doc = f.capture();
  assert(doc.blocks[0].kind === 'link' && doc.blocks[0].url === 'https://example.org/story', 'Story missing');
  f.close();
});
test('Reddit\'s mobile site saves comments it folds into details, and the source drops its browser check', () => {
  const comment = (name, depth, body, children = '') => `<shreddit-comment author="${name}" depth="${depth}"><details open><summary>${name} • 12h ago</summary><div><div slot="comment"><p>${body}</p></div></div>${children}</details></shreddit-comment>`;
  const f = fixture('<shreddit-post post-title="Levels" author="op" content-href="https://example.org/levels"><h1 slot="title">Levels</h1></shreddit-post>'
    + comment('ann', 0, paragraph, comment('ben', 1, 'Agreed.')), 'https://www.reddit.com/r/programming/comments/abc/levels/?solution=f00&js_challenge=1&jsc_token=b4r');
  const doc = f.capture();
  const lines = doc.blocks.map(b => b.kind === 'divider' ? '---' : b.kind === 'link' ? 'link ' + b.url : b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['link https://example.org/levels', 'ann', paragraph.trim(), '---', 'ben, replying to ann', 'Agreed.']), 'Wrong thread: ' + JSON.stringify(lines));
  assert(doc.source === 'https://www.reddit.com/r/programming/comments/abc/levels/', 'Kept the check in the source: ' + doc.source);
  f.close();
});

test('A Reddit post saves its text and loaded comments, with who each reply answers', () => {
  const expected = ['carol', paragraph.trim(), '---', 'dave', 'A novel.', '---', 'erin, replying to dave', 'Which one?', '---', 'finn', 'Poetry.'];
  const lines = doc => doc.blocks.map(b => b.kind === 'divider' ? '---' : b.text);
  const shreddit = fixture(`<shreddit-post post-title="What are you reading?" author="carol"><h1 slot="title">What are you reading?</h1><div slot="text-body"><div class="md"><p>${paragraph}</p></div></div></shreddit-post>`
    + `<shreddit-comment-tree><shreddit-comment author="dave" depth="0"><div slot="comment"><p>A novel.</p></div><shreddit-comment author="erin" depth="1"><div slot="comment"><p>Which one?</p></div></shreddit-comment></shreddit-comment>`
    + `<shreddit-comment author="finn" depth="0"><div slot="comment"><p>Poetry.</p></div></shreddit-comment></shreddit-comment-tree>`, 'https://www.reddit.com/r/books/comments/abc/what_are_you_reading/');
  const doc = shreddit.capture();
  assert(doc.title === 'What are you reading?', 'Wrong title: ' + doc.title);
  assert(JSON.stringify(lines(doc)) === JSON.stringify(expected), 'Wrong thread: ' + JSON.stringify(lines(doc)));
  shreddit.close();
  const comment = (name, body, children = '') => `<div class="thing comment"><div class="entry"><p class="tagline"><a class="author" href="/user/${name}">${name}</a></p><form class="usertext"><div class="usertext-body"><div class="md"><p>${body}</p></div></div></form></div><div class="child">${children}</div></div>`;
  const old = fixture(`<div id="siteTable"><div class="thing link"><p class="title"><a class="title" href="/r/books/comments/abc/">What are you reading?</a></p><p class="tagline">submitted by <a class="author" href="/user/carol">carol</a></p><div class="expando"><form class="usertext"><div class="usertext-body"><div class="md"><p>${paragraph}</p></div></div></form></div></div></div>`
    + `<div class="commentarea"><div class="sitetable nestedlisting">${comment('dave', 'A novel.', comment('erin', 'Which one?'))}${comment('finn', 'Poetry.')}</div></div>`, 'https://old.reddit.com/r/books/comments/abc/what_are_you_reading/');
  assert(JSON.stringify(lines(old.capture())) === JSON.stringify(expected), 'Wrong old Reddit thread: ' + JSON.stringify(lines(old.capture())));
  old.close();
});
test('A Hacker News item saves its link, text, and comments in thread order', () => {
  const row = (id, name, indent, body) => `<tr class="athing comtr" id="${id}"><td><table><tr><td class="ind" indent="${indent}"></td><td class="default"><div><span class="comhead"><a class="hnuser" href="user?id=${name}">${name}</a></span></div><div class="comment"><div class="commtext c00">${body}</div><div class="reply"><a href="reply?id=${id}">reply</a></div></div></td></tr></table></td></tr>`;
  const f = fixture(`<table class="fatitem"><tr class="athing submission" id="1"><td class="title"><span class="titleline"><a href="https://example.com/story">Show HN: A reader</a></span></td></tr>`
    + `<tr><td class="subtext"><span class="subline"><a class="hnuser" href="user?id=pg">pg</a></span></td></tr><tr><td><div class="toptext">${paragraph}</div></td></tr></table>`
    + `<table class="comment-tree">${row(2, 'dang', 0, 'First comment<p>Second paragraph.</p>')}${row(3, 'tptacek', 1, 'A reply.')}${row(4, 'jl', 0, 'Another thread.')}</table>`, 'https://news.ycombinator.com/item?id=1');
  const doc = f.capture();
  assert(doc.title === 'Show HN: A reader', 'Wrong title: ' + doc.title);
  const lines = doc.blocks.map(b => b.kind === 'divider' ? '---' : b.kind === 'link' ? 'link ' + b.url : b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['link https://example.com/story', 'pg', paragraph.trim(), '---', 'dang', 'First comment', 'Second paragraph.', '---', 'tptacek, replying to dang', 'A reply.', '---', 'jl', 'Another thread.']), 'Wrong item: ' + JSON.stringify(lines));
  f.close();
});
test('A Hacker News item seen signed out names its authors by their profile links', () => {
  const row = (id, name, indent, body) => `<tr class="athing comtr" id="${id}"><td><table><tr><td class="ind" indent="${indent}"></td><td class="default"><div><span class="comhead"><a href="user?id=${name}">${name}</a> <span class="age"><a href="item?id=${id}">1 hour ago</a></span></span></div><div class="comment"><div class="commtext c00">${body}</div></div></td></tr></table></td></tr>`;
  const f = fixture(`<table class="fatitem"><tr class="athing submission" id="1"><td class="title"><span class="titleline"><a href="item?id=1">Ask HN: Which books?</a></span></td></tr>`
    + `<tr><td class="subtext"><span class="subline"><span class="score">160 points</span> by <a href="user?id=asker">asker</a></span></td></tr><tr><td><div class="toptext">${paragraph}</div></td></tr></table>`
    + `<table class="comment-tree">${row(2, 'reader', 0, 'Start with the basics.')}${row(3, 'asker', 1, 'Thanks.')}</table>`, 'https://news.ycombinator.com/item?id=1');
  const lines = f.capture().blocks.map(b => b.kind === 'divider' ? '---' : b.text);
  assert(JSON.stringify(lines) === JSON.stringify(['asker', paragraph.trim(), '---', 'reader', 'Start with the basics.', '---', 'asker, replying to reader', 'Thanks.']), 'Wrong item: ' + JSON.stringify(lines));
  f.close();
});
const segment = (time, text) => `<ytd-transcript-segment-renderer><div class="segment-timestamp">${time}</div><yt-formatted-string class="segment-text">${text}</yt-formatted-string></ytd-transcript-segment-renderer>`;
const watch = transcript => fixture(`<ytd-watch-metadata><h1 class="ytd-watch-metadata"><yt-formatted-string>Building a reader</yt-formatted-string></h1><ytd-channel-name><a href="/@maker">Maker</a></ytd-channel-name></ytd-watch-metadata>`
  + `<div id="description"><p>${'Description text with links to merch. '.repeat(4)}</p></div>${transcript}`, 'https://www.youtube.com/watch?v=abc123&t=42s');
test('A YouTube video saves its visible transcript in timed paragraphs that link back to the video', () => {
  const f = watch(`<ytd-transcript-renderer><ytd-transcript-section-header-renderer><h2>Intro</h2></ytd-transcript-section-header-renderer>${segment('0:00', 'Hello and welcome.')}${segment('0:30', 'Today we build a reader.')}${segment('1:05', 'First, the parser.')}`
    + `<ytd-transcript-section-header-renderer><h2>Parsing</h2></ytd-transcript-section-header-renderer>${segment('1:10', 'It reads the page.')}${segment('1:01:02', 'That is all.')}</ytd-transcript-renderer>`);
  assert(f.summary().article === true, 'Did not report the transcript as loaded');
  const doc = f.capture();
  assert(doc.title === 'Building a reader', 'Wrong title: ' + doc.title);
  assert(JSON.stringify(doc.blocks[0]) === JSON.stringify({kind: 'text', text: '[Video not saved offline — see original]', url: 'https://www.youtube.com/watch?v=abc123'}), 'Wrong video note: ' + JSON.stringify(doc.blocks[0]));
  assert(doc.blocks[1].text === 'Maker', 'Lost the channel: ' + JSON.stringify(doc.blocks[1]));
  const at = seconds => 'https://www.youtube.com/watch?v=abc123&t=' + seconds + 's';
  const rest = doc.blocks.slice(2).map(b => b.kind === 'heading' ? '# ' + b.text : b.runs);
  assert(JSON.stringify(rest) === JSON.stringify(['# Intro', [{text: '0:00', url: at(0)}, {text: ' Hello and welcome. Today we build a reader.'}], [{text: '1:05', url: at(65)}, {text: ' First, the parser.'}],
    '# Parsing', [{text: '1:10', url: at(70)}, {text: ' It reads the page.'}], [{text: '1:01:02', url: at(3662)}, {text: ' That is all.'}]]), 'Wrong transcript: ' + JSON.stringify(rest));
  assert(!JSON.stringify(doc).includes('merch'), 'Captured the description');
  f.close();
});
test('A YouTube transcript in its newer panel saves in the same timed paragraphs under its chapters', () => {
  const line = (time, text) => `<timeline-item-view-model><div><transcript-segment-view-model><div aria-hidden="true" class="ytwTranscriptSegmentViewModelTimestamp">${time}</div>`
    + `<div class="ytwTranscriptSegmentViewModelTimestampA11yLabel">${time} seconds</div><span class="ytAttributedStringHost" role="text">${text}</span></transcript-segment-view-model></div></timeline-item-view-model>`;
  const chapter = title => `<macro-markers-panel-item-view-model><timeline-chapter-view-model><h3 class="ytwTimelineChapterViewModelTitle">${title}</h3></timeline-chapter-view-model></macro-markers-panel-item-view-model>`;
  const f = watch(`<div id="panel">${chapter('Intro')}${line('0:05', '   ')}${line('0:20', 'Good afternoon, I am excited to talk to so many programmers.')}${line('1:30', 'Computers matter more every year.')}${chapter('Coding')}${line('2:00', 'Programs.')}</div>`);
  assert(f.summary().article === true, 'Did not report the transcript as loaded: ' + JSON.stringify(f.summary()));
  const at = seconds => 'https://www.youtube.com/watch?v=abc123&t=' + seconds + 's';
  const rest = f.capture().blocks.slice(2).map(b => b.kind === 'heading' ? '# ' + b.text : b.runs);
  assert(JSON.stringify(rest) === JSON.stringify(['# Intro', [{text: '0:20', url: at(20)}, {text: ' Good afternoon, I am excited to talk to so many programmers.'}], [{text: '1:30', url: at(90)}, {text: ' Computers matter more every year.'}],
    '# Coding', [{text: '2:00', url: at(120)}, {text: ' Programs.'}]]), 'Wrong transcript: ' + JSON.stringify(rest));
  f.close();
});
test('A YouTube video whose transcript is closed asks for it and keeps waiting', () => {
  const f = watch(`<ytd-transcript-renderer style="display:none">${segment('0:00', 'Hidden words.')}</ytd-transcript-renderer>`);
  assert(f.summary().article === false && f.summary().refused === false, 'Wrong summary: ' + JSON.stringify(f.summary()));
  assert(/transcript/.test(f.capture().error || ''), 'Did not ask for the transcript: ' + JSON.stringify(f.capture()).slice(0, 120));
  f.close();
});
// A responsive chart as claude.dev draws one: a wide and a narrow copy, both hidden from screen readers behind a labelled
// wrapper, colored by the page's CSS variables. One bar moves into place by its own style, the next by the stylesheet. An
// icon and a decorative band sit after it.
const chart = (name, width) => `<svg class="${name}" aria-hidden="true" width="${width}" height="100" viewBox="0 0 ${width} 100" xmlns="http://www.w3.org/2000/svg">`
  + `<rect x="0" y="0" width="${width / 4}" height="50" style="fill:var(--bar);transform:translateX(${width / 4}px)"/>`
  + `<rect class="moved" x="0" y="50" width="${width / 4}" height="50" style="fill:var(--bar)"/><text x="${width - 60}" y="50">Week 1</text></svg>`;
const charted = () => fixture(`${feed}<style>:root{--bar:rgb(200,0,0)} body{background:#fff} .narrow{display:none} .wide .moved{transform:translateX(75px)}</style><article><h1>Charts</h1><p>${paragraph}</p>`
  + `<figure><div role="img" aria-label="Bar chart of weekly merges">${chart('wide', 300)}${chart('narrow', 150)}</div><figcaption>FIG A Merges per week</figcaption></figure>`
  + `<p>After the chart.</p><svg width="16" height="16" aria-hidden="true"><circle cx="8" cy="8" r="8"/></svg><svg aria-hidden="true" width="280" height="40"><rect width="280" height="40"/></svg></article>`);
test('A post with an SVG chart waits for it to draw before saving', () => {
  const f = charted();
  assert(f.summary().article === true, 'Did not report the post as loaded');
  assert(f.capture().pending === true, 'Saved before the chart was drawn');
  f.close();
});
testAsync('An SVG chart saves once, in place, as a PNG in the colors the page shows, described by its wrapper', async () => {
  const f = charted();
  const doc = await drawnCapture(f);
  const images = doc.blocks.filter(b => b.kind === 'image');
  assert(images.length === 1, 'Wrong images: ' + JSON.stringify(images).slice(0, 200));
  const [figure] = images, at = doc.blocks.indexOf(figure);
  assert(doc.blocks[at - 1].text.startsWith('An article') && doc.blocks[at + 1].text === 'FIG A Merges per week', 'Chart out of place');
  assert(figure.text === 'Bar chart of weekly merges', 'Wrong description: ' + figure.text);
  const {width, height} = figure;
  // Each side rounds on its own at a fractional pixel ratio.
  assert(/^data:image\/png;base64,/.test(figure.url) && width >= 600 && Math.abs(width - height * 3) <= 2, 'Wrong picture: ' + figure.url.slice(0, 40) + ' ' + width + 'x' + height);
  assert(!JSON.stringify(doc.blocks).includes('Week 1'), 'Chart labels leaked into the text');
  const png = new Image();
  png.src = figure.url;
  await png.decode();
  const canvas = document.createElement('canvas');
  canvas.width = width; canvas.height = height;
  const pixels = canvas.getContext('2d');
  pixels.drawImage(png, 0, 0);
  // Both bars span the second quarter; the first quarter and the space above the label are page background.
  const pixel = (x, y) => [...pixels.getImageData(Math.round(x * width), Math.round(y * height), 1, 1).data].join();
  assert(pixel(3 / 8, 1 / 4) === '200,0,0,255', 'Bar lost its CSS variable color or its place: ' + pixel(3 / 8, 1 / 4));
  assert(pixel(3 / 8, 3 / 4) === '200,0,0,255', 'Bar lost the place its stylesheet gives it: ' + pixel(3 / 8, 3 / 4));
  assert(pixel(1 / 8, 1 / 4) === '255,255,255,255' && pixel(1 / 8, 3 / 4) === '255,255,255,255' && pixel(3 / 4, 1 / 20) === '255,255,255,255', 'Wrong background');
  f.close();
});
// Captures, then asks again as the app does until the page's figures are drawn.
function pause(ms) { return new Promise(done => setTimeout(done, ms)); }
async function drawnCapture(f) {
  let doc = f.capture();
  for (let i = 0; doc.pending && i < 50; i++) { await pause(100); doc = JSON.parse(f.doc.defaultView.__xaveCollector.capture(true)); }
  return doc;
}
async function firstPixel(url) {
  const png = new Image();
  png.src = url;
  await png.decode();
  const canvas = document.createElement('canvas');
  canvas.width = png.width; canvas.height = png.height;
  const pixels = canvas.getContext('2d');
  pixels.drawImage(png, 0, 0);
  return [...pixels.getImageData(Math.round(png.width * 3 / 8), Math.round(png.height / 4), 1, 1).data].join();
}
test('An SVG of HTML labels saves its text, since only drawings become pictures', () => {
  const f = fixture(`${feed}<article><h1>Labels</h1><p>${paragraph}</p><svg width="300" height="60"><foreignObject width="300" height="60"><p>Requests per second</p></foreignObject></svg></article>`);
  const doc = f.capture();
  assert(!doc.pending && JSON.stringify(doc.blocks).includes('Requests per second'), 'Lost the labels: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
testAsync('A post reads as long while loading as when saved, with a chart inside a paragraph or a list item', async () => {
  const svg = '<svg width="300" height="100"><rect width="300" height="100"/></svg>';
  const f = fixture(`${feed}<article><h1>Inline</h1><p>${paragraph}${svg} tail.</p><ul><li>First half.${svg}Second half.</li></ul></article>`);
  const doc = await drawnCapture(f);
  const texts = doc.blocks.filter(b => b.runs).map(b => b.text);
  assert(JSON.stringify(texts) === JSON.stringify([paragraph.trim(), 'tail.', 'First half.', 'Second half.']) && doc.blocks.filter(b => b.kind === 'image').length === 2,
    'Wrong blocks: ' + JSON.stringify(texts));
  assert(f.summary().articleLength === texts.join('').length, 'Loading counted ' + f.summary().articleLength + ', saving ' + texts.join('').length);
  f.close();
});
testAsync('A capture the app stopped waiting on leaves the next one to draw the chart as the page shows it then', async () => {
  const f = charted();
  assert(f.capture().pending, 'Did not wait for the chart');
  await pause(300);
  f.doc.documentElement.style.setProperty('--bar', 'rgb(0,0,200)');
  const figure = (await drawnCapture(f)).blocks.find(b => b.kind === 'image');
  assert(figure && await firstPixel(figure.url) === '0,0,200,255', 'Saved the chart the stopped capture drew');
  f.close();
});
testAsync('Two placements of one shape keep their own colors', async () => {
  const f = fixture(`${feed}<article><h1>Series</h1><p>${paragraph}</p><svg width="400" height="100" viewBox="0 0 400 100"><defs><rect id="bar" width="100" height="100"/></defs>`
    + `<use href="#bar" x="100" fill="rgb(200,0,0)"/><use href="#bar" x="250" fill="rgb(0,0,200)"/></svg></article>`);
  const figure = (await drawnCapture(f)).blocks.find(b => b.kind === 'image');
  assert(figure, 'Lost the chart');
  const png = new Image();
  png.src = figure.url;
  await png.decode();
  const canvas = document.createElement('canvas');
  canvas.width = png.width; canvas.height = png.height;
  const pixels = canvas.getContext('2d');
  pixels.drawImage(png, 0, 0);
  const at = x => [...pixels.getImageData(Math.round(x * png.width), Math.round(png.height / 2), 1, 1).data].join();
  assert(at(150 / 400) === '200,0,0,255' && at(300 / 400) === '0,0,200,255', 'Placements lost their colors: ' + at(150 / 400) + ' / ' + at(300 / 400));
  f.close();
});
// The color at (x, y), as fractions of the figure's size, of a saved figure.
async function colorAt(figure, x, y) {
  const png = new Image();
  png.src = figure.url;
  await png.decode();
  const canvas = document.createElement('canvas');
  canvas.width = png.width; canvas.height = png.height;
  const pixels = canvas.getContext('2d');
  pixels.drawImage(png, 0, 0);
  return [...pixels.getImageData(Math.round(x * png.width), Math.round(y * png.height), 1, 1).data].join();
}
testAsync('A definition keeps the paint it sets, even the one it would inherit, and stays hidden where the page hides it', async () => {
  const f = fixture(`${feed}<style>.ink{fill:rgb(0,0,0)} .gone{display:none}</style><article><h1>Marks</h1><p>${paragraph}</p>`
    + `<svg width="400" height="100" viewBox="0 0 400 100"><defs><rect id="ink" class="ink" width="100" height="100"/>`
    + `<g id="pair"><rect width="100" height="100" fill="rgb(0,0,200)"/><rect class="gone" width="100" height="100" fill="rgb(200,0,0)"/></g></defs>`
    + `<use href="#ink" x="50" fill="rgb(200,0,0)"/><use href="#pair" x="250"/></svg></article>`);
  const figure = (await drawnCapture(f)).blocks.find(b => b.kind === 'image');
  assert(figure, 'Lost the chart');
  const ink = await colorAt(figure, 100 / 400, 1 / 2), pair = await colorAt(figure, 300 / 400, 1 / 2);
  assert(ink === '0,0,0,255' && pair === '0,0,200,255', 'Wrong definitions: ' + ink + ' / ' + pair);
  f.close();
});
testAsync('A shape sized by the stylesheet keeps its size', async () => {
  const f = fixture(`${feed}<style>.bar{x:100px;width:100px;height:100px;fill:rgb(200,0,0)}</style><article><h1>Sized</h1><p>${paragraph}</p>`
    + `<svg width="400" height="100" viewBox="0 0 400 100"><rect class="bar"/></svg></article>`);
  const figure = (await drawnCapture(f)).blocks.find(b => b.kind === 'image');
  assert(figure && await colorAt(figure, 150 / 400, 1 / 2) === '200,0,0,255' && await colorAt(figure, 50 / 400, 1 / 2) === '255,255,255,255', 'Lost the bar\'s size');
  f.close();
});
const declared = '<meta property="og:type" content="article"><title>The post | A blog</title>';
test('A blog post saves when its page also lists related posts as articles', () => {
  const card = '<article><h3><a href="/other">Another post</a></h3><p>A teaser for another post.</p></article>';
  const f = fixture(`${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(5)}</article><section>${card.repeat(3)}</section>`);
  assert(f.summary().article && !f.summary().refused, 'Refused the post');
  const doc = f.capture();
  assert(doc.title === 'The post' && !JSON.stringify(doc.blocks).includes('teaser'), 'Saved a related post: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
test('A feed that wraps its posts in an outer article is not saved as one post', () => {
  const post = `<article><h2>A post</h2>${`<p>${paragraph}</p>`.repeat(5)}</article>`;
  const f = fixture(`${feed}${declared}<article><h1>The post</h1>${post.repeat(2)}</article>`);
  assert(!!f.capture().error && f.summary().refused, 'Saved a feed as one post');
  f.close();
});
test('A post that holds cards for related posts saves', () => {
  const card = '<article><h3><a href="/other">Another post</a></h3><div class="entry-content"><p>A teaser.</p></div></article>';
  const f = fixture(`${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(2)}${card}${`<p>${paragraph}</p>`.repeat(2)}<p>${paragraph} The end.</p></article>`);
  const text = f.capture().blocks.map(b => b.text).join('');
  assert(text.includes('The end.') && !text.includes('teaser') && !text.includes('Another post'), 'Wrong capture: ' + text.slice(-200));
  f.close();
});
test('A post saves without a labeled list of links to the site\'s other stories', () => {
  const link = n => `<a href="/story-${n}">Another story, number ${n}</a>`;
  const comment = '<div id="comments"><article class="comment"><p>A reader\'s reply.</p></article></div>';
  for (const [where, list] of [['a box of its own', `<div><div><h2>More from the site</h2></div><div>${[1, 2, 3].map(n => `<div>\n${' '.repeat(120)}\n<h3>${link(n)}</h3><span>By Sam</span></div>`).join('')}</div></div>`],
      ['the text itself', `<h3>The Latest from Sam</h3><ul>${[1, 2, 3].map(n => `<li>${link(n)}</li>`).join('')}</ul>`],
      ['paragraphs', `<p><strong><em>Related Articles</em></strong></p>${[1, 2, 3].map(n => `<p>${link(n)}</p>`).join('')}`]]) {
    const f = fixture(`${feed}<title>The post</title><article><h1>The post</h1><div class="entry-content">${`<p>${paragraph}</p>`.repeat(3)}${list}<p>The end.</p></div></article>${comment}`);
    const text = f.capture().blocks?.map(b => b.text).join('\n');
    assert(text?.includes('The end.') && text.includes(paragraph.trim()) && !/Another story|More from|Latest from|Related Articles|By Sam/.test(text), 'Wrong capture with the list in ' + where + ': ' + text?.slice(-200));
    f.close();
  }
});
test('A post keeps the links and sections that are its own', () => {
  const comment = '<div id="comments"><article class="comment"><p>A reader\'s reply.</p></article></div>';
  const items = (path, n) => Array.from({length: n}, (_, i) => `<li><a href="${path}${i}">A linked page, number ${i}</a></li>`).join('');
  for (const [what, body, kept] of [['links to other sites', `<h2>More resources</h2><ul>${items('https://other.example/', 3)}</ul>`, 'A linked page, number 2'],
      ['a list with no such label', `<h2>In this series</h2><ul>${items('/part-', 3)}</ul>`, 'A linked page, number 2'],
      ['a section of text', `<h2>More on speed</h2><p>${paragraph} See <a href="/a">the first test</a> and <a href="/b">the second</a>.</p>`, 'More on speed'],
      ['posts a sentence names', `<p>More details on those here</p>${[1, 2].map(n => `<figure><a href="/build-${n}">A linked page, number ${n}</a></figure>`).join('')}<p>${paragraph}</p>`, 'More details on those here'],
      ['a post made of links', `<h2>Latest links</h2><ul>${items('/link-', 40)}</ul>`, 'A linked page, number 39']]) {
    const f = fixture(`${feed}<title>The post</title><article><h1>The post</h1><div class="entry-content"><p>${paragraph}</p>${body}</div></article>${comment}`);
    const text = f.capture().blocks?.map(b => b.text).join('\n');
    assert(text?.includes(kept), 'Lost ' + what + ': ' + text?.slice(-200));
    f.close();
  }
});
test('A card a post holds is left out when its heading starts with a hidden link to itself', () => {
  const card = '<article id="card"><h3><a href="#card" aria-hidden="true" hidden>#</a> <a href="/other">Another post</a></h3><p>A teaser.</p></article>';
  const f = fixture(`${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(5)}${card}<p>The end.</p></article>`);
  const text = f.capture().blocks?.map(b => b.text).join('');
  assert(text?.includes('The end.') && !text.includes('teaser') && !text.includes('Another post'), 'Wrong capture: ' + text?.slice(-200));
  f.close();
});
test('A news article saves with the answers in its body and without the headlines after it', () => {
  const answer = '<article><p>An answer.</p></article>';
  const f = fixture(`${declared}<article><h1>The post</h1><div id="article-body">${`<p>${paragraph}</p>`.repeat(5)}<h2>Questions</h2>${answer.repeat(2)}<p>The end.</p></div><section><h3>Latest</h3><ul><li><a href="/other">Another story</a></li></ul></section></article>`);
  const text = f.capture().blocks?.map(b => b.text).join('');
  assert(text?.includes('An answer.') && text.includes('The end.') && !text.includes('Another story'), 'Wrong capture: ' + text?.slice(-200));
  f.close();
});
test('A post split over several pages is refused, but not one that links to the next post', () => {
  const page = link => `${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(5)}<a rel="next" href="${link}">Next</a></article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`;
  for (const link of ['/post/2', '/post/page/2/', '/post?page=2', '/post/2/?utm_source=pages']) {
    const f = fixture(page(link));
    assert(!!f.capture().error, 'Saved one page of several, with ' + link);
    f.close();
  }
  for (const [last, back] of [['/post/2/', '<link rel="prev" href="/post/">'], ['/post/2/', '<a href="/post/"><div>1</div></a>'], ['/post/page/2', '<a rel="prev" href="/post">Back</a>'], ['/post?page=2', '<a href="/post">1</a>'],
      ['/post/2/', '<a href="/post/">« Previous page</a>'], ['/post?page=2', '<a href="/post?page=3">More</a>']]) {
    const f = fixture(page('/other-post').replace('<a rel="next"', back + '<a rel="next"'), 'https://example.org' + last);
    assert(!!f.capture().error, 'Saved the last page of a post at ' + last + ', with ' + back);
    f.close();
  }
  const first = fixture('<link rel="next" href="/post/2/">' + page('/other-post'));
  assert(!!first.capture().error, 'Saved the first page of a post whose links to the others sit outside it');
  first.close();
  const numbered = fixture('<link rel="prev" href="/blog/11"><link rel="next" href="/blog/13">' + page('/blog').replace('<a rel="next"', '<a href="#note">1</a> <a href="/blog/12">Permalink</a> <a rel="next"'), 'https://example.org/blog/12');
  assert(!numbered.capture().error, 'Refused a whole post with a number for its address');
  numbered.close();
  for (const link of ['/other-post', '/post/comment-page-2/', '/post?replytocom=2', '/post?page=2fa-help']) {
    const f = fixture(page(link));
    assert(!f.capture().error, 'Refused a whole post, with ' + link);
    f.close();
  }
});
test('A post beside others that says it is not free waits for you to save it', () => {
  const page = free => `${declared}<script type="application/ld+json">{"@type": "NewsArticle", "isAccessibleForFree": ${free}}</script><article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(2)}</article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`;
  const f = fixture(page('false')), free = fixture(page('true'));
  assert(f.summary().paywall && !f.capture().error, 'Would save a preview without asking');
  assert(!free.summary().paywall, 'Held back a free post');
  f.close(); free.close();
});
test('A preview beside other posts waits for you, but not a post whose whole text is in a box named for a paywall', () => {
  const other = '<article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>';
  const page = body => `${declared}<article><h1>The post</h1>${body}</article>${other}`;
  for (const [body, waits] of [[`<p>${paragraph}</p><div id="paywall-form"><p>This article is for subscribers only.</p></div>`, true],
      [`<div class="article__teaser"><p>${paragraph}</p><h2>A turning point</h2></div><div id="registration-wall-site" class="app-access-wall"><h2>Log in or create an account to continue</h2></div>`, true],
      [`<div class="paywall-preview"><p>One idea.</p></div><p>This post is only for subscribers. Read all of it by subscribing below, for free, at any time.</p>`, true],
      [`<div class="site-paywall">${`<p>${paragraph}</p>`.repeat(3)}</div><p>Tags</p>`, false],
      [`<p>${paragraph}</p></article><ul><li><div class="hide-paywall-label"><a href="/next">Another story</a></div></li></ul><article><h3><a href="/third">A third post</a></h3>`, false]]) {
    const f = fixture(page(body)), found = f.summary();
    assert(found.article && found.paywall === waits, (waits ? 'Would save a preview without asking: ' : 'Held back a whole post: ') + body.slice(0, 40));
    f.close();
  }
});
test('Questions that open their answers save with them', () => {
  const f = fixture(`${declared}<article><h1>The post</h1><p>${paragraph}</p><button><h3>Is it safe?</h3></button><p>Yes.</p><h3><button>Is it new?</button></h3><p>No.</p><h3>Notes <button>Copy link</button></h3><button>By Sam <h4>Latest</h4></button><button>Share</button></article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`);
  const text = f.capture().blocks.map(b => b.kind + ':' + b.text);
  assert(text.includes('heading:Is it safe?') && text.includes('heading:Is it new?'), 'Lost a question: ' + JSON.stringify(text));
  assert(text.includes('heading:Notes') && !text.join().includes('Share') && !/Copy link|By Sam/.test(text.join()), 'Saved a button: ' + JSON.stringify(text));
  f.close();
});
test('Text that Tom\'s Hardware hides from screen readers but shows on the page saves', () => {
  const guide = `${declared}<article><h1>The post</h1><p>${paragraph}</p><p class="kiosq-b" aria-hidden="true">The first <a href="/pick">pick</a>.</p><p aria-hidden="true">An icon's name.</p></article>`;
  for (const page of [guide, guide + '<article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>']) {
    const f = fixture(page), text = f.capture().blocks?.map(b => b.text).join('\n');
    assert(text?.includes('The first pick.') && !text.includes('icon'), 'Wrong capture: ' + text?.slice(-200));
    f.close();
  }
});
test('A heading split into letters to animate it still titles the post', () => {
  const letters = [...'The post'].map(c => `<span style="display:block">${c}</span>`).join('');
  const f = fixture(`${declared}<article><h1 aria-label="The post">${letters}</h1><p>${paragraph}</p></article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`);
  assert(f.capture().title === 'The post', 'Titled ' + JSON.stringify(f.capture().title));
  f.close();
});
test('A post beside others is titled by the heading its page is, not a section', () => {
  const f = fixture(`${feed}<title>Building the app, part 1 | A blog</title><article><h2>Building the app, part 1</h2><p>${paragraph}</p><h1>The server</h1><p>${paragraph}</p></article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`);
  assert(f.capture().title === 'Building the app, part 1', 'Titled ' + f.capture().title);
  f.close();
});
test('A script in a roundup does not make its introduction look like the post', () => {
  const item = `<article><h3>An item</h3><p>${paragraph}</p></article>`;
  const f = fixture(`${declared}<article><h1>The post</h1><p>${paragraph}</p><script type="application/json">"${paragraph.repeat(60)}"</script>${item.repeat(3)}</article>`);
  assert(!!f.capture().error, 'Saved ' + JSON.stringify(f.capture()).slice(0, 200));
  f.close();
});
test('A related card is not saved in place of a post that is no article itself', () => {
  const comment = `<article class="comment"><p>A reader's reply.</p></article>`;
  const body = `<h1>The post</h1>${`<p>${paragraph}</p>`.repeat(5)}`;
  for (const [post, card] of [[`<div class="entry-content">${body}</div>`, `<h3>Another post</h3><p>${paragraph}</p>`],
      [`<main><div class="story-body">${body}</div></main>`, `<h3>Another post</h3><p>${paragraph}</p>`],
      [`<main>${body}</main>`, `<h3>Another post</h3><p>${paragraph}</p>`],
      ['<div class="entry-content"><h1>The post</h1><p>Two words.</p></div>', `<h3><a href="/other">Another post</a></h3><p>${paragraph}</p>`],
      ['<main><h1>The post</h1><p>Two words.</p></main>', `<a href="/other"><h3>Another post</h3></a><p>${paragraph}</p>`]]) {
    const f = fixture(`${declared}${post}<article>${card}</article><div id="comments">${comment}</div>`);
    assert(!!f.capture().error && !f.summary().article, 'Saved the card beside ' + post.slice(0, 40) + ': ' + JSON.stringify(f.capture()).slice(0, 200));
    f.close();
  }
});
test('A post saves without the related posts a plugin adds to its body, and is not found through them', () => {
  const comment = `<div id="comments"><article class="comment"><p>A reader's reply.</p></article></div>`;
  for (const plugin of ['jp-relatedposts', 'yarpp-related', 'related-posts', 'related-stories', 'crp_related', 'wp_rp_wrap', 'sharedaddy']) {
    const page = text => `${feed}<title>The post</title><article><h1>The post</h1><div class="entry-content"><p>${text}</p><div class="${plugin}"><h3>Related</h3><div><h4><a href="/other">Another post</a></h4><p>A teaser. ${paragraph}</p></div></div></div></article>${comment}`;
    const f = fixture(page(paragraph + ' The end.')), text = f.capture().blocks?.map(b => b.text).join('');
    assert(text?.includes('The end.') && !text.includes('teaser') && !text.includes('Another post') && !text.includes('Related'), 'Wrong capture with ' + plugin + ': ' + text);
    f.close();
    const short = fixture(page('A caption.'));
    assert(!!short.capture().error && !short.summary().article, 'Saved a caption with ' + plugin + ': ' + JSON.stringify(short.capture()).slice(0, 200));
    short.close();
  }
});
test('A long card folded away in a post does not change what the post saves', () => {
  const card = `<details><summary>Related</summary><article><h3><a href="/other">Another post</a></h3><div class="entry-content">${`<p>A teaser. ${paragraph}</p>`.repeat(4)}</div></article></details>`;
  const f = fixture(`${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(13)}${card}<p>${paragraph}</p><p>${paragraph} The end.</p></article>`);
  const text = f.capture().blocks.map(b => b.text).join('');
  assert(text.includes('The end.') && !text.includes('teaser'), 'Wrong capture: ' + text.slice(-200));
  f.close();
});
test('A roundup whose items are articles is refused, not saved without them', () => {
  const item = `<article><h3>An item</h3><p>${paragraph}</p></article>`;
  const f = fixture(`${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(5)}${item.repeat(5)}</article>`);
  assert(!!f.capture().error, 'Saved part of the roundup');
  f.close();
});
test('A short post is not saved as a card its article holds beside long comments', () => {
  const comment = `<article class="comment"><p>${paragraph.repeat(6)}</p></article>`;
  const f = fixture(`${declared}<article><h1>The post</h1><p>Two words.</p><div id="comments">${comment.repeat(3)}</div><article><div class="entry-content"><p>A teaser.</p></div></article></article>`);
  assert(!!f.capture().error, 'Saved ' + JSON.stringify(f.capture()).slice(0, 200));
  f.close();
});
test('Comments longer than a short post are not saved in its place', () => {
  const comment = `<article class="comment">${`<p>${paragraph}</p>`.repeat(3)}</article>`;
  const post = '<h1>The post</h1><p>Two words.</p>', list = `<div id="comments">${comment.repeat(2)}</div>`;
  for (const page of [`<article>${post}</article>${list}`, `<article>${post}${list}</article>`]) {
    const f = fixture(page);
    assert(!f.summary().article && !!f.capture().error, 'Saved the comments: ' + JSON.stringify(f.capture()).slice(0, 200));
    f.close();
  }
});
test('A blog post saves without the comments its page marks up as articles', () => {
  const comment = `<li class="comment"><article class="comment-body"><p>${paragraph.repeat(6)}</p></article></li>`;
  const f = fixture(`${feed}<title>The post</title><article><h1>The post</h1><p>${paragraph}</p></article><div id="comments"><ol class="comment-list">${comment.repeat(2)}</ol></div>`);
  const doc = f.capture();
  assert(doc.title === 'The post' && doc.blocks.length === 1, 'Wrong capture: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
test('A blog post saves without the comments its own article holds', () => {
  const comment = `<article class="comment"><p>A reader's reply.</p></article>`;
  const f = fixture(`${feed}<title>The post</title><article><h1>The post</h1><p>${paragraph}</p><div class="comments">${comment.repeat(2)}</div></article>`);
  const doc = f.capture();
  assert(doc.title === 'The post' && doc.blocks.length === 1, 'Wrong capture: ' + JSON.stringify(doc).slice(0, 200));
  f.close();
});
test('A blog\'s front page is refused even when its newest post is far longer than the rest', () => {
  const f = fixture(`${feed}<meta property="og:type" content="website"><article><h2>Newest</h2>${`<p>${paragraph}</p>`.repeat(6)}</article><article><h2>Older</h2><p>Short.</p></article>`);
  assert(!!f.capture().error && f.summary().refused, 'Saved the front page');
  f.close();
});
test('A site\'s front page is refused beside its posts, but not a post the front page\'s address opens', () => {
  const page = `${declared}<article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(2)}</article><article><h3><a href="/other">Another post</a></h3><p>A teaser.</p></article>`;
  const linked = fixture('<link rel="canonical" href="https://example.org/">' + page, 'https://example.org/?ref=a');
  assert(!!linked.capture().error, 'Saved a front page that a link gave a query');
  linked.close();
  const broken = fixture('<link rel="canonical" href="https://[">' + page, 'https://example.org/post');
  assert(broken.capture().title === 'The post', 'Refused a post whose canonical address is broken');
  broken.close();
  for (const [url, refused] of [['https://example.org/', true], ['https://example.org/?utm_source=x', true], ['https://example.org/?p=12', false], ['https://example.org/#/post', false]]) {
    const f = fixture(page, url);
    assert(!!f.capture().error === refused, (refused ? 'Saved ' : 'Refused ') + url);
    f.close();
  }
});
test('A page of two full articles is refused though it declares itself one', () => {
  const full = `<article>${`<p>${paragraph}</p>`.repeat(5)}</article>`;
  const f = fixture(declared + full + full);
  assert(!!f.capture().error, 'Picked one of two articles');
  f.close();
});
test('Code and bare text folded away in a post save apart from their label', () => {
  const f = fixture(`${feed}<article><h1>The post</h1><p>${paragraph}</p><details><summary>Show the proof</summary>The hidden proof.<pre>let x = 1;\nlet y = 2;</pre></details></article>`);
  const text = f.capture().blocks.map(b => b.text);
  assert(['Show the proof', 'The hidden proof.', 'let x = 1;\nlet y = 2;'].every(part => text.includes(part)), 'Lost it: ' + JSON.stringify(text));
  f.close();
});
test('A live blog is not saved as its introduction alone', () => {
  const update = `<article><h2><a href="/post?block=2">Goal!</a></h2><p>${paragraph}</p></article>`;
  const f = fixture(`${declared}<main><article><h1>The post</h1>${`<p>${paragraph}</p>`.repeat(8)}</article>${update.repeat(5)}</main>`);
  assert(!!f.capture().error, 'Saved the introduction: ' + JSON.stringify(f.capture()).slice(0, 200));
  f.close();
});
testAsync('A chart that changes while it draws saves its picture and description from the same moment', async () => {
  const f = charted();
  assert(f.capture().pending, 'Did not wait for the chart');
  f.doc.querySelector('[role="img"]').setAttribute('aria-label', 'Blue chart');
  f.doc.documentElement.style.setProperty('--bar', 'rgb(0,0,200)');
  let doc = JSON.parse(f.doc.defaultView.__xaveCollector.capture(true));
  for (let i = 0; doc.pending && i < 50; i++) { await pause(100); doc = JSON.parse(f.doc.defaultView.__xaveCollector.capture(true)); }
  const figure = doc.blocks.find(b => b.kind === 'image');
  assert(figure && figure.text === 'Bar chart of weekly merges' && await colorAt(figure, 3 / 8, 1 / 4) === '200,0,0,255', 'Mixed moments: ' + figure?.text);
  f.close();
});
test('A collector reading part of a page, as on MDN, keeps an SVG\'s labels as text', () => {
  const f = fixture('<main id="content"><div><h1>Charts</h1><section class="content-section"><p>' + paragraph + '</p>'
    + '<svg width="300" height="100"><text x="10" y="50">Weekly total</text></svg></section></div></main>', 'https://developer.mozilla.org/en-US/docs/Web/SVG/Charts');
  assert(JSON.stringify(f.capture().blocks).includes('Weekly total'), 'Lost the label');
  f.close();
});
testAsync('Capturing again draws a chart as the page shows it then', async () => {
  const f = charted();
  await drawnCapture(f);
  f.doc.documentElement.style.setProperty('--bar', 'rgb(0,0,200)');
  const figure = (await drawnCapture(f)).blocks.find(b => b.kind === 'image');
  assert(figure && await firstPixel(figure.url) === '0,0,200,255', 'Saved the chart as it was drawn before');
  f.close();
});
const beforeLoadEvent = (html, arrivedFiles = [], {state = 'interactive', parsed = true, styled = arrivedFiles} = {}) => {
  const f = fixture(html);
  const inline = f.doc.styleSheets, linked = [...f.doc.querySelectorAll('link')].filter(({href}) => styled.includes(href)).map(ownerNode => ({ownerNode, href: ownerNode.href}));
  Object.defineProperty(f.doc, 'styleSheets', {get: () => [...[...inline].filter(({href}) => !href), ...linked]});
  Object.defineProperty(f.doc, 'readyState', {value: state, configurable: true});
  f.doc.defaultView.performance.getEntriesByType = type => type === 'resource' ? arrivedFiles.map(name => ({name}))
    : [{name: 'https://example.org/post', responseStatus: 200, domContentLoadedEventStart: parsed ? 9 : 0, domContentLoadedEventEnd: parsed ? 10 : 0}];
  return f;
};
const loadsLater = `${feed}<article><h1>Post</h1><p>${paragraph}</p></article>`;
test('Before the load event a post counts once its text, scripts and styles are in', () => {
  const cdn = 'https://cdn.example.org/';
  const early = (html, arrivedFiles, options) => { const f = beforeLoadEvent(html, arrivedFiles, options); const script = f.doc.querySelector('script[src]'); if (script) script.type = script.dataset.type || ''; const {early} = f.summary(); f.close(); return early; };
  assert(early(loadsLater) === false, 'Waited for the load event of a page whose post is there');
  assert(early(`${feed}<main>Loading</main>`) === true, 'Counted a page before its post');
  assert(early(loadsLater, [], {parsed: false}) === true, 'Counted a post while a module or its imports are on their way');
  const files = {'a script': `<script async type="text/plain" src="${cdn}a"></script>`, ...Object.fromEntries(['application/ECMAScript', 'text/jscript', 'text/livescript'].map(type => ['a script of type ' + type, `<script async type="text/plain" data-type="${type}" src="${cdn}a"></script>`])), 'a stylesheet': `<link rel="stylesheet" media="print" href="${cdn}a">`,
    'a stylesheet with more names': `<link rel="stylesheet preload" as="style" media="print" href="${cdn}a">`, 'a preloaded stylesheet': `<link rel="preload" as="style" href="${cdn}a">`,
    'a preloaded module': `<link rel="modulepreload" href="${cdn}a">`};
  for (const [name, tag] of Object.entries(files)) {
    assert(early(tag + loadsLater) === true, 'Counted a post with ' + name + ' on its way');
    assert(early(tag + loadsLater, [cdn + 'a']) === false, 'Waited though ' + name + ' is in');
    assert(early(tag + loadsLater, [], {state: 'complete'}) === false, 'Waited past the load event for ' + name);
  }
  assert(early(files['a stylesheet'] + loadsLater, [cdn + 'a'], {styled: []}) === true, 'Counted a post before the stylesheets that its stylesheet imports');
  for (const tag of ['<style>p{}</style>', `<script nomodule src="${cdn}a"></script>`, `<link rel="preload" as="font" href="${cdn}a">`, `<link rel="preload" as="image" href="${cdn}a">`])
    assert(early(tag + loadsLater) === false, 'Waited for ' + tag);
});
test('Before the load event a post does not count until its Mermaid diagrams are drawn', () => {
  for (const [drawn, expected] of [['', true], [' data-processed="true"', false]]) {
    const f = beforeLoadEvent(`${feed}<article><h1>Post</h1><p>${paragraph}</p><div class="mermaid"${drawn}>graph TD; A--&gt;B</div></article>`);
    assert(f.summary().early === expected, 'Wrong for a diagram with' + (drawn || ' no drawing'));
    f.close();
  }
});
test('Before the load event a post does not count while styles a script adds can still import more', () => {
  const text = css => style => { style.textContent = css; }, rule = css => style => { style.sheet.insertRule(css); };
  for (const [name, fill, expected] of [
    ['an import', text("@import 'https://cdn.example.org/a.css';"), true],
    ['an import in capitals', text("@IMPORT 'https://cdn.example.org/b.css';"), true],
    ['an import added as a rule', rule("@import 'https://cdn.example.org/c.css';"), true],
    ['no import', text('p {}'), false],
    ['an import only in a comment', text("/* @import 'https://cdn.example.org/d.css'; */ p {}"), false],
  ]) {
    const f = beforeLoadEvent(loadsLater);
    fill(f.doc.head.appendChild(f.doc.createElement('style')));
    const {article, early} = f.summary();
    assert(article && early === expected, 'Wrong for ' + name + ': ' + JSON.stringify({article, early})); f.close();
  }
});
test('Before the load event a post does not count while an async module can still import more', () => {
  const f = beforeLoadEvent(loadsLater);
  f.doc.body.append(Object.assign(f.doc.createElement('script'), {type: 'module', textContent: ''}));
  assert(f.summary().early === true, 'Counted it');
  f.close();
});
test('Before the load event a post does not count on a page that handles that event', () => {
  for (const [target, name] of [['defaultView', 'onload'], [null, 'onreadystatechange']]) {
    const f = beforeLoadEvent(loadsLater);
    (target ? f.doc[target] : f.doc)[name] = () => {};
    assert(f.summary().early === true, 'Counted a page with ' + name);
    f.close();
  }
});
test('X and pages of comments count only after the load event', () => {
  const comment = `<table class="fatitem"><tr><td><span class="titleline"><a href="https://example.org/a">Story</a></span><a class="hnuser">ann</a></td></tr></table>
    <table><tr class="athing comtr"><td class="ind" indent="0"></td><td><a class="hnuser">bob</a><div class="commtext">${paragraph}</div></td></tr></table>`;
  for (const [html, url] of [['<article data-testid="twitterArticleReadView"><div data-testid="twitterArticleRichTextView">' + paragraph + '</div></article>', 'https://x.com/ann/status/1'], [comment, 'https://news.ycombinator.com/item?id=1']]) {
    const f = fixture(html, url);
    f.doc.defaultView.performance.getEntriesByType = type => type === 'navigation' ? [{name: url, domContentLoadedEventEnd: 10}] : [];
    Object.defineProperty(f.doc, 'readyState', {value: 'interactive', configurable: true});
    assert(f.summary().article === true && f.summary().early === true, 'Counted it: ' + url);
    Object.defineProperty(f.doc, 'readyState', {value: 'complete'});
    assert(f.summary().early === false, 'Waited past the load event: ' + url);
    f.close();
  }
});
test('Before the load event a page with any sign of a paywall does not count, so its gate can still show or go', () => {
  const text = `<h1>Post</h1><p>${paragraph}</p>`;
  for (const html of [`<article>${text}<div class="paywall" hidden>Subscribe to read on</div></article>`, `<article>${text}</article><div class="regwall">Sign up to read on</div>`,
    `<article>${text}</article><script type="application/ld+json">{"isAccessibleForFree": false}</script>`]) {
    const f = beforeLoadEvent(feed + html);
    assert(f.summary().early === true, 'Counted it: ' + html.slice(-80));
    Object.defineProperty(f.doc, 'readyState', {value: 'complete'});
    assert(f.summary().early === false, 'Waited past the load event');
    f.close();
  }
});
const withImage = (img, {complete, loadedWidth}) => {
  const f = beforeLoadEvent(`${feed}<article><h1>Post</h1><p>${paragraph}</p>${img}</article>`), el = f.doc.querySelector('img');
  for (const [name, value] of [['complete', complete], ['naturalWidth', loadedWidth], ['naturalHeight', loadedWidth]]) Object.defineProperty(el, name, {value});
  const {early} = f.summary(), images = f.capture().blocks.filter(b => b.kind === 'image');
  f.close();
  return {early, images};
};
test('Before the load event a post waits for an image that can still turn out to be a picture', () => {
  const pixel = 'data:image/gif;base64,R0lGODlhAQABAAAAACw=', coming = {complete: false, loadedWidth: 0}, there = loadedWidth => ({complete: true, loadedWidth});
  for (const [name, img, state] of [['of unknown size', '<img src="a.png" style="width:0">', coming], ['with a border', '<img src="a.png" style="width:0;padding:5px">', coming],
    ['loading lazily', '<img src="a.png" loading="lazy" style="width:0">', coming], ['replacing a pixel', '<img src="a.png" style="min-width:1px">', coming],
    ['hidden until it loads', '<img src="a.png" style="display:none">', coming], ['a script will swap in', `<img src="${pixel}" data-src="a.png">`, there(1)],
    ['a script will swap in for a drawing', `<img src="data:image/svg+xml,%3Csvg/%3E" data-lazy-src="a.png" style="width:300px">`, there(1024)],
    ['blurred in its place', '<img src="a.png" style="width:300px">', there(40)], ['of no declared size', '<img src="a.png" width="0" height="0" sizes="100vw" style="width:auto;height:auto">', coming], ['without an address', '<img class="lazy">', there(0)]])
    assert(withImage(img, state).early === true, 'Counted a post with an image ' + name);
  for (const [name, img, state] of [['tracker pixel', '<img src="a.png" width="1" height="1">', coming], ['hidden tracker', '<img src="a.png" width="0" height="0">', coming],
    ['styled tracker', '<img src="a.png" style="width:1px;height:1px">', coming], ['picture that loaded', '<img src="a.png" data-src="a.png" style="width:300px">', there(800)], ['small icon', '<img src="a.png" style="width:40px">', there(40)]])
    assert(withImage(img, state).early === false, 'Waited for a ' + name);
});
test('Before the load event a post waits for an image whose address or place can still change', () => {
  const sized = 'src="a.png" width="800" height="450"', coming = {complete: false, loadedWidth: 0};
  for (const [name, img] of [['with other sizes', `<img ${sized} srcset="b.png 2x">`], ['with other formats', `<picture><source srcset="b.webp"><img ${sized}></picture>`],
    ['with other formats and no size of its own', '<picture><source srcset="b.webp"><img src="a.png" width="0" height="0"></picture>'],
    ['kept invisible until it loads', `<img ${sized} style="visibility:hidden">`], ['with a load handler', `<img ${sized} onload="0">`], ['with a fallback', `<img ${sized} onerror="0">`],
    ['as small as a tracker, with a fallback', '<img src="a.png" width="1" height="1" onerror="0">'], ['declared small but stretched', '<img src="a.png" width="1" height="1" style="min-width:100px">'], ['declared small but fitted to its content', '<img src="a.png" width="1" height="1" style="width:fit-content">'], ['declared small but shown in its own size', '<img src="a.png" width="1" height="1" style="width:auto;height:auto">'], ['declared small but drawn wide, without its size', '<img src="a.png" width="1" height="1" style="width:100px">']])
    assert(withImage(img, coming).early === true, 'Counted a post with an image ' + name);
});
test('An image still loading in its declared space does not hold the post, and is saved with that size', () => {
  const {early, images} = withImage('<img src="a.png" width="800" height="450">', {complete: false, loadedWidth: 0});
  assert(early === false, 'Waited for it');
  assert(images.length === 1 && images[0].width === 800 && images[0].height === 450, 'Wrong image: ' + JSON.stringify(images));
});
test('An image still loading is not saved with a placeholder size of one pixel', () => {
  const {images} = withImage('<img src="a.png" width="1" height="1" style="width:100%">', {complete: false, loadedWidth: 0});
  assert(images.length === 1 && images[0].width === undefined && images[0].height === undefined, 'Wrong image: ' + JSON.stringify(images));
});
Promise.all(running).then(() => {
  document.getElementById('results').textContent = results.join('\n');
  document.title = 'Xave capture: ' + results.filter(x => x.startsWith('PASS')).length + '/' + results.length + ' passed' + (results.some(x => x.startsWith('FAIL')) ? ' FAILED' : '');
  document.getElementById('summary').textContent = results.filter(x => x.startsWith('PASS')).length + '/' + results.length + ' passed';
});
