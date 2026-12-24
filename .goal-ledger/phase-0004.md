# phase-0004 — Update the website build to Node.js 26 LTS

- Status: done
- Owner: executor
- Depends on: phase-0003
- Goal: The site builds with current packages on Node.js 26 and its pages do not change unintentionally.
- Done when: the Verify block exits 0
- Pattern to follow: none

## Context
site/build.mjs renders docs/ with marked and highlight.js. marked moves three majors (15 to 18), which can change heading IDs or HTML.
Heading IDs matter: the apps' help buttons link to them by anchor.
Both versions are pinned exactly in site/package.json; keep that style.

## Scope
- In: site/package.json, site/package-lock.json, site/build.mjs, .github/workflows/pages.yml, CONTRIBUTING.md
- Out: docs/, site/src/, app/, companion/

## Sub-tasks
1. [done] Build the site before any change and copy site/dist to a temporary folder outside the repo — done when: the copy exists
2. [done] Set marked 18.4.4 and highlight.js 11.13.0 in site/package.json, run `npm install` in site/, and fix site/build.mjs if the API changed — done when: `npm run build` in site/ exits 0
3. [done] Compare the new site/dist with the copy (`diff -r`), and record each kind of difference in `## Evidence` — done when: no `id=` attribute, link target, or visible text differs
4. [done] Set node-version to 26 in .github/workflows/pages.yml, and update any Node.js version named in CONTRIBUTING.md — done when: `grep -n 'node-version' .github/workflows/pages.yml` shows 26

## Verify
```sh
(cd site && npm ci --no-audit --no-fund && npm run build && npm audit) && grep -q 'node-version: 26' .github/workflows/pages.yml && docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:latest .github/workflows/pages.yml
```

## Escalate when
- a heading ID, link target, or visible text changes and site/build.mjs cannot restore it → stop, set Status: needs-human — reason: the page and the difference

## Log
- (append-only, one line per event)
- sub-task 1: built the unchanged site and copied dist to a temporary folder outside the repo; a second build was identical, so output is repeatable
- sub-task 2: marked 18.4.4 and highlight.js 11.13.0 pinned; build.mjs needed no change
- sub-task 3: compared old and new dist with `diff -r` and an HTML parser
- sub-task 4: node-version 26 in pages.yml; CONTRIBUTING.md names no Node.js version, so it is unchanged

## Evidence
- (append-only: command → observed result)
- `npm run build` before and after the upgrade → exit 0, 12 guide pages and the landing page; same 21 files
- `diff -r` old and new dist → 8 docs pages differ (api, events, getting-started, https, index, multi-sim, tunnel, webhooks); the landing page and assets are identical
- HTML parser comparison of those 8 pages → id, href, src and other checked attributes, all tags except highlight spans, code block text, and visible text are identical
- Difference 1: command-line flags in shell samples (such as -H) are now wrapped in hljs-attr, so they get a colour; "in" and "export" inside openssl flags are no longer coloured as keywords
- Difference 2: docs/index.html loses blank lines after two </p> tags; nothing visible
- Difference 3: the JSON body in the http sample of docs/webhooks.html (source docs/webhooks.md:72) is now auto-detected as CSS instead of JSON by highlight.js, so its colours change; the text is the same
- `grep -n 'node-version' .github/workflows/pages.yml` → 27: node-version: 26
- Verify block on Node v26.15.0 → exit 0; npm audit "found 0 vulnerabilities"; actionlint on pages.yml no findings
