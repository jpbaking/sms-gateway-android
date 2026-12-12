// Builds the GitHub Pages site into site/dist/:
//   /            the landing page (site/src/index.html)
//   /docs/       the user guide, rendered from docs/*.md, which stay the single source
import { cp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Marked } from 'marked';
import hljs from 'highlight.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(here, '..');
const docsDir = path.join(repoRoot, 'docs');
const srcDir = path.join(here, 'src');
const outDir = path.join(here, 'dist');

const REPO = 'https://github.com/jpbaking/sms-gateway-android';
const SITE = 'https://sms-gateway-android.lazyway.io';

const escapeHtml = (s) =>
  s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

const decodeEntities = (s) =>
  s
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, '&');

const stripTags = (html) => decodeEntities(html.replace(/<[^>]+>/g, ''));

/** Heading ids that match GitHub's, so the docs' existing `page.md#anchor` links keep working. */
function createSlugger() {
  const seen = new Map();
  return (text) => {
    const base = text
      .toLowerCase()
      .trim()
      .replace(/[^\p{L}\p{N}\p{M}\s_-]/gu, '')
      .replace(/\s/g, '-');
    const count = seen.get(base);
    seen.set(base, count === undefined ? 0 : count + 1);
    return count === undefined ? base : `${base}-${count + 1}`;
  };
}

