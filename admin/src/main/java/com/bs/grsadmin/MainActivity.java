package com.bs.grsadmin;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.util.Base64;
import org.json.JSONArray;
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

    private static final String REPO = "https://api.github.com/repos/homme997/GRS";
    private String sha = "";
    private JSONObject cfg = null;
    private long serverNow = 0;

    private android.content.SharedPreferences prefs() { return getSharedPreferences("adm", MODE_PRIVATE); }
    private String tok() { return prefs().getString("tok", ""); }
    private void js(String code) { runOnUiThread(() -> web.evaluateJavascript(code, null)); }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    // GitHub API 호출. 실패하면 상태코드를 담아 예외
    private String api(String method, String url, String body, String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000); c.setUseCaches(false);
        c.setRequestMethod(method);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        }
        int rc = c.getResponseCode();
        long d = c.getHeaderFieldDate("Date", 0); if (d > 0) serverNow = d;
        String r = readAll(rc < 400 ? c.getInputStream() : c.getErrorStream());
        if (rc >= 400) throw new Exception("http" + rc);
        return r;
    }

    private byte[] key() { return Base64.decode(BuildConfig.GRS_KEY, Base64.DEFAULT); }

    private JSONObject decrypt(String b64) throws Exception {
        byte[] raw = Base64.decode(b64.trim(), Base64.DEFAULT);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(), "AES"), new GCMParameterSpec(128, raw, 0, 12));
        return new JSONObject(new String(ci.doFinal(raw, 12, raw.length - 12), StandardCharsets.UTF_8));
    }

    private String encrypt(JSONObject o) throws Exception {
        byte[] n = new byte[12]; new java.security.SecureRandom().nextBytes(n);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(), "AES"), new GCMParameterSpec(128, n));
        byte[] ct = ci.doFinal(o.toString().getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[12 + ct.length];
        System.arraycopy(n, 0, all, 0, 12); System.arraycopy(ct, 0, all, 12, ct.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    // 저장소의 설정 파일을 받아 풀어 둠
    private void pullConfig(String token) throws Exception {
        JSONObject f = new JSONObject(api("GET", REPO + "/contents/config.enc?ref=main&t=" + System.currentTimeMillis(), null, token));
        sha = f.getString("sha");
        String b64 = new String(Base64.decode(f.getString("content"), Base64.DEFAULT), StandardCharsets.UTF_8);
        cfg = decrypt(b64);
        if (cfg.optJSONObject("allow") == null) cfg.put("allow", new JSONObject());
    }

    // 바꾼 설정을 암호화해서 저장소에 올림 (앱 다시 빌드 안 함)
    private void pushConfig(String token, String msg) throws Exception {
        String enc = encrypt(cfg);
        JSONObject b = new JSONObject();
        b.put("message", msg + " [skip ci]");
        b.put("content", Base64.encodeToString(enc.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        b.put("sha", sha); b.put("branch", "main");
        JSONObject r = new JSONObject(api("PUT", REPO + "/contents/config.enc", b.toString(), token));
        sha = r.getJSONObject("content").getString("sha");
    }

    private static String today(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Seoul"));
        return f.format(new java.util.Date(ms > 0 ? ms : System.currentTimeMillis()));
    }

    // 화면에 넘길 목록: 신청함과 사용 중
    private void sendData(String token) throws Exception {
        JSONArray reqs = new JSONArray();
        JSONArray is = new JSONArray(api("GET", REPO + "/issues?state=open&per_page=100&t=" + System.currentTimeMillis(), null, token));
        for (int i = 0; i < is.length(); i++) {
            JSONObject it = is.getJSONObject(i);
            if (!it.optString("title").startsWith("사용신청 ") || it.has("pull_request")) continue;
            JSONObject info;
            try { info = new JSONObject(it.optString("body", "{}")); } catch (Exception e) { info = new JSONObject(); }
            JSONObject r = new JSONObject();
            r.put("no", it.getInt("number"));
            r.put("code", info.optString("code", it.optString("title").substring(5)));
            r.put("name", info.optString("name", ""));
            r.put("model", info.optString("model", ""));
            r.put("at", it.optString("created_at"));
            reqs.put(r);
        }
        JSONArray users = new JSONArray();
        JSONObject allow = cfg.getJSONObject("allow");
        JSONArray names = allow.names();
        for (int i = 0; names != null && i < names.length(); i++) {
            String code = names.getString(i);
            Object v = allow.get(code);
            JSONObject u = new JSONObject();
            u.put("code", code);
            if (v instanceof JSONObject) {
                u.put("name", ((JSONObject) v).optString("name"));
                u.put("until", ((JSONObject) v).optString("until"));
            } else { u.put("name", String.valueOf(v)); u.put("until", ""); }
            users.put(u);
        }
        JSONObject d = new JSONObject();
        d.put("reqs", reqs); d.put("users", users); d.put("today", today(serverNow));
        JSONObject n = cfg.optJSONObject("notice");
        d.put("notice", n == null ? new JSONObject().put("id", 0).put("title", "").put("body", "") : n);
        js("onData(" + d.toString() + ")");
    }

    private void fail(Exception e) {
        String m = String.valueOf(e.getMessage());
        if (m.equals("http401") || m.equals("http403") || m.equals("http404")) js("onFail('tok')");
        else js("onFail('net')");
    }

    private void closeIssue(String token, int no, String note) throws Exception {
        JSONObject c = new JSONObject(); c.put("body", note);
        api("POST", REPO + "/issues/" + no + "/comments", c.toString(), token);
        JSONObject b = new JSONObject(); b.put("state", "closed");
        api("PATCH", REPO + "/issues/" + no, b.toString(), token);
    }

    private void run(Runnable r) { new Thread(r).start(); }

    public class Bridge {
        @JavascriptInterface
        public boolean hasToken() { return tok().length() > 0; }

        @JavascriptInterface
        public void setDark(boolean d) {
            dark = d;
            runOnUiThread(MainActivity.this::applyBars);
        }

        @JavascriptInterface
        public boolean sysDark() {
            return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }

        // 처음 한 번: 관리 토큰을 확인해 이 폰에 저장하고, 신청 토큰은 설정 파일 안에 넣음
        @JavascriptInterface
        public void register(String adminTok, String reqTok) {
            run(() -> {
                try {
                    String a = adminTok.trim(), q = reqTok.trim();
                    pullConfig(a);
                    if (q.length() > 0) { cfg.put("req", q); pushConfig(a, "신청 토큰 등록"); }
                    prefs().edit().putString("tok", a).apply();
                    sendData(a);
                } catch (Exception e) { fail(e); }
            });
        }

        @JavascriptInterface
        public void refresh() {
            run(() -> { try { String t = tok(); pullConfig(t); sendData(t); } catch (Exception e) { fail(e); } });
        }

        // 허락: 기간(마지막 날, 비우면 무기한)을 넣어 목록에 추가하고 신청을 닫음
        @JavascriptInterface
        public void approve(int no, String code, String name, String until) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    JSONObject u = new JSONObject(); u.put("name", name); u.put("until", until);
                    cfg.getJSONObject("allow").put(code, u);
                    pushConfig(t, "사용 허락 " + code);
                    if (no > 0) closeIssue(t, no, "허락");
                    sendData(t); js("onDone('허락했습니다')");
                } catch (Exception e) { fail(e); }
            });
        }

        @JavascriptInterface
        public void reject(int no) {
            run(() -> {
                try { String t = tok(); closeIssue(t, no, "거절"); pullConfig(t); sendData(t); js("onDone('거절했습니다')"); }
                catch (Exception e) { fail(e); }
            });
        }

        @JavascriptInterface
        public void setUser(String code, String name, String until) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    JSONObject u = new JSONObject(); u.put("name", name); u.put("until", until);
                    cfg.getJSONObject("allow").put(code, u);
                    pushConfig(t, "사용자 변경 " + code);
                    sendData(t); js("onDone('바꿨습니다')");
                } catch (Exception e) { fail(e); }
            });
        }

        // 공지: 번호를 하나 올려서 모든 폰에 한 번씩 뜨게 함. 내용이 비면 공지 내림
        @JavascriptInterface
        public void setNotice(String title, String body) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    JSONObject old = cfg.optJSONObject("notice");
                    int id = old == null ? 0 : old.optInt("id", 0);
                    int last = old == null ? 0 : old.optInt("last", id);
                    JSONObject n = new JSONObject();
                    boolean off = title.trim().isEmpty() && body.trim().isEmpty();
                    if (off) { n.put("id", 0); n.put("last", Math.max(last, id)); n.put("title", ""); n.put("body", ""); }
                    else { int nid = Math.max(last, id) + 1; n.put("id", nid); n.put("last", nid); n.put("title", title.trim()); n.put("body", body.trim()); }
                    cfg.put("notice", n);
                    pushConfig(t, off ? "공지 내림" : "공지 띄움");
                    sendData(t); js("onDone('" + (off ? "공지를 내렸습니다" : "공지를 띄웠습니다") + "')");
                } catch (Exception e) { fail(e); }
            });
        }

        @JavascriptInterface
        public void remove(String code) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    cfg.getJSONObject("allow").remove(code);
                    pushConfig(t, "사용 해제 " + code);
                    sendData(t); js("onDone('해제했습니다')");
                } catch (Exception e) { fail(e); }
            });
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("(function(){var o=document.querySelector('.dim.on');if(o){o.classList.remove('on');return 1}return 0})()",
                r -> { if (!"1".equals(r)) MainActivity.super.onBackPressed(); });
    }
}
