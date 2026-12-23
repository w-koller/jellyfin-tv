/* Jellyfin TV NativeShell & Media3 ExoPlayer plugin bridge (injected before jellyfin-web boots). */
(function () {
  'use strict';
  if (window.__jellyfinTvShell) return;
  window.__jellyfinTvShell = true;

  var host = window.JellyfinTvHost;
  var info = { deviceId: 'jellyfintv', deviceName: 'Jellyfin TV+', appName: 'Jellyfin TV+', appVersion: '', nativePlayer: true };
  try {
    if (host && host.getDeviceInfo) info = JSON.parse(host.getDeviceInfo());
  } catch (e) {}

  var FEATURES = [
    'displaylanguage',
    'exit',
    'htmlaudioautoplay',
    'htmlvideoautoplay',
    'physicalvolumecontrol',
    'remotecontrol',
    'subtitleappearancesettings',
    'subtitleburnsettings'
  ];

  /* forceStereoAac: this TV can't play the item's sound, so have the server convert it (video is still copied) */
  function buildExoDeviceProfile(forceStereoAac) {
    var limit1080 = false;
    var stereo = !!forceStereoAac;
    try { stereo = stereo || !!(host && host.isStereoOutput && host.isStereoOutput()); } catch (e) {}
    try { limit1080 = !!(host && host.isLimit1080p && host.isLimit1080p()); } catch (e) {}
    var maxW = limit1080 ? 1920 : 3840;
    var maxH = limit1080 ? 1080 : 2160;
    return {
      Name: 'Jellyfin TV ExoPlayer',
      MaxStreamingBitrate: 120000000,
      MaxStaticBitrate: 120000000,
      MusicStreamingTranscodingBitrate: 384000,
      DirectPlayProfiles: forceStereoAac ? [] : [
        {
          Container: 'mkv,mp4,m4v,webm,ts,mov',
          Type: 'Video',
          VideoCodec: 'h264,hevc,vp9,av1,vp8,mpeg2video,mpeg4',
          AudioCodec: 'aac,ac3,eac3,opus,flac,mp3,vorbis,pcm_s16le,pcm_s24le'
        },
        {
          Container: 'mp3,aac,m4a,flac,opus,ogg,wav',
          Type: 'Audio'
        }
      ],
      TranscodingProfiles: [
        {
          Container: 'ts',
          Type: 'Video',
          VideoCodec: 'hevc,h264',
          AudioCodec: forceStereoAac ? 'aac' : 'aac,ac3,eac3,mp3',
          Context: 'Streaming',
          Protocol: 'hls',
          MaxAudioChannels: stereo ? '2' : '6',
          MinSegments: '1',
          BreakOnNonKeyFrames: true
        },
        {
          Container: 'aac',
          Type: 'Audio',
          AudioCodec: 'aac',
          Context: 'Streaming',
          Protocol: 'http',
          MaxAudioChannels: '2'
        }
      ],
      CodecProfiles: [
        {
          Type: 'Video',
          Conditions: [
            { Condition: 'LessThanEqual', Property: 'Width', Value: String(maxW), IsRequired: false },
            { Condition: 'LessThanEqual', Property: 'Height', Value: String(maxH), IsRequired: false }
          ]
        }
      ],
      SubtitleProfiles: [
        { Format: 'srt', Method: 'Embed' },
        { Format: 'subrip', Method: 'Embed' },
        { Format: 'vtt', Method: 'Embed' },
        { Format: 'ass', Method: 'Embed' },
        { Format: 'ssa', Method: 'Embed' },
        { Format: 'pgssub', Method: 'Embed' },
        { Format: 'pgs', Method: 'Embed' },
        { Format: 'dvbsub', Method: 'Embed' },
        { Format: 'srt', Method: 'External' },
        { Format: 'subrip', Method: 'External' },
        { Format: 'vtt', Method: 'External' },
        { Format: 'ass', Method: 'External' },
        { Format: 'ssa', Method: 'External' }
      ]
    };
  }

  function JellyfinTvExoPlayer(deps) {
    deps = deps || {};
    this.events = deps.events;
    this.playbackManager = deps.playbackManager;
    this.loading = deps.loading;
    this.name = 'Jellyfin TV ExoPlayer';
    this.type = 'mediaplayer';
    this.id = 'jellyfintv-exoplayer';
    this.priority = -1;
    this.isLocalPlayer = true;
    this._paused = true;
    this._currentTime = 0;
    this._queue = [];
    this._index = 0;
    this._seq = 0;
    window.__jellyfinTvPlayer = this;
  }

  JellyfinTvExoPlayer.prototype.canPlayMediaType = function (mediaType) {
    return mediaType === 'Video';
  };
  JellyfinTvExoPlayer.prototype.canQueueMediaType = function (mediaType) {
    return mediaType === 'Video';
  };
  JellyfinTvExoPlayer.prototype.canPlayItem = function (item, playOptions) {
    if (!host || !host.isNativePlayerEnabled || !host.isNativePlayerEnabled()) return false;
    if (this.playbackManager && this.playbackManager.syncPlayEnabled) return false;
    if (playOptions && playOptions.fullscreen === false) return false;
    return true;
  };
  JellyfinTvExoPlayer.prototype.getDeviceProfile = function () {
    return Promise.resolve(buildExoDeviceProfile());
  };

  /* The details page passes its drop-down values, which are strings ("2"); stream indexes are numbers. */
  function streamIndex(v) {
    if (v == null || v === '') return null;
    v = Number(v);
    return isNaN(v) ? null : v;
  }

  JellyfinTvExoPlayer.prototype.play = function (options) {
    var self = this;
    options = options || {};
    var items = options.items || [];
    if (!items.length) return Promise.resolve();
    this._queue = items.slice();
    this._index = options.startIndex || 0;
    if (this._index < 0 || this._index >= this._queue.length) this._index = 0;
    return this._startQueueItem(this._index, {
      startPositionTicks: options.startPositionTicks || 0,
      mediaSourceId: options.mediaSourceId || null,
      audioStreamIndex: streamIndex(options.audioStreamIndex),
      subtitleStreamIndex: streamIndex(options.subtitleStreamIndex)
    });
  };

  JellyfinTvExoPlayer.prototype._startQueueItem = function (idx, opts) {
    var self = this;
    opts = opts || {};
    var item = this._queue[idx];
    if (!item) return Promise.resolve();
    this._index = idx;
    var seq = ++this._seq;

    // Immediately stop any Vitrine trailer or theme song before acquiring the hardware decoder.
    try { if (window.__vitrineStop) window.__vitrineStop(); } catch (e) {}
    try { if (window.__marqueeTrim) window.__marqueeTrim(); } catch (e) {}

    var api = window.ApiClient;
    if (!api) return Promise.reject(new Error('ApiClient unavailable'));

    var uid = api.getCurrentUserId();
    var token = api.accessToken();
    var base = (api.serverAddress() || location.origin).replace(/\/+$/, '');
    var profile = buildExoDeviceProfile(opts.serverAudio);
    var reqBody = {
      UserId: uid,
      StartTimeTicks: opts.startPositionTicks || 0,
      AutoOpenLiveStream: true,
      DeviceProfile: profile
    };
    if (opts.serverAudio) {
      reqBody.EnableDirectPlay = false;
      reqBody.EnableDirectStream = true;
      reqBody.AllowVideoStreamCopy = true;
      reqBody.AllowAudioStreamCopy = false;
    }
    if (opts.mediaSourceId) reqBody.MediaSourceId = opts.mediaSourceId;
    if (opts.audioStreamIndex != null) reqBody.AudioStreamIndex = opts.audioStreamIndex;
    if (opts.subtitleStreamIndex != null) reqBody.SubtitleStreamIndex = opts.subtitleStreamIndex;

    var url = api.getUrl('Items/' + item.Id + '/PlaybackInfo', { userId: uid });
    var pbReq = api.ajax({
      type: 'POST',
      url: url,
      data: JSON.stringify(reqBody),
      contentType: 'application/json',
      dataType: 'json'
    });
    // Fetch full item metadata in parallel so Trickplay & Chapters are always present even from Home tiles.
    var itemReq = (api.getItem ? api.getItem(uid, item.Id) : Promise.resolve(item))
      .catch(function () { return item; });

    return Promise.all([pbReq, itemReq]).then(function (pair) {
      if (seq !== self._seq) return; // Back was pressed, or something else started, while this was loading
      var pb = pair[0];
      var fullItem = pair[1] || item;
      var sources = (pb && pb.MediaSources) || [];
      var ms = opts.mediaSourceId
        ? sources.find(function (s) { return s.Id === opts.mediaSourceId; }) || sources[0]
        : sources[0];
      if (!ms) throw new Error('No playable media source returned');

      self._mediaSourceId = ms.Id;

      var streamUrl = '';
      var playMethod = 'DirectPlay';
      var isHls = false;
      if (ms.SupportsDirectPlay && !opts.serverAudio) {
        streamUrl = base + '/Videos/' + item.Id + '/stream?static=true&MediaSourceId='
          + encodeURIComponent(ms.Id) + '&api_key=' + encodeURIComponent(token);
        playMethod = 'DirectPlay';
      } else if (ms.TranscodingUrl) {
        streamUrl = ms.TranscodingUrl.indexOf('http') === 0 ? ms.TranscodingUrl : (base + ms.TranscodingUrl);
        playMethod = ms.TranscodingSubProtocol === 'hls' ? 'Transcode' : 'DirectStream';
        isHls = ms.TranscodingSubProtocol === 'hls' || streamUrl.indexOf('.m3u8') !== -1;
      } else if (ms.SupportsDirectStream) {
        var ext = ms.Container || 'mp4';
        streamUrl = base + '/Videos/' + item.Id + '/stream.' + ext + '?MediaSourceId='
          + encodeURIComponent(ms.Id) + '&api_key=' + encodeURIComponent(token);
        playMethod = 'DirectStream';
      } else {
        throw new Error('No supported stream URL for media source');
      }

      var externalSubs = [];
      var streams = ms.MediaStreams || [];
      var videoInfo = '';
      var defAudioIdx = opts.audioStreamIndex != null ? opts.audioStreamIndex : (ms.DefaultAudioStreamIndex != null ? ms.DefaultAudioStreamIndex : -1);
      var defSubIdx = opts.subtitleStreamIndex != null ? opts.subtitleStreamIndex : (ms.DefaultSubtitleStreamIndex != null ? ms.DefaultSubtitleStreamIndex : -1);
      var defaultAudioLang = '';
      var defaultAudioLabel = '';
      /* Where the chosen tracks sit among tracks of their kind, which is how ExoPlayer can find them */
      var audioCount = 0, audioOrdinal = -1, embeddedSubs = 0, subOrdinal = -1, externalSubOrdinal = -1;
      for (var i = 0; i < streams.length; i++) {
        var st = streams[i];
        if (st.Type === 'Video' && !videoInfo) {
          var res = st.Height >= 2000 ? '4K' : st.Height >= 1000 ? '1080p' : st.Height >= 700 ? '720p' : (st.Height ? st.Height + 'p' : '');
          videoInfo = [res, (st.Codec || '').toUpperCase()].filter(Boolean).join(' ');
        }
        if (st.Type === 'Audio' && !st.IsExternal) {
          if (st.Index === defAudioIdx) audioOrdinal = audioCount;
          audioCount++;
        }
        if (st.Type === 'Subtitle') {
          var separate = st.DeliveryMethod === 'External' && !!st.DeliveryUrl;
          if (st.Index === defSubIdx) {
            if (separate) externalSubOrdinal = externalSubs.length;
            else if (!st.IsExternal) subOrdinal = embeddedSubs;
          }
          if (!st.IsExternal) embeddedSubs++;
        }
        if (st.Type === 'Audio' && st.Index === defAudioIdx) {
          defaultAudioLang = (st.Language || '').toLowerCase();
          defaultAudioLabel = st.DisplayTitle || st.Title || '';
        }
        if (st.Type === 'Subtitle' && st.DeliveryMethod === 'External' && st.DeliveryUrl) {
          var subUrl = st.DeliveryUrl.indexOf('http') === 0 ? st.DeliveryUrl : (base + st.DeliveryUrl);
          if (subUrl.indexOf('api_key=') === -1) subUrl += (subUrl.indexOf('?') === -1 ? '?' : '&') + 'api_key=' + encodeURIComponent(token);
          externalSubs.push({
            index: st.Index,
            url: subUrl,
            codec: (st.Codec || '').toLowerCase(),
            lang: st.Language || 'und',
            label: st.DisplayTitle || st.Title || st.Language || ('Track ' + st.Index),
            isDefault: st.Index === defSubIdx
          });
        }
      }

      var chapters = [];
      var rawCh = (fullItem && fullItem.Chapters) || item.Chapters || [];
      for (var c = 0; c < rawCh.length; c++) {
        if (rawCh[c] && typeof rawCh[c].StartPositionTicks === 'number') {
          chapters.push({
            name: rawCh[c].Name || ('Chapter ' + (c + 1)),
            startMs: Math.max(0, Math.floor(rawCh[c].StartPositionTicks / 10000))
          });
        }
      }

      var trickplay = null;
      var tpMap = (fullItem && fullItem.Trickplay) || item.Trickplay;
      if (tpMap && typeof tpMap === 'object') {
        var bySource = tpMap[ms.Id] || tpMap[Object.keys(tpMap)[0]];
        if (bySource && typeof bySource === 'object') {
          var widths = Object.keys(bySource).map(Number).filter(Boolean).sort(function (a, b) { return a - b; });
          var chosenW = widths.find(function (w) { return w >= 240; }) || widths[widths.length - 1];
          var tpInfo = chosenW && bySource[String(chosenW)];
          if (tpInfo && tpInfo.Width > 0 && tpInfo.Height > 0 && tpInfo.Interval > 0) {
            trickplay = {
              width: tpInfo.Width,
              height: tpInfo.Height,
              tileWidth: tpInfo.TileWidth || 10,
              tileHeight: tpInfo.TileHeight || 10,
              thumbnailCount: tpInfo.ThumbnailCount || 0,
              intervalMs: tpInfo.Interval
            };
          }
        }
      }

      var nextTitle = '';
      var nextSubtitle = '';
      if (idx + 1 < self._queue.length) {
        var nxt = self._queue[idx + 1];
        if (nxt) {
          if (nxt.Type === 'Episode') {
            var nep = (nxt.ParentIndexNumber != null && nxt.IndexNumber != null)
              ? 'S' + nxt.ParentIndexNumber + ':E' + nxt.IndexNumber + ' \u00b7 ' : '';
            nextTitle = nep + (nxt.Name || '');
            nextSubtitle = nxt.SeriesName || '';
          } else {
            nextTitle = nxt.Name || '';
            nextSubtitle = nxt.ProductionYear ? String(nxt.ProductionYear) : '';
          }
        }
      }

      var title = item.Name || '';
      var subtitle = '';
      if (item.Type === 'Episode') {
        var ep = (item.ParentIndexNumber != null && item.IndexNumber != null)
          ? 'S' + item.ParentIndexNumber + ':E' + item.IndexNumber + ' \u00b7 ' : '';
        title = (item.SeriesName || title);
        subtitle = ep + (item.Name || '');
      } else if (item.ProductionYear) {
        subtitle = String(item.ProductionYear);
      }
      var badge = playMethod === 'DirectPlay' ? 'Direct Play' : (playMethod === 'DirectStream' ? 'Direct Stream' : 'Transcode');
      if (videoInfo) badge += ' \u00b7 ' + videoInfo;

      var startTicks = opts.startPositionTicks || 0;
      if (!startTicks && item.UserData && item.UserData.PlaybackPositionTicks && opts.startPositionTicks === undefined) {
        startTicks = item.UserData.PlaybackPositionTicks;
      }

      if (externalSubOrdinal >= 0) subOrdinal = embeddedSubs + externalSubOrdinal;

      var payload = {
        itemId: item.Id,
        mediaSourceId: ms.Id,
        playSessionId: pb.PlaySessionId || '',
        playMethod: playMethod,
        streamUrl: streamUrl,
        isHls: isHls,
        serverUrl: base,
        accessToken: token,
        authHeader: api.authorizationHeader ? api.authorizationHeader() : ('MediaBrowser Token="' + token + '"'),
        title: title,
        subtitle: subtitle,
        badge: badge,
        startPositionMs: Math.max(0, Math.floor(startTicks / 10000)),
        runTimeTicks: ms.RunTimeTicks || item.RunTimeTicks || 0,
        defaultAudioIndex: defAudioIdx,
        serverAudio: !!opts.serverAudio,
        audioOrdinal: audioOrdinal,
        audioCount: audioCount,
        subtitleOrdinal: subOrdinal,
        embeddedSubtitleCount: embeddedSubs,
        defaultAudioLang: defaultAudioLang,
        defaultAudioLabel: defaultAudioLabel,
        defaultSubtitleIndex: defSubIdx,
        externalSubs: externalSubs,
        chapters: chapters,
        trickplay: trickplay,
        hasNext: idx + 1 < self._queue.length,
        hasPrev: idx > 0,
        nextTitle: nextTitle,
        nextSubtitle: nextSubtitle
      };

      self._paused = false;
      if (self.loading && self.loading.hide) self.loading.hide();
      host.playNative(JSON.stringify(payload));
    }).catch(function (err) {
      console.error('[JellyfinTV] Native play failed:', err);
      if (self.loading && self.loading.hide) self.loading.hide();
      throw err;
    });
  };

  /* Playback is over and the page is showing again. Moving between queued items doesn't come through here. */
  JellyfinTvExoPlayer.prototype.onNativePlaybackEnded = function () {
    this._seq++;
    this._paused = true;
    try {
      if (this.events && this.events.trigger) {
        this.events.trigger(this, 'stopped', [{ item: this._queue[this._index] }]);
      }
    } catch (e) {}
  };

  /* The native player is waiting behind its "Up next" screen: start the item, or close the player if that fails. */
  JellyfinTvExoPlayer.prototype._continueWith = function (idx, opts) {
    var close = function () { try { host.stopNative(); } catch (e) {} };
    if (idx < 0 || idx >= this._queue.length) { close(); return; }
    var self = this, seq = this._seq + 1;
    this._startQueueItem(idx, opts).catch(function () { if (self._seq === seq) close(); });
  };
  JellyfinTvExoPlayer.prototype.onNativeNext = function () {
    this._continueWith(this._index + 1, { startPositionTicks: 0 });
  };
  JellyfinTvExoPlayer.prototype.onNativePrev = function () {
    this._continueWith(this._index - 1, { startPositionTicks: 0 });
  };
  JellyfinTvExoPlayer.prototype.onNativeAudioUnplayable = function (positionMs, audioIndex, subtitleIndex) {
    this._continueWith(this._index, {
      startPositionTicks: Math.floor(positionMs * 10000),
      mediaSourceId: this._mediaSourceId || null,
      audioStreamIndex: audioIndex >= 0 ? audioIndex : null,
      subtitleStreamIndex: subtitleIndex,
      serverAudio: true
    });
  };

  JellyfinTvExoPlayer.prototype.stop = function () {
    this._paused = true;
    try { if (host && host.stopNative) host.stopNative(); } catch (e) {}
    return Promise.resolve();
  };
  JellyfinTvExoPlayer.prototype.destroy = function () { this.stop(); };
  JellyfinTvExoPlayer.prototype.paused = function () { return this._paused; };
  JellyfinTvExoPlayer.prototype.pause = function () { this._paused = true; };
  JellyfinTvExoPlayer.prototype.unpause = function () { this._paused = false; };
  JellyfinTvExoPlayer.prototype.playPause = function () {};
  JellyfinTvExoPlayer.prototype.seek = function () {};
  JellyfinTvExoPlayer.prototype.currentTime = function () { return this._currentTime; };
  JellyfinTvExoPlayer.prototype.duration = function () { return null; };
  JellyfinTvExoPlayer.prototype.volume = function () { return 100; };
  JellyfinTvExoPlayer.prototype.getVolume = function () { return 100; };
  JellyfinTvExoPlayer.prototype.setVolume = function () {};
  JellyfinTvExoPlayer.prototype.volumeUp = function () {};
  JellyfinTvExoPlayer.prototype.volumeDown = function () {};
  JellyfinTvExoPlayer.prototype.isMuted = function () { return false; };
  JellyfinTvExoPlayer.prototype.setMute = function () {};
  JellyfinTvExoPlayer.prototype.toggleMute = function () {};
  JellyfinTvExoPlayer.prototype.canSetAudioStreamIndex = function () { return false; };
  JellyfinTvExoPlayer.prototype.setAudioStreamIndex = function () {};
  JellyfinTvExoPlayer.prototype.setSubtitleStreamIndex = function () {};
  JellyfinTvExoPlayer.prototype.getPlaylist = function () { return Promise.resolve(this._queue); };
  JellyfinTvExoPlayer.prototype.getCurrentPlaylistItemId = function () {
    var it = this._queue[this._index];
    return it ? it.Id : null;
  };
  JellyfinTvExoPlayer.prototype.setCurrentPlaylistItem = function () { return Promise.resolve(); };
  JellyfinTvExoPlayer.prototype.removeFromPlaylist = function () { return Promise.resolve(); };
  JellyfinTvExoPlayer.prototype.nextTrack = function () { this.onNativeNext(); };
  JellyfinTvExoPlayer.prototype.previousTrack = function () { this.onNativePrev(); };
  JellyfinTvExoPlayer.prototype.shuffle = function () {};
  JellyfinTvExoPlayer.prototype.instantMix = function () {};
  JellyfinTvExoPlayer.prototype.queue = function () {};
  JellyfinTvExoPlayer.prototype.queueNext = function () {};

  window.JellyfinTvExoPlayer = function () { return Promise.resolve(JellyfinTvExoPlayer); };

  window.NativeShell = {
    enableFullscreen: function () {},
    disableFullscreen: function () {},
    openUrl: function (url) { window.open(url, '_blank'); },
    updateMediaSession: function () {},
    hideMediaSession: function () {},
    updateVolumeLevel: function () {},
    getPlugins: function () {
      return (host && host.isNativePlayerEnabled && host.isNativePlayerEnabled())
        ? ['JellyfinTvExoPlayer'] : [];
    },
    AppHost: {
      init: function () { return Promise.resolve(); },
      getDefaultLayout: function () { return 'tv'; },
      supports: function (cmd) { return FEATURES.indexOf(String(cmd || '').toLowerCase()) !== -1; },
      getDeviceProfile: function (profileBuilder) {
        return typeof profileBuilder === 'function' ? profileBuilder() : {};
      },
      deviceName: function () { return info.deviceName || 'Jellyfin TV+'; },
      deviceId: function () { return info.deviceId || 'jellyfintv'; },
      appName: function () { return info.appName || 'Jellyfin TV+'; },
      appVersion: function () { return info.appVersion || ''; },
      exit: function () { try { host && host.exitApp && host.exitApp(); } catch (e) {} }
    }
  };
})();
