package com.fpspulse.meter;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

public class BoostRingView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pctPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private int percent = 82;
    private String subtitle = "جاهز للعب";

    public BoostRingView(Context ctx) {
        super(ctx);
        float stroke = UiUtil.dp(ctx, 10);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(UiUtil.TRACK);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);

        pctPaint.setColor(Color.WHITE);
        pctPaint.setTextAlign(Paint.Align.CENTER);
        pctPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        pctPaint.setTextSize(UiUtil.dp(ctx, 28));

        subPaint.setColor(Color.parseColor("#9BA8C0"));
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTextSize(UiUtil.dp(ctx, 12));
    }

    public void setProgress(int pct, String sub) {
        this.percent = Math.max(0, Math.min(100, pct));
        if (sub != null) this.subtitle = sub;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float stroke = trackPaint.getStrokeWidth();
        float pad = stroke / 2f + UiUtil.dp(getContext(), 2);
        oval.set(pad, pad, w - pad, h - pad);
        SweepGradient grad = new SweepGradient(w / 2f, h / 2f,
                new int[]{UiUtil.CYAN, UiUtil.PURPLE, UiUtil.CYAN},
                new float[]{0f, 0.55f, 1f});
        arcPaint.setShader(grad);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;

        canvas.drawOval(oval, trackPaint);

        canvas.save();
        canvas.rotate(-90f, cx, cy);
        float sweep = 360f * (percent / 100f);
        canvas.drawArc(oval, 0f, sweep, false, arcPaint);
        canvas.restore();

        canvas.drawText(percent + "%", cx, cy + UiUtil.dp(getContext(), 4), pctPaint);
        canvas.drawText(subtitle, cx, cy + UiUtil.dp(getContext(), 22), subPaint);
    }
}
