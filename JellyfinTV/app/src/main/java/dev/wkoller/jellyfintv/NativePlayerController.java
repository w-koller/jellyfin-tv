package dev.wkoller.jellyfintv;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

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
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.CaptionStyleCompat;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Media3 ExoPlayer controller with a cinema-grade TV-remote OSD:
 * - Interactive focusable timeline scrubbing with coalesced & accelerating seeks
 * - Remaining time and live "Ends at HH:MM" wall-clock finish time
 * - Custom dark TV side-panel for Audio, Subtitles, Chapters, and Options
 *   (Playback Speed, Aspect Ratio, persisted Subtitle Size, Media Info HUD)
 * - Previous / Next episode controls + "Up Next" credits card
 * - Jellyfin Media Segments support ("Skip Intro" / "Skip Credits")
 * - Graceful in-player error overlay with Retry
 * - Background Jellyfin /Sessions/Playing* progress reporting
 */
@OptIn(markerClass = UnstableApi.class)
public class NativePlayerController {

    private static final String TAG = "JellyfinTvPlayer";
    private static final String PREFS = "jellyfintv";
    private static final String KEY_SUB_SCALE = "sub_scale_idx";

    private static final long OSD_HIDE_MS = 4500;
    private static final long SEEK_BACK_MS = 10_000;
    private static final long SEEK_FWD_MS = 30_000;
    private static final long SEEK_COMMIT_DELAY_MS = 380;
    private static final long PROGRESS_REPORT_MS = 10_000;
    private static final long UI_TICK_MS = 500;
    private static final long UP_NEXT_LEAD_MS = 25_000;

    private static final float[] SPEED_STEPS = { 0.75f, 1.0f, 1.25f, 1.5f, 2.0f };
    private static final String[] SUB_SIZE_LABELS = { "Small", "Normal", "Large", "Extra Large" };
    private static final float[] SUB_SIZE_MULTS = { 0.85f, 1.05f, 1.28f, 1.52f };
    private static final String[] RESIZE_LABELS = { "Fit", "Zoom (Crop)", "Fill (Stretch)" };
    private static final int[] RESIZE_MODES = {
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL
    };

    public interface Listener {
        void onPlaybackStarted();
        void onPlaybackStopped(boolean completed);
        void onNextRequested();
        void onPrevRequested();
    }

    private static class Chapter {
        final String name;
        final long startMs;

        Chapter(String name, long startMs) {
            this.name = name;
            this.startMs = startMs;
        }
    }

    private static class MediaSegment {
        final String type; // "Intro" or "Outro"
        final long startMs;
        final long endMs;

        MediaSegment(String type, long startMs, long endMs) {
            this.type = type;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    /** Draws subtle vertical chapter pips along the SeekBar track. */
    private static class ChapterTrackOverlay extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Chapter> chapters = new ArrayList<>();
        private long durationMs = 0;

        ChapterTrackOverlay(Context ctx) {
            super(ctx);
            paint.setColor(Color.argb(175, 255, 255, 255));
        }

        void setData(List<Chapter> list, long durMs) {
            chapters.clear();
            if (list != null) chapters.addAll(list);
            durationMs = durMs;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (durationMs <= 0 || chapters.size() <= 1) return;
            int w = getWidth();
            int h = getHeight();
            int pad = (int) (14 * getResources().getDisplayMetrics().density);
            int usable = Math.max(1, w - pad * 2);
            float pipW = Math.max(2f, 2f * getResources().getDisplayMetrics().density);
            float pipH = Math.max(4f, 6f * getResources().getDisplayMetrics().density);
            float top = (h - pipH) / 2f;
            for (Chapter ch : chapters) {
                if (ch.startMs <= 2000 || ch.startMs >= durationMs - 2000) continue;
                float frac = (float) ch.startMs / (float) durationMs;
                float x = pad + usable * frac;
                canvas.drawRect(x - pipW / 2f, top, x + pipW / 2f, top + pipH, paint);
            }
        }
    }

    private final Activity activity;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat endsAtFormat = new SimpleDateFormat("h:mm a", Locale.getDefault());

    private final FrameLayout container;
    private final PlayerView playerView;
    private final ProgressBar bufferingSpinner;
    private final TextView scrubPill;

    // Main OSD
    private final FrameLayout osdRoot;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView badgeView;
    private final TextView endsAtView;
    private final TextView statsHudView;

    private final LinearLayout seekRowBox;
    private final TextView posView;
    private final TextView remView;
    private final SeekBar seekBar;
    private final ChapterTrackOverlay chapterOverlay;

    private final Button playPauseBtn;
    private final Button audioBtn;
    private final Button subsBtn;
    private final Button chaptersBtn;
    private final Button optionsBtn;
    private final Button prevBtn;
    private final Button nextBtn;

    // Floating Skip Intro / Skip Credits pill
    private final Button skipSegmentBtn;

    // Floating "Up Next" credits card
    private final LinearLayout upNextCard;
    private final TextView upNextTitleView;
    private final TextView upNextSubView;
    private final Button upNextPlayBtn;

    // Custom dark TV side-panel (Audio / Subtitles / Chapters / Options)
    private final FrameLayout sidePanelBackdrop;
    private final TextView sidePanelTitle;
    private final LinearLayout sidePanelList;
    private View sidePanelReturnFocus;

    // In-player error overlay
    private final LinearLayout errorOverlay;
    private final TextView errorMessageView;
    private final Button errorRetryBtn;

    private ExoPlayer player;
    private boolean active = false;
    private boolean osdVisible = false;
    private boolean reportedStart = false;
    private boolean appliedDefaultAudio = false;
    private long lastReportTime = 0;

    // Coalesced scrubbing state
    private boolean scrubbing = false;
    private long scrubBasePosMs = 0;
    private long pendingSeekMs = -1;
    private long pendingSeekDeltaMs = 0;
    private int seekRepeatCount = 0;
    private long lastSeekInputTime = 0;
    private int lastSeekDir = 0;

    // Playback options state
    private int speedIdx = 1; // 1.0x
    private int resizeIdx = 0; // Fit
    private int subSizeIdx = 1; // Normal (loaded from prefs)
    private boolean statsHudVisible = false;

    // Session & metadata
    private String lastPayloadJson = "";
    private long lastKnownPositionMs = 0;
    private String serverUrl = "";
    private String authHeader = "";
    private String itemId = "";
    private String mediaSourceId = "";
    private String playSessionId = "";
    private String playMethod = "DirectPlay";
    private String defaultAudioLang = "";
    private String defaultAudioLabel = "";
    private boolean hasNext = false;
    private boolean hasPrev = false;
    private String nextTitle = "";
    private String nextSubtitle = "";
    private final List<Chapter> chapters = new ArrayList<>();
    private final List<MediaSegment> segments = new ArrayList<>();
    private MediaSegment activeSegment = null;
    private boolean upNextDismissed = false;

