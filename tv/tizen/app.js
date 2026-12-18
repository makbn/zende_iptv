/* Zende for Samsung Tizen TV — bundled UI, REST API client, AVPlay playback. */
(function () {
  "use strict";
  var KEY = { L: 37, U: 38, R: 39, D: 40, OK: 13, BACK: 10009, PLAY: 415, PAUSE: 19, PP: 10252, STOP: 413, FF: 417, RW: 412 };
  var $app = document.getElementById("app"), $av = document.getElementById("av"), $toast = document.getElementById("toast");
  var store = {
    get: function (k) { try { return localStorage.getItem(k); } catch (e) { return null; } },
    set: function (k, v) { try { localStorage.setItem(k, v); } catch (e) {} },
    del: function (k) { try { localStorage.removeItem(k); } catch (e) {} },
  };
  var clientTag = "avplay"; // "avplay-compat" asks the server for the converted (HLS H.264) stream instead of direct playback
  var storageKey = "zende.tv.serverUrl"; // marker read by scripts/tizen-configure.mjs
  var server = (store.get(storageKey) || "").replace(/\/+$/, "");
  var screen = null; // {onKey(e), onBack()}

  var T0 = Date.now();
  function dbg() { try { console.log("[zende +" + ((Date.now() - T0) / 1000).toFixed(1) + "s] " + [].slice.call(arguments).join(" ")); } catch (e) {} } // read with: sdb dlog ConsoleMessage
  function toast(m) { $toast.textContent = m; $toast.style.display = "block"; clearTimeout(toast.t); toast.t = setTimeout(function () { $toast.style.display = "none"; }, 3000); }
  function el(tag, cls, text) { var n = document.createElement(tag); if (cls) n.className = cls; if (text != null) n.textContent = text; return n; }
  function abs(p) { return /^https?:/.test(p) ? p : server + "/" + String(p).replace(/^\/+/, ""); }

  /* ---- API ---- */
  function req(method, path, body, retried) {
    return new Promise(function (resolve, reject) {
      var x = new XMLHttpRequest();
      x.open(method, abs(path), true);
      x.timeout = 20000;
      x.setRequestHeader("Content-Type", "application/json"); x.setRequestHeader("X-Zende-Client", clientTag);
      var t = store.get("zende.tv.access"); if (t) x.setRequestHeader("Authorization", "Bearer " + t);
      x.onload = function () {
        if (x.status === 401 && !retried && store.get("zende.tv.refresh")) {
          return refresh().then(function () { return req(method, path, body, true); }).then(resolve, reject);
        }
        if (x.status < 200 || x.status >= 300) return reject({ status: x.status });
        try { resolve(x.responseText ? JSON.parse(x.responseText) : {}); } catch (e) { resolve({}); }
      };
      x.onerror = x.ontimeout = function () { reject({ status: 0 }); };
      x.send(body ? JSON.stringify(body) : null);
    });
  }
  function saveTokens(t) { if (t.accessToken) store.set("zende.tv.access", t.accessToken); if (t.refreshToken) store.set("zende.tv.refresh", t.refreshToken); }
  function refresh() {
    return req("POST", "api/auth/refresh", { refreshToken: store.get("zende.tv.refresh") }, true).then(saveTokens, function (e) { store.del("zende.tv.access"); store.del("zende.tv.refresh"); throw e; });
  }

  /* ---- focus grid helper: rows of focusable nodes ---- */
  function focusRows(rows, onPick, onBack, onFocus) {
    var r = 0, c = 0, last = null;
    function fixC() { // entering another row: top bar -> the current tab; otherwise keep the column but never past the row's end
      if (r === 0) { var ci = -1; rows[0].forEach(function (n, i) { if (n.classList && n.classList.contains("cur")) ci = i; }); c = ci >= 0 ? ci : 0; }
      else c = Math.min(c, rows[r].length - 1);
    }
    function set() {
      if (last) last.classList.remove("focus");
      var node = rows[r] && rows[r][Math.min(c, rows[r].length - 1)];
      if (!node) return;
      node.classList.add("focus"); last = node; if (onFocus) onFocus(node, r);
      var rail = node.parentNode; // keep focused card in view: slide rail & scroll rows
      if (rail.classList.contains("rail")) {
        rail.style.transform = "translateX(" + -Math.max(0, node.offsetLeft - 96 - 24) + "px)";
        var rowsEl = rail.parentNode, dy = Math.max(0, rail.offsetTop - rowsEl.querySelector(".rail").offsetTop); // only the rows move; the hero above never does
        rowsEl.style.transform = "translateY(" + -dy + "px)";
      }
      if (node.tagName === "INPUT") node.focus(); else if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
    }
    set();
    screen = {
      onKey: function (e) {
        var k = e.keyCode, inp = last && last.tagName === "INPUT", rc = r === 0 && rows[0] && rows[0].railCount || 0;
        if (rc) { // the left icon rail is vertical
          if (c < rc) { if (k === KEY.D) { if (c < rc - 1) { c++; set(); } return true; } if (k === KEY.U) { if (c > 0) { c--; set(); } return true; } if (k === KEY.R) { c = rc; set(); return true; } if (k === KEY.L) return true; }
          else if (c === rc && k === KEY.L) { c = 0; set(); return true; }
        }
        if (k === KEY.OK) { if (inp) return false; onPick(rows[r][Math.min(c, rows[r].length - 1)]); return true; }
        if (k === KEY.D && r < rows.length - 1 && rows[r + 1].length) { r++; fixC(); } else if (k === KEY.U && r > 0 && rows[r - 1].length) { r--; fixC(); }
        else if (k === KEY.R && !inp && c < rows[r].length - 1) { c++; } else if (k === KEY.L && !inp && c > 0) { c--; }
        else return false;
        set(); return true;
      },
      jump: function (rr, cc) { r = rr; c = cc; set(); }, // used to restore a saved position
      onBack: onBack,
    };
  }

  /* ---- screens ---- */
  var screenGen = 0;
  function clear() { screenGen++; $app.innerHTML = ""; var s = el("div", "screen"); $app.appendChild(s); return s; }

  function authShell(title, sub) {
    var s = clear(); s.classList.add("auth");
    var l = el("div", "authl"), logo = el("img"); logo.src = "icon.png"; logo.alt = "";
    var b = el("div", "brand"); b.appendChild(logo); b.appendChild(el("span", null, "Zende")); l.appendChild(b);
    l.appendChild(el("div", "eyebrow", "YOUR ENTERTAINMENT, BEAUTIFULLY SIMPLE"));
    l.appendChild(el("h1", null, "Everything you love.")); l.appendChild(el("h1", null, "One screen away."));
    var p = el("div", "panel"); p.appendChild(el("div", "eyebrow", sub)); p.appendChild(el("h2", null, title));
    s.appendChild(l); s.appendChild(p); return p;
  }
  function setup() {
    var s = authShell(server ? "Server settings" : "Connect to your server", server ? "SETTINGS" : "WELCOME");
    s.appendChild(el("p", "mut", "Address of the Zende server on your network, e.g. http://192.168.1.10:8077"));
    var inp = el("input"); inp.value = server || "http://"; inp.type = "url";
    var go = el("div", "btn pri", "Continue"), err = el("p", "err");
    [inp, go, err].forEach(function (n) { s.appendChild(n); });
    focusRows([[inp], [go]], function () {
      var v = inp.value.trim().replace(/\/+$/, "");
      if (!/^https?:\/\/[^\/\s]+/.test(v)) { err.textContent = "Enter a valid http(s) address."; return; }
      server = v; store.set("zende.tv.serverUrl", v); boot();
    }, server ? home : exitApp); // with a server already set this is Settings: Back returns instead of quitting
  }

  function login() {
    var s = authShell("Sign in to Zende", "WELCOME BACK");
    var pair = el("p", "mut", "Or approve this TV from a signed-in phone…"), pairTimer = null;
    function stopPair() { clearInterval(pairTimer); pairTimer = null; }
    req("POST", "api/auth/login/pair", null, true).then(function (ps) {
      pair.textContent = "Scan with a phone signed in to Zende, then approve this TV:";
      try { var q = qrcode(0, "M"); q.addData(ps.verificationUri); q.make(); var qi = el("img", "qr"); qi.src = q.createDataURL(8, 4); pair.parentNode.insertBefore(qi, pair.nextSibling); } catch (e) { pair.textContent = "Approve on your phone: " + ps.verificationUri; }
      pairTimer = setInterval(function () {
        if (!document.body.contains(pair)) return stopPair();
        req("GET", "api/auth/login/pair/" + encodeURIComponent(ps.sessionId), null, true).then(function (r) {
          if (r.status === "complete" && r.accessToken) { stopPair(); saveTokens(r); home(); }
          else if (r.status === "expired") { stopPair(); pair.textContent = "Pairing code expired — sign in below."; }
        }, function () {});
      }, 2000);
    }, function () { pair.textContent = ""; });
    var u = el("input"), p = el("input"), go = el("div", "btn pri", "Sign in"), srv = el("div", "btn", "Change server"), err = el("p", "err");
    u.placeholder = "Username"; p.placeholder = "Password"; p.type = "password";
    s.appendChild(pair); [u, p, go, srv, err].forEach(function (n) { s.appendChild(n); });
    focusRows([[u], [p], [go], [srv]], function (n) {
      if (n === srv) { stopPair(); return setup(); }
      err.textContent = "";
      req("POST", "api/auth/login", { username: u.value, password: p.value }, true).then(function (t) { saveTokens(t); store.set("zende.tv.user", u.value); home(); }, function (e) { err.textContent = e.status === 0 ? "Cannot reach server." : "Invalid username or password."; });
    }, exitApp);
  }

  function cleanName(n) { // drop provider prefixes ("MOVIES|", "EU |") and quality tags (HD/SD/FHD/4K)
    return String(n || "").replace(/^\s*[A-Za-z0-9 ]{1,10}\s*\|\s*/, "").replace(/\s*\[[^\]]*\]\s*/g, " ").replace(/\s+-\s+(?:19|20)\d{2}\b.*$/, "").replace(/\s+(?:FHD|UHD|HD|SD|4K|HEVC|50 ?FPS)\b.*$/i, "").replace(/^"(.*)"$/, "$1").replace(/\s+/g, " ").trim() || String(n || "");
  }
  function tidy(s) { return String(s || "").replace(/\[[^\]]*\]\s*/g, "").trim(); } // drop provider tags like [MULTI-LANG]
  function grad(name) {
    var h = 0, i; name = String(name || ""); for (i = 0; i < name.length; i++) h = (h * 31 + name.charCodeAt(i)) % 360;
    return "linear-gradient(135deg, hsl(" + h + ",45%,22%) 0%, hsl(" + ((h + 50) % 360) + ",55%,12%) 100%)";
  }
  function isVod(ch) { var u = ch.url || ""; return ch.contentType === "movie" || ch.contentType === "series" || /\/(movie|series)\//.test(u) || u.indexOf("zende://series/") === 0; }
  function vodish(ch) { return isVod(ch) || /^(movie|episode)$/.test(pbMeta(ch).contentKind || ""); } // history rows often lack a contentType
  function hasBackdrop(ch) { var m = ch.homeMetadata || {}; return !!(m.backdropUrl || m.posterUrl) || (isVod(ch) && !!ch.tvgLogo); }
  function art(ch, wide) {
    var m = ch.homeMetadata || {};
    return (wide ? (m.backdropUrl || m.posterUrl) : (m.posterUrl || m.backdropUrl)) || ch.tvgLogo || "";
  }
  function logoBg(node, url, name, size, pos) { // logo-only art: contained logo over a name-derived gradient
    node.style.backgroundImage = (url ? "url('" + url.replace(/'/g, "%27") + "'), " : "") + grad(name);
    node.style.backgroundSize = (url ? size + ", " : "") + "cover"; node.style.backgroundRepeat = "no-repeat";
    node.style.backgroundPosition = (url ? pos + ", " : "") + "center";
  }
  function bg(node, url) { if (url) { node.style.backgroundImage = "url('" + url.replace(/'/g, "%27") + "')"; node.style.backgroundPosition = "center 22%"; node.style.backgroundSize = "cover"; node.style.backgroundRepeat = "no-repeat"; } } // size/repeat reset: logoBg leaves "auto 38%" behind
  function pct(ch) {
    var d = (ch.homeMetadata && ch.homeMetadata.durationSeconds) || ch.duration || 0;
    if (!(d > 0) && ch.playbackJson) { try { d = JSON.parse(ch.playbackJson).durationSeconds || 0; } catch (e) {} } // history rows keep duration here
    return ch.positionSeconds && d > 0 ? Math.min(100, 100 * ch.positionSeconds / d) : 0;
  }
  /* ---- hero details: summary/meta for the focused item, fetched lazily and cached (same endpoint the website's home hero uses) ---- */
  var heroCache = {};
  function pbMeta(ch) { var m = ch.meta || null; if (!m && ch.playbackJson) { try { m = JSON.parse(ch.playbackJson); } catch (e) {} } return m || {}; }
  function heroTitle(ch) { var pm = pbMeta(ch), t = pm.seriesTitle || ch.name || ""; return cleanName(String(t).replace(/\s*(?:[-\u2013|]\s*)?S\d{1,2}\s*E\d{1,3}\b.*$/i, "").replace(/\s+(?:19|20)\d{2}\s*$/, "")); }
  function heroQuery(ch) {
    var pm = pbMeta(ch), u = ch.url || "", tv = pm.contentKind === "episode" || ch.contentType === "series" || u.indexOf("zende://series/") === 0 || /\/series\//.test(u), mv = pm.contentKind === "movie" || isMovie(ch);
    if (!tv && !mv) return null; // live channels have no catalog metadata
    var q = "title=" + encodeURIComponent(heroTitle(ch)) + "&mediaType=" + (tv ? "tv" : "movie");
    if (ch.providerChannelId) q += "&channelId=" + encodeURIComponent(ch.providerChannelId);
    if (pm.seriesId) q += "&seriesId=" + encodeURIComponent(pm.seriesId);
    if (pm.imdbId) q += "&imdbId=" + encodeURIComponent(pm.imdbId);
    if (pm.year) q += "&year=" + encodeURIComponent(pm.year);
    return q;
  }
  function fetchHero(ch) {
    var q = heroQuery(ch); if (!q) return Promise.resolve(null); if (q in heroCache) return Promise.resolve(heroCache[q]);
    return req("GET", "api/library/hero-metadata?" + q).then(function (r) { return (heroCache[q] = (r && r.metadata) || null); }, function () { return (heroCache[q] = null); });
  }
  function featureMeta(ch) { // season/episode, episode title, time left or duration, else the group: same fallbacks as the website
    var pm = pbMeta(ch), parts = [];
    if (pm.season || pm.episodeNum) parts.push([pm.season ? "S" + pm.season : "", pm.episodeNum ? "E" + pm.episodeNum : ""].filter(Boolean).join(" "));
    else if (pm.year || (ch.homeMetadata && ch.homeMetadata.year)) parts.push(pm.year || ch.homeMetadata.year);
    var et = pm.episodeTitle && String(pm.episodeTitle).trim(); if (et && !/^S\d+\s*E\d+$/i.test(et)) parts.push(tidy(et));
    var dur = pm.durationSeconds || (ch.homeMetadata && ch.homeMetadata.durationSeconds) || 0, mins = function (x) { var n = Math.max(1, Math.round(x / 60)); return n < 60 ? n + " min" : Math.floor(n / 60) + "h" + (n % 60 ? " " + (n % 60) + "m" : ""); };
    if (ch.positionSeconds > 10 && dur) parts.push(mins(Math.max(60, dur - ch.positionSeconds)) + " left"); else if (dur) parts.push(mins(dur)); else if (ch.groupTitle) parts.push(tidy(ch.groupTitle));
    return parts.filter(Boolean).slice(0, 3).join("  \u2022  ");
  }
  function featureText(ch) {
    if (ch.description) return ch.description;
    if (ch.positionSeconds > 10) return "Pick up " + heroTitle(ch) + " right where you left off.";
    return isVod(ch) ? "Discover this title from your Zende library and settle in for the next chapter." : "Tune in live from your Zende channel lineup.";
  }
  function bgS(node, url, w) { // sized picture; if the sized file does not exist (TMDB stills only come in w300/original) fall back to the original
    var u = sized(url, w); bg(node, u);
    if (u !== url) { var t = new Image(); t.onerror = function () { bg(node, url); }; t.src = u; }
  }
  function sized(u, w) { return u ? String(u).replace(/(image\.tmdb\.org\/t\/p\/)(?:original|w\d+)\//, "$1w" + w + "/") : u; } // TMDB "original" files are several MB; a smaller size decodes far faster on a TV
  var io = window.IntersectionObserver ? new IntersectionObserver(function (ents) { ents.forEach(function (e) { if (e.isIntersecting) { io.unobserve(e.target); e.target._fill(); } }); }, { rootMargin: "700px 400px" }) : null;
  function lazy(c) { if (io) io.observe(c); else c._fill(); }
  function makeCard(ch, manual) {
    var c = el("div", "card"), im = el("div", "img" + (hasBackdrop(ch) ? "" : " logo")); c._fill = function () { if (c._done) return; c._done = true; if (hasBackdrop(ch)) bgS(im, art(ch, true), 780); else logoBg(im, art(ch, true), ch.name, "58% auto", "center"); }; // pictures load only when a card is near the screen
    if (pct(ch)) { var pb = el("div", "pbar"), pf = el("i"); pf.style.width = pct(ch) + "%"; pb.appendChild(pf); im.appendChild(pb); }
    c.appendChild(im);
    c.appendChild(el("div", "t", cleanName((ch.homeMetadata && ch.homeMetadata.title) || ch.name)));
    var sub = el("div", "st", tidy(ch.subtitle || [ch.homeMetadata && ch.homeMetadata.year, ch.groupTitle].filter(Boolean).slice(0, 2).join("  \u2022  ")));
    c.appendChild(sub); c._ch = ch; if (!art(ch, true)) c._fill(); else if (!manual) lazy(c); return c;
  }
  function card(ch) { return makeCard(ch, false); }
  function cardM(ch) { return makeCard(ch, true); } // rails inside a clipped viewport are warmed by hand (IntersectionObserver would not see past the clip)

  var queue = []; // episodes of the series being browsed: enables previous/next episode in the player
  var tab = "home", NAV = [["home", "Home"], ["library", "Library"], ["favorites", "Favorites"], ["discover", "Discover"], ["recordings", "Recordings"]];
  var ICON = {
    search: '<svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>',
    apps: '<svg viewBox="0 0 24 24" width="30" height="30" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><rect x="3.5" y="3.5" width="7" height="7" rx="1.5"/><rect x="13.5" y="3.5" width="7" height="7" rx="1.5"/><rect x="3.5" y="13.5" width="7" height="7" rx="1.5"/><rect x="13.5" y="13.5" width="7" height="7" rx="1.5"/></svg>',
  };
  function chrome(s) { // top: tabs (selected = rounded rectangle). left edge: a vertical icon rail (search, multi-view, profile), like Prime Video
    var top = el("div", "topbar"), brand = el("div", "brand"), logo = el("img"); logo.src = "logo.png"; logo.alt = "";
    brand.appendChild(logo); top.appendChild(brand);
    var nav = el("div", "nav"), tabs = NAV.map(function (n) { var b = el("div", "pill" + (n[0] === tab ? " cur" : ""), n[1]); b._tab = n[0]; nav.appendChild(b); return b; });
    top.appendChild(nav);
    var rail = el("div", "rail-icons"), icons = [];
    [["search", ICON.search], ["multiview", ICON.apps]].forEach(function (t) { var b = el("div", "ibtn"); b.innerHTML = t[1]; b._tab = t[0]; rail.appendChild(b); icons.push(b); });
    var av = el("div", "ibtn avatar", (store.get("zende.tv.user") || "D").charAt(0).toUpperCase()); av._tab = "account"; rail.appendChild(av); icons.push(av);
    s.appendChild(top); s.appendChild(rail);
    var items = icons.concat(tabs); items.railCount = icons.length; return items; // focus order: rail icons first, then the tabs
  }

  function railsScreen(shelves, onBack) {
    var s = clear(), navItems = chrome(s);
    var hero = el("div", "hero"), heroBg = el("div", "herobg"), heroBg2 = el("div", "herobg"), txt = el("div", "herotxt");
    var eb = el("div", "eyebrow"), ht = el("h1"), hs = el("div", "mut"), ho = el("p", "ov");
    var btns = el("div", "hbtns"), play = el("div", "hbtn pri", "\u25B6  Play"), more = el("div", "hbtn", "More Info");
    btns.appendChild(play); btns.appendChild(more);
    var post = el("div", "heropost");
    [eb, ht, hs, ho, btns].forEach(function (n) { txt.appendChild(n); }); hero.appendChild(heroBg); hero.appendChild(heroBg2); hero.appendChild(post); hero.appendChild(txt); s.appendChild(hero);
    var wrap = el("div", "rows"), vp = el("div", "rowsvp"); vp.appendChild(wrap); s.appendChild(vp); // fixed viewport under the hero: clips the rows so they never cover it
    var rows = [navItems, [play, more]], cur = null;
    shelves.forEach(function (sh) {
      if (!sh.items.length) return;
      wrap.appendChild(el("div", "rail-title", sh.title));
      var rail = el("div", "rail"), cards = sh.items.slice(0, 40).map(cardM);
      cards.forEach(function (c) { rail.appendChild(c); }); wrap.appendChild(rail); rows.push(cards);
    });
    if (rows.length === 2) { // empty tab: no dead hero buttons, a clear message, focus stays on the current tab
      hero.style.display = "none"; vp.style.top = "300px";
      var msg = { recordings: "No recordings yet.", favorites: "No favorites yet." }[tab] || "Nothing here yet.";
      wrap.appendChild(el("p", "mut empty", msg)); rows.splice(1, 1);
    }
    var heroT = null, heroT2 = null, artSeq = 0, layers = [heroBg, heroBg2], front = 0, GRAD = "linear-gradient(135deg,#1b2a2e,#0d1017)";
    heroBg.style.opacity = "1"; heroBg2.style.opacity = "0";
    function commitArt(kind, url, ch, tall) { // paint the hidden layer, then crossfade to it: art never jumps or flashes a half-state
      var back = layers[1 - front], old = layers[front]; back.classList.remove("ambient"); back.style.backgroundImage = "";
      if (kind === "logo") logoBg(back, url, ch.name, "auto 38%", "76% 40%");
      else if (kind === "gradient") { back.style.backgroundImage = GRAD; back.style.backgroundSize = "cover"; }
      else { bg(back, url); if (tall) back.classList.add("ambient"); }
      if (tall) post.style.backgroundImage = "url('" + url.replace(/'/g, "%27") + "')";
      post.style.opacity = tall ? "1" : "0"; back.style.opacity = "1"; old.style.opacity = "0"; front = 1 - front;
    }
    function isWide(ch, md, url) { var m = ch.homeMetadata || {}; return !!url && (url === (md && md.backdropUrl) || url === m.backdropUrl); }
    function resolveArt(ch, url, wide) { // wide picture: full-bleed. tall poster: sharp card over a blurred copy. channel logo: small and contained
      var my = ++artSeq, rawUrl = url; if (url && vodish(ch)) url = sized(url, wide ? 1280 : 780);
      if (!vodish(ch) || !url) return commitArt(url ? "logo" : "gradient", url, ch, false);
      var im = new Image();
      im.onload = function () { if (my === artSeq) commitArt("cover", url, ch, im.width / im.height < 1.45); };
      var raw0 = rawUrl; im.onerror = function () { if (my !== artSeq) return; if (raw0 && raw0 !== url) { url = raw0; im.onerror = function () { if (my === artSeq) commitArt("gradient", "", ch, false); }; im.src = raw0; } else commitArt("gradient", "", ch, false); };
      im.src = url; // usually already in the cache: prefetch below
    }
    function bestArt(ch, md) { var m = ch.homeMetadata || {}; return (md && md.backdropUrl) || m.backdropUrl || (md && md.posterUrl) || art(ch, false); }
    function applyText(ch, md) { // richer details for the item that is focused
      if (!md || cur !== ch) return;
      if (md.title) ht.textContent = cleanName(md.title);
      var line = ch.positionSeconds > 10 || pbMeta(ch).episodeNum ? featureMeta(ch) : [md.year, md.contentRating, md.runtimeMinutes ? md.runtimeMinutes + " min" : ""].filter(Boolean).join("  \u2022  ");
      if (line) hs.textContent = line;
      if (md.overview) ho.textContent = md.overview;
    }
    function scheduleHero(ch) { clearTimeout(heroT); heroT = setTimeout(function () { setHero(ch, ""); }, 180); } // wait for D-pad bursts to settle
    function setHero(ch, label) {
      cur = ch; var m = ch.homeMetadata || {}, q = heroQuery(ch);
      eb.textContent = label || ""; ht.textContent = m.title ? cleanName(m.title) : heroTitle(ch) || cleanName(ch.name);
      hs.textContent = ch.positionSeconds > 10 || pbMeta(ch).episodeNum ? featureMeta(ch) : (tidy(ch.subtitle || [m.year, m.contentRating, ch.groupTitle].filter(Boolean).join("  \u2022  ")) || featureMeta(ch));
      ho.textContent = m.overview || featureText(ch); play.textContent = ch.positionSeconds > 10 ? "\u25B6  Resume" : "\u25B6  Play";
      clearTimeout(heroT2);
      if (!q) return resolveArt(ch, bestArt(ch, null), isWide(ch, null, bestArt(ch, null))); // live: nothing to look up
      if (q in heroCache) { applyText(ch, heroCache[q]); var bu = bestArt(ch, heroCache[q]); return resolveArt(ch, bu, isWide(ch, heroCache[q], bu)); } // prefetched: text and art land together
      if (m.backdropUrl) resolveArt(ch, m.backdropUrl, true); // art already known; keep it, only the text is still coming
      heroT2 = setTimeout(function () { fetchHero(ch).then(function (md) { if (cur !== ch) return; applyText(ch, md); if (!m.backdropUrl) { var bu2 = bestArt(ch, md); resolveArt(ch, bu2, isWide(ch, md, bu2)); } }); }, 140);
    }
    var preloaded = {}; function preload(u) { if (u && !preloaded[u]) { preloaded[u] = 1; var i = new Image(); i.src = u; } }
    var pfT = null;
    function prefetchNear(r, n) { // warm details + pictures of just the next few titles around the focus (not the whole shelf: that floods a TV's memory)
      var rr = rows[r]; if (!rr || !n || !n._ch) return; var i = rr.indexOf(n), todo = rr.slice(Math.max(0, i - 1), i + 4).filter(function (x) { return x._ch; }).map(function (x) { return x._ch; });
      clearTimeout(pfT); pfT = setTimeout(function step() {
        var ch = todo.shift(); if (!ch || !document.body.contains(hero)) return; var m = ch.homeMetadata || {};
        if (m.backdropUrl) preload(sized(m.backdropUrl, 1280)); else if (!heroQuery(ch)) preload(art(ch, false));
        if (!heroQuery(ch)) return setTimeout(step, 30);
        fetchHero(ch).then(function (md) { if (md) preload(sized(md.backdropUrl, 1280) || sized(md.posterUrl, 780)); setTimeout(step, 80); });
      }, 250);
    }
    function warmRails(r, n) { // paint pictures only for cards about to be visible
      var rr = rows[r]; if (!rr || !n || !n._ch) return; var i = rr.indexOf(n), k;
      for (k = i - 2; k <= i + 9; k++) if (rr[k] && rr[k]._fill) rr[k]._fill();
      if (rows[r + 1]) for (k = 0; k < 6; k++) if (rows[r + 1][k] && rows[r + 1][k]._fill) rows[r + 1][k]._fill();
    }
    var first = shelves.reduce(function (a, sh) { return a || sh.items[0]; }, null); if (first) setHero(first, shelves[0].items.length ? shelves[0].title.toUpperCase() : "");
    focusRows(rows, function (n) {
      if (n._tab) return goTab(n._tab);
      if (n === play) return cur && openItem(cur);
      if (n === more) return cur && moreInfo(cur);
      openItem(n._ch);
    }, onBack, function (n, r) { warmRails(r, n); prefetchNear(r, n); if (n._ch && n._ch !== cur) scheduleHero(n._ch); });
    // start on the first rail, not the nav bar
    if (rows.length > 2) screen.jump(2, 0); // start on the first rail, not the nav
    else screen.jump(0, Math.max(0, navItems.indexOf(navItems.filter(function (n) { return n.classList && n.classList.contains("cur"); })[0])));
  }

  function search() {
    var s = clear(), navItems = chrome(s), inp = el("input"), wrap = el("div", "rows"), rows = [navItems, [inp]];
    inp.placeholder = "Search movies, series and channels"; inp.className = "sbox";
    s.appendChild(inp); wrap.style.top = "320px"; s.appendChild(wrap);
    function run() {
      var q = inp.value.trim(); if (!q) return;
      req("GET", "api/library/catalog?contentType=all&limit=60&q=" + encodeURIComponent(q)).then(function (r) {
        wrap.innerHTML = ""; rows.length = 2; var items = (r && r.channels) || [];
        if (!items.length) { wrap.appendChild(el("p", "mut empty", "No results for \u201C" + q + "\u201D.")); return; }
        wrap.appendChild(el("div", "rail-title", "Results")); var rail = el("div", "rail"), cards = items.map(card);
        cards.forEach(function (c) { rail.appendChild(c); }); wrap.appendChild(rail); rows.push(cards);
      }, function () { toast("Search failed."); });
    }
    inp.addEventListener("keydown", function (e) { if (e.keyCode === KEY.OK) { e.preventDefault(); run(); } });
    focusRows(rows, function (n) { if (n._tab) return goTab(n._tab); if (n._ch) openItem(n._ch); }, function () { tab = "home"; home(); });
    screen.jump(1, 0); // start in the search box
    screen.onKey = (function (orig) { return function (e) { if (e.keyCode === KEY.OK && document.activeElement === inp) return false; return orig(e); }; })(screen.onKey);
  }

  /* ---- library: search box + filter chips (type, category, language, year, rating) like the website ---- */
  var libState = null; // search text, filters, results and focus of the Library, so Back from a title page lands exactly where you were
  function library() {
    var st = libState;
    var s = clear(), navItems = chrome(s), inp = el("input"), head = el("div", "libhead"), top = el("div", "libtop"), count = el("div", "libcount"), bar = el("div", "chiprow"), segbar = el("div", "segbar"), wrap = el("div", "rows grid"), rows = [navItems, [inp]];
    inp.placeholder = "Search movies, series and channels"; inp.className = "sbox";
    var F = [
      { n: "Type", p: "contentType", o: [["all", "All"], ["movie", "Movies"], ["series", "Series"], ["live", "Live"]], i: 0 },
      { n: "Category", p: "category", o: [["", "Any"]], i: 0, f: "categories" },
      { n: "Language", p: "language", o: [["", "Any"]], i: 0, f: "languages" },
      { n: "Country", p: "country", o: [["", "Any"]], i: 0, f: "countries" },
      { n: "Group", p: "group", o: [["", "Any"]], i: 0, f: "groups" },
      { n: "Year", p: "year", o: [["", "Any"]], i: 0, f: "years" },
      { n: "IMDb", p: "minImdbRating", o: [["", "Any"]], i: 0, f: "ratings" },
    ];
    if (st) { inp.value = st.q; st.f.forEach(function (x, k) { F[k].o = x.o; F[k].i = x.i; }); }
    var segs = F[0].o.map(function (o, k) { var g = el("div", "seg", o[1]); g._seg = k; segbar.appendChild(g); return g; }); // content type: segmented control
    var fchips = F.slice(1).map(function (f) { var c = el("div", "fchip"); c._f = f; bar.appendChild(c); return c; }); // the other filters open a picker list
    var clrChip = el("div", "fchip clr", "\u2715  Clear filters"); bar.appendChild(clrChip);
    var chipsArr = segs.concat(fchips);
    function val(f) { return f.o[f.i][1].replace(/\s*\(\d+\)$/, ""); }
    function paint() {
      segs.forEach(function (g, k) { g.classList.toggle("sel", k === F[0].i); });
      fchips.forEach(function (c) { var f = c._f; c.textContent = f.i > 0 ? f.n + ": " + val(f) : f.n + " \u25BE"; c.classList.toggle("on", f.i > 0); });
      var any = F.slice(1).some(function (f) { return f.i > 0; }), at = chipsArr.indexOf(clrChip);
      if (any && at < 0) chipsArr.push(clrChip); else if (!any && at >= 0) chipsArr.splice(at, 1);
      clrChip.style.display = any ? "" : "none";
    }
    function openPicker(f) { // a list of every option (with counts) instead of cycling one press at a time
      var prev = screen, panel = el("div", "tpanel pick"), idx = f.i, nodes = [];
      panel.appendChild(el("h3", null, f.n)); panel.appendChild(el("p", "mut", (f.o.length - 1) + " options  \u2022  OK to apply")); var list = el("div", "picklist"); panel.appendChild(list);
      f.o.forEach(function (o, i) { var n = el("div", "trow" + (i === f.i ? " on" : ""), (i === f.i ? "\u2713  " : "") + o[1]); nodes.push(n); list.appendChild(n); }); s.appendChild(panel);
      function paintP() { nodes.forEach(function (n, i) { n.classList.toggle("focus", i === idx); }); list.scrollTop = Math.max(0, nodes[idx].offsetTop - 300); } paintP();
      function close() { panel.parentNode && panel.parentNode.removeChild(panel); screen = prev; }
      screen = { onKey: function (e) { var k = e.keyCode; if (k === KEY.D && idx < nodes.length - 1) { idx++; paintP(); } else if (k === KEY.U && idx > 0) { idx--; paintP(); } else if (k === KEY.OK) { f.i = idx; close(); paint(); run(f); } return true; }, onBack: close };
    }
    s.classList.add("scrolled"); top.appendChild(inp); head.appendChild(top); var crow = el("div", "libfilters"); crow.appendChild(segbar); crow.appendChild(bar); head.appendChild(crow); s.appendChild(head); wrap.style.top = "350px"; s.appendChild(wrap); rows.push(chipsArr); paint();
    var PAGE = 80, items = [], total = 0, done = false, loadingMore = false, ROWH = 0, rowEls = {}, baseQs = "", seq = 0, curRow = 0, moreEl = el("div", "vmore", "Loading more\u2026"); // virtual grid: only the rows near the focus exist in the DOM
    function nRows() { return Math.ceil(items.length / 5); }
    function saveState(pos) { libState = { q: inp.value, f: F.map(function (f) { return { i: f.i, o: f.o }; }), res: { channels: items, total: total }, done: done, base: baseQs, pos: pos === undefined ? (libState && libState.pos) || null : pos }; }
    function makeRow(i) {
      var line = el("div", "gridrow vrow"), cards = items.slice(i * 5, i * 5 + 5).map(card); cards.forEach(function (c) { line.appendChild(c); });
      line.style.top = i * (ROWH || 340) + "px"; wrap.appendChild(line); rowEls[i] = line; rows[3 + i] = cards;
    }
    function dropRow(i) { var l = rowEls[i]; if (l) { l.parentNode && l.parentNode.removeChild(l); delete rowEls[i]; rows[3 + i] = []; } }
    function windowRows(i0) { // keep rows around the focus, recycle the rest
      var lo = Math.max(0, i0 - 4), hi = Math.min(nRows() - 1, i0 + 7), k;
      for (k = lo; k <= hi; k++) if (!rowEls[k]) makeRow(k);
      Object.keys(rowEls).forEach(function (key) { var n = +key; if (n < i0 - 9 || n > i0 + 12) dropRow(n); });
    }
    function sizeGrid() { wrap.style.height = Math.max(0, nRows() * (ROWH || 340) + 90) + "px"; moreEl.style.top = nRows() * (ROWH || 340) + 10 + "px"; moreEl.style.display = loadingMore ? "block" : "none"; if (!moreEl.parentNode) wrap.appendChild(moreEl); }
    function renderResults(r, pos) {
      paint(); wrap.innerHTML = ""; rowEls = {}; rows.length = 3; wrap.style.transform = "";
      items = r.channels || []; total = r.total || items.length; if (done !== true) done = items.length >= total;
      count.textContent = total.toLocaleString() + " titles";
      if (!items.length) { wrap.style.height = ""; wrap.appendChild(el("p", "mut empty", "No results.")); saveState(null); return; }
      while (rows.length < 3 + nRows()) rows.push([]);
      makeRow(0); var h = rowEls[0].offsetHeight; ROWH = h > 150 ? h + 2 : 340; rowEls[0].style.top = "0px"; // measure one real row, then lay every row out on that height
      windowRows(0); sizeGrid(); saveState(pos || null);
    }
    function loadMore() { // next page when focus nears the end of what is loaded
      if (done || loadingMore) return; loadingMore = true; var my = seq; sizeGrid();
      req("GET", "api/library/catalog?" + baseQs + "&offset=" + items.length).then(function (r) {
        loadingMore = false; if (my !== seq) return; var add = (r && r.channels) || [];
        if (!add.length) { done = true; sizeGrid(); return; }
        items = items.concat(add); if (items.length >= total || add.length < PAGE) done = true;
        while (rows.length < 3 + nRows()) rows.push([]); sizeGrid(); count.textContent = total.toLocaleString() + " titles"; windowRows(curRow); saveState(); // draw the new rows at once so Down always has somewhere to go
      }, function () { loadingMore = false; sizeGrid(); setTimeout(function () { if (my === seq) loadMore(); }, 2500); }); // retry shortly if the request failed
    }
    function run(keepFacets) {
      var my = ++seq; rows.length = 3; done = false; loadingMore = false; rowEls = {}; curRow = 0; count.textContent = "Searching\u2026"; wrap.innerHTML = ""; wrap.style.height = ""; wrap.style.transform = ""; wrap.appendChild(el("div", "spin inl")); wrap.appendChild(el("p", "mut loadtxt", "Loading\u2026"));
      var qs = "limit=" + PAGE + "&q=" + encodeURIComponent(inp.value.trim());
      F.forEach(function (f) { var v = f.o[f.i][0]; if (v !== "") qs += "&" + f.p + "=" + encodeURIComponent(v); });
      if (F[0].o[F[0].i][0] === "all") qs += "";
      baseQs = qs; req("GET", "api/library/catalog?" + qs + "&offset=0").then(function (r) {
        if (my !== seq) return;
        var fc = r.facets || {}; // refresh the dependent options, keeping the current pick when still present
        F.forEach(function (f) {
          if (!f.f || keepFacets === f) return;
          var cur = f.o[f.i][0], list = (fc[f.f] || []).map(function (x) { return x.min != null ? [String(x.min), x.min + "+"] : x.name ? [x.name, x.name + " (" + x.count + ")"] : [x.key, x.label + " (" + x.count + ")"]; });
          f.o = [["", "Any"]].concat(list); f.i = 0; for (var k = 0; k < f.o.length; k++) if (f.o[k][0] === cur) f.i = k;
        });
        renderResults(r);
        }, function () { toast("Library failed to load."); });
    }
    var deb = null, lastQ = inp.value; // search as you type: fire once the typing pauses
    function soon() { if (inp.value === lastQ) return; lastQ = inp.value; clearTimeout(deb); deb = setTimeout(function () { run(); }, 600); }
    if (st && st.res) { done = !!st.done; baseQs = st.base || ""; renderResults(st.res, st.pos); } // restore the saved list before focus is placed
    inp.addEventListener("input", soon); inp.addEventListener("change", soon);
    inp.addEventListener("keydown", function (e) { if (e.keyCode === KEY.OK || e.keyCode === 65376 || e.keyCode === 65385) { clearTimeout(deb); lastQ = inp.value; if (e.keyCode === KEY.OK) e.preventDefault(); run(); } });
    focusRows(rows, function (n) {
      if (n._tab) return goTab(n._tab);
      if (n._seg != null) { F[0].i = n._seg; paint(); return run(F[0]); }
      if (n._f) return openPicker(n._f);
      if (n === clrChip) { F.slice(1).forEach(function (f) { f.i = 0; }); paint(); return run(); }
      if (n._ch) openItem(n._ch);
    }, function () { tab = "home"; home(); }, function (n, r) {
      if (n._ch && r >= 3) { curRow = r - 3; windowRows(curRow); if (curRow >= nRows() - 7) loadMore(); } // grow the window, fetch the next page near the end
      wrap.style.transform = n._ch ? "translateY(" + -Math.max(0, n.parentNode.offsetTop - 70) + "px)" : ""; if (libState) libState.pos = { r: r, c: rows[r].indexOf(n) };
    });
    if (st && st.res) { var pp = st.pos || { r: 1, c: 0 }; if (pp.r >= 3) windowRows(pp.r - 3); screen.jump(pp.r, pp.c); } // back where you were
    else { screen.jump(1, 0); } // start on the search box
    screen.onKey = (function (orig) { return function (e) { if (e.keyCode === KEY.OK && document.activeElement === inp) return false; return orig(e); }; })(screen.onKey);
    if (!(st && st.res)) run();
  }

  /* ---- favorites: plain grid, no hero ---- */
  function gridScreen(title, items, empty) {
    var s = clear(), navItems = chrome(s), head = el("div", "libhead slim"), wrap = el("div", "rows grid"), rows = [navItems];
    s.classList.add("scrolled"); head.appendChild(el("div", "gridtitle", title + (items.length ? "  \u2022  " + items.length : ""))); s.appendChild(head); wrap.style.top = "270px"; s.appendChild(wrap);
    if (!items.length) wrap.appendChild(el("p", "mut empty", empty));
    for (var i = 0; i < items.length; i += 5) { var line = el("div", "gridrow"), cards = items.slice(i, i + 5).map(card); cards.forEach(function (c) { line.appendChild(c); }); wrap.appendChild(line); rows.push(cards); }
    focusRows(rows, function (n) { if (n._tab) return goTab(n._tab); if (n._ch) openItem(n._ch); }, function () { tab = "home"; home(); },
      function (n) { wrap.style.transform = n._ch ? "translateY(" + -Math.max(0, n.parentNode.offsetTop - 30) + "px)" : ""; });
    if (rows.length > 1) screen.jump(1, 0);
  }

  /* ---- discover = the TV guide (EPG), searchable like the website's /guide ---- */
  var guideState = null;
  function clockText(ms) { try { return new Date(ms).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }); } catch (e) { return ""; } }
  function guideProgs(g, now) { // matches first, else what is on now and next
    var p = g.programmes || [], m = p.filter(function (x) { return x.matched; });
    if (m.length) return m.slice(0, 3);
    var i = -1; p.forEach(function (x, k) { if (i < 0 && x.startMs <= now && x.stopMs > now) i = k; });
    return i >= 0 ? p.slice(i, i + 3) : p.filter(function (x) { return x.startMs > now; }).slice(0, 3);
  }
  function guide() {
    var st = guideState, s = clear(), navItems = chrome(s), inp = el("input"), head = el("div", "libhead slim"), wrap = el("div", "rows glist"), rows = [navItems, [inp]];
    inp.className = "sbox wide"; inp.placeholder = "Search channels or programmes \u2014 TSN, tennis, US Open\u2026"; if (st) inp.value = st.q;
    s.classList.add("scrolled"); head.appendChild(inp); s.appendChild(head); wrap.style.top = "270px"; s.appendChild(wrap);
    function render(r, pos) {
      guideState = { q: inp.value, res: r, pos: pos || null }; wrap.innerHTML = ""; wrap.style.transform = ""; rows.length = 2;
      var res = (r && r.results) || [], now = Date.now();
      if (!res.length) { wrap.appendChild(el("p", "mut empty", "No channels or programmes match.")); return; }
      res.forEach(function (g) {
        var row = el("div", "grow"), ch = g.channel, left = el("div", "gch"), logo = el("div", "gl"), nm = el("div", "gnm");
        if (ch.tvgLogo) logo.style.backgroundImage = "url('" + ch.tvgLogo.replace(/'/g, "%27") + "')"; else logo.textContent = (ch.name || "?").charAt(0);
        nm.appendChild(el("div", "gn", cleanName(ch.name))); nm.appendChild(el("div", "gg", g.matchCount > 0 ? g.matchCount + (g.matchCount === 1 ? " match" : " matches") : tidy(ch.groupTitle || "Live TV")));
        left.appendChild(logo); left.appendChild(nm); row.appendChild(left);
        var ps = el("div", "gps"); guideProgs(g, now).forEach(function (p) {
          var cur = p.startMs <= now && p.stopMs > now, b = el("div", "gp" + (cur ? " now" : "") + (p.matched ? " m" : ""));
          b.appendChild(el("div", "gt", (cur ? "NOW  \u2022  " : "") + clockText(p.startMs) + " \u2013 " + clockText(p.stopMs))); b.appendChild(el("div", "gtt", p.title));
          if (cur) { var bar = el("div", "gbar"), f = el("i"); f.style.width = Math.min(100, 100 * (now - p.startMs) / Math.max(1, p.stopMs - p.startMs)) + "%"; bar.appendChild(f); b.appendChild(bar); }
          else if (p.description) b.appendChild(el("div", "gd", p.description));
          ps.appendChild(b);
        });
        if (!ps.childNodes.length) ps.appendChild(el("div", "gp", "No schedule available"));
        row.appendChild(ps); row._ch = ch; rows.push([row]); wrap.appendChild(row);
      });
    }
    var seq = 0;
    function run() {
      var my = ++seq, q = inp.value.trim(); rows.length = 2; wrap.innerHTML = ""; wrap.style.transform = ""; wrap.appendChild(el("div", "spin inl")); wrap.appendChild(el("p", "mut loadtxt", q ? "Searching\u2026" : "Building your live guide\u2026"));
      req("POST", "api/epg/guide", { query: q, preferred: [], limit: q ? 60 : 48 }).then(function (r) { if (my === seq) render(r); }, function () { if (my === seq) { wrap.innerHTML = ""; wrap.appendChild(el("p", "mut empty", "Could not load the guide.")); } });
    }
    var deb = null, lastQ = inp.value;
    function soon() { if (inp.value === lastQ) return; lastQ = inp.value; clearTimeout(deb); deb = setTimeout(run, 500); }
    inp.addEventListener("input", soon); inp.addEventListener("change", soon);
    inp.addEventListener("keydown", function (e) { if (e.keyCode === KEY.OK || e.keyCode === 65376 || e.keyCode === 65385) { clearTimeout(deb); lastQ = inp.value; if (e.keyCode === KEY.OK) e.preventDefault(); run(); } });
    if (st && st.res) render(st.res, st.pos);
    focusRows(rows, function (n) { if (n._tab) return goTab(n._tab); if (n._ch) openItem(n._ch); }, function () { tab = "home"; home(); },
      function (n, r) { wrap.style.transform = n._ch ? "translateY(" + -Math.max(0, n.offsetTop - 20) + "px)" : ""; if (guideState) guideState.pos = { r: r }; });
    if (st && st.res) { var pr = (st.pos && st.pos.r) || 1, q; screen.jump(pr, 0); } else { screen.jump(1, 0); }
    screen.onKey = (function (orig) { return function (e) { if (e.keyCode === KEY.OK && document.activeElement === inp) return false; return orig(e); }; })(screen.onKey);
    if (!(st && st.res)) run();
  }

  /* ---- account menu (avatar), sign-out confirmation, settings ---- */
  function doSignOut() { req("POST", "api/auth/logout").then(function () {}, function () {}); ["zende.tv.access", "zende.tv.refresh", "zende.tv.user"].forEach(function (k) { store.del(k); }); libState = null; guideState = null; queue = []; login(); }
  function confirmModal(title, text, yesLabel, onYes, prev) {
    var m = el("div", "modal"), box = el("div", "mbox"), cancel = el("div", "hbtn", "Cancel"), ok = el("div", "hbtn pri", yesLabel), idx = 0, btns = [cancel, ok];
    box.appendChild(el("h3", null, title)); box.appendChild(el("p", "mut", text)); var row = el("div", "hbtns"); row.appendChild(cancel); row.appendChild(ok); box.appendChild(row); m.appendChild(box); $app.appendChild(m);
    function paintM() { btns.forEach(function (b, i) { b.classList.toggle("focus", i === idx); }); } paintM();
    function close() { m.parentNode && m.parentNode.removeChild(m); screen = prev; }
    screen = { onKey: function (e) { var k = e.keyCode; if (k === KEY.L && idx > 0) { idx--; paintM(); } else if (k === KEY.R && idx < 1) { idx++; paintM(); } else if (k === KEY.OK) { if (idx === 1) { close(); onYes(); } else close(); } return true; }, onBack: close };
  }
  function confirmSignOut(prev) { confirmModal("Sign out of Zende?", "You will need to sign in again on this TV.", "Sign out", doSignOut, prev); }
  function accountMenu() {
    var prev = screen, m = el("div", "amenu"), idx = 0, items = [{ t: "Settings", act: function () { settingsScreen(); } }, { t: "Sign out", act: function () { confirmSignOut(prev); } }], nodes = [];
    m.appendChild(el("div", "amh", "Signed in as " + (store.get("zende.tv.user") || "you")));
    items.forEach(function (it) { var n = el("div", "ami", it.t); nodes.push(n); m.appendChild(n); }); $app.appendChild(m);
    function paintM() { nodes.forEach(function (n, i) { n.classList.toggle("focus", i === idx); }); } paintM();
    function close() { m.parentNode && m.parentNode.removeChild(m); screen = prev; }
    screen = { onKey: function (e) { var k = e.keyCode; if (k === KEY.D && idx < items.length - 1) { idx++; paintM(); } else if (k === KEY.U && idx > 0) { idx--; paintM(); } else if (k === KEY.OK) { var it = items[idx]; m.parentNode && m.parentNode.removeChild(m); it.act(); } return true; }, onBack: close };
  }
  function settingsScreen() {
    var s = clear(), navItems = chrome(s), head = el("div", "libhead slim"), list = el("div", "setlist"), rows = [navItems], user = store.get("zende.tv.user") || "";
    s.classList.add("scrolled"); head.appendChild(el("div", "gridtitle", "Settings")); s.appendChild(head); s.appendChild(list);
    var items = [
      { t: "Account", d: "Signed in as " + user + "  \u2022  change password, sign out", act: accountScreen },
      { t: "Playback", d: "Remember audio & subtitle choices: " + (store.get("zende.tv.rememberTracks") === "0" ? "Off" : "On"), act: playbackScreen },
      { t: "Your data", d: "Clear favorites or recently watched", act: dataScreen },
      { t: "Parental controls", d: "Hide adult channels behind a PIN", act: parentalScreen },
      { t: "Server", d: server || "Not set", act: function () { setup(); } },
    ];
    items.forEach(function (it) { var n = el("div", "setrow"); n.appendChild(el("b", null, it.t)); n.appendChild(el("span", null, it.d)); n._act = it.act; list.appendChild(n); rows.push([n]); });
    list.appendChild(el("p", "mut setnote", "Providers, integrations, proxies and the server console are managed on the website."));
    focusRows(rows, function (n) { if (n._tab) return goTab(n._tab); if (n._act) n._act(); }, function () { tab = "home"; home(); });
    screen.jump(1, 0);
  }
  function dataScreen() { // "Recently watched & favorites": reset them without touching the catalog
    var p = authShell("Your data", "SETTINGS"), fb = el("div", "btn", "Clear favorites"), hb2 = el("div", "btn", "Clear recently watched"), bk = el("div", "btn", "Back"), msg = el("p", "mut");
    p.appendChild(el("p", "mut", "Home rows and Favorites are built from your watch history and saved channels. Reset them here; your catalog and channels are not touched.")); [fb, hb2, bk, msg].forEach(function (n) { p.appendChild(n); });
    function clearIt(url, done) { req("DELETE", url).then(function () { msg.textContent = done; }, function () { msg.textContent = "Could not clear everything. Try again."; }); }
    focusRows([[fb], [hb2], [bk]], function (n) {
      if (n === bk) return settingsScreen();
      if (n === fb) return confirmModal("Clear all favorites?", "This removes every saved channel and title from Favorites.", "Clear", function () { clearIt("api/user/favorites?all=1", "Favorites cleared."); }, screen);
      confirmModal("Clear recently watched?", "This empties Continue Watching and your viewing history.", "Clear", function () { clearIt("api/user/history?all=1", "Recently watched cleared."); }, screen);
    }, settingsScreen);
  }
  function parentalScreen() { // the global policy; only an administrator can change it
    var p = authShell("Parental controls", "SETTINGS"), body = el("div"), loading = el("p", "mut", "Loading\u2026"); p.appendChild(body); body.appendChild(loading);
    var bk0 = el("div", "btn", "Back"); p.appendChild(bk0); focusRows([[bk0]], function () { settingsScreen(); }, settingsScreen); // attach first: focusRows reads the parent
    req("GET", "api/settings/parental").then(function (st) {
      body.innerHTML = ""; var enabled = !!st.enabled, rows = [], hint = el("p", "err");
      var tg = el("div", "btn"), pats = el("input"), pin = el("input"), pin2 = el("input"), save = el("div", "btn pri", "Save"), bk = el("div", "btn", "Back");
      function paintT() { tg.textContent = "Parental controls: " + (enabled ? "On" : "Off"); } paintT();
      body.appendChild(el("p", "mut", st.canManage ? "Channels whose name or group contains a hidden term are locked." : "This is a household setting. Only an administrator can change it." + (enabled ? " It is on: " + (st.hiddenPatterns || []).length + " hidden terms." : " It is off.")));
      if (!st.canManage) { p.removeChild(bk0); body.appendChild(bk); focusRows([[bk]], function () { settingsScreen(); }, settingsScreen); return; }
      pats.placeholder = "Hidden terms, e.g. adult, xxx, 18+"; pats.value = (st.hiddenPatterns || []).join(", "); pin.type = "password"; pin.placeholder = st.hasPin ? "New PIN (4\u201312 digits), blank to keep" : "PIN (4\u201312 digits)"; pin2.type = "password"; pin2.placeholder = "Confirm PIN";
      [tg, pats, pin, pin2, save, bk, hint].forEach(function (n) { body.appendChild(n); }); p.removeChild(bk0);
      focusRows([[tg], [pats], [pin], [pin2], [save], [bk]], function (n) {
        if (n === bk) return settingsScreen(); if (n === tg) { enabled = !enabled; return paintT(); }
        hint.textContent = ""; if (pin.value && !/^\d{4,12}$/.test(pin.value)) { hint.textContent = "The PIN must be 4\u201312 digits."; return; } if (pin.value !== pin2.value) { hint.textContent = "PIN confirmation does not match."; return; }
        var patch = { enabled: enabled, hiddenPatterns: pats.value.split(",").map(function (x) { return x.trim(); }).filter(Boolean) }; if (pin.value) patch.pin = pin.value;
        req("PATCH", "api/settings/parental", patch).then(function () { pin.value = ""; pin2.value = ""; toast("Parental controls saved"); }, function () { hint.textContent = "Could not save parental controls."; });
      }, settingsScreen);
    }, function () { body.innerHTML = ""; body.appendChild(el("p", "err", "Could not load parental controls.")); });
  }
  function accountScreen() {
    var p = authShell("Account", "SETTINGS"), cur = el("input"), nw = el("input"), nw2 = el("input"), go = el("div", "btn pri", "Change password"), out = el("div", "btn", "Sign out"), bk = el("div", "btn", "Back"), err = el("p", "err");
    p.appendChild(el("p", "mut", "Signed in as " + (store.get("zende.tv.user") || ""))); [[cur, "Current password"], [nw, "New password"], [nw2, "Confirm new password"]].forEach(function (x) { x[0].type = "password"; x[0].placeholder = x[1]; });
    [cur, nw, nw2, go, out, bk, err].forEach(function (n) { p.appendChild(n); });
    var back = settingsScreen;
    focusRows([[cur], [nw], [nw2], [go], [out], [bk]], function (n) {
      if (n === bk) return back(); if (n === out) return confirmSignOut(screen);
      err.textContent = ""; if (!cur.value || !nw.value) { err.textContent = "Enter your current and new password."; return; } if (nw.value !== nw2.value) { err.textContent = "New passwords do not match."; return; }
      req("PATCH", "api/auth/password", { currentPassword: cur.value, newPassword: nw.value }).then(function () { toast("Password changed. Sign in again."); doSignOut(); }, function (e) { err.textContent = e.status === 0 ? "Cannot reach server." : "Could not change the password. Check your current password."; });
    }, back);
  }
  function playbackScreen() {
    var p = authShell("Playback", "SETTINGS"), tg = el("div", "btn"), clr = el("div", "btn", "Clear saved audio & subtitle choices"), bk = el("div", "btn", "Back");
    p.appendChild(el("p", "mut", "When on, the audio language and subtitles you pick are remembered for each movie, and for each series."));
    function paintT() { tg.textContent = "Remember audio & subtitles: " + (store.get("zende.tv.rememberTracks") === "0" ? "Off" : "On"); } paintT();
    [tg, clr, bk].forEach(function (n) { p.appendChild(n); });
    focusRows([[tg], [clr], [bk]], function (n) {
      if (n === bk) return settingsScreen();
      if (n === tg) { store.set("zende.tv.rememberTracks", store.get("zende.tv.rememberTracks") === "0" ? "1" : "0"); return paintT(); }
      var keys = [], i; try { for (i = 0; i < localStorage.length; i++) { var k = localStorage.key(i); if (k && k.indexOf("zende.tv.pref.") === 0) keys.push(k); } } catch (e) {} keys.forEach(function (k) { store.del(k); }); toast("Cleared " + keys.length + " saved choice" + (keys.length === 1 ? "" : "s"));
    }, settingsScreen);
  }

  /* ---- watch multiple live channels (the website's "Watch together" board): pick up to 6, then a grid of live tiles with one audio source ---- */
  var SPK = { on: '<svg viewBox="0 0 24 24" width="30" height="30" fill="currentColor"><path d="M3 9v6h4l5 4V5L7 9zm13.5 3a4.5 4.5 0 0 0-2.5-4v8a4.5 4.5 0 0 0 2.5-4zM14 3.2v2.1a7 7 0 0 1 0 13.4v2.1a9 9 0 0 0 0-17.6z"/></svg>', off: '<svg viewBox="0 0 24 24" width="30" height="30" fill="currentColor"><path d="M3 9v6h4l5 4V5L7 9zm13.6 3 2.4-2.4-1.4-1.4-2.4 2.4-2.4-2.4-1.4 1.4 2.4 2.4-2.4 2.4 1.4 1.4 2.4-2.4 2.4 2.4 1.4-1.4z"/></svg>' };
  function multiPick() {
    var s = clear(), navItems = chrome(s), head = el("div", "libhead mvh"), inp = el("input"), watchB = el("div", "hbtn pri mvwatch"), wrap = el("div", "rows glist"), rows = [navItems, [inp], [watchB]], sel = [], seq = 0;
    s.classList.add("scrolled"); head.appendChild(el("div", "gridtitle", "Watch multiple channels")); head.appendChild(el("div", "mut mvsub", "Pick up to 6 live channels and watch them together. One has sound at a time."));
    inp.className = "sbox"; inp.placeholder = "Search live channels (or leave empty for your favorites)"; head.appendChild(inp); head.appendChild(watchB); s.appendChild(head); wrap.style.top = "400px"; s.appendChild(wrap);
    function paintW() { watchB.textContent = sel.length ? "\u25B6  Watch " + sel.length + " channel" + (sel.length === 1 ? "" : "s") : "Select channels to watch"; watchB.classList.toggle("dim", !sel.length); }
    function has(ch) { return sel.some(function (x) { return x.url === ch.url; }); }
    function render(items) {
      rows.length = 3; wrap.innerHTML = ""; wrap.style.transform = "";
      if (!items.length) { wrap.appendChild(el("p", "mut empty", "No live channels found.")); return; }
      items.forEach(function (ch) {
        var row = el("div", "grow mvrow"), left = el("div", "gch"), logo = el("div", "gl"), nm = el("div", "gnm"), tick = el("div", "mvtick");
        if (ch.tvgLogo) logo.style.backgroundImage = "url('" + ch.tvgLogo.replace(/'/g, "%27") + "')"; else logo.textContent = (ch.name || "?").charAt(0);
        nm.appendChild(el("div", "gn", cleanName(ch.name))); nm.appendChild(el("div", "gg", tidy(ch.groupTitle || "Live TV"))); left.appendChild(logo); left.appendChild(nm); row.appendChild(left); row.appendChild(tick);
        function paintR() { var on = has(ch); row.classList.toggle("sel", on); tick.textContent = on ? "\u2713  Selected" : "Select"; } paintR();
        row._ch = ch; row._toggle = function () { if (has(ch)) sel = sel.filter(function (x) { return x.url !== ch.url; }); else if (sel.length >= 6) return toast("You can watch up to 6 channels at once"); else sel.push(ch); paintR(); paintW(); };
        wrap.appendChild(row); rows.push([row]);
      });
    }
    function load() {
      var my = ++seq, q = inp.value.trim(); rows.length = 3; wrap.innerHTML = ""; wrap.appendChild(el("div", "spin inl")); wrap.appendChild(el("p", "mut loadtxt", "Loading\u2026"));
      (q ? req("GET", "api/library/catalog?contentType=live&limit=60&q=" + encodeURIComponent(q)).then(function (r) { return (r && r.channels) || []; })
         : req("GET", "api/user/favorites?enrich=1").then(function (f) { return (f || []).map(function (x) { return x.channel || x; }).filter(function (c) { return !isVod(c); }); }))
        .then(function (items) { if (my === seq) render(items); }, function () { if (my === seq) { wrap.innerHTML = ""; wrap.appendChild(el("p", "mut empty", "Could not load channels.")); } });
    }
    var deb = null, lastQ = ""; function soon() { if (inp.value === lastQ) return; lastQ = inp.value; clearTimeout(deb); deb = setTimeout(load, 450); }
    inp.addEventListener("input", soon); inp.addEventListener("change", soon);
    inp.addEventListener("keydown", function (e) { if (e.keyCode === KEY.OK || e.keyCode === 65376 || e.keyCode === 65385) { clearTimeout(deb); lastQ = inp.value; if (e.keyCode === KEY.OK) e.preventDefault(); load(); } });
    paintW();
    focusRows(rows, function (n) {
      if (n._tab) return goTab(n._tab);
      if (n === watchB) { if (sel.length) board(sel.slice()); else toast("Select at least one channel"); return; }
      if (n._toggle) n._toggle();
    }, function () { tab = "home"; home(); }, function (n) { wrap.style.transform = n._ch ? "translateY(" + -Math.max(0, n.offsetTop - 20) + "px)" : ""; });
    screen.jump(1, 0);
    screen.onKey = (function (orig) { return function (e) { if (e.keyCode === KEY.OK && document.activeElement === inp) return false; return orig(e); }; })(screen.onKey);
    load();
  }
  function board(chs) {
    var s = clear(), n = chs.length, cols = n === 1 ? 1 : n <= 4 ? 2 : 3, grid = el("div", "mvgrid"), hint = el("div", "mvhint", "\u25C0 \u25B2 \u25BC \u25B6  Move      OK  Sound      Back  Exit"), f = 0, audio = 0, closed = false;
    grid.style.gridTemplateColumns = "repeat(" + cols + ",1fr)"; grid.style.gridTemplateRows = "repeat(" + Math.ceil(n / cols) + ",1fr)"; s.classList.add("mvboard"); s.appendChild(grid); s.appendChild(hint);
    var tok = store.get("zende.tv.access"), tiles = chs.map(function (ch, i) {
      var node = el("div", "mvtile"), v = document.createElement("video"), lab = el("div", "mvlabel"), spk = el("span", "spk"), msg = el("div", "mvmsg", "Starting\u2026");
      v.muted = true; v.autoplay = true; v.setAttribute("playsinline", ""); lab.appendChild(spk); lab.appendChild(el("span", null, cleanName(ch.name))); node.appendChild(v); node.appendChild(lab); node.appendChild(msg); grid.appendChild(node);
      var t = { node: node, v: v, spk: spk, msg: msg, hls: null, tries: 0 };
      v.addEventListener("playing", function () { msg.style.display = "none"; paint(); });
      return t;
    });
    function paint() { tiles.forEach(function (t, i) { t.node.classList.toggle("focus", i === f); t.node.classList.toggle("audio", i === audio); t.v.muted = i !== audio; t.spk.innerHTML = i === audio ? SPK.on : SPK.off; }); }
    function fail(t, text) { t.msg.textContent = text; t.msg.style.display = "block"; }
    tiles.forEach(function (t, i) {
      var ch = chs[i], body = { url: ch.url, title: ch.name || "Live", meta: { contentKind: "live" } }; if (ch.tvgLogo) body.logo = ch.tvgLogo; if (ch.groupTitle) body.group = ch.groupTitle;
      req("POST", "api/stream/session", body).then(function (r) { return req("GET", "api/stream/session/" + r.id); }).then(function (d) {
        if (closed) return; var url = abs(d.playbackUrl);
        if (!window.Hls || !Hls.isSupported() || !/\.m3u8(\?|$)/.test(url)) return fail(t, "This channel can't play in the multi-view");
        var h = new Hls({ xhrSetup: function (xhr) { if (tok) xhr.setRequestHeader("Authorization", "Bearer " + tok); }, maxBufferLength: 8, liveSyncDurationCount: 3, enableWorker: false });
        t.hls = h; h.on(Hls.Events.ERROR, function (ev, data) { if (!data || !data.fatal || closed) return; if (t.tries++ < 2) { try { data.type === Hls.ErrorTypes.MEDIA_ERROR ? h.recoverMediaError() : h.startLoad(); } catch (e) {} } else fail(t, "Stream unavailable"); });
        h.loadSource(url); h.attachMedia(t.v); var p = t.v.play(); if (p && p.catch) p.catch(function () {});
      }, function () { if (!closed) fail(t, "Could not start this channel"); });
    });
    paint();
    function leave() { closed = true; tiles.forEach(function (t) { try { if (t.hls) t.hls.destroy(); t.v.pause(); t.v.removeAttribute("src"); t.v.load(); } catch (e) {} }); tab = "home"; home(); }
    screen = {
      onKey: function (e) {
        var k = e.keyCode;
        if (k === KEY.R && f % cols < cols - 1 && f + 1 < n) f++; else if (k === KEY.L && f % cols > 0) f--; else if (k === KEY.D && f + cols < n) f += cols; else if (k === KEY.U && f - cols >= 0) f -= cols;
        else if (k === KEY.OK) audio = f; else if (k === KEY.STOP) { leave(); return true; } else return k === KEY.L || k === KEY.R || k === KEY.U || k === KEY.D;
        paint(); return true;
      },
      onBack: leave,
    };
  }

  function goTab(t) {
    if (t === "account") return accountMenu();
    if (t === "multiview") return multiPick();
    if (t === "search") { tab = "library"; libState = null; guideState = null; return home(); } // the search button is the Library with the search box focused
    libState = null; guideState = null;
    if (t === "settings") return settingsScreen();
    tab = t; home();
  }

  function home() {
    if (tab === "search") return search();
    if (tab === "library") return library();
    if (tab === "discover") return guide();
    if (tab === "favorites") { var fs = clear(); chrome(fs); fs.appendChild(el("div", "spin")); screen = { onKey: function () { return false; }, onBack: function () { tab = "home"; home(); } };
      return req("GET", "api/user/favorites?enrich=1").then(function (f) { gridScreen("Favorites", (f || []).map(function (x) { return x.channel || x; }), "No favorites yet."); }, function (e) { if (e.status === 401) login(); else { toast("Cannot load favorites."); tab = "home"; home(); } }); }
    var s = clear(); chrome(s); s.appendChild(el("div", "spin"));
    screen = { onKey: function () { return false; }, onBack: askExit };
    var load = tab === "recordings"
      ? req("GET", "api/recordings/overview").then(function (o) {
          var m = function (a) { return (a || []).map(function (r) { return { name: r.channelName, tvgLogo: r.channelLogo, groupTitle: r.channelGroup, subtitle: r.status, directUrl: "api/recordings/" + r.id + "/play", url: r.channelUrl || r.id, homeMetadata: { title: r.channelName, backdropUrl: r.channelLogo } }; }); };
          return [{ title: "Ready to watch", items: m(o.library) }, { title: "Recording now", items: m(o.active) }, { title: "Scheduled", items: m(o.schedules) }];
        })
      : tab === "favorites"
      ? req("GET", "api/user/favorites?enrich=1").then(function (f) { return [{ title: "Favorites", items: (f || []).map(function (x) { return x.channel || x; }) }]; })
      : Promise.all([req("GET", "api/library/home-shelves"), req("GET", "api/user/history?sort=recent").catch(function () { return []; })]).then(function (r) {
          var h = r[0] || {}, hist = Array.isArray(r[1]) ? r[1] : [], ch = function (k) { return (h[k] && h[k].channels) || []; };
          if (tab === "discover") return [{ title: "Trending Now", items: ch("discover") }, { title: "Popular Movies", items: ch("movies") }, { title: "Popular Series", items: ch("series") }];
          if (tab === "library" || tab === "live") {
            return req("GET", "api/library/catalog?limit=60&contentType=" + (tab === "live" ? "live" : "all")).then(function (c) {
              var all = (c && c.channels) || [], isS = function (x) { return x.contentType === "series" || (x.url || "").indexOf("zende://series/") === 0; };
              if (tab === "live") return [{ title: "Live TV", items: all }];
              return [{ title: "Movies", items: all.filter(function (x) { return !isS(x); }) }, { title: "Series", items: all.filter(isS) }];
            });
          }
          return [{ title: "Continue Watching", items: hist.slice(0, 30) }, { title: "Trending Now", items: ch("discover") }, { title: "Movies", items: ch("movies") }, { title: "Series", items: ch("series") }];
        });
    load.then(function (sh) { railsScreen(sh, tab === "home" ? askExit : function () { tab = "home"; home(); }); }, function (e) { if (e.status === 401) login(); else { toast("Cannot load library (" + e.status + ")"); setup(); } });
  }

  function openItem(ch) {
    if (ch.url && ch.url.indexOf("zende://series/") === 0) {
      var id; try { id = decodeURIComponent(ch.url.replace("zende://series/", "")); } catch (e) { id = ch.url.replace("zende://series/", ""); } // url stores the id percent-encoded; the API wants it decoded
      return req("GET", "api/xtream/series-info?seriesId=" + encodeURIComponent(id) + "&title=" + encodeURIComponent(ch.name || "")).then(function (info) {
        var eps = mapEpisodes(info, ch, id);
        if (!eps.length) return toast("No episodes available for this series yet.");
        var bySeason = {}, order = [];
        eps.forEach(function (x) { var n = x.meta.season; if (!bySeason[n]) { bySeason[n] = []; order.push(n); } bySeason[n].push(x); });
        order.sort(function (a, b) { return a - b; });
        queue = []; order.forEach(function (n) { bySeason[n].sort(function (x, y) { return (x.meta.episodeNum || 0) - (y.meta.episodeNum || 0); }); queue = queue.concat(bySeason[n]); });
        seriesPage(ch, info, bySeason, order);
      }, function () { toast("Could not load episodes."); });
    }
    if (isMovie(ch)) return movieInfo(ch);
    play(ch);
  }

  function mapEpisodes(info, ch, id) {
    return (info.episodes || []).map(function (e) {
          var tag = "S" + e.season + " \u2022 E" + e.episodeNum, real = e.title && !/^S\d+\s*E\d+$/i.test(String(e.title).trim()) && String(e.title).trim() !== e.code,
              ttl = real ? e.title : "Episode " + e.episodeNum, run = e.runtimeLabel || (e.durationSeconds ? Math.round(e.durationSeconds / 60) + " min" : "");
          return { name: tag + " " + ttl, url: e.playUrl, homeMetadata: { title: ttl, backdropUrl: e.artworkUrl || (ch.homeMetadata && ch.homeMetadata.backdropUrl), overview: e.overview }, subtitle: [tag, run].filter(Boolean).join("  \u2022  "), groupTitle: ch.groupTitle, meta: { contentKind: "episode", seriesId: id, seriesTitle: cleanName(ch.name), season: e.season, episodeNum: e.episodeNum, durationSeconds: e.durationSeconds, airDate: e.airDate, rating: e.rating } };
        });
  }

  /* ---- series page: season tabs + one season's episodes; the header follows the focused episode (its own picture, summary and rating) ---- */
  function seriesPage(ch, info, bySeason, order) {
    var md = info.metadata || {}, sinfo = info.info || {}, s = clear(), gen = screenGen, hm = ch.homeMetadata || {};
    var bgEl = el("div", "dbg"), still = el("div", "sstill"), txt = el("div", "dinfo sinfo"), eb = el("div", "eyebrow"), h1 = el("h1"), meta = el("div", "mut"), badges = el("div", "scores"), ov = el("p", "dov");
    var seriesTitle = cleanName(md.title || hm.title || ch.name), backdrop = md.backdropUrl || hm.backdropUrl || art(ch, true) || "";
    if (backdrop) bg(bgEl, sized(backdrop, 1280)); else bgEl.style.backgroundImage = grad(ch.name);
    [eb, h1, meta, badges, ov].forEach(function (n) { txt.appendChild(n); });
    var btns = el("div", "hbtns"), playB = hb("play", "Play", "pri big"), fav = favButton(ch), bk = hb("back", "", "glass round"); btns.appendChild(playB); btns.appendChild(fav); btns.appendChild(bk); txt.appendChild(btns);
    var tabs = el("div", "stabs"), vp = el("div", "rowsvp svp"), wrap = el("div", "rows"); vp.appendChild(wrap);
    s.appendChild(bgEl); s.appendChild(still); s.appendChild(txt); s.appendChild(tabs); s.appendChild(vp);
    var tabNodes = order.map(function (n) { var t = el("div", "stab", "Season " + n); t._season = n; tabs.appendChild(t); return t; });
    var rows = [[playB, fav, bk], tabNodes, []], curSeason = order[0], cur = null, shown = null, hT = null, stillSeq = 0;
    function fmtDate(d) { try { return new Date(d).toLocaleDateString([], { year: "numeric", month: "short", day: "numeric" }); } catch (e) { return d; } }
    function showEp(ep) { // update everything for this episode: no network, the series info already has it all
      cur = ep; var m = ep.meta, rt = ep.subtitle ? ep.subtitle.split("  \u2022  ").pop() : "";
      eb.textContent = seriesTitle.toUpperCase() + "  \u2022  SEASON " + m.season; h1.textContent = "E" + m.episodeNum + "  \u00B7  " + (ep.homeMetadata.title || ep.name);
      meta.textContent = [m.airDate ? fmtDate(m.airDate) : "", rt && /min|h/.test(rt) ? rt : (m.durationSeconds ? Math.round(m.durationSeconds / 60) + " min" : ""), md.contentRating || ""].filter(Boolean).join("  \u2022  ");
      badges.innerHTML = ""; if (m.rating > 0) badges.appendChild(scoreBadge({ source: "Rating", value: m.rating, max: 10 })); (md.genres || []).slice(0, 3).forEach(function (g) { badges.appendChild(el("span", "score gen", g)); });
      ov.textContent = ep.homeMetadata.overview || md.overview || sinfo.plot || featureText(ch);
      var url = ep.homeMetadata.backdropUrl && ep.homeMetadata.backdropUrl !== (hm.backdropUrl || "") ? ep.homeMetadata.backdropUrl : (md.posterUrl || "");
      var my = ++stillSeq; if (!url) { still.style.opacity = "0"; return; }
      var im = new Image(); im.onload = function () { if (my !== stillSeq) return; still.style.backgroundImage = "url('" + url.replace(/'/g, "%27") + "')"; still.style.opacity = "1"; }; im.onerror = function () { if (my === stillSeq) still.style.opacity = "0"; }; im.src = url;
    }
    function showSeason(n) {
      curSeason = n; tabNodes.forEach(function (t) { t.classList.toggle("sel", t._season === n); }); wrap.innerHTML = ""; wrap.style.transform = "";
      var rail = el("div", "rail"), cards = bySeason[n].map(function (ep) {
        var c = el("div", "card ecard"), im = el("div", "img"), art0 = ep.homeMetadata.backdropUrl || md.backdropUrl || art(ch, true);
        if (art0) bgS(im, art0, 300); else im.style.backgroundImage = grad(ch.name); c.appendChild(im);
        c.appendChild(el("div", "t", "E" + ep.meta.episodeNum + "  \u00B7  " + (ep.homeMetadata.title || ep.name))); c.appendChild(el("div", "st", ep.subtitle ? ep.subtitle.split("  \u2022  ").pop() : ""));
        c._ep = ep; c._ch = ep; rail.appendChild(c); return c;
      });
      wrap.appendChild(rail); rows[2] = cards;
    }
    showSeason(curSeason); showEp(bySeason[curSeason][0]);
    function scheduleEp(ep) { clearTimeout(hT); hT = setTimeout(function () { if (gen === screenGen && ep !== cur) showEp(ep); }, 110); }
    focusRows(rows, function (n) {
      if (n === bk) return home();
      if (n === fav) return fav.toggle();
      if (n === playB) return play(cur);
      if (n._ep) return play(n._ep);
      if (n._season != null) { screen.onKey({ keyCode: KEY.D }); }
    }, home, function (n, r) {
      if (n._season != null && n._season !== curSeason) { showSeason(n._season); showEp(bySeason[n._season][0]); } // moving across the tabs switches the season at once
      if (n._ep) scheduleEp(n._ep);
    });
    screen.onKey({ keyCode: KEY.D }); screen.onKey({ keyCode: KEY.D }); // start on the first episode
  }

  function isMovie(ch) { return !ch.directUrl && !/\/series\//.test(ch.url || "") && (ch.contentType === "movie" || /\/movie\//.test(ch.url || "")); }

  /* ---- favorites: a button that shows the current state and toggles it (same API as the website) ---- */
  var UIC = { // icons for the info pages
    play: '<path d="M8 5v14l11-7z"/>', over: '<path d="M12 5V2L7 6.5 12 11V8a5 5 0 1 1-5 5H5a7 7 0 1 0 7-8z"/>',
    heart: '<path d="M16.5 3c-1.74 0-3.41.81-4.5 2.09C10.91 3.81 9.24 3 7.5 3 4.42 3 2 5.42 2 8.5c0 3.78 3.4 6.86 8.55 11.54L12 21.35l1.45-1.32C18.6 15.36 22 12.28 22 8.5 22 5.42 19.58 3 16.5 3zm-4.4 15.55-.1.1-.1-.1C7.14 14.24 4 11.39 4 8.5 4 6.5 5.5 5 7.5 5c1.54 0 3.04.99 3.57 2.36h1.87C13.46 5.99 14.96 5 16.5 5c2 0 3.5 1.5 3.5 3.5 0 2.89-3.14 5.74-7.9 10.05z"/>',
    heartOn: '<path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"/>',
    back: '<path d="M20 11H7.800l5.600-5.600L12 4l-8 8 8 8 1.400-1.400L7.800 13H20z"/>',
  };
  function hb(icon, text, cls) { var n = el("div", "hbtn " + (cls || "")); n.innerHTML = '<svg viewBox="0 0 24 24" width="34" height="34" fill="currentColor">' + UIC[icon] + "</svg>"; if (text) n.appendChild(el("span", null, text)); return n; }
  function setHb(n, icon, text) { n.innerHTML = '<svg viewBox="0 0 24 24" width="34" height="34" fill="currentColor">' + UIC[icon] + "</svg>"; if (text) n.appendChild(el("span", null, text)); }
  function compact(v) { v = Number(v) || 0; return v >= 1e6 ? (Math.round(v / 1e5) / 10) + "M" : v >= 1e3 ? Math.round(v / 1e3) + "K" : String(v); }
  function scoreBadge(x) { // brand-style rating badge: IMDb yellow, TMDB blue
    var b = el("span", "sbadge " + String(x.source).toLowerCase()); b.appendChild(el("b", null, x.source)); b.appendChild(el("i", null, String(Math.round(x.value * 10) / 10) + (x.max && x.max !== 10 ? "/" + x.max : "")));
    if (x.votes) b.appendChild(el("small", null, compact(x.votes))); return b;
  }
  function favButton(ch) {
    var node = hb("heart", "Add to favorites", "glass big"), on = false;
    function paintF() { setHb(node, on ? "heartOn" : "heart", on ? "In favorites" : "Add to favorites"); node.classList.toggle("on", on); }
    req("GET", "api/user/favorites").then(function (rows) { on = (rows || []).some(function (r) { return r.url === ch.url; }); paintF(); }, function () {});
    node.toggle = function () {
      var body = { url: ch.url, name: ch.name || "Channel" }; if (ch.tvgLogo) body.tvgLogo = ch.tvgLogo; if (ch.groupTitle) body.groupTitle = ch.groupTitle;
      (on ? req("DELETE", "api/user/favorites?url=" + encodeURIComponent(ch.url)) : req("POST", "api/user/favorites", body)).then(function () { on = !on; paintF(); toast(on ? "Added to favorites" : "Removed from favorites"); }, function () { toast("Could not update favorites"); });
    };
    return node;
  }

  /* ---- movie page: poster, IMDb/TMDB scores, genres, summary and cast with avatars (same data as the website) ---- */
  function movieInfo(ch) { // shows at once from what the card already knows, then fills in as the metadata arrives (the provider call can take seconds)
    var m = /\/movie\/[^\/]+\/[^\/]+\/(\d+)/.exec(ch.url || ""), id = ch.providerChannelId ? "channel:" + ch.providerChannelId : (m ? (ch.providerId ? ch.providerId + ":" : "") + m[1] : "");
    var pos = ch.positionSeconds || 0, resumable = pos > 10, hm = ch.homeMetadata || {};
    var s = clear(), gen = screenGen, bgEl = el("div", "dbg"), post = el("div", "dpost"), inf = el("div", "dinfo");
    var eb = el("div", "eyebrow", "MOVIE"), h1 = el("h1"), tag = el("div", "mut"), facts = el("div", "mut"), scores = el("div", "scores"), ov = el("p", "dov");
    [eb, h1, tag, facts, scores, ov].forEach(function (n) { inf.appendChild(n); });
    var btns = el("div", "hbtns"), playB = hb("play", resumable ? "Resume  \u2022  " + fmt(pos * 1000) : "Play", "pri big"), over = hb("over", "Start over", "glass big"), bk = hb("back", "", "glass round"), row = [playB];
    btns.appendChild(playB); if (resumable) { btns.appendChild(over); row.push(over); } var fav = favButton(ch); btns.appendChild(fav); row.push(fav); btns.appendChild(bk); row.push(bk); inf.appendChild(btns);
    var cw = el("div", "cast"); s.appendChild(bgEl); s.appendChild(post); s.appendChild(inf); s.appendChild(cw);
    var heroMd = null, vodMd = null, vodInfo = {}, vodDur = 0;
    function fill() {
      if (gen !== screenGen) return; // user already left this page
      var md = vodMd || heroMd || {}, info = vodInfo, bd = info.backdrop_path;
      var poster = md.posterUrl || info.movie_image || art(ch, false), back = md.backdropUrl || (Array.isArray(bd) ? bd[0] : bd) || hm.backdropUrl || "";
      if (back) bg(bgEl, back); else bgEl.style.backgroundImage = grad(ch.name);
      if (poster) { post.style.display = "block"; post.style.backgroundImage = "url('" + String(poster).replace(/'/g, "%27") + "')"; } else post.style.display = "none";
      var runtime = md.runtimeMinutes || (vodDur ? Math.round(vodDur / 60) : 0);
      h1.textContent = cleanName(md.title || hm.title || ch.name); tag.textContent = md.tagline || "";
      facts.textContent = [md.year || hm.year || (info.releasedate && String(info.releasedate).slice(0, 4)), md.contentRating || hm.contentRating, runtime ? Math.floor(runtime / 60) + "h " + (runtime % 60) + "m" : ""].filter(Boolean).join("  \u2022  ");
      scores.innerHTML = ""; (md.scores || []).forEach(function (x) { scores.appendChild(scoreBadge(x)); });
      if (!(md.scores || []).length && ch.imdbRating) scores.appendChild(scoreBadge({ source: "IMDb", value: parseFloat(ch.imdbRating), max: 10 }));
      (md.genres || []).slice(0, 4).forEach(function (g) { scores.appendChild(el("span", "score gen", g)); });
      ov.textContent = md.overview || info.plot || info.description || ch.description || hm.overview || featureText(ch);
      var cast = (md.cast || []).slice(0, 8); if (!cast.length && info.cast) cast = String(info.cast).split(",").slice(0, 8).map(function (n) { return { name: n.trim() }; });
      cw.innerHTML = ""; if (cast.length) {
        cw.appendChild(el("div", "rail-title", "Cast")); var cr = el("div", "castrow"); cast.forEach(function (c) {
          var p = el("div", "person"), av = el("div", "pavatar", c.profileUrl ? "" : (c.name || "?").charAt(0));
          if (c.profileUrl) av.style.backgroundImage = "url('" + c.profileUrl.replace(/'/g, "%27") + "')";
          p.appendChild(av); p.appendChild(el("div", "pn", c.name)); if (c.character) p.appendChild(el("div", "pc", c.character)); cr.appendChild(p);
        }); cw.appendChild(cr);
      }
    }
    fill();
    fetchHero(ch).then(function (md) { heroMd = md; fill(); }); // quick, cached server-side
    if (id) req("GET", "api/xtream/vod-info?vodId=" + encodeURIComponent(id) + "&title=" + encodeURIComponent(ch.name || "")).then(function (r) { vodMd = r.metadata || null; vodInfo = r.info || {}; vodDur = r.durationSeconds || 0; fill(); }, function () {});
    focusRows([row], function (n) {
      if (n === bk) return home();
      if (n === fav) return fav.toggle();
      if (n === over) { var c = {}; for (var k in ch) c[k] = ch[k]; c.noResume = true; return play_(c); }
      play_(ch);
    }, home);
  }

  function moreInfo(ch) { if ((ch.url || "").indexOf("zende://series/") === 0) return openItem(ch); if (isMovie(ch)) return movieInfo(ch); details(ch); }

  /* ---- details: full overview, facts, Play/Resume and Start over ---- */
  function details(ch) {
    var s = clear(), m = ch.homeMetadata || {}, pos = ch.positionSeconds || 0, resumable = pos > 10, pj = {};
    try { pj = JSON.parse(ch.playbackJson || "{}"); } catch (e) {} // history rows keep their facts here instead of homeMetadata
    var bgEl = el("div", "dbg"), poster = art(ch, false), post = el("div", "dpost");
    if (m.backdropUrl) bg(bgEl, m.backdropUrl); else bgEl.style.backgroundImage = grad(ch.name);
    if (poster) { post.style.backgroundImage = "url('" + poster.replace(/'/g, "%27") + "')"; } else post.style.display = "none";
    var info = el("div", "dinfo"), facts = [m.year || pj.year, m.contentRating, pct(ch) ? Math.round(100 - pct(ch)) + "% left" : "", ch.imdbRating ? "IMDb " + ch.imdbRating : "", tidy(ch.groupTitle)].filter(Boolean).join("  •  ");
    info.appendChild(el("div", "eyebrow", isVod(ch) ? "DETAILS" : "LIVE CHANNEL")); info.appendChild(el("h1", null, cleanName(m.title || pj.displayTitle || ch.name)));
    info.appendChild(el("div", "mut", facts)); if (m.overview || ch.description) info.appendChild(el("p", "dov", m.overview || ch.description));
    var btns = el("div", "hbtns"), play = hb("play", resumable ? "Resume  \u2022  " + fmt(pos * 1000) : "Play", "pri big"), over = hb("over", "Start over", "glass big"), back = hb("back", "", "glass round"), row = [play];
    btns.appendChild(play); if (resumable) { btns.appendChild(over); row.push(over); } var fav = favButton(ch); btns.appendChild(fav); row.push(fav); btns.appendChild(back); row.push(back); info.appendChild(btns);
    s.appendChild(bgEl); s.appendChild(post); s.appendChild(info);
    focusRows([row], function (n) {
      if (n === back) return home();
      if (n === fav) return fav.toggle();
      if (n === over) { var c = {}; for (var k in ch) c[k] = ch[k]; c.noResume = true; return play_(c); }
      play_(ch);
    }, home);
  }
  function play_(ch) { play(ch); }
  var warm = {}, zap = { list: null, cur: null, last: null }; // warm: next-episode sessions created ahead of time; zap: live channel list for CH+/- and number jump
  function sessBody(ch) { // the POST body the API expects for a session (it rejects null: logo/group only when present)
    var m = ch.meta || null; if (!m && ch.playbackJson) { try { m = JSON.parse(ch.playbackJson); } catch (e) {} }
    var b = { url: ch.url, title: ch.name || "Video" }; if (ch.tvgLogo) b.logo = ch.tvgLogo; if (ch.groupTitle) b.group = ch.groupTitle; if (m) b.meta = m; return b;
  }
  function loadZap() { return zap.list ? Promise.resolve(zap.list) : req("GET", "api/user/favorites?enrich=1").then(function (f) { zap.list = (f || []).map(function (x) { return x.channel || x; }).filter(function (c) { return !isVod(c); }); return zap.list; }, function () { return []; }); }
  function ping(url, abortAtHeaders) { // fire a GET so the server starts work (transcode) before the player asks for it
    try { var x = new XMLHttpRequest(); x.open("GET", abs(url), true); var t = store.get("zende.tv.access"); if (t) x.setRequestHeader("Authorization", "Bearer " + t); x.onreadystatechange = function () { if (abortAtHeaders && x.readyState === 2) x.abort(); }; x.send(); } catch (e) {}
  }

  /* ---- AVPlay ---- */
  var P = null; // active playback
  function fmt(s) { s = Math.max(0, Math.floor(s / 1000)); var m = Math.floor(s / 60); return (m >= 60 ? Math.floor(m / 60) + ":" + ("0" + (m % 60)).slice(-2) : m) + ":" + ("0" + (s % 60)).slice(-2); }

  function fetchSession(id, compat) { clientTag = compat === "remux" ? "avplay-remux" : compat ? "avplay-compat" : "avplay"; var pr = req("GET", "api/stream/session/" + id); clientTag = "avplay"; return pr; } // the tag is read synchronously when the request is built
  function play(ch) {
    var m0 = ch.meta || null; if (!m0 && ch.playbackJson) { try { m0 = JSON.parse(ch.playbackJson); } catch (e) {} }
    if (m0 && m0.contentKind === "episode" && m0.seriesId && !ch._q && !queue.some(function (x) { return x.url === ch.url; })) { // episode opened outside the series screen: load its season list first
      var go = function () { var c = {}; for (var k in ch) c[k] = ch[k]; c._q = true; play(c); };
      toast("Loading episodes\u2026");
      return req("GET", "api/xtream/series-info?seriesId=" + encodeURIComponent(m0.seriesId) + "&title=" + encodeURIComponent(m0.seriesTitle || m0.displayTitle || ch.name || "")).then(function (info) {
        var eps = mapEpisodes(info, ch, m0.seriesId); eps.sort(function (x, y) { return (x.meta.season - y.meta.season) || (x.meta.episodeNum - y.meta.episodeNum); }); if (eps.length) queue = eps; go();
      }, go);
    }
    var avp = window.webapis && window.webapis.avplay, live = !ch.directUrl && !isVod(ch); // live TV: no seeking, no start over, no subtitles, small buffer
    if (!avp) return toast("AVPlay is only available on a Samsung TV.");
    var s = clear(); document.documentElement.classList.add("playing"); document.body.classList.add("playing"); $av.style.display = "block";
    var spin = el("div", "spin"), osd = el("div"), ttl = el("div", "ott", cleanName((ch.homeMetadata && ch.homeMetadata.title) || ch.name || "")), bar = el("div", "bar"), fill = el("i"), time = el("div", "mut");
    osd.id = "osd"; bar.appendChild(fill);
    var pv = el("div", "pv"), pvImg = el("img"), top = el("div", "otop"), track = el("div", "track"), bubble = el("div", "bubble"), times = el("div", "times"), tEl = el("span"), tRem = el("span");
    top.appendChild(ttl); track.appendChild(bar); track.appendChild(bubble); track.appendChild(pv); times.appendChild(tEl); times.appendChild(tRem);
    var ctl = el("div", "ctlrow"), HINT0 = "\u25C0 \u25B6  Skip 10s      \u25BC  Controls      OK  Play / Pause", hint = el("div", "hint", HINT0);
    if (live) { osd.classList.add("live"); top.appendChild(el("span", "livebadge", "LIVE")); hint.textContent = "\u25BC  Controls      OK  Play / Pause"; }
    [top, track, times, ctl, hint].forEach(function (n) { osd.appendChild(n); }); var pauseBadge = el("div", "pausebadge", "\u275A\u275A"), subEl = el("div", "subs"), skipBtn = el("div", "skippill", "Skip intro  \u2022  OK"); var epTag = el("div", "eptag"); s.appendChild(epTag); new MutationObserver(function () { epTag.classList.toggle("show", osd.classList.contains("show")); }).observe(osd, { attributes: true, attributeFilter: ["class"] }); // season/episode follows the controls
    s.appendChild(spin); s.appendChild(pauseBadge); s.appendChild(osd); s.appendChild(subEl); s.appendChild(skipBtn);
    var diagEl = el("div", "diag"), nextEl = el("div", "skippill nextpill"), numEl = el("div", "zapnum"); s.appendChild(diagEl); s.appendChild(nextEl); s.appendChild(numEl);
    P = { id: null, pending: null, dur: 0, paused: false, osdT: null, saveT: null, tickT: null, closed: false, spin: spin };
    var meta = ch.meta || null;
    if (!meta && ch.playbackJson) { try { meta = JSON.parse(ch.playbackJson); } catch (e) {} }
    if (live) { if (zap.cur && zap.cur.url !== ch.url) zap.last = zap.cur; zap.cur = ch; }
    var wm = warm[ch.url]; delete warm[ch.url];
    (ch.directUrl ? Promise.resolve({ playbackUrl: ch.directUrl }) : (wm ? wm.catch(function () { return req("POST", "api/stream/session", sessBody(ch)); }) : req("POST", "api/stream/session", sessBody(ch))).then(function (r) { P.id = r.id; return fetchSession(r.id, false); })).then(function (d) {
      if (P.closed) return;
      var url = abs(d.playbackUrl), resumeMs = Math.max(0, (d.resumePositionSeconds || 0) * 1000);
      P.url = url; P.directUrl = url; P.retries = 0; P.target = !ch.noResume && resumeMs > 10000 ? resumeMs : 0; P.seekTries = 0;
      P.meta = d.playback || {}; P.intro = P.meta.intro || []; P.audioLabels = P.meta.audioTracks || []; P.audioSel = 0; P.subSel = "off";
      P.t0 = Date.now(); var pc = !live && P.id && loadPref().compat;
      if (pc) { P.cur = P.target; switchCompat(null, pc); } else openAt(url, P.target); // remembered mode: go straight to it, no direct-play start first
      P.tickT = setInterval(function () { if (!P.fillOk && store.get("zende.tv.fill") === "1") applyFill(); var em = P.meta || {}, sn = em.season || (meta && meta.season), en = em.episodeNum || (meta && meta.episodeNum); epTag.textContent = sn && en ? "S" + ("0" + sn).slice(-2) + " \u00b7 E" + ("0" + en).slice(-2) : ""; updateBar(); refreshChips(); paintDiag(); upNext(); }, 500);
      P.saveT = setInterval(savePos, 15000);
    }, function () { toast("Could not start playback."); stop(true); });

    function applyFill() { // zoom to fill: crops the sides instead of showing black bars; remembered across titles
      try {
        if (!store.get("zende.tv.fill") || store.get("zende.tv.fill") === "0") { avp.setDisplayRect(0, 0, 1920, 1080); avp.setDisplayMethod("PLAYER_DISPLAY_MODE_LETTER_BOX"); P.fillOk = true; return; }
        var w = 0, h = 0; try { (avp.getCurrentStreamInfo() || []).forEach(function (s) { if (s.type === "VIDEO") { var v = JSON.parse(s.extra_info); w = +v.Width; h = +v.Height; } }); } catch (e) {}
        if (!(w > 0 && h > 0)) return; // stream info not ready yet: the tick retries
        var a = w / h, dw = 1920, dh = 1080, x = 0, y = 0;
        if (a > 1920 / 1080) { dw = Math.round(1080 * a); x = -Math.round((dw - 1920) / 2); } else if (a < 1920 / 1080) { dh = Math.round(1920 / a); y = -Math.round((dh - 1080) / 2); }
        avp.setDisplayMethod("PLAYER_DISPLAY_MODE_FULL_SCREEN"); avp.setDisplayRect(x, y, dw, dh); P.fillOk = true; // oversized rect: the panel clips what falls outside
      } catch (e) { dbg("fill failed", String(e)); }
    }
    // (Re)open the stream and start at startMs. Used for first start and for reconnects after a network error.
    function openAt(url, startMs) {
      dbg("open", url.replace(/^https?:\/\/[^\/]+/, ""), "startMs=" + startMs, "ext=" + (P.extSub ? 1 : 0));
      try {
        avp.open(url);
        avp.setDisplayRect(0, 0, 1920, 1080); avp.setDisplayMethod("PLAYER_DISPLAY_MODE_LETTER_BOX"); P.fillOk = false; applyFill();
        var t = store.get("zende.tv.access");
        // AVPlay rejects CUSTOM_MESSAGE_HEADER on this TV ("type mismatch"); the stream routes also accept the zende-stream-access cookie, which AVPlay does send
        if (t) try { avp.setStreamingProperty("COOKIE", "zende-stream-access=" + t); } catch (e) { dbg("cookie prop failed", String(e)); }
        // Direct play keeps HDR10/HLG in the TV pipeline; 4K mode lets AVPlay use the panel's UHD/HDR path.
        try { avp.setStreamingProperty("SET_MODE_4K", "TRUE"); } catch (e) {}
        // Deeper buffers smooth over IPTV provider jitter (default is only a couple of seconds).
        try { avp.setBufferingParam("PLAYER_BUFFER_FOR_PLAY", "PLAYER_BUFFER_SIZE_IN_SECOND", live ? 2 : 10); avp.setBufferingParam("PLAYER_BUFFER_FOR_RESUME", "PLAYER_BUFFER_SIZE_IN_SECOND", live ? 4 : 15); } catch (e) {} // live: start fast; movies: ride out provider jitter
        
        avp.setListener({
          onsubtitlechange: function (dur, text) { // AVPlay hands us the cue text; we draw it so style stays consistent
            if (!P || P.subSel === "ext") return; if (text && P.subSel === "off" && !P.subUserOff) { syncTracks(); if (P.subSel === "off") P.subSel = "on"; } clearTimeout(P.subT); subEl.textContent = String(text || "").replace(/<[^>]+>/g, ""); subEl.style.display = text ? "block" : "none";
            P.subT = setTimeout(function () { subEl.style.display = "none"; }, Math.max(1500, dur || 3000));
          },
          onbufferingstart: function () { dbg("buffering START at=" + (P && P.cur)); if (P) { P.spin.style.display = "block"; if (P.dur) { P.stalls = (P.stalls || 0) + 1; P.stallAt = Date.now(); } } },
          onbufferingprogress: function (pc) { if (pc % 25 === 0) dbg("buffering " + pc + "%"); },
          onbufferingcomplete: function () { dbg("buffering DONE at=" + (P && P.cur)); if (P) { P.spin.style.display = "none"; if (P.stallAt) { P.stallMs = (P.stallMs || 0) + Date.now() - P.stallAt; P.stallAt = 0; } } },
          oncurrentplaytime: function (ms) { if (P && P.subSel === "ext" && P.cues) showCue(ms);
            if (!P) return; P.cur = ms; if (!P.lastLog || ms - P.lastLog >= 15000 || ms < P.lastLog) { P.lastLog = ms; dbg("pos=" + Math.round(ms / 1000) + "s"); }
            var seg = null; (P.intro || []).forEach(function (g) { if (ms >= g.startMs && ms < g.endMs - 1500) seg = g; });
            P.skipTo = seg ? seg.endMs : 0; skipBtn.style.display = seg ? "block" : "none";
            // Some providers ignore the first seek; verify and retry so resume never silently restarts at 0:00.
            if (P.target > 0 && !P.seeking && ms < P.target - 5000 && P.seekTries < 3) {
              P.seekTries++; P.seeking = true; dbg("resume re-seek try " + P.seekTries, "target=" + P.target, "cur=" + ms);
              try { avp.seekTo(P.target, function () { P.seeking = false; }, function () { P.seeking = false; }); } catch (e) { P.seeking = false; }
            } else if (P.target > 0 && ms >= P.target - 5000) { P.target = 0; }
          },
          onstreamcompleted: function () { dbg("stream completed"); if (qi >= 0 && qi < queue.length - 1) goEpisode(1); else stop(true); },
          onerror: function (e) { dbg("ERROR", String(e), "at=" + (P && P.cur)); if (P && !P.compat && !live && /CODEC|NOT_SUPPORTED|FORMAT/i.test(String(e))) return switchCompat("Format not supported: converting\u2026"); recover(); },
        });
        avp.prepareAsync(function () {
          P.dur = avp.getDuration(); P.prepared = true; if (!P.startupMs) P.startupMs = Date.now() - (P.t0 || Date.now()); var si = ""; try { si = JSON.stringify(avp.getCurrentStreamInfo()).slice(0, 400); } catch (e) {}
          dbg("prepared dur=" + P.dur, "tracks=" + (function () { try { return avp.getTotalTrackInfo().length; } catch (e) { return "?"; } })(), "stream=" + si);
          var near = P.dur && startMs >= P.dur - 30000;
          if (startMs > 0 && !near) avp.seekTo(startMs, function () { avp.play(); }, function () { avp.play(); });
          else { P.target = 0; avp.play(); }
          if (P.subSel === "ext") try { avp.setSilentSubtitle(true); } catch (e) {} else if (P.subSel !== "off") try { avp.setSilentSubtitle(false); } catch (e) {}
          P.spin.style.display = "none"; setTimeout(checkVideo, 1500); setTimeout(applyPrefs, 600); setTimeout(refreshChips, 800); setTimeout(refreshChips, 3000);
        }, function (e) { dbg("prepare FAILED", String(e)); recover(); });
      } catch (e) { dbg("open threw", e && e.message); recover(); }
    }
    function switchCompat(why, force) { // direct play has no picture/sound on this TV: let the server convert and carry on from the same spot. Manual presses cycle off -> remux (video copy) -> on (full H.264) -> off
      if (!P || P.closed || live || !P.id) return toast("Not available here");
      var next = force || (why ? "on" : !P.compat ? "remux" : P.compat === "remux" ? "on" : false), back = Math.max(P.cur || 0, P.pending || 0);
      if (!why && !force) savePref({ compat: next }); // only a manual choice is remembered; automatic fallbacks (no picture / bad audio) are not
      P.compat = next; spin.style.display = "block";
      toast(why || (next === "remux" ? "Remux: keeping the video, converting audio\u2026" : next ? "Compatibility mode: converting this title for your TV\u2026" : "Direct play"));
      try { avp.stop(); avp.close(); } catch (e) {} P.retries = 0; P.target = back > 10000 ? back : 0; P.seekTries = 0; P.prepared = false;
      if (!next) { P.url = P.directUrl; return openAt(P.url, back); }
      // the server only converts an .mkv for a Tizen TV once an audio track has been chosen, so pick the current one first
      req("PATCH", "api/stream/session/" + P.id, { selectedAudioIndex: Math.max(0, P.audioSel || 0) }).then(function () { return fetchSession(P.id, next); }).then(function (d) {
        if (!P || P.closed) return; P.url = abs(d.playbackUrl); dbg("compat url", P.url, "transcoded=" + d.transcoded); openAt(P.url, back);
      }, function () { if (P) P.compat = false; spin.style.display = "none"; toast("Could not switch to compatibility mode"); });
    }
    function checkVideo() { // no video stream, or an audio format Samsung TVs cannot play (DTS / TrueHD play silently): switch to the converted stream
      if (!P || P.closed || P.compat || live) return; var si = []; try { si = avp.getCurrentStreamInfo() || []; } catch (e) {}
      if (!si.some(function (t) { return t.type === "VIDEO"; })) return switchCompat("No picture: converting\u2026");
      var all = tracksOf("AUDIO").concat(si.filter(function (t) { return t.type === "AUDIO"; })); if (JSON.stringify(all).match(/dts|truehd|mlp/i)) switchCompat("This audio format is not supported on the TV: converting audio\u2026", "remux");
    }
    function recover() { // reconnect at the last known position instead of dropping to the home screen
      if (!P || P.closed) return;
      if (P.retries >= 3) { toast("Playback failed. Please try again."); return stop(true); }
      P.retries++; dbg("RECOVER try " + P.retries, "at=" + P.cur); P.spin.style.display = "block"; toast("Reconnecting…");
      var at = live ? 0 : Math.max(P.cur || 0, P.pending || 0);
      try { avp.stop(); avp.close(); } catch (e) {}
      P.target = at > 10000 ? at : 0; P.seeking = false; P.seekTries = 0;
      setTimeout(function () { if (P && !P.closed) openAt(P.url, at); }, 800 * P.retries);
    }

    function showOsd() { osd.classList.add("show"); clearTimeout(P.osdT); P.osdT = setTimeout(function () { var st = ""; try { st = avp.getState(); } catch (e) {} if (st !== "PAUSED" && !(P.ctlFocus >= 0)) osd.classList.remove("show"); }, 5000); refreshChips(); }
    var LANGS = { en: "English", eng: "English", fr: "French", fre: "French", fra: "French", de: "German", ger: "German", deu: "German", es: "Spanish", spa: "Spanish", it: "Italian", ita: "Italian", pt: "Portuguese", por: "Portuguese", ru: "Russian", rus: "Russian", ar: "Arabic", ara: "Arabic", fa: "Persian", per: "Persian", fas: "Persian", tr: "Turkish", tur: "Turkish", nl: "Dutch", dut: "Dutch", nld: "Dutch", pl: "Polish", pol: "Polish", sv: "Swedish", swe: "Swedish", ja: "Japanese", jpn: "Japanese", ko: "Korean", kor: "Korean", zh: "Chinese", chi: "Chinese", zho: "Chinese", hi: "Hindi", hin: "Hindi", he: "Hebrew", heb: "Hebrew", el: "Greek", gre: "Greek", ell: "Greek", cs: "Czech", cze: "Czech", ces: "Czech", hu: "Hungarian", hun: "Hungarian", ro: "Romanian", rum: "Romanian", ron: "Romanian", da: "Danish", dan: "Danish", no: "Norwegian", nor: "Norwegian", fi: "Finnish", fin: "Finnish", uk: "Ukrainian", ukr: "Ukrainian", th: "Thai", tha: "Thai", vi: "Vietnamese", vie: "Vietnamese", id: "Indonesian", ind: "Indonesian" };
    function tlang(t) { try { var x = JSON.parse(t.extra_info); return x.language || x.track_lang || x.lang || ""; } catch (e) { return ""; } }
    function lname(code) { code = String(code || "").trim(); return code ? (LANGS[code.toLowerCase()] || code.toUpperCase()) : ""; }
    function tname(t, i, kind, all) { var n = lname(tlang(t)) || (kind + " " + (i + 1)); var same = all.filter(function (x) { return (lname(tlang(x)) || "") === lname(tlang(t)) && lname(tlang(t)); }); return same.length > 1 ? n + " " + (same.indexOf(t) + 1) : n; }
    function tracksOf(type) { try { return (avp.getTotalTrackInfo() || []).filter(function (t) { return t.type === type; }); } catch (e) { return []; } }
    var pk = "zende.tv.pref." + (meta && meta.seriesId ? "s:" + meta.seriesId : ch.url); // one preference per movie, or per series (all its episodes)
    function loadPref() { try { return JSON.parse(store.get(pk) || "{}"); } catch (e) { return {}; } }
    function savePref(patch) { if (live || store.get("zende.tv.rememberTracks") === "0") return; var p = loadPref(), k; for (k in patch) p[k] = patch[k]; store.set(pk, JSON.stringify(p)); }
    function loadExtSub(r) { // download a subtitle through the server cache and draw its cues ourselves
      return req("POST", "api/subtitles/load", { url: r.url, label: r.label, language: r.language, fileName: r.fileName }).then(function (l) {
        return getText(l.vttUrl).then(function (txt) {
          var cues = parseVtt(txt); if (!cues.length) throw 0;
          P.cues = cues; P.cueI = 0; P.lastCue = null; P.extLabel = (r.display || r.label) + " (downloaded)"; P.subSel = "ext"; P.subUserOff = false;
          try { avp.setSilentSubtitle(true); } catch (e) {}
        });
      });
    }
    function applyPrefs() { // restore this title's audio language and subtitle state
      var p = loadPref(); if (live || P.prefApplied || store.get("zende.tv.rememberTracks") === "0") return; P.prefApplied = true;
      var aud = tracksOf("AUDIO"), txt = tracksOf("TEXT"), i;
      if (p.audio != null && aud.length > 1) {
        var ai = -1; for (i = 0; i < aud.length; i++) if (p.audio.name && lname(tlang(aud[i])) === p.audio.name) { ai = i; break; }
        if (ai < 0 && p.audio.idx != null && aud[p.audio.idx]) ai = p.audio.idx;
        if (ai >= 0 && ai !== (P.audioSel || 0)) { try { avp.setSelectTrack("AUDIO", aud[ai].index); P.audioSel = ai; } catch (e) {} }
      }
      if (p.sub === "off") { try { avp.setSilentSubtitle(true); } catch (e) {} P.subSel = "off"; P.subUserOff = true; subEl.style.display = "none"; }
      else if (p.sub && p.sub.ext) { loadExtSub(p.sub.ext).then(refreshChips, function () {}); }
      else if (p.sub && p.sub.name != null) {
        var ti = -1; for (i = 0; i < txt.length; i++) if (p.sub.name && lname(tlang(txt[i])) === p.sub.name) { ti = i; break; }
        if (ti < 0 && p.sub.idx != null && txt[p.sub.idx]) ti = p.sub.idx;
        if (ti >= 0) { try { avp.setSilentSubtitle(false); avp.setSelectTrack("TEXT", txt[ti].index); P.subSel = txt[ti].index; P.subUserOff = false; } catch (e) {} }
      }
      refreshChips();
    }
    function getText(path) { return new Promise(function (ok, no) { var x = new XMLHttpRequest(); x.open("GET", abs(path), true); x.timeout = 20000; x.onload = function () { x.status >= 200 && x.status < 300 ? ok(x.responseText) : no({ status: x.status }); }; x.onerror = x.ontimeout = function () { no({ status: 0 }); }; x.send(); }); }
    function parseVtt(t) { // WebVTT -> [{s, e, t}] in ms
      var out = [], blocks = String(t).replace(/\r/g, "").split(/\n\n+/);
      function ms(v) { var p = v.replace(",", ".").split(":").map(parseFloat); while (p.length < 3) p.unshift(0); return Math.round(((p[0] * 60 + p[1]) * 60 + p[2]) * 1000); }
      blocks.forEach(function (b) { var ln = b.split("\n"), i = 0; while (i < ln.length && ln[i].indexOf("-->") < 0) i++; if (i >= ln.length) return; var m = /([\d:.,]+)\s*-->\s*([\d:.,]+)/.exec(ln[i]); if (!m) return; out.push({ s: ms(m[1]), e: ms(m[2]), t: ln.slice(i + 1).join("\n").replace(/<[^>]+>/g, "").trim() }); });
      return out.sort(function (a, b) { return a.s - b.s; });
    }
    function showCue(ms) {
      var c = P.cues, i = P.cueI || 0; if (!c || !c.length) return; if (ms < c[Math.min(i, c.length - 1)].s) i = 0; while (i < c.length && c[i].e < ms) i++; P.cueI = i;
      var txt = c[i] && ms >= c[i].s ? c[i].t : ""; if (txt === P.lastCue) return; P.lastCue = txt; subEl.textContent = txt; subEl.style.display = txt ? "block" : "none";
    }
    function syncTracks() { // AVPlay may already have picked an embedded subtitle/audio track on its own; mirror what is really selected
      try {
        (avp.getCurrentStreamInfo() || []).forEach(function (c) {
          if (c.type === "TEXT" && !P.subUserOff && P.subSel === "off") P.subSel = c.index;
          if (c.type === "AUDIO") { var a = tracksOf("AUDIO"); for (var i = 0; i < a.length; i++) if (a[i].index === c.index) P.audioSel = i; }
        });
      } catch (e) {}
    }
    function audioName() { var a = tracksOf("AUDIO"); if (!a.length) return "Default"; var i = P.audioSel || 0, sv = P.audioLabels || []; return (sv.length === a.length && sv[i] && sv[i].label) || tname(a[i], i, "Track", a); }
    function subName() {
      if (P.subSel === "off") return "Off"; if (P.subSel === "ext") return P.extLabel || "Downloaded";
      var t = tracksOf("TEXT").filter(function (x) { return x.index === P.subSel; })[0]; return t ? (lname(tlang(t)) || "On") : "On";
    }
    var qi = -1; queue.forEach(function (x, i) { if (x.url === ch.url) qi = i; });
    var ICO = { // simple filled glyphs, same visual weight as other TV apps
      play: '<path d="M8 5v14l11-7z"/>', pause: '<path d="M6 5h4v14H6zm8 0h4v14h-4z"/>',
      prev: '<path d="M6 6h2v12H6zm3.5 6 8.5 6V6z"/>', next: '<path d="M16 6h2v12h-2zM6 18l8.5-6L6 6z"/>',
      b10: '<path d="M12 5V1L7 6l5 5V7a6 6 0 1 1-6 6H4a8 8 0 1 0 8-8z"/><text x="12" y="16.5" font-size="7" text-anchor="middle" fill="currentColor" font-weight="700">10</text>',
      f10: '<path d="M12 5V1l5 5-5 5V7a6 6 0 1 0 6 6h2a8 8 0 1 1-8-8z"/><text x="12" y="16.5" font-size="7" text-anchor="middle" fill="currentColor" font-weight="700">10</text>',
      over: '<path d="M12 5V2L7 6.5 12 11V8a5 5 0 1 1-5 5H5a7 7 0 1 0 7-8z"/>',
      aud: '<path d="M3 9v6h4l5 4V5L7 9zm13.5 3a4.5 4.5 0 0 0-2.5-4v8a4.5 4.5 0 0 0 2.5-4z"/>',
      cc: '<path d="M19 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2zM11 11H9.5v-.5h-2v3h2V13H11v1a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1zm7 0h-1.5v-.5h-2v3h2V13H18v1a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1z"/>',
      list: '<path d="M4 6h16v2H4zm0 5h16v2H4zm0 5h10v2H4z"/>',
      cpu: '<path d="M9 2v2H7a2 2 0 0 0-2 2v2H3v2h2v4H3v2h2v2a2 2 0 0 0 2 2h2v2h2v-2h4v2h2v-2h2a2 2 0 0 0 2-2v-2h2v-2h-2v-4h2V8h-2V6a2 2 0 0 0-2-2h-2V2h-2v2h-4V2zM7 6h10v12H7z"/>',
      more: '<path d="M6 10a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm6 0a2 2 0 1 0 0 4 2 2 0 0 0 0-4zm6 0a2 2 0 1 0 0 4 2 2 0 0 0 0-4z"/>',
      info: '<path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm1 15h-2v-6h2zm0-8h-2V7h2z"/>',
    };
    function ico(k) { return '<svg viewBox="0 0 24 24" width="40" height="40" fill="currentColor">' + ICO[k] + "</svg>"; }
    function isPaused() { try { return avp.getState() === "PAUSED"; } catch (e) { return false; } }
    function modeName(m) { return m === "remux" ? "Remux" : m ? "Full convert" : "Direct"; }
    function C(id, icon, label, act) { return { id: id, icon: function () { return icon(); }, text: function () { return ""; }, label: label, act: act }; }
    var CTL = [ // focusable control bar (Down from the video). Left: transport (play is the primary action). Right: episodes, audio, subtitles, More. Icon-only; the focused one is named in the caption below
      qi > 0 && C("prev", function () { return ico("prev"); }, function () { return "Previous episode"; }, function () { goEpisode(-1); }),
      C("b10", function () { return ico("b10"); }, function () { return "Back 10 seconds"; }, function () { step(-10000); }),
      C("pp", function () { return ico(isPaused() ? "play" : "pause"); }, function () { return isPaused() ? "Play" : "Pause"; }, function () { togglePlay(); }),
      C("f10", function () { return ico("f10"); }, function () { return "Forward 10 seconds"; }, function () { step(10000); }),
      qi >= 0 && qi < queue.length - 1 && C("next", function () { return ico("next"); }, function () { return "Next episode"; }, function () { goEpisode(1); }),
      qi >= 0 && C("eps", function () { return ico("list"); }, function () { return "Episodes"; }, function () { openEpisodes(); }),
      C("aud", function () { return ico("aud"); }, function () { return "Audio  \u00b7  " + audioName(); }, function () { openTracks("audio"); }),
      C("sub", function () { return ico("cc"); }, function () { return "Subtitles  \u00b7  " + subName(); }, function () { openTracks("sub"); }),
      C("more", function () { return ico("more"); }, function () { return "More"; }, function () { openMore(); }),
    ].filter(Boolean);
    if (live) CTL = CTL.filter(function (c) { return c.id === "pp" || c.id === "aud" || c.id === "more"; });
    function openMore() { // rarely-used actions live here so the bar stays short
      var rows = [], idx = 0, panel = el("div", "tpanel");
      if (!live) rows.push({ label: "Start over", act: function () { P.pending = 0; commitSeek(); toast("Starting over"); } });
      rows.push({ label: "Info", act: function () { showInfo(); } });
      rows.push({ label: store.get("zende.tv.fill") === "1" ? "Screen: Fill (cropped)  \u203a  show full picture" : "Screen: Fit  \u203a  fill the screen", act: function () { store.set("zende.tv.fill", store.get("zende.tv.fill") === "1" ? "0" : "1"); P.fillOk = false; applyFill(); toast(store.get("zende.tv.fill") === "1" ? "Fill screen" : "Fit to screen"); } });
      rows.push({ label: P.diag ? "Hide playback stats" : "Show playback stats", act: function () { P.diag = !P.diag; paintDiag(); } });
      if (!live) rows.push({ label: "Playback mode: " + modeName(P.compat) + "   \u203a   try " + modeName(!P.compat ? "remux" : P.compat === "remux" ? "on" : false), hint: "Use if it stutters or shows no picture", act: function () { switchCompat(); } });
      s.appendChild(panel);
      function close() { panel.parentNode && panel.parentNode.removeChild(panel); screen = playScreen; showOsd(); }
      function build() {
        panel.innerHTML = ""; panel.appendChild(el("h3", null, "More"));
        rows.forEach(function (r, i) { var n = el("div", "trow" + (i === idx ? " focus" : ""), r.label); panel.appendChild(n); });
        if (rows[idx].hint) panel.appendChild(el("p", "mut", rows[idx].hint));
      }
      build();
      screen = {
        onKey: function (e) {
          var k = e.keyCode, d = k === KEY.D ? 1 : k === KEY.U ? -1 : 0;
          if (d) { idx = Math.max(0, Math.min(rows.length - 1, idx + d)); build(); return true; }
          if (k === KEY.OK) { var r = rows[idx]; close(); r.act(); return true; }
          return k === KEY.L || k === KEY.R;
        },
        onBack: close,
      };
    }
    CTL.forEach(function (c) { c.node = el("span", "ctl"); ctl.appendChild(c.node); });
    CTL.some(function (c) { if (c.id === "eps" || c.id === "aud") { c.node.style.marginLeft = "auto"; return true; } }); // right-hand group
    function refreshChips() {
      if (!P) return; syncTracks();
      hint.textContent = P.ctlFocus >= 0 && CTL[P.ctlFocus] ? CTL[P.ctlFocus].label() : HINT0;
      CTL.forEach(function (c, i) {
        var ic = c.icon(), tx = c.text(), key = ic + "|" + tx;
        if (c._k !== key) { c._k = key; c.node.innerHTML = ic; if (tx) c.node.appendChild(el("span", null, tx)); }
        c.node.className = "ctl round" + (c.id === "pp" ? " main" : "") + (P.ctlFocus === i ? " focus" : "");
      });
    }
    pv.appendChild(pvImg);
    function pvUpdate(seeking, at, pc) { // seek preview: frame every 5 s made by the server while playback is idle (conversion modes only); stays hidden until it exists
      var idx = Math.floor(at / 5000), th = P.th || (P.th = {}), e = th[idx];
      if (!seeking || !P.compat || !P.id) { pv.style.display = "none"; return; }
      pv.style.left = Math.min(90, Math.max(10, pc)) + "%";
      if (e && e.u) { pvImg.src = e.u; pv.style.display = "block"; }
      else if (pvImg.src && !e) pv.style.display = "block";
      if (e && (e.u || e.loading || Date.now() - e.t < 15000)) return;
      th[idx] = e = { loading: true, t: Date.now() };
      var x = new XMLHttpRequest(), pid = P.id; x.open("GET", abs("api/stream/transcode/" + pid + "-t" + ("0000" + idx).slice(-5) + ".jpg"), true); x.responseType = "blob";
      var tk = store.get("zende.tv.access"); if (tk) x.setRequestHeader("Authorization", "Bearer " + tk);
      x.onload = function () { e.loading = false; e.t = Date.now(); if (x.status === 200 && P && P.id === pid) { e.u = URL.createObjectURL(x.response); updateBar(); } };
      x.onerror = function () { e.loading = false; e.t = Date.now(); }; x.send();
    }
    function updateBar() { // scrubber: fill, knob, a time bubble that rides above the knob while seeking, elapsed / remaining under the bar
      var d = P.dur || 0, at = P.pending != null ? P.pending : (P.cur || 0), pc = d ? Math.min(100, Math.max(0, 100 * at / d)) : 0, seeking = P.pending != null;
      fill.style.width = pc + "%"; bubble.style.left = Math.min(96, Math.max(4, pc)) + "%";
      tEl.textContent = fmt(at); tRem.textContent = d ? "\u2212" + fmt(d - at) : "";
      track.classList.toggle("seeking", seeking);
      if (seeking) { var sec = Math.abs(P.seekAcc || 0) / 1000, dl = P.seekAcc ? (P.seekAcc < 0 ? "\u2212" : "+") + (sec >= 60 ? Math.floor(sec / 60) + "m" + (sec % 60 ? " " + sec % 60 + "s" : "") : sec + "s") : ""; bubble.textContent = fmt(at); if (dl) bubble.appendChild(el("small", null, dl)); }
      pvUpdate(seeking, at, pc);
    }
    function togglePlay() { try { var st = avp.getState(); if (st === "PLAYING") { avp.pause(); savePos(); pauseBadge.style.display = "flex"; } else { avp.play(); pauseBadge.style.display = "none"; } } catch (x) {} showOsd(); }
    function paintDiag() { // stats panel (Controls > Stats): what the player is doing right now, to tell network, TV and server apart
      if (!P || !P.diag) { diagEl.style.display = "none"; return; }
      var v = {}; try { (avp.getCurrentStreamInfo() || []).forEach(function (t) { if (t.type === "VIDEO") { try { v = JSON.parse(t.extra_info); } catch (e) {} } }); } catch (e) {}
      var mode = P.compat === "remux" ? "Remux (video copied)" : P.compat ? "Full convert (H.264)" : "Direct play", br = parseInt(v.Bit_rate || v.bit_rate || v.bitrate, 10);
      var stall = (P.stallMs || 0) + (P.stallAt ? Date.now() - P.stallAt : 0);
      diagEl.textContent = ""; [["Mode", mode], ["Video", (v.Width && v.Height ? v.Width + "\u00d7" + v.Height : "?") + (br ? "  " + (br / 1e6).toFixed(1) + " Mbps" : "") + (v.fourCC ? "  " + v.fourCC : "")], ["Start-up", P.startupMs ? (P.startupMs / 1000).toFixed(1) + " s" : "\u2026"], ["Stalls", (P.stalls || 0) + "  (" + (stall / 1000).toFixed(1) + " s)"], ["Position", fmt(P.cur || 0) + " / " + fmt(P.dur || 0)]].forEach(function (r) { diagEl.appendChild(el("div", null, r[0] + ": " + r[1])); });
      diagEl.style.display = "block";
    }
    function upNext() { // last 30 s of an episode: "Next episode" card (OK plays it now); 90 s out, get the next one's session (and conversion) ready
      if (!P || live || qi < 0 || qi >= queue.length - 1 || !P.dur || !P.cur) { P && (P.upNext = false); nextEl.style.display = "none"; return; }
      var left = P.dur - P.cur, n = queue[qi + 1];
      if (left < 90000 && !warm[n.url] && !P.warmed) {
        P.warmed = true; var pf = loadPref(); warm[n.url] = req("POST", "api/stream/session", sessBody(n));
        warm[n.url].then(function (r) { if (!pf.compat || !r || !r.id) return; var m = pf.compat === "remux" ? "remux" : true;
          req("PATCH", "api/stream/session/" + r.id, { selectedAudioIndex: 0 }).then(function () { return fetchSession(r.id, m); }).then(function (d) { var pu = abs(d.playbackUrl); ping(pu); ping(pu.replace(/\.m3u8.*$/, "-000000.ts"), true); }); }, function () {});
      }
      P.upNext = left < 30000 && left > 0 && !P.skipTo; nextEl.textContent = "Next episode  \u2022  OK"; nextEl.style.display = P.upNext ? "block" : "none";
    }
    function zapTo(c) { var n = {}; for (var k in c) n[k] = c[k]; stop(false); play(n); }
    function zapStep(d) { loadZap().then(function (l) { if (!l.length || !P || P.closed) return; var i = -1; l.forEach(function (x, j) { if (x.url === ch.url) i = j; }); zapTo(l[(i + d + l.length) % l.length]); }); }
    function zapDigit(dg) { // type a channel number (position in your favourites); 0 alone = previous channel
      P.num = (P.num || "") + dg; numEl.textContent = P.num; numEl.style.display = "block"; clearTimeout(P.numT);
      P.numT = setTimeout(function () { var n = parseInt(P.num, 10); P.num = ""; numEl.style.display = "none"; if (!n) return zap.last ? zapTo(zap.last) : toast("No previous channel"); loadZap().then(function (l) { if (!P || P.closed) return; if (l[n - 1]) zapTo(l[n - 1]); else toast("No channel " + n + " in your favourites"); }); }, 1800);
    }
    function startEp(n) { var c = {}; for (var k in n) c[k] = n[k]; c.noResume = true; stop(false); play(c); }
    function goEpisode(d) { var n = queue[qi + d]; if (n) startEp(n); }
    function openEpisodes() { // season switcher (Left/Right) over a vertical episode list (Up/Down), like the website
      var cur = queue[qi], seasons = [], bySea = {};
      queue.forEach(function (x) { var n = x.meta.season; if (!bySea[n]) { bySea[n] = []; seasons.push(n); } bySea[n].push(x); }); seasons.sort(function (a, b) { return a - b; });
      var si = Math.max(0, seasons.indexOf(cur.meta.season)), idx = Math.max(0, bySea[seasons[si]].indexOf(cur)), panel = el("div", "tpanel ep"); s.appendChild(panel);
      function close() { panel.parentNode && panel.parentNode.removeChild(panel); screen = playScreen; showOsd(); }
      function build() {
        panel.innerHTML = ""; var hd = el("div", "seasonbar"); hd.appendChild(el("span", "arr" + (si > 0 ? "" : " off"), "\u2039")); hd.appendChild(el("span", "sname", "Season " + seasons[si])); hd.appendChild(el("span", "arr" + (si < seasons.length - 1 ? "" : " off"), "\u203A")); panel.appendChild(hd);
        var list = el("div", "eplist"), fnode = null;
        bySea[seasons[si]].forEach(function (x, i) {
          var n = el("div", "trow ep" + (x === cur ? " on" : "") + (i === idx ? " focus" : "")), run = x.meta.durationSeconds ? Math.round(x.meta.durationSeconds / 60) + " min" : "";
          n.appendChild(el("b", null, (x === cur ? "\u25B6" : x.meta.episodeNum))); n.appendChild(el("span", null, x.homeMetadata.title || x.name)); if (run) n.appendChild(el("small", null, run)); list.appendChild(n); if (i === idx) fnode = n;
        });
        panel.appendChild(list); if (fnode) list.scrollTop = Math.max(0, fnode.offsetTop - 330);
      }
      build();
      screen = {
        onKey: function (e) {
          var k = e.keyCode, n = bySea[seasons[si]].length;
          if (k === KEY.L && si > 0) { si--; idx = 0; build(); return true; }
          if (k === KEY.R && si < seasons.length - 1) { si++; idx = 0; build(); return true; }
          if (k === KEY.D && idx < n - 1) { idx++; build(); return true; }
          if (k === KEY.U && idx > 0) { idx--; build(); return true; }
          if (k === KEY.OK) { var x = bySea[seasons[si]][idx]; close(); if (x !== cur) startEp(x); return true; }
          return k === KEY.L || k === KEY.R || k === KEY.U || k === KEY.D;
        },
        onBack: close,
      };
    }
    function showInfo() { // live: a 6-hour programme timeline. movies & episodes: poster, ratings, summary, cast. technical details as small chips.
      var panel = el("div", "tpanel info"), body = el("div", "ibody"); panel.appendChild(body); s.appendChild(panel);
      function close() { panel.parentNode && panel.parentNode.removeChild(panel); screen = playScreen; }
      screen = { onKey: function (e) { if (e.keyCode === KEY.D || e.keyCode === KEY.U) { body.scrollTop += e.keyCode === KEY.D ? 320 : -320; return true; } close(); return true; }, onBack: close };
      function techChips() {
        var row = el("div", "itechrow"), any = false;
        function chip(t) { if (t) { any = true; row.appendChild(el("span", "itc", t)); } }
        try { (avp.getCurrentStreamInfo() || []).forEach(function (c) {
          var x = {}; try { x = JSON.parse(c.extra_info); } catch (e) {}
          if (c.type === "VIDEO") { chip(x.Width && x.Height ? x.Width + "\u00D7" + x.Height : ""); chip(x.fourCC || x.codec_fourcc || x.Codec || ""); }
          else if (c.type === "AUDIO") { chip(x.language ? lname(x.language) : ""); chip(x.codec_fourcc || x.fourCC || x.Codec || ""); chip(x.channel ? x.channel + " ch" : (x.Channels ? x.Channels + " ch" : "")); }
          if (x.Bit_rate || x.bit_rate || x.bitrate) { var br = parseInt(x.Bit_rate || x.bit_rate || x.bitrate, 10); if (br > 1000) chip(Math.round(br / 100000) / 10 + " Mbps"); }
        }); } catch (e) {}
        if (!live && P.dur) chip(fmt(P.dur)); if (live) chip("Live");
        return any ? row : null;
      }
      if (live) {
        var head = el("div", "ihead live"), logo = el("div", "ilogo"), meta = el("div", "imeta");
        if (ch.tvgLogo) logo.style.backgroundImage = "url('" + ch.tvgLogo.replace(/'/g, "%27") + "')"; else logo.textContent = (ch.name || "?").charAt(0);
        var ttl2 = el("div", "ititle", cleanName(ch.name)), badge = el("span", "livebadge", "LIVE"); ttl2.appendChild(badge); meta.appendChild(ttl2); meta.appendChild(el("div", "mut", "On this channel \u2022 next 6 hours")); head.appendChild(logo); head.appendChild(meta); body.appendChild(head);
        var tl = el("div", "itimeline"); tl.appendChild(el("p", "mut", "Loading guide\u2026")); body.appendChild(tl);
        var paintLive = function (progs) {
          if (!panel.parentNode) return; tl.innerHTML = ""; var now = Date.now(), lim = now + 6 * 3600000;
          var list = (progs || []).filter(function (p) { return p.stopMs > now && p.startMs < lim; }).slice(0, 12);
          if (!list.length) { tl.appendChild(el("p", "mut", "No programme information for this channel.")); }
          list.forEach(function (p) {
            var cur = p.startMs <= now, row = el("div", "iprog" + (cur ? " now" : "")), tm = el("div", "itime"), bx = el("div", "ibox");
            tm.appendChild(el("b", null, clockText(p.startMs))); tm.appendChild(el("small", null, "\u2013 " + clockText(p.stopMs)));
            bx.appendChild(el("div", "itl", p.title));
            var mins = Math.round((cur ? p.stopMs - now : p.startMs - now) / 60000), rel = mins >= 60 ? Math.floor(mins / 60) + "h " + (mins % 60 ? mins % 60 + "m" : "") : mins + " min";
            bx.appendChild(el("div", "irel", cur ? "ON NOW  \u2022  " + rel + " left" : "In " + rel));
            if (cur) { var bar = el("div", "gbar"), f = el("i"); f.style.width = Math.min(100, Math.max(0, 100 * (now - p.startMs) / Math.max(1, p.stopMs - p.startMs))) + "%"; bar.appendChild(f); bx.appendChild(bar); }
            if (p.description) bx.appendChild(el("p", "idesc", p.description));
            row.appendChild(tm); row.appendChild(bx); tl.appendChild(row);
          });
          var tc = techChips(); if (tc) body.appendChild(tc);
        };
        var viaChannel = function () { return req("POST", "api/epg/channel", { providerId: ch.providerId, tvgId: ch.tvgId, url: ch.url }).then(function (r) { return [r && r.current, r && r.next].filter(Boolean); }, function () { return []; }); };
        (ch.tvgId ? req("POST", "api/epg/guide", { detailId: ch.tvgId, detailProviderId: ch.providerId, query: "", limit: 1 }).then(function (r) { var p = r && r.results && r.results[0] && r.results[0].programmes; return p && p.length ? p : viaChannel(); }, viaChannel) : viaChannel()).then(paintLive);
      } else {
        var pm = pbMeta(ch), hm = ch.homeMetadata || {}, ep = pm.contentKind === "episode" || pm.episodeNum;
        var paintVod = function (md) {
          body.innerHTML = ""; md = md || {};
          var head = el("div", "ihead"), poster = md.posterUrl || art(ch, false), pst = el("div", "iposter"), meta = el("div", "imeta");
          if (poster) pst.style.backgroundImage = "url('" + sized(poster, 342).replace(/'/g, "%27") + "')"; else pst.style.display = "none";
          meta.appendChild(el("div", "ititle", heroTitle(ch) || cleanName(ch.name)));
          var line = ep ? featureMeta(ch) : ([md.year || hm.year, md.contentRating, md.runtimeMinutes ? md.runtimeMinutes + " min" : ""].filter(Boolean).join("  \u2022  ") || featureMeta(ch)); if (line) meta.appendChild(el("div", "mut", line));
          if ((md.scores || []).length) { var sc = el("div", "scores"); md.scores.forEach(function (x) { sc.appendChild(scoreBadge(x)); }); meta.appendChild(sc); }
          if ((md.genres || []).length) { var gr = el("div", "scores"); md.genres.slice(0, 4).forEach(function (g) { gr.appendChild(el("span", "score gen", g)); }); meta.appendChild(gr); }
          head.appendChild(pst); head.appendChild(meta); body.appendChild(head);
          function card(title, text) { var c = el("div", "icard"); c.appendChild(el("div", "ict", title)); c.appendChild(el("p", "idesc long", text)); body.appendChild(c); }
          if (ep && hm.overview) card(tidy(hm.title || "This episode"), hm.overview);
          card(ep ? "About the series" : "Summary", md.overview || (!ep && hm.overview) || featureText(ch));
          var cast = (md.cast || []).slice(0, 8);
          if (cast.length) {
            var cc = el("div", "icard"), cr = el("div", "castrow"); cc.appendChild(el("div", "ict", "Cast"));
            cast.forEach(function (c) { var p = el("div", "person"), av = el("div", "pavatar", c.profileUrl ? "" : (c.name || "?").charAt(0)); if (c.profileUrl) av.style.backgroundImage = "url('" + sized(c.profileUrl, 185).replace(/'/g, "%27") + "')"; p.appendChild(av); p.appendChild(el("div", "pn", c.name)); if (c.character) p.appendChild(el("div", "pc", c.character)); cr.appendChild(p); });
            cc.appendChild(cr); body.appendChild(cc);
          }
          var tc = techChips(); if (tc) { body.appendChild(el("div", "ict small", "Stream")); body.appendChild(tc); }
        };
        paintVod(null);
        fetchHero(ch).then(function (md) { if (md && panel.parentNode) paintVod(md); });
      }
    }
    function savePos() { if (!live && P && P.id && P.cur > 5000) req("POST", "api/user/playback-position", { sessionId: P.id, positionSeconds: P.cur / 1000 }).catch(function () {}); }
    function commitSeek() { var t = P.pending; P.pending = null; if (t == null) return; P.lastTarget = t; P.lastTargetAt = Date.now(); dbg("seek ->", t, "from", P.cur); spin.style.display = "block"; try { avp.seekTo(t, function () { P.cur = t; spin.style.display = "none"; }, function () { spin.style.display = "none"; }); } catch (e) { spin.style.display = "none"; } }
    function step(deltaMs) { // debounce: accumulate remote presses, one seek after the user stops; hold/keep tapping to go faster
      var dir = deltaMs < 0 ? -1 : 1, mag = Math.abs(deltaMs), now = Date.now();
      P.run = (P.runDir === dir && now - (P.lastPress || 0) < 1500 ? (P.run || 0) + 1 : 1); P.runDir = dir; P.lastPress = now;
      if (mag < 60000) mag = P.run > 12 ? 60000 : P.run > 5 ? 30000 : 10000;
      // the player's position lags a just-issued seek, so keep counting from the last target instead of P.cur
      var base = P.pending != null ? P.pending : (P.lastTarget != null && now - P.lastTargetAt < 3000 ? P.lastTarget : (P.cur || 0));
      if (P.seekAcc == null) P.seekAcc = 0; P.seekAcc += dir * mag;
      P.pending = Math.min(Math.max(0, base + dir * mag), Math.max(0, P.dur - 2000)); showOsd(); updateBar();
      clearTimeout(P.seekT); P.seekT = setTimeout(function () { commitSeek(); P.seekAcc = null; updateBar(); }, 1100);
    }
    function cycleAudio() { // Up on the remote: next audio track (language shown in a toast)
      try {
        var tr = avp.getTotalTrackInfo().filter(function (t) { return t.type === "AUDIO"; });
        if (tr.length < 2) return toast("Only one audio track");
        syncTracks(); P.audioIdx = ((P.audioSel || 0) + 1) % tr.length;
        var t = tr[P.audioIdx], lang = ""; try { lang = JSON.parse(t.extra_info).language || ""; } catch (e) {}
        avp.setSelectTrack("AUDIO", t.index); P.audioSel = P.audioIdx; toast("Audio: " + (lang || "Track " + (P.audioIdx + 1)));
      } catch (e) { toast("Audio switch unavailable"); }
    }

    function restartAt() { // reopen at the current position (needed to attach an external subtitle file)
      var at = Math.max(P.cur || 0, P.pending || 0);
      try { avp.stop(); avp.close(); } catch (e) {}
      P.target = at > 10000 ? at : 0; P.seeking = false; P.seekTries = 0; spin.style.display = "block";
      openAt(P.url, at);
    }
    function openTracks(mode) { // separate pickers like other TV apps: "audio" lists audio tracks, "sub" lists subtitles + online search
      if (!P.prepared) return toast("Still loading\u2026"); // track list only exists once the stream is prepared
      syncTracks();
      var aud = tracksOf("AUDIO"), txt = tracksOf("TEXT"), m = {}, k0; for (k0 in (P.meta || {})) m[k0] = P.meta[k0]; for (k0 in (meta || {})) m[k0] = meta[k0]; var isEp = m.contentKind === "episode", sOver = null, eOver = null;
      var rows = [], idx = 0, found = P.subFound || null, matches = null, busy = "", msg = "";
      var panel = el("div", "tpanel"); s.appendChild(panel);
      var qin = el("input"); qin.placeholder = "Search by movie or show title"; function p2(n) { n = parseInt(n, 10); return (n < 10 ? "0" : "") + n; }
      qin.value = isEp ? ((m.seriesTitle || cleanName(m.displayTitle || m.title || "")) + (m.season ? " S" + p2(m.season) + " E" + p2(m.episodeNum) : "")) : cleanName(m.displayTitle || m.title || ""); qin.className = "tq";
      function close() { try { qin.blur(); } catch (e) {} panel.parentNode && panel.parentNode.removeChild(panel); screen = playScreen; showOsd(); }
      function idParams(extra) {
        var l = (navigator.language || "en").slice(0, 2), q = "languages=" + (l === "en" ? "en" : l + ",en") + "&type=" + (isEp || sOver ? "episode" : "movie") + extra;
        var se = sOver || m.season, ep = eOver || m.episodeNum; if ((isEp || sOver) && se) q += "&season=" + parseInt(se, 10) + "&episode=" + parseInt(ep, 10);
        return q;
      }
      function searchSubs(extra) {
        busy = "Searching subtitles\u2026"; msg = ""; matches = null; build();
        req("GET", "api/subtitles/search?" + idParams(extra)).then(function (r) {
          found = (r.results || []).slice(0, 10); P.subFound = found.length ? found : null; busy = ""; if (!found.length) msg = r.error || "No subtitles found for this title"; build();
        }, function () { busy = ""; msg = "Subtitle search failed"; build(); });
      }
      function searchTitle() {
        var q = qin.value.trim(); if (!q) return;
        var sx = /\bS(\d{1,2})\s*E(\d{1,3})\b/i.exec(q) || /\b(\d{1,2})x(\d{1,3})\b/i.exec(q); // "Ted Lasso S01 E12": season/episode narrow the subtitle search
        sOver = sx ? sx[1] : null; eOver = sx ? sx[2] : null; if (sx) q = q.replace(sx[0], "").replace(/\s+/g, " ").trim();
        busy = "Searching titles\u2026"; msg = ""; found = null; build();
        req("GET", "api/subtitles/tmdb-search?query=" + encodeURIComponent(q) + (sOver || isEp ? "&type=tv" : "")).then(function (r) {
          matches = (r.results || []).slice(0, 8); busy = ""; if (!matches.length) msg = "No titles found. Try another name"; build();
        }, function (e) { busy = ""; msg = e.status === 503 ? "Title search needs a TMDB key (Settings \u2192 Integrations)" : "Title search failed"; build(); });
      }
      function loadExternal(r) { // AVPlay is picky about external subtitle files, so we fetch the cues and draw them ourselves
        toast("Loading subtitles\u2026");
        var ext = { url: r.url, label: r.languageName + " " + r.release, language: r.language, fileName: r.release, display: r.languageName };
        loadExtSub(ext).then(function () { savePref({ sub: { ext: ext } }); close(); toast("Subtitles on: " + r.languageName); }, function (e) { toast(e && e.status === 503 ? "Subtitle service needs its API key (Settings \u2192 Integrations)" : "Could not load that subtitle"); });
      }
      function build() {
        rows = [];
        if (mode === "audio") {
          rows.push({ head: "Audio" });
          if (aud.length) aud.forEach(function (t, i) { var sv = P.audioLabels || []; rows.push({ label: (sv.length === aud.length && sv[i] && sv[i].label) || tname(t, i, "Audio", aud), on: P.audioSel === i, act: function () { try { avp.setSelectTrack("AUDIO", t.index); P.audioSel = i; savePref({ audio: { name: lname(tlang(t)), idx: i } }); } catch (e) { toast("Audio switch unavailable"); } } }); });
          else rows.push({ label: "Only one audio track", dim: true });
        } else {
          rows.push({ head: "Subtitles" });
          rows.push({ label: "Off", on: P.subSel === "off", act: function () { try { avp.setSilentSubtitle(true); } catch (e) {} P.subSel = "off"; P.subUserOff = true; subEl.style.display = "none"; P.lastCue = null; savePref({ sub: "off" }); } });
          if (txt.length) rows.push({ head: "Embedded" });
          txt.forEach(function (t, i) { rows.push({ label: tname(t, i, "Subtitle", txt), on: P.subSel === t.index, act: function () { try { avp.setSilentSubtitle(false); avp.setSelectTrack("TEXT", t.index); P.subSel = t.index; P.subUserOff = false; subEl.style.display = "none"; P.lastCue = null; savePref({ sub: { name: lname(tlang(t)), idx: i } }); } catch (e) { toast("Subtitle switch unavailable"); } } }); });
          if (P.cues) { rows.push({ head: "Downloaded" }); rows.push({ label: P.extLabel || "Downloaded subtitles", on: P.subSel === "ext", act: function () { P.subSel = "ext"; P.subUserOff = false; P.lastCue = null; try { avp.setSilentSubtitle(true); } catch (e) {} } }); }
          rows.push({ head: "Online subtitles" });
          if (busy) rows.push({ label: busy, dim: true });
          else if (matches) matches.forEach(function (x) { rows.push({ label: x.title + (x.year ? " (" + x.year + ")" : "") + (x.mediaType === "tv" ? "  \u2022  series" : ""), act: function () { searchSubs("&tmdbId=" + encodeURIComponent(x.tmdbId)); }, keep: true }); });
          else if (found) found.forEach(function (r) { rows.push({ label: r.languageName + " \u2022 " + r.release, act: function () { loadExternal(r); } }); });
          else if (msg) rows.push({ label: msg, dim: true });
          rows.push({ input: true });
        }
        if (!rows[idx] || rows[idx].head || rows[idx].dim) idx = Math.max(0, rows.findIndex(function (r) { return !r.head && !r.dim; }));
        panel.innerHTML = ""; panel.appendChild(el("h3", null, mode === "audio" ? "Audio" : "Subtitles")); var fnode = null;
        rows.forEach(function (r, i) {
          var n = el("div", r.head ? "thead" : "trow" + (r.on ? " on" : "") + (r.dim ? " dim" : "") + (i === idx ? " focus" : ""), r.head ? r.head : r.input ? "" : ((r.on ? "\u2713  " : "") + r.label));
          if (r.input) n.appendChild(qin); panel.appendChild(n); if (i === idx) fnode = n;
        });
        if (fnode) panel.scrollTop = Math.max(0, fnode.offsetTop - 420);
      }
      qin.addEventListener("keydown", function (e) { if (e.keyCode === KEY.OK || e.keyCode === 65376 || e.keyCode === 65385) { e.preventDefault(); qin.blur(); searchTitle(); } });
      build();
      if (mode === "sub" && !found && (m.tmdbId || m.imdbId)) searchSubs(m.tmdbId ? "&tmdbId=" + encodeURIComponent(m.tmdbId) : "&imdbId=" + encodeURIComponent(m.imdbId)); // title already known: look for matches right away
      screen = {
        onKey: function (e) {
          var k = e.keyCode, d = k === KEY.D ? 1 : k === KEY.U ? -1 : 0;
          if (document.activeElement === qin && !d) return false; // typing
          if (d) { try { qin.blur(); } catch (x) {} var i = idx + d; while (rows[i] && (rows[i].head || rows[i].dim)) i += d; if (rows[i]) { idx = i; build(); } return true; }
          if (k === KEY.OK) { var r = rows[idx]; if (r && r.input) { qin.focus(); return true; } if (r && r.act) { r.act(); if (r.keep) return true; build(); } return true; }
          if (k === KEY.L || k === KEY.R) return true;
          return false;
        },
        onBack: close,
      };
    }
    function stop(back) {
      if (!P || P.closed) return; savePos(); P.closed = true;
      [P.osdT, P.seekT, P.numT].forEach(clearTimeout); [P.saveT, P.tickT].forEach(clearInterval);
      try { avp.stop(); avp.close(); } catch (e) {}
      $av.style.display = "none"; document.documentElement.classList.remove("playing"); document.body.classList.remove("playing"); P = null; if (back) home();
    }
    var playScreen = screen = {
      onKey: function (e) {
        var k = e.keyCode;
        if (P.ctlFocus >= 0) { // control bar has focus
          if (k === KEY.L) { P.ctlFocus = Math.max(0, P.ctlFocus - 1); showOsd(); return true; }
          if (k === KEY.R) { P.ctlFocus = Math.min(CTL.length - 1, P.ctlFocus + 1); showOsd(); return true; }
          if (k === KEY.U) { P.ctlFocus = -1; showOsd(); return true; }
          if (k === KEY.OK) { CTL[P.ctlFocus].act(); refreshChips(); return true; }
          if (k === KEY.STOP) { stop(true); return true; }
        }
        if (k === KEY.OK && P.upNext) { goEpisode(1); return true; }
        if (live && ((k >= 48 && k <= 57) || (k >= 96 && k <= 105))) { zapDigit(String(k >= 96 ? k - 96 : k - 48)); return true; }
        if (live && (k === 427 || k === 428)) { zapStep(k === 427 ? 1 : -1); return true; }
        if (live && k === 10190) { if (zap.last) zapTo(zap.last); else toast("No previous channel"); return true; }
        if (k === KEY.OK && P.skipTo) { var to = P.skipTo; P.skipTo = 0; skipBtn.style.display = "none"; spin.style.display = "block"; try { avp.seekTo(to, function () { P.cur = to; spin.style.display = "none"; }, function () { spin.style.display = "none"; }); } catch (x) { spin.style.display = "none"; } return true; }
        if (k === KEY.OK || k === KEY.PP || k === KEY.PLAY || k === KEY.PAUSE) { togglePlay(); return true; }
        if (live && (k === KEY.R || k === KEY.L || k === KEY.FF || k === KEY.RW)) { showOsd(); return true; }
        if (k === KEY.R || k === KEY.FF) { step(k === KEY.FF ? 60000 : 10000); return true; }
        if (k === KEY.L || k === KEY.RW) { step(k === KEY.RW ? -60000 : -10000); return true; }
        if (k === KEY.D) { P.ctlFocus = Math.max(0, CTL.map(function (c) { return c.id; }).indexOf("pp")); showOsd(); return true; }
        if (k === KEY.U) { showOsd(); return true; }
        if (k === 427 && qi >= 0 && qi < queue.length - 1) { goEpisode(1); return true; } // CH+ / CH-
        if (k === 428 && qi > 0) { goEpisode(-1); return true; }
        if (k === KEY.STOP) { stop(true); return true; }
        return false;
      },
      onBack: function () { if (P.ctlFocus >= 0) { P.ctlFocus = -1; showOsd(); } else stop(true); },
    };
    showOsd();
  }

  function askExit() { confirmModal("Exit Zende?", "The app will close.", "Exit", exitApp, screen); }
  function exitApp() { try { window.tizen.application.getCurrentApplication().exit(); } catch (e) { window.close(); } }

  function boot() {
    if (!server) return setup();
    if (!store.get("zende.tv.access") && !store.get("zende.tv.refresh")) return login();
    home();
  }

  document.addEventListener("keydown", function (e) {
    if (e.keyCode === KEY.BACK) { e.preventDefault(); if (screen && screen.onBack) screen.onBack(); return; }
    if (screen && screen.onKey(e)) e.preventDefault();
  });
  try { var keys = ["MediaPlay", "MediaPause", "MediaPlayPause", "MediaStop", "MediaFastForward", "MediaRewind"]; keys.forEach(function (k) { window.tizen.tvinputdevice.registerKey(k); }); } catch (e) {}
  boot();
})();
