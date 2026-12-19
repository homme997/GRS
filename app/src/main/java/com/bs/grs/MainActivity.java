package com.bs.grs;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.util.Base64;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.LinearLayout;

public class MainActivity extends Activity {
    private static final int RED = Color.parseColor("#C8102E");
    private static final int CARD_LIGHT = Color.parseColor("#FFFFFF");
    private static final int CARD_DARK = Color.parseColor("#1F1C1C");

    private View topPad, bottomPad;
    private WebView web;
    private boolean dark = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        topPad = new View(this);
        topPad.setBackgroundColor(RED);
        web = new WebView(this);
        bottomPad = new View(this);
        bottomPad.setBackgroundColor(CARD_LIGHT);

        root.addView(topPad, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(bottomPad, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        setContentView(root);

        // 상태바, 내비게이션바, 키보드 높이만큼 위아래 여백을 직접 잡아서 화면이 가려지지 않게 함
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = in.getInsets(WindowInsets.Type.ime());
                top = sys.top;
                bottom = Math.max(sys.bottom, ime.bottom);
            } else {
                top = in.getSystemWindowInsetTop();
                bottom = in.getSystemWindowInsetBottom();
            }
            setH(topPad, top);
            setH(bottomPad, bottom);
            return in;
        });
        if (Build.VERSION.SDK_INT < 30) {
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setTextZoom(100);
        web.setBackgroundColor(Color.TRANSPARENT);
        web.addJavascriptInterface(new Bridge(), "Bridge");
        web.loadUrl("file:///android_asset/index.html");
        applyBars();
    }

    private void setH(View v, int h) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp.height != h) { lp.height = h; v.setLayoutParams(lp); }
    }

    private void applyBars() {
        bottomPad.setBackgroundColor(dark ? CARD_DARK : CARD_LIGHT);
        getWindow().getDecorView().setBackgroundColor(dark ? CARD_DARK : CARD_LIGHT);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                // 상태바는 빨간 머리 위라 항상 흰 글씨, 내비게이션바는 밝은 화면일 때 어두운 아이콘
                int light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(dark ? 0 : light,
                        light | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        }
    }

    private static final String CFG_URL = "https://raw.githubusercontent.com/homme997/GRS/main/config.enc";
    private static final String APK_URL = "https://github.com/homme997/GRS/releases/download/apk/GRS.apk";

    // 기기번호: ANDROID_ID 를 해시해서 8자리로
    private String deviceCode() {
        try {
            String id = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
            byte[] h = MessageDigest.getInstance("SHA-256").digest(("grs:" + id).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 4; i++) b.append(String.format("%02X", h[i]));
            return b.substring(0, 4) + "-" + b.substring(4, 8);
        } catch (Exception e) { return "0000-0000"; }
    }

    private void js(String code) { runOnUiThread(() -> web.evaluateJavascript(code, null)); }

    private static final String API = "https://api.github.com/repos/homme997/GRS/issues";
    private String reqTok = "";

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    // 서버 시간 기준 오늘 날짜 (폰 날짜를 바꿔도 소용없게)
    private static String today(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Seoul"));
        return f.format(new java.util.Date(ms > 0 ? ms : System.currentTimeMillis()));
    }

    // 이 기기로 올린 신청이 아직 처리 전인지
    private boolean pending(String code) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(API + "?state=open&per_page=100&t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setUseCaches(false);
            if (reqTok.length() > 0) c.setRequestProperty("Authorization", "Bearer " + reqTok);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            if (c.getResponseCode() != 200) return false;
            org.json.JSONArray a = new org.json.JSONArray(readAll(c.getInputStream()));
            for (int i = 0; i < a.length(); i++)
                if (("사용신청 " + code).equals(a.getJSONObject(i).optString("title"))) return true;
        } catch (Exception e) { }
        return false;
    }

    // 켤 때마다 설정(단가, 허락 목록, 최신 버전)을 받아 확인. 인터넷이 안 되면 사용 불가
    private void loadConfig() {
        new Thread(() -> {
            String code = deviceCode();
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(CFG_URL + "?t=" + System.currentTimeMillis()).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setUseCaches(false);
                c.setRequestProperty("Cache-Control", "no-cache");
                if (c.getResponseCode() != 200) throw new Exception("http");
                long now = c.getHeaderFieldDate("Date", 0);
                byte[] raw = Base64.decode(readAll(c.getInputStream()).trim(), Base64.DEFAULT);
                byte[] key = Base64.decode(BuildConfig.GRS_KEY, Base64.DEFAULT);
                Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
                ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, raw, 0, 12));
                String json = new String(ci.doFinal(raw, 12, raw.length - 12), StandardCharsets.UTF_8);
                JSONObject cfg = new JSONObject(json);
                reqTok = cfg.optString("req", "");
                JSONObject allow = cfg.optJSONObject("allow");
                String state = "deny";
                if (cfg.optBoolean("allowAll", false)) state = "ok";
                else if (allow != null && allow.has(code)) {
                    JSONObject e = allow.optJSONObject(code);
                    String until = e == null ? "" : e.optString("until", "");
                    state = (until.length() == 0 || today(now).compareTo(until) <= 0) ? "ok" : "exp";
                }
                if (!state.equals("ok")) {
                    boolean p = pending(code);
                    js("onLock('" + state + "'," + JSONObject.quote(code) + "," + p + ")");
                    return;
                }
                int latest = cfg.getJSONObject("ver").optInt("app", 0);
                cfg.put("appNew", latest > BuildConfig.VERSION_CODE);
                cfg.remove("allow"); cfg.remove("req");
                js("onConfig(" + cfg.toString() + ")");
            } catch (Exception e) {
                js("onLock('net','',false)");
            }
        }).start();
    }

    // 사용 신청을 저장소 신청함(Issues)에 올림
    private void sendRequest(String name) {
        new Thread(() -> {
            boolean ok = false;
            try {
                String code = deviceCode();
                JSONObject body = new JSONObject();
                body.put("title", "사용신청 " + code);
                JSONObject info = new JSONObject();
                info.put("name", name); info.put("code", code); info.put("model", Build.MODEL);
                body.put("body", info.toString());
                HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setRequestMethod("POST"); c.setDoOutput(true);
                c.setRequestProperty("Authorization", "Bearer " + reqTok);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
                ok = c.getResponseCode() == 201;
            } catch (Exception e) { }
            js("onReq(" + ok + ")");
        }).start();
    }

    public class Bridge {
        @JavascriptInterface
        public void load() { loadConfig(); }

        @JavascriptInterface
        public void request(String name) { sendRequest(name); }

        @JavascriptInterface
        public void openUpdate() {
            runOnUiThread(() -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL))));
        }

        @JavascriptInterface
        public void setDark(boolean d) {
            dark = d;
            runOnUiThread(MainActivity.this::applyBars);
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(function(){var o=document.querySelector('.dim.on');if(o){o.classList.remove('on');return 1}return 0})()",
                r -> { if (!"1".equals(r)) MainActivity.super.onBackPressed(); });
    }
}
