package com.duo.gestures;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Thin gesture strip at the very top of the lower display (overlay). While the finger drags down,
 * {@link Callback#onPullMove(float, float)} streams the live drag distance and x position so the
 * panel can follow the finger; {@link Callback#onPullRelease(float, float, boolean)} ends the drag.
 */
public class TopPullView extends View {
    public interface Callback {
        /** Finger touched the strip: warm up the panel so the drag itself does no window/layout work. */
        void onPullStart(float x);

        /** Finger dragged down by dy (px) from the top edge; x is the current touch x on screen. */
        void onPullMove(float dy, float x);

        /** Drag ended; dy is the final downward distance, x the final touch x. */
        void onPullRelease(float dy, float x, boolean cancelled);

        /** Touch ended without dragging (a plain tap on the strip): discard any warmed-up panel. */
        void onPullCancel();
    }

    private final Callback callback;
    private final boolean showPill;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();
    private final float pillW;
    private final float pillH;
    private final float pillTop;
    private final int touchSlop;

    private float downX;
    private float downY;
    private float threshold;
    private boolean active;
    private float progress;

    public TopPullView(Context c, boolean showPill, Callback cb) {
        super(c);
        this.callback = cb;
        this.showPill = showPill;
        this.pillW = Util.dp(c, 44);
        this.pillH = Math.max(Util.dp(c, 4), 4f);
        this.pillTop = Util.dp(c, 5);
        this.touchSlop = Math.max(1, ViewConfiguration.get(c).getScaledTouchSlop());
        fill.setColor(0xE6FFFFFF);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, Util.dp(c, 1) * 0.8f));
        stroke.setColor(0x590F172A);
        setClickable(true);
        // WindowManager gives TYPE_ACCESSIBILITY_OVERLAY a default translucent dark backdrop.
        // On the lower display that shows up as a faint grey bar along the top edge. Clear it
        // explicitly so the strip is purely a touch sensor with no visual fill of its own.
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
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
        // The window itself is only 24dp tall at the very top of the screen. Any touch that
        // reaches us started within that 24dp band — no Y filter needed. Android routes all
        // subsequent MOVE/UP events to this window once ACTION_DOWN is consumed, so fast drags
        // never lose events.
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                active = false;
                progress = 0f;
                if (threshold <= 0) {
                    threshold = Math.max(Util.dp(getContext(), 18), getHeight() * 0.85f);
                }
                invalidate();
                if (callback != null) callback.onPullStart(e.getX());
                return true;

            case MotionEvent.ACTION_MOVE: {
                float x = e.getX();
                float dy = e.getY() - downY;
                float dx = Math.abs(x - downX);
                if (!active) {
                    if (dy > touchSlop && dy > dx * 0.8f) {
                        active = true;
                        progress = 1f;
                        if (callback != null) callback.onPullMove(dy, x);
                        invalidate();
                    } else {
                        progress = Math.min(1f, Math.max(0f, dy / (threshold * 1.4f)));
                        invalidate();
                    }
                } else if (callback != null) {
                    callback.onPullMove(dy, x);
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasActive = active;
                float dy = e.getY() - downY;
                float x = e.getX();
                boolean cancelled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                active = false;
                progress = 0f;
                invalidate();
                if (wasActive && callback != null) {
                    callback.onPullRelease(dy, x, cancelled);
                } else if (!wasActive && callback != null) {
                    callback.onPullCancel();
                }
                return true;
            }

            default:
                return super.onTouchEvent(e);
        }
    }
}