/** Points a link written for GitHub's Markdown view at the right place on the site. */
function rewriteHref(href) {
  if (!href || /^([a-z]+:|#|\/\/)/i.test(href)) return href;
  const [target, hash] = href.split('#');
  const anchor = hash ? `#${hash}` : '';
  if (target.startsWith('../')) {
    const repoPath = target.replace(/^(\.\.\/)+/, '');
    const kind = /\.[a-z0-9]+$/i.test(repoPath) ? 'blob' : 'tree';
    return `${REPO}/${kind}/main/${repoPath}${anchor}`;
  }
  if (target === 'README.md') return `./${anchor}`;
  if (target.endsWith('.md')) return `${target.slice(0, -3)}.html${anchor}`;
  return href;
}

function renderMarkdown(markdown) {
  const slug = createSlugger();
  const toc = [];
  let title = '';
  let description = '';

  const marked = new Marked({ gfm: true });
  marked.use({
    walkTokens(token) {
      if (token.type === 'link' || token.type === 'image') token.href = rewriteHref(token.href);
      if (!description && token.type === 'paragraph') {
        description = stripTags(marked.parseInline(token.text)).replace(/\s+/g, ' ').trim();
      }
    },
    renderer: {
      heading({ tokens, depth }) {
        const inner = this.parser.parseInline(tokens);
        const text = stripTags(inner);
        const id = slug(text);
        if (depth === 1 && !title) title = text;
        if (depth === 2) toc.push({ id, html: inner });
        if (depth === 1) return `<h1 id="${id}">${inner}</h1>\n`;
        return `<h${depth} id="${id}"><a class="anchor" href="#${id}" aria-label="Link to this section">#</a>${inner}</h${depth}>\n`;
      },
      code({ text, lang }) {
        const language = (lang || '').trim().split(/\s+/)[0];
        if (language === 'mermaid') {
          return `<figure class="diagram"><pre class="mermaid">${escapeHtml(text)}</pre></figure>\n`;
        }
        const known = language && hljs.getLanguage(language);
        const body = known ? hljs.highlight(text, { language }).value : escapeHtml(text);
        const label = language ? `<span class="code-lang">${escapeHtml(language)}</span>` : '';
        return `<div class="code">${label}<pre><code class="hljs">${body}</code></pre></div>\n`;
      },
      table(token) {
        return `<div class="table-wrap">${this.constructor.prototype.table.call(this, token)}</div>\n`;
      },
    },
  });

  const html = marked.parse(markdown);
  if (description.length > 180) description = `${description.slice(0, 177).replace(/\s+\S*$/, '')}…`;
  return { html, toc, title, description };
}

/** The guide's page order, taken from the table in docs/README.md. */
function readNav(readme) {
  const pages = [{ file: 'README.md', title: 'Overview', summary: '' }];
  for (const match of readme.matchAll(/^\|\s*\[([^\]]+)\]\(([^)#]+\.md)\)\s*\|\s*(.+?)\s*\|\s*$/gm)) {
    pages.push({ title: match[1], file: match[2], summary: match[3] });
  }
  return pages;
}

const pageHref = (file) => (file === 'README.md' ? './' : `${file.slice(0, -3)}.html`);

function fill(template, values) {
  return template.replace(/\{\{(\w+)\}\}/g, (_, key) => {
    if (!(key in values)) throw new Error(`Template value missing: ${key}`);
    return values[key];
  });
}

async function build() {
  await rm(outDir, { recursive: true, force: true });
  await mkdir(path.join(outDir, 'docs'), { recursive: true });

  const [docTemplate, landingTemplate, header, footer] = await Promise.all(
    ['doc.html', 'index.html', 'partials/header.html', 'partials/footer.html'].map((f) =>
      readFile(path.join(srcDir, f), 'utf8'),
    ),
  );

  const readme = await readFile(path.join(docsDir, 'README.md'), 'utf8');
  const nav = readNav(readme);

  const docFiles = (await readdir(docsDir)).filter((f) => f.endsWith('.md'));
  const missing = docFiles.filter((f) => !nav.some((p) => p.file === f));
  if (missing.length) throw new Error(`Add these pages to the table in docs/README.md: ${missing.join(', ')}`);

  for (const [index, page] of nav.entries()) {
    const markdown = await readFile(path.join(docsDir, page.file), 'utf8');
    const { html, toc, title, description } = renderMarkdown(markdown);

    const navHtml = nav
      .map((p) => {
        const current = p.file === page.file ? ' aria-current="page"' : '';
        return `<li><a href="${pageHref(p.file)}"${current}>${escapeHtml(p.title)}</a></li>`;
      })
      .join('\n');

    const tocHtml = toc.length
      ? `<nav class="toc" aria-label="On this page"><p class="toc-title">On this page</p><ul>${toc
          .map((t) => `<li><a href="#${t.id}">${t.html}</a></li>`)
          .join('')}</ul></nav>`
      : '';

    const prev = nav[index - 1];
    const next = nav[index + 1];
    const pager = [
      prev
        ? `<a class="pager-prev" href="${pageHref(prev.file)}"><span>Previous</span>${escapeHtml(prev.title)}</a>`
        : '<span></span>',
      next
        ? `<a class="pager-next" href="${pageHref(next.file)}"><span>Next</span>${escapeHtml(next.title)}</a>`
        : '<span></span>',
    ].join('');

    const outName = page.file === 'README.md' ? 'index.html' : `${page.file.slice(0, -3)}.html`;
    const pageTitle = page.file === 'README.md' ? 'User guide' : title || page.title;
    await writeFile(
      path.join(outDir, 'docs', outName),
      fill(docTemplate, {
        header: fill(header, { root: '../' }),
        footer: fill(footer, { root: '../' }),
        title: escapeHtml(pageTitle),
        description: escapeHtml(description || page.summary),
        canonical: `${SITE}/docs/${outName === 'index.html' ? '' : outName}`,
        nav: navHtml,
        toc: tocHtml,
        content: html,
        pager,
        editUrl: `${REPO}/edit/main/docs/${page.file}`,
      }),
    );
  }

  const docCards = nav
    .filter((p) => p.summary)
    .map(
      (p) =>
        `<a class="doc-card" href="docs/${pageHref(p.file)}"><span class="doc-card-title">${escapeHtml(
          p.title,
        )}</span><span class="doc-card-text">${stripTags(new Marked().parseInline(p.summary))}</span></a>`,
    )
    .join('\n');

  await writeFile(
    path.join(outDir, 'index.html'),
    fill(landingTemplate, {
      header: fill(header, { root: '' }),
      footer: fill(footer, { root: '' }),
      docCards,
    }),
  );

  await cp(path.join(srcDir, 'assets'), path.join(outDir, 'assets'), { recursive: true });
  await cp(path.join(docsDir, 'images'), path.join(outDir, 'docs', 'images'), { recursive: true });
  await cp(path.join(docsDir, 'images', 'icon.png'), path.join(outDir, 'assets', 'icon.png'));
  await writeFile(path.join(outDir, 'CNAME'), `${new URL(SITE).host}\n`);
  await writeFile(path.join(outDir, '.nojekyll'), '');

  console.log(`Built ${nav.length} guide pages and the landing page into ${path.relative(repoRoot, outDir)}/`);
}

build().catch((error) => {
  console.error(error);
  process.exit(1);
});
