package com.demigod.watchbuddy;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DEMI-GOD Desk Buddy — 100% Native Zero-WebView Wear OS AMOLED Companion for Galaxy Watch 4.
 * Runs ice-cold directly on Android Canvas/Bitmap (Wear OS does not ship Android System WebView!),
 * syncing live with DEMI-GOD homelab (/api/watch_buddy + 250ms /api/buddy/typing),
 * real Watch 4 notifications (BuddyNotificationService), haptics, brightness, mic, TTS, and IMU shake!
 */
public class MainActivity extends Activity
        implements SensorEventListener, BuddyNotificationService.Listener, BuddyView.Actions {

    private static final String BASE_PRIMARY = "http://YOUR_PC_IP:7000";
    private static final String BASE_FALLBACK = "http://YOUR_TAILSCALE_IP:7000";
    private static final int REQ_MIC = 101;
    private static final int SAMPLE_RATE = 16000;

    private BuddyView buddyView;
    private Vibrator vibrator;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SensorManager sensorManager;
    private Sensor accelSensor;
    private Sensor gravitySensor;
    private long lastShakeAt = 0;
    private float gravX = 0f, gravY = 9.8f, gravZ = 0f;
    private boolean gravInit = false;
    private int currentOrientDeg = 0;
    private int pendingOrientDeg = 0;
    private long pendingOrientSince = 0;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger netGen = new AtomicInteger(0);
    private volatile boolean running = false;
    private volatile boolean isCharging = false;
    private volatile int batteryPct = 100;
    private volatile boolean pcKeepAwake = true;
    private volatile boolean pcSleeping = false;
    private volatile boolean pcTyping = false;
    private volatile boolean isRecording = false;
    private volatile String activeBase = BASE_PRIMARY;
    private Thread pollThread;
    private Thread typingThread;
    private int lastEventId = 0;
    private int lastPcNotifId = -1;
    private float lastBright = -1f;

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updatePowerState(intent);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Pure #000000 AMOLED; ONLY keep screen on while actively docked/charging!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        updatePowerState(registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));

        buddyView = new BuddyView(this, this);
        setContentView(buddyView);
        hideSystemBars();

        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        }

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(Locale.US);
                tts.setSpeechRate(1.06f);
                ttsReady = true;
            }
        });

        BuddyNotificationService.setListener(this);

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
    }

    private void hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        }
    }

    private void applyKeepScreenOn() {
        // Stay awake ONLY when you're actively at DEMI-GOD (and battery is healthy or charging).
        // Lets the Watch coast 80%->30% on the smart-plug dock while you work, and sleep 100% off when AFK/night!
        boolean stayAwake = pcKeepAwake && (isCharging || batteryPct > 20);
        if (stayAwake) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void updatePowerState(Intent st) {
        if (st == null) return;
        boolean charging = st.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        int level = st.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = st.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = (level >= 0 && scale > 0) ? (level * 100 / scale) : 100;
        isCharging = charging;
        batteryPct = pct;
        applyKeepScreenOn();
        if (!charging && pct <= 15) {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        try {
            Intent sticky = registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            updatePowerState(sticky);
        } catch (Exception ignored) {}
        BuddyNotificationService.setListener(this);
        if (sensorManager != null) {
            if (accelSensor != null) {
                sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_NORMAL);
            }
            if (gravitySensor != null) {
                sensorManager.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI);
            }
        }
        running = true;
        buddyView.startLoop();
        startNetworkThreads();
    }

    @Override
    protected void onPause() {
        super.onPause();
        running = false;
        isRecording = false;
        netGen.incrementAndGet();
        if (pollThread != null) pollThread.interrupt();
        if (typingThread != null) typingThread.interrupt();
        buddyView.stopLoop();
        try { unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
    }

    @Override
    protected void onDestroy() {
        running = false;
        isRecording = false;
        BuddyNotificationService.setListener(null);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }

    // ── Real Watch 4 Notifications -> Behind-Head Depth Card! ──
    @Override
    public void onNotification(String app, String title, String text) {
        String cleanApp = (app != null && !app.isEmpty()) ? app.toUpperCase(Locale.US) : "MSG";
        String body = (title != null && !title.isEmpty() && text != null && !text.isEmpty())
            ? (title + ": " + text)
            : ((text != null && !text.isEmpty()) ? text : (title != null ? title : "New notification"));
        int col = appColor(cleanApp);
        mainHandler.post(() -> {
            vibrate("soft");
            buddyView.showNotification(cleanApp, body, col, 7200, true);
        });
    }

    private static int appColor(String app) {
        if (app.contains("WHATSAPP")) return 0xFF4ADE80;
        if (app.contains("INSTA")) return 0xFFF472B6;
        if (app.contains("DISCORD")) return 0xFF818CF8;
        if (app.contains("GMAIL") || app.contains("YOUTUBE")) return 0xFFF43F5E;
        if (app.contains("RENDER") || app.contains("BLENDER")) return 0xFFFB923C;
        if (app.contains("NAVIDROME") || app.contains("MUSIC")) return 0xFFC084FC;
        return 0xFF38BDF8;
    }

    // ── Adaptive Background Network Sync Threads (Zero zombie threads, low-power sleep/battery!) ──
    private void startNetworkThreads() {
        final int myGen = netGen.incrementAndGet();
        pollThread = new Thread(() -> {
            int batTick = 0;
            while (running && netGen.get() == myGen) {
                pollFullOnce();
                if (batTick % 20 == 0) reportBatteryOnce();
                batTick++;
                long waitMs = pcSleeping ? 8000L : (isCharging ? 1500L : 4000L);
                try { Thread.sleep(waitMs); } catch (InterruptedException ignored) { break; }
            }
        }, "buddy-poll");
        pollThread.start();

        typingThread = new Thread(() -> {
            while (running && netGen.get() == myGen) {
                if (!pcSleeping) {
                    pollTypingOnce();
                }
                long waitMs = pcSleeping ? 4000L : (!isCharging ? 1500L : (pcTyping ? 300L : 850L));
                try { Thread.sleep(waitMs); } catch (InterruptedException ignored) { break; }
            }
        }, "buddy-typing");
        typingThread.start();
    }

    private String httpGet(String path, int timeoutMs) {
        for (int attempt = 0; attempt < 2; attempt++) {
            String base = (attempt == 0) ? activeBase : (activeBase.equals(BASE_PRIMARY) ? BASE_FALLBACK : BASE_PRIMARY);
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base + path).openConnection();
                conn.setConnectTimeout(timeoutMs);
                conn.setReadTimeout(timeoutMs);
                conn.setRequestMethod("GET");
                if (conn.getResponseCode() == 200) {
                    activeBase = base;
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    return sb.toString();
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private String httpPost(String path, String jsonBody, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(activeBase + path).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] data = jsonBody.getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(data);
            os.close();
            if (conn.getResponseCode() == 200) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private void pollTypingOnce() {
        String raw = httpGet("/api/buddy/typing", 1000);
        if (raw == null) return;
        try {
            JSONObject j = new JSONObject(raw);
            boolean tp = j.optBoolean("typing", false);
            pcTyping = tp;
            buddyView.updateTyping(tp, j.optInt("strokes", 0));
        } catch (Exception ignored) {}
    }

    private void pollFullOnce() {
        String raw = httpGet("/api/watch_buddy", 2200);
        if (raw == null) return;
        try {
            JSONObject j = new JSONObject(raw);
            String moodStr = j.optString("mood", "idle");
            int moodId = mapMood(moodStr);
            pcSleeping = (moodId == 6 || moodId == 5);
            pcKeepAwake = j.optBoolean("keep_awake", !pcSleeping);
            int skyId = mapSky(j.optString("sky", "night"));
            String left = j.optString("left_tag", j.optString("fg_app", "WORKING"));
            String right = j.optString("right_tag", "");
            int accent = parseColorSafe(j.optString("accent", "#38bdf8"), 0xFF38BDF8);
            float bright = (float) j.optDouble("brightness", 0.74);

            JSONObject tel = j.optJSONObject("telemetry");
            String rigSummary = "CPU -- · GPU --";
            boolean rigHot = false;
            if (tel != null) {
                int cpu = (int) Math.round(tel.optDouble("cpu", 0));
                String gpu = tel.isNull("gpu_temp") ? "--" : (Math.round(tel.optDouble("gpu_temp")) + "°C");
                rigHot = !tel.isNull("gpu_temp") && tel.optDouble("gpu_temp") >= 78.0;
                String svc = tel.optString("svc", "21/21");
                rigSummary = "CPU " + cpu + "% · GPU " + gpu + " · " + svc;
            }

            int evId = j.optInt("event_id", 0);
            String bubble = j.optString("bubble", "");
            String vib = j.isNull("vibrate") ? null : j.optString("vibrate", null);
            boolean newEv = evId != 0 && evId != lastEventId;
            if (newEv) lastEventId = evId;

            // Live Windows 11 PC Toast Notification Bridge (WhatsApp, Discord, Chrome, Antigravity, etc.!)
            JSONObject pcNotif = j.optJSONObject("pc_notif");
            boolean newPcNotif = false;
            String pcApp = "", pcText = "";
            int pcCol = 0xFF38BDF8;
            if (pcNotif != null) {
                int pnId = pcNotif.optInt("id", 0);
                if (lastPcNotifId == -1) {
                    lastPcNotifId = pnId; // seed on first poll so old PC toasts don't replay
                } else if (pnId > lastPcNotifId) {
                    lastPcNotifId = pnId;
                    pcApp = pcNotif.optString("app", "PC");
                    pcText = pcNotif.optString("text", "");
                    pcCol = parseColorSafe(pcNotif.optString("color", "#38bdf8"), 0xFF38BDF8);
                    newPcNotif = !pcText.isEmpty();
                }
            }

            // Persistent Claude / Antigravity Waiting-for-Input state
            JSONObject agWait = j.optJSONObject("agent_waiting");
            if (agWait != null) {
                buddyView.updateAgentWaiting(
                    true,
                    agWait.optString("app", "AGENT"),
                    agWait.optString("text", "Waiting for your input"),
                    parseColorSafe(agWait.optString("color", "#7ce8d8"), 0xFF7CE8D8)
                );
            } else {
                buddyView.updateAgentWaiting(false, "", "", 0xFF7CE8D8);
            }

            buddyView.updateServerState(moodId, skyId, left, right, accent, rigSummary, rigHot, newEv && moodId == 7);

            final boolean fNewPc = newPcNotif;
            final String fPcApp = pcApp, fPcText = pcText;
            final int fPcCol = pcCol;
            mainHandler.post(() -> {
                applyKeepScreenOn();
                applyBrightness(bright);
                if (fNewPc) {
                    vibrate("soft");
                    buddyView.showNotification(fPcApp, fPcText, fPcCol, 7800, true);
                } else if (newEv) {
                    if (vib != null && !vib.isEmpty()) vibrate(vib);
                    if (!bubble.isEmpty()) buddyView.showNotification(left, bubble, accent, 7500, true);
                } else if (!bubble.isEmpty() && (moodId == 4 || moodId == 10)) {
                    buddyView.showNotification(left, bubble, accent, 4000, false);
                }
            });
        } catch (Exception ignored) {}
    }

    private void reportBatteryOnce() {
        try {
            Intent st = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (st == null) return;
            int level = st.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = st.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int pct = (level >= 0 && scale > 0) ? (level * 100 / scale) : -1;
            double tempC = st.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0;
            boolean charging = st.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            String body = String.format(
                Locale.US,
                "{\"action\":\"battery\",\"battery\":%d,\"temp_c\":%.1f,\"charging\":%s}",
                pct, tempC, charging
            );
            httpPost("/api/buddy/event", body, 2000);
        } catch (Exception ignored) {}
    }

    private void applyBrightness(float level) {
        float clamped = Math.max(0.08f, Math.min(1.0f, level));
        if (Math.abs(clamped - lastBright) < 0.04f) return;
        lastBright = clamped;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = clamped;
        getWindow().setAttributes(lp);
    }

    private static int mapMood(String m) {
        if ("typing".equals(m)) return 1;
        if ("render".equals(m)) return 2;
        if ("music".equals(m)) return 3;
        if ("hot".equals(m)) return 4;
        if ("cinema".equals(m)) return 5;
        if ("sleep".equals(m)) return 6;
        if ("goal".equals(m)) return 7;
        if ("gaming".equals(m)) return 8;
        if ("happy".equals(m)) return 9;
        if ("annoyed".equals(m)) return 10;
        return 0;
    }

    private static int mapSky(String s) {
        if ("day".equals(s)) return 0;
        if ("dusk".equals(s)) return 1;
        if ("rain".equals(s)) return 3;
        return 2;
    }

    private static int parseColorSafe(String hex, int fallback) {
        try { return Color.parseColor(hex); } catch (Exception e) { return fallback; }
    }

    // ── Gyro-Fused 4-Way Auto-Orientation + Shake-to-Dizzy IMU ──
    @Override
    public void onSensorChanged(SensorEvent event) {
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_GRAVITY) {
            gravX = event.values[0];
            gravY = event.values[1];
            gravZ = event.values[2];
            gravInit = true;
            updateAutoOrientation(gravX, gravY);
            return;
        }
        if (type != Sensor.TYPE_ACCELEROMETER) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        double mag = Math.sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH;
        long now = System.currentTimeMillis();
        if (mag > 14.5 && (now - lastShakeAt) > 3200) {
            lastShakeAt = now;
            mainHandler.post(() -> buddyView.onShake());
        }
        // Fallback low-pass gravity filter if hardware gyro-fused TYPE_GRAVITY is unavailable
        if (gravitySensor == null) {
            if (!gravInit) {
                gravX = x; gravY = y; gravZ = z;
                gravInit = true;
            } else {
                final float a = 0.82f;
                gravX = a * gravX + (1f - a) * x;
                gravY = a * gravY + (1f - a) * y;
                gravZ = a * gravZ + (1f - a) * z;
            }
            updateAutoOrientation(gravX, gravY);
        }
    }

    private void updateAutoOrientation(float gx, float gy) {
        // Hold current orientation when watch lies nearly flat on a desk
        if (Math.hypot(gx, gy) < 4.2) {
            pendingOrientDeg = currentOrientDeg;
            pendingOrientSince = 0;
            return;
        }
        double deg = Math.toDegrees(Math.atan2(gx, gy));
        if (deg < 0.0) deg += 360.0;

        // 34-degree diagonal hysteresis deadzone around 45/135/225/315 deg
        int cand = -1;
        if (deg <= 28.0 || deg >= 332.0) cand = 0;
        else if (deg >= 62.0 && deg <= 118.0) cand = 90;
        else if (deg >= 152.0 && deg <= 208.0) cand = 180;
        else if (deg >= 242.0 && deg <= 298.0) cand = 270;

        if (cand < 0 || cand == currentOrientDeg) {
            pendingOrientDeg = currentOrientDeg;
            pendingOrientSince = 0;
            return;
        }
        long now = System.currentTimeMillis();
        if (cand != pendingOrientDeg) {
            pendingOrientDeg = cand;
            pendingOrientSince = now;
        } else if ((now - pendingOrientSince) >= 350L) {
            currentOrientDeg = cand;
            pendingOrientSince = 0;
            final int applied = cand;
            mainHandler.post(() -> buddyView.setTargetRotation(applied));
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    // ── BuddyView.Actions (Haptics, Events, Native Mic + AI Talk) ──
    @Override
    public void vibrate(String pattern) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long[] timings;
        int[] amps;
        if ("goal".equals(pattern)) {
            timings = new long[]{0, 40, 45, 40, 45, 80};
            amps = new int[]{0, 220, 0, 220, 0, 255};
        } else if ("alert".equals(pattern)) {
            timings = new long[]{0, 70, 60, 70};
            amps = new int[]{0, 240, 0, 240};
        } else if ("pet".equals(pattern)) {
            timings = new long[]{0, 18, 35, 22};
            amps = new int[]{0, 90, 0, 110};
        } else if ("poke".equals(pattern)) {
            timings = new long[]{0, 28};
            amps = new int[]{0, 190};
        } else {
            timings = new long[]{0, 16};
            amps = new int[]{0, 110};
        }
        try {
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
        } catch (Exception ignored) {}
    }

    @Override
    public void postEvent(String json) {
        new Thread(() -> httpPost("/api/buddy/event", json, 2000), "buddy-ev").start();
    }

    @Override
    public void adjustVolume(int delta) {
        new Thread(() -> {
            String resp = httpPost("/api/buddy/media", "{\"action\":\"vol_step\",\"delta\":" + delta + "}", 1800);
            if (resp != null) {
                try {
                    JSONObject j = new JSONObject(resp);
                    if (!j.isNull("volume")) {
                        int v = j.optInt("volume", -1);
                        if (v >= 0) buddyView.showVolumeHud(v);
                    }
                } catch (Exception ignored) {}
            }
        }, "buddy-vol").start();
    }

    @Override
    public void toggleMediaPlayPause() {
        new Thread(() -> httpPost("/api/buddy/media", "{\"action\":\"play_pause\"}", 1800), "buddy-media").start();
    }

    @Override
    public void startVoiceListen() {
        if (isRecording) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mainHandler.post(() -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC));
            return;
        }
        isRecording = true;
        new Thread(() -> {
            int minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            );
            AudioRecord rec = null;
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            try {
                rec = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minBuf, 4096)
                );
                byte[] buf = new byte[2048];
                rec.startRecording();
                long t0 = System.currentTimeMillis();
                while (isRecording && (System.currentTimeMillis() - t0) < 8000) {
                    int n = rec.read(buf, 0, buf.length);
                    if (n > 0) pcm.write(buf, 0, n);
                }
                rec.stop();
            } catch (Exception ignored) {
            } finally {
                if (rec != null) rec.release();
                isRecording = false;
            }
            byte[] raw = pcm.toByteArray();
            if (raw.length > 1600) {
                mainHandler.post(() -> buddyView.showNotification("THINKING…", "Checking DEMI-GOD…", 0xFF7CE8D8, 12000, false));
                String b64 = Base64.encodeToString(wrapWav(raw, SAMPLE_RATE), Base64.NO_WRAP);
                String resp = httpPost("/api/buddy/talk", "{\"audio_b64\":\"" + b64 + "\",\"mime\":\"audio/wav\"}", 22000);
                String reply = "Copy that!";
                if (resp != null) {
                    try { reply = new JSONObject(resp).optString("reply", reply); } catch (Exception ignored) {}
                }
                final String finalReply = reply;
                mainHandler.post(() -> {
                    vibrate("soft");
                    buddyView.showNotification("BUDDY", finalReply, 0xFF7CE8D8, 6500, false);
                    if (ttsReady) tts.speak(finalReply, TextToSpeech.QUEUE_FLUSH, null, "buddy_reply");
                });
            }
        }, "buddy-mic").start();
    }

    @Override
    public void stopVoiceListen() {
        isRecording = false;
    }

    private static byte[] wrapWav(byte[] pcm, int sampleRate) {
        int byteRate = sampleRate * 2;
        ByteBuffer hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("RIFF".getBytes());
        hdr.putInt(36 + pcm.length);
        hdr.put("WAVE".getBytes());
        hdr.put("fmt ".getBytes());
        hdr.putInt(16);
        hdr.putShort((short) 1);
        hdr.putShort((short) 1);
        hdr.putInt(sampleRate);
        hdr.putInt(byteRate);
        hdr.putShort((short) 2);
        hdr.putShort((short) 16);
        hdr.put("data".getBytes());
        hdr.putInt(pcm.length);
        byte[] out = new byte[44 + pcm.length];
        System.arraycopy(hdr.array(), 0, out, 0, 44);
        System.arraycopy(pcm, 0, out, 44, pcm.length);
        return out;
    }
}
