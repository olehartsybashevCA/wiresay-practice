package app.phonescope.practice;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLException;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A small shop for practicing with Wiresay. Its screens are one page, app/shop.html, the same on an iPhone; this class is the
 * phone around the page: every request is an ordinary Android one, so it follows the phone's proxy, and what a page cannot
 * do (the log, a crash, memory that is never freed, a notification) happens here.
 *
 * The bugs left in on purpose are in the page and in README.md. Two are here: a product card whose photo is never freed,
 * and a start that can be made slow.
 */
public final class MainActivity extends Activity {
    private static final String TAG = "WiresayPractice";
    private static final String VERSION = "2.1";
    private static final int TIMEOUT_MS = 15_000;
    private static final String MIXPANEL = "https://api.mixpanel.com/track";
    private static final String NOTIFY_CHANNEL = "orders";
    private static final int PHOTO_BYTES = 4 * 1024 * 1024;
    /** The photos of the product cards that were opened. The classic mistake: an app-wide list nobody takes anything out of */
    static final List<byte[]> PHOTOS = new ArrayList<>();

    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String deviceId;
    private WebView web;
    private byte[] photo;
    private boolean notified;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("demo", MODE_PRIVATE);
        deviceId = prefs.getString("device_id", null);
        if (deviceId == null) {
            deviceId = UUID.randomUUID().toString();
            prefs.edit().putString("device_id", deviceId).apply();
        }
        // "Slow start": heavy work on the main thread before the first frame, for Wiresay's launch time
        if (prefs.getBoolean("slow_start", false)) SystemClock.sleep(1500);

