/* Vitrine v8 (formerly Marquee) — Apple TV+ Minimal (Cinema Glass) theme & TV navigation for Jellyfin:
   featured hero trailer banner, hover/focus previews, details trailers, ambient TV backdrops, Option A Cinema Glass Web OSD, header links, theme songs on by default,
   Reels (full-screen trailer feed that learns each user's taste). */
(function () {
  'use strict';
  if (window.__marquee) return;
  window.__marquee = true;

  var CFG = {
    heroCount: 6,
    heroTrailerDelay: 2500,
    heroSlideNoTrailer: 9000,
    heroTrailerMax: 90000,
    previewDelay: 650,
    previewTrailerDelay: 900,
    detailTrailerDelay: 3000,
    trailersOnTouch: true,
    themeSongsDefault: true,
    tvPreviewDelay: 1500,
    tvYoutubeTrailers: false,
    tvPreviewTrailers: true,
    tvHeroTrailerDelay: 3500,
    tvDetailTrailerDelay: 3500,
    tvBackdrops: true,
    tvBackdropsDefault: true,
    tvBackdropDelay: 220,
    reels: {
      personalise: true,
      wildcard: 0.25,
      halfLifeDays: 60,
      quickSkip: 4000,
      startDelay: 420,
      signals: { play: 3, list: 1.5, info: 1, complete: 0.4, skip: -0.4 }
    }
  };

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };
  var api = function () { return window.ApiClient; };
  var uid = function () { try { return api() && api().getCurrentUserId(); } catch (e) { return null; } };
  /* A finger, not a mouse. Some desktops (remote sessions, virtual machines) report "no hover" with no touch screen at all. */
  var touch = window.matchMedia('(pointer: coarse)').matches ||
    (navigator.maxTouchPoints > 0 && window.matchMedia('(hover: none)').matches);
  var root = document.documentElement;
  /* Jellyfin's TV layout (remote control), e.g. the Jellyfin TV app on an Android TV */
  function tv() { return root.classList.contains('layout-tv'); }
  function tv4k() { return tv() && root.classList.contains('tv-4k'); }
  function detectTvRes() {
    if (!tv()) return;
    var prev4k = root.classList.contains('tv-4k');
    var prev1080 = root.classList.contains('tv-1080p');
    if (window.__jellyfinTvDisplay) {
      var is4k = !!window.__jellyfinTvDisplay.is4k;
      toggleClass(root, 'tv-4k', is4k);
      toggleClass(root, 'tv-1080p', !is4k);
    } else if (!prev4k && !prev1080) {
      var physW = Math.round(Math.max(window.screen.width || 0, window.innerWidth || 0) * (window.devicePixelRatio || 1));
      var is4k2 = physW >= 3200;
      toggleClass(root, 'tv-4k', is4k2);
      toggleClass(root, 'tv-1080p', !is4k2);
    }
    if (Hero.el && (prev4k !== root.classList.contains('tv-4k') || prev1080 !== root.classList.contains('tv-1080p'))) {
      Hero.layout();
    }
  }
  function toggleClass(el, cls, val) {
    if (el && el.classList.contains(cls) !== !!val) el.classList.toggle(cls, !!val);
  }
  function cacheSet(map, k, v, max) {
    if (map.size >= max && !map.has(k)) {
      var oldest = map.keys().next();
      if (!oldest.done) map.delete(oldest.value);
    }
    map.set(k, v);
  }
  var store = {
    get: function (k, d) { try { var v = localStorage.getItem('mq-' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } },
    set: function (k, v) { try { localStorage.setItem('mq-' + k, JSON.stringify(v)); } catch (e) {} }
  };
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
  function trailersAllowed() {
    if (touch && !CFG.trailersOnTouch) return false;
    return !(navigator.connection && navigator.connection.saveData);
  }
  function muted() { return store.get('muted', true); }
  function inApp() { return !!window.NativeShell; }
  /* Browsers pause a video that is unmuted before the visitor's first click, tap or key press. Until then trailers
     play muted (soundBlocked), and the first gesture turns their sound on. The saved preference is left alone. */
  var soundBlocked = false;
  function canSound() {
    var ua = navigator.userActivation;
    return inApp() || !ua || ua.hasBeenActive;
  }
  function blockSound() { if (!soundBlocked) { soundBlocked = true; setMuteIcons(); } }
  function unblockSound() { soundBlocked = false; setMuteIcons(); applySound(); }
  function ytAllowed() { return !inApp() && !(tv() && !CFG.tvYoutubeTrailers); }

  var videoActive = false;
  var watchT = null;
  function isVideoOpen() {
    return /^#\/video/.test(location.hash) || !!$('.videoPlayerContainer');
  }
  function stopAllMedia() {
    Hero.suspend();
    Details.leave();
    Pop.close(true);
    Reels.close({ stay: true });
    Theme.stop(true);
    Bg.clear();
  }
  function startWatchdog() {
    if (watchT) return;
    watchT = setInterval(route, tv() ? 4000 : 1500);
  }
  function stopWatchdog() {
    if (watchT) { clearInterval(watchT); watchT = null; }
  }
  function setVideoActive(on) {
    if (on === videoActive) return;
    videoActive = on;
    toggleClass(root, 'mq-video-playing', on);
    if (on) {
      stopAllMedia();
      stopWatchdog();
      WebOsd.start();
    } else {
      WebOsd.stop();
      startWatchdog();
    }
  }

  /* Option A Cinema Glass Web Video Player enhancer: injects a live "Ends at HH:MM" pill into Jellyfin Web's OSD */
  var WebOsd = {
    t: null, el: null,
    start: function () {
      var self = this;
      this.stop();
      this.tick();
      this.t = setInterval(function () { self.tick(); }, 4000);
    },
    stop: function () {
      if (this.t) { clearInterval(this.t); this.t = null; }
      if (this.el && this.el.parentNode) this.el.parentNode.removeChild(this.el);
      this.el = null;
    },
    tick: function () {
      var host = $('.videoOsdBottom .osdTimeText') || $('.osdHeader .osdTitle');
      var v = $('.videoPlayerContainer video');
      if (!host || !v || !isFinite(v.duration) || v.duration <= 0) return;
      var remSec = Math.max(0, (v.duration - (v.currentTime || 0)) / Math.max(0.25, v.playbackRate || 1));
      var end = new Date(Date.now() + remSec * 1000);
      var txt = 'Ends at ' + end.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
      if (!this.el || !this.el.isConnected) {
        this.el = document.createElement('span');
        this.el.className = 'mq-osd-ends';
        host.appendChild(this.el);
      }
      if (this.el.textContent !== txt) this.el.textContent = txt;
    }
  };

  /* Inter for desktop and phones. TVs use their built-in Roboto, so they never ask Google for it. */
  function loadFont() {
    if (tv() || document.getElementById('mq-font')) return;
    var l = document.createElement('link');
    l.id = 'mq-font';
    l.rel = 'stylesheet';
    l.href = 'https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700;800&display=swap';
    document.head.appendChild(l);
  }

  var SILENT = 'data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQAAAAA=';
  var Media = {
    audio: null, video: null, unlocked: false,
    init: function () {
      var self = this;
      this.audio = document.createElement('audio');
      this.audio.setAttribute('playsinline', '');
      this.audio.preload = 'none';
      this.video = document.createElement('video');
      this.video.muted = true;
      this.video.preload = 'none';
      this.video.setAttribute('muted', '');
      this.video.setAttribute('playsinline', '');
      this.video.className = 'mq-video';
      var unlock = function () {
        if (self.unlocked) return;
        self.unlocked = true;
        [self.audio, self.video].forEach(function (m) {
          if (m.getAttribute('src')) return;
          m.src = SILENT;
          try {
            var p = m.play();
            var reset = function () { if (m.getAttribute('src') === SILENT) { m.pause(); m.removeAttribute('src'); try { m.load(); } catch (e) {} } };
            if (p && p.then) p.then(reset, reset); else reset();
          } catch (e) {}
        });
        document.removeEventListener('touchend', unlock, true);
        document.removeEventListener('click', unlock, true);
      };
      document.addEventListener('touchend', unlock, true);
      document.addEventListener('click', unlock, true);
    }
  };

  var localTrailers = new Map();
  function localTrailer(it) {
    if (!localTrailers.has(it.Id)) {
      cacheSet(localTrailers, it.Id, api().getLocalTrailers(uid(), it.Id).then(function (list) {
        var t = list && list[0];
        return t ? { kind: 'local', url: api().getUrl('Videos/' + t.Id + '/stream', { static: true, api_key: api().accessToken() }) } : null;
      }, function () { return null; }), 60);
    }
    return localTrailers.get(it.Id);
  }
  function trailerFor(it) {
    if (!it || !trailersAllowed()) return Promise.resolve(null);
    var vid = ytId(it);
    var yt = vid && ytAllowed() ? { kind: 'yt', vid: vid } : null;
    if (!(it.LocalTrailerCount > 0)) return Promise.resolve(yt);
    return localTrailer(it).then(function (l) { return l || yt; });
  }
  /* Trailers in the TV preview card: each TV can turn them off in Settings > Display */
  function tvPreviewTrailers() { return store.get('tvPreviewTrailers', CFG.tvPreviewTrailers); }
  function hasTrailer(it) { return it.LocalTrailerCount > 0 || (ytAllowed() && !!ytId(it)); }
  function makePlayer(host, src, o) { return src.kind === 'local' ? new Vid(host, src.url, o) : new YT(host, src.vid, o); }

  function Vid(host, url, o) {
    var self = this;
    o = o || {};
    var v = this.v = o.own ? document.createElement('video') : Media.video;
    if (o.own) { v.setAttribute('playsinline', ''); v.preload = 'none'; v.className = 'mq-video'; }
    try { v.pause(); } catch (e) {}
    v.muted = true;
    v.loop = !!o.loop;
    this.ev = {
      playing: function () { clearTimeout(self.failT); if (o.onPlay) o.onPlay(); },
      timeupdate: function () { if (!self.revealed && v.currentTime > 0.3) { self.revealed = true; if (o.onReveal) o.onReveal(); } },
      /* The browser refused the sound and paused the trailer: carry on without it */
      pause: function () {
        if (self.held || v.ended || v.muted || Date.now() - self.unmutedAt > 500) return;
        blockSound();
        v.muted = true;
        self.play();
      },
      ended: function () { if (o.onEnd) o.onEnd(); },
      error: function () { if (o.onFail) o.onFail(); }
    };
    Object.keys(this.ev).forEach(function (k) { v.addEventListener(k, self.ev[k]); });
    host.appendChild(v);
    v.src = url;
    var p = v.play();
    if (p && p.catch) p.catch(function () {});
    this.failT = setTimeout(function () { if (!self.revealed && o.onFail) o.onFail(); }, 15000);
  }
  Vid.prototype.mute = function (m) {
    if (!m && !canSound()) { blockSound(); m = true; }
    if (!m && this.v.muted) this.unmutedAt = Date.now();
    this.v.muted = m;
    if (!m) this.v.volume = 0.7;
  };
  Vid.prototype.pause = function () { this.held = true; this.v.pause(); };
  Vid.prototype.play = function () { this.held = false; var p = this.v.play(); if (p && p.catch) p.catch(function () {}); };
  Vid.prototype.destroy = function () {
    var self = this, v = this.v;
    clearTimeout(this.failT);
    Object.keys(this.ev).forEach(function (k) { v.removeEventListener(k, self.ev[k]); });
    try { v.pause(); } catch (e) {}
    v.preload = 'none';
    v.removeAttribute('src');
    try { v.load(); } catch (e) {}
    if (v.parentNode) v.parentNode.removeChild(v);
  };

  /* Theme songs through our own (tap-unlocked) audio element, for apps that block Jellyfin's */
  var Theme = {
    owner: null, playing: false, t: null, fadeT: null, watch: null,
    enabled: function () { try { return localStorage.getItem(uid() + '-enableThemeSongs') === 'true'; } catch (e) { return false; } },
    otherPlaying: function () { return $$('audio').some(function (a) { return a !== Media.audio && !a.paused; }); },
    enter: function (it) {
      var self = this;
      clearTimeout(this.t);
      if (videoActive || !Media.audio || !this.enabled()) { this.stop(); return; }
      api().getJSON(api().getUrl('Items/' + it.Id + '/ThemeMedia', { userId: uid(), inheritFromParent: true })).then(function (r) {
        if (videoActive) { self.stop(true); return; }
        var res = r && r.ThemeSongsResult;
        var songs = (res && res.Items) || [];
        if (!songs.length) { self.stop(); return; }
        if (self.playing && self.owner === res.OwnerId) return;
        self.t = setTimeout(function () {
          if (videoActive || self.otherPlaying()) { self.stop(true); return; }
          self.play(songs[Math.floor(Math.random() * songs.length)], res.OwnerId);
        }, inApp() ? 700 : 2500);
      }, function () {});
    },
    play: function (song, owner) {
      var self = this, a = Media.audio;
      clearInterval(this.fadeT);
      this.owner = owner;
      this.playing = true;
      a.loop = true;
      a.volume = 0;
      a.src = api().getUrl('Audio/' + song.Id + '/stream', { static: true, api_key: api().accessToken() });
      var p = a.play();
      if (p && p.catch) p.catch(function () { self.playing = false; self.owner = null; });
      this.fade(0.7);
      clearInterval(this.watch);
      this.watch = setInterval(function () { if (videoActive || self.otherPlaying()) self.stop(true); }, 1000);
    },
    fade: function (to, done) {
      var a = Media.audio;
      clearInterval(this.fadeT);
      this.fadeT = setInterval(function () {
        var up = to > a.volume;
        var v = a.volume + (up ? 0.05 : -0.05);
        if ((up && v >= to) || (!up && v <= to)) {
          a.volume = Math.max(0, Math.min(1, to));
          clearInterval(Theme.fadeT);
          if (done) done();
          return;
        }
        a.volume = Math.max(0, Math.min(1, v));
      }, 60);
    },
    stop: function (now) {
      clearTimeout(this.t);
      clearInterval(this.watch);
      this.watch = null;
      if (!this.playing) return;
      this.playing = false;
      this.owner = null;
      var a = Media.audio;
      var end = function () { if (Theme.playing) return; a.pause(); a.removeAttribute('src'); try { a.load(); } catch (e) {} };
      if (now) { clearInterval(this.fadeT); end(); } else this.fade(0, end);
    },
    isPlaying: function () { return this.playing && Media.audio && !Media.audio.paused; }
  };
  function themePlaying() { return Theme.isPlaying() || Theme.otherPlaying(); }

  var itemCache = new Map();
  function getItem(id) {
    if (!itemCache.has(id)) {
      cacheSet(itemCache, id, api().getItem(uid(), id).catch(function (e) { itemCache.delete(id); throw e; }), 60);
    }
    return itemCache.get(id);
  }
  function img(id, type, tag, w) {
    return api().getScaledImageUrl(id, { type: type, tag: tag, maxWidth: w, quality: tv() ? (tv4k() ? 82 : 80) : 90 });
  }
  function backdropUrl(it, w) {
    if (it.BackdropImageTags && it.BackdropImageTags.length) return img(it.Id, 'Backdrop', it.BackdropImageTags[0], w);
    if (it.ParentBackdropItemId && it.ParentBackdropImageTags && it.ParentBackdropImageTags.length) {
      return img(it.ParentBackdropItemId, 'Backdrop', it.ParentBackdropImageTags[0], w);
    }
    var t = it.ImageTags || {};
    if (t.Thumb) return img(it.Id, 'Thumb', t.Thumb, w);
    return t.Primary ? img(it.Id, 'Primary', t.Primary, w) : '';
  }
  function ambientBackdropUrl(it, w) {
    if (!it) return '';
    if (it.BackdropImageTags && it.BackdropImageTags.length) return img(it.Id, 'Backdrop', it.BackdropImageTags[0], w);
    if (it.ParentBackdropItemId && it.ParentBackdropImageTags && it.ParentBackdropImageTags.length) {
      return img(it.ParentBackdropItemId, 'Backdrop', it.ParentBackdropImageTags[0], w);
    }
    var t = it.ImageTags || {};
    if (t.Thumb) return img(it.Id, 'Thumb', t.Thumb, w);
    if (it.ParentThumbItemId && it.ParentThumbImageTag) return img(it.ParentThumbItemId, 'Thumb', it.ParentThumbImageTag, w);
    if (t.Primary && (it.Type === 'Episode' || (it.PrimaryImageAspectRatio && it.PrimaryImageAspectRatio >= 1.2))) {
      return img(it.Id, 'Primary', t.Primary, w);
    }
    return '';
  }
  function logoUrl(it, w) {
    if (it.ImageTags && it.ImageTags.Logo) return img(it.Id, 'Logo', it.ImageTags.Logo, w);
    if (it.ParentLogoItemId && it.ParentLogoImageTag) return img(it.ParentLogoItemId, 'Logo', it.ParentLogoImageTag, w);
    return '';
  }
  function ytId(it) {
    var list = (it && it.RemoteTrailers) || [];
    for (var i = 0; i < list.length; i++) {
      var m = String(list[i].Url || '').match(/(?:v=|youtu\.be\/|embed\/|shorts\/)([\w-]{11})/);
      if (m) return m[1];
    }
    return null;
  }
  function metaBits(it) {
    var b = [];
    if (it.CommunityRating) b.push('<span class="mq-match">\u2605 ' + it.CommunityRating.toFixed(1) + '</span>');
    if (it.ProductionYear) b.push(String(it.ProductionYear));
    if (it.Type === 'Series' && it.ChildCount) b.push(it.ChildCount + (it.ChildCount === 1 ? ' Season' : ' Seasons'));
    else if (it.RunTimeTicks) {
      var m = Math.round(it.RunTimeTicks / 6e8);
      b.push(m >= 60 ? Math.floor(m / 60) + 'h ' + (m % 60) + 'm' : m + 'm');
    }
    return b;
  }
  function detailsHash(id) { return '#/details?id=' + id + '&serverId=' + api().serverId(); }
  function openDetails(it) { Pop.close(); location.hash = detailsHash(it.Id); }

  function play(it, card) {
    stopAllMedia();
    if (card && card.isConnected && card.getAttribute('data-id') === it.Id) {
      var own = card.querySelector('.cardOverlayButton[data-action="resume"], .cardOverlayButton[data-action="play"]');
      if (own) { own.click(); return; }
    }
    var host = $('.page:not(.hide) .itemsContainer');
    if (host) {
      var tmp = document.createElement('div');
      tmp.className = 'card';
      tmp.style.display = 'none';
      tmp.setAttribute('data-id', it.Id);
      tmp.setAttribute('data-serverid', api().serverId());
      tmp.setAttribute('data-type', it.Type);
      if (it.MediaType) tmp.setAttribute('data-mediatype', it.MediaType);
      tmp.setAttribute('data-isfolder', String(!!it.IsFolder));
      var resume = it.UserData && it.UserData.PlaybackPositionTicks > 0;
      tmp.innerHTML = '<button type="button" class="itemAction" data-action="' + (resume ? 'resume' : 'play') + '"></button>';
      host.appendChild(tmp);
      tmp.firstChild.click();
      setTimeout(function () { tmp.remove(); }, 1500);
      return;
    }
    location.hash = detailsHash(it.Id);
    var t0 = Date.now();
    var iv = setInterval(function () {
      var page = $('.itemDetailPage:not(.hide)');
      var btn = page && $('.btnPlay:not(.hide)', page);
      if (btn && page.getAttribute('data-mq-id') === it.Id) { clearInterval(iv); setTimeout(function () { btn.click(); }, 300); }
      else if (Date.now() - t0 > 8000) clearInterval(iv);
    }, 150);
  }

  function YT(host, vid, o) {
    var self = this;
    o = o || {};
    this.state = -1;
    this.f = document.createElement('iframe');
    this.f.setAttribute('allow', 'autoplay; encrypted-media; picture-in-picture');
    this.f.setAttribute('tabindex', '-1');
    this.f.setAttribute('aria-hidden', 'true');
    this.f.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
    var p = new URLSearchParams({
      autoplay: 1, mute: 1, controls: 0, disablekb: 1, fs: 0, iv_load_policy: 3,
      modestbranding: 1, playsinline: 1, rel: 0, enablejsapi: 1, origin: location.origin, start: o.start || 0
    });
    this.f.src = 'https://www.youtube-nocookie.com/embed/' + vid + '?' + p.toString();
    this.onMsg = function (e) {
      if (!self.f || e.source !== self.f.contentWindow) return;
      var d; try { d = typeof e.data === 'string' ? JSON.parse(e.data) : e.data; } catch (x) { return; }
      if (!d) return;
      if (d.event === 'onError') { if (o.onFail) o.onFail(); return; }
      if (d.event === 'infoDelivery' && d.info && typeof d.info.currentTime === 'number') {
        if (self.t0 == null) self.t0 = d.info.currentTime;
        if (self.state === 1 && d.info.currentTime - self.t0 >= 3.2) self.reveal();
      }
      var st = null;
      if (d.event === 'onStateChange') st = d.info;
      else if (d.event === 'infoDelivery' && d.info && typeof d.info.playerState === 'number') st = d.info.playerState;
      if (st === null || st === self.state) return;
      self.state = st;
      if (st === 1) {
        clearTimeout(self.failT);
        if (!self.revealT) self.revealT = setTimeout(function () { self.reveal(); }, 6000);
        if (o.onPlay) o.onPlay();
      }
      if (st === 0) {
        if (o.loop) { self.cmd('seekTo', [o.start || 0, true]); self.cmd('playVideo'); }
        else if (o.onEnd) o.onEnd();
      }
    };
    window.addEventListener('message', this.onMsg);
    this.f.addEventListener('load', function () {
      self.post({ event: 'listening' });
      self.ping = setInterval(function () { if (self.state === -1) self.post({ event: 'listening' }); else clearInterval(self.ping); }, 800);
    });
    this.reveal = function () { if (self.revealed || !self.f) return; self.revealed = true; if (o.onReveal) o.onReveal(); };
    this.failT = setTimeout(function () { if (self.state !== 1 && o.onFail) o.onFail(); }, 15000);
    host.appendChild(this.f);
  }
  YT.prototype.post = function (msg) {
    msg.id = 1; msg.channel = 'widget';
    try { this.f && this.f.contentWindow && this.f.contentWindow.postMessage(JSON.stringify(msg), '*'); } catch (e) {}
  };
  YT.prototype.cmd = function (func, args) { this.post({ event: 'command', func: func, args: args || [] }); };
  YT.prototype.mute = function (m) {
    if (!m && !canSound()) { blockSound(); m = true; }
    this.cmd(m ? 'mute' : 'unMute'); if (!m) this.cmd('setVolume', [70]);
  };
  YT.prototype.pause = function () { this.cmd('pauseVideo'); };
  YT.prototype.play = function () { this.cmd('playVideo'); };
  YT.prototype.destroy = function () {
    clearInterval(this.ping); clearTimeout(this.failT); clearTimeout(this.revealT);
    window.removeEventListener('message', this.onMsg);
    if (this.f) this.f.remove();
    this.f = null;
  };

  function setMuteIcons() {
    var off = muted() || soundBlocked;
    $$('.mq-mute-btn .material-icons').forEach(function (i) { i.textContent = off ? 'volume_off' : 'volume_up'; });
  }
  /* Give whichever trailer is playing the current sound setting */
  function applySound() {
    if (Hero.yt && Hero.el && Hero.el.classList.contains('is-playing')) Hero.yt.mute(muted() || !!Pop.yt);
    if (Pop.yt) Pop.yt.mute(muted());
    if (Reels.yt) Reels.yt.mute(muted());
    if (Details.yt) Details.yt.mute(muted() || themePlaying());
  }
  function toggleMute() {
    /* Sound is already wanted, only held back by the browser: this press turns it on */
    if (soundBlocked && !muted()) soundBlocked = false;
    else { soundBlocked = false; store.set('muted', !muted()); }
    if (Details.yt && !muted()) { Theme.stop(true); $$('audio').forEach(function (a) { a.pause(); }); }
    setMuteIcons();
    applySound();
  }
  function initSound() {
    var onGesture = function (e) {
      if (!soundBlocked || !canSound()) return;
      if (e.target && e.target.closest && e.target.closest('.mq-mute-btn')) return;
      unblockSound();
    };
    ['pointerup', 'touchend', 'click', 'keydown'].forEach(function (ev) { window.addEventListener(ev, onGesture, true); });
  }

  var Hero = {
    el: null, items: [], idx: 0, yt: null, currentSrc: null, timers: [], visible: true, waiting: false, suspended: false, loading: false, held: false, heldSrc: null, uid: null,

    mount: function (tab) {
      if (this.el && this.uid !== uid()) this.unmount();
      if (this.el && tab.contains(this.el)) {
        if (this.suspended) { this.suspended = false; this.visible = true; this.layout(); if (this.items.length) this.show(this.idx); this.visibility(); }
        return;
      }
      if (this.loading) return;
      this.unmount();
      var el = document.createElement('section');
      el.className = 'mq-hero';
      el.setAttribute('aria-label', 'Featured');
      el.innerHTML =
        '<div class="mq-hero__img"></div><div class="mq-hero__frame"></div><div class="mq-hero__shade"></div>' +
        '<div class="mq-hero__info"></div>' +
        '<div class="mq-hero__side"><button class="mq-round mq-mute-btn" type="button" title="Sound"><span class="material-icons">volume_off</span></button>' +
        '<span class="mq-rating"></span></div><div class="mq-dots"></div>';
      tab.insertBefore(el, tab.firstChild);
      this.el = el; this.uid = uid(); this.suspended = false;
      $('.mq-mute-btn', el).addEventListener('click', toggleMute);
      setMuteIcons();
      this.layout();
      var self = this;
      this.loading = true;
      this.load().then(function (items) {
        self.loading = false;
        if (self.el !== el) return;
        self.items = items;
        if (!items.length) { self.unmount(); return; }
        $('.mq-dots', el).innerHTML = items.map(function (_, i) {
          return '<button class="mq-dot" type="button" aria-label="Featured title ' + (i + 1) + '"></button>';
        }).join('');
        $$('.mq-dot', el).forEach(function (d, i) { if (tv()) d.setAttribute('tabindex', '-1'); d.addEventListener('click', function () { self.show(i); }); });
        if (!videoActive && !self.suspended) self.show(self.idx % items.length);
      }).catch(function (e) { self.loading = false; console.warn('[Vitrine] banner', e); });
    },

    load: function () {
      var key = 'mq-hero-' + uid();
      try {
        var c = JSON.parse(sessionStorage.getItem(key));
        if (c && Date.now() - c.t < 30 * 60 * 1000) {
          return Promise.all(c.ids.map(function (id) { return getItem(id).catch(function () { return null; }); }))
            .then(function (its) { its = its.filter(Boolean); return its.length ? its : Hero.fetch(key); });
        }
      } catch (e) {}
      return this.fetch(key);
    },

    fetch: function (key) {
      return api().getItems(uid(), {
        Recursive: true, IncludeItemTypes: 'Movie,Series', SortBy: 'Random', Limit: 40, ImageTypes: 'Backdrop',
        Fields: 'Overview,Genres,RemoteTrailers,LocalTrailerCount,OfficialRating,CommunityRating,ProductionYear,RunTimeTicks,ChildCount,Taglines',
        EnableUserData: true
      }).then(function (r) {
        var its = (r.Items || []).filter(function (i) { return i.BackdropImageTags && i.BackdropImageTags.length; });
        var withLogo = its.filter(function (i) { return i.ImageTags && i.ImageTags.Logo; });
        if (withLogo.length >= 3) its = withLogo;
        var withTrailer = its.filter(hasTrailer);
        its = (withTrailer.length >= CFG.heroCount ? withTrailer : its).slice(0, CFG.heroCount);
        try { sessionStorage.setItem(key, JSON.stringify({ t: Date.now(), ids: its.map(function (i) { return i.Id; }) })); } catch (e) {}
        return its;
      });
    },

    show: function (i) {
      var el = this.el, self = this;
      if (!el || !this.items.length || videoActive) return;
      this.clear();
      this.waiting = false;
      this.idx = i;
      var it = this.items[i];
      el.classList.remove('is-playing', 'is-ready');
      $('.mq-hero__img', el).style.backgroundImage = 'url("' + backdropUrl(it, tv() ? (tv4k() ? 1920 : 1280) : touch ? 1280 : 2560) + '")';
      if (tv() && (!document.activeElement || !document.activeElement.closest || !document.activeElement.closest('.itemsContainer'))) {
        Bg.setFromItem(it);
      }
      requestAnimationFrame(function () { el.classList.add('is-ready'); });
      var lg = logoUrl(it, tv() ? (tv4k() ? 700 : 550) : 900);
      var meta = metaBits(it);
      if (it.Genres && it.Genres.length) meta.push(esc(it.Genres.slice(0, 3).join(' \u2022 ')));
      var resume = it.UserData && it.UserData.PlaybackPositionTicks > 0;
      var info = $('.mq-hero__info', el);
      /* The buttons are rebuilt for each title: put the remote's selection back on the same one */
      var a = document.activeElement;
      var had = !a || !info.contains(a) ? '' : a.classList.contains('mq-btn--info') ? '.mq-btn--info' : '.mq-btn--play';
      info.innerHTML =
        '<div class="mq-hero__fade">' +
        (lg ? '<img class="mq-hero__logo" src="' + lg + '" alt="' + esc(it.Name) + '">' : '<h2 class="mq-hero__title">' + esc(it.Name) + '</h2>') +
        '<div class="mq-hero__meta">' + meta.join('<span class="mq-sep">|</span>') + '</div>' +
        '<p class="mq-hero__overview">' + esc(it.Overview || (it.Taglines || [])[0] || '') + '</p>' +
        '<div class="mq-btns">' +
        '<button class="mq-btn mq-btn--play" type="button"><span class="material-icons">play_arrow</span>' + (resume ? 'Resume' : 'Play') + '</button>' +
        '<button class="mq-btn mq-btn--info" type="button"><span class="material-icons">info_outline</span>More Info</button>' +
        '</div></div>';
      $('.mq-btn--play', info).addEventListener('click', function () { play(it); });
      $('.mq-btn--info', info).addEventListener('click', function () { openDetails(it); });
      if (had) { try { $(had, info).focus({ preventScroll: true }); } catch (e) {} }
      var rating = $('.mq-rating', el);
      rating.textContent = it.OfficialRating || '';
      rating.style.display = it.OfficialRating ? '' : 'none';
      $$('.mq-dot', el).forEach(function (d, n) { d.classList.toggle('is-active', n === i); });
      var token = this.token = {};
      $('.mq-mute-btn', el).style.display = 'none';
      trailerFor(it).then(function (src) {
        if (self.token !== token || !self.el || videoActive) return;
        $('.mq-mute-btn', el).style.display = src ? '' : 'none';
        if (src) self.timers.push(setTimeout(function () { self.startTrailer(src); }, tv() ? CFG.tvHeroTrailerDelay : CFG.heroTrailerDelay));
        else self.timers.push(setTimeout(function () { self.next(); }, CFG.heroSlideNoTrailer));
      });
    },

    startTrailer: function (src) {
      var self = this;
      if (!this.el || this.suspended || videoActive) return;
      if (this.held) { this.heldSrc = src; return; }
      if (!this.visible || document.hidden) { this.pendingVid = src; return; }
      this.pendingVid = null;
      this.currentSrc = src;
      this.stopTrailer();
      this.yt = makePlayer($('.mq-hero__frame', this.el), src, {
        start: 3,
        onPlay: function () {
          if (!self.el || videoActive) { self.stopTrailer(); return; }
          if (self.yt) self.yt.mute(muted() || !!Pop.el);
        },
        onReveal: function () { if (self.el && self.yt && !videoActive) self.el.classList.add('is-playing'); },
        onEnd: function () { self.next(1500); },
        onFail: function () { self.stopTrailer(); self.timers.push(setTimeout(function () { self.next(); }, 5000)); }
      });
      this.timers.push(setTimeout(function () { self.next(1200); }, CFG.heroTrailerMax));
    },

    next: function (delay) {
      var self = this;
      this.clear();
      if (!this.items.length || videoActive || this.held) return;
      /* On TV, don't load new banners while the banner is scrolled away; visibility() picks this up again */
      if (tv() && !this.visible) { this.waiting = true; return; }
      this.waiting = false;
      var go = function () { if (!videoActive) self.show((self.idx + 1) % self.items.length); };
      if (delay) this.timers.push(setTimeout(go, delay)); else go();
    },

    stopTrailer: function () {
      if (this.yt) { this.yt.destroy(); this.yt = null; }
      if (this.el) this.el.classList.remove('is-playing');
    },
    clear: function () {
      this.timers.forEach(clearTimeout);
      this.timers = [];
      this.token = null;
      this.pendingVid = null;
      this.currentSrc = null;
      this.stopTrailer();
    },
    /* TVs play one trailer at a time: a preview card holds the banner, which carries on once the card closes */
    hold: function (on) {
      var self = this;
      if (on === this.held) return;
      this.held = on;
      if (on) {
        var src = this.yt ? this.currentSrc : this.pendingVid;
        this.clear();
        this.heldSrc = src;
        return;
      }
      var back = this.heldSrc;
      this.heldSrc = null;
      if (!this.el || this.suspended || videoActive || !this.items.length) return;
      this.timers.push(setTimeout(function () { if (back) self.startTrailer(back); else self.next(); }, CFG.tvHeroTrailerDelay));
    },
    suspend: function () { if (this.el && !this.suspended) { this.suspended = true; this.clear(); } },
    unmount: function () {
      this.clear();
      if (this.el) this.el.remove();
      this.el = null; this.items = []; this.idx = 0; this.suspended = false; this.waiting = false; this.visible = true;
    },
    layout: function () {
      var el = this.el;
      if (!el || this.suspended || videoActive || !el.offsetParent) return;
      el.style.marginTop = '0px';
      var top = el.getBoundingClientRect().top + window.scrollY;
      el.style.marginTop = (-top) + 'px';
    },
    visibility: function () {
      if (!this.el || this.suspended || videoActive) return;
      var r = this.el.getBoundingClientRect();
      var vis = !document.hidden && r.bottom > r.height * 0.4;
      if (vis === this.visible) return;
      this.visible = vis;
      if (tv()) {
        /* On TV, destroy off-screen trailer completely so no video decoder stays resident in RAM */
        if (!vis) {
          if (this.yt && this.currentSrc) this.pendingVid = this.currentSrc;
          this.stopTrailer();
        } else if (this.pendingVid) {
          this.startTrailer(this.pendingVid);
        } else if (this.waiting) {
          this.next(1500);
        }
        return;
      }
      if (this.yt) { if (vis) this.yt.play(); else this.yt.pause(); }
      else if (vis && this.pendingVid) this.startTrailer(this.pendingVid);
    }
  };

  var PREVIEW_TYPES = /^(Movie|Series|Season|Episode|BoxSet|Video|MusicVideo)$/;
  var Pop = {
    el: null, card: null, pending: null, timer: null, yt: null, ytT: null,

    init: function () {
      var self = this;
      this.initTv();
      if (touch) return;
      document.body.classList.add('mq-preview-on');
      document.addEventListener('mouseover', function (e) {
        if (videoActive) return;
        var card = e.target.closest && e.target.closest('.card[data-id]');
        if (!card || card === self.card || card === self.pending) return;
        if (!PREVIEW_TYPES.test(card.getAttribute('data-type') || '')) return;
        if (!card.closest('.itemsContainer') || card.closest('.mq-pop')) return;
        clearTimeout(self.timer);
        self.pending = card;
        self.timer = setTimeout(function () {
          if (!videoActive && self.pending === card && self.active(card)) self.open(card);
        }, CFG.previewDelay);
      });
      document.addEventListener('mouseout', function (e) {
        var card = e.target.closest && e.target.closest('.card[data-id]');
        if (card && card === self.pending && !card.contains(e.relatedTarget)) { clearTimeout(self.timer); self.pending = null; }
      });
      window.addEventListener('scroll', function () { if (self.el) self.close(); }, { passive: true, capture: true });
      document.addEventListener('mousedown', function (e) { if (self.el && !self.el.contains(e.target)) self.close(); }, true);
      document.addEventListener('keydown', function (e) { if (e.key === 'Escape') self.close(); });
    },

    /* TV remote: a tile that keeps focus for a moment opens the same preview card; any key closes it */
    initTv: function () {
      var self = this;
      document.addEventListener('focusin', function (e) {
        if (!tv() || videoActive) return;
        var card = e.target.closest && e.target.closest('.card[data-id]');
        if (!card || card === self.card || card === self.pending) return;
        if (!PREVIEW_TYPES.test(card.getAttribute('data-type') || '')) return;
        if (!card.closest('.itemsContainer') || card.closest('.mq-pop')) return;
        clearTimeout(self.timer);
        self.pending = card;
        self.timer = setTimeout(function () {
          if (!videoActive && self.pending === card && self.active(card)) self.open(card);
        }, CFG.tvPreviewDelay);
      });
      document.addEventListener('keydown', function () {
        if (!tv()) return;
        clearTimeout(self.timer);
        self.pending = null;
        if (self.el) self.close(true);
      }, true);
      window.addEventListener('scroll', function () { if (tv() && self.el) self.close(true); }, { passive: true, capture: true });
    },
    active: function (card) { return tv() ? card.contains(document.activeElement) : card.matches(':hover'); },

    open: function (card) {
      if (videoActive) return;
      var self = this;
      this.close();
      this.card = card;
      this.pending = null;
      var id = card.getAttribute('data-id');
      getItem(id).then(function (item) {
        if (videoActive || self.card !== card) return null;
        if ((item.Type === 'Episode' || item.Type === 'Season') && item.SeriesId) {
          return getItem(item.SeriesId).then(function (show) { return [item, show]; }, function () { return [item, item]; });
        }
        return [item, item];
      }).then(function (pair) {
        if (videoActive || !pair || self.card !== card || !self.active(card)) { if (self.card === card) self.close(true); return; }
        self.render(card, pair[0], pair[1]);
      }).catch(function () { self.close(true); });
    },

    render: function (card, item, show) {
      var self = this;
      var isTv = tv();
      var box = (card.querySelector('.cardScalable') || card).getBoundingClientRect();
      var portrait = box.height > box.width;
      var cbox = card.getBoundingClientRect();
      var roomL = cbox.left - 24, roomR = window.innerWidth - cbox.right - 24;
      var w = isTv ? Math.round(Math.max(300, Math.min(560, Math.max(roomL, roomR))))
        : Math.round(Math.max(330, Math.min(Math.max(470, window.innerWidth * 0.2), box.width * (portrait ? 2.2 : 1.5))));
      var episode = item.Type === 'Episode';
      var bgW = isTv ? (tv4k() ? 800 : 640) : 800;
      var bg = episode && item.ImageTags && item.ImageTags.Primary ? img(item.Id, 'Primary', item.ImageTags.Primary, bgW) : backdropUrl(show, bgW);
      var lg = logoUrl(show, isTv ? (tv4k() ? 420 : 360) : 500);
      var vid = trailersAllowed() && !(isTv && !tvPreviewTrailers()) && (show.LocalTrailerCount > 0 || (ytAllowed() && !!ytId(show)));
      var fav = !!(show.UserData && show.UserData.IsFavorite);
      var seen = !!(item.UserData && item.UserData.Played);
      var meta = metaBits(item.Type === 'Movie' || item.Type === 'Series' ? item : show);
      if (show.OfficialRating) meta.splice(Math.min(2, meta.length), 0, '<span class="mq-badge">' + esc(show.OfficialRating) + '</span>');
      var name = episode
        ? esc(show.Name) + (item.ParentIndexNumber != null && item.IndexNumber != null ? ' \u00b7 S' + item.ParentIndexNumber + ':E' + item.IndexNumber : '') + '<div style="font-weight:500;color:#bcbcbc;font-size:.9em;margin-top:.15em">' + esc(item.Name) + '</div>'
        : (lg ? '' : esc(show.Name));

      var el = document.createElement('div');
      el.className = 'mq-pop';
      el.style.width = w + 'px';
      el.style.fontSize = Math.round(w / (isTv ? 30 : 24)) + 'px';
      el.innerHTML =
        '<div class="mq-pop__media" style="background-image:url(\'' + bg + '\')">' +
        (lg ? '<img class="mq-pop__logo" src="' + lg + '" alt="">' : '') +
        (vid ? '<button class="mq-round mq-pop__mute mq-mute-btn" type="button" title="Sound"><span class="material-icons">volume_off</span></button>' : '') +
        '</div><div class="mq-pop__body"><div class="mq-pop__actions">' +
        '<button class="mq-round mq-round--play" type="button" title="Play"><span class="material-icons">play_arrow</span></button>' +
        '<button class="mq-round mq-pop__fav' + (fav ? ' is-on' : '') + '" type="button" title="' + (fav ? 'Remove from My List' : 'Add to My List') + '"><span class="material-icons">' + (fav ? 'done' : 'add') + '</span></button>' +
        '<button class="mq-round mq-pop__seen' + (seen ? ' is-on' : '') + '" type="button" title="' + (seen ? 'Mark unwatched' : 'Mark watched') + '"><span class="material-icons">' + (seen ? 'visibility' : 'visibility_off') + '</span></button>' +
        '<span class="mq-spacer"></span>' +
        '<button class="mq-round mq-pop__more" type="button" title="More info"><span class="material-icons">expand_more</span></button>' +
        '</div>' +
        (name ? '<div class="mq-pop__name">' + name + '</div>' : '<div style="height:.8rem"></div>') +
        '<div class="mq-pop__meta">' + meta.map(function (m) { return '<span>' + m + '</span>'; }).join('') + '</div>' +
        (show.Genres && show.Genres.length ? '<div class="mq-pop__genres">' + show.Genres.slice(0, 3).map(function (g) { return '<span>' + esc(g) + '</span>'; }).join('') + '</div>' : '') +
        '</div>';
      if (isTv) {
        el.classList.add('mq-pop--tv');
        $$('button', el).forEach(function (b) { b.setAttribute('tabindex', '-1'); });
      }
      el.style.visibility = 'hidden';
      document.body.appendChild(el);
      this.el = el;
      setMuteIcons();

      var h = el.offsetHeight;
      var left = Math.min(Math.max(box.left + box.width / 2 - w / 2, 12), window.innerWidth - w - 12);
      var top = Math.min(Math.max(box.top + box.height / 2 - h / 2, 72), window.innerHeight - h - 12);
      if (isTv) {
        /* Beside the selected tile, level with it: the tile, its row and the row's title all stay in view */
        var gap = 22;
        left = roomR >= roomL ? cbox.right + gap : cbox.left - gap - w;
        left = Math.min(Math.max(left, 8), window.innerWidth - w - 8);
        top = Math.min(Math.max(box.top + box.height / 2 - h / 2, 8), window.innerHeight - h - 8);
      }
      el.style.left = left + 'px';
      el.style.top = top + 'px';
      el.style.transformOrigin = (box.left + box.width / 2 - left) + 'px ' + (box.top + box.height / 2 - top) + 'px';
      el.style.visibility = '';
      if (isTv) el.classList.add('is-open');
      else requestAnimationFrame(function () { requestAnimationFrame(function () { el.classList.add('is-open'); }); });

      el.addEventListener('mouseleave', function (e) { if (!(self.card && self.card.contains(e.relatedTarget))) self.close(); });
      this.cardLeave = function (e) { if (!(self.el && self.el.contains(e.relatedTarget))) self.close(); };
      card.addEventListener('mouseleave', this.cardLeave);

      $('.mq-pop__media', el).addEventListener('click', function (e) { if (!e.target.closest('.mq-mute-btn')) openDetails(episode ? item : show); });
      $('.mq-pop__more', el).addEventListener('click', function () { openDetails(episode ? item : show); });
      $('.mq-round--play', el).addEventListener('click', function () { play(item, card); });
      var mb = $('.mq-mute-btn', el);
      if (mb) mb.addEventListener('click', function (e) { e.stopPropagation(); toggleMute(); });
      $('.mq-pop__fav', el).addEventListener('click', function () {
        var b = this, on = !b.classList.contains('is-on');
        api().updateFavoriteStatus(uid(), show.Id, on).then(function (ud) {
          show.UserData = Object.assign(show.UserData || {}, ud || { IsFavorite: on });
          b.classList.toggle('is-on', on);
          b.title = on ? 'Remove from My List' : 'Add to My List';
          b.firstChild.textContent = on ? 'done' : 'add';
        });
      });
      $('.mq-pop__seen', el).addEventListener('click', function () {
        var b = this, on = !b.classList.contains('is-on');
        var req = on ? api().markPlayed(uid(), item.Id, new Date()) : api().markUnplayed(uid(), item.Id);
        req.then(function (ud) {
          item.UserData = Object.assign(item.UserData || {}, ud || { Played: on });
          b.classList.toggle('is-on', on);
          b.title = on ? 'Mark unwatched' : 'Mark watched';
          b.firstChild.textContent = on ? 'visibility' : 'visibility_off';
        });
      });

      if (vid) {
        this.ytT = setTimeout(function () {
          if (videoActive || self.el !== el) return;
          trailerFor(show).then(function (src) {
            if (!src || videoActive || self.el !== el) return;
            if (isTv) { Hero.hold(true); Details.stopTrailer(); }
            self.yt = makePlayer($('.mq-pop__media', el), src, {
              own: !isTv, loop: true, start: 3,
              onPlay: function () {
                if (videoActive || self.el !== el) return;
                if (self.yt) self.yt.mute(muted());
                if (Hero.yt) Hero.yt.mute(true);
              },
              onReveal: function () { if (self.el === el) el.classList.add('is-playing'); },
              onFail: function () { if (self.yt && self.el === el) { self.yt.destroy(); self.yt = null; Hero.hold(false); } }
            });
          });
        }, CFG.previewTrailerDelay);
      }
    },

    close: function (immediate) {
      clearTimeout(this.timer);
      clearTimeout(this.ytT);
      this.pending = null;
      if (this.yt) { this.yt.destroy(); this.yt = null; if (Hero.yt && Hero.el && Hero.el.classList.contains('is-playing')) Hero.yt.mute(muted()); }
      Hero.hold(false);
      if (this.card && this.cardLeave) this.card.removeEventListener('mouseleave', this.cardLeave);
      var el = this.el;
      this.el = null; this.card = null; this.cardLeave = null;
      if (el) {
        el.classList.remove('is-open');
        if (immediate) el.remove();
        else setTimeout(function () { el.remove(); }, 260);
      }
    }
  };

  var Details = {
    id: null, yt: null, t: null, host: null, btn: null, vis: true,
    enter: function () {
      if (videoActive) return;
      var page = $('.itemDetailPage:not(.hide)');
      var id = new URLSearchParams((location.hash.split('?')[1]) || '').get('id');
      if (!page || !id) return;
      if (this.id === id && page.getAttribute('data-mq-id') === id) return;
      this.leave();
      this.id = id;
      this.vis = true;
      page.setAttribute('data-mq-id', id);
      var self = this;
      var tvBd = tv() && $('.itemBackdrop', page);
      if (tvBd) tvBd.style.backgroundImage = '';
      getItem(id).then(function (it) {
        if (videoActive || self.id !== id) return null;
        if (tvBd) { var bu = backdropUrl(it, tv4k() ? 1920 : 1280); tvBd.style.backgroundImage = bu ? 'url("' + bu + '")' : ''; }
        if (tv()) {
          if (ambientBackdropUrl(it, Bg.width())) Bg.setFromItem(it);
          else if ((it.Type === 'Episode' || it.Type === 'Season') && it.SeriesId) {
            getItem(it.SeriesId).then(function (show) { if (self.id === id) Bg.setFromItem(show); }, function () {});
          }
        }
        Theme.enter(it);
        var own = /^(Movie|Series|BoxSet)$/.test(it.Type);
        page.classList.toggle('mq-has-logo', own && !!(it.ImageTags && it.ImageTags.Logo));
        if (!own) return null;
        return trailerFor(it);
      }).then(function (src) {
        if (!src || videoActive || self.id !== id) return;
        self.t = setTimeout(function () {
          var bd = $('.itemBackdrop', page);
          if (tv() && Pop.yt) return;
          if (videoActive || !bd || self.id !== id || page.classList.contains('hide')) return;
          var host = document.createElement('div');
          host.className = 'mq-detail-frame';
          bd.appendChild(host);
          self.host = host;
          self.addButton(page);
          self.yt = makePlayer(host, src, {
            loop: true, start: 3,
            onPlay: function () {
              if (videoActive) { self.stopTrailer(); return; }
              if (self.yt) self.yt.mute(muted() || themePlaying());
            },
            onReveal: function () { if (self.host === host && !videoActive) host.classList.add('is-playing'); },
            onFail: function () { self.stopTrailer(); }
          });
        }, tv() ? CFG.tvDetailTrailerDelay : CFG.detailTrailerDelay);
      }).catch(function () {});
    },
    addButton: function (page) {
      var bar = $('.mainDetailButtons', page);
      if (!bar) return;
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'button-flat detailButton emby-button mq-mute-btn mq-detail-mute';
      b.title = 'Trailer sound';
      b.innerHTML = '<div class="detailButton-content"><span class="material-icons detailButton-icon">volume_off</span></div>';
      b.addEventListener('click', toggleMute);
      bar.appendChild(b);
      this.btn = b;
      setMuteIcons();
    },
    stopTrailer: function () {
      if (this.yt) { this.yt.destroy(); this.yt = null; }
      if (this.host) { this.host.remove(); this.host = null; }
      if (this.btn) { this.btn.remove(); this.btn = null; }
    },
    leave: function () { clearTimeout(this.t); this.stopTrailer(); this.id = null; },
    visibility: function () {
      if (videoActive || !this.yt || !this.host) return;
      var r = this.host.getBoundingClientRect();
      var vis = !document.hidden && r.bottom > 140;
      if (vis === this.vis) return;
      this.vis = vis;
      if (tv()) {
        if (!vis) this.stopTrailer();
        return;
      }
      if (vis) this.yt.play(); else this.yt.pause();
    }
  };

  var Nav = {
    building: false, lastHash: null, marked: false,
    build: function () {
      var left = $('.skinHeader .headerLeft');
      var u = uid();
      if (!left || !u || this.building) return;
      var nav = $('.mq-nav', left);
      if (nav && nav.getAttribute('data-uid') === u) return;
      if (nav) nav.remove();
      this.building = true;
      var self = this;
      api().getUserViews({}, u).then(function (r) {
        self.building = false;
        if ($('.mq-nav', left)) return;
        var sid = api().serverId();
        var navIcon = function (v) {
          var ct = (v.CollectionType || '').toLowerCase();
          if (ct === 'movies') return 'movie';
          if (ct === 'tvshows') return 'tv';
          if (ct === 'music') return 'library_music';
          if (ct === 'livetv') return 'live_tv';
          if (ct === 'boxsets') return 'collections_bookmark';
          if (ct === 'playlists') return 'playlist_play';
          if (ct === 'homevideos') return 'video_library';
          return 'folder';
        };
        var links = [
          '<a href="#/home" data-home="1"><span class="material-icons">home</span><span>Home</span></a>',
          '<a href="#/home?tab=1" data-mylist="1"><span class="material-icons">favorite</span><span>Favourites</span></a>',
          '<a href="#/home" data-reels="1" role="button"><span class="material-icons">movie_filter</span><span>Reels</span></a>'
        ];
        (r.Items || []).forEach(function (v) {
          var drawer = $('.mainDrawer a[href*="' + v.Id + '"]');
          var href = drawer ? drawer.getAttribute('href')
            : v.CollectionType === 'movies' ? '#/movies?topParentId=' + v.Id + '&collectionType=movies'
            : v.CollectionType === 'tvshows' ? '#/tv?topParentId=' + v.Id + '&collectionType=tvshows'
            : v.CollectionType === 'music' ? '#/music?topParentId=' + v.Id + '&collectionType=music'
            : v.CollectionType === 'livetv' ? '#/livetv'
            : '#/list?parentId=' + v.Id + '&serverId=' + sid;
          links.push('<a href="' + esc(href) + '" data-pid="' + v.Id + '"><span class="material-icons">' + navIcon(v) + '</span><span>' + esc(v.Name) + '</span></a>');
        });
        var n = document.createElement('nav');
        n.className = 'mq-nav';
        n.setAttribute('data-uid', u);
        n.setAttribute('aria-label', 'Libraries');
        n.innerHTML = links.join('');
        $('[data-reels]', n).addEventListener('click', function (e) { e.preventDefault(); e.stopPropagation(); Reels.open(); });
        left.appendChild(n);
        toggleClass(root, 'mq-has-nav', true);
        self.marked = false;
        self.mark();
      }, function () { self.building = false; });
    },
    /* Jellyfin 12's own header on desktop and phones, drawn instead of the one above: Reels becomes a link after
       Favourites, or an icon beside Search when the links are folded into the menu */
    modern: function () {
      var bar = $('.MuiAppBar-root .MuiToolbar-root');
      if (tv() || !bar || !uid()) return;
      var fav = $('a[href*="home?tab=1"]', bar);
      var like = fav && fav.offsetParent ? fav : $('a[href*="/search"]', bar);
      var had = $('.mq-reels-link', bar);
      if (!like || (had && had.mqLike === like)) return;
      if (had) had.remove();
      var b = document.createElement('button');
      b.type = 'button';
      b.mqLike = like;
      b.className = like.className + ' mq-reels-link';
      b.title = 'Reels';
      b.setAttribute('aria-label', 'Reels');
      b.innerHTML = '<span class="material-icons" aria-hidden="true">movie_filter</span>' + (like === fav ? '<span>Reels</span>' : '');
      b.addEventListener('click', function () { Reels.open(); });
      like.parentNode.insertBefore(b, like === fav ? like.nextSibling : like);
    },
    /* The same for the older header on phones, which doesn't show the links */
    phoneButton: function () {
      var right = $('.skinHeader .headerRight');
      if (!right || $('.mq-reels-btn', right)) return;
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'headerButton headerButtonRight paper-icon-button-light mq-reels-btn';
      b.title = 'Reels';
      b.setAttribute('aria-label', 'Reels');
      b.innerHTML = '<span class="material-icons" aria-hidden="true">movie_filter</span>';
      b.addEventListener('click', function () { Reels.open(); });
      right.insertBefore(b, right.firstChild);
    },
    mark: function () {
      var h = location.hash;
      if (this.marked && h === this.lastHash) return;
      var links = $$('.mq-nav a');
      if (!links.length) return;
      this.lastHash = h;
      this.marked = true;
      var myList = /^#\/home/.test(h) && /[?&]tab=1/.test(h);
      var home = /^#\/home/.test(h) && !myList;
      links.forEach(function (a) {
        var pid = a.getAttribute('data-pid');
        var on = a.getAttribute('data-reels') ? false : pid ? h.indexOf(pid) !== -1 : a.getAttribute('data-mylist') ? myList : home;
        toggleClass(a, 'is-active', on);
      });
    }
  };

  /* TV remote: the places where Jellyfin's "nearest thing in that direction" guess lands somewhere odd.
     Only arrow keys in these spots are taken over; everything else is left to Jellyfin. */
  /* A horizontal row of tiles: home and details rows (emby-scroller), genre and season rows (scrollX) */
  var ROW = '.emby-scroller, .itemsContainer.scrollX';
  var TvNav = {
    lastCard: null, topTimers: [],
    init: function () {
      var self = this;
      window.addEventListener('keydown', function (e) { if (tv() && !videoActive) self.key(e); }, true);
      document.addEventListener('focusin', function (e) {
        if (!tv() || videoActive) return;
        if (e.target.closest && e.target.closest('.vertical-wrap .card')) self.lastCard = e.target.closest('.card');
        /* Home banner and details-page buttons: Jellyfin scrolls the page ~70-130px to "centre" them, cutting off
           the top of the banner or the title logo. Put the page back at the top once it has done so. */
        var TOP = '.mq-hero, .itemDetailPage .mainDetailButtons';
        if (e.target.closest && e.target.closest(TOP)) {
          self.topTimers.forEach(clearTimeout);
          self.topTimers = [60, 250, 500].map(function (ms) {
            return setTimeout(function () {
              if (videoActive) return;
              var a = document.activeElement;
              if (a && a.closest && a.closest(TOP) && window.scrollY > 0 && window.scrollY < 200) window.scrollTo(0, 0);
            }, ms);
          });
        }
      });
      document.addEventListener('click', function (e) {
        if (tv() && !videoActive && e.target.closest && e.target.closest('.alphaPickerButton')) self.afterLetter();
      }, true);
    },
    visible: function (el) {
      if (!el || el.disabled || el.classList.contains('hide')) return false;
      var r = el.getBoundingClientRect();
      return r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < window.innerHeight;
    },
    shown: function (el) { return !!el && !el.disabled && !!el.offsetParent; },
    centreX: function (el) { var r = el.getBoundingClientRect(); return r.left + r.width / 2; },
    nearest: function (list, x) {
      var best = null, d = Infinity, self = this;
      list.forEach(function (el) { var dd = Math.abs(self.centreX(el) - x); if (dd < d) { d = dd; best = el; } });
      return best;
    },
    page: function () { return $('.page:not(.hide)'); },
    cardsIn: function (scope) {
      if (!scope) return [];
      return $$('.card', scope).filter(function (c) {
        return !c.disabled && !c.classList.contains('hide') && c.style.display !== 'none';
      });
    },
    rows: function () {
      var pg = this.page();
      if (!pg) return [];
      return $$('.verticalSection', pg).filter(function (s) {
        return !s.classList.contains('hide') && s.offsetParent !== null && !!$(ROW + ' .card:not(.hide)', s);
      });
    },
    /* The tile next to this one in its row (dir -1 or +1), or null at the end of the row */
    beside: function (card, dir) {
      var list = this.cardsIn(card.closest(ROW));
      return list[list.indexOf(card) + dir] || null;
    },
    toolbar: function () {
      var tab = $('.page:not(.hide) .pageTabContent.is-active') || this.page();
      var b = tab && $('.btnSort, .btnFilter, .btnShuffle', tab);
      var bar = b && b.closest('.focuscontainer-x');
      if (!bar) return [];
      var self = this;
      return $$('button', bar).filter(function (x) { return self.shown(x); });
    },
    grid: function () {
      var tab = $('.page:not(.hide) .pageTabContent.is-active') || this.page();
      return tab && $('.itemsContainer.vertical-wrap', tab);
    },
    firstRow: function (cards) {
      if (!cards.length) return [];
      var top = cards[0].getBoundingClientRect().top;
      var out = [cards[0]];
      for (var i = 1; i < cards.length; i++) {
        if (Math.abs(cards[i].getBoundingClientRect().top - top) < 10) out.push(cards[i]);
        else break;
      }
      return out;
    },
    letters: function () { return $$('.page:not(.hide) .alphaPickerButton'); },
    letterFor: function (card) {
      var t = ((card.querySelector('.cardText-first') || card).textContent || '').trim().replace(/^(the|a|an)\s+/i, '');
      var c = t.charAt(0).toUpperCase();
      var all = this.letters();
      return all.filter(function (b) { return b.getAttribute('data-value') === (/[A-Z]/.test(c) ? c : '#'); })[0] || all[0];
    },

    key: function (e) {
      var dir = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' }[e.key]
        || { 38: 'up', 40: 'down', 37: 'left', 39: 'right' }[e.keyCode];
      if (!dir || e.altKey || e.ctrlKey) return;
      if ($('.dialogContainer .dialog') || $('.videoPlayerContainer')) return;
      var t = null;
      try { t = this.route(dir, document.activeElement); } catch (err) { t = null; }
      if (!t) return;
      e.preventDefault();
      e.stopPropagation();
      e.stopImmediatePropagation();
      if (t !== document.activeElement) this.go(t);
    },
    go: function (el) {
      try { el.focus({ preventScroll: false }); } catch (e) { el.focus(); }
      if (el.closest && el.closest('.skinHeader')) {
        if (el.closest('.mq-nav')) {
          try { el.scrollIntoView({ inline: 'nearest', block: 'nearest', behavior: 'auto' }); } catch (e) {}
        }
        return;
      }
      var r = el.getBoundingClientRect();
      if (r.top < 70 || r.bottom > window.innerHeight - 10) {
        try { el.scrollIntoView({ block: 'center', behavior: 'auto' }); } catch (e) { el.scrollIntoView(); }
      }
    },
    heroPlay: function () {
      var b = $('.mq-route-home .mq-hero .mq-btn--play');
      return this.shown(b) ? b : null;
    },

    route: function (dir, a) {
      var home = root.classList.contains('mq-route-home');
      /* Nothing selected yet (just opened): the first press selects something sensible */
      if (!a || a === document.body || a === root) {
        if (home) return this.heroPlay();
        var rows = this.rows();
        return rows.length ? this.cardsIn(rows[0])[0] : null;
      }
      var x = this.centreX(a);

      /* Header: Left/Right walk cleanly across all nav links and right-hand buttons (SyncPlay, Search, Profile),
         so no library link or the profile icon is ever clipped or skipped */
      if ((dir === 'left' || dir === 'right') && a.closest('.skinHeader')) {
        var hdr = a.closest('.skinHeader');
        var selfH = this;
        var hitems = $$('.headerLeft > button, .mq-nav a, .headerRight button', hdr).filter(function (el) {
          return selfH.shown(el) && el.getAttribute('tabindex') !== '-1';
        });
        var hi2 = hitems.indexOf(a);
        if (hi2 !== -1) return hitems[hi2 + (dir === 'right' ? 1 : -1)] || a;
      }
      /* Home: Down from the top menu goes to the banner's Play button */
      if (home && dir === 'down' && a.closest('.skinHeader') && window.scrollY < 100) return this.heroPlay();
      /* Home: Left/Right stay on the banner's buttons instead of jumping up to the menu */
      if (home && (dir === 'left' || dir === 'right') && a.closest('.mq-hero')) {
        var self = this;
        var hb = $$('button', a.closest('.mq-hero')).filter(function (b) {
          return self.shown(b) && b.getAttribute('tabindex') !== '-1' && !b.classList.contains('mq-dot');
        }).sort(function (p, q) { return self.centreX(p) - self.centreX(q); });
        var hi = hb.indexOf(a);
        return hi === -1 ? null : (hb[hi + (dir === 'right' ? 1 : -1)] || a);
      }
      /* Home: Down from the banner goes to the first row, whatever its tiles' positions */
      if (home && dir === 'down' && a.closest('.mq-hero')) {
        var first = this.rows()[0];
        return first ? this.nearest(this.cardsIn(first), x) : null;
      }

      /* A-Z picker: Up/Down move letter by letter, Left goes back to the grid, Right stays put */
      if (a.classList.contains('alphaPickerButton')) {
        var ls = this.letters(), i = ls.indexOf(a);
        if (dir === 'up') return ls[Math.max(0, i - 1)];
        if (dir === 'down') return ls[Math.min(ls.length - 1, i + 1)];
        if (dir === 'right') return a;
        var g = this.grid(), gc = g ? this.cardsIn(g) : [];
        if (this.lastCard && gc.indexOf(this.lastCard) !== -1 && this.visible(this.lastCard)) return this.lastCard;
        var vis = gc.filter(this.visible, this);
        return vis.length ? vis[0] : (gc[0] || null);
      }

      /* Library tabs (Movies, Suggestions, ...): Down goes to the toolbar (paging, sort, filter) when there is one */
      if (dir === 'down' && a.classList.contains('emby-tab-button')) {
        var tb = this.toolbar();
        if (tb.length) return this.nearest(tb, x);
        /* No toolbar (Suggestions, Genres, ...): the first tile of the first row */
        var r0 = this.rows()[0];
        return r0 ? this.cardsIn(r0)[0] : null;
      }
      /* A row's title link: Right/Down to the row's first tile, Up to the row above, Left stays put */
      if (a.matches('a.more, .sectionTitle-link') && a.closest('.verticalSection')) {
        var own = a.closest('.verticalSection');
        if (dir === 'left') return a;
        if (dir === 'right' || dir === 'down') return this.cardsIn(own)[0] || null;
        var rs = this.rows(), oi = rs.indexOf(own);
        return oi > 0 ? this.nearest(this.cardsIn(rs[oi - 1]), x) : null;
      }
      /* Toolbar: Up to the selected tab, Down to the first row of the grid */
      if (a.tagName === 'BUTTON' && a.closest('.focuscontainer-x')) {
        var bar = this.toolbar();
        if (bar.indexOf(a) !== -1) {
          if (dir === 'up') {
            var tabs = $$('.emby-tab-button').filter(this.visible, this);
            return $$('.emby-tab-button-active').filter(this.visible, this)[0] || this.nearest(tabs, x) || null;
          }
          if (dir === 'down') {
            var g2 = this.grid();
            var fr = g2 ? this.firstRow(this.cardsIn(g2)) : [];
            return fr.length ? this.nearest(fr, x) : null;
          }
          return null;
        }
      }

      /* Episode list on a season page: Left/Right stay put (they used to jump down to Cast & Crew) */
      if ((dir === 'left' || dir === 'right') && a.classList.contains('listItem') && a.closest('.itemsContainer.vertical-list')) return a;

      var card = a.closest('.card');
      if (!card) return null;

      /* Library grid: scan locally from current index instead of measuring every card in the grid */
      var grid = card.closest('.itemsContainer.vertical-wrap');
      if (grid) {
        var cards = this.cardsIn(grid);
        var idx = cards.indexOf(card);
        if (idx === -1) return null;
        var cr = card.getBoundingClientRect();
        if (dir === 'right') {
          var nextCard = cards[idx + 1];
          if (!nextCard || Math.abs(nextCard.getBoundingClientRect().top - cr.top) >= 10) {
            var ls2 = this.letters().filter(this.shown, this);
            return ls2.length ? this.letterFor(card) : card;
          }
          return null;
        }
        if (dir === 'up') {
          if (idx === 0 || Math.abs(cards[0].getBoundingClientRect().top - cr.top) < 10) {
            var tb2 = this.toolbar();
            return tb2.length ? this.nearest(tb2, x) : null;
          }
          var i2 = idx - 1;
          while (i2 >= 0 && Math.abs(cards[i2].getBoundingClientRect().top - cr.top) < 10) i2--;
          if (i2 < 0) return null;
          var prevTop = cards[i2].getBoundingClientRect().top;
          var prevRow = [];
          while (i2 >= 0 && Math.abs(cards[i2].getBoundingClientRect().top - prevTop) < 10) {
            prevRow.push(cards[i2]);
            i2--;
          }
          return prevRow.length ? this.nearest(prevRow, x) : null;
        }
        if (dir === 'down') {
          var j = idx + 1;
          while (j < cards.length && Math.abs(cards[j].getBoundingClientRect().top - cr.top) < 10) j++;
          if (j >= cards.length) return null;
          var nextTop = cards[j].getBoundingClientRect().top;
          var nextRow = [];
          while (j < cards.length && Math.abs(cards[j].getBoundingClientRect().top - nextTop) < 10) {
            nextRow.push(cards[j]);
            j++;
          }
          return nextRow.length ? this.nearest(nextRow, x) : null;
        }
        return null;
      }

      /* Rows: at either end, stay put instead of jumping into another row. Left from the first tile goes to
         the row's title link when it has one (e.g. a genre's "see all") */
      if ((dir === 'left' || dir === 'right') && card.closest(ROW)) {
        if (this.beside(card, dir === 'right' ? 1 : -1)) return null;
        if (dir === 'left') {
          var sec = card.closest('.verticalSection');
          var link = sec && $('a.more, .sectionTitle-link', sec);
          if (link && this.shown(link)) return link;
        }
        return card;
      }

      /* Rows (home page, details pages, genres): Up/Down go to the row above/below, keeping the same column */
      if ((dir === 'up' || dir === 'down') && card.closest(ROW)) {
        var rows2 = this.rows();
        var ri = rows2.indexOf(card.closest('.verticalSection'));
        if (ri === -1) return null;
        var target = rows2[ri + (dir === 'down' ? 1 : -1)];
        if (target) return this.nearest(this.cardsIn(target), x);
        if (dir === 'up' && home) return this.heroPlay();
        return null;
      }
      return null;
    },

    /* After a letter is picked, move to the first title once the grid has reloaded */
    afterLetter: function () {
      var self = this, g = this.grid();
      var before = g && this.cardsIn(g)[0];
      var id = before && before.getAttribute('data-id');
      var tries = 0;
      clearInterval(this.waiting);
      this.waiting = setInterval(function () {
        var gg = self.grid(), c = gg && self.cardsIn(gg)[0];
        if ((c && c.getAttribute('data-id') !== id) || ++tries > 20) {
          clearInterval(self.waiting);
          if (c && document.activeElement && document.activeElement.classList.contains('alphaPickerButton')) self.go(c);
        }
      }, 150);
    },

    /* Run on page change: skip redundant attribute writes */
    tidy: function (isHome, isDetails) {
      /* The A-Z picker and its letters are reached only on purpose (Right from the end of a row) */
      $$('.alphaPicker, .alphaPickerButton').forEach(function (b) {
        if (b.getAttribute('tabindex') !== '-1') b.setAttribute('tabindex', '-1');
      });
      /* Details pages: skip the tag, director, writer and studio links on the way down to Cast */
      if (isDetails) {
        $$('.itemDetailPage:not(.hide) .itemTags a, .itemDetailPage:not(.hide) .directors a, .itemDetailPage:not(.hide) .writers a, .itemDetailPage:not(.hide) .studios a')
          .forEach(function (l) {
            if (l.getAttribute('tabindex') !== '-1') l.setAttribute('tabindex', '-1');
          });
      }
      /* Home page opens with nothing selected: select the banner's Play button */
      var a = document.activeElement;
      if (isHome && (!a || a === document.body)) {
        var p = this.heroPlay();
        if (p) { try { p.focus({ preventScroll: true }); } catch (e) { p.focus(); } }
      }
    }
  };

  var BG_CARD_TYPES = /^(Movie|Series|Season|Episode|BoxSet|Video|MusicVideo|MusicAlbum|MusicArtist|Playlist)$/;
  var Bg = {
    el: null, layers: [], activeIdx: 0, url: '', seq: 0, timer: null, card: null,
    enabled: function () {
      if (!tv() || !CFG.tvBackdrops || videoActive) return false;
      var u = uid();
      if (!u) return false;
      try { return localStorage.getItem(u + '-enableBackdrops') !== 'false'; } catch (e) { return true; }
    },
    width: function () { return tv4k() ? 1280 : 960; },
    init: function () {
      var self = this;
      document.addEventListener('focusin', function (e) {
        if (!self.enabled()) return;
        if (root.classList.contains('mq-route-details')) return;
        var target = e.target;
        if (!target || !target.closest) return;
        if (root.classList.contains('mq-route-home') && target.closest('.mq-hero')) {
          clearTimeout(self.timer);
          self.card = null;
          if (Hero.items && Hero.items.length) self.setFromItem(Hero.items[Hero.idx]);
          return;
        }
        var card = target.closest('.card[data-id]');
        if (!card || card === self.card || card.closest('.mq-pop')) return;
        var type = card.getAttribute('data-type') || '';
        if (type && !BG_CARD_TYPES.test(type)) return;
        clearTimeout(self.timer);
        self.card = card;
        self.timer = setTimeout(function () {
          if (!self.enabled() || self.card !== card) return;
          self.fromCard(card);
        }, CFG.tvBackdropDelay);
      });
    },
    ensure: function () {
      var on = this.enabled();
      toggleClass(root, 'mq-bg-on', on);
      if (!on) { this.clear(); return false; }
      if (!this.el || !this.el.isConnected) {
        var el = document.createElement('div');
        el.className = 'mq-bg';
        el.setAttribute('aria-hidden', 'true');
        el.innerHTML = '<div class="mq-bg__layer"></div><div class="mq-bg__layer"></div><div class="mq-bg__scrim"></div>';
        document.body.appendChild(el);
        this.el = el;
        this.layers = $$('.mq-bg__layer', el);
        this.activeIdx = 0;
      }
      return true;
    },
    set: function (url) {
      if (!this.ensure()) return;
      if (!url || url === this.url) return;
      var self = this, seq = ++this.seq;
      var probe = new Image();
      probe.onload = function () {
        if (self.seq !== seq || !self.enabled() || !self.el) return;
        self.url = url;
        var nextIdx = 1 - self.activeIdx;
        var next = self.layers[nextIdx];
        var prev = self.layers[self.activeIdx];
        if (!next) return;
        next.style.backgroundImage = 'url("' + url + '")';
        requestAnimationFrame(function () {
          if (self.seq !== seq || !self.enabled()) return;
          next.classList.add('is-on');
          if (prev) prev.classList.remove('is-on');
          self.activeIdx = nextIdx;
        });
      };
      probe.src = url;
    },
    setFromItem: function (it) {
      if (!it || !this.enabled()) return;
      var u = ambientBackdropUrl(it, this.width());
      if (u) this.set(u);
    },
    fromCard: function (card) {
      var self = this;
      var id = card && card.getAttribute('data-id');
      if (!id || !this.enabled()) return;
      getItem(id).then(function (it) {
        if (!it || !self.enabled()) return;
        var u = ambientBackdropUrl(it, self.width());
        if (u) { self.set(u); return; }
        if ((it.Type === 'Episode' || it.Type === 'Season') && it.SeriesId) {
          return getItem(it.SeriesId).then(function (show) {
            if (show && self.enabled()) self.setFromItem(show);
          }, function () {});
        }
      }, function () {});
    },
    seedFromPage: function () {
      if (!this.enabled() || this.url) return;
      var page = $('.page:not(.hide)');
      if (!page) return;
      var cards = $$('.card[data-id]', page);
      for (var i = 0; i < cards.length; i++) {
        var t = cards[i].getAttribute('data-type') || '';
        if (!t || BG_CARD_TYPES.test(t)) { this.fromCard(cards[i]); return; }
      }
    },
    clear: function () {
      clearTimeout(this.timer);
      this.timer = null;
      this.card = null;
      this.seq++;
      this.url = '';
      this.layers.forEach(function (l) {
        l.classList.remove('is-on');
        l.style.backgroundImage = '';
      });
    }
  };

  function applyDefaults() {
    var u = uid();
    if (!u) return;
    if (CFG.themeSongsDefault) {
      try { if (localStorage.getItem(u + '-enableThemeSongs') === null) localStorage.setItem(u + '-enableThemeSongs', 'true'); } catch (e) {}
    }
    if (tv() && CFG.tvBackdropsDefault) {
      try { if (localStorage.getItem(u + '-enableBackdrops') === null) localStorage.setItem(u + '-enableBackdrops', 'true'); } catch (e) {}
    }
  }

  /* taste:start — pure scoring, no page or server access (tested by vitrine/taste.test.js) */
  var TasteMath = {
    DAY: 864e5,
    MAX_WEIGHTS: 120,
    MAX_SEEN: 150,
    SEEN_DAYS: 3,
    blank: function (now) { return { v: 1, t: now, w: {}, seen: {} }; },

    /* The parts of a Jellyfin item that scoring needs, so the full list stays small in memory */
    compact: function (it) {
      var people = it.People || [];
      var f = [];
      var genres = it.Genres || [];
      genres.forEach(function (g) { f.push(['g:' + g, 1 / Math.sqrt(genres.length)]); });
      people.filter(function (p) { return p.Type === 'Actor'; }).slice(0, 3).forEach(function (p) { f.push(['p:' + p.Name, 0.5]); });
      people.filter(function (p) { return p.Type === 'Director'; }).slice(0, 2).forEach(function (p) { f.push(['p:' + p.Name, 0.7]); });
      if (it.Studios && it.Studios[0]) f.push(['s:' + it.Studios[0].Name, 0.3]);
      if (it.ProductionYear) f.push(['d:' + Math.floor(it.ProductionYear / 10) * 10, 0.3]);
      f.push(['t:' + it.Type, 0.3]);
      return {
        Id: it.Id, Name: it.Name, Type: it.Type, LocalTrailerCount: it.LocalTrailerCount || 0,
        genre: genres[0] || '', f: f, rating: it.CommunityRating || 0,
        added: it.DateCreated ? Date.parse(it.DateCreated) || 0 : 0,
        liked: this.historyValue(it.UserData || {}),
        lastPlayed: it.UserData && it.UserData.LastPlayedDate ? Date.parse(it.UserData.LastPlayedDate) || 0 : 0,
        played: !!(it.UserData && it.UserData.Played)
      };
    },
    /* What the watch history says about a title: finished, rewatched, favourite or part-watched */
    historyValue: function (ud) {
      var v = 0;
      if (ud.Played) v += 0.6;
      else if (ud.PlayedPercentage > 10 || ud.PlaybackPositionTicks > 0) v += 0.4;
      if (ud.Played && ud.PlayCount > 1) v += 0.3;
      if (ud.IsFavorite) v += 1;
      return v;
    },
    /* Traits most titles share say little about taste; rare ones say more */
    rarity: function (all) {
      var df = {}, n = all.length, out = {};
      all.forEach(function (e) { e.f.forEach(function (x) { df[x[0]] = (df[x[0]] || 0) + 1; }); });
      Object.keys(df).forEach(function (k) { out[k] = Math.max(0.15, Math.min(1.6, Math.log((n + 1) / (df[k] + 1)) / 2)); });
      return out;
    },
    fade: function (ms, halfLifeDays) { return Math.pow(0.5, Math.max(0, ms) / (halfLifeDays * this.DAY)); },

    /* Starting weights from the watch history, kept on a scale that Reels signals can still outweigh */
    prior: function (all, now) {
      var w = {}, top = 0, n = 0, self = this;
      all.forEach(function (e) {
        if (!e.liked) return;
        n++;
        var v = e.liked * (e.lastPlayed ? Math.max(0.3, self.fade(now - e.lastPlayed, 180)) : 0.6);
        e.f.forEach(function (x) { w[x[0]] = (w[x[0]] || 0) + v * x[1]; });
      });
      Object.keys(w).forEach(function (k) { top = Math.max(top, w[k]); });
      if (!top) return w;
      var scale = 2.5 * Math.min(1, n / 8) / top;
      Object.keys(w).forEach(function (k) { w[k] *= scale; });
      return w;
    },
    aged: function (p, now, halfLifeDays) {
      var f = this.fade(now - p.t, halfLifeDays), out = { v: 1, t: Math.max(now, p.t), w: {}, seen: {} }, self = this;
      Object.keys(p.w).forEach(function (k) { out.w[k] = p.w[k] * f; });
      Object.keys(p.seen).forEach(function (k) { if (now - p.seen[k] < self.SEEN_DAYS * self.DAY) out.seen[k] = p.seen[k]; });
      return out;
    },
    deltas: function (e, value) {
      var d = {};
      e.f.forEach(function (x) { d[x[0]] = value * x[1]; });
      return d;
    },
    add: function (w, d) {
      Object.keys(d).forEach(function (k) { w[k] = Math.max(-6, Math.min(6, (w[k] || 0) + d[k])); });
      return w;
    },
    /* Keep the strongest weights and the latest titles, so the saved profile stays a few KB */
    trim: function (p) {
      var keep = function (o, n, rank) {
        var out = {};
        Object.keys(o).sort(function (a, b) { return rank(o[b]) - rank(o[a]); }).slice(0, n).forEach(function (k) { out[k] = o[k]; });
        return out;
      };
      var w = keep(p.w, this.MAX_WEIGHTS, Math.abs);
      Object.keys(w).forEach(function (k) { w[k] = Math.round(w[k] * 1000) / 1000; if (!w[k]) delete w[k]; });
      return { v: 1, t: p.t, w: w, seen: keep(p.seen, this.MAX_SEEN, Number) };
    },
    match: function (e, w, rare) {
      var sum = 0, norm = 0;
      e.f.forEach(function (x) { var s = x[1] * (rare[x[0]] || 1); sum += (w[x[0]] || 0) * s; norm += s * s; });
      return norm ? sum / Math.sqrt(norm) : 0;
    },
    score: function (e, w, seen, rare, now) {
      var s = Math.tanh(this.match(e, w, rare) / 2);
      if (e.rating) s += Math.max(-0.12, Math.min(0.12, (e.rating - 6.5) * 0.06));
      if (e.added && now - e.added < 30 * this.DAY) s += 0.08;
      if (seen[e.Id]) s -= 1.2 * Math.max(0, 1 - (now - seen[e.Id]) / (this.SEEN_DAYS * this.DAY));
      return s;
    },
    /* Choose the next title. o: { w, seen, rare, now, recent: main genres shown so far, wildcard, rand } */
    pick: function (list, o) {
      if (!list.length) return null;
      var self = this, a = o.recent[o.recent.length - 1], b = o.recent[o.recent.length - 2];
      if (a && a === b) {
        var other = list.filter(function (e) { return e.genre !== a; });
        if (other.length) list = other;
      }
      if (!Object.keys(o.w).length) return { e: list[Math.floor(o.rand() * list.length)], wild: false };
      if (o.rand() < o.wildcard) {
        var fresh = list.filter(function (e) { return !o.seen[e.Id]; });
        if (fresh.length) list = fresh;
        return { e: list[Math.floor(o.rand() * list.length)], wild: true };
      }
      var p = list.map(function (e) { return Math.exp(self.score(e, o.w, o.seen, o.rare, o.now) / 0.2); });
      var r = o.rand() * p.reduce(function (x, y) { return x + y; }, 0);
      for (var i = 0; i < list.length - 1; i++) { r -= p[i]; if (r <= 0) break; }
      return { e: list[i], wild: false };
    },
    /* The genre or person that did most to put this title here, if anything clearly did */
    reason: function (e, w, rare) {
      var best = '', top = 0;
      e.f.forEach(function (x) {
        if (!/^[gp]:/.test(x[0]) || !(w[x[0]] >= 0.5)) return;
        var c = w[x[0]] * x[1] * (rare[x[0]] || 1);
        if (c > top) { top = c; best = x[0].slice(2); }
      });
      return best;
    }
  };
  /* taste:end */

  /* What Reels has learned about the signed-in user. Kept in that user's Jellyfin display preferences so it follows them
     between devices, with a copy in this browser. Changes since the last save wait in "pending". */
  var PREF_ID = 'vitrine-reels', PREF_APP = 'vitrine';
  var Taste = {
    user: null, saved: null, pending: null, history: {}, rare: {}, saveT: null, saving: null,
    on: function () { return store.get('reelsPersonal-' + uid(), CFG.reels.personalise); },
    fresh: function () { return { w: {}, seen: {} }; },
    valid: function (p) { return p && p.v === 1 && p.w && p.seen && p.t ? p : TasteMath.blank(Date.now()); },
    load: function () {
      var self = this, u = uid();
      if (this.user !== u) {
        this.user = u;
        var c = store.get('taste-' + u, null) || {};
        this.saved = this.valid(c.saved);
        this.pending = c.pending && c.pending.w && c.pending.seen ? c.pending : this.fresh();
      }
      return api().getDisplayPreferences(PREF_ID, u, PREF_APP).then(function (d) {
        if (self.user !== u) return;
        self.saved = self.valid(self.parse(d));
        self.cache();
      }).catch(function () {});
    },
    parse: function (d) { try { return JSON.parse(d.CustomPrefs.reels); } catch (e) { return null; } },
    cache: function () { store.set('taste-' + this.user, { saved: this.saved, pending: this.pending }); },
    merged: function (base, pend, now) {
      var p = TasteMath.aged(base, now, CFG.reels.halfLifeDays);
      TasteMath.add(p.w, pend.w);
      Object.keys(pend.seen).forEach(function (k) { p.seen[k] = Math.max(p.seen[k] || 0, pend.seen[k]); });
      return p;
    },
    /* Watch history plus everything learned: what the next pick is based on */
    now: function () {
      var p = this.merged(this.saved, this.pending, Date.now());
      if (!this.on()) return { w: {}, seen: {} };
      TasteMath.add(p.w, this.history);
      return p;
    },
    learn: function (e, kind, sign) {
      if (!this.on() || !this.pending) return;
      TasteMath.add(this.pending.w, TasteMath.deltas(e, CFG.reels.signals[kind] * (sign || 1)));
      this.later();
    },
    shown: function (e) { if (this.on() && this.pending) { this.pending.seen[e.Id] = Date.now(); this.later(); } },
    later: function () {
      var self = this;
      this.cache();
      if (!this.saveT) this.saveT = setTimeout(function () { self.save(); }, 60000);
    },
    /* Re-read first, then add only this device's changes, so two devices don't overwrite each other */
    save: function () {
      var self = this, u = this.user;
      clearTimeout(this.saveT);
      this.saveT = null;
      if (this.saving || !u || u !== uid() || !this.pending) return this.saving || Promise.resolve();
      if (!Object.keys(this.pending.w).length && !Object.keys(this.pending.seen).length) return Promise.resolve();
      var sent = this.pending;
      this.saving = api().getDisplayPreferences(PREF_ID, u, PREF_APP).then(function (d) {
        var p = TasteMath.trim(self.merged(self.valid(self.parse(d)), sent, Date.now()));
        d.CustomPrefs = d.CustomPrefs || {};
        d.CustomPrefs.reels = JSON.stringify(p);
        /* From here new signals collect separately; they are put back together if the save fails */
        if (self.user === u) self.pending = self.fresh();
        return api().updateDisplayPreferences(PREF_ID, d, u, PREF_APP).then(function () {
          if (self.user === u) self.saved = p;
        }, function (e) {
          if (self.user === u) {
            TasteMath.add(self.pending.w, sent.w);
            self.pending.seen = Object.assign({}, sent.seen, self.pending.seen);
          }
          throw e;
        });
      }).catch(function (e) { console.warn('[Vitrine] Reels taste not saved, will retry', e); }).then(function () {
        self.saving = null;
        if (self.user === u) self.cache();
      });
      return this.saving;
    },
    reset: function () {
      var self = this, u = uid();
      return Promise.resolve(this.saving).then(function () {
        return api().getDisplayPreferences(PREF_ID, u, PREF_APP);
      }).then(function (d) {
        d.CustomPrefs = d.CustomPrefs || {};
        var p = TasteMath.blank(Date.now());
        d.CustomPrefs.reels = JSON.stringify(p);
        return api().updateDisplayPreferences(PREF_ID, d, u, PREF_APP).then(function () {
          clearTimeout(self.saveT);
          self.saveT = null;
          self.user = u; self.saved = p; self.pending = self.fresh();
          self.cache();
        });
      });
    }
  };

  /* Reels: a full-screen feed of trailers. One video at a time; the titles either side only have artwork loaded. */
  var Reels = {
    el: null, track: null, yt: null, all: [], feed: [], cur: 0, slides: {}, startT: null, startedAt: 0, token: null,
    fails: 0, idle: 0, counted: {}, pushed: false, prev: null, afterPop: null,

    init: function () {
      var self = this;
      window.addEventListener('keydown', function (e) { if (self.el) self.key(e); }, true);
      window.addEventListener('popstate', function () {
        if (self.afterPop) { var f = self.afterPop; self.afterPop = null; f(); }
        else if (self.el) self.close({ stay: true, focus: true });
      });
    },

    /* The whole library in one request: it gives the feed, the watch history and how common each trait is */
    load: function () {
      var self = this;
      var items = api().getItems(uid(), {
        Recursive: true, IncludeItemTypes: 'Movie,Series', SortBy: 'Random', Limit: 1500,
        Fields: 'Genres,People,Studios,LocalTrailerCount,CommunityRating,ProductionYear,DateCreated',
        EnableUserData: true, EnableImages: false
      }).then(function (r) { return (r.Items || []).map(function (i) { return TasteMath.compact(i); }); });
      return Promise.all([items, Taste.load()]).then(function (r) {
        self.all = r[0].filter(function (e) { return e.LocalTrailerCount > 0 && !e.played; });
        Taste.rare = TasteMath.rarity(r[0]);
        Taste.history = TasteMath.prior(r[0], Date.now());
      });
    },

    open: function () {
      var self = this;
      if (this.el || videoActive || !uid()) return;
      this.prev = document.activeElement;
      Pop.close(true);
      Hero.suspend();
      Details.leave();
      Theme.stop(true);
      var el = this.el = document.createElement('div');
      el.className = 'mq-reels';
      el.tabIndex = -1;
      el.setAttribute('role', 'dialog');
      el.setAttribute('aria-modal', 'true');
      el.setAttribute('aria-label', 'Reels');
      /* The hidden .dialogContainer tells the Jellyfin TV+ app that Back should close this, not leave the page */
      el.innerHTML = '<div class="dialogContainer" style="display:none !important"></div><div class="mq-reels__track"></div>' +
        '<div class="mq-reels__msg">Loading trailers\u2026</div>' +
        '<button class="mq-round mq-reels__close" type="button" title="Close" aria-label="Close Reels"><span class="material-icons">close</span></button>' +
        '<div class="mq-reels__arrows"><button class="mq-round" type="button" data-dir="-1" title="Previous" aria-label="Previous trailer"><span class="material-icons">keyboard_arrow_up</span></button>' +
        '<button class="mq-round" type="button" data-dir="1" title="Next" aria-label="Next trailer"><span class="material-icons">keyboard_arrow_down</span></button></div>';
      this.track = $('.mq-reels__track', el);
      this.feed = []; this.slides = {}; this.cur = 0; this.fails = 0; this.idle = 0; this.counted = {}; this.afterPop = null;
      $('.mq-reels__close', el).addEventListener('click', function () { self.close({ focus: true }); });
      $$('.mq-reels__arrows button', el).forEach(function (b) {
        b.addEventListener('click', function () { self.go(Number(b.getAttribute('data-dir'))); });
      });
      this.gestures(el);
      /* Jellyfin's TV layout scrolls whatever contains the focused button; the feed must stay put */
      el.addEventListener('scroll', function (e) { e.target.scrollTop = 0; e.target.scrollLeft = 0; }, true);
      document.body.appendChild(el);
      toggleClass(root, 'mq-reels-open', true);
      el.focus({ preventScroll: true });
      /* Browser and phone Back closes Reels. The TV remote's Back arrives as a key instead. */
      this.pushed = !tv();
      if (this.pushed) history.pushState(Object.assign({}, history.state, { mqReels: 1 }), '', location.href);
      this.load().then(function () {
        if (self.el !== el) return;
        if (!self.extend()) { self.message('No unwatched titles with a trailer on the server.'); return; }
        self.message('');
        self.arrive();
      }).catch(function (e) {
        console.warn('[Vitrine] Reels', e);
        if (self.el === el) self.message('Reels couldn\u2019t load. Close it and try again.');
      });
    },

    /* o.stay: leave the browser history alone (something else is already navigating). o.then: run once closed. */
    close: function (o) {
      o = o || {};
      if (!this.el) return;
      this.stop();
      this.el.remove();
      this.el = this.track = null;
      this.slides = {}; this.all = []; this.feed = [];
      toggleClass(root, 'mq-reels-open', false);
      Taste.save();
      var prev = this.prev, done = function () {
        if (o.focus && prev && prev.isConnected) { try { prev.focus({ preventScroll: true }); } catch (e) {} }
        if (o.then) o.then();
        else if (!videoActive) setTimeout(route, 80);
      };
      this.prev = null;
      if (this.pushed && !o.stay) {
        this.afterPop = done;
        history.back();
      } else done();
      this.pushed = false;
    },

    message: function (t) { var m = this.el && $('.mq-reels__msg', this.el); if (m) { m.textContent = t; m.style.display = t ? '' : 'none'; } },

    /* Make sure there is a title after the current one. Picking one at a time means each choice uses the latest signals. */
    extend: function () {
      if (!this.all.length) return false;
      while (this.feed.length < this.cur + 2) {
        var used = {}, feed = this.feed;
        /* Every title once before any comes round again */
        feed.slice(feed.length - (feed.length % this.all.length)).forEach(function (x) { used[x.e.Id] = 1; });
        var last = feed.length ? feed[feed.length - 1].e.Id : '';
        var left = this.all.filter(function (e) { return !used[e.Id] && (e.Id !== last); });
        if (!left.length) { if (feed.length) return true; left = this.all; }
        var p = Taste.now();
        var x = TasteMath.pick(left, {
          w: p.w, seen: p.seen, rare: Taste.rare, now: Date.now(), wildcard: CFG.reels.wildcard, rand: Math.random,
          recent: feed.slice(-2).map(function (y) { return y.e.genre; })
        });
        x.why = x.wild ? 'Something different' : TasteMath.reason(x.e, p.w, Taste.rare);
        if (x.why && !x.wild) x.why = 'Because you like ' + x.why;
        feed.push(x);
      }
      return true;
    },

    go: function (dir, auto) {
      if (!this.el || !this.feed.length || videoActive) return;
      var to = this.cur + dir;
      if (to < 0 || to >= this.feed.length) return;
      var x = this.feed[this.cur];
      if (auto) this.idle++;
      else {
        this.idle = 0;
        if (dir > 0 && Date.now() - this.startedAt < CFG.reels.quickSkip) this.count(x, 'skip');
      }
      this.stop();
      this.cur = to;
      this.extend();
      this.arrive();
    },
    /* Watching or skipping counts once per title each time Reels is open */
    count: function (x, kind) {
      if (this.counted[x.e.Id]) return;
      this.counted[x.e.Id] = 1;
      Taste.learn(x.e, kind);
    },

    arrive: function () {
      var self = this, i, keep = {};
      for (i = Math.max(0, this.cur - 1); i <= Math.min(this.feed.length - 1, this.cur + 1); i++) {
        keep[i] = 1;
        if (!this.slides[i]) this.slides[i] = this.slide(this.feed[i]);
      }
      var focused = this.el.contains(document.activeElement) && document.activeElement.getAttribute('data-act');
      Object.keys(this.slides).forEach(function (k) {
        var s = self.slides[k];
        if (!keep[k]) { s.remove(); delete self.slides[k]; return; }
        self.place(s, Number(k) - self.cur);
        s.classList.remove('is-playing');
        s.setAttribute('aria-hidden', String(Number(k) !== self.cur));
        $$('button', s).forEach(function (b) { b.tabIndex = Number(k) === self.cur ? 0 : -1; });
      });
      if (tv() || focused) {
        var b = $('[data-act="' + (focused || 'play') + '"]', this.slides[this.cur]);
        if (b) b.focus({ preventScroll: true });
      }
      $('.mq-reels__arrows [data-dir="-1"]', this.el).disabled = this.cur === 0;
      this.startedAt = Date.now();
      Taste.shown(this.feed[this.cur].e);
      clearTimeout(this.startT);
      this.startT = setTimeout(function () { self.start(); }, CFG.reels.startDelay);
    },
    place: function (s, off) { s.style.transform = 'translate3d(0,' + (off * 100) + '%,0)'; s.style.visibility = ''; },

    slide: function (x) {
      var self = this, s = document.createElement('section');
      s.className = 'mq-reel';
      s.innerHTML =
        '<div class="mq-reel__art"></div><div class="mq-reel__stage"><div class="mq-reel__img"></div><div class="mq-reel__frame"></div></div>' +
        '<div class="mq-reel__shade"></div><div class="mq-reel__info"><div class="mq-reel__text"></div><div class="mq-btns">' +
        '<button class="mq-btn mq-reel__play" type="button" data-act="play"><span class="material-icons">play_arrow</span><span>Play</span></button>' +
        '<button class="mq-btn mq-btn--info" type="button" data-act="info"><span class="material-icons">info_outline</span><span>More Info</span></button>' +
        '<button class="mq-round" type="button" data-act="list" title="Add to My List" aria-label="My List"><span class="material-icons">add</span></button>' +
        '<button class="mq-round mq-mute-btn" type="button" data-act="mute" title="Sound" aria-label="Sound"><span class="material-icons">volume_off</span></button>' +
        '</div></div>';
      $('.mq-reel__text', s).innerHTML = '<h2 class="mq-reel__title">' + esc(x.e.Name) + '</h2>';
      this.track.appendChild(s);
      setMuteIcons();
      $('[data-act="mute"]', s).addEventListener('click', toggleMute);
      getItem(x.e.Id).then(function (it) { if (s.isConnected) self.fill(s, x, it); }, function () {});
      return s;
    },
    fill: function (s, x, it) {
      var self = this;
      var bg = backdropUrl(it, tv() ? (tv4k() ? 1920 : 1280) : touch ? 1280 : 1920);
      if (bg) {
        $('.mq-reel__img', s).style.backgroundImage = 'url("' + bg + '")';
        if (!tv()) $('.mq-reel__art', s).style.backgroundImage = 'url("' + backdropUrl(it, 480) + '")';
      }
      var lg = logoUrl(it, tv() ? (tv4k() ? 700 : 550) : 700);
      var meta = metaBits(it);
      if (it.OfficialRating) meta.push('<span class="mq-badge">' + esc(it.OfficialRating) + '</span>');
      if (it.Genres && it.Genres.length) meta.push(esc(it.Genres.slice(0, 3).join(' \u2022 ')));
      $('.mq-reel__text', s).innerHTML =
        (x.why ? '<div class="mq-reel__why">' + esc(x.why) + '</div>' : '') +
        (lg ? '<img class="mq-reel__logo" src="' + esc(lg) + '" alt="' + esc(it.Name) + '">' : '<h2 class="mq-reel__title">' + esc(it.Name) + '</h2>') +
        '<div class="mq-reel__meta">' + meta.join('<span class="mq-sep">|</span>') + '</div>' +
        '<p class="mq-reel__overview">' + esc((it.Overview || '').replace(/<[^>]*>/g, ' ')) + '</p>';
      var ud = it.UserData || {};
      if (ud.PlaybackPositionTicks > 0) $('[data-act="play"] span:last-child', s).textContent = 'Resume';
      $('[data-act="play"]', s).addEventListener('click', function () {
        Taste.learn(x.e, 'play');
        self.close({ then: function () { play(it); } });
      });
      $('[data-act="info"]', s).addEventListener('click', function () {
        Taste.learn(x.e, 'info');
        self.close({ then: function () { openDetails(it); } });
      });
      var lb = $('[data-act="list"]', s);
      var mark = function (on) {
        lb.classList.toggle('is-on', on);
        lb.title = on ? 'Remove from My List' : 'Add to My List';
        lb.firstChild.textContent = on ? 'done' : 'add';
      };
      mark(!!ud.IsFavorite);
      lb.addEventListener('click', function () {
        var on = !lb.classList.contains('is-on');
        self.idle = 0;
        api().updateFavoriteStatus(uid(), it.Id, on).then(function (r) {
          it.UserData = Object.assign(it.UserData || {}, r || { IsFavorite: on });
          mark(on);
          Taste.learn(x.e, 'list', on ? 1 : -1);
        }, function () {});
      });
    },

    start: function () {
      var self = this, x = this.feed[this.cur], s = this.slides[this.cur];
      if (!this.el || !x || !s || this.yt || document.hidden || videoActive) return;
      var token = this.token = {};
      var fail = function () {
        if (self.token !== token) return;
        self.stop();
        if (++self.fails >= 4) { self.message('Trailers aren\u2019t playing right now. You can still browse and start titles.'); return; }
        self.go(1, true);
      };
      localTrailer(x.e).then(function (src) {
        if (self.token !== token || !self.el || document.hidden) return;
        if (!src) { fail(); return; }
        self.yt = makePlayer($('.mq-reel__frame', s), src, {
          onPlay: function () { if (self.yt) self.yt.mute(muted()); },
          onReveal: function () { self.fails = 0; self.message(''); s.classList.add('is-playing'); },
          onEnd: function () {
            /* After several in a row with no input, nobody may be watching: keep playing but stop counting */
            if (self.idle < 3) self.count(x, 'complete');
            self.go(1, true);
          },
          onFail: fail
        });
      });
    },
    stop: function () {
      clearTimeout(this.startT);
      this.token = null;
      if (this.yt) { this.yt.destroy(); this.yt = null; }
    },
    visibility: function () {
      if (document.hidden) { if (this.yt) this.yt.pause(); else this.stop(); Taste.save(); }
      else if (this.yt) this.yt.play();
      else this.start();
    },

    /* Everything the remote or keyboard does here stays here, so Jellyfin doesn't move focus behind Reels */
    key: function (e) {
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      var k = e.key, c = e.keyCode, a = document.activeElement;
      var inside = this.el.contains(a) && a !== this.el;
      var use = true;
      if (k === 'Escape' || k === 'GoBack' || k === 'BrowserBack' || c === 27 || c === 461) this.close({ focus: true });
      else if (k === 'ArrowDown' || k === 'PageDown' || c === 40) this.step(1, e.repeat);
      else if (k === 'ArrowUp' || k === 'PageUp' || c === 38) this.step(-1, e.repeat);
      else if (k === 'ArrowLeft' || c === 37) this.move(-1, false);
      else if (k === 'ArrowRight' || c === 39) this.move(1, false);
      else if (k === 'Tab') this.move(e.shiftKey ? -1 : 1, true);
      else if (k === 'm' || k === 'M') toggleMute();
      else if ((k === 'Enter' || k === ' ') && !inside) this.move(0, false);
      else use = false;
      if (use) e.preventDefault();
      e.stopPropagation();
      e.stopImmediatePropagation();
    },
    step: function (dir, repeat) {
      var now = Date.now();
      if (repeat && now - (this.stepAt || 0) < 350) return;
      this.stepAt = now;
      this.go(dir);
    },
    move: function (dir, wrap) {
      var list = $$('[data-act]', this.slides[this.cur] || this.el);
      if (!tv()) list = list.concat($$('.mq-reels__arrows button, .mq-reels__close', this.el));
      list = list.filter(function (b) { return !b.disabled && b.offsetParent; });
      if (!list.length) return;
      var i = list.indexOf(document.activeElement);
      i = i === -1 ? 0 : i + dir;
      i = wrap ? (i + list.length) % list.length : Math.max(0, Math.min(list.length - 1, i));
      list[i].focus({ preventScroll: true });
    },

    gestures: function (el) {
      var self = this, lastEvt = 0, stepAt = 0, stepped = false, acc = 0;
      /* One step per wheel turn or trackpad swipe, ignoring the swipe's run-on */
      el.addEventListener('wheel', function (e) {
        e.preventDefault();
        if (e.ctrlKey) return;
        var now = Date.now();
        if (now - lastEvt > 180) { stepped = false; acc = 0; }
        else if (stepped && now - stepAt > 900) { stepped = false; acc = 0; }
        lastEvt = now;
        acc += e.deltaMode ? e.deltaY * 30 : e.deltaY;
        if (stepped || Math.abs(acc) < 24) return;
        stepped = true;
        stepAt = now;
        self.go(acc > 0 ? 1 : -1);
      }, { passive: false });
      var y0 = null, t0 = 0, dy = 0;
      var drag = function (v) { if (self.track) self.track.style.transform = v ? 'translate3d(0,' + v + 'px,0)' : ''; };
      el.addEventListener('touchstart', function (e) {
        y0 = e.touches.length === 1 ? e.touches[0].clientY : null;
        t0 = Date.now(); dy = 0;
      }, { passive: true });
      el.addEventListener('touchmove', function (e) {
        if (y0 === null) return;
        e.preventDefault();
        dy = e.touches[0].clientY - y0;
        if (Math.abs(dy) > 8) { toggleClass(el, 'is-dragging', true); drag(dy > 0 && self.cur === 0 ? dy / 4 : dy); }
      }, { passive: false });
      var end = function (e) {
        if (y0 === null) return;
        y0 = null;
        toggleClass(el, 'is-dragging', false);
        drag(0);
        var fast = Math.abs(dy) > 30 && Math.abs(dy) / Math.max(1, Date.now() - t0) > 0.35;
        if (e.type === 'touchend' && (fast || Math.abs(dy) > window.innerHeight * 0.18)) self.go(dy < 0 ? 1 : -1);
      };
      el.addEventListener('touchend', end);
      el.addEventListener('touchcancel', end);
    }
  };

  /* Vitrine's own switches, at the end of Jellyfin's Settings > Display page. They apply straight away. */
  var Settings = {
    mount: function () {
      if (!/^#\/mypreferencesdisplay/.test(location.hash)) return;
      var form = $('.page:not(.hide) form') || $('form');
      if (!form || !form.parentNode || $('.mq-settings')) return;
      var el = document.createElement('section');
      el.className = 'mq-settings';
      el.innerHTML = '<h2>Vitrine</h2>';
      if (tv()) {
        this.toggle(el, 'Trailers in previews', 'Play the trailer in the card that opens beside a selected title. Applies to this TV.',
          tvPreviewTrailers, function (on) { store.set('tvPreviewTrailers', on); });
      }
      this.toggle(el, 'Personalise Reels', 'Show more of what you like, based on what you watch and what you do in Reels. Applies to you on this device.',
        function () { return Taste.on(); }, function (on) { store.set('reelsPersonal-' + uid(), on); });
      var b = this.row(el, 'Reset Reels taste', 'Forget what Reels has learned from you on all devices. Your watch history still counts.');
      b.addEventListener('click', function () {
        var t = $('.mq-setting__state', b);
        t.textContent = 'Resetting\u2026';
        Taste.reset().then(function () { t.textContent = 'Done'; }, function () { t.textContent = 'Failed, try again'; });
      });
      form.parentNode.insertBefore(el, form.nextSibling);
    },
    row: function (el, name, help) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'mq-setting';
      b.innerHTML = '<span class="mq-setting__text"><span>' + esc(name) + '</span><small>' + esc(help) + '</small></span><span class="mq-setting__state"></span>';
      el.appendChild(b);
      return b;
    },
    toggle: function (el, name, help, get, set) {
      var b = this.row(el, name, help);
      b.setAttribute('role', 'switch');
      var draw = function () { b.setAttribute('aria-checked', String(!!get())); $('.mq-setting__state', b).textContent = get() ? 'On' : 'Off'; };
      b.addEventListener('click', function () { set(!get()); draw(); });
      draw();
    }
  };

  var lastLibCount = -1, lastLibFirst = null;
  function tagLibraryRow() {
    var secs = $$('#homeTab .verticalSection');
    if (secs.length === lastLibCount && secs[0] === lastLibFirst) return;
    lastLibCount = secs.length;
    lastLibFirst = secs[0] || null;
    secs.forEach(function (s) {
      toggleClass(s, 'mq-libs', !!s.querySelector('.card[data-type="CollectionFolder"], .card[data-type="UserView"]'));
    });
  }

  var cachedHeader = null, lastSolid = null;
  function headerState() {
    if (!cachedHeader || !cachedHeader.isConnected) {
      cachedHeader = $('.skinHeader');
      lastSolid = null;
    }
    if (!cachedHeader) return;
    var clear = root.classList.contains('mq-route-home') || root.classList.contains('mq-route-details');
    var solid = !clear || window.scrollY > 30;
    if (solid !== lastSolid) {
      lastSolid = solid;
      cachedHeader.classList.toggle('mq-solid', solid);
    }
  }

  function route() {
    if (!uid()) {
      Bg.clear();
      toggleClass(root, 'mq-bg-on', false);
      return;
    }
    var playing = isVideoOpen();
    setVideoActive(playing);
    if (playing || Reels.el) return;
    detectTvRes();
    var h = location.hash;
    var homeTab = $('#indexPage:not(.hide) #homeTab.is-active');
    var isHome = !!homeTab && /^#\/home/.test(h);
    var isDetails = /^#\/details/.test(h) && !!$('.itemDetailPage:not(.hide)');
    toggleClass(root, 'mq-route-home', isHome);
    toggleClass(root, 'mq-route-details', isDetails);
    applyDefaults();
    if (tv()) Bg.ensure();
    if (isHome) { Hero.mount(homeTab); tagLibraryRow(); } else Hero.suspend();
    if (isDetails) Details.enter(); else { Details.leave(); Theme.stop(); }
    if (tv() && !isHome && !isDetails) Bg.seedFromPage();
    Nav.build();
    Nav.phoneButton();
    Nav.modern();
    Nav.mark();
    headerState();
    if (tv()) TvNav.tidy(isHome, isDetails);
    Settings.mount();
  }

  /* Called by the Jellyfin TV+ app just before its native player starts: no trailer or theme song may keep playing */
  window.__vitrineStop = stopAllMedia;

  /* Hook called by JellyfinTV MainActivity.onTrimMemory() under Android memory pressure */
  window.__marqueeTrim = function () {
    itemCache.clear();
    localTrailers.clear();
    if (videoActive || tv()) {
      Pop.close(true);
      if (videoActive || !Hero.visible) Hero.stopTrailer();
      if (videoActive) Bg.clear();
    }
  };

  function boot() {
    if (!window.ApiClient || !document.body) { setTimeout(boot, 400); return; }
    loadFont();
    initSound();
    Pop.init();
    Media.init();
    Reels.init();
    TvNav.init();
    Bg.init();
    var PLAY_SEL = '.btnPlay, .btnResume, .btnShuffle, .btnPlayTrailer, .btnInstantMix, [data-action="play"], [data-action="resume"], [data-action="playallfromhere"], .mq-btn--play, .mq-round--play';
    document.addEventListener('click', function (e) {
      if (e.target.closest && e.target.closest(PLAY_SEL)) stopAllMedia();
    }, true);
    document.addEventListener('keydown', function (e) {
      if ((e.key === 'Enter' || e.key === ' ') && e.target && e.target.closest && e.target.closest(PLAY_SEL)) stopAllMedia();
    }, true);
    ['loadstart', 'play'].forEach(function (ev) {
      document.addEventListener(ev, function (e) {
        var t = e.target;
        if (t && (t.tagName === 'VIDEO' || t.tagName === 'AUDIO') && t.closest && t.closest('.videoPlayerContainer')) {
          setVideoActive(true);
        }
      }, true);
    });
    var queued = null;
    var soon = function () { clearTimeout(queued); queued = setTimeout(route, 80); };
    ['ended', 'emptied'].forEach(function (ev) {
      document.addEventListener(ev, function (e) {
        var t = e.target;
        if (t && t.tagName === 'VIDEO' && t.closest && t.closest('.videoPlayerContainer')) soon();
      }, true);
    });
    window.addEventListener('hashchange', function () { Pop.close(true); Reels.close({ stay: true }); soon(); });
    document.addEventListener('viewshow', soon);
    var scrollRaf = 0;
    window.addEventListener('scroll', function () {
      if (videoActive || scrollRaf) return;
      scrollRaf = requestAnimationFrame(function () {
        scrollRaf = 0;
        if (videoActive) return;
        headerState();
        Hero.visibility();
        Details.visibility();
      });
    }, { passive: true });
    window.addEventListener('resize', function () { if (!videoActive) Hero.layout(); });
    document.addEventListener('visibilitychange', function () {
      if (document.hidden) Theme.stop(true);
      if (Reels.el) { Reels.visibility(); return; }
      if (!videoActive) { Hero.visibility(); Details.visibility(); }
    });
    startWatchdog();
    route();
  }
  boot();
})();
