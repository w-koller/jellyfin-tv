package dev.wkoller.jellyfintv;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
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
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.audio.AudioCapabilities;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Media3 ExoPlayer controller styled in Option A — Apple TV+ Minimal (Cinema Glass):
 * - Crisp custom Canvas vector icons (zero Unicode emoji buttons)
 * - Custom pure-white rounded capsule timeline with chapter cuts & focusable D-pad scrubbing
 * - Coalesced & progressively accelerating seeks with live chapter/time scrub pill
 * - Split frosted-glass bottom dock: circular transport icons left + compact labeled pills right
 * - Dynamic SubtitleView bottom padding so captions clear the OSD cleanly
 * - Remaining time + live "Ends at HH:MM" wall-clock indicator
 * - Custom dark Cinema Glass side-panel for Audio, Subtitles, Chapters, and Options
 * - Jellyfin Media Segments ("Skip Intro" / "Skip Credits") & "Up Next" credits card
 * - In-player error overlay with Retry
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
    private static final long TRANSITION_TIMEOUT_MS = 15_000;
    private static final long AUDIO_ROUTE_SETTLE_MS = 700;

    private static final int ICON_BACK = 1;
    private static final int ICON_PAUSE = 2;
    private static final int ICON_PLAY = 3;
    private static final int ICON_SKIP_BACK_10 = 4;
    private static final int ICON_SKIP_FWD_30 = 5;
    private static final int ICON_PREV = 6;
    private static final int ICON_NEXT = 7;
    private static final int ICON_AUDIO = 8;
    private static final int ICON_CC = 9;
    private static final int ICON_CHAPTERS = 10;
    private static final int ICON_OPTIONS = 11;
    private static final int ICON_BLUETOOTH = 12;

    private static final int ACCENT_SKY = Color.rgb(115, 209, 255);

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
        /** The player stays on screen while the web page looks up the next (or previous) item. */
        void onNextRequested();
        void onPrevRequested();
        /** Nothing on this TV can play the item's sound: ask the server to convert it to stereo AAC. */
        void onAudioConversionNeeded(long positionMs, int audioStreamIndex, int subtitleStreamIndex);
        void onKeepAwakeChanged(boolean awake);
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
        final String type;
        final long startMs;
        final long endMs;

        MediaSegment(String type, long startMs, long endMs) {
            this.type = type;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    /** Crisp geometric vector icons drawn natively via Android Canvas (Apple TV+ aesthetic). */
    private static class VectorIconDrawable extends Drawable {
        private int kind;
        private int tintColor = Color.WHITE;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final Path path = new Path();

        VectorIconDrawable(int kind, int color) {
            this.kind = kind;
            this.tintColor = color;
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        void setKind(int newKind) {
            if (this.kind != newKind) {
                this.kind = newKind;
                invalidateSelf();
            }
        }

        void setColor(int color) {
            if (this.tintColor != color) {
                this.tintColor = color;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float sz = Math.min(b.width(), b.height());
            if (sz <= 0) return;
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            fillPaint.setColor(tintColor);
            strokePaint.setColor(tintColor);
            textPaint.setColor(tintColor);

            switch (kind) {
                case ICON_PAUSE: {
                    float bw = sz * 0.22f;
                    float bh = sz * 0.68f;
                    float gap = sz * 0.16f;
                    float r = bw * 0.36f;
                    rf.set(cx - gap / 2f - bw, cy - bh / 2f, cx - gap / 2f, cy + bh / 2f);
                    c.drawRoundRect(rf, r, r, fillPaint);
                    rf.set(cx + gap / 2f, cy - bh / 2f, cx + gap / 2f + bw, cy + bh / 2f);
                    c.drawRoundRect(rf, r, r, fillPaint);
                    break;
                }
                case ICON_PLAY: {
                    float r = sz * 0.36f;
                    float ox = sz * 0.05f;
                    path.reset();
                    path.moveTo(cx - r * 0.72f + ox, cy - r);
                    path.lineTo(cx + r * 0.96f + ox, cy);
                    path.lineTo(cx - r * 0.72f + ox, cy + r);
                    path.close();
                    c.drawPath(path, fillPaint);
                    break;
                }
                case ICON_BACK: {
                    strokePaint.setStrokeWidth(sz * 0.105f);
                    path.reset();
                    path.moveTo(cx + sz * 0.12f, cy - sz * 0.27f);
                    path.lineTo(cx - sz * 0.16f, cy);
                    path.lineTo(cx + sz * 0.12f, cy + sz * 0.27f);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case ICON_SKIP_BACK_10:
                case ICON_SKIP_FWD_30: {
                    boolean fwd = (kind == ICON_SKIP_FWD_30);
                    strokePaint.setStrokeWidth(sz * 0.092f);
                    float rad = sz * 0.38f;
                    float acy = cy + sz * 0.03f;
                    rf.set(cx - rad, acy - rad, cx + rad, acy + rad);
                    if (fwd) {
                        c.drawArc(rf, -90f, 295f, false, strokePaint);
                        float ax = cx + sz * 0.04f;
                        float ay = acy - rad;
                        path.reset();
                        path.moveTo(ax - sz * 0.11f, ay - sz * 0.09f);
                        path.lineTo(ax + sz * 0.06f, ay);
                        path.lineTo(ax - sz * 0.11f, ay + sz * 0.09f);
                        c.drawPath(path, strokePaint);
                    } else {
                        c.drawArc(rf, -90f, -295f, false, strokePaint);
                        float ax = cx - sz * 0.04f;
                        float ay = acy - rad;
                        path.reset();
                        path.moveTo(ax + sz * 0.11f, ay - sz * 0.09f);
                        path.lineTo(ax - sz * 0.06f, ay);
                        path.lineTo(ax + sz * 0.11f, ay + sz * 0.09f);
                        c.drawPath(path, strokePaint);
                    }
                    textPaint.setTextSize(sz * 0.32f);
                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    float ty = acy - (fm.ascent + fm.descent) / 2f;
                    c.drawText(fwd ? "30" : "10", cx, ty, textPaint);
                    break;
                }
                case ICON_PREV:
                case ICON_NEXT: {
                    boolean next = (kind == ICON_NEXT);
                    float h = sz * 0.52f;
                    float bw = sz * 0.105f;
                    float r = bw * 0.4f;
                    if (next) {
                        rf.set(cx + sz * 0.14f, cy - h / 2f, cx + sz * 0.14f + bw, cy + h / 2f);
                        c.drawRoundRect(rf, r, r, fillPaint);
                        path.reset();
                        path.moveTo(cx - sz * 0.26f, cy - h / 2f);
                        path.lineTo(cx + sz * 0.13f, cy);
                        path.lineTo(cx - sz * 0.26f, cy + h / 2f);
                        path.close();
                        c.drawPath(path, fillPaint);
                    } else {
                        rf.set(cx - sz * 0.245f, cy - h / 2f, cx - sz * 0.245f + bw, cy + h / 2f);
                        c.drawRoundRect(rf, r, r, fillPaint);
                        path.reset();
                        path.moveTo(cx + sz * 0.26f, cy - h / 2f);
                        path.lineTo(cx - sz * 0.13f, cy);
                        path.lineTo(cx + sz * 0.26f, cy + h / 2f);
                        path.close();
                        c.drawPath(path, fillPaint);
                    }
                    break;
                }
                case ICON_AUDIO: {
                    path.reset();
                    path.moveTo(cx - sz * 0.33f, cy - sz * 0.13f);
                    path.lineTo(cx - sz * 0.15f, cy - sz * 0.13f);
                    path.lineTo(cx + sz * 0.03f, cy - sz * 0.30f);
                    path.lineTo(cx + sz * 0.03f, cy + sz * 0.30f);
                    path.lineTo(cx - sz * 0.15f, cy + sz * 0.13f);
                    path.lineTo(cx - sz * 0.33f, cy + sz * 0.13f);
                    path.close();
                    c.drawPath(path, fillPaint);
                    strokePaint.setStrokeWidth(sz * 0.082f);
                    float w1 = sz * 0.17f;
                    rf.set(cx + sz * 0.05f - w1, cy - w1, cx + sz * 0.05f + w1, cy + w1);
                    c.drawArc(rf, -42f, 84f, false, strokePaint);
                    float w2 = sz * 0.31f;
                    rf.set(cx + sz * 0.05f - w2, cy - w2, cx + sz * 0.05f + w2, cy + w2);
                    c.drawArc(rf, -42f, 84f, false, strokePaint);
                    break;
                }
                case ICON_BLUETOOTH: {
                    strokePaint.setStrokeWidth(sz * 0.085f);
                    float x = sz * 0.2f;
                    float y = sz * 0.2f;
                    path.reset();
                    path.moveTo(cx - x, cy - y);
                    path.lineTo(cx + x, cy + y);
                    path.lineTo(cx, cy + sz * 0.4f);
                    path.lineTo(cx, cy - sz * 0.4f);
                    path.lineTo(cx + x, cy - y);
                    path.lineTo(cx - x, cy + y);
                    c.drawPath(path, strokePaint);
                    break;
                }
                case ICON_CC: {
                    strokePaint.setStrokeWidth(sz * 0.082f);
                    float w = sz * 0.80f;
                    float h = sz * 0.56f;
                    rf.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
                    c.drawRoundRect(rf, sz * 0.12f, sz * 0.12f, strokePaint);
                    textPaint.setTextSize(sz * 0.31f);
                    Paint.FontMetrics fm = textPaint.getFontMetrics();
                    c.drawText("CC", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint);
                    break;
                }
                case ICON_CHAPTERS: {
                    strokePaint.setStrokeWidth(sz * 0.09f);
                    float[] dys = { -sz * 0.23f, 0f, sz * 0.23f };
                    for (float dy : dys) {
                        c.drawCircle(cx - sz * 0.27f, cy + dy, sz * 0.052f, fillPaint);
                        c.drawLine(cx - sz * 0.11f, cy + dy, cx + sz * 0.32f, cy + dy, strokePaint);
                    }
                    break;
                }
                case ICON_OPTIONS: {
                    strokePaint.setStrokeWidth(sz * 0.082f);
                    float[] dys = { -sz * 0.22f, 0f, sz * 0.22f };
                    float[] kxs = { sz * 0.12f, -sz * 0.14f, sz * 0.06f };
                    for (int i = 0; i < 3; i++) {
                        c.drawLine(cx - sz * 0.32f, cy + dys[i], cx + sz * 0.32f, cy + dys[i], strokePaint);
                        c.drawCircle(cx + kxs[i], cy + dys[i], sz * 0.092f, fillPaint);
                    }
                    break;
                }
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Custom Apple TV+ pure-white rounded capsule timeline scrubber with chapter cuts & focus glow. */
    private static class CinemaTimelineView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bufPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint progPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint focusBoxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        private float progressFrac = 0f;
        private float bufferFrac = 0f;
        private long durationMs = 0;
        private final List<Chapter> chapters = new ArrayList<>();

        CinemaTimelineView(Context ctx) {
            super(ctx);
            setFocusable(true);
            trackPaint.setColor(Color.argb(58, 255, 255, 255));
            bufPaint.setColor(Color.argb(92, 255, 255, 255));
            progPaint.setColor(Color.argb(248, 255, 255, 255));
            cutPaint.setColor(Color.argb(155, 0, 0, 0));
            thumbHaloPaint.setColor(Color.argb(72, 255, 255, 255));
            thumbPaint.setColor(Color.WHITE);
            focusBoxPaint.setColor(Color.argb(34, 255, 255, 255));
        }

        void setState(long posMs, long bufMs, long durMs) {
            float oldProgress = progressFrac;
            float oldBuffer = bufferFrac;
            long oldDuration = durationMs;
            this.durationMs = Math.max(0, durMs);
            if (this.durationMs > 0) {
                this.progressFrac = Math.max(0f, Math.min(1f, (float) posMs / (float) this.durationMs));
                this.bufferFrac = Math.max(this.progressFrac, Math.min(1f, (float) bufMs / (float) this.durationMs));
            } else {
                this.progressFrac = 0f;
                this.bufferFrac = 0f;
            }
            if (progressFrac != oldProgress || bufferFrac != oldBuffer || durationMs != oldDuration) invalidate();
        }

        void setChapters(List<Chapter> list, long durMs) {
            chapters.clear();
            if (list != null) chapters.addAll(list);
            if (durMs > 0) this.durationMs = durMs;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = getResources().getDisplayMetrics().density;
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean focused = isFocused();
            float padX = 10f * d;
            float usableW = Math.max(1f, w - padX * 2f);
            float cy = h / 2f;
            float barH = (focused ? 8.5f : 6f) * d;
            float barR = barH / 2f;

            if (focused) {
                rf.set(0f, cy - 13f * d, w, cy + 13f * d);
                canvas.drawRoundRect(rf, 13f * d, 13f * d, focusBoxPaint);
            }

            // Base track
            rf.set(padX, cy - barH / 2f, padX + usableW, cy + barH / 2f);
            canvas.drawRoundRect(rf, barR, barR, trackPaint);

            // Buffer fill
            if (bufferFrac > 0f) {
                rf.set(padX, cy - barH / 2f, padX + usableW * bufferFrac, cy + barH / 2f);
                canvas.drawRoundRect(rf, barR, barR, bufPaint);
            }

            // Played progress fill (crisp Apple TV+ pure white)
            if (progressFrac > 0f) {
                rf.set(padX, cy - barH / 2f, padX + usableW * progressFrac, cy + barH / 2f);
                canvas.drawRoundRect(rf, barR, barR, progPaint);
            }

            // Chapter divider cuts
            if (durationMs > 0 && chapters.size() > 1) {
                float cutW = 2.2f * d;
                for (Chapter ch : chapters) {
                    if (ch.startMs <= 2000 || ch.startMs >= durationMs - 2000) continue;
                    float frac = (float) ch.startMs / (float) durationMs;
                    float cx = padX + usableW * frac;
                    canvas.drawRect(cx - cutW / 2f, cy - barH / 2f, cx + cutW / 2f, cy + barH / 2f, cutPaint);
                }
            }

            // Thumb
            float tx = padX + usableW * progressFrac;
            if (focused) {
                canvas.drawCircle(tx, cy, 13f * d, thumbHaloPaint);
            }
            canvas.drawCircle(tx, cy, (focused ? 9f : 7f) * d, thumbPaint);
        }
    }

    /** Renders a single cropped frame from a Jellyfin Trickplay sprite sheet inside a rounded Cinema Glass frame. */
    private static class TrickplayFrameView extends View {
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final Rect srcRect = new Rect();
        private final RectF dstRect = new RectF();

        private Bitmap sheet;
        private int col, row, tileW, tileH;

        TrickplayFrameView(Context ctx) {
            super(ctx);
            bgPaint.setColor(Color.rgb(18, 20, 26));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(Color.argb(110, 255, 255, 255));
        }

        void setTile(Bitmap bmp, int col, int row, int tileW, int tileH) {
            this.sheet = bmp;
            this.col = col;
            this.row = row;
            this.tileW = tileW;
            this.tileH = tileH;
            invalidate();
        }

        void clear() {
            this.sheet = null;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float d = getResources().getDisplayMetrics().density;
            float r = 10f * d;

            dstRect.set(0f, 0f, w, h);
            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(dstRect, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);
            canvas.drawRect(dstRect, bgPaint);

            if (sheet != null && !sheet.isRecycled() && tileW > 0 && tileH > 0) {
                int sx = col * tileW;
                int sy = row * tileH;
                if (sx + tileW <= sheet.getWidth() && sy + tileH <= sheet.getHeight()) {
                    srcRect.set(sx, sy, sx + tileW, sy + tileH);
                    canvas.drawBitmap(sheet, srcRect, dstRect, bmpPaint);
                }
            }
            canvas.restore();

            borderPaint.setStrokeWidth(1.5f * d);
            dstRect.inset(0.75f * d, 0.75f * d);
            canvas.drawRoundRect(dstRect, r, r, borderPaint);
        }
    }

    /** Right-side frosted glass pill with crisp vector icon + short bold label. */
    private static class GlassPillButton extends LinearLayout {
        final VectorIconDrawable iconDrawable;
        final TextView labelView;
        private int activeIconTint = Color.WHITE;
        private boolean activeHighlight = false;
        private final GradientDrawable focusedBg;
        private final GradientDrawable activeBg;
        private final GradientDrawable idleBg;

        GlassPillButton(Context ctx, int iconKind, String label, int dpPadH, int dpPadV, int dpIcon, int dpGap) {
            super(ctx);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setFocusable(true);
            setClickable(true);
            setPadding(dpPadH, dpPadV, dpPadH, dpPadV);

            iconDrawable = new VectorIconDrawable(iconKind, Color.WHITE);
            ImageView iv = new ImageView(ctx);
            iv.setImageDrawable(iconDrawable);
            LayoutParams iLp = new LayoutParams(dpIcon, dpIcon);
            iLp.setMargins(0, 0, dpGap, 0);
            addView(iv, iLp);

            labelView = new TextView(ctx);
            labelView.setText(label);
            labelView.setTextSize(13.5f);
            labelView.setTypeface(Typeface.DEFAULT_BOLD);
            labelView.setTextColor(Color.WHITE);
            labelView.setSingleLine(true);
            addView(labelView);

            float d = ctx.getResources().getDisplayMetrics().density;
            focusedBg = pillBg(Color.WHITE, Math.round(1.5f * d), Color.WHITE, d);
            activeBg = pillBg(Color.argb(42, 115, 209, 255), Math.round(d), Color.argb(120, 115, 209, 255), d);
            idleBg = pillBg(Color.argb(36, 255, 255, 255), Math.round(d), Color.argb(62, 255, 255, 255), d);
            applyStyle(false);
        }

        private static GradientDrawable pillBg(int fill, int strokePx, int stroke, float density) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(999f * density);
            bg.setColor(fill);
            bg.setStroke(strokePx, stroke);
            return bg;
        }

        void setLabel(String text) {
            setTextIfChanged(labelView, text);
        }

        void setActiveState(boolean active, int tintColor) {
            this.activeHighlight = active;
            this.activeIconTint = active ? tintColor : Color.WHITE;
            applyStyle(isFocused());
        }

        void applyStyle(boolean focused) {
            GradientDrawable bg;
            if (focused) {
                bg = focusedBg;
                labelView.setTextColor(Color.rgb(12, 14, 18));
                iconDrawable.setColor(Color.rgb(12, 14, 18));
            } else if (activeHighlight) {
                bg = activeBg;
                labelView.setTextColor(Color.WHITE);
                iconDrawable.setColor(activeIconTint);
            } else {
                bg = idleBg;
                labelView.setTextColor(Color.rgb(242, 244, 248));
                iconDrawable.setColor(Color.argb(238, 255, 255, 255));
            }
            if (getBackground() != bg) setBackground(bg);
        }
    }

    private static void setTextIfChanged(TextView v, String text) {
        // setText always re-measures, even for identical text.
        if (!TextUtils.equals(v.getText(), text)) v.setText(text);
    }

    private final Activity activity;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final ExecutorService trickplayNet = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat endsAtFormat = new SimpleDateFormat("h:mm a", Locale.getDefault());

    private final FrameLayout container;
    private final PlayerView playerView;
    private final ProgressBar bufferingSpinner;
    private final LinearLayout scrubPreviewBox;
    private final TrickplayFrameView trickplayView;
    private final TextView scrubPill;

    // Option A Cinema Glass OSD
    private final FrameLayout osdRoot;
    private final TextView titleView;
    private final TextView subtitleView;
    private final TextView badgeView;
    private final TextView endsAtView;
    private final TextView statsHudView;

    private final CinemaTimelineView timelineView;
    private final TextView posView;
    private final TextView remView;

    // Circular transport buttons (left cluster)
    private final ImageButton backBtn;
    private final ImageButton prevBtn;
    private final ImageButton back10Btn;
    private final ImageButton playPauseBtn;
    private final VectorIconDrawable playPauseIcon;
    private final ImageButton fwd30Btn;
    private final ImageButton nextBtn;

    // Frosted glass icon+label pills (right cluster)
    private final GlassPillButton audioBtn;
    private final GlassPillButton subsBtn;
    private final GlassPillButton chaptersBtn;
    private final GlassPillButton optionsBtn;

    // Floating Skip Intro / Credits glass pill
    private final GlassPillButton skipSegmentBtn;

    // Floating "Up Next" cinema glass card
    private final LinearLayout upNextCard;
    private final TextView upNextLabelView;
    private final View upNextBar;
    private final TextView upNextTitleView;
    private final TextView upNextSubView;
    private final Button upNextPlayBtn;

    // Shown between episodes, so the web page never flashes up
    private final LinearLayout transitionCurtain;
    private final TextView transitionLabelView;
    private final TextView transitionTitleView;
    private final TextView transitionSubView;

    // Overlays currently shown (or fading in); ones fading out are not in here
    private final Set<View> shownOverlays = new HashSet<>();

    // Custom dark Cinema Glass side-panel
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
    private boolean appliedDefaultTracks = false;
    private boolean transitioning = false;
    private boolean hostPaused = false;
    private boolean keepAwake = false;

    // Sound output
    private final AudioManager audioManager;
    private boolean audioCallbackRegistered = false;
    private boolean stereoMode = false;
    /** Set once this TV has refused raw Dolby sound: decode it here until the app restarts. */
    private boolean decodeOnly = false;
    private boolean bluetoothOutput = false;
    private boolean serverAudio = false;
    private String audioDecoderName = "";
    private AudioSink.AudioTrackConfig audioTrackConfig;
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
    private int subSizeIdx = 1; // Normal (persisted)
    private boolean statsHudVisible = false;

    // Session & metadata
    private String lastPayloadJson = "";
    private long lastKnownPositionMs = 0;
    private String serverUrl = "";
    private String accessToken = "";
    private String authHeader = "";
    private String itemId = "";
    private String mediaSourceId = "";
    private String playSessionId = "";
    private String playMethod = "DirectPlay";
    private String baseSubtitle = "";
    private boolean isHls = false;
    private int defaultAudioIndex = -1;
    private int defaultSubtitleIndex = -1;
    private int audioOrdinal = -1;
    private int audioCount = 0;
    private int subtitleOrdinal = -1;
    private int embeddedSubtitleCount = 0;
    private int externalSubtitleCount = 0;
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
    private long upNextWindowMs = 1;

    // Jellyfin Trickplay scrubbing thumbnail state
    private boolean hasTrickplay = false;
    private int tpWidth = 0;
    private int tpHeight = 0;
    private int tpTileCols = 10;
    private int tpTileRows = 10;
    private int tpThumbCount = 0;
    private int tpIntervalMs = 10_000;
    private long lastPreviewMs = -1;
    private final Set<Integer> fetchingSheets = new HashSet<>();
    private final Map<Integer, Bitmap> trickplayCache = new LinkedHashMap<Integer, Bitmap>(6, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Bitmap> eldest) {
            if (size() > 4) {
                Bitmap old = eldest.getValue();
                if (old != null && !old.isRecycled()) old.recycle();
                return true;
            }
            return false;
        }
    };

    private final Runnable hideOsdTask = this::hideOsd;
    private final Runnable hideScrubPillTask = new Runnable() {
        @Override
        public void run() {
            if (timelineView.hasFocus() && osdVisible) return;
            scrubPreviewBox.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                if (!scrubbing && !(timelineView.hasFocus() && osdVisible)) {
                    scrubPreviewBox.setVisibility(View.GONE);
                }
            }).start();
        }
    };
    private final Runnable commitSeekTask = this::commitPendingSeek;
    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (!active || player == null) return;
            long pos = Math.max(0, player.getCurrentPosition());
            if (pos > 0) lastKnownPositionMs = pos;
            if (!scrubbing && osdVisible) {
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

    private final Runnable transitionTimeoutTask = () -> {
        if (transitioning) stop(false);
    };
    private final Runnable audioRouteTask = this::onAudioRouteMayHaveChanged;
    private final AudioDeviceCallback audioDeviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            scheduleAudioRouteCheck();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            scheduleAudioRouteCheck();
        }
    };

    public NativePlayerController(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        this.audioManager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);

        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        subSizeIdx = Math.max(0, Math.min(SUB_SIZE_MULTS.length - 1, prefs.getInt(KEY_SUB_SCALE, 1)));

        container = new FrameLayout(activity);
        container.setBackgroundColor(Color.BLACK);
        container.setVisibility(View.GONE);

        // 1. ExoPlayer SurfaceView
        playerView = new PlayerView(activity);
        playerView.setUseController(false);
        playerView.setBackgroundColor(Color.BLACK);
        playerView.setResizeMode(RESIZE_MODES[resizeIdx]);
        applySubtitleStyle(false);
        container.addView(playerView, matchParent());

        // 2. Minimal white buffering spinner
        bufferingSpinner = new ProgressBar(activity);
        bufferingSpinner.setIndeterminate(true);
        bufferingSpinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        bufferingSpinner.setVisibility(View.GONE);
        FrameLayout.LayoutParams spinLp = new FrameLayout.LayoutParams(dp(48), dp(48));
        spinLp.gravity = Gravity.CENTER;
        container.addView(bufferingSpinner, spinLp);

        // 3. Media Info / Stats HUD (Cinema Glass)
        statsHudView = new TextView(activity);
        statsHudView.setTextColor(Color.rgb(232, 236, 244));
        statsHudView.setTextSize(12);
        statsHudView.setTypeface(Typeface.MONOSPACE);
        statsHudView.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(Color.argb(205, 14, 16, 22));
        hudBg.setStroke(dp(1), Color.argb(60, 255, 255, 255));
        hudBg.setCornerRadius(dp(12));
        statsHudView.setBackground(hudBg);
        statsHudView.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hudLp.gravity = Gravity.TOP | Gravity.END;
        hudLp.setMargins(dp(42), dp(98), dp(42), 0);
        container.addView(statsHudView, hudLp);

        // 4. Live Cinema Glass Scrub Preview Card (Trickplay frame + time/delta/chapter caption)
        scrubPreviewBox = new LinearLayout(activity);
        scrubPreviewBox.setOrientation(LinearLayout.VERTICAL);
        scrubPreviewBox.setGravity(Gravity.CENTER_HORIZONTAL);
        scrubPreviewBox.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable scrubBg = new GradientDrawable();
        scrubBg.setColor(Color.argb(226, 14, 16, 22));
        scrubBg.setStroke(dp(1), Color.argb(80, 255, 255, 255));
        scrubBg.setCornerRadius(dp(14));
        scrubPreviewBox.setBackground(scrubBg);
        scrubPreviewBox.setVisibility(View.GONE);

        trickplayView = new TrickplayFrameView(activity);
        trickplayView.setVisibility(View.GONE);
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(dp(224), dp(126));
        tpLp.setMargins(0, 0, 0, dp(6));
        scrubPreviewBox.addView(trickplayView, tpLp);

        scrubPill = new TextView(activity);
        scrubPill.setTextColor(Color.WHITE);
        scrubPill.setTextSize(14.5f);
        scrubPill.setTypeface(Typeface.DEFAULT_BOLD);
        scrubPill.setGravity(Gravity.CENTER);
        scrubPill.setPadding(dp(10), dp(2), dp(10), dp(2));
        scrubPill.setSingleLine(true);
        scrubPill.setEllipsize(TextUtils.TruncateAt.END);
        scrubPill.setMaxWidth(dp(320));
        scrubPreviewBox.addView(scrubPill);

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.gravity = Gravity.BOTTOM | Gravity.START;
        pillLp.setMargins(dp(44), 0, dp(44), dp(138));
        container.addView(scrubPreviewBox, pillLp);

        // 5. Option A — Apple TV+ Minimal (Cinema Glass) OSD
        osdRoot = new FrameLayout(activity);
        osdRoot.setVisibility(View.GONE);
        osdRoot.setAlpha(0f);
        osdRoot.setClipChildren(false);
        osdRoot.setClipToPadding(false);

        // Top cinema vignette bar
        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(44), dp(30), dp(44), dp(48));
        topBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { Color.argb(205, 0, 0, 0), Color.TRANSPARENT }));

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleView = new TextView(activity);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(27);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleView);

        subtitleView = new TextView(activity);
        subtitleView.setTextColor(Color.argb(210, 224, 228, 236));
        subtitleView.setTextSize(14.5f);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        subtitleView.setPadding(0, dp(2), 0, 0);
        titleCol.addView(subtitleView);

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.setMargins(0, 0, dp(20), 0);
        topBar.addView(titleCol, titleLp);

        LinearLayout rightInfo = new LinearLayout(activity);
        rightInfo.setOrientation(LinearLayout.VERTICAL);
        rightInfo.setGravity(Gravity.END);

        badgeView = new TextView(activity);
        badgeView.setTextColor(Color.argb(242, 245, 247, 252));
        badgeView.setTextSize(11.5f);
        badgeView.setTypeface(Typeface.DEFAULT_BOLD);
        badgeView.setPadding(dp(13), dp(5), dp(13), dp(5));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.argb(34, 255, 255, 255));
        badgeBg.setStroke(dp(1), Color.argb(62, 255, 255, 255));
        badgeBg.setCornerRadius(dp(999));
        badgeView.setBackground(badgeBg);
        rightInfo.addView(badgeView, wrapEnd());

        endsAtView = new TextView(activity);
        endsAtView.setTextColor(Color.argb(200, 212, 218, 230));
        endsAtView.setTextSize(13);
        endsAtView.setPadding(0, dp(6), dp(2), 0);
        endsAtView.setGravity(Gravity.END);
        rightInfo.addView(endsAtView, wrapEnd());

        topBar.addView(rightInfo);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        osdRoot.addView(topBar, topLp);

        // Bottom cinema dock (capsule scrubber + timestamps + split circular/pill bar)
        LinearLayout bottomBar = new LinearLayout(activity);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setClipChildren(false);
        bottomBar.setClipToPadding(false);
        bottomBar.setPadding(dp(44), dp(44), dp(44), dp(18));
        bottomBar.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[] { Color.argb(232, 0, 0, 0), Color.argb(150, 0, 0, 0), Color.TRANSPARENT }));

        timelineView = new CinemaTimelineView(activity);
        timelineView.setOnFocusChangeListener((v, hasFocus) -> {
            v.invalidate();
            if (hasFocus) {
                scheduleOsdHide();
                if (hasTrickplay && player != null) {
                    long p = scrubbing && pendingSeekMs >= 0 ? pendingSeekMs : Math.max(0, player.getCurrentPosition());
                    showScrubPreview(p, scrubbing ? pendingSeekDeltaMs : 0, false);
                }
            } else if (!scrubbing) {
                hideScrubPillSoon();
            }
        });
        LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30));
        bottomBar.addView(timelineView, tlLp);

        // Clean elapsed (left) / remaining (right) row directly under scrubber
        LinearLayout timeRow = new LinearLayout(activity);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setPadding(dp(10), dp(1), dp(10), dp(6));

        posView = new TextView(activity);
        posView.setTextColor(Color.WHITE);
        posView.setTextSize(13);
        posView.setTypeface(Typeface.DEFAULT_BOLD);
        posView.setText("0:00");
        timeRow.addView(posView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        remView = new TextView(activity);
        remView.setTextColor(Color.argb(196, 215, 220, 232));
        remView.setTextSize(13);
        remView.setGravity(Gravity.END);
        remView.setText("--:--");
        timeRow.addView(remView);
        bottomBar.addView(timeRow);

        // Split control bar: Left circular transport icons + spacer + Right glass labeled pills
        LinearLayout ctrlRow = new LinearLayout(activity);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        ctrlRow.setClipChildren(false);
        ctrlRow.setClipToPadding(false);
        ctrlRow.setPadding(dp(4), dp(8), dp(4), dp(8));

        backBtn = makeCircleButton(ICON_BACK, false, v -> stop(false));
        ctrlRow.addView(backBtn);

        prevBtn = makeCircleButton(ICON_PREV, false, v -> {
            beginTransition(false);
        });
        prevBtn.setVisibility(View.GONE);
        ctrlRow.addView(prevBtn);

        back10Btn = makeCircleButton(ICON_SKIP_BACK_10, false, v -> queueRelativeSeek(-SEEK_BACK_MS, true));
        ctrlRow.addView(back10Btn);

        playPauseIcon = new VectorIconDrawable(ICON_PAUSE, Color.WHITE);
        playPauseBtn = makeCircleButtonWithDrawable(playPauseIcon, true, v -> togglePlayPause());
        ctrlRow.addView(playPauseBtn);

        fwd30Btn = makeCircleButton(ICON_SKIP_FWD_30, false, v -> queueRelativeSeek(SEEK_FWD_MS, true));
        ctrlRow.addView(fwd30Btn);

        nextBtn = makeCircleButton(ICON_NEXT, false, v -> {
            beginTransition(true);
        });
        nextBtn.setVisibility(View.GONE);
        ctrlRow.addView(nextBtn);

        // Flexible spacer pushing utility pills to the right (Option A layout)
        View spacer = new View(activity);
        ctrlRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        audioBtn = makeGlassPill(ICON_AUDIO, "Audio", v -> openTrackPanel(C.TRACK_TYPE_AUDIO, "Audio Track", v));
        ctrlRow.addView(audioBtn);

        subsBtn = makeGlassPill(ICON_CC, "Off", v -> openTrackPanel(C.TRACK_TYPE_TEXT, "Subtitles", v));
        ctrlRow.addView(subsBtn);

        chaptersBtn = makeGlassPill(ICON_CHAPTERS, "Chapters", v -> openChaptersPanel(v));
        chaptersBtn.setVisibility(View.GONE);
        ctrlRow.addView(chaptersBtn);

        optionsBtn = makeGlassPill(ICON_OPTIONS, "Options", v -> openOptionsPanel(v));
        ctrlRow.addView(optionsBtn);

        bottomBar.addView(ctrlRow);

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        osdRoot.addView(bottomBar, botLp);
        container.addView(osdRoot, matchParent());

        // 6. Floating "Skip Intro / Skip Credits" Cinema Glass pill
        skipSegmentBtn = makeGlassPill(ICON_NEXT, "Skip Intro", v -> skipActiveSegment());
        skipSegmentBtn.setVisibility(View.GONE);
        FrameLayout.LayoutParams skipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        skipLp.gravity = Gravity.BOTTOM | Gravity.END;
        skipLp.setMargins(0, 0, dp(44), dp(148));
        container.addView(skipSegmentBtn, skipLp);

        // 7. Floating "Up Next" Cinema Glass card
        upNextCard = new LinearLayout(activity);
        upNextCard.setOrientation(LinearLayout.VERTICAL);
        upNextCard.setPadding(dp(22), dp(16), dp(22), dp(16));
        GradientDrawable upBg = new GradientDrawable();
        upBg.setColor(Color.argb(226, 16, 18, 24));
        upBg.setStroke(dp(1), Color.argb(72, 255, 255, 255));
        upBg.setCornerRadius(dp(16));
        upNextCard.setBackground(upBg);
        upNextCard.setVisibility(View.GONE);

        upNextLabelView = new TextView(activity);
        upNextLabelView.setTextColor(Color.argb(205, 210, 218, 232));
        upNextLabelView.setTextSize(12.5f);
        upNextCard.addView(upNextLabelView);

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

        FrameLayout upTrack = new FrameLayout(activity);
        upTrack.setBackgroundColor(Color.argb(58, 255, 255, 255));
        upNextBar = new View(activity);
        upNextBar.setBackgroundColor(Color.WHITE);
        upNextBar.setPivotX(0f);
        upTrack.addView(upNextBar, matchParent());
        LinearLayout.LayoutParams upTrackLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        upTrackLp.setMargins(0, dp(10), 0, 0);
        upNextCard.addView(upTrack, upTrackLp);

        LinearLayout upBtns = new LinearLayout(activity);
        upBtns.setOrientation(LinearLayout.HORIZONTAL);
        upBtns.setPadding(0, dp(12), 0, 0);
        upNextPlayBtn = makeDialogPillButton("Play now", v -> beginTransition(true));
        upBtns.addView(upNextPlayBtn);
        upBtns.addView(makeDialogPillButton("Dismiss", v -> dismissUpNext()));
        upNextCard.addView(upBtns);

        // A fixed width: the countdown bar would otherwise stretch the card across the screen.
        FrameLayout.LayoutParams upLp = new FrameLayout.LayoutParams(dp(340), ViewGroup.LayoutParams.WRAP_CONTENT);
        upLp.gravity = Gravity.BOTTOM | Gravity.END;
        upLp.setMargins(0, 0, dp(44), dp(148));
        container.addView(upNextCard, upLp);

        // 8. Custom Apple TV+ Cinema Glass side-panel
        sidePanelBackdrop = new FrameLayout(activity);
        sidePanelBackdrop.setBackgroundColor(Color.argb(130, 0, 0, 0));
        sidePanelBackdrop.setVisibility(View.GONE);
        sidePanelBackdrop.setClickable(true);

        LinearLayout sidePanel = new LinearLayout(activity);
        sidePanel.setOrientation(LinearLayout.VERTICAL);
        sidePanel.setPadding(dp(26), dp(28), dp(26), dp(26));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setColor(Color.argb(238, 16, 18, 24));
        spBg.setStroke(dp(1), Color.argb(56, 255, 255, 255));
        spBg.setCornerRadius(dp(20));
        sidePanel.setBackground(spBg);

        sidePanelTitle = new TextView(activity);
        sidePanelTitle.setTextColor(Color.WHITE);
        sidePanelTitle.setTextSize(21);
        sidePanelTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sidePanelTitle.setPadding(dp(8), 0, dp(8), dp(14));
        sidePanel.addView(sidePanelTitle);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        sidePanelList = new LinearLayout(activity);
        sidePanelList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sidePanelList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sidePanel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams spLp = new FrameLayout.LayoutParams(dp(390), ViewGroup.LayoutParams.MATCH_PARENT);
        spLp.gravity = Gravity.END;
        spLp.setMargins(0, dp(24), dp(24), dp(24));
        sidePanelBackdrop.addView(sidePanel, spLp);
        container.addView(sidePanelBackdrop, matchParent());

        // 9. In-player error recovery overlay
        errorOverlay = new LinearLayout(activity);
        errorOverlay.setOrientation(LinearLayout.VERTICAL);
        errorOverlay.setGravity(Gravity.CENTER);
        errorOverlay.setBackgroundColor(Color.argb(228, 10, 11, 16));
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
        errorRetryBtn = makeDialogPillButton("Retry", v -> retryPlayback());
        errBtns.addView(errorRetryBtn);
        errBtns.addView(makeDialogPillButton("Exit Player", v -> stop(false)));
        errorOverlay.addView(errBtns);
        container.addView(errorOverlay, matchParent());

        // 10. Between-episodes curtain
        transitionCurtain = new LinearLayout(activity);
        transitionCurtain.setOrientation(LinearLayout.VERTICAL);
        transitionCurtain.setGravity(Gravity.CENTER);
        transitionCurtain.setBackgroundColor(Color.BLACK);
        transitionCurtain.setVisibility(View.GONE);
        ProgressBar curtainSpinner = new ProgressBar(activity);
        curtainSpinner.setIndeterminate(true);
        curtainSpinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        transitionCurtain.addView(curtainSpinner, new LinearLayout.LayoutParams(dp(40), dp(40)));
        transitionLabelView = new TextView(activity);
        transitionLabelView.setTextColor(Color.argb(205, 210, 218, 232));
        transitionLabelView.setTextSize(13);
        transitionLabelView.setPadding(0, dp(18), 0, dp(4));
        transitionCurtain.addView(transitionLabelView);
        transitionTitleView = new TextView(activity);
        transitionTitleView.setTextColor(Color.WHITE);
        transitionTitleView.setTextSize(22);
        transitionTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        transitionCurtain.addView(transitionTitleView);
        transitionSubView = new TextView(activity);
        transitionSubView.setTextColor(Color.rgb(190, 196, 210));
        transitionSubView.setTextSize(14);
        transitionSubView.setPadding(0, dp(4), 0, 0);
        transitionCurtain.addView(transitionSubView);
        container.addView(transitionCurtain, matchParent());
    }

    private static LinearLayout.LayoutParams wrapEnd() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.END;
        return lp;
    }

    // ----- overlays that fade in and out -----

    private boolean isOverlayShown(View v) {
        return shownOverlays.contains(v);
    }

    private void setOverlayShown(View v, boolean show) {
        if (show) {
            if (!shownOverlays.add(v)) return;
            v.animate().cancel();
            if (v.getVisibility() != View.VISIBLE) v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(160).start();
        } else {
            if (!shownOverlays.remove(v)) return;
            v.animate().cancel();
            v.animate().alpha(0f).setDuration(130).withEndAction(() -> {
                if (!isOverlayShown(v)) v.setVisibility(View.GONE);
            }).start();
        }
    }

    private void hideOverlayNow(View v) {
        shownOverlays.remove(v);
        v.animate().cancel();
        v.setVisibility(View.GONE);
    }

    private void dismissUpNext() {
        upNextDismissed = true;
        setOverlayShown(upNextCard, false);
        if (osdVisible) playPauseBtn.requestFocus();
    }

    // ----- moving to the next or previous item without leaving the player -----

    private void beginTransition(boolean next) {
        if (!active || transitioning) return;
        ui.removeCallbacks(tickTask);
        if (reportedStart) {
            reportSession("Sessions/Playing/Stopped", null);
            reportedStart = false;
        }
        transitioning = true;
        resetPlaybackUi();
        clearTrickplayCache();
        releasePlayer();
        transitionLabelView.setText(next ? "Up next" : "Previous");
        transitionTitleView.setText(next ? nextTitle : "");
        transitionTitleView.setVisibility(next && !nextTitle.isEmpty() ? View.VISIBLE : View.GONE);
        transitionSubView.setText(next ? nextSubtitle : "");
        transitionSubView.setVisibility(next && !nextSubtitle.isEmpty() ? View.VISIBLE : View.GONE);
        transitionCurtain.setVisibility(View.VISIBLE);
        ui.postDelayed(transitionTimeoutTask, TRANSITION_TIMEOUT_MS);
        if (listener != null) {
            if (next) listener.onNextRequested();
            else listener.onPrevRequested();
        }
    }

    private void endTransition() {
        transitioning = false;
        ui.removeCallbacks(transitionTimeoutTask);
        transitionCurtain.setVisibility(View.GONE);
    }

    /** Clears everything drawn over the video. */
    private void resetPlaybackUi() {
        ui.removeCallbacks(hideOsdTask);
        ui.removeCallbacks(hideScrubPillTask);
        cancelPendingSeek();
        osdVisible = false;
        applySubtitleStyle(false);
        osdRoot.animate().cancel();
        osdRoot.setVisibility(View.GONE);
        bufferingSpinner.setVisibility(View.GONE);
        scrubPreviewBox.animate().cancel();
        scrubPreviewBox.setVisibility(View.GONE);
        trickplayView.setVisibility(View.GONE);
        hideOverlayNow(skipSegmentBtn);
        hideOverlayNow(upNextCard);
        hideOverlayNow(sidePanelBackdrop);
        errorOverlay.setVisibility(View.GONE);
        statsHudView.setVisibility(View.GONE);
    }

    // ----- sound output -----

    /** Media3's own renderers, except that a Bluetooth speaker always gets decoded stereo. */
    private DefaultRenderersFactory createRenderersFactory() {
        final boolean stereo = stereoMode;
        final boolean decode = stereoMode || decodeOnly;
        // ON (not PREFER): the TV's own decoders come first, FFmpeg only fills in what the TV can't decode.
        return new DefaultRenderersFactory(activity) {
            @Override
            @SuppressWarnings("deprecation") // the no-context builder is the one that honours fixed capabilities
            protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput, boolean enableAudioTrackPlaybackParams) {
                if (!decode) return super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams);
                return new DefaultAudioSink.Builder()
                        .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                        .setAudioProcessors(stereo ? new AudioProcessor[] { StereoDownmix.createProcessor() } : new AudioProcessor[0])
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .build();
            }
        }
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
    }

    private void setAudioCallback(boolean on) {
        if (audioManager == null || on == audioCallbackRegistered) return;
        audioCallbackRegistered = on;
        if (on) audioManager.registerAudioDeviceCallback(audioDeviceCallback, ui);
        else audioManager.unregisterAudioDeviceCallback(audioDeviceCallback);
    }

    private void scheduleAudioRouteCheck() {
        // Android announces the device a moment before it moves the sound there.
        ui.removeCallbacks(audioRouteTask);
        ui.postDelayed(audioRouteTask, AUDIO_ROUTE_SETTLE_MS);
    }

    /** A Bluetooth speaker came or went: rebuild the player where it was if the sound now needs different handling. */
    private void onAudioRouteMayHaveChanged() {
        if (!active || transitioning || player == null) return;
        bluetoothOutput = AudioRoute.isBluetooth(activity);
        updateAudioButton();
        if (AudioRoute.needsStereo(activity) != stereoMode) rebuildPlayer();
    }

    /** Starts the player again where it was, keeping the chosen tracks, speed and paused state. */
    private void rebuildPlayer() {
        TrackSelectionParameters tracks = player.getTrackSelectionParameters();
        boolean tracksChosen = appliedDefaultTracks;
        boolean wasPlaying = player.getPlayWhenReady();
        int speed = speedIdx;
        lastKnownPositionMs = Math.max(0, player.getCurrentPosition());
        retryPlayback();
        if (player == null) return;
        if (tracksChosen) {
            appliedDefaultTracks = true;
            player.setTrackSelectionParameters(tracks);
        }
        speedIdx = speed;
        player.setPlaybackSpeed(SPEED_STEPS[speed]);
        player.setPlayWhenReady(wasPlaying);
    }

    /** True if the item has sound but nothing here can play it. ExoPlayer would carry on silently. */
    private static boolean hasOnlyUnplayableAudio(Tracks tracks) {
        return tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true);
    }

    private void requestServerAudio() {
        long pos = player != null ? Math.max(0, player.getCurrentPosition()) : lastKnownPositionMs;
        if (pos == 0) pos = lastKnownPositionMs;
        Log.w(TAG, "No playable audio track; asking the server to convert it");
        transitioning = true;
        ui.removeCallbacks(tickTask);
        resetPlaybackUi();
        releasePlayer();
        transitionLabelView.setText("Converting sound for this TV");
        transitionTitleView.setVisibility(View.GONE);
        transitionSubView.setVisibility(View.GONE);
        transitionCurtain.setVisibility(View.VISIBLE);
        ui.postDelayed(transitionTimeoutTask, TRANSITION_TIMEOUT_MS);
        if (listener != null) listener.onAudioConversionNeeded(pos, defaultAudioIndex, defaultSubtitleIndex);
    }

    private void updateKeepAwake() {
        // Let the TV's screensaver start when paused, but not while buffering.
        boolean on = transitioning || (player != null && player.getPlayWhenReady()
                && errorOverlay.getVisibility() != View.VISIBLE);
        if (on == keepAwake) return;
        keepAwake = on;
        if (listener != null) listener.onKeepAwakeChanged(on);
    }

    private static String channelsLabel(int count) {
        return count == 1 ? "Mono" : count == 2 ? "Stereo" : count == 6 ? "5.1" : count == 8 ? "7.1" : count + "ch";
    }

    private void updateAudioButton() {
        audioBtn.iconDrawable.setKind(bluetoothOutput ? ICON_BLUETOOTH : ICON_AUDIO);
        String label = "Audio";
        if (player != null) {
            for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
                if (g.getType() != C.TRACK_TYPE_AUDIO || !g.isSelected()) continue;
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSelected(i)) continue;
                    Format f = g.getTrackFormat(i);
                    StringBuilder sb = new StringBuilder();
                    if (f.language != null && !f.language.isEmpty() && !"und".equals(f.language)) {
                        sb.append(f.language.split("-")[0].toUpperCase(Locale.US)).append(' ');
                    }
                    if (f.channelCount > 0) sb.append(channelsLabel(f.channelCount));
                    if (stereoMode && f.channelCount > 2) sb.append(" \u2192 Stereo");
                    if (sb.length() > 0) label = sb.toString().trim();
                }
            }
        }
        audioBtn.setLabel(label);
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
            accessToken = o.optString("accessToken", "");
            authHeader = o.optString("authHeader", "");
            itemId = o.optString("itemId", "");
            mediaSourceId = o.optString("mediaSourceId", "");
            playSessionId = o.optString("playSessionId", "");
            playMethod = o.optString("playMethod", "DirectPlay");

            String title = o.optString("title", "");
            baseSubtitle = o.optString("subtitle", "");
            String badge = o.optString("badge", playMethod);
            long startMs = o.optLong("startPositionMs", 0);
            int defSubIdx = o.optInt("defaultSubtitleIndex", -1);
            isHls = o.optBoolean("isHls", false);
            serverAudio = o.optBoolean("serverAudio", false);
            defaultAudioIndex = o.optInt("defaultAudioIndex", -1);
            defaultSubtitleIndex = defSubIdx;
            audioOrdinal = o.optInt("audioOrdinal", -1);
            audioCount = o.optInt("audioCount", 0);
            subtitleOrdinal = o.optInt("subtitleOrdinal", -1);
            embeddedSubtitleCount = o.optInt("embeddedSubtitleCount", 0);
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
            clearTrickplayCache();
            JSONObject tp = o.optJSONObject("trickplay");
            if (tp != null && tp.optInt("width", 0) > 0 && tp.optInt("height", 0) > 0 && tp.optInt("intervalMs", 0) > 0) {
                hasTrickplay = true;
                tpWidth = tp.optInt("width", 320);
                tpHeight = tp.optInt("height", 180);
                tpTileCols = Math.max(1, tp.optInt("tileWidth", 10));
                tpTileRows = Math.max(1, tp.optInt("tileHeight", 10));
                tpThumbCount = Math.max(0, tp.optInt("thumbnailCount", 0));
                tpIntervalMs = Math.max(1000, tp.optInt("intervalMs", 10_000));
                // Match frame view aspect ratio cleanly
                int frameW = dp(224);
                int frameH = Math.max(dp(96), Math.min(dp(150), Math.round(frameW * ((float) tpHeight / (float) tpWidth))));
                LinearLayout.LayoutParams tpLp = (LinearLayout.LayoutParams) trickplayView.getLayoutParams();
                tpLp.width = frameW;
                tpLp.height = frameH;
                trickplayView.setLayoutParams(tpLp);
            } else {
                hasTrickplay = false;
            }
            segments.clear();
            activeSegment = null;
            upNextDismissed = false;
            appliedDefaultTracks = false;
            speedIdx = 1;
            lastKnownPositionMs = startMs;

            releasePlayer();
            cancelPendingSeek();
            endTransition();

            stereoMode = AudioRoute.needsStereo(activity);
            bluetoothOutput = AudioRoute.isBluetooth(activity);
            audioDecoderName = "";
            audioTrackConfig = null;

            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 45_000, 1_500, 3_000)
                    .build();
            AudioAttributes audioAttrs = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build();

            player = new ExoPlayer.Builder(activity, createRenderersFactory())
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
            if (isHls) {
                itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
            }
            externalSubtitleCount = 0;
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
                externalSubtitleCount = subConfigs.size();
                itemBuilder.setSubtitleConfigurations(subConfigs);
            }

            titleView.setText(title);
            updateHeaderSubtitle(startMs);
            badgeView.setText(badge);
            chaptersBtn.setVisibility(chapters.size() > 1 ? View.VISIBLE : View.GONE);
            prevBtn.setVisibility(hasPrev ? View.VISIBLE : View.GONE);
            nextBtn.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            upNextTitleView.setText(nextTitle.isEmpty() ? "Next Episode" : nextTitle);
            upNextSubView.setText(nextSubtitle);
            upNextSubView.setVisibility(nextSubtitle.isEmpty() ? View.GONE : View.VISIBLE);

            scrubPreviewBox.setVisibility(View.GONE);
            trickplayView.setVisibility(View.GONE);
            hideOverlayNow(skipSegmentBtn);
            hideOverlayNow(upNextCard);
            hideOverlayNow(sidePanelBackdrop);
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
            if (hasTrickplay) {
                prefetchTrickplayForMs(startMs);
            }

            player.addListener(new Player.Listener() {
                @Override
                public void onPlaybackStateChanged(int state) {
                    bufferingSpinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                    if (state == Player.STATE_READY) {
                        timelineView.setChapters(chapters, Math.max(0, player.getDuration()));
                        if (!reportedStart) {
                            reportedStart = true;
                            lastReportTime = System.currentTimeMillis();
                            reportSession("Sessions/Playing", null);
                        }
                    } else if (state == Player.STATE_ENDED) {
                        if (hasNext) beginTransition(true);
                        else stop(true);
                    }
                }

                @Override
                public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                    updateKeepAwake();
                }

                @Override
                public void onTracksChanged(Tracks tracks) {
                    if (tracks.isEmpty()) return;
                    if (!serverAudio && hasOnlyUnplayableAudio(tracks)) {
                        // Not from inside the player's own callback, because this releases the player.
                        final ExoPlayer current = player;
                        ui.post(() -> {
                            if (player != null && player == current) requestServerAudio();
                        });
                        return;
                    }
                    if (!appliedDefaultTracks) {
                        appliedDefaultTracks = true;
                        applyPreferredAudioTrack(tracks);
                        applyPreferredSubtitleTrack(tracks);
                    }
                    updateAudioButton();
                    updateSubtitleButtonLabel();
                }

                @Override
                public void onIsPlayingChanged(boolean isPlaying) {
                    playPauseIcon.setKind(isPlaying ? ICON_PAUSE : ICON_PLAY);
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
                    // Some TVs won't reopen their raw Dolby output after quick skips. Decode the sound here instead.
                    if (!stereoMode && !decodeOnly && isAudioOutputError(error)) {
                        decodeOnly = true;
                        final ExoPlayer failed = player;
                        ui.post(() -> {
                            if (active && player != null && player == failed) rebuildPlayer();
                        });
                        return;
                    }
                    showErrorOverlay(friendlyErrorMessage(error));
                }
            });

            player.addAnalyticsListener(new AnalyticsListener() {
                @Override
                public void onAudioDecoderInitialized(EventTime t, String name, long atMs, long tookMs) {
                    audioDecoderName = name;
                }

                @Override
                public void onAudioTrackInitialized(EventTime t, AudioSink.AudioTrackConfig config) {
                    audioTrackConfig = config;
                    Log.i(TAG, "Sound: " + describeOutput());
                }
            });
            setAudioCallback(true);

            player.setMediaItem(itemBuilder.build(), startMs);
            player.prepare();
            player.setPlayWhenReady(!hostPaused);
            updateKeepAwake();

            updateAudioButton();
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
        ui.removeCallbacks(audioRouteTask);
        setAudioCallback(false);
        if (reportedStart) {
            reportSession("Sessions/Playing/Stopped", null);
            reportedStart = false;
        }
        active = false;
        keepAwake = false;
        endTransition();
        resetPlaybackUi();
        container.setVisibility(View.GONE);
        clearTrickplayCache();
        releasePlayer();
        if (listener != null) listener.onPlaybackStopped(completed);
    }

    /** The app went to the background: pause, even if still buffering or between episodes. */
    public void onHostPause() {
        hostPaused = true;
        if (player != null) player.pause();
        keepAwake = false;
    }

    public void onHostResume() {
        hostPaused = false;
        updateKeepAwake();
    }

    /** Waiting for the web page to supply the next item, so the page must be kept running. */
    public boolean isTransitioning() {
        return transitioning;
    }

    public void destroy() {
        stop(false);
        net.shutdownNow();
        trickplayNet.shutdownNow();
    }

    // ----- remote control handling -----

    public boolean handleKeyEvent(KeyEvent event) {
        if (!active) return false;
        int code = event.getKeyCode();
        int action = event.getAction();

        if (transitioning) {
            if ((code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_MEDIA_STOP)
                    && action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                stop(false);
            }
            // Volume and power still reach the TV.
            return code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || KeyEvent.isMediaSessionKey(code)
                    || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
        }

        if (errorOverlay.getVisibility() == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) stop(false);
                return true;
            }
            return false;
        }

        if (isSidePanelOpen()) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
                if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) closeSidePanel();
                return true;
            }
            return false;
        }

        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                if (scrubbing) {
                    cancelPendingSeek();
                    updateProgressUi(player != null ? Math.max(0, player.getCurrentPosition()) : 0);
                    hideScrubPillSoon();
                } else if (!osdVisible && isOverlayShown(upNextCard)) {
                    dismissUpNext();
                } else if (osdVisible && player != null && player.isPlaying()) {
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
            if (action == KeyEvent.ACTION_DOWN) queueRelativeSeek(-SEEK_BACK_MS, false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            if (action == KeyEvent.ACTION_DOWN) queueRelativeSeek(SEEK_FWD_MS, false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_NEXT && hasNext) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                beginTransition(true);
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS && hasPrev) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                beginTransition(false);
            }
            return true;
        }

        // The Up Next card has two buttons: let the remote move between them and press them.
        if (!osdVisible && !scrubbing && isOverlayShown(upNextCard)
                && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (upNextCard.hasFocus()) return false;
            upNextPlayBtn.requestFocus();
            return true;
        }

        if (!osdVisible) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    if (event.getRepeatCount() == 0) {
                        if (scrubbing) {
                            commitPendingSeek();
                        } else if (isOverlayShown(skipSegmentBtn) && activeSegment != null) {
                            skipActiveSegment();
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

        // OSD is visible: direct capsule timeline scrubbing when focused
        if (timelineView.hasFocus()) {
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
        showScrubPreview(pendingSeekMs, pendingSeekDeltaMs, true);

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

    private void showScrubPreview(long targetMs, long deltaMs, boolean showDelta) {
        if (player == null || player.getDuration() <= 0) return; // still loading: nothing to preview yet
        lastPreviewMs = targetMs;
        String chName = chapterNameAt(targetMs);
        StringBuilder sb = new StringBuilder();
        if (showDelta && deltaMs != 0) {
            sb.append(deltaMs >= 0 ? "+" : "-").append(formatDelta(Math.abs(deltaMs))).append("   \u00b7   ");
        }
        sb.append(formatTime(targetMs));
        if (chName != null && !chName.isEmpty()) {
            sb.append("   \u00b7   ").append(chName);
        }
        scrubPill.setText(sb.toString());

        if (hasTrickplay) {
            trickplayView.setVisibility(View.VISIBLE);
            updateTrickplayFrame(targetMs);
        } else {
            trickplayView.setVisibility(View.GONE);
        }

        scrubPreviewBox.animate().cancel();
        scrubPreviewBox.setAlpha(1f);
        scrubPreviewBox.setVisibility(View.VISIBLE);
        positionScrubPreview(targetMs);
        ui.removeCallbacks(hideScrubPillTask);
    }

    private void positionScrubPreview(long targetMs) {
        int cw = container.getWidth();
        long dur = player != null ? Math.max(0, player.getDuration()) : 0;
        if (cw <= 0) return;
        float frac = dur > 0 ? Math.max(0f, Math.min(1f, (float) targetMs / (float) dur)) : 0.5f;
        int margin = dp(44);
        int usable = Math.max(1, cw - margin * 2);
        int boxW = scrubPreviewBox.getWidth();
        if (boxW <= 0) boxW = hasTrickplay ? dp(240) : dp(200);
        float targetX = margin + usable * frac - boxW / 2f;
        float minX = 0f;
        float maxX = Math.max(0f, cw - margin * 2 - boxW);
        // Because layout marginStart is already `margin`, translationX is relative to `margin`
        float tx = Math.max(minX, Math.min(maxX, targetX - margin));
        scrubPreviewBox.setTranslationX(tx);
    }

    private void clearTrickplayCache() {
        lastPreviewMs = -1;
        fetchingSheets.clear();
        synchronized (trickplayCache) {
            for (Bitmap b : trickplayCache.values()) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            trickplayCache.clear();
        }
        trickplayView.clear();
    }

    private void prefetchTrickplayForMs(long posMs) {
        if (!hasTrickplay || tpIntervalMs <= 0) return;
        int thumbIdx = (int) Math.max(0, posMs / tpIntervalMs);
        if (tpThumbCount > 0 && thumbIdx >= tpThumbCount) thumbIdx = tpThumbCount - 1;
        int perSheet = Math.max(1, tpTileCols * tpTileRows);
        int sheetIdx = thumbIdx / perSheet;
        fetchTrickplaySheet(sheetIdx);
    }

    private void updateTrickplayFrame(long targetMs) {
        if (!hasTrickplay || tpIntervalMs <= 0) return;
        int thumbIdx = (int) Math.max(0, targetMs / tpIntervalMs);
        if (tpThumbCount > 0 && thumbIdx >= tpThumbCount) thumbIdx = tpThumbCount - 1;
        int perSheet = Math.max(1, tpTileCols * tpTileRows);
        int sheetIdx = thumbIdx / perSheet;
        int localIdx = thumbIdx % perSheet;
        int row = localIdx / tpTileCols;
        int col = localIdx % tpTileCols;

        Bitmap cached;
        synchronized (trickplayCache) {
            cached = trickplayCache.get(sheetIdx);
        }
        if (cached != null && !cached.isRecycled()) {
            trickplayView.setTile(cached, col, row, tpWidth, tpHeight);
        } else {
            fetchTrickplaySheet(sheetIdx);
        }
    }

    private void fetchTrickplaySheet(final int sheetIdx) {
        if (!hasTrickplay || serverUrl.isEmpty() || itemId.isEmpty()) return;
        synchronized (fetchingSheets) {
            if (fetchingSheets.contains(sheetIdx)) return;
            fetchingSheets.add(sheetIdx);
        }
        final String targetItemId = itemId;
        final String base = serverUrl;
        final String msId = mediaSourceId;
        final String token = accessToken;
        final String auth = authHeader;
        final int w = tpWidth;

        trickplayNet.execute(() -> {
            HttpURLConnection c = null;
            Bitmap decoded = null;
            try {
                StringBuilder u = new StringBuilder();
                u.append(base).append("/Videos/").append(targetItemId)
                        .append("/Trickplay/").append(w).append("/").append(sheetIdx).append(".jpg");
                String sep = "?";
                if (!msId.isEmpty()) {
                    u.append(sep).append("mediaSourceId=").append(URLEncoder.encode(msId, "UTF-8"));
                    sep = "&";
                }
                if (!token.isEmpty()) {
                    u.append(sep).append("api_key=").append(URLEncoder.encode(token, "UTF-8"));
                }
                c = (HttpURLConnection) new URL(u.toString()).openConnection();
                c.setRequestMethod("GET");
                c.setConnectTimeout(4000);
                c.setReadTimeout(6000);
                if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
                if (c.getResponseCode() == 200) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inPreferredConfig = Bitmap.Config.RGB_565;
                    try (InputStream is = c.getInputStream()) {
                        decoded = BitmapFactory.decodeStream(is, null, opts);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }

            final Bitmap bmp = decoded;
            ui.post(() -> {
                synchronized (fetchingSheets) {
                    fetchingSheets.remove(sheetIdx);
                }
                if (bmp == null) return;
                if (!active || !targetItemId.equals(itemId)) {
                    if (!bmp.isRecycled()) bmp.recycle();
                    return;
                }
                synchronized (trickplayCache) {
                    trickplayCache.put(sheetIdx, bmp);
                }
                if (scrubPreviewBox.getVisibility() == View.VISIBLE && lastPreviewMs >= 0) {
                    updateTrickplayFrame(lastPreviewMs);
                }
            });
        });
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
        applySubtitleStyle(true);
        osdRoot.animate().cancel();
        if (osdRoot.getVisibility() != View.VISIBLE) {
            osdRoot.setAlpha(0f);
            osdRoot.setVisibility(View.VISIBLE);
        }
        osdRoot.animate().alpha(1f).setDuration(180).start();
        updateProgressUi(scrubbing && pendingSeekMs >= 0 ? pendingSeekMs
                : (player != null ? Math.max(0, player.getCurrentPosition()) : 0));
        if (!timelineView.hasFocus()) {
            playPauseBtn.requestFocus();
        }
        scheduleOsdHide();
    }

    private void hideOsd() {
        osdVisible = false;
        ui.removeCallbacks(hideOsdTask);
        if (!scrubbing) {
            scrubPreviewBox.animate().cancel();
            scrubPreviewBox.setVisibility(View.GONE);
        }
        applySubtitleStyle(false);
        osdRoot.animate().cancel();
        osdRoot.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            if (osdVisible) return;
            osdRoot.setVisibility(View.GONE);
            if (isOverlayShown(upNextCard)) upNextPlayBtn.requestFocus();
        }).start();
    }

    private void scheduleOsdHide() {
        ui.removeCallbacks(hideOsdTask);
        if (player != null && player.isPlaying() && !isSidePanelOpen()) {
            ui.postDelayed(hideOsdTask, OSD_HIDE_MS);
        }
    }

    private void updateHeaderSubtitle(long posMs) {
        String chName = chapterNameAt(posMs);
        String combined = baseSubtitle;
        if (chName != null && !chName.isEmpty()) {
            combined = combined.isEmpty() ? chName : (combined + "  \u00b7  " + chName);
        }
        setTextIfChanged(subtitleView, combined);
        subtitleView.setVisibility(combined.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void updateProgressUi(long pos) {
        if (player == null) return;
        long dur = Math.max(0, player.getDuration());
        long buf = Math.max(pos, player.getBufferedPosition());
        timelineView.setState(pos, buf, dur);
        setTextIfChanged(posView, formatTime(pos));
        updateHeaderSubtitle(pos);
        if (dur > 0) {
            long rem = Math.max(0, dur - pos);
            setTextIfChanged(remView, "-" + formatTime(rem));
            float speed = SPEED_STEPS[speedIdx];
            long realRemMs = (long) (rem / Math.max(0.25f, speed));
            setTextIfChanged(endsAtView, "Ends at " + endsAtFormat.format(new Date(System.currentTimeMillis() + realRemMs)));
        } else {
            remView.setText("--:--");
            endsAtView.setText("");
        }
    }

    private void updateContextualOverlays(long posMs) {
        if (player == null || isSidePanelOpen() || errorOverlay.getVisibility() == View.VISIBLE) {
            setOverlayShown(skipSegmentBtn, false);
            setOverlayShown(upNextCard, false);
            return;
        }
        long dur = Math.max(0, player.getDuration());

        MediaSegment matched = null;
        for (MediaSegment seg : segments) {
            if (posMs >= seg.startMs && posMs < seg.endMs - 1500) {
                matched = seg;
                break;
            }
        }
        activeSegment = matched;

        boolean inOutro = matched != null && "Outro".equalsIgnoreCase(matched.type);
        boolean nearEnd = dur > 60_000 && (dur - posMs) <= UP_NEXT_LEAD_MS && (dur - posMs) > 1000;
        boolean showUpNext = hasNext && !upNextDismissed && (nearEnd || inOutro);

        long remaining = Math.max(0, dur - posMs);
        if (showUpNext) {
            setOverlayShown(skipSegmentBtn, false);
            if (!isOverlayShown(upNextCard)) {
                upNextWindowMs = Math.max(1, remaining);
                setOverlayShown(upNextCard, true);
                if (!osdVisible) upNextPlayBtn.requestFocus();
            }
            setTextIfChanged(upNextLabelView, "Up next in " + formatDelta(Math.max(1000, remaining)));
            upNextBar.setScaleX(Math.min(1f, (float) remaining / upNextWindowMs));
        } else {
            setOverlayShown(upNextCard, false);
            if (matched != null) skipSegmentBtn.setLabel(inOutro ? "Skip Credits" : "Skip Intro");
            setOverlayShown(skipSegmentBtn, matched != null);
        }
    }

    private void skipActiveSegment() {
        if (player == null || activeSegment == null) return;
        long target = activeSegment.endMs;
        activeSegment = null;
        setOverlayShown(skipSegmentBtn, false);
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
            String ch = af.channelCount > 0 ? channelsLabel(af.channelCount) : "";
            aStr = (codec + " " + ch).trim();
        }
        statsHudView.setText("Method: " + playMethod + "\n"
                + "Video : " + vStr + "\n"
                + "Audio : " + aStr + "\n"
                + "Output: " + describeOutput() + "\n"
                + "Buffer: " + bufAheadSec + "s  |  Speed: " + SPEED_STEPS[speedIdx] + "x");
    }

    /** For example "Bluetooth, stereo PCM via ffmpegAudioRenderer", or "TV / HDMI, AC3 passthrough". */
    private String describeOutput() {
        String where = bluetoothOutput ? "Bluetooth" : "TV / HDMI";
        AudioSink.AudioTrackConfig cfg = audioTrackConfig;
        if (cfg == null) return where + ", no sound yet";
        if (!Util.isEncodingLinearPcm(cfg.encoding)) return where + ", passthrough (not decoded)";
        String ch = channelsLabel(Integer.bitCount(cfg.channelConfig));
        return where + ", " + ch + " PCM" + (audioDecoderName.isEmpty() ? "" : " via " + audioDecoderName);
    }

    // ----- custom dark Cinema Glass side-panel -----

    private boolean isSidePanelOpen() {
        return isOverlayShown(sidePanelBackdrop);
    }

    private void openSidePanel(String title, View returnFocus) {
        ui.removeCallbacks(hideOsdTask);
        sidePanelReturnFocus = returnFocus;
        sidePanelTitle.setText(title);
        sidePanelList.removeAllViews();
        setOverlayShown(sidePanelBackdrop, true);
    }

    private void closeSidePanel() {
        setOverlayShown(sidePanelBackdrop, false);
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
        bg.setCornerRadius(dp(12));
        if (focused) {
            bg.setColor(Color.WHITE);
            b.setTextColor(Color.rgb(12, 14, 18));
        } else if (selected) {
            bg.setColor(Color.argb(42, 255, 255, 255));
            bg.setStroke(dp(1), Color.argb(85, 255, 255, 255));
            b.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.argb(20, 255, 255, 255));
            b.setTextColor(Color.rgb(226, 230, 238));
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
            applySubtitleStyle(osdVisible);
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

    private void applySubtitleStyle(boolean liftForOsd) {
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
            subView.setBottomPaddingFraction(liftForOsd ? 0.25f : SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION);
        }
    }

    /** Every track of one type, in the order the file lists them. */
    private static List<Tracks.Group> groupsOfType(Tracks tracks, int type) {
        List<Tracks.Group> out = new ArrayList<>();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() == type) out.add(g);
        }
        // ExoPlayer groups tracks by the decoder that takes them; put them back in the file's order.
        Collections.sort(out, (a, b) -> compareTrackIds(a.getTrackFormat(0).id, b.getTrackFormat(0).id));
        return out;
    }

    /** Compares ids such as "2" and "10", or "0:3" and "1:1" when subtitles are loaded separately, number by number. */
    static int compareTrackIds(String a, String b) {
        String[] x = (a == null ? "" : a).split("\\D+"), y = (b == null ? "" : b).split("\\D+");
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            if (x[i].isEmpty() || y[i].isEmpty()) continue;
            int c = x[i].length() != y[i].length() ? x[i].length() - y[i].length() : x[i].compareTo(y[i]);
            if (c != 0) return c;
        }
        return x.length - y.length;
    }

    private void selectTrack(Tracks.Group g, int track) {
        if (player == null) return;
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(g.getType(), false)
                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), track))
                .build());
    }

    private void applyPreferredAudioTrack(Tracks tracks) {
        if (isHls) return; // the server already sends only the chosen track
        List<Tracks.Group> groups = groupsOfType(tracks, C.TRACK_TYPE_AUDIO);
        // By position first: Jellyfin and ExoPlayer list a file's tracks in the same order.
        if (audioOrdinal >= 0 && audioOrdinal < groups.size() && groups.size() == audioCount
                && groups.get(audioOrdinal).isTrackSupported(0)) {
            if (!groups.get(audioOrdinal).isTrackSelected(0)) selectTrack(groups.get(audioOrdinal), 0);
            return;
        }
        // Jellyfin says "eng" where ExoPlayer says "en".
        String wanted = defaultAudioLang.isEmpty() ? "" : Util.normalizeLanguageCode(defaultAudioLang);
        Tracks.Group byLanguage = null;
        for (Tracks.Group g : groups) {
            if (!g.isTrackSupported(0)) continue;
            Format f = g.getTrackFormat(0);
            boolean langMatch = !wanted.isEmpty() && f.language != null
                    && Util.normalizeLanguageCode(f.language).equals(wanted);
            boolean labelMatch = f.label != null && !f.label.isEmpty() && !defaultAudioLabel.isEmpty()
                    && defaultAudioLabel.toLowerCase(Locale.US).contains(f.label.toLowerCase(Locale.US));
            if (labelMatch && (langMatch || wanted.isEmpty())) {
                selectTrack(g, 0);
                return;
            }
            if (langMatch && byLanguage == null) byLanguage = g;
        }
        if (byLanguage != null && !byLanguage.isTrackSelected(0)) selectTrack(byLanguage, 0);
    }

    /** Position counts the file's own subtitles first, then the separately loaded ones, as ExoPlayer lists them. */
    private void applyPreferredSubtitleTrack(Tracks tracks) {
        if (defaultSubtitleIndex < 0 || subtitleOrdinal < 0) return;
        List<Tracks.Group> groups = groupsOfType(tracks, C.TRACK_TYPE_TEXT);
        if (groups.isEmpty()) return;
        int position = subtitleOrdinal;
        int embeddedFound = groups.size() - externalSubtitleCount;
        if (subtitleOrdinal >= embeddedSubtitleCount) {
            position = embeddedFound + (subtitleOrdinal - embeddedSubtitleCount);
        } else if (embeddedFound != embeddedSubtitleCount) {
            return; // ExoPlayer skipped one it doesn't know: leave its own choice rather than guess
        }
        if (position >= 0 && position < groups.size() && groups.get(position).isTrackSupported(0)) {
            selectTrack(groups.get(position), 0);
        }
    }

    private void updateSubtitleButtonLabel() {
        if (player == null || player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            subsBtn.setLabel("Off");
            subsBtn.setActiveState(false, Color.WHITE);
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
                    subsBtn.setLabel(code);
                    subsBtn.setActiveState(true, ACCENT_SKY);
                    return;
                }
            }
        }
        subsBtn.setLabel("Off");
        subsBtn.setActiveState(false, Color.WHITE);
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
        hideOverlayNow(sidePanelBackdrop);
        hideOverlayNow(skipSegmentBtn);
        hideOverlayNow(upNextCard);
        endTransition();
        osdRoot.setVisibility(View.GONE);
        osdVisible = false;
        errorMessageView.setText(msg);
        errorOverlay.setVisibility(View.VISIBLE);
        errorRetryBtn.requestFocus();
        updateKeepAwake();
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

    private static boolean isAudioOutputError(PlaybackException e) {
        return e.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                || e.errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED;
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
        final boolean paused = !player.getPlayWhenReady(); // buffering isn't paused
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

    // ----- Option A Cinema Glass UI factories -----

    private ImageButton makeCircleButton(int iconKind, boolean hero, View.OnClickListener click) {
        return makeCircleButtonWithDrawable(new VectorIconDrawable(iconKind, Color.WHITE), hero, click);
    }

    private ImageButton makeCircleButtonWithDrawable(VectorIconDrawable icon, boolean hero, View.OnClickListener click) {
        ImageButton b = new ImageButton(activity);
        int size = dp(hero ? 50 : 42);
        int pad = dp(hero ? 11 : 9);
        b.setPadding(pad, pad, pad, pad);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setImageDrawable(icon);
        b.setFocusable(true);
        b.setClickable(true);
        styleCircleButton(b, icon, false);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            styleCircleButton(b, icon, hasFocus);
            v.animate().scaleX(hasFocus ? 1.12f : 1.0f).scaleY(hasFocus ? 1.12f : 1.0f).setDuration(90).start();
            if (hasFocus) scheduleOsdHide();
        });
        b.setOnClickListener(v -> {
            scheduleOsdHide();
            click.onClick(v);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMargins(hero ? dp(2) : 0, 0, dp(hero ? 12 : 10), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleCircleButton(ImageButton b, VectorIconDrawable icon, boolean focused) {
        icon.setColor(focused ? Color.rgb(12, 14, 18) : Color.argb(242, 255, 255, 255));
        b.setBackground(focusBackgrounds(b, GradientDrawable.OVAL)[focused ? 1 : 0]);
    }

    /** {idle, focused} backgrounds, made once per button and then swapped as the remote moves. */
    private GradientDrawable[] focusBackgrounds(View v, int shape) {
        if (v.getTag() instanceof GradientDrawable[]) return (GradientDrawable[]) v.getTag();
        GradientDrawable[] pair = { new GradientDrawable(), new GradientDrawable() };
        for (GradientDrawable d : pair) {
            d.setShape(shape);
            if (shape == GradientDrawable.RECTANGLE) d.setCornerRadius(dp(999));
        }
        pair[0].setColor(Color.argb(37, 255, 255, 255));
        pair[0].setStroke(dp(1), Color.argb(63, 255, 255, 255));
        pair[1].setColor(Color.WHITE);
        v.setTag(pair);
        return pair;
    }

    private GlassPillButton makeGlassPill(int iconKind, String label, View.OnClickListener click) {
        GlassPillButton p = new GlassPillButton(activity, iconKind, label, dp(15), dp(9), dp(18), dp(7));
        p.setOnFocusChangeListener((v, hasFocus) -> {
            p.applyStyle(hasFocus);
            v.animate().scaleX(hasFocus ? 1.07f : 1.0f).scaleY(hasFocus ? 1.07f : 1.0f).setDuration(90).start();
            if (hasFocus) scheduleOsdHide();
        });
        p.setOnClickListener(v -> {
            scheduleOsdHide();
            click.onClick(v);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), 0, 0, 0);
        p.setLayoutParams(lp);
        return p;
    }

    private Button makeDialogPillButton(String label, View.OnClickListener click) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(18), dp(9), dp(18), dp(9));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleDialogPill(b, false);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            styleDialogPill(b, hasFocus);
            v.animate().scaleX(hasFocus ? 1.06f : 1.0f).scaleY(hasFocus ? 1.06f : 1.0f).setDuration(90).start();
        });
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(10), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void styleDialogPill(Button b, boolean focused) {
        b.setTextColor(focused ? Color.rgb(12, 14, 18) : Color.WHITE);
        b.setBackground(focusBackgrounds(b, GradientDrawable.RECTANGLE)[focused ? 1 : 0]);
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
                sb.append(" \u00b7 ").append(channelsLabel(f.channelCount));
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
