package io.github.harlev.israeltv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.ui.PlayerView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Live Israeli channels, from the broadcasters' own streams (assets/channels.json). Opens on the last
 * channel watched.
 *
 * A channel is either fixed stream addresses (tried in turn) or, when the broadcaster hands out its
 * stream only through its player, that player's page: it is opened in a WebView behind the video, and
 * the stream it asks for is played instead (with the same headers and cookies).
 *
 * Remote: up / down (and CH+ / CH-) change channel, digits pick one by number, OK shows the channel
 * list, BACK closes the list or exits.
 *
 * Touch (phones, tablets): swipe up / down for the next / previous channel, tap for the channel list
 * (tap a channel to watch it, or outside the list to close it).
 */
public class TvActivity extends Activity {

    private static final String UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";
    private static final long PAGE_TIMEOUT_MS = 25_000, RETRY_MS = 15_000, BADGE_MS = 4_000, DIGITS_MS = 1_500;

    private static class Channel {
        String number, name, page;
        List<String> urls = new ArrayList<>();

        String title() {
            return number.isEmpty() ? name : number + "  " + name;
        }
    }

    private final List<Channel> channels = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private PlayerView video;
    private WebView web;
    private TextView badge, message;
    private LinearLayout list;
    private int current = -1, selected, urlIndex;
    /** Changes with every tune, so late callbacks for the previous channel are ignored. */
    private int tuneId;
    private String digits = "";
    private boolean stopped;
    private GestureDetector gestures;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadChannels();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(web = webView());
        video = new PlayerView(this);
        video.setUseController(false);
        video.setKeepScreenOn(true);
        video.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS);
        video.setBackgroundColor(Color.BLACK);
        root.addView(video);

        badge = text(30);
        badge.setPadding(dp(20), dp(10), dp(20), dp(10));
        badge.setBackground(rounded(0xCC000000));
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        bp.setMargins(dp(40), dp(30), dp(40), 0);
        root.addView(badge, bp);

        message = text(22);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(24), dp(16), dp(24), dp(16));
        message.setBackground(rounded(0xCC000000));
        message.setVisibility(View.GONE);
        message.setMaxWidth(dp(700));
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        mp.setMargins(dp(16), 0, dp(16), 0);
        root.addView(message, mp);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(16), dp(16), dp(16));
        list.setBackground(rounded(0xE6101010));
        list.setVisibility(View.GONE);
        for (int i = 0; i < channels.size(); i++) {
            TextView row = text(24);
            row.setText(channels.get(i).title());
            row.setPadding(dp(20), dp(10), dp(20), dp(10));
            int index = i;
            row.setOnClickListener(v -> {
                list.setVisibility(View.GONE);
                if (index != current) tune(index);
            });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(360), -2, Gravity.CENTER_VERTICAL | Gravity.START);
        lp.setMargins(dp(40), 0, 0, 0);
        root.addView(list, lp);
        setContentView(root);
        gestures = new GestureDetector(this, touch);
        hideSystemBars();

        int last = getSharedPreferences("tv", MODE_PRIVATE).getInt("channel", 0);
        tune(Math.max(0, Math.min(last, channels.size() - 1)));
    }

    // ---- channels ----

    private void loadChannels() {
        try (InputStream in = getAssets().open("channels.json")) {
            JSONArray a = new JSONArray(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Channel c = new Channel();
                c.number = o.optString("number");
                c.name = o.getString("name");
                c.page = o.optString("page", null);
                JSONArray u = o.optJSONArray("urls");
                for (int j = 0; u != null && j < u.length(); j++) c.urls.add(u.getString(j));
                channels.add(c);
            }
        } catch (IOException | JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void tune(int index) {
        current = (index + channels.size()) % channels.size();
        selected = current;
        tuneId++;
        urlIndex = 0;
        main.removeCallbacksAndMessages(null);
        getSharedPreferences("tv", MODE_PRIVATE).edit().putInt("channel", current).apply();
        Channel c = channels.get(current);
        showBadge(c.title());
        message.setVisibility(View.GONE);
        stopPage();
        if (c.page != null) {
            openPage(c);
        } else {
            play(c.urls.get(0), null);
        }
    }

    private void play(String url, Map<String, String> headers) {
        release();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(headers != null && headers.containsKey("User-Agent") ? headers.get("User-Agent") : UA)
                .setAllowCrossProtocolRedirects(true);
        if (headers != null) {
            Map<String, String> h = new HashMap<>(headers);
            h.remove("User-Agent");
            http.setDefaultRequestProperties(h);
        }
        // Takes the sound over from other apps (Spotify pauses), as other video apps do.
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                .build();
        player.setMediaSource(new HlsMediaSource.Factory(http).createMediaSource(
                new MediaItem.Builder().setUri(Uri.parse(url)).setMimeType(MimeTypes.APPLICATION_M3U8).build()));
        int id = tuneId;
        player.addListener(new Player.Listener() {
            @Override
            public void onPlayerError(PlaybackException e) {
                if (id == tuneId) failed(e);
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && id == tuneId) message.setVisibility(View.GONE);
            }
        });
        video.setPlayer(player);
        player.prepare();
        player.play();
    }

    private void failed(PlaybackException e) {
        Throwable cause = e.getCause();
        android.util.Log.w("IsraelTv", channels.get(current).name + ": " + e.getErrorCodeName()
                + (cause instanceof HttpDataSource.HttpDataSourceException
                        ? " " + ((HttpDataSource.HttpDataSourceException) cause).dataSpec.uri : ""));
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            // Fell behind what the live stream still keeps: back to live.
            player.seekToDefaultPosition();
            player.prepare();
            return;
        }
        Channel c = channels.get(current);
        if (c.page == null && urlIndex + 1 < c.urls.size()) {
            play(c.urls.get(++urlIndex), null);
            return;
        }
        showMessage(getString(R.string.unavailable, c.name, e.getErrorCodeName()));
        int id = tuneId;
        main.postDelayed(() -> {
            if (id == tuneId) tune(current);
        }, RETRY_MS);
    }

    private void release() {
        if (player != null) {
            player.release();
            player = null;
        }
    }

    // ---- channels only the broadcaster's player can start ----

    @SuppressLint("SetJavaScriptEnabled")
    private WebView webView() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(UA);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.split("[?#]")[0].endsWith(".m3u8")) {
                    android.util.Log.i("IsraelTv", "page stream " + url);
                    Map<String, String> headers = new HashMap<>(req.getRequestHeaders());
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) headers.put("Cookie", cookie);
                    int id = tuneId;
                    main.post(() -> found(id, url, headers));
                }
                return null;
            }
        });
        return w;
    }

    private void openPage(Channel c) {
        release();
        web.setVisibility(View.VISIBLE);
        web.loadUrl(c.page);
        int id = tuneId;
        main.postDelayed(() -> {
            if (id != tuneId || player != null) return;
            // The page's player never asked for a stream (blocked, or changed): try again in a while.
            stopPage();
            showMessage(getString(R.string.unavailable, c.name, "no stream"));
            main.postDelayed(() -> {
                if (id == tuneId) tune(current);
            }, RETRY_MS);
        }, PAGE_TIMEOUT_MS);
    }

    /** The page's player asked for its stream: play it here, and stop the page (and its sound). */
    private void found(int id, String url, Map<String, String> headers) {
        if (id != tuneId || player != null) return;
        stopPage();
        // mako's player asks for at most 1.8 Mbps (576p), Akamai's b-in-range; without it the same
        // stream (and ticket) offers up to 1080p, and the TV picks what the connection allows.
        play(url.replaceAll("([?&])b-in-range=[^&]*&?", "$1").replaceAll("[?&]$", ""), headers);
    }

    private void stopPage() {
        web.loadUrl("about:blank");
        web.setVisibility(View.INVISIBLE);
    }

    // ---- remote ----

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        boolean listShown = list.getVisibility() == View.VISIBLE;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_CHANNEL_DOWN: {
                int step = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN ? -1 : 1;
                if (listShown) {
                    selected = (selected + step + channels.size()) % channels.size();
                    showList();
                } else {
                    tune(current + step);
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (e.getRepeatCount() > 0) return true;
                if (listShown) {
                    list.setVisibility(View.GONE);
                    if (selected != current) tune(selected);
                } else {
                    selected = current;
                    showList();
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (listShown) list.setVisibility(View.GONE);
                else finish();
                return true;
        }
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            digit((char) ('0' + code - KeyEvent.KEYCODE_0));
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ---- touch ----

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        gestures.onTouchEvent(e);
        return super.dispatchTouchEvent(e);
    }

    private final GestureDetector.SimpleOnGestureListener touch = new GestureDetector.SimpleOnGestureListener() {
        @Override
        public boolean onFling(MotionEvent start, MotionEvent end, float vx, float vy) {
            if (start == null) return false;
            float dy = end.getY() - start.getY(), dx = end.getX() - start.getX();
            if (Math.abs(dy) < dp(60) || Math.abs(dy) < Math.abs(dx)) return false;
            list.setVisibility(View.GONE);
            tune(current + (dy < 0 ? 1 : -1)); // up: next channel, as down on the remote
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
            if (list.getVisibility() != View.VISIBLE) {
                selected = current;
                showList();
                return true;
            }
            Rect r = new Rect();
            list.getGlobalVisibleRect(r);
            if (!r.contains((int) e.getRawX(), (int) e.getRawY())) list.setVisibility(View.GONE);
            return true;
        }
    };

    /** Digits typed within a moment of each other make a channel number. */
    private void digit(char d) {
        digits += d;
        showBadge(digits + "…");
        main.removeCallbacks(pickByNumber);
        main.postDelayed(pickByNumber, DIGITS_MS);
    }

    private final Runnable pickByNumber = () -> {
        String typed = digits;
        digits = "";
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).number.equals(typed)) {
                tune(i);
                return;
            }
        }
        showBadge(channels.get(current).title());
    };

    // ---- on screen ----

    private void showList() {
        list.setVisibility(View.VISIBLE);
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            row.setBackground(i == selected ? rounded(0xFF2F80ED) : null);
        }
    }

    private void showBadge(String text) {
        badge.setText(text);
        badge.setVisibility(View.VISIBLE);
        main.removeCallbacks(hideBadge);
        main.postDelayed(hideBadge, BADGE_MS);
    }

    private final Runnable hideBadge = () -> badge.setVisibility(View.GONE);

    /** Full screen on phones too: the bars come back with a swipe from the edge, then hide again. */
    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void showMessage(String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    private TextView text(int sp) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return t;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(12));
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---- lifecycle ----

    @Override
    protected void onStart() {
        super.onStart();
        if (stopped) {
            stopped = false;
            tune(current);
        }
    }

    /** Live TV: nothing to resume, so leaving stops it. */
    @Override
    protected void onStop() {
        stopped = true;
        tuneId++;
        main.removeCallbacksAndMessages(null);
        stopPage();
        release();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
