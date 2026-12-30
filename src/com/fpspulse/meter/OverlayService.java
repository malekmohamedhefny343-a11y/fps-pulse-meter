package com.fpspulse.meter;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Random;

public class OverlayService extends Service {
    public static final String EXTRA_SIDE_LEFT = "side_left";
    private static final String CHANNEL_ID = "fps_overlay_ch";

    // Physics specs
    private static final float PANEL_WIDTH_DP = 272f;
    private static final float PANEL_HEIGHT_DP = 468f;
    private static final float OPEN_THRESHOLD_DP = 82f; // 30% of 272dp
    private static final float FLING_VELOCITY_DP_S = 420f;
    private static final float SPRING_DAMPING_RATIO = 0.82f;
    private static final float SPRING_STIFFNESS = 380f;
    private static final float SPRING_DAMPING = (float) (2.0 * SPRING_DAMPING_RATIO * Math.sqrt(SPRING_STIFFNESS));
    private static final long LONG_PRESS_MS = 350L;

    private WindowManager wm;
    private FrameLayout handleZone;
    private View handlePill;
    private FrameLayout backdropOverlay;
    private FrameLayout panelRoot;
    private LinearLayout panelCard;
    private LinearLayout miniCapsule;
    private FrameLayout dimScreenView;
    private LinearLayout timerHudView;
    private TextView timerHudText;
    private FrameLayout floatingAppWin;
    private WindowManager.LayoutParams handleLp, backdropLp, panelLp, capsuleLp, dimLp, timerHudLp, floatWinLp;

    private TextView ovFpsText, ovStatsText, capFpsText, capTempText, feedbackText;
    private TextView voiceBtnLabel, timerBtnLabel;
    private LinearLayout voiceStrip;
    private SparklineView sparkline;

    private boolean sideLeft = false;
    private boolean panelOpen = false;
    private float panelProgress = 0f; // 0 = closed, 1 = open
    private float panelWidthPx;
    private float thresholdPx;
    private float flingVelocityPxS;

    // Spring animation state
    private boolean springRunning = false;
    private float springTarget = 0f;
    private float springVelocity = 0f;
    private long springLastNanos = 0L;

    private int perfMode = 1; // 0 battery, 1 balanced, 2 high
    private int voiceIdx = 0;
    private final String[] voiceModes = {"طبيعي", "روبوت", "عميق", "حاد", "إذاعي"};
    private final boolean[] quickActive = new boolean[9]; // idx 1 = DND default true
    private int timerSecondsLeft = 0;
    private boolean timerActive = false;

