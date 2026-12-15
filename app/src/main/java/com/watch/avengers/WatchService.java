package com.watch.avengers;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONTokener;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class WatchService extends Service {
    static final String CH_WATCH = "watch", CH_ALARM = "alarm";
    static final String ACT_START = "start", ACT_STOP = "stop",
            ACT_STOP_ALARM = "stop_alarm", ACT_TEST = "test";

    static final String[] AVAIL = {"book now", "buy ticket", "buy tickets", "book ticket", "book tickets",
            "select showtime", "select seat", "choose seat", "get ticket", "get tickets", "showtimes"};
    static final String[] NOT_YET = {"coming soon", "tickets not available", "not available yet", "stay tuned"};
    static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    static final String JS = "(function(){var t=document.body?document.body.innerText:'';"
            + "var l=[].map.call(document.querySelectorAll('a'),function(a){return a.href})"
            + ".filter(function(h){return /ticket|book|seat|showtime|checkout|cart/i.test(h)});"
            + "return t+'\\n'+l.join('\\n');})()";

    static volatile boolean running = false, ringing = false;
    static volatile String status = "Not running";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private MediaPlayer player;
    private String url;
    private long intervalMs;
    private boolean alertOnChange;
    private Set<String> baseline;
    private boolean prevNotYet;
    private String lastHash;
    private long lastResult;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACT_START : intent.getAction();
        if (action == null) action = ACT_START;
        createChannels();
        Notification n = watchNotification(running ? status : "Starting...");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
        switch (action) {
            case ACT_STOP:
                stopWatching();
                stopAlarm();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                break;
            case ACT_STOP_ALARM:
                stopAlarm();
                if (!running) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                }
                break;
            case ACT_TEST:
                alarm("TEST ALARM - sound works");
                break;
            default:
                startWatching();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopWatching();
        stopAlarm();
        super.onDestroy();
    }

    // ---------- watching ----------
    private void startWatching() {
        if (running) return;
        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        url = p.getString("url", MainActivity.DEFAULT_URL);
        intervalMs = Math.max(15, p.getInt("interval", 60)) * 1000L;
        alertOnChange = p.getBoolean("change", true);
        baseline = null;
        lastHash = null;
        prevNotYet = false;
        lastResult = System.currentTimeMillis();

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "avengers:watch");
        wakeLock.acquire();
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "avengers:wifi");
            wifiLock.acquire();
        } catch (Exception ignored) {
        }

        web = new WebView(getApplicationContext());
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setUserAgentString(UA);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String u) {
                handler.removeCallbacks(extract);
                handler.postDelayed(extract, 4000); // let the page's JS render
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    status = "Load error: " + e.getDescription();
                    refreshNotif();
                }
            }
        });
        running = true;
        status = "Starting...";
        handler.post(tick);
    }

    private void stopWatching() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        status = "Stopped";
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || web == null) return;
            if (System.currentTimeMillis() - lastResult > intervalMs * 3) {
                status = "No result from the site for a while - offline or blocked?";
                refreshNotif();
            }
            try {
                web.stopLoading();
                web.loadUrl(url);
            } catch (Exception e) {
                status = "Load error: " + e.getMessage();
            }
            handler.postDelayed(this, intervalMs);
        }
    };

    private final Runnable extract = new Runnable() {
        @Override
        public void run() {
            if (web != null) {
                web.evaluateJavascript(JS, new android.webkit.ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String v) {
                        analyze(v);
                    }
                });
            }
        }
    };

    private void analyze(String raw) {
        String text = "";
        try {
            Object o = new JSONTokener(raw).nextValue();
            if (o instanceof String) text = (String) o;
        } catch (Exception ignored) {
        }
        if (text.trim().isEmpty()) return;
        String low = text.toLowerCase(Locale.ROOT);
        Set<String> hits = new HashSet<>();
        for (String w : AVAIL) if (low.contains(w)) hits.add(w);
        boolean notYet = false;
        for (String w : NOT_YET) if (low.contains(w)) notYet = true;
        String hash = Integer.toHexString(low.replaceAll("\\s+", " ").hashCode());
        lastResult = System.currentTimeMillis();
        String now = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());

        if (baseline == null) {
            status = "Baseline set at " + now + ". Already on page: " + (hits.isEmpty() ? "nothing" : hits);
        } else {
            Set<String> added = new HashSet<>(hits);
            added.removeAll(baseline);
            if (!added.isEmpty()) {
                alarm("New ticket wording: " + added);
            } else if (prevNotYet && !notYet) {
                alarm("'Coming soon' text is gone!");
            } else if (alertOnChange && !hash.equals(lastHash)) {
                alarm("Page content changed - check now!");
            } else {
                status = "Last check " + now + " - no change";
            }
        }
        baseline = hits;
        prevNotYet = notYet;
        lastHash = hash;
        refreshNotif();
    }

    // ---------- alarm ----------
    private void alarm(String reason) {
        if (ringing) return;
        ringing = true;
        status = "ALARM: " + reason;

        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
        try {
            Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            player.setDataSource(this, u);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            status = "ALARM (sound failed: " + e.getMessage() + "): " + reason;
        }
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 800, 400}, 0));

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, WatchService.class).setAction(ACT_STOP_ALARM),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH_ALARM)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("TICKETS LIVE?")
                .setContentText(reason)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setFullScreenIntent(open, true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_delete), "STOP", stop).build())
                .build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(2, n);
    }

    private void stopAlarm() {
        ringing = false;
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null) v.cancel();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(2);
        if (running) status = "Alarm stopped - still watching";
    }

    // ---------- notifications ----------
    private void createChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH_WATCH, "Watching", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel a = new NotificationChannel(CH_ALARM, "Ticket alarm", NotificationManager.IMPORTANCE_HIGH);
        a.setSound(null, null);
        a.enableVibration(false);
        nm.createNotificationChannel(a);
    }

    private Notification watchNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CH_WATCH)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("Watching for Avengers tickets")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
    }

    private void refreshNotif() {
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, watchNotification(status));
    }
}
