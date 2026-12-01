/*
 * Publicación compartida de SportPro, sin cuenta.
 *
 * La dirección es /p/<id>. La página pide esa publicación a Supabase como invitado (rol anon, migración 037):
 * el servidor solo la entrega si es para «Todos». El id no da permiso de nada.
 * Todo el texto se escribe con textContent: nunca se interpreta como HTML.
 */
(() => {
  'use strict';
  const main = document.getElementById('main');
  const match = /^\/p\/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\/?$/i.exec(location.pathname);
  const id = match ? match[1].toLowerCase() : null;

  function el(tag, cls, text) {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  }
  function state(text) { main.replaceChildren(el('p', 'state', text)); }

  // Abre la app si está instalada; si no, descarga
  const apk = 'https://github.com/AldoRJ24/SportPro/releases/latest/download/SportPro.apk';
  const android = /Android/i.test(navigator.userAgent);
  const target = id && android
    ? 'intent://post/' + id + '#Intent;scheme=sportpro;package=com.sportpro.app;S.browser_fallback_url=' + encodeURIComponent(apk) + ';end'
    : apk;
  for (const b of ['open-top', 'open-bottom']) document.getElementById(b).href = target;

  async function load() {
    if (!id) return state('Este enlace no es válido.');
    const cfg = await (await fetch('/api/config', { cache: 'no-store' })).json();
    if (!cfg.url || !cfg.key) return state('La página no está configurada.');
    const headers = { apikey: cfg.key, 'Content-Type': 'application/json' };
    const r = await fetch(cfg.url + '/rest/v1/rpc/get_posts', {
      method: 'POST', headers, body: JSON.stringify({ p_scope: 'one', p_id: id, p_limit: 1 }),
    });
    if (!r.ok) return state('No se pudo cargar. Inténtalo de nuevo.');
    const post = (await r.json())[0];
    if (!post) return state('Esta publicación ya no está o es privada. Si eres del club, ábrela en la app.');

    const links = await sign(cfg, headers, post.media || []);
    const card = el('article', 'card');
    const who = el('div', 'who');
    const name = post.author_name || post.academy_name || 'SportPro';
    who.append(avatar(cfg, post, name), names(name, post));
    card.append(who);

    if (post.media && post.media.length) {
      const box = el('div', 'media');
      for (const m of post.media) {
        const url = links.get(m.path);
        if (!url) continue;
        if (m.kind === 'video') {
          const v = el('video');
          v.controls = true; v.playsInline = true; v.preload = 'metadata'; v.src = url;
          if (links.get(m.thumb)) v.poster = links.get(m.thumb);
          box.append(v);
        } else {
          const i = el('img');
          i.alt = 'Foto de la publicación'; i.src = url;
          box.append(i);
        }
      }
      card.append(box);
    }
    if (post.kind === 'summary' && post.home_name) {
      const s = el('div', 'score');
      s.append(el('span', '', post.home_name), el('b', '', (post.home_score ?? 0) + ' – ' + (post.away_score ?? 0)), el('span', '', post.away_name));
      card.append(s);
    }
    if (post.text) card.append(el('p', 'text', post.text));
    const likes = post.likes === 1 ? '1 me gusta' : post.likes + ' me gusta';
    const comments = post.comments === 1 ? '1 comentario' : post.comments + ' comentarios';
    card.append(el('p', 'counts', likes + ' · ' + comments));
    main.replaceChildren(card);
    document.title = name + ' en SportPro';
  }

  function avatar(cfg, post, name) {
    const path = post.author_avatar;
    if (path) {
      const i = el('img', 'avatar');
      i.alt = ''; i.src = cfg.url + '/storage/v1/object/public/avatars/' + path.split('/').map(encodeURIComponent).join('/');
      i.addEventListener('error', () => i.replaceWith(el('span', 'avatar', name.charAt(0).toUpperCase())), { once: true });
      return i;
    }
    return el('span', 'avatar', name.charAt(0).toUpperCase());
  }
  function names(name, post) {
    const box = el('div');
    box.append(el('div', 'name', name));
    if (post.academy_name && post.academy_name !== name) box.append(el('div', 'club', post.academy_name));
    return box;
  }

  /** Enlaces temporales (1 hora) de las fotos y videos. Storage solo los da si la publicación es para todos. */
  async function sign(cfg, headers, media) {
    const paths = media.flatMap((m) => [m.path, m.thumb]).filter(Boolean);
    const out = new Map();
    if (!paths.length) return out;
    const r = await fetch(cfg.url + '/storage/v1/object/sign/post-media', { method: 'POST', headers, body: JSON.stringify({ expiresIn: 3600, paths }) });
    if (r.ok) for (const s of await r.json()) if (s.signedURL) out.set(s.path, cfg.url + '/storage/v1' + s.signedURL);
    return out;
  }

  load().catch(() => state('No se pudo cargar. Revisa tu conexión.'));
})();
