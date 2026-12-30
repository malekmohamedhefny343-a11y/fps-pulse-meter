package com.fpspulse.meter;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;

import java.io.RandomAccessFile;

public final class UiUtil {
    public static final int BG_DARK = Color.parseColor("#090B10");
    public static final int SURFACE = Color.parseColor("#101520");
    public static final int SURFACE_OVERLAY = Color.parseColor("#F20D111A");
    public static final int CAPSULE_BG = Color.parseColor("#C70D111A"); // 78% opacity
    public static final int TRACK = Color.parseColor("#1F2738");
    public static final int BORDER = Color.parseColor("#243047");
    public static final int CYAN = Color.parseColor("#00E5FF");
    public static final int CYAN_20 = Color.parseColor("#3300E5FF");
    public static final int CYAN_55 = Color.parseColor("#8C00E5FF");
    public static final int PURPLE = Color.parseColor("#7C4DFF");
    public static final int GREEN = Color.parseColor("#00E676");
    public static final int AMBER = Color.parseColor("#FFB300");
    public static final int RED = Color.parseColor("#FF5252");
    public static final int TEXT_PRIMARY = Color.parseColor("#EEF2FF");
    public static final int TEXT_MUTED = Color.parseColor("#8B98B0");

    public static int dp(Context ctx, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable roundRect(int fill, float radiusPx, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static GradientDrawable roundRectRadii(int fill, float[] radiiPx, int strokeColor, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadii(radiiPx);
        if (strokePx > 0) gd.setStroke(strokePx, strokeColor);
        return gd;
    }

    public static void vibrateLight(Context ctx) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(18);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean isShizukuInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static float getUsedRamGb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long used = mi.totalMem - mi.availMem;
            return Math.max(0.5f, used / (1024f * 1024f * 1024f));
        } catch (Throwable e) {
            return 4.8f;
        }
    }

    public static int getBatteryTempC(Context ctx) {
        try {
            Intent intent = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int t = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 360);
                return Math.round(t / 10f);
            }
        } catch (Throwable ignored) {}
        return 36;
    }

    public static int getBatteryLevel(Context ctx) {
        try {
            Intent intent = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) return Math.round(level * 100f / scale);
            }
        } catch (Throwable ignored) {}
        return 85;
    }

    public static int readCpuEstimate(int fallback) {
        try {
            RandomAccessFile reader = new RandomAccessFile("/proc/stat", "r");
            String line = reader.readLine();
            reader.close();
            if (line != null && line.startsWith("cpu ")) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length >= 5) {
                    long user = Long.parseLong(parts[1]);
                    long nice = Long.parseLong(parts[2]);
                    long sys = Long.parseLong(parts[3]);
                    long idle = Long.parseLong(parts[4]);
                    long total = user + nice + sys + idle;
                    if (total > 0) return (int) Math.min(98, Math.max(12, ((total - idle) * 100) / total));
                }
            }
        } catch (Throwable ignored) {}
        return fallback;
    }
}
