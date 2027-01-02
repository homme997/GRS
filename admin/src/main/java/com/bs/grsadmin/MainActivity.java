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
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        ReqJob.schedule(this);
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
    // 어느 프로그램을 관리 중인지: grs = 개략공사비, sdh = 구조물도 도우미, cds = 청도 소하천조회
    private volatile String prod = "grs";
    private boolean sdh() { return "sdh".equals(prod); }
    private boolean cds() { return "cds".equals(prod); }
    private boolean sub() { return sdh() || cds(); }
    private String cfgPath() { return sub() ? prod + "/config.enc" : "config.enc"; }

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

    private byte[] grsKey() { return Base64.decode(BuildConfig.GRS_KEY, Base64.DEFAULT); }

    // 프로그램별 열쇠 = HMAC-SHA256(개략공사비 열쇠, 이름표) → 프로그램에는 이 열쇠만 들어감
    private byte[] subKey(String label) {
        try {
            javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(grsKey(), "HmacSHA256"));
            return m.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private byte[] sdhKey() { return subKey("SDH-config-v1"); }

    private byte[] key() { return sdh() ? sdhKey() : cds() ? subKey("CDS-config-v1") : grsKey(); }

    // 청도 소하천조회: 도면 열쇠를 신청한 폰의 공개키로 잠금 (그 폰에서만 풀림)
    private String wrapData(String pk) throws Exception {
        java.security.PublicKey pub = java.security.KeyFactory.getInstance("RSA")
                .generatePublic(new java.security.spec.X509EncodedKeySpec(Base64.decode(pk, Base64.DEFAULT)));
        Cipher ci = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
        ci.init(Cipher.ENCRYPT_MODE, pub);
        return Base64.encodeToString(ci.doFinal(subKey("CDS-data-v1")), Base64.NO_WRAP);
    }

    private JSONObject decrypt(String b64) throws Exception { return decrypt(b64, key()); }

    private JSONObject decrypt(String b64, byte[] k) throws Exception {
        byte[] raw = Base64.decode(b64.trim(), Base64.DEFAULT);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new GCMParameterSpec(128, raw, 0, 12));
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
    private JSONObject readCfg(String path, String token, byte[] k, String[] shaOut) throws Exception {
        JSONObject f = new JSONObject(api("GET", REPO + "/contents/" + path + "?ref=main&t=" + System.currentTimeMillis(), null, token));
        if (shaOut != null) shaOut[0] = f.getString("sha");
        String b64 = new String(Base64.decode(f.getString("content"), Base64.DEFAULT), StandardCharsets.UTF_8);
        return decrypt(b64, k);
    }

    private void pullConfig(String token) throws Exception {
        String[] so = {""};
        try {
            cfg = readCfg(cfgPath(), token, key(), so);
            sha = so[0];
        } catch (Exception e) {
            // 그 프로그램 설정이 아직 없으면 새로 만듦 (관리 토큰이 맞는지는 개략공사비 설정으로 확인)
            if (!sub() || !"http404".equals(e.getMessage())) throw e;
            cfg = new JSONObject(); sha = "";
            cfg.put("ver", 1); cfg.put("allow", new JSONObject());
            cfg.put("notice", new JSONObject().put("id", 0).put("title", "").put("body", ""));
        }
        if (cfg.optJSONObject("allow") == null) cfg.put("allow", new JSONObject());
        // 프로그램이 신청·사용 중 신호를 보낼 때 쓰는 신청 토큰은 개략공사비 설정과 같은 것을 씀
        if (sub() && cfg.optString("req", "").isEmpty()) {
            JSONObject g = readCfg("config.enc", token, grsKey(), null);
            if (!g.optString("req", "").isEmpty()) {
                cfg.put("req", g.getString("req"));
                pushConfig(token, cds() ? "청도 소하천조회 설정" : "구조물도 도우미 설정");
            }
        }
    }

    // 바꾼 설정을 암호화해서 저장소에 올림 (앱 다시 빌드 안 함)
    private void pushConfig(String token, String msg) throws Exception {
        String enc = encrypt(cfg);
        JSONObject b = new JSONObject();
        b.put("message", msg + " [skip ci]");
        b.put("content", Base64.encodeToString(enc.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        if (!sha.isEmpty()) b.put("sha", sha);
        b.put("branch", "main");
        JSONObject r = new JSONObject(api("PUT", REPO + "/contents/" + cfgPath(), b.toString(), token));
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
        JSONObject live = new JSONObject();
        int nG = 0, nS = 0, nC = 0;
        String pre = sdh() ? "사용신청 SDH " : cds() ? "사용신청 CDS " : "사용신청 ";
        JSONArray is = new JSONArray(api("GET", REPO + "/issues?state=open&per_page=100&t=" + System.currentTimeMillis(), null, token));
        for (int i = 0; i < is.length(); i++) {
            JSONObject it = is.getJSONObject(i);
            String ti = it.optString("title");
            if (it.has("pull_request")) continue;
            boolean isSdh = ti.startsWith("사용신청 SDH "), isCds = ti.startsWith("사용신청 CDS ");
            boolean isReq = ti.startsWith("사용신청 ");
            if (ti.startsWith("상태 SDH ")) {
                // 구조물도 도우미 사용 중 신호: 내용은 암호화 (버전, 켜짐 여부), 시각은 GitHub 의 수정 시각
                if (!sdh()) continue;
                try {
                    String body = it.optString("body", "");
                    JSONObject h = decrypt(body.substring(body.indexOf(':') + 1), sdhKey());
                    long at = isoMs(it.optString("updated_at"));
                    String c = h.optString("code", ti.substring(7));
                    JSONObject old = live.optJSONObject(c);
                    if (old == null || old.optLong("ms") < at)
                        live.put(c, new JSONObject().put("on", h.optBoolean("on")).put("ver", h.optString("ver")).put("ms", at));
                } catch (Exception ignore) { }
                continue;
            }
            if (!isReq) continue;
            if (isSdh) nS++; else if (isCds) nC++; else nG++;
            if (isSdh != sdh() || isCds != cds()) continue;
            JSONObject info;
            try { info = new JSONObject(it.optString("body", "{}")); } catch (Exception e) { info = new JSONObject(); }
            JSONObject r = new JSONObject();
            r.put("no", it.getInt("number"));
            r.put("code", info.optString("code", ti.substring(pre.length())));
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
                u.put("off", ((JSONObject) v).optString("off"));
            } else { u.put("name", String.valueOf(v)); u.put("until", ""); }
            JSONObject h = live.optJSONObject(code);
            if (h != null) {
                long now = serverNow > 0 ? serverNow : System.currentTimeMillis();
                u.put("live", h.optBoolean("on") && now - h.optLong("ms") < 11 * 60 * 1000);
                u.put("seen", seen(h.optLong("ms")));
                u.put("ver", h.optString("ver"));
            }
            users.put(u);
        }
        JSONObject d = new JSONObject();
        d.put("prod", prod); d.put("cnt", new JSONObject().put("grs", nG).put("sdh", nS).put("cds", nC));
        d.put("reqs", reqs); d.put("users", users); d.put("today", today(serverNow));
        JSONObject n = cfg.optJSONObject("notice");
        d.put("notice", n == null ? new JSONObject().put("id", 0).put("title", "").put("body", "") : n);
        if (sdh()) {
            JSONObject rel = cfg.optJSONObject("release");
            d.put("release", rel == null ? new JSONObject() : rel);
            try { d.put("vers", versions(token)); } catch (Exception e) { d.put("vers", new JSONArray()); }
        }
        js("onData(" + d.toString() + ")");
    }

    // 구조물도 도우미 배포 파일 (GitHub Releases 'sdh' 의 manifest-버전.json) → 버전 · 날짜 · 바뀐 내용, 새 버전 먼저
    private final java.util.HashMap<Long, JSONObject> manCache = new java.util.HashMap<>();

    private JSONArray versions(String token) throws Exception {
        JSONObject rel = new JSONObject(api("GET", REPO + "/releases/tags/sdh?t=" + System.currentTimeMillis(), null, token));
        JSONArray as = rel.optJSONArray("assets");
        java.util.ArrayList<JSONObject> list = new java.util.ArrayList<>();
        for (int i = 0; as != null && i < as.length(); i++) {
            JSONObject a = as.getJSONObject(i);
            String nm = a.optString("name");
            if (!nm.matches("manifest-[0-9.]+\\.json")) continue;
            long id = a.optLong("id");
            JSONObject m = manCache.get(id);
            if (m == null) {
                try { m = new JSONObject(get(a.optString("browser_download_url"))); manCache.put(id, m); }
                catch (Exception e) { continue; }
            }
            JSONObject v = new JSONObject();
            v.put("ver", m.optString("ver", nm.substring(9, nm.length() - 5)));
            v.put("date", m.optString("date"));
            v.put("notes", m.optJSONArray("notes") == null ? new JSONArray() : m.optJSONArray("notes"));
            list.add(v);
        }
        java.util.Collections.sort(list, (x, y) -> cmpVer(y.optString("ver"), x.optString("ver")));
        JSONArray out = new JSONArray();
        for (JSONObject v : list) out.put(v);
        return out;
    }

    private static int cmpVer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? parse(x[i]) : 0, q = i < y.length ? parse(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static int parse(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    // 공개 파일 받기 (인증 없이, 다른 주소로 넘겨주면 따라감)
    private static String get(String url) throws Exception {
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(15000); c.setInstanceFollowRedirects(false);
            int rc = c.getResponseCode();
            if (rc >= 300 && rc < 400 && c.getHeaderField("Location") != null) { url = c.getHeaderField("Location"); continue; }
            if (rc >= 400) throw new Exception("http" + rc);
            return readAll(c.getInputStream());
        }
        throw new Exception("redirect");
    }

    private static long isoMs(String iso) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f.parse(iso).getTime();
        } catch (Exception e) { return 0; }
    }

    // 마지막 사용 시각 (한국 시각)
    private static String seen(long ms) {
        if (ms <= 0) return "";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Seoul"));
        return f.format(new java.util.Date(ms));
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
                    prod = "grs";
                    pullConfig(a);
                    if (q.length() > 0) { cfg.put("req", q); pushConfig(a, "신청 토큰 등록"); }
                    prefs().edit().putString("tok", a).apply();
                    sendData(a);
                } catch (Exception e) { fail(e); }
            });
        }

        // 관리할 프로그램 바꾸기 (개략공사비, 구조물도 도우미, 청도 소하천) → 그 프로그램 목록을 새로 받음
        @JavascriptInterface
        public void setProd(String p) {
            run(() -> {
                synchronized (MainActivity.this) {
                    prod = "sdh".equals(p) || "cds".equals(p) ? p : "grs";
                    try { String t = tok(); pullConfig(t); sendData(t); } catch (Exception e) { fail(e); }
                }
            });
        }

        @JavascriptInterface
        public void refresh() {
            run(() -> { try { String t = tok(); pullConfig(t); sendData(t); } catch (Exception e) { fail(e); } });
        }

        // 승인: 기간(마지막 날, 비우면 무기한)을 넣어 목록에 추가하고 신청을 닫음
        @JavascriptInterface
        public void approve(int no, String code, String name, String until) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    JSONObject u = new JSONObject(); u.put("name", name); u.put("until", until);
                    if (cds()) {
                        JSONObject is = new JSONObject(api("GET", REPO + "/issues/" + no, null, t));
                        u.put("k", wrapData(new JSONObject(is.optString("body", "{}")).getString("pk")));
                    }
                    cfg.getJSONObject("allow").put(code, u);
                    pushConfig(t, "사용 승인 " + code);
                    if (no > 0) closeIssue(t, no, "승인");
                    sendData(t); js("onDone('승인했습니다')");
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
                    JSONObject u = cfg.getJSONObject("allow").optJSONObject(code);
                    if (u == null) u = new JSONObject();
                    u.put("name", name); u.put("until", until);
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

        // 배포: 사용자 PC 가 이 버전으로 업데이트 (옛 버전이면 되돌리기). 필수면 묻지 않고 바로
        @JavascriptInterface
        public void deploy(String ver, boolean required, String notes) {
            run(() -> {
                try {
                    String t = tok(); pullConfig(t);
                    JSONObject old = cfg.optJSONObject("release");
                    String oldVer = old == null ? "" : old.optString("ver");
                    String min = old == null ? "" : old.optString("min");
                    if (required) min = ver;
                    else if (!min.isEmpty() && cmpVer(min, ver) > 0) min = "";
                    JSONObject r = new JSONObject();
                    r.put("ver", ver); r.put("min", min); r.put("at", today(serverNow));
                    r.put("notes", new JSONArray(notes == null || notes.isEmpty() ? "[]" : notes));
                    cfg.put("release", r);
                    boolean back = !oldVer.isEmpty() && cmpVer(ver, oldVer) < 0;
                    pushConfig(t, (back ? "되돌리기 V" : "배포 V") + ver);
                    sendData(t); js("onDone('" + (back ? "V" + ver + "로 되돌렸습니다" : "V" + ver + " 배포했습니다") + "')");
                } catch (Exception e) { fail(e); }
            });
        }

        // 인터넷 없이 쓰는 사용 코드 발급: PC 번호 · 이름 · 마지막 날 → 서명한 코드. 사용자 목록에도 넣고 코드를 같이 적어 둠
        @JavascriptInterface
        public void issueOff(String pc, String name, String until) {
            run(() -> {
                try {
                    String h = pc.toUpperCase().replaceAll("[^0-9A-F]", "");
                    if (h.length() != 16) { js("onCodeFail('PC 번호는 16자리입니다')"); return; }
                    String code = h.substring(0, 4) + "-" + h.substring(4, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12);
                    String off = Ed25519.offlineCode(subKey("SDH-offline-sign-v1"), code, until);
                    String t = tok(); pullConfig(t);
                    JSONObject u = cfg.getJSONObject("allow").optJSONObject(code);
                    if (u == null) u = new JSONObject();
                    u.put("name", name); u.put("until", until); u.put("off", off);
                    cfg.getJSONObject("allow").put(code, u);
                    pushConfig(t, "사용 코드 " + code);
                    sendData(t); js("onCode(" + JSONObject.quote(off) + ")");
                } catch (Exception e) { fail(e); }
            });
        }

        @JavascriptInterface
        public void copy(String text) {
            runOnUiThread(() -> {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("사용 코드", text));
                if (Build.VERSION.SDK_INT < 33) js("onDone('복사했습니다')");
            });
        }

        @JavascriptInterface
        public void share(String text) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(i, "사용 코드 보내기"));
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
