package com.bs.grsadmin;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;

// 새 사용 신청 알림: 15분쯤마다 GitHub 이슈를 보고 처음 보는 '사용신청' 이 있으면 알림
public class ReqJob extends JobService {
    private static final int ID = 701;
    private static final String CH = "req";

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == ID) return;
        JobInfo.Builder b = new JobInfo.Builder(ID, new ComponentName(c, ReqJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(15 * 60 * 1000L)
                .setPersisted(true);
        js.schedule(b.build());
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { check(getApplicationContext()); } catch (Exception ignore) { }
            jobFinished(p, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    static void check(Context c) throws Exception {
        SharedPreferences pr = c.getSharedPreferences("adm", Context.MODE_PRIVATE);
        String tok = pr.getString("tok", "");
        if (tok.isEmpty()) return;
        HttpURLConnection h = (HttpURLConnection) new URL("https://api.github.com/repos/homme997/GRS/issues?state=open&per_page=100&t="
                + System.currentTimeMillis()).openConnection();
        h.setConnectTimeout(10000); h.setReadTimeout(15000); h.setUseCaches(false);
        h.setRequestProperty("Authorization", "Bearer " + tok);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        if (h.getResponseCode() != 200) return;
        JSONArray is = new JSONArray(readAll(h.getInputStream()));
        HashSet<String> seen = new HashSet<>(java.util.Arrays.asList(pr.getString("seenReq", "").split(",")));
        HashSet<String> now = new HashSet<>();
        int fresh = 0;
        String first = "";
        for (int i = 0; i < is.length(); i++) {
            JSONObject it = is.getJSONObject(i);
            String ti = it.optString("title");
            if (it.has("pull_request") || !ti.startsWith("사용신청 ")) continue;
            String no = String.valueOf(it.optInt("number"));
            now.add(no);
            if (seen.contains(no)) continue;
            fresh++;
            if (first.isEmpty()) {
                String nm = "";
                try { nm = new JSONObject(it.optString("body", "{}")).optString("name", ""); } catch (Exception ignore) { }
                String app = ti.startsWith("사용신청 SDH ") ? "구조물도 도우미" : ti.startsWith("사용신청 CDS ") ? "청도 소하천" : "개략공사비";
                first = app + " " + (nm.isEmpty() ? "이름 없음" : nm);
            }
        }
        pr.edit().putString("seenReq", android.text.TextUtils.join(",", now)).apply();
        if (fresh > 0) notify(c, fresh == 1 ? first : first + " 외 " + (fresh - 1) + "건");
    }

    private static void notify(Context c, String text) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(new NotificationChannel(CH, "사용 신청", NotificationManager.IMPORTANCE_HIGH));
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("새 사용 신청")
                .setContentText(text)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try { nm.notify(1, n); } catch (SecurityException ignore) { }
    }
}