    private final Runnable hideOsdTask = this::hideOsd;
    private final Runnable hideScrubPillTask = new Runnable() {
        @Override
        public void run() {
            scrubPill.animate().alpha(0f).setDuration(150).withEndAction(() -> scrubPill.setVisibility(View.GONE)).start();
        }
    };
    private final Runnable commitSeekTask = this::commitPendingSeek;
    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (!active || player == null) return;
            long pos = Math.max(0, player.getCurrentPosition());
            if (pos > 0) lastKnownPositionMs = pos;
            if (!scrubbing) {
                updateProgressUi(pos);
            }
            updateContextualOverlays(pos);
            if (statsHudVisible) updateStatsHud();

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

        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        subSizeIdx = Math.max(0, Math.min(SUB_SIZE_MULTS.length - 1, prefs.getInt(KEY_SUB_SCALE, 1)));

        container = new FrameLayout(activity);
        container.setBackgroundColor(Color.BLACK);
        container.setVisibility(View.GONE);

        // 1. ExoPlayer SurfaceView
        playerView = new PlayerView(activity);
        playerView.setUseController(false);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setKeepScreenOn(true);
        playerView.setResizeMode(RESIZE_MODES[resizeIdx]);
        applySubtitleStyle();
        container.addView(playerView, matchParent());

        // 2. Buffering spinner
        bufferingSpinner = new ProgressBar(activity);
        bufferingSpinner.setIndeterminate(true);
        bufferingSpinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        bufferingSpinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinLp = new FrameLayout.LayoutParams(dp(54), dp(54));
        spinLp.gravity = Gravity.CENTER;
        container.addView(bufferingSpinner, spinLp);

        // 3. Stats for Nerds / Media Info HUD (top-left under topBar)
        statsHudView = new TextView(activity);
        statsHudView.setTextColor(Color.rgb(225, 232, 245));
        statsHudView.setTextSize(12);
        statsHudView.setTypeface(Typeface.MONOSPACE);
        statsHudView.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(Color.argb(195, 14, 16, 22));
        hudBg.setStroke(dp(1), Color.argb(70, 255, 255, 255));
        hudBg.setCornerRadius(dp(8));
        statsHudView.setBackground(hudBg);
        statsHudView.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hudLp.gravity = Gravity.TOP | Gravity.END;
        hudLp.setMargins(dp(40), dp(96), dp(40), 0);
        container.addView(statsHudView, hudLp);

        // 4. Scrub preview pill (centered lower-middle above seek bar)
        scrubPill = new TextView(activity);
        scrubPill.setTextColor(Color.WHITE);
        scrubPill.setTextSize(19);
        scrubPill.setTypeface(Typeface.DEFAULT_BOLD);
        scrubPill.setGravity(Gravity.CENTER);
        scrubPill.setPadding(dp(22), dp(10), dp(22), dp(10));
        GradientDrawable scrubBg = new GradientDrawable();
        scrubBg.setColor(Color.argb(215, 18, 20, 28));
        scrubBg.setStroke(dp(1), Color.argb(95, 255, 255, 255));
        scrubBg.setCornerRadius(dp(999));
        scrubPill.setBackground(scrubBg);
        scrubPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        pillLp.setMargins(dp(24), 0, dp(24), dp(142));
        container.addView(scrubPill, pillLp);

        // 5. Native TV OSD overlay
        osdRoot = new FrameLayout(activity);
        osdRoot.setVisibility(View.GONE);
        osdRoot.setAlpha(0f);

