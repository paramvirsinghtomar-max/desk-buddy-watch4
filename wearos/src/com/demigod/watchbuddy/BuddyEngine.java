package com.demigod.watchbuddy;

import android.graphics.Bitmap;

/**
 * Pure Native Rust Pixel Engine JNI Bridge (`libdesk_buddy_rs.so` -> armeabi-v7a).
 * Zero Java pixel rendering — every single 128x128 BG, FG, and Timer pixel is rendered
 * directly in compiled Rust and blitted into Android Bitmap memory via AndroidBitmap_lockPixels!
 */
public final class BuddyEngine {

    public static final int W = 128;
    public static final int H = 128;

    static {
        System.loadLibrary("desk_buddy_rs");
    }

    public final Bitmap bgBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    public final Bitmap fgBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    public final Bitmap timerBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);

    private static native void nativeSpawnConfetti(int count);

    private static native void nativeRenderFrame(
        int tick,
        int mood,
        int sky,
        int flags,
        int strokes,
        int timerMode,
        int view,
        Bitmap bgBitmap,
        Bitmap fgBitmap,
        Bitmap timerBitmap
    );

    public void spawnConfetti(int count) {
        nativeSpawnConfetti(count);
    }

    public void renderFrame(int tick, int mood, int sky, int flags, int strokes, int timerMode, int view) {
        nativeRenderFrame(tick, mood, sky, flags, strokes, timerMode, view, bgBmp, fgBmp, timerBmp);
    }
}
