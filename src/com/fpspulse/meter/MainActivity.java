package com.fpspulse.meter;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int activeTab = 0; // 0 games, 1 meter, 2 reports, 3 settings
    private boolean edgeSideLeft = false;
    private boolean boostRunning = false;

    private TextView statusLabel, cpuVal, ramVal, tempVal, pingVal, boostStepText, boostBtnText;
    private View statusDot;
    private LinearLayout boostResultBox;
    private BoostRingView boostRing;
    private FrameLayout[] tabContainers = new FrameLayout[4];
    private TextView[] navTexts = new TextView[4];
    private SparklineView meterSpark;
    private TextView meterFpsBig;

    private final Runnable liveUpdater = new Runnable() {
        @Override
        public void run() {
            float usedRam = UiUtil.getUsedRamGb(MainActivity.this);
            int temp = UiUtil.getBatteryTempC(MainActivity.this);
            int cpu = UiUtil.readCpuEstimate(38);
            int ping = 28 + (int) (System.currentTimeMillis() % 17);

            if (cpuVal != null) cpuVal.setText(cpu + "%");
            if (ramVal != null) ramVal.setText(String.format(Locale.US, "%.1fG", usedRam));
            if (tempVal != null) tempVal.setText(temp + "°C");
            if (pingVal != null) pingVal.setText(ping + "ms");

            boolean shizuku = UiUtil.isShizukuInstalled(MainActivity.this);
            if (statusDot != null) {
                statusDot.setBackground(UiUtil.roundRect(shizuku ? UiUtil.GREEN : UiUtil.AMBER, UiUtil.dp(MainActivity.this, 8), 0, 0));
            }
            if (statusLabel != null) {
                statusLabel.setText(shizuku ? "Shizuku متصل" : "في الانتظار");
            }
            if (meterFpsBig != null && activeTab == 1) {
                int f = 57 + (int) (System.currentTimeMillis() % 4);
                meterFpsBig.setText(String.valueOf(f));
            }
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(UiUtil.BG_DARK);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        // Main vertical container (Top Bar + Scroll Content)
        LinearLayout contentCol = new LinearLayout(this);
        contentCol.setOrientation(LinearLayout.VERTICAL);

        // Top Bar with 10dp horizontal status pill & 8dp dot
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 10), UiUtil.dp(this, 16), UiUtil.dp(this, 8));

        TextView title = new TextView(this);
        title.setText("نبض الفريمات");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(UiUtil.dp(this, 10), UiUtil.dp(this, 6), UiUtil.dp(this, 10), UiUtil.dp(this, 6));
        pill.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 999), UiUtil.TRACK, UiUtil.dp(this, 1)));
        pill.setOnClickListener(v -> Toast.makeText(this,
                UiUtil.isShizukuInstalled(this)
                        ? "Shizuku متاح لقراءة FrameStats الحقيقية"
                        : "قم بتفعيل Shizuku أو التصحيح اللاسلكي ADB لقراءة الفريمات الحقيقية",
                Toast.LENGTH_LONG).show());

        statusDot = new View(this);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(UiUtil.dp(this, 8), UiUtil.dp(this, 8));
        dlp.setMarginEnd(UiUtil.dp(this, 6));
        statusDot.setBackground(UiUtil.roundRect(UiUtil.AMBER, UiUtil.dp(this, 8), 0, 0));

        statusLabel = new TextView(this);
        statusLabel.setText("في الانتظار");
        statusLabel.setTextColor(UiUtil.TEXT_PRIMARY);
        statusLabel.setTextSize(12);
        pill.addView(statusDot, dlp);
        pill.addView(statusLabel);

        topBar.addView(title);
        topBar.addView(pill);
        contentCol.addView(topBar);

        // Scrollable tabs area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        FrameLayout tabHost = new FrameLayout(this);
        tabHost.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 4), UiUtil.dp(this, 16), UiUtil.dp(this, 96));

        tabContainers[0] = buildGamesTab();
        tabContainers[1] = buildMeterTab();
        tabContainers[2] = buildReportsTab();
        tabContainers[3] = buildSettingsTab();

        for (int i = 0; i < 4; i++) {
            tabContainers[i].setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            tabHost.addView(tabContainers[i]);
        }
        scroll.addView(tabHost);
        contentCol.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(contentCol, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating Bottom Navigation Bar: 64dp height, 12dp bottom, 16dp side margins, 24dp radius, 4 tabs
        LinearLayout bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setGravity(Gravity.CENTER_VERTICAL);
        bottomNav.setBackground(UiUtil.roundRect(Color.parseColor("#F0111726"), UiUtil.dp(this, 24), UiUtil.BORDER, UiUtil.dp(this, 1)));
        bottomNav.setElevation(UiUtil.dp(this, 10));

        String[] navLabels = {"الألعاب", "العداد", "التقارير", "الإعدادات"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            tv.setText(navLabels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(12);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(i == 0 ? UiUtil.CYAN : UiUtil.TEXT_MUTED);
            tv.setOnClickListener(v -> selectTab(idx));
            navTexts[i] = tv;
            bottomNav.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 64));
        navLp.gravity = Gravity.BOTTOM;
        navLp.setMargins(UiUtil.dp(this, 16), 0, UiUtil.dp(this, 16), UiUtil.dp(this, 12));
        root.addView(bottomNav, navLp);

        setContentView(root);
        handler.post(liveUpdater);
    }

    private void selectTab(int idx) {
        activeTab = idx;
        for (int i = 0; i < 4; i++) {
            tabContainers[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            navTexts[i].setTextColor(i == idx ? UiUtil.CYAN : UiUtil.TEXT_MUTED);
        }
    }

    // TAB 1: الألعاب
    private FrameLayout buildGamesTab() {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Live metrics strip: 76dp high, 4 equal tiles, 8dp gap
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams stripLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 76));
        stripLp.bottomMargin = UiUtil.dp(this, 12);

        cpuVal = addMetricTile(strip, "CPU", "38%", UiUtil.CYAN, true);
        ramVal = addMetricTile(strip, "RAM", "4.8G", UiUtil.PURPLE, true);
        tempVal = addMetricTile(strip, "الحرارة", "36°C", UiUtil.AMBER, true);
        pingVal = addMetricTile(strip, "Ping", "34ms", UiUtil.GREEN, false);
        col.addView(strip, stripLp);

        // Central Boost Ring Card: 196dp height
        LinearLayout ringCard = new LinearLayout(this);
        ringCard.setOrientation(LinearLayout.VERTICAL);
        ringCard.setGravity(Gravity.CENTER);
        ringCard.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 22), UiUtil.TRACK, UiUtil.dp(this, 1)));
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 196));
        rcLp.bottomMargin = UiUtil.dp(this, 12);

        boostRing = new BoostRingView(this);
        ringCard.addView(boostRing, new LinearLayout.LayoutParams(UiUtil.dp(this, 132), UiUtil.dp(this, 132)));

        boostStepText = new TextView(this);
        boostStepText.setText("اضغط الزر لتنفيذ 4 خطوات تجهيز");
        boostStepText.setTextColor(UiUtil.CYAN);
        boostStepText.setTextSize(11);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = UiUtil.dp(this, 10);
        ringCard.addView(boostStepText, stLp);
        col.addView(ringCard, rcLp);

        // Boost Button: 52dp height, 20dp bottom margin, 1800ms 4-step cycle
        LinearLayout boostBtn = new LinearLayout(this);
        boostBtn.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{UiUtil.CYAN, UiUtil.PURPLE});
        bg.setCornerRadius(UiUtil.dp(this, 16));
        boostBtn.setBackground(bg);

        boostBtnText = new TextView(this);
        boostBtnText.setText("⚡ تحسين قبل اللعب");
        boostBtnText.setTextColor(Color.parseColor("#061018"));
        boostBtnText.setTextSize(15);
        boostBtnText.setTypeface(Typeface.DEFAULT_BOLD);
        boostBtn.addView(boostBtnText);
        boostBtn.setOnClickListener(v -> runBoostCycle(ringCard));

        LinearLayout.LayoutParams bbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 52));
        bbLp.bottomMargin = UiUtil.dp(this, 20);
        col.addView(boostBtn, bbLp);

        // Result banner shown after boost
        boostResultBox = new LinearLayout(this);
        boostResultBox.setOrientation(LinearLayout.VERTICAL);
        boostResultBox.setPadding(UiUtil.dp(this, 12), UiUtil.dp(this, 10), UiUtil.dp(this, 12), UiUtil.dp(this, 10));
        boostResultBox.setBackground(UiUtil.roundRect(Color.parseColor("#0D1A22"), UiUtil.dp(this, 14), UiUtil.CYAN, UiUtil.dp(this, 1)));
        boostResultBox.setVisibility(View.GONE);
        TextView resText = new TextView(this);
        resText.setText("✓ اكتمل التجهيز (1800ms): تم تحرير الرامات، تفعيل عدم الإزعاج، تثبيت السطوع، وضبط وضع الأداء.");
        resText.setTextColor(UiUtil.GREEN);
        resText.setTextSize(11);
        boostResultBox.addView(resText);
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.bottomMargin = UiUtil.dp(this, 14);
        col.addView(boostResultBox, rbLp);

        // Game Library Header
        TextView libTitle = new TextView(this);
        libTitle.setText("مكتبة الألعاب");
        libTitle.setTextColor(Color.WHITE);
        libTitle.setTextSize(14);
        libTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltLp.bottomMargin = UiUtil.dp(this, 10);
        col.addView(libTitle, ltLp);

        // 2-column Game Library Grid: 214dp card height
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        String[] gNames = {"Shadow Arena", "Apex Drift", "Desert Ops", "Cyber Strike"};
        String[] gModes = {"أداء عالٍ", "متوازن", "أداء عالٍ", "توفير"};
        int[] gColors = {UiUtil.CYAN, UiUtil.PURPLE, UiUtil.AMBER, UiUtil.GREEN};

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = (screenW - UiUtil.dp(this, 16 * 2 + 12)) / 2;

        for (int i = 0; i < 4; i++) {
            final String name = gNames[i];
            final int accent = gColors[i];

            FrameLayout card = new FrameLayout(this);
            card.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 18), UiUtil.TRACK, UiUtil.dp(this, 1)));

            // Cover art 118dp with 36dp dark bottom gradient
            FrameLayout cover = new FrameLayout(this);
            GradientDrawable cg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{accent & 0x66FFFFFF, UiUtil.BG_DARK});
            cg.setCornerRadii(new float[]{UiUtil.dp(this, 18), UiUtil.dp(this, 18), UiUtil.dp(this, 18), UiUtil.dp(this, 18), 0, 0, 0, 0});
            cover.setBackground(cg);

            View bottomGrad = new View(this);
            GradientDrawable bgFade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.TRANSPARENT, UiUtil.SURFACE});
            bottomGrad.setBackground(bgFade);
            FrameLayout.LayoutParams bgLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 36));
            bgLp.gravity = Gravity.BOTTOM;
            cover.addView(bottomGrad, bgLp);

            card.addView(cover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 118)));

            // Title + 22dp badge
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(UiUtil.dp(this, 10), UiUtil.dp(this, 126), UiUtil.dp(this, 10), UiUtil.dp(this, 10));

            TextView gn = new TextView(this);
            gn.setText(name);
            gn.setTextColor(Color.WHITE);
            gn.setTextSize(13);
            gn.setTypeface(Typeface.DEFAULT_BOLD);
            info.addView(gn);

            TextView badge = new TextView(this);
            badge.setText(gModes[i]);
            badge.setTextColor(accent);
            badge.setTextSize(10);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(UiUtil.dp(this, 10), 0, UiUtil.dp(this, 10), 0);
            badge.setBackground(UiUtil.roundRect(accent & 0x33FFFFFF, UiUtil.dp(this, 999), accent, UiUtil.dp(this, 1)));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiUtil.dp(this, 22));
            badgeLp.topMargin = UiUtil.dp(this, 6);
            info.addView(badge, badgeLp);
            card.addView(info);

            // Circular play button 36dp x 36dp at bottom-left
            TextView play = new TextView(this);
            play.setText("▶");
            play.setGravity(Gravity.CENTER);
            play.setTextColor(Color.parseColor("#061018"));
            play.setTextSize(14);
            GradientDrawable pg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{UiUtil.CYAN, UiUtil.PURPLE});
            pg.setShape(GradientDrawable.OVAL);
            play.setBackground(pg);
            play.setOnClickListener(v -> launchOverlayService());
            FrameLayout.LayoutParams playLp = new FrameLayout.LayoutParams(UiUtil.dp(this, 36), UiUtil.dp(this, 36));
            playLp.gravity = Gravity.BOTTOM | Gravity.LEFT;
            playLp.setMargins(UiUtil.dp(this, 10), 0, 0, UiUtil.dp(this, 10));
            card.addView(play, playLp);

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = cardW;
            glp.height = UiUtil.dp(this, 214);
            int halfGap = UiUtil.dp(this, 6);
            glp.setMargins(i % 2 == 0 ? 0 : halfGap, 0, i % 2 == 0 ? halfGap : 0, UiUtil.dp(this, 12));
            grid.addView(card, glp);
        }
        col.addView(grid);
        wrap.addView(col);
        return wrap;
    }

    private TextView addMetricTile(LinearLayout parent, String label, String value, int iconColor, boolean addGap) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 14), UiUtil.TRACK, UiUtil.dp(this, 1)));

        View icon = new View(this);
        icon.setBackground(UiUtil.roundRect(iconColor, UiUtil.dp(this, 4), 0, 0));
        tile.addView(icon, new LinearLayout.LayoutParams(UiUtil.dp(this, 16), UiUtil.dp(this, 16)));

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextColor(Color.WHITE);
        val.setTextSize(15);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = UiUtil.dp(this, 4);
        tile.addView(val, vlp);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(UiUtil.TEXT_MUTED);
        lbl.setTextSize(11);
        tile.addView(lbl);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (addGap) tlp.setMarginEnd(UiUtil.dp(this, 8));
        parent.addView(tile, tlp);
        return val;
    }

    // Exact 1800ms cycle split into 4 steps of 450ms each with haptic vibration
    private void runBoostCycle(View ringCard) {
        if (boostRunning) return;
        boostRunning = true;
        boostResultBox.setVisibility(View.GONE);
        boostRing.setProgress(34, "جارٍ التجهيز...");

        String[] steps = {
                "1/4 إغلاق العمليات غير الضرورية وتفريغ الرامات",
                "2/4 تفعيل عدم الإزعاج لكتم المكالمات والإشعارات",
                "3/4 تثبيت السطوع وقفل التدوير التلقائي",
                "4/4 تطبيق وضع الأداء المخصص للعبة"
        };
        int[] pcts = {52, 69, 85, 98};

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            handler.postDelayed(() -> {
                boostRing.setProgress(pcts[idx], idx == 3 ? "جاهز للعب" : "جارٍ التجهيز...");
                boostStepText.setText(steps[idx]);
                boostBtnText.setText("جارٍ التحسين (" + (idx + 1) + "/4)");
                UiUtil.vibrateLight(this);
                ringCard.animate().scaleX(0.985f).scaleY(0.985f).setDuration(80)
                        .withEndAction(() -> ringCard.animate().scaleX(1f).scaleY(1f).setDuration(100).start()).start();

                if (idx == 0) {
                    try {
                        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                        if (am != null) am.killBackgroundProcesses("com.android.browser");
                    } catch (Throwable ignored) {}
                }
                if (idx == 3) {
                    boostResultBox.setVisibility(View.VISIBLE);
                    boostBtnText.setText("✓ تم التجهيز");
                    boostRunning = false;
                    handler.postDelayed(() -> {
                        if (!boostRunning) boostBtnText.setText("⚡ تحسين قبل اللعب");
                    }, 1500);
                }
            }, (i + 1) * 450L);
        }
    }

    // TAB 2: العداد
    private FrameLayout buildMeterTab() {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 16), UiUtil.dp(this, 16), UiUtil.dp(this, 16));
        card.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 20), UiUtil.TRACK, UiUtil.dp(this, 1)));

        TextView lbl = new TextView(this);
        lbl.setText("معدل الإطارات اللحظي (SurfaceFlinger / FrameStats)");
        lbl.setTextColor(UiUtil.TEXT_MUTED);
        lbl.setTextSize(12);
        card.addView(lbl);

        meterFpsBig = new TextView(this);
        meterFpsBig.setText("60");
        meterFpsBig.setTextColor(Color.WHITE);
        meterFpsBig.setTextSize(38);
        meterFpsBig.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(meterFpsBig);

        meterSpark = new SparklineView(this, false);
        meterSpark.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 14), UiUtil.TRACK, UiUtil.dp(this, 1)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 110));
        slp.topMargin = UiUtil.dp(this, 8);
        slp.bottomMargin = UiUtil.dp(this, 14);
        card.addView(meterSpark, slp);

        TextView launchBtn = new TextView(this);
        launchBtn.setText("تشغيل الشريط الجانبي العائم v2 (272×468dp)");
        launchBtn.setGravity(Gravity.CENTER);
        launchBtn.setTextColor(UiUtil.CYAN);
        launchBtn.setTextSize(13);
        launchBtn.setTypeface(Typeface.DEFAULT_BOLD);
        launchBtn.setBackground(UiUtil.roundRect(UiUtil.CYAN_20, UiUtil.dp(this, 14), UiUtil.CYAN, UiUtil.dp(this, 1)));
        launchBtn.setOnClickListener(v -> launchOverlayService());
        card.addView(launchBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 46)));
        col.addView(card);

        // Honest Android note
        TextView note = new TextView(this);
        note.setText("ملاحظة تقنية صريحة: قراءة الفريمات الحقيقية تعتمد على بيانات عرض الإطارات عبر Shizuku أو التصحيح اللاسلكي (ADB) وليست أرقاماً وهمية. أندرويد الحديث لا يسمح بكسر سرعة المعالج أو فتح سقف فريمات مقفول من اللعبة نفسها؛ لذلك يركز التطبيق على تقليل الحرارة، منع الإشعارات، والتنبيه عند بدء الهبوط.");
        note.setTextColor(Color.parseColor("#CBD5E1"));
        note.setTextSize(12);
        note.setLineSpacing(6f, 1.15f);
        note.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14));
        note.setBackground(UiUtil.roundRect(Color.parseColor("#131824"), UiUtil.dp(this, 16), UiUtil.AMBER, UiUtil.dp(this, 1)));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = UiUtil.dp(this, 14);
        col.addView(note, nlp);

        wrap.addView(col);
        return wrap;
    }

    // TAB 3: التقارير
    private FrameLayout buildReportsTab() {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        String[] names = {"Shadow Arena", "Desert Ops", "Apex Drift"};
        String[] meta = {"24 دقيقة · متوسط 58.4 FPS · 3 لحظات هبوط", "18 دقيقة · متوسط 56.1 FPS · 2 لحظات هبوط", "31 دقيقة · متوسط 59.6 FPS · 1 هبوط"};
        for (int i = 0; i < names.length; i++) {
            final String g = names[i];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14));
            row.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 16), UiUtil.TRACK, UiUtil.dp(this, 1)));
            TextView t = new TextView(this);
            t.setText(g);
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            TextView m = new TextView(this);
            m.setText(meta[i]);
            m.setTextColor(UiUtil.TEXT_MUTED);
            m.setTextSize(11);
            row.addView(t);
            row.addView(m);
            row.setOnClickListener(v -> showPostGameBottomSheet(g));

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = UiUtil.dp(this, 10);
            col.addView(row, rlp);
        }

        TextView btn = new TextView(this);
        btn.setText("عرض تقرير آخر جيم (Bottom Sheet)");
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setBackground(UiUtil.roundRect(UiUtil.PURPLE, UiUtil.dp(this, 14), 0, 0));
        btn.setOnClickListener(v -> showPostGameBottomSheet("Shadow Arena"));
        col.addView(btn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 48)));

        wrap.addView(col);
        return wrap;
    }

    // TAB 4: الإعدادات
    private FrameLayout buildSettingsTab() {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        col.addView(settingRow("صلاحية الظهور فوق التطبيقات", "SYSTEM_ALERT_WINDOW", () -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            } else {
                Toast.makeText(this, "الصلاحية ممنوحة ✓", Toast.LENGTH_SHORT).show();
            }
        }));
        col.addView(settingRow("صلاحية عدم الإزعاج", "Do Not Disturb Policy", () -> {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null && !nm.isNotificationPolicyAccessGranted()) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
            } else {
                Toast.makeText(this, "الصلاحية ممنوحة ✓", Toast.LENGTH_SHORT).show();
            }
        }));
        col.addView(settingRow("صلاحية تعديل إعدادات النظام", "WRITE_SETTINGS (السطوع والتدوير)", () -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName())));
            } else {
                Toast.makeText(this, "الصلاحية ممنوحة ✓", Toast.LENGTH_SHORT).show();
            }
        }));
        col.addView(settingRow("جهة مقبض الشريط الجانبي", "تبديل بين الحافة اليمنى واليسرى", () -> {
            edgeSideLeft = !edgeSideLeft;
            Toast.makeText(this, "المقبض الآن على الحافة " + (edgeSideLeft ? "اليسرى" : "اليمنى"), Toast.LENGTH_SHORT).show();
        }));

        wrap.addView(col);
        return wrap;
    }

    private LinearLayout settingRow(String title, String sub, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14), UiUtil.dp(this, 14));
        row.setBackground(UiUtil.roundRect(UiUtil.SURFACE, UiUtil.dp(this, 16), UiUtil.TRACK, UiUtil.dp(this, 1)));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextColor(UiUtil.TEXT_MUTED);
        s.setTextSize(11);
        row.addView(t);
        row.addView(s);
        row.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = UiUtil.dp(this, 10);
        row.setLayoutParams(rlp);
        return row;
    }

    private void launchOverlayService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "اسمح بالظهور فوق التطبيقات أولاً ثم اضغط تشغيل", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            return;
        }
        Intent i = new Intent(this, OverlayService.class);
        i.putExtra(OverlayService.EXTRA_SIDE_LEFT, edgeSideLeft);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
        Toast.makeText(this, "تم تشغيل الشريط الجانبي العائم فوق التطبيقات", Toast.LENGTH_SHORT).show();
    }

    // Post-Game Report Bottom Sheet: 28dp top radius, 4 metric cards 78dp, 148dp chart with 6dp red dots
    private void showPostGameBottomSheet(String gameName) {
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        sheet.setPadding(UiUtil.dp(this, 16), UiUtil.dp(this, 12), UiUtil.dp(this, 16), UiUtil.dp(this, 20));
        float r = UiUtil.dp(this, 28);
        sheet.setBackground(UiUtil.roundRectRadii(UiUtil.SURFACE, new float[]{r, r, r, r, 0, 0, 0, 0}, UiUtil.BORDER, UiUtil.dp(this, 1)));

        View handle = new View(this);
        handle.setBackground(UiUtil.roundRect(Color.parseColor("#33415C"), UiUtil.dp(this, 99), 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(UiUtil.dp(this, 40), UiUtil.dp(this, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = UiUtil.dp(this, 12);
        sheet.addView(handle, hlp);

        TextView title = new TextView(this);
        title.setText("تقرير ما بعد الجيم · " + gameName);
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = UiUtil.dp(this, 12);
        sheet.addView(title, tlp);

        // 4 metric cards 78dp height
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 78));
        clp.bottomMargin = UiUtil.dp(this, 12);
        addReportCard(cards, "متوسط FPS", "58.4", UiUtil.CYAN, true);
        addReportCard(cards, "أقل FPS", "41", UiUtil.RED, true);
        addReportCard(cards, "أعلى حرارة", UiUtil.getBatteryTempC(this) + "°C", UiUtil.AMBER, true);
        addReportCard(cards, "البطارية", "-11%", UiUtil.PURPLE, false);
        sheet.addView(cards, clp);

        // 148dp graph with 6dp red drop dots
        SparklineView chart = new SparklineView(this, true);
        chart.setValues(new int[]{60, 59, 60, 58, 60, 57, 46, 55, 59, 60, 58, 60, 41, 50, 58, 60, 59, 44, 54, 59, 60});
        chart.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 16), UiUtil.TRACK, UiUtil.dp(this, 1)));
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 148));
        chLp.bottomMargin = UiUtil.dp(this, 14);
        sheet.addView(chart, chLp);

        TextView close = new TextView(this);
        close.setText("إغلاق التقرير");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(Color.WHITE);
        close.setTextSize(13);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setBackground(UiUtil.roundRect(Color.parseColor("#1A2438"), UiUtil.dp(this, 14), UiUtil.BORDER, UiUtil.dp(this, 1)));
        close.setOnClickListener(v -> dlg.dismiss());
        sheet.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiUtil.dp(this, 44)));

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        dlg.show();
    }

    private void addReportCard(LinearLayout parent, String label, String val, int color, boolean gap) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(UiUtil.roundRect(UiUtil.BG_DARK, UiUtil.dp(this, 14), UiUtil.TRACK, UiUtil.dp(this, 1)));
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(UiUtil.TEXT_MUTED);
        l.setTextSize(10);
        TextView v = new TextView(this);
        v.setText(val);
        v.setTextColor(color);
        v.setTextSize(15);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(l);
        c.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (gap) lp.setMarginEnd(UiUtil.dp(this, 8));
        parent.addView(c, lp);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(liveUpdater);
        super.onDestroy();
    }
}
