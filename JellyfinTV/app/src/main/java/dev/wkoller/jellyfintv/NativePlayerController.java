package dev.wkoller.jellyfintv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Media3 ExoPlayer controller with a lightweight TV-remote OSD and
 * background Jellyfin session progress reporting. Renders directly to a
 * hardware SurfaceView while MainActivity pauses and hides the WebView.
 */
@OptIn(markerClass = UnstableApi.class)
public class NativePlayerController {

    private static final String TAG = "JellyfinTvPlayer";
    private static final long OSD_HIDE_MS = 4500;
    private static final long SEEK_BACK_MS = 10_000;
    private static final long SEEK_FWD_MS = 30_000;
    private static final long PROGRESS_REPORT_MS = 10_000;
    private static final long UI_TICK_MS = 500;

    public interface Listener {
        void onPlaybackStarted();
        void onPlaybackStopped(boolean completed);
        void onNextRequested();
    }

    private final Activity activity;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();

    private final FrameLayout container;
    private final PlayerView playerView;
    private final ProgressBar bufferingSpinner;
    private final TextView toastBanner;
    private final FrameLayout osdRoot;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView badgeView;
    private final TextView posView;
    private final TextView durView;
    private final SeekBar seekBar;
    private final Button playPauseBtn;
    private final Button nextBtn;

    private ExoPlayer player;
    private boolean active = false;
    private boolean osdVisible = false;
    private boolean reportedStart = false;
    private long lastReportTime = 0;

    // Current session metadata for Jellyfin progress reporting
    private String serverUrl = "";
    private String authHeader = "";
    private String itemId = "";
    private String mediaSourceId = "";
    private String playSessionId = "";
    private String playMethod = "DirectPlay";