        // Top bar (title + subtitle on left; Ends-at clock + codec badge on right)
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(40), dp(28), dp(40), dp(42));
        topBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { Color.argb(225, 0, 0, 0), Color.TRANSPARENT }));

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(activity);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(25);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleView);

        subtitleView = new TextView(activity);
        subtitleView.setTextColor(Color.rgb(200, 205, 215));
        subtitleView.setTextSize(15);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(subtitleView);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMargins(0, 0, dp(20), 0);
        topBar.addView(titleCol, titleLp);

        LinearLayout rightInfo = new LinearLayout(activity);
        rightInfo.setOrientation(LinearLayout.VERTICAL);
        rightInfo.setGravity(Gravity.END);

        badgeView = new TextView(activity);
        badgeView.setTextColor(Color.rgb(235, 238, 245));
        badgeView.setTextSize(12);
        badgeView.setTypeface(Typeface.DEFAULT_BOLD);
        badgeView.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.argb(175, 34, 38, 50));
        badgeBg.setStroke(dp(1), Color.argb(95, 255, 255, 255));
        badgeBg.setCornerRadius(dp(999));
        badgeView.setBackground(badgeBg);
        rightInfo.addView(badgeView);

        endsAtView = new TextView(activity);
        endsAtView.setTextColor(Color.rgb(195, 202, 215));
        endsAtView.setTextSize(13);
        endsAtView.setPadding(0, dp(6), dp(2), 0);
        rightInfo.addView(endsAtView);

        topBar.addView(rightInfo);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        osdRoot.addView(topBar, topLp);

        // Bottom bar (interactive seek bar + frosted pill controls)
        LinearLayout bottomBar = new LinearLayout(activity);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(dp(40), dp(42), dp(40), dp(26));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[] { Color.argb(238, 0, 0, 0), Color.TRANSPARENT }));

        seekRowBox = new LinearLayout(activity);
        seekRowBox.setOrientation(LinearLayout.HORIZONTAL);
        seekRowBox.setGravity(Gravity.CENTER_VERTICAL);
        seekRowBox.setPadding(dp(12), dp(6), dp(12), dp(6));
        styleSeekRow(false);

        posView = new TextView(activity);
        posView.setTextColor(Color.WHITE);
        posView.setTextSize(14);
        posView.setTypeface(Typeface.DEFAULT_BOLD);
        posView.setText("0:00");
        seekRowBox.addView(posView);

        FrameLayout seekStack = new FrameLayout(activity);
        seekBar = new SeekBar(activity);
        seekBar.setMax(1000);
        seekBar.setFocusable(true);
        seekBar.setProgressTintList(ColorStateList.valueOf(Color.rgb(229, 9, 20)));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.argb(95, 255, 255, 255)));
        seekBar.setSecondaryProgressTintList(ColorStateList.valueOf(Color.argb(150, 255, 255, 255)));
        seekBar.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        seekBar.setOnFocusChangeListener((v, hasFocus) -> {
            styleSeekRow(hasFocus);
            if (hasFocus) scheduleOsdHide();
        });
        seekStack.addView(seekBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

        chapterOverlay = new ChapterTrackOverlay(activity);
        seekStack.addView(chapterOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18), Gravity.CENTER_VERTICAL));

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.setMargins(dp(12), 0, dp(12), 0);
        seekRowBox.addView(seekStack, sbLp);

        remView = new TextView(activity);
        remView.setTextColor(Color.rgb(205, 210, 220));
        remView.setTextSize(14);
        remView.setText("--:--");
        seekRowBox.addView(remView);

        bottomBar.addView(seekRowBox);

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.setPadding(0, dp(14), 0, 0);

        playPauseBtn = makeOsdButton("\u23F8  Pause", v -> togglePlayPause());
        btnRow.addView(playPauseBtn);
        btnRow.addView(makeOsdButton("\u21BA 10s", v -> queueRelativeSeek(-SEEK_BACK_MS, true)));
        btnRow.addView(makeOsdButton("\u21BB 30s", v -> queueRelativeSeek(SEEK_FWD_MS, true)));
        audioBtn = makeOsdButton("\u266A  Audio", v -> openTrackPanel(C.TRACK_TYPE_AUDIO, "Audio Track", v));
        btnRow.addView(audioBtn);
        subsBtn = makeOsdButton("CC  Off", v -> openTrackPanel(C.TRACK_TYPE_TEXT, "Subtitles", v));
        btnRow.addView(subsBtn);
        chaptersBtn = makeOsdButton("\u2630  Chapters", v -> openChaptersPanel(v));
        chaptersBtn.setVisibility(View.GONE);
        btnRow.addView(chaptersBtn);
        optionsBtn = makeOsdButton("\u2699  Options", v -> openOptionsPanel(v));
        btnRow.addView(optionsBtn);
        prevBtn = makeOsdButton("\u23EE  Prev", v -> {
            stop(false);
            if (listener != null) listener.onPrevRequested();
        });
        prevBtn.setVisibility(View.GONE);
        btnRow.addView(prevBtn);
        nextBtn = makeOsdButton("\u23ED  Next", v -> {
            stop(false);
            if (listener != null) listener.onNextRequested();
        });
        nextBtn.setVisibility(View.GONE);
        btnRow.addView(nextBtn);
        btnRow.addView(makeOsdButton("\u25A0  Stop", v -> stop(false)));

        bottomBar.addView(btnRow);

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        osdRoot.addView(bottomBar, botLp);

        container.addView(osdRoot, matchParent());

        // 6. Floating "Skip Intro / Skip Credits" pill (bottom-right)
        skipSegmentBtn = makeOsdButton("Skip Intro  \u23ED", v -> skipActiveSegment());
        skipSegmentBtn.setVisibility(View.GONE);
        FrameLayout.LayoutParams skipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        skipLp.gravity = Gravity.BOTTOM | Gravity.END;
        skipLp.setMargins(0, 0, dp(44), dp(148));
        container.addView(skipSegmentBtn, skipLp);

        // 7. Floating "Up Next" credits card (bottom-right)
        upNextCard = new LinearLayout(activity);
        upNextCard.setOrientation(LinearLayout.VERTICAL);
        upNextCard.setPadding(dp(22), dp(16), dp(22), dp(16));
        GradientDrawable upBg = new GradientDrawable();
        upBg.setColor(Color.argb(228, 20, 22, 30));
        upBg.setStroke(dp(1), Color.argb(95, 255, 255, 255));
        upBg.setCornerRadius(dp(12));
        upNextCard.setBackground(upBg);
        upNextCard.setVisibility(View.GONE);

        TextView upLabel = new TextView(activity);
        upLabel.setText("UP NEXT");
        upLabel.setTextColor(Color.rgb(165, 198, 238));
        upLabel.setTextSize(11);
        upLabel.setTypeface(Typeface.DEFAULT_BOLD);
        upLabel.setLetterSpacing(0.12f);
        upNextCard.addView(upLabel);

        upNextTitleView = new TextView(activity);
        upNextTitleView.setTextColor(Color.WHITE);
        upNextTitleView.setTextSize(17);
        upNextTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        upNextTitleView.setMaxWidth(dp(340));
        upNextTitleView.setSingleLine(true);
        upNextTitleView.setEllipsize(TextUtils.TruncateAt.END);
        upNextTitleView.setPadding(0, dp(4), 0, dp(2));
        upNextCard.addView(upNextTitleView);

        upNextSubView = new TextView(activity);
        upNextSubView.setTextColor(Color.rgb(190, 196, 210));
        upNextSubView.setTextSize(13);
        upNextSubView.setMaxWidth(dp(340));
        upNextSubView.setSingleLine(true);
        upNextSubView.setEllipsize(TextUtils.TruncateAt.END);
        upNextCard.addView(upNextSubView);

        LinearLayout upBtns = new LinearLayout(activity);
        upBtns.setOrientation(LinearLayout.HORIZONTAL);
        upBtns.setPadding(0, dp(12), 0, 0);
        upNextPlayBtn = makeOsdButton("\u25B6  Play Next", v -> {
            stop(false);
            if (listener != null) listener.onNextRequested();
        });
        upBtns.addView(upNextPlayBtn);
        upBtns.addView(makeOsdButton("Dismiss", v -> {
            upNextDismissed = true;
            upNextCard.setVisibility(View.GONE);
        }));
        upNextCard.addView(upBtns);

        FrameLayout.LayoutParams upLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        upLp.gravity = Gravity.BOTTOM | Gravity.END;
        upLp.setMargins(0, 0, dp(44), dp(148));
        container.addView(upNextCard, upLp);

        // 8. Custom sleek dark TV side-panel (replaces AlertDialog)
        sidePanelBackdrop = new FrameLayout(activity);
        sidePanelBackdrop.setBackgroundColor(Color.argb(145, 0, 0, 0));
        sidePanelBackdrop.setVisibility(View.GONE);
        sidePanelBackdrop.setClickable(true);

        LinearLayout sidePanel = new LinearLayout(activity);
        sidePanel.setOrientation(LinearLayout.VERTICAL);
        sidePanel.setPadding(dp(26), dp(28), dp(26), dp(28));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setColor(Color.argb(242, 18, 20, 28));
        spBg.setStroke(dp(1), Color.argb(65, 255, 255, 255));
        spBg.setCornerRadius(dp(16));
        sidePanel.setBackground(spBg);

        sidePanelTitle = new TextView(activity);
        sidePanelTitle.setTextColor(Color.WHITE);
        sidePanelTitle.setTextSize(21);
        sidePanelTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sidePanelTitle.setPadding(dp(6), 0, dp(6), dp(14));
        sidePanel.addView(sidePanelTitle);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        sidePanelList = new LinearLayout(activity);
        sidePanelList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sidePanelList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sidePanel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams spLp = new FrameLayout.LayoutParams(dp(400), ViewGroup.LayoutParams.MATCH_PARENT);
        spLp.gravity = Gravity.END;
        spLp.setMargins(0, dp(24), dp(24), dp(24));
        sidePanelBackdrop.addView(sidePanel, spLp);
        container.addView(sidePanelBackdrop, matchParent());

        // 9. In-player error recovery overlay
        errorOverlay = new LinearLayout(activity);
        errorOverlay.setOrientation(LinearLayout.VERTICAL);
        errorOverlay.setGravity(Gravity.CENTER);
        errorOverlay.setBackgroundColor(Color.argb(220, 10, 11, 16));
        errorOverlay.setPadding(dp(48), dp(36), dp(48), dp(36));
        errorOverlay.setVisibility(View.GONE);

        TextView errTitle = new TextView(activity);
        errTitle.setText("Playback Interrupted");
        errTitle.setTextColor(Color.WHITE);
        errTitle.setTextSize(26);
        errTitle.setTypeface(Typeface.DEFAULT_BOLD);
        errorOverlay.addView(errTitle);

        errorMessageView = new TextView(activity);
        errorMessageView.setTextColor(Color.rgb(200, 206, 218));
        errorMessageView.setTextSize(16);
        errorMessageView.setGravity(Gravity.CENTER);
        errorMessageView.setPadding(0, dp(10), 0, dp(24));
        errorOverlay.addView(errorMessageView);

        LinearLayout errBtns = new LinearLayout(activity);
        errBtns.setOrientation(LinearLayout.HORIZONTAL);
        errBtns.setGravity(Gravity.CENTER);
        errorRetryBtn = makeOsdButton("\u21BB  Retry", v -> retryPlayback());
        errBtns.addView(errorRetryBtn);
        errBtns.addView(makeOsdButton("Exit Player", v -> stop(false)));
        errorOverlay.addView(errBtns);
        container.addView(errorOverlay, matchParent());
    }

    public View getView() {
        return container;
    }

    public boolean isActive() {
        return active;
    }

    public void play(String payloadJson) {
        try {
            lastPayloadJson = payloadJson;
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
            defaultAudioLang = o.optString("defaultAudioLang", "");
            defaultAudioLabel = o.optString("defaultAudioLabel", "");
            hasNext = o.optBoolean("hasNext", false);
            hasPrev = o.optBoolean("hasPrev", false);
            nextTitle = o.optString("nextTitle", "");
            nextSubtitle = o.optString("nextSubtitle", "");
            JSONArray extSubs = o.optJSONArray("externalSubs");

            chapters.clear();
            JSONArray chArr = o.optJSONArray("chapters");
            if (chArr != null) {
                for (int i = 0; i < chArr.length(); i++) {
                    JSONObject ch = chArr.optJSONObject(i);
                    if (ch != null) {
                        chapters.add(new Chapter(ch.optString("name", "Chapter " + (i + 1)), ch.optLong("startMs", 0)));
                    }
                }
            }
            segments.clear();
            activeSegment = null;
            upNextDismissed = false;
            appliedDefaultAudio = false;
            speedIdx = 1; // reset speed to 1.0x for new title
            lastKnownPositionMs = startMs;

            releasePlayer();
            cancelPendingSeek();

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
            chaptersBtn.setVisibility(chapters.size() > 1 ? View.VISIBLE : View.GONE);
            prevBtn.setVisibility(hasPrev ? View.VISIBLE : View.GONE);
            nextBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            upNextTitleView.setText(nextTitle.isEmpty() ? "Next Episode" : nextTitle);
            upNextSubView.setText(nextSubtitle);
            upNextSubView.setVisibility(nextSubtitle.isEmpty() ? View.GONE : View.VISIBLE);

            scrubPill.setVisibility(View.GONE);
            skipSegmentBtn.setVisibility(View.GONE);
            upNextCard.setVisibility(View.GONE);
            sidePanelBackdrop.setVisibility(View.GONE);
            errorOverlay.setVisibility(View.GONE);
            statsHudView.setVisibility(statsHudVisible ? View.VISIBLE : View.GONE);

            active = true;
            reportedStart = false;
            lastReportTime = 0;

            container.setVisibility(View.VISIBLE);
            playerView.setResizeMode(RESIZE_MODES[resizeIdx]);
            playerView.setPlayer(player);
            if (listener != null) listener.onPlaybackStarted();

            fetchMediaSegments();

            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    bufferingSpinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                    if (state == Player.STATE_READY) {
                        chapterOverlay.setData(chapters, Math.max(0, player.getDuration()));
                        if (!reportedStart) {
                            reportedStart = true;
                            lastReportTime = System.currentTimeMillis();
                            reportSession("Sessions/Playing", null);
                        }
                    } else if (state == Player.STATE_ENDED) {
                        stop(true);
                    }
                }

                @Override
                public void onTracksChanged(Tracks tracks) {
                    if (!appliedDefaultAudio && (!defaultAudioLang.isEmpty() || !defaultAudioLabel.isEmpty())) {
                        appliedDefaultAudio = true;
                        applyPreferredAudioTrack(tracks);
                    }
                    updateSubtitleButtonLabel();
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    playPauseBtn.setText(isPlaying ? "\u23F8  Pause" : "\u25B6  Play");
                    if (reportedStart) {
                        reportSession("Sessions/Playing/Progress", isPlaying ? "Unpause" : "Pause");
                    }
                    if (isPlaying && osdVisible && !isSidePanelOpen()) {
                        scheduleOsdHide();
                    } else if (!isPlaying) {
                        ui.removeCallbacks(hideOsdTask);
                    }
                }

                @Override
                public void onPlayerError(PlaybackException error) {
                    Log.e(TAG, "ExoPlayer error: " + error.getErrorCodeName(), error);
                    showErrorOverlay(friendlyErrorMessage(error));
                }
            });

            player.setMediaItem(itemBuilder.build(), startMs);
            player.prepare();
            player.setPlayWhenReady(true);

            updateSubtitleButtonLabel();
            showOsd();
            ui.removeCallbacks(tickTask);
            ui.post(tickTask);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start native playback", e);
            showErrorOverlay("Couldn't start playback (" + e.getMessage() + ")");
        }
    }

    public void stop(boolean completed) {
        if (!active && player == null) return;
        ui.removeCallbacks(tickTask);
        ui.removeCallbacks(hideOsdTask);
        ui.removeCallbacks(hideScrubPillTask);
        cancelPendingSeek();
        if (reportedStart) {
            reportSession("Sessions/Playing/Stopped", null);
            reportedStart = false;
        }
        active = false;
        osdVisible = false;
        osdRoot.animate().cancel();
        osdRoot.setVisibility(View.GONE);
        bufferingSpinner.setVisibility(View.GONE);
        scrubPill.setVisibility(View.GONE);
        skipSegmentBtn.setVisibility(View.GONE);
        upNextCard.setVisibility(View.GONE);
        sidePanelBackdrop.setVisibility(View.GONE);
        errorOverlay.setVisibility(View.GONE);
        statsHudView.setVisibility(View.GONE);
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

    // ----- remote control handling -----

    public boolean handleKeyEvent(KeyEvent event) {
        if (!active) return false;
        int code = event.getKeyCode();
        int action = event.getAction();

        // Error overlay active
        if (errorOverlay.getVisibility() == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) stop(false);
                return true;
            }
            return false;
        }

        // Custom side-panel active (Audio / Subtitles / Chapters / Options)
        if (isSidePanelOpen()) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) closeSidePanel();
                return true;
            }
            return false;
        }

        // Back / Escape
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (scrubbing) {
                    cancelPendingSeek();
                    updateProgressUi(player != null ? Math.max(0, player.getCurrentPosition()) : 0);
                    hideScrubPillSoon();
                } else if (osdVisible && player != null && player.isPlaying()) {
                    hideOsd();
                } else {
                    stop(false);
                }
            }
            return true;
        }

        // Dedicated media keys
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
            if (action == KeyEvent.ACTION_DOWN) queueRelativeSeek(-SEEK_BACK_MS, false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (action == KeyEvent.ACTION_DOWN) queueRelativeSeek(SEEK_FWD_MS, false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_NEXT && hasNext) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                stop(false);
                if (listener != null) listener.onNextRequested();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS && hasPrev) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                stop(false);
                if (listener != null) listener.onPrevRequested();
            }
            return true;
        }

        // OSD hidden: fast remote shortcuts
        if (!osdVisible) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (event.getRepeatCount() == 0) {
                        if (scrubbing) {
                            commitPendingSeek();
                        } else if (skipSegmentBtn.getVisibility() == View.VISIBLE && activeSegment != null) {
                            skipActiveSegment();
                        } else if (upNextCard.getVisibility() == View.VISIBLE && hasNext) {
                            stop(false);
                            if (listener != null) listener.onNextRequested();
                        } else {
                            togglePlayPause();
                            showOsd();
                        }
                    }
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    queueRelativeSeek(-SEEK_BACK_MS, false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    queueRelativeSeek(SEEK_FWD_MS, false);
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

        // OSD is visible: handle direct SeekBar scrubbing when focused
        if (seekBar.hasFocus()) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    queueRelativeSeek(-SEEK_BACK_MS, false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    queueRelativeSeek(SEEK_FWD_MS, false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (scrubbing) commitPendingSeek();
                    else togglePlayPause();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (scrubbing) commitPendingSeek();
                    playPauseBtn.requestFocus();
                    scheduleOsdHide();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    scheduleOsdHide();
                    return true;
                }
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                return true;
            }
        }

        // Normal OSD button focus navigation
        if (action == KeyEvent.ACTION_DOWN) {
            scheduleOsdHide();
        }
        return false;
    }

    // ----- coalesced & accelerating seeking -----

    private void queueRelativeSeek(long baseStepMs, boolean immediateFromButton) {
        if (player == null) return;
        long dur = player.getDuration();
        long now = System.currentTimeMillis();
        int dir = baseStepMs >= 0 ? 1 : -1;

        long step = baseStepMs;
        if (!immediateFromButton) {
            if (dir == lastSeekDir && (now - lastSeekInputTime) < 650) {
                seekRepeatCount++;
            } else {
                seekRepeatCount = 0;
            }
            lastSeekDir = dir;
            lastSeekInputTime = now;

            // Progressive seek acceleration on rapid/held taps
            if (seekRepeatCount >= 14) step = dir * 120_000L;
            else if (seekRepeatCount >= 8) step = dir * 60_000L;
            else if (seekRepeatCount >= 3) step = dir * 30_000L;
            else step = dir * 10_000L;
        } else {
            seekRepeatCount = 0;
        }

        if (!scrubbing) {
            scrubbing = true;
            scrubBasePosMs = Math.max(0, player.getCurrentPosition());
            pendingSeekMs = scrubBasePosMs;
            pendingSeekDeltaMs = 0;
        }

        long target = pendingSeekMs + step;
        if (target < 0) target = 0;
        if (dur > 0 && target > dur) target = Math.max(0, dur - 1000);
        pendingSeekMs = target;
        pendingSeekDeltaMs = pendingSeekMs - scrubBasePosMs;

        updateProgressUi(pendingSeekMs);
        showScrubPreview(pendingSeekMs, pendingSeekDeltaMs);

        ui.removeCallbacks(commitSeekTask);
        if (immediateFromButton) {
            commitPendingSeek();
        } else {
            ui.postDelayed(commitSeekTask, SEEK_COMMIT_DELAY_MS);
        }
        if (osdVisible) scheduleOsdHide();
    }

    private void commitPendingSeek() {
        ui.removeCallbacks(commitSeekTask);
        if (!scrubbing || player == null || pendingSeekMs < 0) {
            scrubbing = false;
            return;
        }
        long target = pendingSeekMs;
        scrubbing = false;
        pendingSeekMs = -1;
        pendingSeekDeltaMs = 0;
        seekRepeatCount = 0;

        player.seekTo(target);
        lastKnownPositionMs = target;
        updateProgressUi(target);
        hideScrubPillSoon();
        if (reportedStart) {
            reportSession("Sessions/Playing/Progress", "TimeUpdate");
        }
    }

    private void cancelPendingSeek() {
        ui.removeCallbacks(commitSeekTask);
        scrubbing = false;
        pendingSeekMs = -1;
        pendingSeekDeltaMs = 0;
        seekRepeatCount = 0;
    }

    private void showScrubPreview(long targetMs, long deltaMs) {
        String sign = deltaMs >= 0 ? "+" : "-";
        String deltaStr = formatDelta(Math.abs(deltaMs));
        String chName = chapterNameAt(targetMs);
        String text = sign + deltaStr + "   \u2022   " + formatTime(targetMs)
                + (chName != null && !chName.isEmpty() ? "   \u00b7   " + chName : "");
        scrubPill.animate().cancel();
        scrubPill.setText(text);
        scrubPill.setAlpha(1f);
        scrubPill.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideScrubPillTask);
    }

    private void hideScrubPillSoon() {
        ui.removeCallbacks(hideScrubPillTask);
        ui.postDelayed(hideScrubPillTask, 900);
    }

    private void togglePlayPause() {
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
        } else {
            player.play();
        }
    }

    // ----- OSD visibility & progress UI -----

    private void showOsd() {
        osdVisible = true;
        osdRoot.animate().cancel();
        if (osdRoot.getVisibility() != View.VISIBLE) {
            osdRoot.setAlpha(0f);
            osdRoot.setVisibility(View.VISIBLE);
        }
        osdRoot.animate().alpha(1f).setDuration(180).start();
        updateProgressUi(scrubbing && pendingSeekMs >= 0 ? pendingSeekMs
                : (player != null ? Math.max(0, player.getCurrentPosition()) : 0));
        if (!seekBar.hasFocus()) {
            playPauseBtn.requestFocus();
        }
        scheduleOsdHide();
    }

    private void hideOsd() {
        osdVisible = false;
        ui.removeCallbacks(hideOsdTask);
        osdRoot.animate().cancel();
        osdRoot.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            if (!osdVisible) osdRoot.setVisibility(View.GONE);
        }).start();
    }

    private void scheduleOsdHide() {
        ui.removeCallbacks(hideOsdTask);
        if (player != null && player.isPlaying() && !isSidePanelOpen()) {
            ui.postDelayed(hideOsdTask, OSD_HIDE_MS);
        }
    }

    private void updateProgressUi(long pos) {
        if (player == null) return;
        long dur = Math.max(0, player.getDuration());
        posView.setText(formatTime(pos));
        if (dur > 0) {
            long rem = Math.max(0, dur - pos);
            remView.setText("-" + formatTime(rem) + " / " + formatTime(dur));
            float speed = SPEED_STEPS[speedIdx];
            long realRemMs = (long) (rem / Math.max(0.25f, speed));
            endsAtView.setText("Ends at " + endsAtFormat.format(new Date(System.currentTimeMillis() + realRemMs)));
            seekBar.setProgress((int) Math.min(1000, (pos * 1000) / dur));
            long buf = Math.max(pos, player.getBufferedPosition());
            seekBar.setSecondaryProgress((int) Math.min(1000, (buf * 1000) / dur));
        } else {
            remView.setText("--:--");
            endsAtView.setText("");
        }
    }

    private void updateContextualOverlays(long posMs) {
        if (player == null || isSidePanelOpen() || errorOverlay.getVisibility() == View.VISIBLE) {
            skipSegmentBtn.setVisibility(View.GONE);
            upNextCard.setVisibility(View.GONE);
            return;
        }
        long dur = Math.max(0, player.getDuration());

        // Check active MediaSegment (Intro / Outro)
        MediaSegment matched = null;
        for (MediaSegment seg : segments) {
            if (posMs >= seg.startMs && posMs < seg.endMs - 1500) {
                matched = seg;
                break;
            }
        }
        activeSegment = matched;

        // Check Up Next window (last 25s or during Outro when next episode exists)
        boolean inOutro = matched != null && "Outro".equalsIgnoreCase(matched.type);
        boolean nearEnd = dur > 60_000 && (dur - posMs) <= UP_NEXT_LEAD_MS && (dur - posMs) > 1000;
        boolean showUpNext = hasNext && !upNextDismissed && (nearEnd || inOutro);

        if (showUpNext) {
            skipSegmentBtn.setVisibility(View.GONE);
            if (upNextCard.getVisibility() != View.VISIBLE) {
                upNextCard.setVisibility(View.VISIBLE);
                if (!osdVisible) upNextPlayBtn.requestFocus();
            }
            long secsLeft = Math.max(1, (dur - posMs) / 1000);
            upNextPlayBtn.setText("\u25B6  Play Next (" + secsLeft + "s)");
        } else {
            upNextCard.setVisibility(View.GONE);
            if (matched != null) {
                String label = "Outro".equalsIgnoreCase(matched.type) ? "Skip Credits  \u23ED" : "Skip Intro  \u23ED";
                skipSegmentBtn.setText(label);
                skipSegmentBtn.setVisibility(View.VISIBLE);
            } else {
                skipSegmentBtn.setVisibility(View.GONE);
            }
        }
    }

    private void skipActiveSegment() {
        if (player == null || activeSegment == null) return;
        long target = activeSegment.endMs;
        activeSegment = null;
        skipSegmentBtn.setVisibility(View.GONE);
        player.seekTo(target);
        updateProgressUi(target);
        if (reportedStart) reportSession("Sessions/Playing/Progress", "TimeUpdate");
    }

    private void updateStatsHud() {
        if (player == null) return;
        Format vf = player.getVideoFormat();
        Format af = player.getAudioFormat();
        long pos = Math.max(0, player.getCurrentPosition());
        long bufAheadSec = Math.max(0, (player.getBufferedPosition() - pos) / 1000);

        String vStr = "N/A";
        if (vf != null) {
            String codec = vf.sampleMimeType != null ? vf.sampleMimeType.replace("video/", "").toUpperCase(Locale.US) : "";
            String fps = vf.frameRate > 0 ? String.format(Locale.US, " %.2ffps", vf.frameRate) : "";
            vStr = vf.width + "\u00d7" + vf.height + " " + codec + fps;
        }
        String aStr = "N/A";
        if (af != null) {
            String codec = af.sampleMimeType != null ? af.sampleMimeType.replace("audio/", "").toUpperCase(Locale.US) : "";
            String ch = af.channelCount == 6 ? "5.1" : af.channelCount == 8 ? "7.1" : (af.channelCount > 0 ? af.channelCount + "ch" : "");
            aStr = (codec + " " + ch).trim();
        }
        String text = "Method: " + playMethod + "\n"
                + "Video : " + vStr + "\n"
                + "Audio : " + aStr + "\n"
                + "Buffer: " + bufAheadSec + "s  |  Speed: " + SPEED_STEPS[speedIdx] + "x";
        statsHudView.setText(text);
    }

    // ----- custom dark TV side-panel (Audio / Subtitles / Chapters / Options) -----

    private boolean isSidePanelOpen() {
        return sidePanelBackdrop.getVisibility() == View.VISIBLE;
    }

    private void openSidePanel(String title, View returnFocus) {
        ui.removeCallbacks(hideOsdTask);
        sidePanelReturnFocus = returnFocus;
        sidePanelTitle.setText(title);
        sidePanelList.removeAllViews();
        sidePanelBackdrop.setVisibility(View.VISIBLE);
    }

    private void closeSidePanel() {
        sidePanelBackdrop.setVisibility(View.GONE);
        if (sidePanelReturnFocus != null && sidePanelReturnFocus.getVisibility() == View.VISIBLE) {
            sidePanelReturnFocus.requestFocus();
        } else if (osdVisible) {
            playPauseBtn.requestFocus();
        }
        scheduleOsdHide();
    }

    private void addSidePanelItem(String label, boolean selected, boolean requestFocus, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText((selected ? "\u2713  " : "     ") + label);
        b.setAllCaps(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextSize(15);
        b.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleSidePanelItem(b, selected, false);
        b.setOnFocusChangeListener((v, hasFocus) -> styleSidePanelItem(b, selected, hasFocus));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        sidePanelList.addView(b, lp);
        if (requestFocus) {
            b.post(b::requestFocus);
        }
    }

    private void styleSidePanelItem(Button b, boolean selected, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        if (focused) {
            bg.setColor(Color.WHITE);
            b.setTextColor(Color.BLACK);
        } else if (selected) {
            bg.setColor(Color.argb(145, 70, 78, 104));
            bg.setStroke(dp(1), Color.argb(110, 170, 200, 245));
            b.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.argb(100, 36, 40, 52));
            b.setTextColor(Color.rgb(225, 228, 238));
        }
        b.setBackground(bg);
    }

    private void openTrackPanel(int trackType, String dialogTitle, View returnFocus) {
        if (player == null) return;
        Tracks tracks = player.getCurrentTracks();
        List<String> labels = new ArrayList<>();
        List<TrackGroup> groups = new ArrayList<>();
        List<Integer> indices = new ArrayList<>();
        int checked = -1;

        boolean allowOff = (trackType == C.TRACK_TYPE_TEXT);
        if (allowOff) {
            labels.add("Off");
            groups.add(null);
            indices.add(-1);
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
                indices.add(i);
            }
        }

        openSidePanel(dialogTitle, returnFocus);
        if (labels.isEmpty() || (allowOff && labels.size() == 1)) {
            addSidePanelItem("None available", false, true, v -> closeSidePanel());
            return;
        }
        if (checked == -1) checked = 0;

        for (int idx = 0; idx < labels.size(); idx++) {
            final int which = idx;
            final boolean isSel = (idx == checked);
            addSidePanelItem(labels.get(idx), isSel, isSel, v -> {
                if (player != null) {
                    TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
                    if (allowOff && which == 0) {
                        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
                        b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
                    } else {
                        b.setTrackTypeDisabled(trackType, false);
                        b.setOverrideForType(new TrackSelectionOverride(groups.get(which), indices.get(which)));
                    }
                    player.setTrackSelectionParameters(b.build());
                    updateSubtitleButtonLabel();
                }
                closeSidePanel();
            });
        }
    }

    private void openChaptersPanel(View returnFocus) {
        if (player == null || chapters.isEmpty()) return;
        long pos = Math.max(0, player.getCurrentPosition());
        int currentIdx = 0;
        for (int i = 0; i < chapters.size(); i++) {
            if (pos >= chapters.get(i).startMs) currentIdx = i;
        }
        openSidePanel("Chapters", returnFocus);
        for (int i = 0; i < chapters.size(); i++) {
            final Chapter ch = chapters.get(i);
            final boolean isCur = (i == currentIdx);
            addSidePanelItem(formatTime(ch.startMs) + "  \u00b7  " + ch.name, isCur, isCur, v -> {
                if (player != null) {
                    player.seekTo(ch.startMs);
                    updateProgressUi(ch.startMs);
                    if (reportedStart) reportSession("Sessions/Playing/Progress", "TimeUpdate");
                }
                closeSidePanel();
            });
        }
    }

    private void openOptionsPanel(View returnFocus) {
        openSidePanel("Playback Options", returnFocus);
        addSidePanelItem("Playback Speed:  " + SPEED_STEPS[speedIdx] + "x", speedIdx != 1, true, v -> {
            speedIdx = (speedIdx + 1) % SPEED_STEPS.length;
            if (player != null) player.setPlaybackSpeed(SPEED_STEPS[speedIdx]);
            openOptionsPanel(returnFocus);
        });
        addSidePanelItem("Aspect Ratio:  " + RESIZE_LABELS[resizeIdx], resizeIdx != 0, false, v -> {
            resizeIdx = (resizeIdx + 1) % RESIZE_MODES.length;
            playerView.setResizeMode(RESIZE_MODES[resizeIdx]);
            openOptionsPanel(returnFocus);
        });
        addSidePanelItem("Subtitle Size:  " + SUB_SIZE_LABELS[subSizeIdx], subSizeIdx != 1, false, v -> {
            subSizeIdx = (subSizeIdx + 1) % SUB_SIZE_MULTS.length;
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_SUB_SCALE, subSizeIdx).apply();
            applySubtitleStyle();
            openOptionsPanel(returnFocus);
        });
        addSidePanelItem("Media Info HUD:  " + (statsHudVisible ? "On" : "Off"), statsHudVisible, false, v -> {
            statsHudVisible = !statsHudVisible;
            statsHudView.setVisibility(statsHudVisible ? View.VISIBLE : View.GONE);
            if (statsHudVisible) updateStatsHud();
            openOptionsPanel(returnFocus);
        });
    }

    // ----- track & subtitle helpers -----

    private void applySubtitleStyle() {
        SubtitleView subView = playerView.getSubtitleView();
        if (subView != null) {
            subView.setStyle(new CaptionStyleCompat(
                    Color.WHITE,
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                    Color.argb(230, 0, 0, 0),
                    Typeface.SANS_SERIF));
            subView.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * SUB_SIZE_MULTS[subSizeIdx]);
        }
    }

    private void applyPreferredAudioTrack(Tracks tracks) {
        if (player == null) return;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            TrackGroup tg = g.getMediaTrackGroup();
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                boolean labelMatch = !defaultAudioLabel.isEmpty() && f.label != null
                        && defaultAudioLabel.toLowerCase(Locale.US).contains(f.label.toLowerCase(Locale.US));
                boolean langMatch = !defaultAudioLang.isEmpty() && f.language != null
                        && f.language.toLowerCase(Locale.US).startsWith(defaultAudioLang);
                if (labelMatch || langMatch) {
                    if (!g.isTrackSelected(i)) {
                        TrackSelectionParameters params = player.getTrackSelectionParameters()
                                .buildUpon()
                                .setOverrideForType(new TrackSelectionOverride(tg, i))
                                .build();
                        player.setTrackSelectionParameters(params);
                    }
                    return;
                }
            }
        }
    }

    private void updateSubtitleButtonLabel() {
        if (player == null) {
            subsBtn.setText("CC  Off");
            return;
        }
        if (player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            subsBtn.setText("CC  Off");
            return;
        }
        Tracks tracks = player.getCurrentTracks();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) {
                    Format f = g.getTrackFormat(i);
                    String code = (f.language != null && !f.language.isEmpty() && !"und".equals(f.language))
                            ? f.language.toUpperCase(Locale.US)
                            : "On";
                    if (code.length() > 3) code = code.substring(0, 3);
                    subsBtn.setText("CC  " + code);
                    return;
                }
            }
        }
        subsBtn.setText("CC  Off");
    }

    private String chapterNameAt(long posMs) {
        String name = null;
        for (Chapter ch : chapters) {
            if (posMs >= ch.startMs) name = ch.name;
            else break;
        }
        return name;
    }

    // ----- error recovery -----

    private void showErrorOverlay(String msg) {
        ui.removeCallbacks(hideOsdTask);
        cancelPendingSeek();
        bufferingSpinner.setVisibility(View.GONE);
        sidePanelBackdrop.setVisibility(View.GONE);
        skipSegmentBtn.setVisibility(View.GONE);
        upNextCard.setVisibility(View.GONE);
        osdRoot.setVisibility(View.GONE);
        osdVisible = false;
        errorMessageView.setText(msg);
        errorOverlay.setVisibility(View.VISIBLE);
        errorRetryBtn.requestFocus();
    }

    private void retryPlayback() {
        if (lastPayloadJson == null || lastPayloadJson.isEmpty()) {
            stop(false);
            return;
        }
        try {
            JSONObject o = new JSONObject(lastPayloadJson);
            if (lastKnownPositionMs > 0) o.put("startPositionMs", lastKnownPositionMs);
            play(o.toString());
        } catch (Exception e) {
            stop(false);
        }
    }

    private static String friendlyErrorMessage(PlaybackException e) {
        int code = e.errorCode;
        if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) {
            return "Connection to the Jellyfin server timed out. Check your network and try again.";
        }
        if (code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FAILED) {
            return "The TV hardware decoder couldn't decode this stream (" + e.getErrorCodeName() + ").";
        }
        return "Playback failed (" + e.getErrorCodeName() + ").";
    }

    // ----- Jellyfin API helpers -----

    private void fetchMediaSegments() {
        if (serverUrl.isEmpty() || itemId.isEmpty()) return;
        final String targetId = itemId;
        final String urlStr = serverUrl + "/MediaSegments/" + targetId;
        final String auth = authHeader;
        net.execute(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(urlStr).openConnection();
                c.setRequestMethod("GET");
                c.setConnectTimeout(3000);
                c.setReadTimeout(3000);
                if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
                if (c.getResponseCode() != 200) return;
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                try (InputStream is = c.getInputStream()) {
                    int n;
                    while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
                }
                JSONObject root = new JSONObject(new String(baos.toByteArray(), StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("Items");
                if (arr == null || arr.length() == 0) return;
                List<MediaSegment> parsed = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject s = arr.optJSONObject(i);
                    if (s == null) continue;
                    String type = s.optString("Type", "");
                    if (!"Intro".equalsIgnoreCase(type) && !"Outro".equalsIgnoreCase(type)) continue;
                    long startMs = s.optLong("StartTicks", 0) / 10_000L;
                    long endMs = s.optLong("EndTicks", 0) / 10_000L;
                    if (endMs > startMs + 2000) {
                        parsed.add(new MediaSegment(type, startMs, endMs));
                    }
                }
                if (!parsed.isEmpty()) {
                    ui.post(() -> {
                        if (active && targetId.equals(itemId)) {
                            segments.clear();
                            segments.addAll(parsed);
                        }
                    });
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        });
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

    // ----- UI styling helpers -----

    private void styleSeekRow(boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        if (focused) {
            bg.setColor(Color.argb(120, 255, 255, 255));
            bg.setStroke(dp(2), Color.WHITE);
        } else {
            bg.setColor(Color.TRANSPARENT);
        }
        seekRowBox.setBackground(bg);
    }

    private Button makeOsdButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleOsdButton(b, false);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            styleOsdButton(b, hasFocus);
            v.animate().scaleX(hasFocus ? 1.07f : 1.0f).scaleY(hasFocus ? 1.07f : 1.0f).setDuration(90).start();
            if (hasFocus) scheduleOsdHide();
        });
        b.setOnClickListener(v -> {
            scheduleOsdHide();
            click.onClick(v);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleOsdButton(Button b, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        if (focused) {
            bg.setColor(Color.WHITE);
            bg.setStroke(dp(2), Color.WHITE);
            b.setTextColor(Color.BLACK);
        } else {
            bg.setColor(Color.argb(165, 34, 37, 48));
            bg.setStroke(dp(1), Color.argb(65, 255, 255, 255));
            b.setTextColor(Color.WHITE);
        }
        b.setBackground(bg);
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
                sb.append(" \u00b7 ").append(f.channelCount == 6 ? "5.1" : f.channelCount == 8 ? "7.1" : f.channelCount + "ch");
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

    private static String mimeForSubCodec(String codec) {
        if ("vtt".equals(codec) || "webvtt".equals(codec)) return MimeTypes.TEXT_VTT;
        if ("ass".equals(codec) || "ssa".equals(codec)) return MimeTypes.TEXT_SSA;
        return MimeTypes.APPLICATION_SUBRIP;
    }

    private static String formatDelta(long absMs) {
        long sec = absMs / 1000;
        long m = sec / 60;
        long s = sec % 60;
        if (m > 0) return s > 0 ? (m + "m " + s + "s") : (m + "m");
        return sec + "s";
    }

    private static String formatTime(long ms) {
        long sec = Math.max(0, ms / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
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
