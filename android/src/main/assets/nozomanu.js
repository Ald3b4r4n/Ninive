(autoResume => {
  if (location.origin !== 'https://nozomanu-fushi.online' || window.niniveReader) return;
  const chapter = path => /^\/manga\/(?:nozomanu-fushi-no-boukensha|anime-name)-chapter-([\d.-]+)\/$/.exec(path)?.[1];
  const key = 'ninive.reading.v1';
  let data;
  try { data = JSON.parse(localStorage.getItem(key)) } catch {}
  if (!data || typeof data.pages !== 'object' || !data.pages) data = {pages:{}};
  const path = location.pathname;
  const list = document.querySelector('#Chapters_List');
  if (list) {
    const links = Array.from(list.querySelectorAll('li a[href]')).filter(a =>
      a.origin === location.origin && chapter(a.pathname));
    if (!links.length) return;
    const last = links.find(a => a.pathname === data.last);
    if (autoResume && last && data.pages[data.last]) {
      location.replace(last.href);
      return;
    }
    window.niniveReader = true;
    const root = list.attachShadow({mode:'open'});
    root.innerHTML = `
      <style>
        :host{display:block!important;width:100%!important;margin:auto!important}
        section{max-width:680px;margin:auto;text-align:left;font:15px/1.45 system-ui,sans-serif;color:#192840;background:#f4f6fa;padding:16px;border-radius:20px}
        header,a{display:flex;align-items:center;justify-content:space-between;gap:8px}
        header{margin:6px 2px 16px;font-weight:700;font-size:20px}
        small{font-size:13px;color:#596981;font-weight:500}
        a{color:inherit;text-decoration:none;background:white;padding:15px 14px;border-radius:12px;margin-top:6px;border:1px solid #e1e7ef;font-weight:600}
        a:active,a:hover{border-color:#4670b1}
        .done small{color:#136249;background:#ddf6e9;border-radius:20px;padding:3px 10px}
        .active small{color:#255bad}
        .resume{background:#204c90;color:white;padding:18px;margin-bottom:20px;font-size:17px}
        .resume small{color:#d6e7ff;display:block;margin-bottom:4px}
        .resume span{font-size:24px}
      </style>
      <section><header>Capítulos<small></small></header></section>`;
    const box = root.querySelector('section');
    let count = 0;
    function row(link, label, state, kind) {
      const a = document.createElement('a');
      a.href = link.href;
      a.className = kind;
      const title = document.createElement('div');
      const note = document.createElement('small');
      note.textContent = state;
      if (kind === 'resume') {
        title.append(note, label);
        const arrow = document.createElement('span');
        arrow.textContent = '→';
        a.append(title, arrow);
      } else {
        title.textContent = label;
        a.append(title, note);
      }
      box.append(a);
    }
    if (last && data.pages[data.last]) {
      const saved = data.pages[data.last];
      row(last, 'Capítulo ' + chapter(data.last) + ' · Pág. ' + (saved.index + 1), 'Continuar lendo', 'resume');
    }
    for (const link of links) {
      const saved = data.pages[link.pathname];
      if (saved?.done) count++;
      row(link, 'Capítulo ' + chapter(link.pathname),
        saved?.done ? '✓ Lido' : saved ? 'Pág. ' + (saved.index + 1) + ' de ' + saved.total : 'Não lido',
        saved?.done ? 'done' : saved ? 'active' : '');
    }
    root.querySelector('header small').textContent = count + ' de ' + links.length + ' lidos';
    addEventListener('pageshow', e => { if (e.persisted) location.reload() });
    if (autoResume || location.hash === '#Chapters_List') list.scrollIntoView();
    return;
  }

  if (!chapter(path)) return;
  const images = Array.from(document.querySelectorAll('.entry-content img[data-original-height], .entry-content img[src*="blogger.googleusercontent.com"], .entry-content img[alt^="read page"]'));
  if (!images.length) return;
  window.niniveReader = true;
  const previous = data.pages[path];
  if (previous) {
    data.last = path;
    try { localStorage.setItem(key, JSON.stringify(data)) } catch {}
    for (const img of images.slice(0, previous.index + 1)) {
      if (!img.height) img.loading = "eager";
    }
  }
  let restoring = !!previous;
  function save() {
    if (restoring) return;
    const viewport = window.visualViewport;
    const top = viewport?.offsetTop || 0;
    const height = viewport?.height || innerHeight;
    const rects = images.map(img => img.getBoundingClientRect());
    let index = rects.findIndex(r => r.bottom > top && r.height > 0);
    if (index < 0) index = rects.length - 1;
    const r = rects[index];
    if (!r.height || r.top >= top + height) return;
    const last = rects[rects.length - 1];
    const done = data.pages[path]?.done || (last.height > 0 && last.bottom <= top + height + 4 &&
      images[images.length - 1].naturalWidth > 0);
    data.pages[path] = {index, offset:Math.min(1, Math.max(0, (top - r.top) / r.height)), total:images.length, done};
    data.last = path;
    try { localStorage.setItem(key, JSON.stringify(data)) } catch {}
  }
  function finish() {
    if (!restoring) return;
    restoring = false;
    observer.disconnect();
  }
  function restore() {
    if (!restoring) return;
    const img = images[previous.index];
    if (!img) return finish();
    const rect = img.getBoundingClientRect();
    if (rect.height) scrollBy(0, rect.top + rect.height * previous.offset);
  }
  const observer = new ResizeObserver(restore);
  if (restoring) {
    images.slice(0, previous.index + 1).forEach(img => observer.observe(img));
    restore();
    for (const event of ['touchstart','wheel','pointerdown','keydown'])
      addEventListener(event, finish, {once:true, passive:true});
    setTimeout(finish, 15000);
  } else save();
  let scheduled = false;
  function update() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(() => { scheduled = false; save() });
  }
  addEventListener('scroll', update, {passive:true});
  window.visualViewport?.addEventListener('scroll', update);
  images[images.length - 1].addEventListener('load', update);
  addEventListener('pagehide', save);
})(window.niniveAutoResume === true);