    private final Runnable hideOsdTask = this::hideOsd;
    private final Runnable hideBannerTask = new Runnable() {
        @Override
        public void run() {
            toastBanner.setVisibility(View.GONE);
        }
    };
    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (!active || player == null) return;
            updateProgressUi();
            long now = System.currentTimeMillis();
            if (reportedStart && now - lastReportTime >= PROGRESS_REPORT_MS) {
                lastReportTime = now;
                reportSession("Sessions/Playing/Progress", "TimeUpdate");
            }
            ui.postDelayed(this, UI_TICK_MS);
        }
    };

    public NativePlayerController(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;

        container = new FrameLayout(activity);
        container.setBackgroundColor(Color.BLACK);
        container.setVisibility(View.GONE);

        playerView = new PlayerView(activity);
        playerView.setUseController(false);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setKeepScreenOn(true);
        SubtitleView subView = playerView.getSubtitleView();
        if (subView != null) {
            subView.setStyle(new CaptionStyleCompat(
                    Color.WHITE,
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                    Color.argb(220, 0, 0, 0),
                    Typeface.SANS_SERIF));
            subView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.05f);
        }
        container.addView(playerView, matchParent());

        bufferingSpinner = new ProgressBar(activity);
        bufferingSpinner.setIndeterminate(true);
        bufferingSpinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinLp = new FrameLayout.LayoutParams(dp(56), dp(56));
        spinLp.gravity = Gravity.CENTER;
        container.addView(bufferingSpinner, spinLp);

        toastBanner = new TextView(activity);
        toastBanner.setTextColor(Color.WHITE);
        toastBanner.setTextSize(22);
        toastBanner.setTypeface(Typeface.DEFAULT_BOLD);
        toastBanner.setPadding(dp(24), dp(12), dp(24), dp(12));
        GradientDrawable bannerBg = new GradientDrawable();
        bannerBg.setColor(Color.argb(190, 20, 20, 20));
        bannerBg.setCornerRadius(dp(8));
        toastBanner.setBackground(bannerBg);
        toastBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams bannerLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerLp.gravity = Gravity.CENTER;
        container.addView(toastBanner, bannerLp);

        // Native TV OSD overlay
        osdRoot = new FrameLayout(activity);
        osdRoot.setVisibility(View.GONE);

        // Top bar (title + Direct Play / codec badge)
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(40), dp(28), dp(40), dp(36));
        topBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { Color.argb(215, 0, 0, 0), Color.TRANSPARENT }));

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(activity);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(24);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(titleView);

        subtitleView = new TextView(activity);
        subtitleView.setTextColor(Color.rgb(200, 200, 205));
        subtitleView.setTextSize(15);
        titleCol.addView(subtitleView);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(titleCol, titleLp);

        badgeView = new TextView(activity);
        badgeView.setTextColor(Color.rgb(225, 225, 230));
        badgeView.setTextSize(13);
        badgeView.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.argb(160, 40, 40, 45));
        badgeBg.setStroke(dp(1), Color.argb(120, 255, 255, 255));
        badgeBg.setCornerRadius(dp(4));
        badgeView.setBackground(badgeBg);
        topBar.addView(badgeView);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        osdRoot.addView(topBar, topLp);

        // Bottom bar (seek bar + controls)
        LinearLayout bottomBar = new LinearLayout(activity);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(40), dp(36), dp(40), dp(28));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[] { Color.argb(230, 0, 0, 0), Color.TRANSPARENT }));

        LinearLayout timeRow = new LinearLayout(activity);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);

        posView = new TextView(activity);
        posView.setTextColor(Color.WHITE);
        posView.setTextSize(14);
        posView.setText("0:00");
        timeRow.addView(posView);

        seekBar = new SeekBar(activity);
        seekBar.setMax(1000);
        seekBar.setFocusable(false);
        seekBar.setProgressTintList(ColorStateList.valueOf(Color.rgb(229, 9, 20)));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.argb(95, 255, 255, 255)));
        seekBar.setSecondaryProgressTintList(ColorStateList.valueOf(Color.argb(145, 255, 255, 255)));
        seekBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.setMargins(dp(14), 0, dp(14), 0);
        timeRow.addView(seekBar, sbLp);

        durView = new TextView(activity);
        durView.setTextColor(Color.rgb(200, 200, 205));
        durView.setTextSize(14);
        durView.setText("0:00");
        timeRow.addView(durView);

        bottomBar.addView(timeRow);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.setPadding(0, dp(14), 0, 0);

        playPauseBtn = makeOsdButton("Pause", v -> togglePlayPause());
        btnRow.addView(playPauseBtn);
        btnRow.addView(makeOsdButton("-10s", v -> seekRelative(-SEEK_BACK_MS)));
        btnRow.addView(makeOsdButton("+30s", v -> seekRelative(SEEK_FWD_MS)));
        btnRow.addView(makeOsdButton("Audio", v -> showTrackDialog(C.TRACK_TYPE_AUDIO, "Audio Track")));
        btnRow.addView(makeOsdButton("Subtitles", v -> showTrackDialog(C.TRACK_TYPE_TEXT, "Subtitles")));
        nextBtn = makeOsdButton("Next", v -> {
            stop(false);
            if (listener != null) listener.onNextRequested();
        });
        nextBtn.setVisibility(View.GONE);
        btnRow.addView(nextBtn);
        btnRow.addView(makeOsdButton("Stop", v -> stop(false)));

        bottomBar.addView(btnRow);

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        osdRoot.addView(bottomBar, botLp);

        container.addView(osdRoot, matchParent());
    }

    public View getView() {
        return container;
    }

    public boolean isActive() {
        return active;
    }

    public void play(String payloadJson) {
        try {
            JSONObject o = new JSONObject(payloadJson);
            String streamUrl = o.getString("streamUrl");
            serverUrl = o.optString("serverUrl", "");
            authHeader = o.optString("authHeader", "");
            itemId = o.optString("itemId", "");
            mediaSourceId = o.optString("mediaSourceId", "");
            playSessionId = o.optString("playSessionId", "");
            playMethod = o.optString("playMethod", "DirectPlay");

            String title = o.optString("title", "");
            String sub = o.optString("subtitle", "");
            String badge = o.optString("badge", playMethod);
            long startMs = o.optLong("startPositionMs", 0);
            int defSubIdx = o.optInt("defaultSubtitleIndex", -1);
            boolean hasNext = o.optBoolean("hasNext", false);
            JSONArray extSubs = o.optJSONArray("externalSubs");

            releasePlayer();

            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 45_000, 1_500, 3_000)
                    .build();
            DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(activity)
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
            AudioAttributes audioAttrs = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build();

            player = new ExoPlayer.Builder(activity, renderersFactory)
                    .setLoadControl(loadControl)
                    .setAudioAttributes(audioAttrs, true)
                    .build();

            if (defSubIdx < 0) {
                TrackSelectionParameters params = player.getTrackSelectionParameters()
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build();
                player.setTrackSelectionParameters(params);
            }

            MediaItem.Builder itemBuilder = new MediaItem.Builder().setUri(Uri.parse(streamUrl));
            if (o.optBoolean("isHls", false)) {
                itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
            }
            if (extSubs != null && extSubs.length() > 0) {
                List<MediaItem.SubtitleConfiguration> subConfigs = new ArrayList<>();
                for (int i = 0; i < extSubs.length(); i++) {
                    JSONObject s = extSubs.getJSONObject(i);
                    String sUrl = s.optString("url", "");
                    if (sUrl.isEmpty()) continue;
                    String mime = mimeForSubCodec(s.optString("codec", ""));
                    MediaItem.SubtitleConfiguration.Builder sc = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sUrl))
                            .setMimeType(mime)
                            .setLanguage(s.optString("lang", "und"))
                            .setLabel(s.optString("label", "Subtitle"));
                    if (s.optBoolean("isDefault", false)) {
                        sc.setSelectionFlags(C.SELECTION_FLAG_DEFAULT);
                    }
                    subConfigs.add(sc.build());
                }
                itemBuilder.setSubtitleConfigurations(subConfigs);
            }

            titleView.setText(title);
            subtitleView.setText(sub);
            subtitleView.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
            badgeView.setText(badge);
            nextBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            toastBanner.setVisibility(View.GONE);

            active = true;
            reportedStart = false;
            lastReportTime = 0;

            container.setVisibility(View.VISIBLE);
            playerView.setPlayer(player);
            if (listener != null) listener.onPlaybackStarted();

            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    bufferingSpinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                    if (state == Player.STATE_READY && !reportedStart) {
                        reportedStart = true;
                        lastReportTime = System.currentTimeMillis();
                        reportSession("Sessions/Playing", null);
                    } else if (state == Player.STATE_ENDED) {
                        stop(true);
                    }
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    playPauseBtn.setText(isPlaying ? "Pause" : "Play");
                    if (reportedStart) {
                        reportSession("Sessions/Playing/Progress", isPlaying ? "Unpause" : "Pause");
                    }
                    if (isPlaying && osdVisible) {
                        scheduleOsdHide();
                    } else if (!isPlaying) {
                        ui.removeCallbacks(hideOsdTask);
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    Log.e(TAG, "ExoPlayer error: " + error.getErrorCodeName(), error);
                    Toast.makeText(activity, "Playback error: " + error.getErrorCodeName(), Toast.LENGTH_LONG).show();
                    stop(false);
                }
            });

            player.setMediaItem(itemBuilder.build(), startMs);
            player.prepare();
            player.setPlayWhenReady(true);

            showOsd();
            ui.removeCallbacks(tickTask);
            ui.post(tickTask);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start native playback", e);
            Toast.makeText(activity, "Couldn't start playback", Toast.LENGTH_SHORT).show();
            stop(false);
        }
    }

    public void stop(boolean completed) {
        if (!active && player == null) return;
        ui.removeCallbacks(tickTask);
        ui.removeCallbacks(hideOsdTask);
        ui.removeCallbacks(hideBannerTask);
        if (reportedStart) {
            reportSession("Sessions/Playing/Stopped", null);
            reportedStart = false;
        }
        active = false;
        osdVisible = false;
        osdRoot.setVisibility(View.GONE);
        bufferingSpinner.setVisibility(View.GONE);
        toastBanner.setVisibility(View.GONE);
        container.setVisibility(View.GONE);
        releasePlayer();
        if (listener != null) listener.onPlaybackStopped(completed);
    }

    public void pauseIfPlaying() {
        if (player != null && player.isPlaying()) {
            player.pause();
        }
    }

    public void destroy() {
        stop(false);
        net.shutdownNow();
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (!active) return false;
        int code = event.getKeyCode();
        int action = event.getAction();

        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (osdVisible && player != null && player.isPlaying()) {
                    hideOsd();
                } else {
                    stop(false);
                }
            }
            return true;
        }

        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                togglePlayPause();
                showOsd();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
            if (action == KeyEvent.ACTION_DOWN && player != null) {
                player.play();
                showOsd();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (action == KeyEvent.ACTION_DOWN && player != null) {
                player.pause();
                showOsd();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (action == KeyEvent.ACTION_DOWN) stop(false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (action == KeyEvent.ACTION_DOWN) seekRelative(-SEEK_BACK_MS);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (action == KeyEvent.ACTION_DOWN) seekRelative(SEEK_FWD_MS);
            return true;
        }

        if (!osdVisible) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (event.getRepeatCount() == 0) {
                        togglePlayPause();
                        showOsd();
                    }
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekRelative(-SEEK_BACK_MS);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekRelative(SEEK_FWD_MS);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    showOsd();
                    return true;
                }
            }
            return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        }

        // OSD is visible: keep it alive while navigating buttons
        if (action == KeyEvent.ACTION_DOWN) {
            scheduleOsdHide();
        }
        return false; // let normal Android focus handle OSD button navigation
    }

    private void togglePlayPause() {
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
            showBanner("Paused");
        } else {
            player.play();
            showBanner("Playing");
        }
    }

    private void seekRelative(long deltaMs) {
        if (player == null) return;
        long dur = player.getDuration();
        long target = player.getCurrentPosition() + deltaMs;
        if (target < 0) target = 0;
        if (dur > 0 && target > dur) target = Math.max(0, dur - 1000);
        player.seekTo(target);
        updateProgressUi();
        showBanner((deltaMs > 0 ? "+" : "") + (deltaMs / 1000) + "s  (" + formatTime(target) + ")");
        if (reportedStart) {
            reportSession("Sessions/Playing/Progress", "TimeUpdate");
        }
        if (osdVisible) scheduleOsdHide();
    }

    private void showOsd() {
        osdVisible = true;
        osdRoot.setVisibility(View.VISIBLE);
        updateProgressUi();
        playPauseBtn.requestFocus();
        scheduleOsdHide();
    }

    private void hideOsd() {
        osdVisible = false;
        osdRoot.setVisibility(View.GONE);
        ui.removeCallbacks(hideOsdTask);
    }

    private void scheduleOsdHide() {
        ui.removeCallbacks(hideOsdTask);
        if (player != null && player.isPlaying()) {
            ui.postDelayed(hideOsdTask, OSD_HIDE_MS);
        }
    }

    private void showBanner(String text) {
        toastBanner.setText(text);
        toastBanner.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBannerTask);
        ui.postDelayed(hideBannerTask, 1200);
    }

    private void updateProgressUi() {
        if (player == null) return;
        long pos = Math.max(0, player.getCurrentPosition());
        long dur = Math.max(0, player.getDuration());
        posView.setText(formatTime(pos));
        durView.setText(dur > 0 ? formatTime(dur) : "--:--");
        if (dur > 0) {
            seekBar.setProgress((int) Math.min(1000, (pos * 1000) / dur));
            long buf = Math.max(pos, player.getBufferedPosition());
            seekBar.setSecondaryProgress((int) Math.min(1000, (buf * 1000) / dur));
        }
    }

    private void showTrackDialog(int trackType, String dialogTitle) {
        if (player == null) return;
        ui.removeCallbacks(hideOsdTask);
        Tracks tracks = player.getCurrentTracks();
        List<String> labels = new ArrayList<>();
        List<TrackGroup> groups = new ArrayList<>();
        List<Integer> trackIndices = new ArrayList<>();
        int checked = -1;

        boolean allowOff = (trackType == C.TRACK_TYPE_TEXT);
        if (allowOff) {
            labels.add("Off");
            groups.add(null);
            trackIndices.add(-1);
            if (player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                checked = 0;
            }
        }

        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != trackType) continue;
            TrackGroup tg = g.getMediaTrackGroup();
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                String label = buildTrackLabel(f, trackType, labels.size() + 1);
                if (g.isTrackSelected(i) && checked == -1) {
                    checked = labels.size();
                }
                labels.add(label);
                groups.add(tg);
                trackIndices.add(i);
            }
        }

        if (labels.isEmpty() || (allowOff && labels.size() == 1)) {
            Toast.makeText(activity, "No " + dialogTitle.toLowerCase(Locale.US) + "s available", Toast.LENGTH_SHORT).show();
            scheduleOsdHide();
            return;
        }
        if (checked == -1) checked = 0;

        new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(dialogTitle)
                .setSingleChoiceItems(labels.toArray(new String[0]), checked, (dialog, which) -> {
                    if (player != null) {
                        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
                        if (allowOff && which == 0) {
                            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                            b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
                        } else {
                            b.setTrackTypeDisabled(trackType, false);
                            b.setOverrideForType(new TrackSelectionOverride(groups.get(which), trackIndices.get(which)));
                        }
                        player.setTrackSelectionParameters(b.build());
                    }
                    dialog.dismiss();
                    scheduleOsdHide();
                })
                .setOnCancelListener(d -> scheduleOsdHide())
                .show();
    }

    private static String buildTrackLabel(Format f, int trackType, int num) {
        StringBuilder sb = new StringBuilder();
        if (f.label != null && !f.label.isEmpty()) {
            sb.append(f.label);
        } else if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
            Locale loc = Locale.forLanguageTag(f.language);
            String disp = loc.getDisplayLanguage(Locale.ENGLISH);
            sb.append(disp != null && !disp.isEmpty() ? disp : f.language.toUpperCase(Locale.US));
        } else {
            sb.append("Track ").append(num);
        }
        if (trackType == C.TRACK_TYPE_AUDIO) {
            if (f.channelCount > 0) {
                sb.append(" · ").append(f.channelCount == 6 ? "5.1" : f.channelCount == 8 ? "7.1" : f.channelCount + "ch");
            }
            if (f.sampleMimeType != null) {
                String shortCodec = f.sampleMimeType.replace("audio/", "").toUpperCase(Locale.US);
                sb.append(" (").append(shortCodec).append(")");
            }
        } else if (f.sampleMimeType != null) {
            String shortSub = f.sampleMimeType.replace("application/", "").replace("text/", "").toUpperCase(Locale.US);
            sb.append(" (").append(shortSub).append(")");
        }
        return sb.toString();
    }

    private void reportSession(String path, String eventName) {
        if (serverUrl.isEmpty() || itemId.isEmpty() || player == null) return;
        final long posTicks = Math.max(0, player.getCurrentPosition()) * 10_000L;
        final boolean paused = !player.isPlaying();
        final String urlStr = serverUrl + "/" + path;
        final String auth = authHeader;
        final String body;
        try {
            JSONObject j = new JSONObject();
            j.put("ItemId", itemId);
            j.put("MediaSourceId", mediaSourceId);
            j.put("PlaySessionId", playSessionId);
            j.put("PlayMethod", playMethod);
            j.put("PositionTicks", posTicks);
            j.put("IsPaused", paused);
            j.put("CanSeek", true);
            if (eventName != null) j.put("EventName", eventName);
            body = j.toString();
        } catch (Exception e) {
            return;
        }
        net.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(urlStr).openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(4000);
                c.setReadTimeout(4000);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(bytes);
                }
                c.getResponseCode();
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        });
    }

    private void releasePlayer() {
        playerView.setPlayer(null);
        if (player != null) {
            try {
                player.stop();
                player.release();
            } catch (Exception ignored) {}
            player = null;
        }
    }

    private Button makeOsdButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleOsdButton(b, false);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            styleOsdButton(b, hasFocus);
            if (hasFocus) scheduleOsdHide();
        });
        b.setOnClickListener(v -> {
            scheduleOsdHide();
            click.onClick(v);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(10), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleOsdButton(Button b, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(6));
        if (focused) {
            bg.setColor(Color.WHITE);
            b.setTextColor(Color.BLACK);
        } else {
            bg.setColor(Color.argb(175, 55, 55, 62));
            b.setTextColor(Color.WHITE);
        }
        b.setBackground(bg);
    }

    private static String mimeForSubCodec(String codec) {
        if ("vtt".equals(codec) || "webvtt".equals(codec)) return MimeTypes.TEXT_VTT;
        if ("ass".equals(codec) || "ssa".equals(codec)) return MimeTypes.TEXT_SSA;
        return MimeTypes.APPLICATION_SUBRIP;
    }

    private static String formatTime(long ms) {
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}
