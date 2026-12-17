package com.duo.gestures;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Thin gesture strip at the very top of the lower display (overlay). A downward drag past the
 * threshold fires {@link Callback#onPullDown()} once, opening the lower pull-down panel.
 */
public class TopPullView extends View {
    public interface Callback {
        void onPullDown();
    }

    private final Callback callback;
    private final boolean showPill;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final float pillW;
    private final float pillH;
    private final float pillTop;

    private float downX;
    private float downY;
    private float threshold;
    private boolean fired;
    private float progress;

    public TopPullView(Context c, boolean showPill, Callback cb) {
        super(c);
        this.callback = cb;
        this.showPill = showPill;
        this.pillW = Util.dp(c, 44);
        this.pillH = Math.max(Util.dp(c, 4), 4f);
        this.pillTop = Util.dp(c, 5);
        fill.setColor(0xE6FFFFFF);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, Util.dp(c, 1) * 0.8f));
        stroke.setColor(0x590F172A);
        setClickable(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        threshold = Math.max(Util.dp(getContext(), 18), h * 0.85f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!showPill) return;
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = pillTop + pillH / 2f;
        pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f);
        fill.setAlpha((int) (255 * (0.55f + 0.45f * progress)));
        float r = pillH / 2f;
        canvas.drawRoundRect(pillRect, r, r, fill);
        canvas.drawRoundRect(pillRect, r, r, stroke);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                fired = false;
                progress = 0f;
                if (threshold <= 0) {
                    threshold = Math.max(Util.dp(getContext(), 18), getHeight() * 0.85f);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dy = e.getY() - downY;
                float dx = Math.abs(e.getX() - downX);
                if (!fired && dy >= threshold && dy > dx * 0.8f) {
                    fired = true;
                    progress = 1f;
                    if (callback != null) callback.onPullDown();
                    invalidate();
                } else if (!fired) {
                    progress = Math.min(1f, Math.max(0f, dy / (threshold * 1.4f)));
                    invalidate();
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                fired = false;
                progress = 0f;
                invalidate();
                return true;

            default:
                return super.onTouchEvent(e);
        }
    }
}
