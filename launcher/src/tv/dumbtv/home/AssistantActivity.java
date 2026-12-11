package tv.dumbtv.home;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A plain typed question-and-answer screen against the free model on the Worker. */
public final class AssistantActivity extends Activity {
    private static final String BASE = "https://dumbtv-services.rudrakshsimlote.workers.dev";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private EditText input;
    private TextView answer, status;

    /**
     * Home pressed here: close this screen, so the home screen is what comes back. Without this,
     * Keeper brings the launcher's task back to the front with this screen still on top of it.
     * Only user-initiated leaving calls this (not a note or an app opened from the phone).
     */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        finish();
    }

    /**
     * Android also calls onUserLeaveHint when this screen opens another one of ours (the
     * keyboard, a preview, TV Wrapped), which would close this screen underneath it. Screens
     * opened from here are marked as not the user leaving, so only Home closes this one.
     */
    @Override
    public void startActivityForResult(android.content.Intent intent, int requestCode, android.os.Bundle options) {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0A0C);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 56);
        column.setPadding(pad, pad, pad, pad);

        TextView title = Ui.text(this, 26, Ui.TEXT, Ui.LIGHT);
        title.setText("Ask something");
        column.addView(title);

        input = new EditText(this);
        input.setHint("Type a question, or ask for movie or show picks\u2026");
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(18);
        input.setBackground(Ui.glass(Ui.dp(this, 10), Ui.dp(this, 1)));
        input.setPadding(Ui.dp(this, 18), Ui.dp(this, 14), Ui.dp(this, 18), Ui.dp(this, 14));
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setSingleLine(true);
        input.setOnEditorActionListener((v, actionId, event) -> {
            // Not every Fire OS keyboard honors IME_ACTION_SEND and reports it back accurately,
            // so this fires on any "the keyboard thinks it's done" signal, not just the one we
            // asked for — the visible Ask button below is the reliable path either way.
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE
                    || actionId == EditorInfo.IME_NULL) {
                ask();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = Ui.dp(this, 22);
        column.addView(input, ilp);

        TextView go = Ui.text(this, 16, Ui.TEXT, Ui.MEDIUM);
        go.setText("Ask");
        go.setGravity(Gravity.CENTER);
        go.setBackground(Ui.glass(Ui.dp(this, 10), Ui.dp(this, 1)));
        go.setPadding(Ui.dp(this, 28), Ui.dp(this, 12), Ui.dp(this, 28), Ui.dp(this, 12));
        go.setFocusable(true);
        go.setClickable(true);
        go.setOnClickListener(v -> ask());
        int accent = Config.get(this).accent();
        go.setOnFocusChangeListener((v, has) -> {
            if (has) Ui.glassStyle(go, accent, Ui.dp(this, 10), Ui.dp(this, 1));
            else go.setBackground(Ui.glass(Ui.dp(this, 10), Ui.dp(this, 1)));
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        glp.topMargin = Ui.dp(this, 16);
        glp.gravity = Gravity.END;
        column.addView(go, glp);

        // Explicit, deterministic DOWN/UP between the two: EditText plus an on-screen keyboard is
        // exactly the case where Android's automatic focus-search heuristics are unreliable (the
        // first DOWN often only dismisses the keyboard rather than moving focus).
        input.setId(View.generateViewId());
        go.setId(View.generateViewId());
        input.setNextFocusDownId(go.getId());
        go.setNextFocusUpId(input.getId());

        status = Ui.text(this, 14, Ui.MUTED, Ui.MEDIUM);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 14);
        column.addView(status, slp);

        ScrollView scroll = new ScrollView(this);
        answer = Ui.text(this, 19, Ui.TEXT, Ui.LIGHT);
        answer.setLineSpacing(Ui.dp(this, 6), 1f);
        scroll.addView(answer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        slp2.topMargin = Ui.dp(this, 28);
        column.addView(scroll, slp2);

        root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        input.requestFocus();
    }

    private void ask() {
        String q = input.getText().toString().trim();
        if (q.isEmpty()) return;
        status.setText("Thinking\u2026");
        answer.setText("");
        io.execute(() -> {
            String result = call(q, getApplicationContext());
            ui.post(() -> {
                status.setText("");
                answer.setText(result);
            });
        });
    }

    /** Posts the question, returns the answer text or a plain failure message; never throws. */
    private static String call(String question, android.content.Context ctx) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(BASE + "/ask");
            conn = (HttpURLConnection) url.openConnection();
            Config.signWorker(conn, ctx);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] payload = new JSONObject().put("question", question).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            if (conn.getResponseCode() == 401) {
                return "This TV isn't signed in to the assistant service (worker.key is missing from its settings).";
            }
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readAll(in);
            }
            JSONObject obj = new JSONObject(body);
            return obj.has("answer") ? obj.getString("answer") : "The assistant is unavailable right now.";
        } catch (IOException | RuntimeException | org.json.JSONException e) {
            return "Could not reach the assistant. Check your internet connection.";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // While the keyboard is up, the first Back should only close the keyboard (the
            // system's own default handling does this) — only leave the whole screen once focus
            // is no longer in the text field, matching how a Back press reads to the person
            // holding the remote: dismiss what's active, then actually leave.
            if (input.hasFocus()) return super.onKeyUp(keyCode, event);
            finish();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
