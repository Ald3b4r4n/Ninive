// Only the public reader routes are eligible for automatic navigation.
(() => {
  const host = location.hostname;
  const sites = {
    'comix.li': ['Comix', '/', /^\/title\/([^/]+)\/([^/]+-chapter-[^/]+)/],
    'br.comikey.com': ['Comikey Brasil', '/', /^\/read\/([^/]+)\/[^/]+\/([^/]+)/],
    'manhwa18.cc': ['Manhwa18', '/', /^\/webtoon\/([^/]+)\/(chapter-[^/]+)/],
    'mangamillion.shueisha.co.jp': ['MANGA MILLION', '/pt-BR', /^\/(?:pt-BR\/)?title\/([^/]+)\/chapter\/([^/]+)/i],
    'site.soquadrinhos.com': ['SóQuadrinhos', '/marvel-comics/', /^\/([^/]+)\/$/],
    'archive.org': ['Internet Archive Monica', '/details/cebolinha-068/Almanaque%20da%20Monica%20003%20A/', /^\/details\/cebolinha-068\/([^/]+)/]
  };
  if (!sites[host] || location.protocol !== 'https:' || window.niniveMenu) return;
  const [name, home, pattern] = sites[host];
  const archive = host === 'archive.org', catalog = host === 'site.soquadrinhos.com';
  const key = 'ninive.library.v2';
  let items = [];
  try {
    const raw = JSON.parse(localStorage.getItem(key));
    if (Array.isArray(raw)) items = raw.filter(x => x && typeof x.url === 'string' && route(x.url));
  } catch {}
  function route(href) {
    try {
      const url = new URL(href, location.origin);
      if (url.origin !== location.origin || url.username || url.password) return;
      const m = pattern.exec(url.pathname);
      if (!m || (catalog && (url.pathname === home || /^(login|contato|wp-|acervo)/.test(m[1])))) return;
      const id = archive ? m[0] : url.pathname.replace(/\/$/, '');
      // Do not retain tracking, login or signed query parameters.
      const page = url.searchParams.get('page');
      const path = url.pathname + (/^\d+$/.test(page) ? '?page=' + page : '') +
        (/^#(?:page[-=]?)?\d+$/i.test(url.hash) ? url.hash : '');
      return {id, url:path, series:m[1], label:decodeURIComponent(m[2] || m[1]).replace(/.*chapter-/i,'Capítulo ').replace(/^episode-/i,'Episódio ').replace(/-/g,' ')};
    } catch {}
  }
  function persist() {
    try { localStorage.setItem(key, JSON.stringify(items.slice(0, 500))) } catch {}
  }
  const last = items[0];
  if (window.niniveAutoResume && last && location.pathname.replace(/\/$/,'') === home.replace(/\/$/,'') &&
      last.url !== location.pathname + location.search + location.hash) {
    location.replace(new URL(last.url, location.origin).href);
    return;
  }

  let current, stored, panel, restoreUntil = 0, interacted = false, changedAt = 0;
  const find = id => items.find(i => i.id === id);
  function media() {
    if (archive || catalog) return [];
    return Array.from(document.querySelectorAll('img,canvas')).filter(el => {
      const r = el.getBoundingClientRect();
      return r.width >= Math.min(240, innerWidth * .55) && r.height >= 120 &&
        !el.closest('header,nav,aside,footer,[class*="banner"],[class*="advert"]');
    });
  }
  function scroller(first) {
    for (let p = first?.parentElement; p && p !== document.body; p = p.parentElement) {
      const style = getComputedStyle(p);
      if ((p.scrollHeight > p.clientHeight + 5 && /auto|scroll/.test(style.overflowY)) ||
          (p.scrollWidth > p.clientWidth + 5 && /auto|scroll/.test(style.overflowX))) return p;
    }
    return document.scrollingElement;
  }
  function save(patch) {
    if (!current) return;
    const title = document.title.replace(/\s+[|–-]\s+(Comix|Comikey|Manhwa18|Internet Archive).*$/i,'').slice(0,150);
    const item = {...find(current.id), ...current, title:title || current.label, ...patch};
    if (JSON.stringify(items[0]) === JSON.stringify(item)) return;
    items = [item, ...items.filter(x => x.id !== current.id)].slice(0,500);
    persist();
  }
  function sample() {
    if (!current || panel) return;
    if (archive) {
      const page = current.url.match(/\/page\/([^/]+)/)?.[1];
      if (page || interacted) save({page:page || '1'});
      return;
    }
    const images = media();
    const box = scroller(images[0]);
    if (!box) return;
    const horizontal = box.scrollWidth > box.clientWidth + 5 && box.scrollHeight <= box.clientHeight + 5;
    const top = box === document.scrollingElement ? 0 : box.getBoundingClientRect().top;
    const height = box.clientHeight;
    const max = Math.max(0, box.scrollHeight - height);
    if (!interacted && stored && Date.now() < restoreUntil) {
      if (horizontal) {
        box.scrollLeft = stored.x || 0;
        return;
      }
      const target = images[stored.index];
      if (target && images.length > 1) {
        const rect = target.getBoundingClientRect();
        const delta = rect.top - top + rect.height * (stored.offset || 0);
        if (Math.abs(delta) > 2) box.scrollTop += delta;
      } else if (stored.y && max) box.scrollTop = Math.min(max, stored.y);
      return;
    }
    if (!interacted) return;
    const progress = {y:Math.round(box.scrollTop), x:Math.round(box.scrollLeft)};
    if (horizontal) {
      const center = box.getBoundingClientRect().left + box.clientWidth / 2;
      const visible = images.findIndex(img => {
        const rect = img.getBoundingClientRect();
        return rect.left <= center && rect.right >= center;
      });
      if (visible >= 0) {
        progress.page = visible + 1;
        progress.total = images.length;
        if (visible > 0 && visible === images.length - 1) progress.done = true;
      }
      save(progress);
      return;
    }
    const index = images.findIndex(img => img.getBoundingClientRect().bottom > top + 1);
    if (index >= 0 && images.length > 1) {
      const r = images[index].getBoundingClientRect();
      if (r.top < top + height) {
        progress.index = index;
        progress.offset = Math.max(0, (top - r.top) / r.height);
        progress.page = index + 1;
        progress.total = images.length;
      }
    }
    const pageNumber = new URL(location.href).searchParams.get('page') || location.hash.match(/^#(?:page[-=]?)?(\d+)$/i)?.[1];
    if (/^\d+$/.test(pageNumber)) progress.page = pageNumber;
    if (!catalog && max > height && box.scrollTop >= max - 5 && images.length > 1 && Date.now()-changedAt > 1500)
      progress.done = true;
    save(progress);
  }
  function sync() {
    const next = route(location.href);
    if (next?.id !== current?.id) {
      panel?.remove(); panel = null;
      interacted = false;
      stored = next && find(next.id);
      changedAt = Date.now();
      restoreUntil = changedAt + 10000;
      current = next;
      if (next && stored && !archive) save({});
    }
    current = next;
    sample();
  }
  for (const type of ['pointerdown','wheel','touchmove','keydown']) {
    addEventListener(type, () => { if (!panel && current) interacted = true }, {capture:true,passive:true});
  }
  addEventListener('scroll', e => {
    if (!panel && current && (!stored || Date.now() >= restoreUntil)) interacted = true;
  }, true);
  addEventListener('pagehide', sample);
  addEventListener('visibilitychange', sample);
  addEventListener('hashchange', sync);
  setInterval(() => { if (!document.hidden) sync() }, 500);
  sync();

  function entries() {
    const links = new Map();
    for (const link of document.querySelectorAll(catalog ? '.entry-content a[href]' : 'a[href]')) {
      const entry = route(link.href);
      if (!entry || links.has(entry.id)) continue;
      const text = link.innerText?.trim().replace(/\s+/g,' ').slice(0,110);
      links.set(entry.id, {...entry, title:text || entry.label});
    }
    return [...links.values()];
  }
  function close() { panel?.remove(); panel = null }
  function show(history) {
    close();
    panel = document.createElement('div');
    panel.style.cssText = 'position:fixed!important;inset:0!important;z-index:2147483647!important;display:block!important;background:#12203988!important';
    const root = panel.attachShadow({mode:'open'});
    root.innerHTML = `
      <style>
        *{box-sizing:border-box}
        section{position:absolute;inset:0 0 0 auto;width:min(100%,460px);background:#f4f6fa;color:#192840;font:15px/1.4 system-ui,sans-serif;display:flex;flex-direction:column;text-align:left;padding:18px}
        header,nav,a{display:flex;align-items:center;justify-content:space-between;gap:8px}
        header{font-size:20px;font-weight:700;margin-bottom:12px}
        button,a{color:inherit;background:white;border:1px solid #dce4ef;border-radius:12px;padding:13px;font:600 14px system-ui;cursor:pointer;text-decoration:none}
        nav button{flex:1}nav{margin:8px 0}
        main{overflow:auto;overscroll-behavior:contain;flex:1}
        a{margin:6px 0;overflow-wrap:anywhere}
        small{display:block;color:#51657e;font-size:12px;margin-top:4px}
        .selected,.resume{background:#204c90;color:white}.resume small{color:#dbeafe}
        .done{color:#126748;background:#def6e9;border-radius:15px;padding:4px 8px}
        span{flex-shrink:0;color:#255bad;font-size:12px}
        footer{display:grid;gap:8px;margin-top:10px}
      </style>
      <section role="dialog" aria-label="Leituras">
        <header><b></b><button aria-label="Fechar">×</button></header>
        <div></div><nav><button>Nesta página</button><button>Histórico</button></nav>
        <small></small><main></main><footer></footer>
      </section>`;
    const el = s => root.querySelector(s);
    el('b').textContent = name;
    el('header button').onclick = close;
    panel.onclick = e => { if (e.composedPath()[0] === panel) close() };
    const links = entries();
    history ??= !links.length;
    root.querySelectorAll('nav button').forEach((button,i) => {
      if (!!i === history) button.className = 'selected';
      button.onclick = () => show(!!i);
    });
    function row(entry, resume) {
      const a = document.createElement('a');
      const title = document.createElement('div');
      const note = document.createElement('small');
      const badge = document.createElement('span');
      const item = find(entry.id);
      const target = route(item?.url || entry.url);
      if (!target) return;
      a.href = new URL(target.url, location.origin).href;
      a.onclick = () => {
        close();
        if (current?.id === entry.id && item) {
          stored = item; interacted = false; restoreUntil = Date.now() + 3000;
        }
      };
      title.textContent = resume ? 'Continuar lendo' : entry.title;
      note.textContent = resume ? entry.title : entry.label;
      if (item?.page) note.textContent += ' · Pág. ' + item.page + (item.total ? ' de ' + item.total : '');
      title.append(note);
      badge.textContent = resume ? '→' : item?.done ? '✓ Lido' : item ? 'Em leitura' : 'Não lido';
      if (item?.done && !resume) badge.className = 'done';
      if (resume) { a.className = 'resume'; badge.style.color = 'white' }
      a.append(title,badge);
      el(resume ? 'section > div' : 'main').append(a);
    }
    if (items[0]) row(items[0], true);
    const rows = history ? items : links;
    el('section > small').textContent = rows.length ? rows.filter(x => find(x.id)?.done).length + ' de ' + rows.length + ' lidos' :
      history ? 'Abra um capítulo e comece a leitura para salvar seu progresso.' : 'Nenhum capítulo identificado. Use a lista do site.';
    rows.forEach(entry => row(entry,false));
    function action(title, handler) {
      const button = document.createElement('button');
      button.textContent = title;
      button.onclick = handler;
      el('footer').append(button);
    }
    if (current) {
      const done = !!find(current.id)?.done;
      action(done ? 'Marcar como em leitura' : 'Marcar como lido', () => {
        save({done:!done}); show(true);
      });
    }
    action('Início da fonte', () => { close(); location.assign(home) });
    document.body.append(panel);
    el('header button').focus({preventScroll:true});
  }
  window.niniveMenu = () => { if (panel) close(); else { sync(); show() } };
})();