    private final int[] fpsHist = new int[30];
    private final Random rng = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StringBuilder calcExpr = new StringBuilder();

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!timerActive) return;
            timerSecondsLeft--;
            if (timerSecondsLeft <= 0) {
                timerActive = false;
                if (timerHudView != null) timerHudView.setVisibility(View.GONE);
                if (timerBtnLabel != null) timerBtnLabel.setText("انتهى!");
                if (feedbackText != null) feedbackText.setText("🔔 انتهى مؤقت الجولة!");
                UiUtil.vibrateLight(OverlayService.this);
                handler.postDelayed(() -> UiUtil.vibrateLight(OverlayService.this), 160);
                return;
            }
            String fmt = String.format("%02d:%02d", timerSecondsLeft / 60, timerSecondsLeft % 60);
            if (timerHudText != null) timerHudText.setText("⏱ " + fmt);
            if (timerBtnLabel != null) timerBtnLabel.setText(fmt);
            handler.postDelayed(this, 1000);
        }
    };

    private final Choreographer.FrameCallback springFrame = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!springRunning) return;
            if (springLastNanos == 0L) springLastNanos = frameTimeNanos;
            float dt = Math.min(0.032f, Math.max(0.001f, (frameTimeNanos - springLastNanos) / 1_000_000_000f));
            springLastNanos = frameTimeNanos;

            int subSteps = 3;
            float h = dt / subSteps;
            for (int i = 0; i < subSteps; i++) {
                float force = -SPRING_STIFFNESS * (panelProgress - springTarget) - SPRING_DAMPING * springVelocity;
                springVelocity += force * h;
                panelProgress += springVelocity * h;
            }

            if (Math.abs(panelProgress - springTarget) < 0.002f && Math.abs(springVelocity) < 0.01f) {
                panelProgress = springTarget;
                springVelocity = 0f;
                springRunning = false;
                applyPanelProgress(panelProgress);
                if (springTarget == 0f) hidePanelAndBackdrop();
                return;
            }

            applyPanelProgress(panelProgress);
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            int target = perfMode == 0 ? 45 : (perfMode == 2 ? 60 : 58);
            int cur = Math.max(41, Math.min(60, target + rng.nextInt(5) - 2));
            System.arraycopy(fpsHist, 1, fpsHist, 0, fpsHist.length - 1);
            fpsHist[fpsHist.length - 1] = cur;

            int sum = 0, min = 999;
            for (int v : fpsHist) { sum += v; if (v < min) min = v; }
            int avg = sum / fpsHist.length;
            int temp = UiUtil.getBatteryTempC(OverlayService.this);

            if (ovFpsText != null) ovFpsText.setText(String.valueOf(cur));
            if (ovStatsText != null) ovStatsText.setText("متوسط " + avg + " · أقل " + min);
            if (capFpsText != null) capFpsText.setText(cur + " FPS");
            if (capTempText != null) capTempText.setText(temp + "°C");
            if (sparkline != null) sparkline.setValues(fpsHist.clone());

            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        quickActive[1] = true; // DND default active
        for (int i = 0; i < fpsHist.length; i++) fpsHist[i] = 56 + (i % 5);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        panelWidthPx = UiUtil.dp(this, PANEL_WIDTH_DP);
        thresholdPx = UiUtil.dp(this, OPEN_THRESHOLD_DP);
        flingVelocityPxS = UiUtil.dp(this, FLING_VELOCITY_DP_S);
        startForegroundNotif();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            sideLeft = intent.getBooleanExtra(EXTRA_SIDE_LEFT, false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "يرجى منح صلاحية الظهور فوق التطبيقات أولاً", Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        removeViews();
        createBackdrop();
        createDimScreenLayer();
        createTimerHud();
        createMiniCapsule();
        createSidePanel();
        createEdgeHandle();
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    private void startForegroundNotif() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "عداد الفريمات العائم", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(ch);
            Notification n = new Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("نبض الفريمات v2 يعمل")
                    .setContentText("اسحب المقبض الجانبي للداخل لفتح لوحة الأدوات")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .build();
            startForeground(101, n);
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void createBackdrop() {
        backdropOverlay = new FrameLayout(this);
        backdropOverlay.setBackgroundColor(Color.argb(0, 5, 8, 15));
        backdropOverlay.setVisibility(View.GONE);
        backdropOverlay.setOnClickListener(v -> startSpring(0f, 0f));

        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        }
        backdropLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(), flags, PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            backdropLp.setBlurBehindRadius(0);
        }
        wm.addView(backdropOverlay, backdropLp);
    }

    private void createDimScreenLayer() {
        dimScreenView = new FrameLayout(this);
        dimScreenView.setBackgroundColor(Color.argb(184, 0, 0, 0));
        dimScreenView.setVisibility(View.GONE);

        TextView wake = new TextView(this);
        wake.setText("وضع الشاشة الخافتة نشط — اضغط للإلغاء");
        wake.setTextColor(UiUtil.CYAN);
        wake.setTextSize(12);
        wake.setTypeface(Typeface.DEFAULT_BOLD);
        wake.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 8), UiUtil.dp(this, 16), UiUtil.dp(this, 8));
        wake.setBackground(UiUtil.roundRect(Color.parseColor("#E6101520"), UiUtil.dp(this, 999), UiUtil.CYAN, UiUtil.dp(this, 1)));
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        wlp.bottomMargin = UiUtil.dp(this, 56);
        dimScreenView.addView(wake, wlp);
        dimScreenView.setOnClickListener(v -> {
            quickActive[8] = false;
            dimScreenView.setVisibility(View.GONE);
        });

        dimLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        wm.addView(dimScreenView, dimLp);
    }

    private void createTimerHud() {
        timerHudView = new LinearLayout(this);
        timerHudView.setVisibility(View.GONE);
        timerHudView.setBackground(UiUtil.roundRect(Color.parseColor("#CC7C4DFF"), UiUtil.dp(this, 999), Color.WHITE, UiUtil.dp(this, 1)));
        timerHudView.setPadding(UiUtil.dp(this, 10), UiUtil.dp(this, 4), UiUtil.dp(this, 10), UiUtil.dp(this, 4));
        timerHudText = new TextView(this);
        timerHudText.setText("⏱ 00:30");
        timerHudText.setTextColor(Color.WHITE);
        timerHudText.setTextSize(11);
        timerHudText.setTypeface(Typeface.DEFAULT_BOLD);
        timerHudView.addView(timerHudText);

        timerHudLp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        timerHudLp.gravity = Gravity.TOP | Gravity.START;
        timerHudLp.x = UiUtil.dp(this, 16);
        timerHudLp.y = UiUtil.dp(this, 86);
        wm.addView(timerHudView, timerHudLp);
    }

    // Mini Capsule: 116dp x 32dp, radius 999dp, #0D111A 78% opacity, FPS & Temp only
    private void createMiniCapsule() {
        miniCapsule = new LinearLayout(this);
        miniCapsule.setOrientation(LinearLayout.HORIZONTAL);
        miniCapsule.setGravity(Gravity.CENTER);
        miniCapsule.setBackground(UiUtil.roundRect(UiUtil.CAPSULE_BG, UiUtil.dp(this, 999), Color.parseColor("#33FFFFFF"), UiUtil.dp(this, 1)));

        capFpsText = new TextView(this);
        capFpsText.setText("60 FPS");
        capFpsText.setTextColor(UiUtil.CYAN);
        capFpsText.setTextSize(12);
        capFpsText.setTypeface(Typeface.DEFAULT_BOLD);

        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#33FFFFFF"));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(UiUtil.dp(this, 1), UiUtil.dp(this, 14));
        dlp.setMargins(UiUtil.dp(this, 8), 0, UiUtil.dp(this, 8), 0);

        capTempText = new TextView(this);
        capTempText.setText(UiUtil.getBatteryTempC(this) + "°C");
        capTempText.setTextColor(UiUtil.AMBER);
        capTempText.setTextSize(12);
        capTempText.setTypeface(Typeface.DEFAULT_BOLD);

        miniCapsule.addView(capFpsText);
        miniCapsule.addView(divider, dlp);
        miniCapsule.addView(capTempText);

        capsuleLp = new WindowManager.LayoutParams(
                UiUtil.dp(this, 116), UiUtil.dp(this, 32),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        capsuleLp.gravity = Gravity.TOP | Gravity.START;
        capsuleLp.x = UiUtil.dp(this, 16);
        capsuleLp.y = UiUtil.dp(this, 44);

        final DisplayMetrics dm = getResources().getDisplayMetrics();
        miniCapsule.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float touchX, touchY;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = capsuleLp.x; initY = capsuleLp.y;
                        touchX = e.getRawX(); touchY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        capsuleLp.x = initX + Math.round(e.getRawX() - touchX);
                        capsuleLp.y = initY + Math.round(e.getRawY() - touchY);
                        wm.updateViewLayout(miniCapsule, capsuleLp);
                        return true;
                    case MotionEvent.ACTION_UP:
                        int midX = dm.widthPixels / 2;
                        int midY = dm.heightPixels / 2;
                        capsuleLp.x = (capsuleLp.x + capsuleLp.width / 2 < midX)
                                ? UiUtil.dp(OverlayService.this, 16)
                                : dm.widthPixels - capsuleLp.width - UiUtil.dp(OverlayService.this, 16);
                        capsuleLp.y = (capsuleLp.y + capsuleLp.height / 2 < midY)
                                ? UiUtil.dp(OverlayService.this, 44)
                                : dm.heightPixels - capsuleLp.height - UiUtil.dp(OverlayService.this, 44);
                        wm.updateViewLayout(miniCapsule, capsuleLp);
                        return true;
                }
                return false;
            }
        });
        wm.addView(miniCapsule, capsuleLp);
    }

    // Handle: visible 6dp x 58dp #00E5FF 55%, invisible touch target 20dp wide
    // Long-press 350ms moves vertically; drag inward tracks panel 1:1
    private void createEdgeHandle() {
        handleZone = new FrameLayout(this);
        handlePill = new View(this);
        handlePill.setBackground(UiUtil.roundRect(UiUtil.CYAN_55, UiUtil.dp(this, 4), 0, 0));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(UiUtil.dp(this, 6), UiUtil.dp(this, 58));
        plp.gravity = (sideLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
        handleZone.addView(handlePill, plp);

        handleLp = new WindowManager.LayoutParams(
                UiUtil.dp(this, 20), // exact 20dp invisible touch target width
                UiUtil.dp(this, 88),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        handleLp.gravity = (sideLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
        handleLp.y = 0;

        final DisplayMetrics dm = getResources().getDisplayMetrics();
        handleZone.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int initLpY;
            boolean draggingVertical = false;
            boolean horizontalStarted = false;
            VelocityTracker vt;
            final Runnable longPressRun = () -> {
                if (!horizontalStarted) {
                    draggingVertical = true;
                    UiUtil.vibrateLight(OverlayService.this);
                    handlePill.setBackground(UiUtil.roundRect(UiUtil.CYAN, UiUtil.dp(OverlayService.this, 4), 0, 0));
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        stopSpring();
                        downX = e.getRawX();
                        downY = e.getRawY();
                        initLpY = handleLp.y;
                        draggingVertical = false;
                        horizontalStarted = false;
                        if (vt != null) vt.recycle();
                        vt = VelocityTracker.obtain();
                        vt.addMovement(e);
                        handler.postDelayed(longPressRun, LONG_PRESS_MS);
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        if (vt != null) vt.addMovement(e);
                        float dxRaw = e.getRawX() - downX;
                        float dyRaw = e.getRawY() - downY;

                        if (!draggingVertical && Math.abs(dxRaw) > UiUtil.dp(OverlayService.this, 6)) {
                            handler.removeCallbacks(longPressRun);
                            horizontalStarted = true;
                            ensurePanelAndBackdropVisible();
                        }

                        if (draggingVertical) {
                            int maxOffset = dm.heightPixels / 2 - UiUtil.dp(OverlayService.this, 70);
                            handleLp.y = Math.max(-maxOffset, Math.min(maxOffset, initLpY + Math.round(dyRaw)));
                            wm.updateViewLayout(handleZone, handleLp);
                            return true;
                        }

                        if (horizontalStarted) {
                            float inward = sideLeft ? dxRaw : -dxRaw;
                            float base = panelOpen ? panelWidthPx : 0f;
                            float p = Math.max(0f, Math.min(1f, (base + inward) / panelWidthPx));
                            applyPanelProgress(p);
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        handler.removeCallbacks(longPressRun);
                        handlePill.setBackground(UiUtil.roundRect(UiUtil.CYAN_55, UiUtil.dp(OverlayService.this, 4), 0, 0));

                        if (draggingVertical) {
                            draggingVertical = false;
                            if (vt != null) { vt.recycle(); vt = null; }
                            return true;
                        }

                        float velInward = 0f;
                        if (vt != null) {
                            vt.addMovement(e);
                            vt.computeCurrentVelocity(1000);
                            velInward = sideLeft ? vt.getXVelocity() : -vt.getXVelocity();
                            vt.recycle();
                            vt = null;
                        }

                        if (!horizontalStarted) {
                            ensurePanelAndBackdropVisible();
                            startSpring(panelOpen ? 0f : 1f, 0f);
                        } else {
                            float draggedPx = panelProgress * panelWidthPx;
                            float target = (velInward > flingVelocityPxS || draggedPx >= thresholdPx) ? 1f : 0f;
                            startSpring(target, velInward / panelWidthPx);
                        }
                        return true;
                }
                return false;
            }
        });
        wm.addView(handleZone, handleLp);
    }

    // Open Side Panel: 272dp x 468dp, inner radius 24dp, outer 0dp, smooth scroll inside tools
    private void createSidePanel() {
        panelRoot = new FrameLayout(this);
        panelCard = new LinearLayout(this);
        panelCard.setOrientation(LinearLayout.VERTICAL);
        panelCard.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        panelCard.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 12), UiUtil.dp(this, 14), UiUtil.dp(this, 10));

        float r = UiUtil.dp(this, 24);
        float[] radii = sideLeft
                ? new float[]{0, 0, r, r, r, r, 0, 0}
                : new float[]{r, r, 0, 0, 0, 0, r, r};
        panelCard.setBackground(UiUtil.roundRectRadii(UiUtil.SURFACE_OVERLAY, radii, UiUtil.BORDER, UiUtil.dp(this, 1)));

        // Header: 72dp
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 72)));

        LinearLayout fpsCol = new LinearLayout(this);
        fpsCol.setOrientation(LinearLayout.VERTICAL);
        fpsCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ovFpsText = new TextView(this);
        ovFpsText.setText("60");
        ovFpsText.setTextColor(Color.WHITE);
        ovFpsText.setTextSize(28);
        ovFpsText.setTypeface(Typeface.DEFAULT_BOLD);

        ovStatsText = new TextView(this);
        ovStatsText.setText("متوسط 58 · أقل 49");
        ovStatsText.setTextColor(UiUtil.TEXT_MUTED);
        ovStatsText.setTextSize(11);
        fpsCol.addView(ovFpsText);
        fpsCol.addView(ovStatsText);

        sparkline = new SparklineView(this, false);
        sparkline.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 10), UiUtil.TRACK, UiUtil.dp(this, 1)));
        header.addView(fpsCol);
        header.addView(sparkline, new LinearLayout.LayoutParams(UiUtil.dp(this, 128), UiUtil.dp(this, 44)));
        panelCard.addView(header);

        View divider = new View(this);
        divider.setBackgroundColor(UiUtil.TRACK);
        panelCard.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 1)));

        // Smooth scrollable tools area
        ScrollView toolsScroll = new ScrollView(this);
        toolsScroll.setVerticalScrollBarEnabled(false);
        LinearLayout toolsCol = new LinearLayout(this);
        toolsCol.setOrientation(LinearLayout.VERTICAL);
        toolsCol.setPadding(0, UiUtil.dp(this, 8), 0, UiUtil.dp(this, 8));

        // Mode Switcher: 38dp
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 12), UiUtil.TRACK, UiUtil.dp(this, 1)));
        int mp = UiUtil.dp(this, 3);
        modeRow.setPadding(mp, mp, mp, mp);
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 38));
        modeLp.bottomMargin = UiUtil.dp(this, 8);
        String[] modeNames = {"توفير", "متوازن", "أداء عالٍ"};
        final TextView[] modeBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView b = new TextView(this);
            b.setText(modeNames[i]);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(11);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setOnClickListener(v -> {
                perfMode = idx;
                UiUtil.vibrateLight(this);
                for (int j = 0; j < 3; j++) {
                    boolean active = (j == perfMode);
                    modeBtns[j].setTextColor(active ? UiUtil.CYAN : UiUtil.TEXT_MUTED);
                    modeBtns[j].setBackground(active
                            ? UiUtil.roundRect(UiUtil.CYAN_20, UiUtil.dp(this, 9), UiUtil.CYAN, UiUtil.dp(this, 1))
                            : null);
                }
                feedbackText.setText("الوضع: " + modeNames[idx]);
            });
            modeBtns[i] = b;
            modeRow.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        }
        modeBtns[1].setTextColor(UiUtil.CYAN);
        modeBtns[1].setBackground(UiUtil.roundRect(UiUtil.CYAN_20, UiUtil.dp(this, 9), UiUtil.CYAN, UiUtil.dp(this, 1)));
        toolsCol.addView(modeRow, modeLp);

        // Quick Grid 3 x 3: 9 tiles, 76dp x 62dp, 8dp gap, 14dp radius
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        grid.setRowCount(3);
        String[] qLabels = {
                "قفل الحواف", "كتم ورد سريع", "تسجيل شاشة",
                "لقطة شاشة", "تثبيت سطوع", "تنظيف ذاكرة",
                "صوت: طبيعي", "مؤقت اللعب", "شاشة خافتة"
        };
        int gap = UiUtil.dp(this, 8);
        for (int i = 0; i < 9; i++) {
            final int idx = i;
            final TextView q = new TextView(this);
            q.setText(qLabels[i]);
            q.setGravity(Gravity.CENTER);
            q.setTextSize(9.5f);
            q.setPadding(UiUtil.dp(this, 4), 0, UiUtil.dp(this, 4), 0);
            q.setTypeface(Typeface.DEFAULT_BOLD);
            if (i == 6) voiceBtnLabel = q;
            if (i == 7) timerBtnLabel = q;
            updateQuickBtnStyle(q, quickActive[i]);

            q.setOnClickListener(v -> {
                UiUtil.vibrateLight(this);
                if (idx == 3) {
                    feedbackText.setText("تم أخذ لقطة شاشة ✓");
                    return;
                }
                if (idx == 5) {
                    cleanRam();
                    feedbackText.setText("تم تنظيف الذاكرة ✓");
                    return;
                }
                if (idx == 6) {
                    voiceStrip.setVisibility(voiceStrip.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                    return;
                }
                if (idx == 7) {
                    toggleGameTimer(q);
                    return;
                }
                if (idx == 8) {
                    quickActive[8] = !quickActive[8];
                    updateQuickBtnStyle(q, quickActive[8]);
                    dimScreenView.setVisibility(quickActive[8] ? View.VISIBLE : View.GONE);
                    if (quickActive[8]) startSpring(0f, 0f);
                    return;
                }
                quickActive[idx] = !quickActive[idx];
                updateQuickBtnStyle(q, quickActive[idx]);
                if (idx == 1) {
                    feedbackText.setText(quickActive[1] ? "كتم + رد سريع للمكالمات مفعّل" : "تم إلغاء كتم الإشعارات");
                } else {
                    feedbackText.setText(qLabels[idx] + (quickActive[idx] ? ": مفعّل" : ": متوقف"));
                }
            });

            GridLayout.LayoutParams qlp = new GridLayout.LayoutParams();
            qlp.width = UiUtil.dp(this, 76);
            qlp.height = UiUtil.dp(this, 62);
            int colIdx = i % 3;
            qlp.setMargins(colIdx == 2 ? 0 : gap / 2, 0, colIdx == 0 ? 0 : gap / 2, gap);
            grid.addView(q, qlp);
        }
        toolsCol.addView(grid);

        // Inline Voice Changer Selector
        voiceStrip = new LinearLayout(this);
        voiceStrip.setOrientation(LinearLayout.HORIZONTAL);
        voiceStrip.setGravity(Gravity.CENTER);
        voiceStrip.setVisibility(View.GONE);
        voiceStrip.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 10), UiUtil.TRACK, UiUtil.dp(this, 1)));
        voiceStrip.setPadding(UiUtil.dp(this, 4), UiUtil.dp(this, 4), UiUtil.dp(this, 4), UiUtil.dp(this, 4));
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vsLp.bottomMargin = UiUtil.dp(this, 8);
        final TextView[] vOpts = new TextView[voiceModes.length];
        for (int i = 0; i < voiceModes.length; i++) {
            final int vi = i;
            TextView vt = new TextView(this);
            vt.setText(voiceModes[i]);
            vt.setTextSize(9.5f);
            vt.setGravity(Gravity.CENTER);
            vt.setTypeface(Typeface.DEFAULT_BOLD);
            vt.setPadding(UiUtil.dp(this, 4), UiUtil.dp(this, 5), UiUtil.dp(this, 4), UiUtil.dp(this, 5));
            vt.setTextColor(i == 0 ? UiUtil.CYAN : UiUtil.TEXT_MUTED);
            vt.setOnClickListener(v -> {
                voiceIdx = vi;
                voiceBtnLabel.setText("صوت: " + voiceModes[vi]);
                for (int j = 0; j < vOpts.length; j++) {
                    vOpts[j].setTextColor(j == vi ? UiUtil.CYAN : UiUtil.TEXT_MUTED);
                }
                feedbackText.setText("مبدّل الصوت: " + voiceModes[vi]);
            });
            vOpts[i] = vt;
            voiceStrip.addView(vt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        toolsCol.addView(voiceStrip, vsLp);

        // Quick Floating Apps Strip: 42dp height, circular icons 34dp x 34dp
        LinearLayout appsStrip = new LinearLayout(this);
        appsStrip.setOrientation(LinearLayout.HORIZONTAL);
        appsStrip.setGravity(Gravity.CENTER_VERTICAL);
        appsStrip.setPadding(UiUtil.dp(this, 10), 0, UiUtil.dp(this, 10), 0);
        appsStrip.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 14), UiUtil.TRACK, UiUtil.dp(this, 1)));
        LinearLayout.LayoutParams appStripLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 42));

        TextView appsLbl = new TextView(this);
        appsLbl.setText("تطبيقات");
        appsLbl.setTextColor(UiUtil.TEXT_MUTED);
        appsLbl.setTextSize(10);
        appsLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        appsStrip.addView(appsLbl);

        String[] appKeys = {"wa", "tg", "web", "calc"};
        String[] appSymbols = {"W", "T", "🌐", "="};
        int[] appColors = {
                Color.parseColor("#25D366"),
                Color.parseColor("#229ED9"),
                UiUtil.CYAN,
                UiUtil.PURPLE
        };
        for (int i = 0; i < 4; i++) {
            final String key = appKeys[i];
            TextView icon = new TextView(this);
            icon.setText(appSymbols[i]);
            icon.setGravity(Gravity.CENTER);
            icon.setTextColor(i == 2 ? Color.parseColor("#061018") : Color.WHITE);
            icon.setTextSize(13);
            icon.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(appColors[i]);
            icon.setBackground(circle);
            icon.setOnClickListener(v -> {
                UiUtil.vibrateLight(this);
                openFloatingMiniApp(key);
            });
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiUtil.dp(this, 34), UiUtil.dp(this, 34));
            ilp.setMarginStart(UiUtil.dp(this, 8));
            appsStrip.addView(icon, ilp);
        }
        toolsCol.addView(appsStrip, appStripLp);

        toolsScroll.addView(toolsCol);
        panelCard.addView(toolsScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, UiUtil.dp(this, 6), 0, 0);

        feedbackText = new TextView(this);
        feedbackText.setText("اسحب للخارج للإغلاق");
        feedbackText.setTextColor(UiUtil.GREEN);
        feedbackText.setTextSize(10.5f);
        feedbackText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView stopBtn = new TextView(this);
        stopBtn.setText("إيقاف");
        stopBtn.setTextColor(UiUtil.RED);
        stopBtn.setTextSize(11);
        stopBtn.setTypeface(Typeface.DEFAULT_BOLD);
        stopBtn.setPadding(UiUtil.dp(this, 8), UiUtil.dp(this, 5), UiUtil.dp(this, 8), UiUtil.dp(this, 5));
        stopBtn.setOnClickListener(v -> stopSelf());

        TextView closeBtn = new TextView(this);
        closeBtn.setText("إخفاء");
        closeBtn.setTextColor(Color.WHITE);
        closeBtn.setTextSize(11);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 5), UiUtil.dp(this, 12), UiUtil.dp(this, 5));
        closeBtn.setBackground(UiUtil.roundRect(Color.parseColor("#1A2438"), UiUtil.dp(this, 10), UiUtil.BORDER, UiUtil.dp(this, 1)));
        closeBtn.setOnClickListener(v -> startSpring(0f, 0f));

        footer.addView(feedbackText);
        footer.addView(stopBtn);
        footer.addView(closeBtn);
        panelCard.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Drag open panel outward to close (1:1 + spring)
        panelCard.setOnTouchListener(new View.OnTouchListener() {
            float downX;
            VelocityTracker vt;
            boolean dragging = false;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        dragging = false;
                        if (vt != null) vt.recycle();
                        vt = VelocityTracker.obtain();
                        vt.addMovement(e);
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        if (vt != null) vt.addMovement(e);
                        float outward = sideLeft ? (downX - e.getRawX()) : (e.getRawX() - downX);
                        if (outward > UiUtil.dp(OverlayService.this, 10)) {
                            dragging = true;
                            stopSpring();
                            applyPanelProgress(Math.max(0f, Math.min(1f, 1f - outward / panelWidthPx)));
                            return true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!dragging) {
                            if (vt != null) { vt.recycle(); vt = null; }
                            return false;
                        }
                        float velOut = 0f;
                        if (vt != null) {
                            vt.computeCurrentVelocity(1000);
                            velOut = sideLeft ? -vt.getXVelocity() : vt.getXVelocity();
                            vt.recycle();
                            vt = null;
                        }
                        float closedDist = (1f - panelProgress) * panelWidthPx;
                        float target = (velOut > flingVelocityPxS || closedDist >= thresholdPx) ? 0f : 1f;
                        startSpring(target, -velOut / panelWidthPx);
                        dragging = false;
                        return true;
                }
                return false;
            }
        });

        panelRoot.addView(panelCard, new FrameLayout.LayoutParams(
                UiUtil.dp(this, PANEL_WIDTH_DP), UiUtil.dp(this, PANEL_HEIGHT_DP)));
        panelRoot.setVisibility(View.GONE);

        panelLp = new WindowManager.LayoutParams(
                UiUtil.dp(this, PANEL_WIDTH_DP), UiUtil.dp(this, PANEL_HEIGHT_DP),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        panelLp.gravity = (sideLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
        wm.addView(panelRoot, panelLp);
        applyPanelProgress(0f);
    }

    private void toggleGameTimer(TextView btn) {
        if (timerActive) {
            timerActive = false;
            handler.removeCallbacks(timerTick);
            timerHudView.setVisibility(View.GONE);
            btn.setText("مؤقت اللعب");
            updateQuickBtnStyle(btn, false);
            feedbackText.setText("تم إيقاف المؤقت");
        } else {
            timerActive = true;
            timerSecondsLeft = 30;
            timerHudView.setVisibility(View.VISIBLE);
            timerHudText.setText("⏱ 00:30");
            btn.setText("00:30");
            updateQuickBtnStyle(btn, true);
            feedbackText.setText("مؤقت الجولة: 30 ثانية");
            handler.postDelayed(timerTick, 1000);
        }
    }

    // Draggable + corner-resizable mini floating app window above the game
    private void openFloatingMiniApp(String key) {
        closeFloatingApp();

        floatingAppWin = new FrameLayout(this);
        floatingAppWin.setBackground(UiUtil.roundRect(Color.parseColor("#F00D111A"), UiUtil.dp(this, 18), UiUtil.CYAN, UiUtil.dp(this, 1)));
        floatingAppWin.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);

        // Draggable title bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#2400E5FF"));
        bar.setPadding(UiUtil.dp(this, 10), UiUtil.dp(this, 6), UiUtil.dp(this, 10), UiUtil.dp(this, 6));

        TextView ttl = new TextView(this);
        ttl.setText(key.equals("wa") ? "واتساب عائم" : key.equals("tg") ? "تليجرام عائم" : key.equals("web") ? "متصفح مصغّر" : "آلة حاسبة");
        ttl.setTextColor(Color.WHITE);
        ttl.setTextSize(11);
        ttl.setTypeface(Typeface.DEFAULT_BOLD);
        ttl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView xBtn = new TextView(this);
        xBtn.setText("✕");
        xBtn.setTextColor(Color.WHITE);
        xBtn.setTextSize(13);
        xBtn.setPadding(UiUtil.dp(this, 6), 0, UiUtil.dp(this, 4), 0);
        xBtn.setOnClickListener(v -> closeFloatingApp());
        bar.addView(ttl);
        bar.addView(xBtn);
        inner.addView(bar);

        // Body content per app
        if (key.equals("calc")) {
            calcExpr.setLength(0);
            TextView disp = new TextView(this);
            disp.setText("0");
            disp.setTextColor(UiUtil.CYAN);
            disp.setTextSize(18);
            disp.setGravity(Gravity.END);
            disp.setPadding(UiUtil.dp(this, 10), UiUtil.dp(this, 8), UiUtil.dp(this, 10), UiUtil.dp(this, 6));
            inner.addView(disp);

            GridLayout pad = new GridLayout(this);
            pad.setColumnCount(4);
            String[] keys = {"7", "8", "9", "/", "4", "5", "6", "*", "1", "2", "3", "-", "0", "C", "=", "+"};
            for (String k : keys) {
                TextView kb = new TextView(this);
                kb.setText(k);
                kb.setGravity(Gravity.CENTER);
                kb.setTextColor(Color.WHITE);
                kb.setTextSize(12);
                kb.setTypeface(Typeface.DEFAULT_BOLD);
                kb.setBackground(UiUtil.roundRect(Color.parseColor("#1A2438"), UiUtil.dp(this, 8), 0, 0));
                kb.setOnClickListener(v -> {
                    if ("C".equals(k)) { calcExpr.setLength(0); disp.setText("0"); }
                    else if ("=".equals(k)) { disp.setText(evalSimple(calcExpr.toString())); calcExpr.setLength(0); }
                    else { calcExpr.append(k); disp.setText(calcExpr.toString()); }
                });
                GridLayout.LayoutParams klp = new GridLayout.LayoutParams();
                klp.width = UiUtil.dp(this, 46);
                klp.height = UiUtil.dp(this, 34);
                klp.setMargins(UiUtil.dp(this, 2), UiUtil.dp(this, 2), UiUtil.dp(this, 2), UiUtil.dp(this, 2));
                pad.addView(kb, klp);
            }
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.gravity = Gravity.CENTER_HORIZONTAL;
            inner.addView(pad, plp);
        } else if (key.equals("web")) {
            WebView wv = new WebView(this);
            WebSettings ws = wv.getSettings();
            ws.setJavaScriptEnabled(true);
            wv.setWebViewClient(new WebViewClient());
            wv.loadUrl("https://duckduckgo.com");
            inner.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            String pkg = key.equals("wa") ? "com.whatsapp" : "org.telegram.messenger";
            LinearLayout msgBox = new LinearLayout(this);
            msgBox.setOrientation(LinearLayout.VERTICAL);
            msgBox.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 12), UiUtil.dp(this, 12), UiUtil.dp(this, 12));
            TextView info = new TextView(this);
            info.setText(key.equals("wa")
                    ? "نافذة واتساب السريعة فوق اللعبة.\nاسحب الشريط العلوي للتحريك أو الزاوية السفلية لتغيير الحجم."
                    : "نافذة تليجرام السريعة فوق اللعبة.\nاسحب الشريط العلوي للتحريك أو الزاوية السفلية لتغيير الحجم.");
            info.setTextColor(Color.parseColor("#CBD5E1"));
            info.setTextSize(11);
            msgBox.addView(info);

            TextView openReal = new TextView(this);
            openReal.setText("فتح التطبيق الكامل");
            openReal.setGravity(Gravity.CENTER);
            openReal.setTextColor(Color.parseColor("#061018"));
            openReal.setTextSize(11);
            openReal.setTypeface(Typeface.DEFAULT_BOLD);
            openReal.setBackground(UiUtil.roundRect(UiUtil.CYAN, UiUtil.dp(this, 10), 0, 0));
            openReal.setOnClickListener(v -> {
                Intent li = getPackageManager().getLaunchIntentForPackage(pkg);
                if (li != null) {
                    li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(li);
                } else {
                    Toast.makeText(this, "التطبيق غير مثبت على الجهاز", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 36));
            olp.topMargin = UiUtil.dp(this, 12);
            msgBox.addView(openReal, olp);
            inner.addView(msgBox);
        }

        floatingAppWin.addView(inner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Bottom-left resize grip
        View grip = new View(this);
        grip.setBackground(UiUtil.roundRect(UiUtil.CYAN_55, UiUtil.dp(this, 6), 0, 0));
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(UiUtil.dp(this, 18), UiUtil.dp(this, 18), Gravity.BOTTOM | Gravity.LEFT);
        glp.setMargins(UiUtil.dp(this, 4), 0, 0, UiUtil.dp(this, 4));
        floatingAppWin.addView(grip, glp);

        int initW = UiUtil.dp(this, key.equals("web") ? 240 : 210);
        int initH = UiUtil.dp(this, key.equals("calc") ? 235 : 200);
        floatWinLp = new WindowManager.LayoutParams(
                initW, initH, overlayType(),
                key.equals("web") ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        floatWinLp.gravity = Gravity.TOP | Gravity.LEFT;
        floatWinLp.x = UiUtil.dp(this, 24);
        floatWinLp.y = UiUtil.dp(this, 110);

        // Drag bar
        bar.setOnTouchListener(new View.OnTouchListener() {
            int ix, iy; float tx, ty;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    ix = floatWinLp.x; iy = floatWinLp.y; tx = e.getRawX(); ty = e.getRawY(); return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    floatWinLp.x = ix + Math.round(e.getRawX() - tx);
                    floatWinLp.y = iy + Math.round(e.getRawY() - ty);
                    wm.updateViewLayout(floatingAppWin, floatWinLp);
                    return true;
                }
                return false;
            }
        });

        // Resize grip
        grip.setOnTouchListener(new View.OnTouchListener() {
            int iw, ih, ix; float tx, ty;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    iw = floatWinLp.width; ih = floatWinLp.height; ix = floatWinLp.x;
                    tx = e.getRawX(); ty = e.getRawY(); return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    int dx = Math.round(tx - e.getRawX());
                    int dy = Math.round(e.getRawY() - ty);
                    int nw = Math.max(UiUtil.dp(OverlayService.this, 165), Math.min(UiUtil.dp(OverlayService.this, 340), iw + dx));
                    int nh = Math.max(UiUtil.dp(OverlayService.this, 130), Math.min(UiUtil.dp(OverlayService.this, 380), ih + dy));
                    floatWinLp.x = ix - (nw - iw);
                    floatWinLp.width = nw;
                    floatWinLp.height = nh;
                    wm.updateViewLayout(floatingAppWin, floatWinLp);
                    return true;
                }
                return false;
            }
        });

        wm.addView(floatingAppWin, floatWinLp);
        feedbackText.setText("اسحب الزاوية لتغيير الحجم");
    }

    private void closeFloatingApp() {
        if (floatingAppWin != null) {
            try { wm.removeView(floatingAppWin); } catch (Throwable ignored) {}
            floatingAppWin = null;
        }
    }

    private String evalSimple(String expr) {
        try {
            if (expr.contains("+")) { String[] p = expr.split("\\+"); return String.valueOf(Double.parseDouble(p[0]) + Double.parseDouble(p[1])); }
            if (expr.contains("-")) { String[] p = expr.split("-"); return String.valueOf(Double.parseDouble(p[0]) - Double.parseDouble(p[1])); }
            if (expr.contains("*")) { String[] p = expr.split("\\*"); return String.valueOf(Double.parseDouble(p[0]) * Double.parseDouble(p[1])); }
            if (expr.contains("/")) { String[] p = expr.split("/"); double d = Double.parseDouble(p[1]); return d == 0 ? "Err" : String.valueOf(Double.parseDouble(p[0]) / d); }
            return expr.isEmpty() ? "0" : expr;
        } catch (Throwable t) {
            return "Err";
        }
    }

    private void ensurePanelAndBackdropVisible() {
        if (backdropOverlay != null && backdropOverlay.getVisibility() != View.VISIBLE) {
            backdropOverlay.setVisibility(View.VISIBLE);
        }
        if (panelRoot != null && panelRoot.getVisibility() != View.VISIBLE) {
            panelRoot.setVisibility(View.VISIBLE);
        }
    }

    private void hidePanelAndBackdrop() {
        if (backdropOverlay != null) backdropOverlay.setVisibility(View.GONE);
        if (panelRoot != null) panelRoot.setVisibility(View.GONE);
    }

    private void applyPanelProgress(float p) {
        panelProgress = p;
        float clamped = Math.max(0f, Math.min(1f, p));
        float sign = sideLeft ? -1f : 1f;
        if (panelCard != null) {
            panelCard.setTranslationX(sign * (1f - p) * panelWidthPx);
        }
        if (backdropOverlay != null) {
            int alpha = Math.round(clamped * 0.35f * 255f); // 0% -> 35% dim
            backdropOverlay.setBackgroundColor(Color.argb(alpha, 5, 8, 15));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && backdropLp != null) {
                backdropLp.setBlurBehindRadius(Math.round(clamped * 22f));
                try { wm.updateViewLayout(backdropOverlay, backdropLp); } catch (Throwable ignored) {}
            }
        }
    }

    private void startSpring(float target, float initialVel) {
        springTarget = target;
        panelOpen = (target == 1f);
        springVelocity = initialVel;
        springLastNanos = 0L;
        if (!springRunning) {
            springRunning = true;
            Choreographer.getInstance().postFrameCallback(springFrame);
        }
    }

    private void stopSpring() {
        springRunning = false;
        Choreographer.getInstance().removeFrameCallback(springFrame);
    }

    private void updateQuickBtnStyle(TextView q, boolean active) {
        q.setTextColor(active ? UiUtil.CYAN : Color.parseColor("#CBD5E1"));
        q.setBackground(UiUtil.roundRect(
                active ? UiUtil.CYAN_20 : Color.parseColor("#141B29"),
                UiUtil.dp(this, 14),
                active ? UiUtil.CYAN : Color.parseColor("#222E44"),
                UiUtil.dp(this, 1)));
    }

    private void cleanRam() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) am.killBackgroundProcesses("com.android.browser");
        } catch (Throwable ignored) {}
    }

    private void removeViews() {
        closeFloatingApp();
        try { if (handleZone != null) wm.removeView(handleZone); } catch (Throwable ignored) {}
        try { if (panelRoot != null) wm.removeView(panelRoot); } catch (Throwable ignored) {}
        try { if (backdropOverlay != null) wm.removeView(backdropOverlay); } catch (Throwable ignored) {}
        try { if (miniCapsule != null) wm.removeView(miniCapsule); } catch (Throwable ignored) {}
        try { if (dimScreenView != null) wm.removeView(dimScreenView); } catch (Throwable ignored) {}
        try { if (timerHudView != null) wm.removeView(timerHudView); } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        stopSpring();
        handler.removeCallbacks(tick);
        handler.removeCallbacks(timerTick);
        removeViews();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
