// Theme toggle (Auto via prefers-color-scheme, manual override stored in localStorage).
const themeBtn = document.getElementById('theme-toggle');
if (themeBtn) {
  themeBtn.addEventListener('click', () => {
    const root = document.documentElement;
    const cur = root.getAttribute('data-theme');
    const sysLight = window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches;
    const next = (cur ? cur === 'light' : sysLight) ? 'dark' : 'light';
    root.setAttribute('data-theme', next);
    try { localStorage.setItem('sgw-theme', next); } catch {}
  });
}

// Diagrams, copy buttons and the "On this page" highlight for the user guide pages.

const diagrams = document.querySelectorAll('pre.mermaid');
if (diagrams.length) {
  import('https://cdn.jsdelivr.net/npm/mermaid@11.4.1/dist/mermaid.esm.min.mjs')
    .then(({ default: mermaid }) => {
      mermaid.initialize({
        startOnLoad: false,
        theme: 'base',
        securityLevel: 'strict',
        fontFamily: 'Inter, -apple-system, "Segoe UI", Roboto, sans-serif',
        themeVariables: {
          darkMode: true,
          background: '#071A34',
          fontSize: '15px',
          primaryColor: '#0E5A2C',
          primaryTextColor: '#E3ECFF',
          primaryBorderColor: '#5CE07A',
          secondaryColor: '#3B1B66',
          secondaryTextColor: '#E3ECFF',
          secondaryBorderColor: '#A45CF0',
          tertiaryColor: '#0B4F57',
          tertiaryTextColor: '#E3ECFF',
          tertiaryBorderColor: '#6EE8F0',
          lineColor: '#5479A8',
          textColor: '#E3ECFF',
          mainBkg: '#0E5A2C',
          nodeBorder: '#5CE07A',
          clusterBkg: '#010C27',
          clusterBorder: '#5479A8',
          titleColor: '#A9B8D6',
          edgeLabelBackground: '#071A34',
          actorBkg: '#0E5A2C',
          actorBorder: '#5CE07A',
          actorTextColor: '#E3ECFF',
          actorLineColor: '#5479A8',
          signalColor: '#A9B8D6',
          signalTextColor: '#E3ECFF',
          labelBoxBkgColor: '#3B1B66',
          labelBoxBorderColor: '#A45CF0',
          labelTextColor: '#E3ECFF',
          loopTextColor: '#A9B8D6',
          noteBkgColor: '#3B1B66',
          noteBorderColor: '#A45CF0',
          noteTextColor: '#E3ECFF',
          activationBkgColor: '#132A4A',
          activationBorderColor: '#6EE8F0',
          sequenceNumberColor: '#010C27',
        },
      });
      return mermaid.run({ nodes: diagrams });
    })
    .catch((error) => console.warn('Diagrams could not be drawn:', error));
}

for (const block of document.querySelectorAll('.code')) {
  const code = block.querySelector('code');
  if (!code || !navigator.clipboard) continue;
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'copy-button';
  button.textContent = 'Copy';
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(code.innerText);
      button.textContent = 'Copied';
      button.classList.add('copied');
    } catch {
      button.textContent = 'Press Ctrl+C';
    }
    setTimeout(() => {
      button.textContent = 'Copy';
      button.classList.remove('copied');
    }, 1800);
  });
  block.append(button);
}

const tocLinks = [...document.querySelectorAll('.toc a')];
if (tocLinks.length && 'IntersectionObserver' in window) {
  const byId = new Map(tocLinks.map((a) => [decodeURIComponent(a.hash.slice(1)), a]));
  const visible = new Set();
  const observer = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting) visible.add(entry.target.id);
        else visible.delete(entry.target.id);
      }
      const first = [...byId.keys()].find((id) => visible.has(id));
      if (!first) return;
      for (const link of tocLinks) link.classList.toggle('active', link === byId.get(first));
    },
    { rootMargin: '-72px 0px -55% 0px' },
  );
  for (const id of byId.keys()) {
    const heading = document.getElementById(id);
    if (heading) observer.observe(heading);
  }
}

// The guide's page list is a collapsible menu on phones, and always open on wider screens.
const docNav = document.querySelector('.doc-nav');
if (docNav) {
  const narrow = window.matchMedia('(max-width: 860px)');
  if (narrow.matches) docNav.open = false;
  narrow.addEventListener('change', () => (docNav.open = !narrow.matches));
  docNav.querySelector('summary').addEventListener('click', (event) => {
    if (!narrow.matches) event.preventDefault();
  });
}
