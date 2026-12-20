package com.demigod.watchbuddy;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Native Hardware-Accelerated Wear OS View (Zero WebView! Pure 450x450 Super AMOLED).
 * Composites:
 *   1. Crisp nearest-neighbor 128x128 BG_BUF (room + weather window + shelf)
 *   2. True Depth Occlusion Vector Layer (giant clock + incoming Watch 4 notification card BEHIND character!)
 *   3. Crisp nearest-neighbor 128x128 FG_BUF (outlined pixel dev guy + desk + monitor + PC + lamp)
 *   4. Circular AMOLED vignette, top FOCUS pill, bottom active PC app / GPU footer, and swipeable Focus/Break Timer!
 */
public class BuddyView extends View {

    public interface Actions {
        void vibrate(String pattern);
        void postEvent(String json);
        void adjustVolume(int delta);
        void toggleMediaPlayPause();
        void startVoiceListen();
        void stopVoiceListen();
    }

    private final BuddyEngine engine = new BuddyEngine();
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Paint pixPaint = new Paint();
    private final Paint txtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint vigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Rect srcRect = new Rect(0, 0, BuddyEngine.W, BuddyEngine.H);
    private final Rect dstRect = new Rect();
    private final RectF cardRect = new RectF();
    private final RectF btnRect = new RectF();

    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.US);

    // Live synced state from DEMI-GOD
    private volatile int srvMood = 0;
    private volatile int srvSky = 2; // night default
    private volatile String leftTag = "CODING";
    private volatile String rightTag = "DEMI-GOD";
    private volatile int accentCol = 0xFF38BDF8;
    private volatile String rigSummary = "CPU -- · GPU --";
    private volatile boolean rigHot = false;
    private volatile boolean remoteTyping = false;
    private volatile int strokeCount = 0;

    // Interactive state
    private int view = 0; // 0 = Desk, 1 = Focus/Break Timer
    private int tick = 0;
    private boolean lampOn = true;
    private long sippingUntil = 0;
    private long happyUntil = 0;
    private long annoyedUntil = 0;
    private long startledUntil = 0;
    private int pokeCount = 0;
    private long lastTapAt = 0;

    // Behind-head notification card state
    private String notifApp = "";
    private String notifBody = "";
    private int notifColor = 0xFF38BDF8;
    private long notifUntil = 0;

    // Persistent Claude / Antigravity Waiting-for-Input alert state
    private volatile boolean agentWaiting = false;
    private volatile String agentWaitApp = "";
    private volatile String agentWaitText = "";
    private volatile int agentWaitCol = 0xFF7CE8D8;

    // Bezel Volume HUD overlay state
    private volatile int volumePct = -1;
    private volatile long volHudUntil = 0;
    private float rotaryAccum = 0f;

    // Focus / Coffee Break Timer state
    private int timerMode = 0; // 0 = focus, 1 = break
    private int focusMins = 25;
    private int breakMins = 5;
    private boolean timerRunning = false;
    private long timerEndAt = 0;

    // Touch handling
    private float downX, downY;
    private float dragDist;
    private boolean didHold = false;
    private boolean isDown = false;
    private final Runnable holdRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isDown || dragDist > 26f || view != 0) return;
            didHold = true;
            BuddyView.this.actions.vibrate("soft");
            showNotification("LISTENING…", "Release when done", 0xFF7CE8D8, 12000, true);
            BuddyView.this.actions.startVoiceListen();
        }
    };

    // Anti-burn-in subtle orbital shift + gyro-fused 4-way auto-rotation (0/90/180/270 deg)
    private float orbX = 0f, orbY = 0f;
    private volatile float targetAngle = 0f;
    private float displayAngle = 0f;
    private final float[] touchPt = new float[2];

    private final Runnable frameLoop = new Runnable() {
        @Override
        public void run() {
            tick++;
            long now = System.currentTimeMillis();

            // Check running Pomodoro timer completion
            if (timerRunning && now >= timerEndAt) {
                timerRunning = false;
                actions.vibrate("goal");
                engine.spawnConfetti(28);
                if (timerMode == 0) {
                    actions.postEvent("{\"action\":\"focus_done\",\"minutes\":" + focusMins + "}");
                }
                view = 0;
                happyUntil = now + 5000;
                showNotification(
                    timerMode == 0 ? "FOCUS DONE!" : "BREAK OVER!",
                    timerMode == 0 ? "Coffee break time! ☕" : "Back to cooking!",
                    0xFF7CE8D8, 7000, true
                );
            }

            if (tick % 150 == 0) {
                double a = tick * 0.008;
                orbX = (float) (Math.sin(a) * 3.5);
                orbY = (float) (Math.cos(a * 0.7) * 3.5);
            }

            int mood = (now < annoyedUntil) ? 10 : ((now < happyUntil) ? 9 : srvMood);
            boolean notifVisible = (now < notifUntil && !notifBody.isEmpty()) || agentWaiting;
            int flags =
                (lampOn ? 1 : 0) |
                (remoteTyping ? 2 : 0) |
                ((now < sippingUntil) ? 4 : 0) |
                ((now < startledUntil) ? 8 : 0) |
                ((now < annoyedUntil) ? 16 : 0) |
                ((now < happyUntil) ? 32 : 0) |
                ((timerRunning && timerMode == 0) ? 64 : 0) |
                ((timerRunning && timerMode == 1) ? 128 : 0) |
                (notifVisible ? 256 : 0) |
                (agentWaiting ? 512 : 0);

            // Smoothly ease canvas angle toward gyro-fused target orientation (snaps exact 90° at rest)
            float rotDiff = ((targetAngle - displayAngle + 540f) % 360f) - 180f;
            boolean rotating = Math.abs(rotDiff) > 0.4f;
            if (rotating) {
                displayAngle = (displayAngle + rotDiff * 0.32f + 360f) % 360f;
            } else {
                displayAngle = targetAngle;
            }

            engine.renderFrame(tick, mood, srvSky, flags, strokeCount, timerMode, view);
            invalidate();
            // Adaptive frame rate: 30 FPS during quick rotation glide, 15 FPS active, 4 FPS idle, 2 FPS sleep!
            boolean activeAnim = (view == 1) || remoteTyping || notifVisible || agentWaiting
                || (now < volHudUntil) || (now < sippingUntil) || (mood == 3) || (mood == 4) || (mood == 7);
            long delayMs = rotating
                ? 33L
                : ((view == 0 && (mood == 6 || mood == 5) && !notifVisible) ? 500L : (activeAnim ? 66L : 250L));
            handler.postDelayed(this, delayMs);
        }
    };

    public BuddyView(Context ctx, Actions actions) {
        super(ctx);
        this.actions = actions;
        setBackgroundColor(Color.BLACK);
        setFocusable(true);
        setFocusableInTouchMode(true);
        requestFocus();

        pixPaint.setFilterBitmap(false);
        pixPaint.setAntiAlias(false);
        pixPaint.setDither(false);

        strokePaint.setStyle(Paint.Style.STROKE);
        txtPaint.setTypeface(Typeface.MONOSPACE);
    }

    public void startLoop() {
        handler.removeCallbacks(frameLoop);
        handler.post(frameLoop);
    }

    public void stopLoop() {
        handler.removeCallbacks(frameLoop);
        handler.removeCallbacks(holdRunnable);
    }

    public void updateTyping(boolean typing, int strokes) {
        this.remoteTyping = typing;
        this.strokeCount = strokes;
    }

    public void updateServerState(
        int mood, int sky, String left, String right, int accent,
        String rigText, boolean hot, boolean confetti
    ) {
        this.srvMood = mood;
        this.srvSky = sky;
        if (left != null && !left.isEmpty()) this.leftTag = left;
        if (right != null && !right.isEmpty()) this.rightTag = right;
        this.accentCol = accent;
        if (rigText != null) this.rigSummary = rigText;
        this.rigHot = hot;
        if (confetti) engine.spawnConfetti(28);
    }

    public void updateAgentWaiting(boolean waiting, String app, String text, int col) {
        this.agentWaiting = waiting;
        this.agentWaitApp = app != null ? app : "";
        this.agentWaitText = text != null ? text : "";
        this.agentWaitCol = col;
    }

    public void showVolumeHud(int pct) {
        if (pct >= 0) this.volumePct = Math.max(0, Math.min(100, pct));
        this.volHudUntil = System.currentTimeMillis() + 2200;
    }

    public void showNotification(String app, String body, int color, long holdMs, boolean react) {
        this.notifApp = app != null ? app : "MSG";
        this.notifBody = body != null ? body : "";
        this.notifColor = color;
        long now = System.currentTimeMillis();
        this.notifUntil = holdMs > 0 ? (now + holdMs) : 0;
        if (react) this.startledUntil = now + 2600;
    }

    public void setTargetRotation(int deg) {
        int snapped = ((deg % 360) + 360) % 360;
        if (Math.abs(targetAngle - snapped) > 0.5f) {
            targetAngle = snapped;
            invalidate();
        }
    }

    public void onShake() {
        long now = System.currentTimeMillis();
        annoyedUntil = now + 3400;
        actions.vibrate("poke");
        showNotification("WHOA!", "Easy — spilled my coffee!", 0xFFFF5A1F, 3400, false);
        actions.postEvent("{\"action\":\"dizzy\"}");
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        int s = Math.min(w, h);
        int ox = (w - s) / 2;
        int oy = (h - s) / 2;
        dstRect.set(ox, oy, ox + s, oy + s);
        float r = s * 0.5f;
        vigPaint.setShader(new RadialGradient(
            w * 0.5f, h * 0.5f, Math.max(1f, r),
            new int[]{0x00000000, 0x00000000, 0x66000000, 0xF4000000},
            new float[]{0f, 0.70f, 0.90f, 1.0f},
            Shader.TileMode.CLAMP
        ));
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(Color.BLACK);
        int s = dstRect.width();
        if (s <= 0) return;

        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;

        c.save();
        if (displayAngle != 0f) {
            c.rotate(displayAngle, cx, cy);
        }

        c.save();
        c.translate(orbX, orbY);

        if (view == 0) {
            drawDeskView(c, s);
        } else {
            drawTimerView(c, s);
        }

        c.restore();

        // Subtle AMOLED edge vignette + rotated bottom page pips
        c.drawRect(dstRect, vigPaint);
        drawPips(c, s);
        c.restore();
    }

    private void drawDeskView(Canvas c, int s) {
        long now = System.currentTimeMillis();
        boolean tempNotif = now < notifUntil && !notifBody.isEmpty();
        boolean showWait = !tempNotif && agentWaiting;
        boolean notifVisible = tempNotif || showWait;
        String activeApp = tempNotif ? notifApp : (agentWaitApp + " · WAITING");
        String activeBody = tempNotif ? notifBody : agentWaitText;
        int activeCol = tempNotif ? notifColor : agentWaitCol;

        // LAYER 1: Rust 128x128 Cozy Room + Live Weather Window + Shelf
        c.drawBitmap(engine.bgBmp, srcRect, dstRect, pixPaint);

        // LAYER 2: TRUE DEPTH OCCLUSION — Clock + Notification Card BEHIND Character's Head!
        float cx = dstRect.left + s * 0.5f;
        String clockStr = clockFmt.format(new Date());
        txtPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        txtPaint.setTextAlign(Paint.Align.CENTER);
        txtPaint.setShadowLayer(10f, 0f, 3f, 0xE6000000);

        if (notifVisible) {
            // Compact shifted clock higher up
            txtPaint.setTextSize(s * 0.095f);
            txtPaint.setColor(0x88F4F7FF);
            c.drawText(clockStr, cx, dstRect.top + s * 0.215f, txtPaint);

            // Sleek Notification Card tucked cleanly behind his messy hair & headphones!
            float cw = s * 0.72f;
            float ch = s * 0.158f;
            float cl = cx - cw * 0.5f;
            float ct = dstRect.top + s * 0.226f;
            cardRect.set(cl, ct, cl + cw, ct + ch);

            fillPaint.setColor(0xEE0B101A);
            c.drawRoundRect(cardRect, s * 0.028f, s * 0.028f, fillPaint);
            int borderAlpha = (showWait && ((tick / 6) % 2 == 0)) ? 0xFF000000 : 0xAA000000;
            strokePaint.setColor((activeCol & 0x00FFFFFF) | borderAlpha);
            strokePaint.setStrokeWidth(Math.max(2f, s * 0.005f));
            c.drawRoundRect(cardRect, s * 0.028f, s * 0.028f, strokePaint);

            // Colored dot + App Label
            float padX = s * 0.032f;
            fillPaint.setColor(activeCol);
            c.drawCircle(cl + padX + s * 0.01f, ct + s * 0.038f, s * 0.010f, fillPaint);

            txtPaint.setShadowLayer(0f, 0f, 0f, 0);
            txtPaint.setTextAlign(Paint.Align.LEFT);
            txtPaint.setTextSize(s * 0.028f);
            txtPaint.setColor(activeCol);
            c.drawText(ellipsize(activeApp.toUpperCase(Locale.US), 20), cl + padX + s * 0.030f, ct + s * 0.047f, txtPaint);

            // Notification message (crisp bold white, line 1 clears headphone arch!)
            txtPaint.setTextSize(s * 0.033f);
            txtPaint.setColor(0xFFF8FAFC);
            String body = activeBody;
            int maxChars = 25;
            if (body.length() <= maxChars) {
                c.drawText(body, cl + padX, ct + s * 0.095f, txtPaint);
            } else {
                int sp = body.lastIndexOf(' ', maxChars);
                if (sp < 10) sp = maxChars;
                String l1 = body.substring(0, sp).trim();
                String l2 = ellipsize(body.substring(sp).trim(), 16);
                c.drawText(l1, cl + padX, ct + s * 0.090f, txtPaint);
                c.drawText(l2, cl + padX, ct + s * 0.130f, txtPaint);
            }
        } else {
            // Giant crisp Depth Clock tucked slightly BEHIND his headphone arch & messy hair!
            txtPaint.setLetterSpacing(-0.07f);
            txtPaint.setTextSize(s * 0.175f);
            txtPaint.setColor(0xF2F4F7FF);
            c.drawText(clockStr, cx, dstRect.top + s * 0.345f, txtPaint);
            txtPaint.setLetterSpacing(0f);
        }

        // LAYER 3: Transparent Outlined 128x128 Foreground Pixel Character + Desk + Props!
        c.drawBitmap(engine.fgBmp, srcRect, dstRect, pixPaint);

        // Top subtle FOCUS pill (safely inset at top chord)
        String focusLbl = "⏱ FOCUS";
        if (timerRunning) {
            long rem = Math.max(0, (timerEndAt - now + 999) / 1000);
            focusLbl = String.format(Locale.US, "⏱ %02d:%02d", rem / 60, rem % 60);
        }
        float fw = s * 0.27f, fh = s * 0.068f;
        btnRect.set(cx - fw * 0.5f, dstRect.top + s * 0.055f, cx + fw * 0.5f, dstRect.top + s * 0.055f + fh);
        fillPaint.setColor(0xDD0C1018);
        c.drawRoundRect(btnRect, fh * 0.5f, fh * 0.5f, fillPaint);
        strokePaint.setColor(timerRunning ? 0xFF7CE8D8 : 0x44F4F3EE);
        strokePaint.setStrokeWidth(Math.max(1.5f, s * 0.004f));
        c.drawRoundRect(btnRect, fh * 0.5f, fh * 0.5f, strokePaint);
        txtPaint.setShadowLayer(0f, 0f, 0f, 0);
        txtPaint.setTextAlign(Paint.Align.CENTER);
        txtPaint.setTextSize(s * 0.029f);
        txtPaint.setColor(timerRunning ? 0xFF7CE8D8 : 0xFFCBD5E1);
        c.drawText(focusLbl, cx, btnRect.centerY() + s * 0.010f, txtPaint);

        // Bottom micro-pixel status footer under desk (safely inset inside circular chord!)
        float fy = dstRect.top + s * 0.875f;
        float fl = dstRect.left + s * 0.23f;
        float fr = dstRect.left + s * 0.77f;
        fillPaint.setColor(remoteTyping ? 0xFF7CE8D8 : accentCol);
        float ds = s * 0.017f;
        c.drawRect(fl, fy - ds * 0.9f, fl + ds, fy + ds * 0.1f, fillPaint);

        txtPaint.setShadowLayer(4f, 0f, 1f, 0xFF000000);
        txtPaint.setTextSize(s * 0.031f);
        txtPaint.setTextAlign(Paint.Align.LEFT);
        txtPaint.setColor(0xFFF1F5F9);
        c.drawText(ellipsize(remoteTyping ? "TYPING" : leftTag, 10), fl + ds + s * 0.014f, fy, txtPaint);

        txtPaint.setTextAlign(Paint.Align.RIGHT);
        txtPaint.setColor(0xFF94A3B8);
        c.drawText(ellipsize(rightTag, 9), fr, fy, txtPaint);

        // Sleek Bezel Volume HUD Bar (appears for 2.2s when twisting Watch 4 bezel!)
        if (now < volHudUntil && volumePct >= 0) {
            float vw = s * 0.56f, vh = s * 0.088f;
            float vl = cx - vw * 0.5f, vt = dstRect.top + s * 0.145f;
            btnRect.set(vl, vt, vl + vw, vt + vh);
            fillPaint.setColor(0xEE0B101A);
            c.drawRoundRect(btnRect, vh * 0.45f, vh * 0.45f, fillPaint);
            strokePaint.setColor(0xCC38BDF8);
            strokePaint.setStrokeWidth(Math.max(1.5f, s * 0.004f));
            c.drawRoundRect(btnRect, vh * 0.45f, vh * 0.45f, strokePaint);

            float barL = vl + s * 0.032f;
            float barW = vw - s * 0.17f;
            float barH = s * 0.018f;
            float barT = btnRect.centerY() - barH * 0.5f;
            cardRect.set(barL, barT, barL + barW, barT + barH);
            fillPaint.setColor(0xFF1E293B);
            c.drawRoundRect(cardRect, barH * 0.5f, barH * 0.5f, fillPaint);

            cardRect.set(barL, barT, barL + barW * (volumePct / 100f), barT + barH);
            fillPaint.setColor(0xFF7CE8D8);
            c.drawRoundRect(cardRect, barH * 0.5f, barH * 0.5f, fillPaint);

            txtPaint.setShadowLayer(0f, 0f, 0f, 0);
            txtPaint.setTextAlign(Paint.Align.RIGHT);
            txtPaint.setTextSize(s * 0.029f);
            txtPaint.setColor(0xFFF8FAFC);
            c.drawText(volumePct + "%", vl + vw - s * 0.025f, btnRect.centerY() + s * 0.010f, txtPaint);
        }
    }

    private void drawTimerView(Canvas c, int s) {
        c.drawBitmap(engine.timerBmp, srcRect, dstRect, pixPaint);
        float cx = dstRect.left + s * 0.5f;

        // Mode Tabs: FOCUS | BREAK ☕
        float tw = s * 0.27f, th = s * 0.074f, ty = dstRect.top + s * 0.435f;
        drawChip(c, cx - tw - s * 0.015f, ty, tw, th, "FOCUS", timerMode == 0, 0xFFFF5A1F, s);
        drawChip(c, cx + s * 0.015f, ty, tw, th, "BREAK ☕", timerMode == 1, 0xFFFF5A1F, s);

        // Big Clock
        long secs = timerRunning
            ? Math.max(0, (timerEndAt - System.currentTimeMillis() + 999) / 1000)
            : (timerMode == 0 ? focusMins : breakMins) * 60L;
        String clockStr = String.format(Locale.US, "%02d:%02d", secs / 60, secs % 60);
        txtPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        txtPaint.setTextAlign(Paint.Align.CENTER);
        txtPaint.setShadowLayer(8f, 0f, 2f, 0xFF000000);
        txtPaint.setTextSize(s * 0.135f);
        txtPaint.setColor(Color.WHITE);
        c.drawText(clockStr, cx, dstRect.top + s * 0.640f, txtPaint);

        // -5  MIN  +5
        float ay = dstRect.top + s * 0.675f, aw = s * 0.14f, ah = s * 0.072f;
        drawChip(c, cx - s * 0.24f, ay, aw, ah, "-5", false, 0xFF475569, s);
        drawChip(c, cx + s * 0.10f, ay, aw, ah, "+5", false, 0xFF475569, s);
        txtPaint.setShadowLayer(0f, 0f, 0f, 0);
        txtPaint.setTextSize(s * 0.028f);
        txtPaint.setColor(0xFF94A3B8);
        c.drawText("MIN", cx, ay + ah * 0.64f, txtPaint);

        // Primary CTA Button (Mint START FOCUS / Orange STOP TIMER)
        float bw = s * 0.56f, bh = s * 0.095f, by = dstRect.top + s * 0.770f;
        btnRect.set(cx - bw * 0.5f, by, cx + bw * 0.5f, by + bh);
        fillPaint.setColor(timerRunning ? 0xFFFF5A1F : 0xFF7CE8D8);
        c.drawRoundRect(btnRect, s * 0.022f, s * 0.022f, fillPaint);
        txtPaint.setTextSize(s * 0.036f);
        txtPaint.setColor(timerRunning ? Color.WHITE : 0xFF091316);
        String cta = timerRunning ? "STOP TIMER" : (timerMode == 0 ? "START FOCUS" : "START BREAK");
        c.drawText(cta, cx, btnRect.centerY() + s * 0.013f, txtPaint);

        // Subtle Back Link
        txtPaint.setTextSize(s * 0.026f);
        txtPaint.setColor(0xFF94A3B8);
        c.drawText("← BACK", cx, dstRect.top + s * 0.915f, txtPaint);
    }

    private void drawChip(Canvas c, float x, float y, float w, float h, String lbl, boolean on, int col, int s) {
        btnRect.set(x, y, x + w, y + h);
        fillPaint.setColor(on ? ((col & 0x00FFFFFF) | 0x38000000) : 0xEE141821);
        c.drawRoundRect(btnRect, s * 0.018f, s * 0.018f, fillPaint);
        strokePaint.setColor(on ? col : 0xFF334155);
        strokePaint.setStrokeWidth(Math.max(1.5f, s * 0.004f));
        c.drawRoundRect(btnRect, s * 0.018f, s * 0.018f, strokePaint);
        txtPaint.setShadowLayer(0f, 0f, 0f, 0);
        txtPaint.setTextAlign(Paint.Align.CENTER);
        txtPaint.setTextSize(s * 0.029f);
        txtPaint.setColor(on ? Color.WHITE : 0xFFCBD5E1);
        c.drawText(lbl, btnRect.centerX(), btnRect.centerY() + s * 0.010f, txtPaint);
    }

    private void drawPips(Canvas c, int s) {
        float cx = dstRect.left + s * 0.5f;
        float py = dstRect.top + s * 0.955f;
        float r = s * 0.008f;
        fillPaint.setColor(view == 0 ? 0xFF38BDF8 : 0x44FFFFFF);
        c.drawCircle(cx - s * 0.02f, py, r, fillPaint);
        fillPaint.setColor(view == 1 ? 0xFF38BDF8 : 0x44FFFFFF);
        c.drawCircle(cx + s * 0.02f, py, r, fillPaint);
    }

    private static String ellipsize(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : (s.substring(0, Math.max(1, max - 1)) + "…");
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_SCROLL
            && (ev.getSource() & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
            float delta = -ev.getAxisValue(MotionEvent.AXIS_SCROLL);
            rotaryAccum += delta;
            if (Math.abs(rotaryAccum) >= 0.45f) {
                int dir = rotaryAccum > 0 ? 1 : -1;
                rotaryAccum = 0f;
                if (view == 0) {
                    actions.vibrate("soft");
                    if (volumePct < 0) volumePct = 50;
                    volumePct = Math.max(0, Math.min(100, volumePct + dir * 4));
                    volHudUntil = System.currentTimeMillis() + 2200;
                    actions.adjustVolume(dir * 4);
                } else if (view == 1 && !timerRunning) {
                    actions.vibrate("soft");
                    if (timerMode == 0) focusMins = Math.max(1, Math.min(90, focusMins + dir));
                    else breakMins = Math.max(1, Math.min(30, breakMins + dir));
                }
            }
            return true;
        }
        return super.onGenericMotionEvent(ev);
    }

    private void mapTouchToLogical(float rawX, float rawY, float[] out) {
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        double rad = Math.toRadians(targetAngle);
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        float dx = rawX - cx;
        float dy = rawY - cy;
        out[0] = cx + dx * cos + dy * sin;
        out[1] = cy - dx * sin + dy * cos;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        int s = dstRect.width();
        if (s <= 0) return true;

        mapTouchToLogical(e.getX(), e.getY(), touchPt);
        float lx = touchPt[0];
        float ly = touchPt[1];

        if (act == MotionEvent.ACTION_DOWN) {
            isDown = true;
            didHold = false;
            dragDist = 0f;
            downX = lx;
            downY = ly;
            handler.removeCallbacks(holdRunnable);
            if (view == 0) handler.postDelayed(holdRunnable, 580);
            return true;
        }
        if (act == MotionEvent.ACTION_MOVE) {
            dragDist = Math.max(dragDist, (float) Math.hypot(lx - downX, ly - downY));
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            isDown = false;
            handler.removeCallbacks(holdRunnable);
            if (didHold) {
                actions.stopVoiceListen();
                return true;
            }
            float dx = lx - downX;
            if (Math.abs(dx) > s * 0.14f) {
                actions.vibrate("soft");
                view = dx < 0 ? 1 : 0;
                return true;
            }
            float nx = (lx - dstRect.left) / s;
            float ny = (ly - dstRect.top) / s;
            if (view == 0) handleDeskTap(nx, ny);
            else handleTimerTap(nx, ny);
            return true;
        }
        return true;
    }

    private void handleDeskTap(float nx, float ny) {
        // Acknowledge persistent Claude / Antigravity waiting badge on tap of upper card area
        if (agentWaiting && ny >= 0.18f && ny <= 0.40f) {
            agentWaiting = false;
            actions.vibrate("soft");
            actions.postEvent("{\"action\":\"ack_agent\"}");
            return;
        }
        // Top FOCUS chip
        if (ny < 0.15f && nx > 0.30f && nx < 0.70f) {
            actions.vibrate("soft");
            view = 1;
            return;
        }
        float px = nx * 128f;
        float py = ny * 128f;
        long now = System.currentTimeMillis();

        // 1. Orange Architect Desk Lamp (right)
        if (px >= 95f && py >= 58f && py <= 104f) {
            lampOn = !lampOn;
            actions.vibrate("soft");
            showNotification("DESK LAMP", lampOn ? "Warm studio glow ON" : "Cozy dark mode", 0xFFFBBF24, 2400, false);
            return;
        }
        // 2. Steaming Orange Coffee Mug
        if (px >= 79f && px < 95f && py >= 76f && py <= 104f) {
            sippingUntil = now + 2600;
            actions.vibrate("pet");
            showNotification("COFFEE", "Fresh brew sip ☕", 0xFFFF5A1F, 2400, false);
            return;
        }
        // 3. DEMI-GOD Mini PC Tower (far left)
        if (px <= 26f && py >= 62f && py <= 104f) {
            actions.vibrate("soft");
            showNotification("DEMI-GOD RIG", rigSummary, rigHot ? 0xFFF43F5E : 0xFF38BDF8, 4600, true);
            return;
        }
        // 4. Pixel Dev Monitor (left-center) -> Play / Pause PC Media (YouTube, Spotify, Navidrome, VLC!)
        if (px > 26f && px <= 46f && py >= 60f && py <= 98f) {
            actions.vibrate("soft");
            actions.toggleMediaPlayPause();
            showNotification("PC MEDIA", "Play / Pause toggled", 0xFFC084FC, 2400, false);
            return;
        }
        // 5. Tap the Dev Guy himself
        if (px >= 46f && px <= 88f && py >= 40f && py <= 96f) {
            pokeCount = (now - lastTapAt < 1100) ? (pokeCount + 1) : 1;
            lastTapAt = now;
            if (pokeCount >= 3) {
                pokeCount = 0;
                annoyedUntil = now + 2600;
                actions.vibrate("poke");
                showNotification("HEY!", "Let me finish cooking!", 0xFFF43F5E, 2600, false);
                actions.postEvent("{\"action\":\"poke\"}");
            } else {
                happyUntil = now + 2400;
                actions.vibrate("pet");
                String[] lines = {"Locked in!", "Nice desk vibes!", "Ready to ship!", "Running ice-cold!"};
                showNotification("BUDDY", lines[tick % lines.length], 0xFF7CE8D8, 2400, false);
                actions.postEvent("{\"action\":\"pet\"}");
            }
        }
    }

    private void handleTimerTap(float nx, float ny) {
        if (ny >= 0.41f && ny <= 0.53f) {
            actions.vibrate("soft");
            timerMode = (nx < 0.5f) ? 0 : 1;
            timerRunning = false;
            return;
        }
        if (ny >= 0.65f && ny <= 0.76f && !timerRunning) {
            actions.vibrate("soft");
            if (nx < 0.45f) {
                if (timerMode == 0) focusMins = Math.max(5, focusMins - 5);
                else breakMins = Math.max(1, breakMins - 1);
            } else if (nx > 0.55f) {
                if (timerMode == 0) focusMins = Math.min(90, focusMins + 5);
                else breakMins = Math.min(30, breakMins + 1);
            }
            return;
        }
        if (ny >= 0.76f && ny <= 0.875f) {
            actions.vibrate("soft");
            if (timerRunning) {
                timerRunning = false;
            } else {
                int mins = (timerMode == 0) ? focusMins : breakMins;
                timerEndAt = System.currentTimeMillis() + mins * 60000L;
                timerRunning = true;
                view = 0;
                showNotification(
                    timerMode == 0 ? "FOCUS SPRINT" : "COFFEE BREAK",
                    mins + " min timer running",
                    timerMode == 0 ? 0xFF7CE8D8 : 0xFFFF5A1F, 3400, false
                );
            }
            return;
        }
        if (ny > 0.875f) {
            actions.vibrate("soft");
            view = 0;
        }
    }
}
