package dev.wkoller.jellyfintv;

import android.app.Activity;
import android.content.ComponentCallbacks2;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Jellyfin TV: a full-screen wrapper around the Jellyfin web interface,
 * tuned for a TV remote.
 *
 * - Reports itself as a TV, so jellyfin-web picks its TV layout (D-pad focus navigation).
 * - The remote's Back button is sent to the page as Escape, which jellyfin-web treats as "back".
 * - At the home or sign-in page, pressing Back twice exits.
 * - Videos autoplay (trailers, theme songs) and full-screen video is supported.
 * - The screen is kept awake only while the main video player is playing.
 * - If the server can't be reached, a screen lets you retry or change the server address.
 * - The Menu button opens that same screen, which also has the "Limit video to 1080p" option
 *   (on by default): this TV can't decode the 4K video the server sends when it converts a file,
 *   so the app sets Jellyfin's playback settings to convert 4K files down to 1080p instead.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "jellyfintv";
    private static final String KEY_SERVER = "server_url";
    private static final String KEY_LIMIT_1080P = "limit_1080p";
    private static final String DEFAULT_SERVER = "http://192.168.68.40:8096";
    private static final long EXIT_WINDOW_MS = 2000;

    private FrameLayout root;
    private WebView webView;
    private FrameLayout fullscreenContainer;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private LinearLayout setupPanel;
    private TextView setupMessage;
    private TextView displayInfoText;
    private EditText serverField;
    private Button limitButton;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private long lastBackAtExitPoint = 0;
    private boolean keepAwake = false;
    private Bitmap emptyPoster;

    // Injected once per page load: keeps the screen awake while the player is playing (deduplicated).
    private static final String KEEP_AWAKE_JS =
            "(function(){"
            + "if(window.__jellyfinTv)return;window.__jellyfinTv=true;"
            + "var last=null;"
            + "function u(){var p=false;"
            + "document.querySelectorAll('.videoPlayerContainer video, .videoPlayerContainer audio').forEach(function(v){"
            + "if(!v.paused&&!v.ended)p=true;});"
            + "if(p===last)return;last=p;"
            + "try{JellyfinTvHost.setKeepAwake(p);}catch(e){}}"
            + "['play','playing','pause','ended','emptied'].forEach(function(t){"
            + "document.addEventListener(t,u,true);});"
            + "})();";

    // What Back should do in a single JS roundtrip:
    // "escape" (immediately dispatches Escape so Jellyfin closes dialogs/player or goes back),
    // "top" (home page: jump back up to the banner first), or "exit" (already at top: count towards exiting).
    private static final String BACK_JS =
            "(function(){"
            + "var h=(location.hash||'').replace(/^#!?/,'');"
            + "var root=h===''||h==='/'||h.indexOf('/home')===0||h.indexOf('/login')===0"
            + "||h.indexOf('/selectserver')===0||h.indexOf('/startup')===0;"
            + "if(!root||document.querySelector('.dialogContainer')||document.querySelector('.videoPlayerContainer')){"
            + "var t=document.activeElement||document.body;"
            + "var o={key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true};"
            + "var e=new KeyboardEvent('keydown',o);"
            + "try{Object.defineProperty(e,'keyCode',{get:function(){return 27;}});"
            + "Object.defineProperty(e,'which',{get:function(){return 27;}});}catch(x){}"
            + "t.dispatchEvent(e);"
            + "t.dispatchEvent(new KeyboardEvent('keyup',o));"
            + "return 'escape';}"
            + "var a=document.activeElement;"
            + "var atTop=window.scrollY<40&&a&&a.closest&&a.closest('.mq-hero,.skinHeader');"
            + "if(h.indexOf('/home')===0&&!atTop){"
            + "window.scrollTo(0,0);"
            + "var b=document.querySelector('.mq-hero .mq-btn--play')||document.querySelector('.mq-nav a');"
            + "if(b){try{b.focus({preventScroll:true});}catch(e){b.focus();}}"
            + "return 'top';}"
            + "return 'exit';"
            + "})();";

    // The TV has no touch or mouse: always use Jellyfin's TV layout (remote-control navigation).
    private static final String FORCE_TV_LAYOUT_JS =
            "(function(){try{if(localStorage.getItem('layout')!=='tv'){"
            + "localStorage.setItem('layout','tv');location.reload();}}catch(e){}})();";

    // "Limit video to 1080p" on: these are the two jellyfin-web playback settings
    // "Maximum allowed video transcoding resolution" = 1080p and "Limit supported video resolution" = on.
    // Both are needed: with only the first, a 4K file whose audio alone needs converting
    // is still sent as 4K video. jellyfin-web reads them each time playback starts.
    // jellyfintv-limit marks that the app set them, so turning the option off only undoes its own change.
    private static final String LIMIT_1080P_ON_JS =
            "(function(){try{localStorage.setItem('maxVideoWidth','1920');"
            + "localStorage.setItem('limitSupportedVideoResolution','true');"
            + "localStorage.setItem('jellyfintv-limit','1');}catch(e){}})();";

    private static final String LIMIT_1080P_OFF_JS =
            "(function(){try{if(localStorage.getItem('jellyfintv-limit')){"
            + "if(localStorage.getItem('maxVideoWidth')==='1920')localStorage.removeItem('maxVideoWidth');"
            + "if(localStorage.getItem('limitSupportedVideoResolution')==='true')localStorage.removeItem('limitSupportedVideoResolution');"
            + "localStorage.removeItem('jellyfintv-limit');}}catch(e){}})();";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        webView = createWebView();
        root.addView(webView, matchParent());

        fullscreenContainer = new FrameLayout(this);
        fullscreenContainer.setBackgroundColor(Color.BLACK);
        fullscreenContainer.setVisibility(View.GONE);
        root.addView(fullscreenContainer, matchParent());

        setupPanel = buildSetupPanel();
        setupPanel.setVisibility(View.GONE);
        root.addView(setupPanel, matchParent());

        setContentView(root);
        hideSystemBars();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            loadServer();
        }
        webView.requestFocus();
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private WebView createWebView() {
        WebView wv = new WebView(this);
        wv.setBackgroundColor(Color.BLACK);
        wv.setFocusable(true);
        wv.setFocusableInTouchMode(true);
        wv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        configureWebView(wv);
        return wv;
    }

    private void configureWebView(WebView wv) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setOffscreenPreRaster(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Keep the renderer process prioritized during playback and skip SafeBrowsing IPC on LAN URLs.
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
            s.setSafeBrowsingEnabled(false);
        }
        // "SmartTV" makes jellyfin-web treat this as a TV and use its TV layout.
        s.setUserAgentString(s.getUserAgentString() + " JellyfinTV/1.2 SmartTV");

        wv.addJavascriptInterface(new Host(), "JellyfinTvHost");

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false; // keep everything inside the app
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(FORCE_TV_LAYOUT_JS, null);
                applyDisplayProfile(view);
                view.evaluateJavascript(KEEP_AWAKE_JS, null);
                applyVideoLimit(view);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    showSetup("Can't reach the Jellyfin server.\n" + error.getDescription());
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (view != webView) return false;
                exitCustomView();
                keepAwake = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                root.removeView(webView);
                webView.destroy();
                webView = createWebView();
                root.addView(webView, 0, matchParent());
                Toast.makeText(MainActivity.this, "Reloading Jellyfin\u2026", Toast.LENGTH_SHORT).show();
                loadServer();
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                fullscreenContainer.addView(view, matchParent());
                fullscreenContainer.setVisibility(View.VISIBLE);
                webView.setVisibility(View.GONE);
                view.requestFocus();
                hideSystemBars();
            }

            @Override
            public void onHideCustomView() {
                exitCustomView();
            }

            @Override
            public Bitmap getDefaultVideoPoster() {
                // Avoid WebView's grey play-button poster flashing before videos start.
                if (emptyPoster == null || emptyPoster.isRecycled()) {
                    emptyPoster = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                }
                return emptyPoster;
            }
        });
    }

    private void exitCustomView() {
        if (customView == null) return;
        fullscreenContainer.removeView(customView);
        fullscreenContainer.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        customView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        webView.requestFocus();
    }

    // ----- server address -----

    private String serverUrl() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_SERVER, DEFAULT_SERVER);
    }

    private static String normalise(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.isEmpty()) return DEFAULT_SERVER;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/web")) u = u.substring(0, u.length() - 4);
        return u;
    }

    private void loadServer() {
        setupPanel.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        webView.loadUrl(serverUrl() + "/web/");
        webView.requestFocus();
    }

    private LinearLayout buildSetupPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackgroundColor(Color.rgb(16, 18, 24));
        int pad = dp(48);
        panel.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Jellyfin TV");
        title.setTextColor(Color.WHITE);
        title.setTextSize(32);
        title.setGravity(Gravity.CENTER);
        panel.addView(title, wrap());

        setupMessage = new TextView(this);
        setupMessage.setTextColor(Color.rgb(200, 200, 210));
        setupMessage.setTextSize(18);
        setupMessage.setGravity(Gravity.CENTER);
        setupMessage.setPadding(0, dp(12), 0, dp(24));
        panel.addView(setupMessage, wrap());

        TextView label = new TextView(this);
        label.setText("Server address");
        label.setTextColor(Color.rgb(170, 170, 180));
        label.setTextSize(16);
        panel.addView(label, wrap());

        serverField = new EditText(this);
        serverField.setSingleLine(true);
        serverField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        serverField.setImeOptions(EditorInfo.IME_ACTION_GO);
        serverField.setTextColor(Color.WHITE);
        serverField.setTextSize(20);
        serverField.setMinWidth(dp(520));
        serverField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                saveAndConnect();
                return true;
            }
            return false;
        });
        panel.addView(serverField, wrap());

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        buttons.setPadding(0, dp(24), 0, 0);

        Button connect = new Button(this);
        connect.setText("Connect");
        connect.setOnClickListener(v -> saveAndConnect());
        buttons.addView(connect, wrap());

        Button reset = new Button(this);
        reset.setText("Use default");
        reset.setOnClickListener(v -> serverField.setText(DEFAULT_SERVER));
        buttons.addView(reset, wrap());

        Button reload = new Button(this);
        reload.setText("Reload app");
        reload.setOnClickListener(v -> {
            if (webView != null) webView.clearCache(false);
            loadServer();
        });
        buttons.addView(reload, wrap());

        panel.addView(buttons, wrap());

        TextView optionsLabel = new TextView(this);
        optionsLabel.setText("Playback");
        optionsLabel.setTextColor(Color.rgb(170, 170, 180));
        optionsLabel.setTextSize(16);
        optionsLabel.setPadding(0, dp(28), 0, 0);
        panel.addView(optionsLabel, wrap());

        limitButton = new Button(this);
        limitButton.setOnClickListener(v -> {
            boolean on = !limit1080p();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_LIMIT_1080P, on).apply();
            updateLimitButton();
            applyVideoLimit(webView);
        });
        panel.addView(limitButton, wrap());

        TextView limitHelp = new TextView(this);
        limitHelp.setText("On: 4K movies and shows are converted to 1080p, which this TV can play.\n"
                + "Off: they are sent at full resolution, which may not start on this TV.");
        limitHelp.setTextColor(Color.rgb(150, 150, 160));
        limitHelp.setTextSize(14);
        limitHelp.setGravity(Gravity.CENTER);
        panel.addView(limitHelp, wrap());

        displayInfoText = new TextView(this);
        displayInfoText.setTextColor(Color.rgb(140, 150, 165));
        displayInfoText.setTextSize(14);
        displayInfoText.setGravity(Gravity.CENTER);
        displayInfoText.setPadding(0, dp(16), 0, 0);
        panel.addView(displayInfoText, wrap());

        updateLimitButton();
        updateDisplayInfo();
        return panel;
    }

    // ----- display resolution (1080p vs 4K) -----

    private int[] physicalDisplaySize() {
        Display d = getWindowManager().getDefaultDisplay();
        if (d != null) {
            Display.Mode m = d.getMode();
            if (m != null && m.getPhysicalWidth() > 0 && m.getPhysicalHeight() > 0) {
                return new int[] { m.getPhysicalWidth(), m.getPhysicalHeight() };
            }
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[] { dm.widthPixels, dm.heightPixels };
    }

    private void updateDisplayInfo() {
        if (displayInfoText == null) return;
        int[] sz = physicalDisplaySize();
        boolean is4k = Math.max(sz[0], sz[1]) >= 3840 || Math.min(sz[0], sz[1]) >= 2160;
        displayInfoText.setText("Display: " + sz[0] + "\u00d7" + sz[1] + (is4k ? " (4K UI)" : " (1080p UI)"));
    }

    private void applyDisplayProfile(WebView view) {
        if (view == null) return;
        int[] sz = physicalDisplaySize();
        boolean is4k = Math.max(sz[0], sz[1]) >= 3840 || Math.min(sz[0], sz[1]) >= 2160;
        String tier = is4k ? "4k" : "1080p";
        String js = "(function(){var r=document.documentElement;"
                + "r.classList.toggle('tv-4k'," + is4k + ");"
                + "r.classList.toggle('tv-1080p'," + !is4k + ");"
                + "r.setAttribute('data-tv-res','" + tier + "');"
                + "window.__jellyfinTvDisplay={physW:" + sz[0] + ",physH:" + sz[1]
                + ",is4k:" + is4k + ",tier:'" + tier + "'};"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    // ----- 1080p limit -----

    private boolean limit1080p() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_LIMIT_1080P, true);
    }

    private void updateLimitButton() {
        limitButton.setText("Limit video to 1080p: " + (limit1080p() ? "On" : "Off"));
    }

    private void applyVideoLimit(WebView view) {
        if (view == null) return;
        view.evaluateJavascript(limit1080p() ? LIMIT_1080P_ON_JS : LIMIT_1080P_OFF_JS, null);
    }

    private void saveAndConnect() {
        String url = normalise(serverField.getText().toString());
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_SERVER, url).apply();
        loadServer();
    }

    private void showSetup(String message) {
        updateDisplayInfo();
        setupMessage.setText(message);
        serverField.setText(serverUrl());
        setupPanel.setVisibility(View.VISIBLE);
        webView.setVisibility(View.INVISIBLE);
        serverField.requestFocus();
    }

    private LinearLayout.LayoutParams wrap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(dp(8), dp(4), dp(8), dp(4));
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ----- remote control -----

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                handleBack();
            }
            return true;
        }
        // Menu key opens the server address screen.
        if (code == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP
                && setupPanel.getVisibility() != View.VISIBLE && customView == null) {
            showSetup("Change the server address or playback options, or press Back to return.");
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void handleBack() {
        if (customView != null) {
            exitCustomView();
            return;
        }
        if (setupPanel.getVisibility() == View.VISIBLE) {
            if (webView.getUrl() != null && webView.getProgress() == 100) {
                // Return to the page that was already loaded.
                setupPanel.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                webView.requestFocus();
            } else {
                finish();
            }
            return;
        }
        webView.evaluateJavascript(BACK_JS, value -> {
            String action = value == null ? "" : value.replace("\"", "");
            if ("exit".equals(action)) {
                long now = System.currentTimeMillis();
                if (now - lastBackAtExitPoint < EXIT_WINDOW_MS) {
                    finish();
                } else {
                    lastBackAtExitPoint = now;
                    Toast.makeText(this, "Press Back again to exit", Toast.LENGTH_SHORT).show();
                }
            } else {
                // "top" already scrolled up; "escape" already dispatched Escape in the same JS turn.
                lastBackAtExitPoint = 0;
            }
        });
    }

    // ----- lifecycle -----

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        webView.onResume();
        webView.resumeTimers();
    }

    @Override
    protected void onPause() {
        // Pauses playback and background trailers when you leave the app.
        webView.onPause();
        webView.pauseTimers();
        keepAwake = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (webView != null && (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            webView.clearCache(false);
            webView.evaluateJavascript("if(window.__marqueeTrim)window.__marqueeTrim();", null);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (webView != null) {
            root.removeView(webView);
            webView.destroy();
            webView = null;
        }
        if (emptyPoster != null) {
            emptyPoster.recycle();
            emptyPoster = null;
        }
        super.onDestroy();
    }

    /** Called from the page's JavaScript. */
    private class Host {
        @JavascriptInterface
        public void setKeepAwake(final boolean awake) {
            ui.post(() -> {
                if (awake == keepAwake) return;
                keepAwake = awake;
                if (awake) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    // Free Blink's in-memory decoded image cache so RAM is available for video buffers.
                    if (webView != null) webView.clearCache(false);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            });
        }
    }
}
