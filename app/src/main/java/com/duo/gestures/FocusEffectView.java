package com.duo.gestures;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Transient full-screen overlay drawn on the display that just became the focused display:
 * a pulsing glowing border plus a centred badge ("焦点已切到下屏 / 上屏").
 */
public class FocusEffectView extends View {

    private static final int ACCENT = 0xFF5B8CFF;

    private final String label;

    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF pillRect = new RectF();

    private ValueAnimator animator;
    private float t = 0f;

    public FocusEffectView(Context c, int displayId) {
        super(c);
        label = "焦点已切到" + Util.displayName(displayId);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void start(long durationMs) {
        cancel();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            t = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    public void cancel() {
        if (animator != null) {
            try { animator.cancel(); } catch (Throwable ignored) { }
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        Context c = getContext();

        float in = Math.min(1f, t / 0.12f);
        float out = Math.min(1f, (1f - t) / 0.28f);
        float alpha = Math.max(0f, Math.min(in, out));
        if (alpha <= 0f) return;
        float pulse = 0.8f + 0.2f * (float) Math.abs(Math.sin(t * Math.PI * 3));
        float closed = Math.min(1f, t / 0.30f);
        float inset = Util.dp(c, 26) * (1f - closed) + Util.dp(c, 8);
        float radius = Util.dp(c, 30);
        rect.set(inset, inset, w - inset, h - inset);

        // glowing border (soft wide strokes + crisp core)
        glow.setStyle(Paint.Style.STROKE);
        glow.setColor(ACCENT);
        glow.setStrokeWidth(Util.dp(c, 22));
        glow.setAlpha((int) (28 * alpha * pulse));
        canvas.drawRoundRect(rect, radius, radius, glow);
        glow.setStrokeWidth(Util.dp(c, 12));
        glow.setAlpha((int) (72 * alpha * pulse));
        canvas.drawRoundRect(rect, radius, radius, glow);

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(ACCENT);
        stroke.setStrokeWidth(Util.dp(c, 4));
        stroke.setAlpha((int) (235 * alpha));
        canvas.drawRoundRect(rect, radius, radius, stroke);

        // centered badge
        text.setTextSize(Util.sp(c, 17));
        text.setFakeBoldText(true);
        text.setColor(0xFFFFFFFF);
        text.setAlpha((int) (255 * alpha));
        float tw = text.measureText(label);
        float dotR = Util.dp(c, 5);
        float dotGap = Util.dp(c, 10);
        float ph = Util.dp(c, 46);
        float pw = tw + dotR * 2 + dotGap + Util.dp(c, 44);
        float cx = w / 2f;
        float cy = h / 2f;
        pillRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);

        pill.setColor(0xEE0F1727);
        pill.setAlpha((int) (238 * alpha));
        canvas.drawRoundRect(pillRect, ph / 2f, ph / 2f, pill);

        pillStroke.setStyle(Paint.Style.STROKE);
        pillStroke.setColor(ACCENT);
        pillStroke.setStrokeWidth(Util.dp(c, 1.5f));
        pillStroke.setAlpha((int) (200 * alpha));
        canvas.drawRoundRect(pillRect, ph / 2f, ph / 2f, pillStroke);

        float contentW = dotR * 2 + dotGap + tw;
        float startX = cx - contentW / 2f;
        dot.setColor(ACCENT);
        dot.setAlpha((int) (255 * alpha));
        canvas.drawCircle(startX + dotR, cy, dotR, dot);

        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, startX + dotR * 2 + dotGap, baseline, text);
    }
}
