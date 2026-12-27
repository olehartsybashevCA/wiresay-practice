package app.phonescope.practice;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.UUID;

/**
 * An order followed live over a WebSocket: wss://practice.wiresay.com/live (its code is in server/src/live.js).
 *
 * The server sends an update every 3 seconds until the order is delivered, about a minute. The screen keeps
 * the connection open, sends a ping every 10 seconds and can send a note to the courier.
 *
 * Five bugs are left in on purpose, for Wiresay's checks on a live connection. They are marked below and
 * listed in README.md.
 */
public final class LiveActivity extends Activity {
    private static final String TAG = "WiresayPractice";
    private static final String URL = "wss://practice.wiresay.com/live";
    private static final String ORDER = "1042";
    private static final long RETRY_MS = 2000;
    private static final long PING_MS = 10_000;
    private static final long NOTE_ANSWER_MS = 2000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView state;
    private TextView updates;
    private ScrollView scroll;
    private LiveSocket socket;
    private boolean left;
    private boolean delivered;
    private String noteWaiting;

    private final Runnable ping = new Runnable() {
        @Override
        public void run() {
            say("{\"type\":\"ping\"}");
            // bug left in on purpose: nobody checks that a pong came back, so a silent server still reads "Live"
            ui.postDelayed(this, PING_MS);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 160, 48, 48);
        root.setBackgroundColor(Color.WHITE);
        TextView title = new TextView(this);
        title.setText("Order " + ORDER + ", live");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.BLACK);
        root.addView(title);
        state = new TextView(this);
        state.setTextSize(15);
        state.setPadding(0, 16, 0, 16);
        root.addView(state);
        Button note = new Button(this);
        note.setText("Send a note to the courier");
        note.setAllCaps(false);
        note.setOnClickListener(v -> sendNote());
        root.addView(note);
        Button again = new Button(this);
        again.setText("Follow again");
        again.setAllCaps(false);
        again.setOnClickListener(v -> { updates.setText(""); delivered = false; connect(); });
        root.addView(again);
        updates = new TextView(this);
        updates.setTextSize(15);
        updates.setTextColor(Color.DKGRAY);
        updates.setLineSpacing(8, 1);
        scroll = new ScrollView(this);
        scroll.addView(updates);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        Button back = new Button(this);
        back.setText("Back");
        back.setAllCaps(false);
        back.setOnClickListener(v -> finish());
        root.addView(back);
        setContentView(root);
        connect();
    }

    @Override
    protected void onDestroy() {
        left = true;
        ui.removeCallbacksAndMessages(null);
        if (socket != null) socket.close();
        super.onDestroy();
    }

    private void connect() {
        if (left) return;
        ui.removeCallbacksAndMessages(null);
        if (socket != null) socket.close();
        show("Connecting…", Color.DKGRAY);
        LiveSocket mine = new LiveSocket(URL, new LiveSocket.Listener() {
            @Override
            public void onOpen() {
                ui.post(() -> opened());
            }

            @Override
            public void onMessage(String text) {
                ui.post(() -> heard(text));
            }

            @Override
            public void onClosed(int code, String reason) {
                ui.post(() -> closed(code, reason));
            }

            @Override
            public void onFailed(int status, Exception error) {
                ui.post(() -> failed(status, error));
            }
        });
        socket = mine;
        new Thread(mine::run, "live-order").start();
    }

    private void opened() {
        Log.i(TAG, "Live order: connected");
        show("● Live", Color.rgb(0, 140, 60));
        // bug left in on purpose: after a reconnect the app asks for everything again ("after": 0)
        // instead of the number of the last update it has, so the earlier updates show twice
        say("{\"type\":\"hello\",\"order\":\"" + ORDER + "\",\"after\":0}");
        ui.postDelayed(ping, PING_MS);
    }

    private void heard(String text) {
        try {
            JSONObject m = new JSONObject(text);
            switch (m.optString("type")) {
                case "update":
                    line(m.getInt("eta") > 0 ? m.getInt("eta") + " min · " + m.getString("text") : m.getString("text"));
                    if ("DELIVERED".equals(m.optString("status"))) delivered = true;
                    break;
                case "note_saved":
                    noteWaiting = null;
                    line("✓ The courier got your note");
                    break;
                case "error":
                    line("Server: " + m.optString("message"));
                    break;
                default:
                    break;  // welcome, pong
            }
        } catch (Exception e) {
            Log.e(TAG, "Live order: unreadable message " + text, e);
        }
    }

    private void closed(int code, String reason) {
        Log.w(TAG, "Live order: closed " + code + " " + reason);
        ui.removeCallbacks(ping);
        if (code == 1000 || delivered) {
            show("Delivered", Color.DKGRAY);
        } else if (code == 1011) {
            // bug left in on purpose: the server broke and said so, and the app does nothing:
            // the screen still reads "Live" and no update will ever come
        } else {
            // bug left in on purpose: 1008 means "sign in again", and the app knocks every 2 seconds for ever
            show("Connection lost. Connecting again…", Color.rgb(200, 90, 0));
            ui.postDelayed(this::connect, RETRY_MS);
        }
    }

    private void failed(int status, Exception error) {
        Log.w(TAG, "Live order: no connection, " + (status > 0 ? "HTTP " + status : String.valueOf(error)));
        show(status > 0 ? "The server refused (" + status + "). Trying again…" : "No connection. Trying again…", Color.rgb(200, 90, 0));
        ui.postDelayed(this::connect, RETRY_MS);
    }

    private void sendNote() {
        String id = UUID.randomUUID().toString().substring(0, 8);
        String note = "{\"type\":\"note\",\"id\":\"" + id + "\",\"text\":\"Leave it at the door\"}";
        noteWaiting = id;
        line("→ Note: Leave it at the door");
        say(note);
        // bug left in on purpose: no answer in 2 seconds and the note is sent again, as a new one,
        // so on a slow network the courier gets it twice
        ui.postDelayed(() -> { if (id.equals(noteWaiting)) say(note.replace(id, id + "-2")); }, NOTE_ANSWER_MS);
    }

    private void say(String text) {
        LiveSocket s = socket;
        if (s == null) return;
        new Thread(() -> {
            try {
                s.send(text);
            } catch (Exception e) {
                Log.w(TAG, "Live order: not sent, " + e);
            }
        }).start();
    }

    private void show(String text, int color) {
        state.setText(text);
        state.setTextColor(color);
    }

    private void line(String text) {
        updates.append(text + "\n");
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }
}
