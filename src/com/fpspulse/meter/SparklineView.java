package com.fpspulse.meter;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

public class SparklineView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    private int[] values;
    private boolean showDrops;
    private int dropThreshold = 47;

    public SparklineView(Context ctx, boolean showDrops) {
        super(ctx);
        this.showDrops = showDrops;

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(UiUtil.dp(ctx, 2));
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setColor(UiUtil.CYAN);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(Color.parseColor("#2E00E5FF")); // 18% opacity

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(UiUtil.RED);

        dotGlowPaint.setStyle(Paint.Style.FILL);
        dotGlowPaint.setColor(Color.parseColor("#40FF5252"));

        this.values = new int[]{58, 59, 60, 57, 59, 60, 55, 58, 60, 59, 57, 60};
    }

    public void setValues(int[] vals) {
        if (vals != null && vals.length >= 2) {
            this.values = vals;
            invalidate();
        }
    }

    public void setShowDrops(boolean showDrops, int threshold) {
        this.showDrops = showDrops;
        this.dropThreshold = threshold;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (values == null || values.length < 2) return;

        float w = getWidth();
        float h = getHeight();
        float padTop = UiUtil.dp(getContext(), 6);
        float padBottom = UiUtil.dp(getContext(), 6);
        float minV = 35f;
        float maxV = 65f;

        linePath.reset();
        fillPath.reset();

        float step = w / (values.length - 1f);
        for (int i = 0; i < values.length; i++) {
            float x = i * step;
            float norm = (values[i] - minV) / (maxV - minV);
            norm = Math.max(0f, Math.min(1f, norm));
            float y = h - padBottom - norm * (h - padTop - padBottom);
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, h);
                fillPath.lineTo(x, y);
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }
        fillPath.lineTo(w, h);
        fillPath.close();

        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(linePath, linePaint);

        if (showDrops) {
            float rDot = UiUtil.dp(getContext(), 3); // 6dp diameter
            float rGlow = UiUtil.dp(getContext(), 6);
            for (int i = 0; i < values.length; i++) {
                if (values[i] <= dropThreshold) {
                    float x = i * step;
                    float norm = (values[i] - minV) / (maxV - minV);
                    norm = Math.max(0f, Math.min(1f, norm));
                    float y = h - padBottom - norm * (h - padTop - padBottom);
                    canvas.drawCircle(x, y, rGlow, dotGlowPaint);
                    canvas.drawCircle(x, y, rDot, dotPaint);
                }
            }
        }
    }
}
