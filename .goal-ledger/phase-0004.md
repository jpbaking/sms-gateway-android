# phase-0004 — Update the website build to Node.js 26 LTS

- Status: ongoing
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
1. [ongoing] Build the site before any change and copy site/dist to a temporary folder outside the repo — done when: the copy exists
2. [todo] Set marked 18.4.4 and highlight.js 11.13.0 in site/package.json, run `npm install` in site/, and fix site/build.mjs if the API changed — done when: `npm run build` in site/ exits 0
3. [todo] Compare the new site/dist with the copy (`diff -r`), and record each kind of difference in `## Evidence` — done when: no `id=` attribute, link target, or visible text differs
4. [todo] Set node-version to 26 in .github/workflows/pages.yml, and update any Node.js version named in CONTRIBUTING.md — done when: `grep -n 'node-version' .github/workflows/pages.yml` shows 26

## Verify
```sh
(cd site && npm ci --no-audit --no-fund && npm run build && npm audit) && grep -q 'node-version: 26' .github/workflows/pages.yml && docker run --rm -v "$PWD:/repo" --workdir /repo rhysd/actionlint:latest .github/workflows/pages.yml
```

## Escalate when
- a heading ID, link target, or visible text changes and site/build.mjs cannot restore it → stop, set Status: needs-human — reason: the page and the difference

## Log
- (append-only, one line per event)

## Evidence
- (append-only: command → observed result)