        // `--ez inspect true` at launch lets a computer on the cable look into the page (chrome://inspect): the script that
        // takes the guide's pictures asks the page where its buttons are. Without it the page is closed to everyone
        if (getIntent().getBooleanExtra("inspect", false)) WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setVerticalScrollBarEnabled(false);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.setBackgroundColor(night() ? Color.rgb(0x16, 0x14, 0x12) : Color.rgb(0xfb, 0xf9, 0xf6));
        web.addJavascriptInterface(this, "phone");
        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);
        frame.setBackgroundColor(night() ? Color.rgb(0x16, 0x14, 0x12) : Color.rgb(0xfb, 0xf9, 0xf6));
        frame.addView(web);
        setContentView(frame);
        if (Build.VERSION.SDK_INT >= 30 && !night()) {
            getWindow().getInsetsController().setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
        }
        Log.i(TAG, "Started, sdk=" + Build.VERSION.SDK_INT);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        web.loadUrl("file:///android_asset/shop.html");
    }

    /** Opened again while it runs: by a link, or with `-e action …` */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        web.evaluateJavascript("again(" + asked(intent) + ")", null);
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("back()", went -> {
            if (!"true".equals(went)) finish();
        });
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private boolean night() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * What a launch asks for. A deep link: wiresay-practice://orders, wiresay-practice://product/481 (the former
     * phonescope-practice:// too). Or `adb shell am start -n app.phonescope.practice/.MainActivity -e action orders`, which does
     * what a tap would: for checks and for recording videos, with the same names as the iPhone app's -action.
     */
    private static JSONObject asked(Intent intent) {
        JSONObject o = new JSONObject();
        try {
            if (intent != null && intent.getData() != null) o.put("link", intent.getData().toString());
            if (intent != null && intent.getStringExtra("action") != null) o.put("action", intent.getStringExtra("action"));
        } catch (Exception e) {
            Log.e(TAG, "Could not read what the launch asks for", e);
        }
        return o;
    }

    // ---------- What the page asks the phone for ----------

    /** The page is drawn and wants to know who it runs on */
    @JavascriptInterface
    public void ready() {
        ui.post(() -> {
            try {
                Configuration c = getResources().getConfiguration();
                JSONObject info = asked(getIntent())
                        .put("lang", c.getLocales().get(0).getLanguage())
                        .put("rtl", c.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL)
                        .put("platform", "android")
                        .put("version", VERSION)
                        .put("slowStart", prefs.getBoolean("slow_start", false))
                        .put("cardFixed", prefs.getBoolean("card_fixed", false));
                web.evaluateJavascript("boot(" + info + ")", null);
            } catch (Exception e) {
                Log.e(TAG, "The shop did not start", e);
            }
        });
    }

    /** One request. The page hears answered(id, status, text, ms); no answer at all is status 0 and a word for why */
    @JavascriptInterface
    public void send(int id, String method, String url, String headers, String body, boolean binary) {
        io.execute(() -> {
            int status = 0;
            String text;
            long began = SystemClock.elapsedRealtime();
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestMethod(method);
                c.setConnectTimeout(TIMEOUT_MS);
                c.setReadTimeout(TIMEOUT_MS);
                c.setRequestProperty("User-Agent", "WiresayPractice/" + VERSION + " (Android " + Build.VERSION.RELEASE + ")");
                c.setRequestProperty("X-Request-Id", UUID.randomUUID().toString());
                JSONObject all = new JSONObject(headers);
                for (Iterator<String> names = all.keys(); names.hasNext(); ) {
                    String name = names.next();
                    c.setRequestProperty(name, all.getString(name));
                    // Two bugs left in on purpose: the token is kept as plain text and written to the log
                    if (name.equalsIgnoreCase("Authorization")) {
                        getSharedPreferences("auth", MODE_PRIVATE).edit().putString("access_token", all.getString(name).replace("Bearer ", "")).apply();
                        Log.d(TAG, "Authorization: " + all.getString(name));
                    }
                }
                if (!body.isEmpty()) {
                    c.setDoOutput(true);
                    try (OutputStream out = c.getOutputStream()) {
                        out.write(body.getBytes(StandardCharsets.UTF_8));
                    }
                }
                status = c.getResponseCode();
                InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                byte[] bytes = in == null ? new byte[0] : readAll(in);
                text = binary ? Base64.encodeToString(bytes, Base64.NO_WRAP) : new String(bytes, StandardCharsets.UTF_8);
                if (status < 400) Log.d(TAG, method + " " + url + " → " + status);
                else Log.e(TAG, method + " " + url + " → " + status);
            } catch (Exception e) {
                status = 0;
                text = e instanceof UnknownHostException ? "host" : e instanceof SocketTimeoutException ? "timeout"
                        : e instanceof SSLException ? "certificate" : "offline";
                Log.e(TAG, method + " " + url + " failed", e);
            } finally {
                if (c != null) c.disconnect();
            }
            String call = "answered(" + id + "," + status + "," + JSONObject.quote(text) + "," + (SystemClock.elapsedRealtime() - began) + ")";
            ui.post(() -> web.evaluateJavascript(call, null));
        });
    }

    /** One Mixpanel event per request; the response does not matter. The project token is made up, so Mixpanel drops it */
    @JavascriptInterface
    public void track(String event, String props) {
        try {
            JSONObject all = new JSONObject(props)
                    .put("token", "demo-project-token")
                    .put("distinct_id", deviceId)
                    .put("time", System.currentTimeMillis())
                    .put("$os", "Android")
                    .put("app_version", VERSION);
            JSONArray batch = new JSONArray().put(new JSONObject().put("event", event).put("properties", all));
            String data = Base64.encodeToString(batch.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            String body = "data=" + URLEncoder.encode(data, "UTF-8");
            io.execute(() -> postForm(MIXPANEL, body));
        } catch (Exception e) {
            Log.w(TAG, "Analytics event " + event + " not sent", e);
        }
    }

    @JavascriptInterface
    public void log(String level, String text) {
        if ("w".equals(level)) Log.w(TAG, text);
        else Log.e(TAG, text, new IllegalStateException(text));
    }

    /** On the main thread: an exception thrown here, in the page's own thread, would only reach the page */
    @JavascriptInterface
    public void crash() {
        ui.post(() -> {
            throw new RuntimeException("Demo crash: button pressed on purpose");
        });
    }

    /**
     * A product card is opened and its photo is decoded: 4 MB. With `leak` the photo also goes into the app-wide list and
     * stays there after the card is closed, so every opened card adds 4 MB that never come back: go back and open one again
     * to see memory grow in Wiresay's leak check. Without it only the photo of the last card is kept.
     */
    @JavascriptInterface
    public void card(boolean leak) {
        byte[] taken = new byte[PHOTO_BYTES];
        // Written through, so the memory is really taken, not just reserved
        for (int i = 0; i < taken.length; i += 512) taken[i] = (byte) i;
        photo = taken;
        if (leak) PHOTOS.add(taken);  // the bug: nothing ever takes it out again
        Log.i(TAG, "Product card opened, leak=" + leak + ", photos kept=" + PHOTOS.size());
    }

    /** An order followed live over a WebSocket */
    @JavascriptInterface
    public void live() {
        ui.post(() -> startActivity(new Intent(this, LiveActivity.class)));
    }

    /** 500 rows that are slow to draw */
    @JavascriptInterface
    public void longList() {
        ui.post(() -> startActivity(new Intent(this, LongListActivity.class)));
    }

    /** A switch of the tester's menu: slow_start, card_fixed */
    /** A screen with the password on it does not get into screenshots, recordings or the list of recent apps */
    @JavascriptInterface
    public void secure(boolean on) {
        ui.post(() -> {
            if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        });
    }

    @JavascriptInterface
    public void set(String key, boolean on) {
        if (key.equals("slow_start") || key.equals("card_fixed")) prefs.edit().putBoolean(key, on).apply();
    }

    /** "Your order is on the way", once: it needs the permission the app asks for at its first start */
    @JavascriptInterface
    public void notify(int orderId) {
        ui.post(() -> {
            if (notified) return;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            notified = true;
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(NOTIFY_CHANNEL, "Orders", NotificationManager.IMPORTANCE_DEFAULT));
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, NOTIFY_CHANNEL) : new Notification.Builder(this);
            nm.notify(orderId, b.setSmallIcon(android.R.drawable.stat_notify_more)
                    .setContentTitle("Order #" + orderId + " is on the way")
                    .setContentText("The courier will arrive today")
                    .build());
        });
    }

    // ---------- Network ----------

    private void postForm(String url, String body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setDoOutput(true);
            c.setRequestProperty("User-Agent", "WiresayPractice/" + VERSION + " (Android " + Build.VERSION.RELEASE + ")");
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) readAll(in);
        } catch (Exception e) {
            Log.w(TAG, "Analytics request failed", e);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = s.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
