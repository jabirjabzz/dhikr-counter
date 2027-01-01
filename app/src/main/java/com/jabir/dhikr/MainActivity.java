package com.jabir.dhikr;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

/** Shows the screens (assets/index.html) and connects them to the counter. */
public final class MainActivity extends Activity {
    private static volatile MainActivity shown;
    private WebView web;
    private final Teacher teacher = new Teacher();
    private Runnable afterPermission;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Native");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override protected void onStart() { super.onStart(); shown = this; changed(); }
    @Override protected void onStop() { if (shown == this) shown = null; js("onHide()"); super.onStop(); }
    @Override protected void onDestroy() { teacher.clear(); web.destroy(); super.onDestroy(); }
    @Override public void onBackPressed() { js("onBack()"); }

    private void js(final String code) {
        runOnUiThread(new Runnable() { public void run() { if (!isDestroyed()) web.evaluateJavascript("window.ready&&" + code, null); } });
    }

    static void counted(long id, int n) { MainActivity m = shown; if (m != null) m.js("onCount(" + id + "," + n + ")"); }
    static void changed() { MainActivity m = shown; if (m != null) m.js("onChange()"); }
    static void level(float l) { MainActivity m = shown; if (m != null) m.js("onLevel(" + l + ")"); }
    static void message(String s) { MainActivity m = shown; if (m != null) m.js("onMessage(" + JSONObject.quote(s) + ")"); }

    private void withMic(Runnable r) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { r.run(); return; }
        afterPermission = r;
        requestPermissions(Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, "android.permission.POST_NOTIFICATIONS"}
                : new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        Runnable r = afterPermission;
        afterPermission = null;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { if (r != null) r.run(); }
        else message("Allow the microphone in Settings > Apps > Dhikr Counter to count by voice.");
    }

    private void service(String action, long id) {
        Intent i = new Intent(this, CounterService.class).setAction(action).putExtra("id", id);
        if (CounterService.START.equals(action)) Compat.start(this, i); else startService(i);
    }

    private final class Bridge {
        private final Store store = Store.get(MainActivity.this);

        @JavascriptInterface public String state() {
            try {
                return new JSONObject().put("list", store.list()).put("active", CounterService.active)
                        .put("blocked", CounterService.micBlocked).toString();
            } catch (JSONException e) { return "{\"list\":[],\"active\":0}"; }
        }

        @JavascriptInterface public String stats() { return store.stats().toString(); }

        @JavascriptInterface public long save(long id, String name, int target, int sens) { return store.save(id, name, target, sens); }

        @JavascriptInterface public void used(long id) { store.set(id, "used", System.currentTimeMillis()); }

        @JavascriptInterface public void newRound(long id) { store.set(id, "round", 0); }

        @JavascriptInterface public void clearToday(long id) { store.clearToday(id); }

        @JavascriptInterface public void remove(long id, boolean gone) { store.set(id, "deleted", gone ? 1 : 0); }

        @JavascriptInterface public int tap(long id, int delta) {
            int n = store.count(id, false, delta), t = store.target(id);
            if (delta > 0 && t > 0 && n % t == 0) Compat.vibrate(MainActivity.this);
            else runOnUiThread(new Runnable() { public void run() { web.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } });
            return n;
        }

        @JavascriptInterface public void listen(final long id) {
            runOnUiThread(new Runnable() { public void run() {
                withMic(new Runnable() { public void run() { service(CounterService.START, id); } });
            } });
        }

        @JavascriptInterface public void stop() {
            if (CounterService.active != 0) runOnUiThread(new Runnable() { public void run() { service(CounterService.STOP, 0); } });
        }

        @JavascriptInterface public void keepOn(final boolean on) {
            runOnUiThread(new Runnable() { public void run() {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } });
        }

        @JavascriptInterface public void teachBegin() { teacher.clear(); }

        /** Answers through onTeach({recording:true|false}). */
        @JavascriptInterface public void teachRecord(final int maxSeconds) {
            runOnUiThread(new Runnable() { public void run() { withMic(new Runnable() { public void run() {
                js("onTeach({recording:" + teacher.start(maxSeconds) + "})");
            } }); } });
        }

        @JavascriptInterface public void teachCheck(final int expected) {
            new Thread(new Runnable() { public void run() {
                Voice.Check c = teacher.check(expected);
                js("onTeach({heard:" + c.heard + ",exact:" + c.exact + "})");
            } }).start();
        }

        @JavascriptInterface public boolean teachSave(long id) {
            try {
                store.saveVoice(id, teacher.voice());
                teacher.clear();
                return true;
            } catch (Exception e) { return false; }
        }

        @JavascriptInterface public String teachSaveRecording() {
            String n = teacher.saveRecording(MainActivity.this);
            return n == null ? "" : n;
        }

        @JavascriptInterface public void teachCancel() { teacher.clear(); }

        @JavascriptInterface public void leave() {
            runOnUiThread(new Runnable() { public void run() { moveTaskToBack(true); } });
        }
    }
}
