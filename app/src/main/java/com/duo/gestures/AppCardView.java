package com.duo.gestures;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * 应用快捷卡片：与 DuoDesktop 桌面启动器的应用卡片同款样式。
 * 圆角彩色卡片（底色取自应用图标）+ 居中图标 + 底部压暗名称条（白字）+ 细描边。
 * 手柄焦点用四角 L 形角标（桌面启动器同款），带 0.18s 淡入动画。
 */
public class AppCardView extends View {

    // 设计稿基准（与 DuoDesktop 的 218x261 卡片一致）
    private static final float BASE_W = 218f;
    private static final float BASE_H = 261f;
    private static final float CARD_RADIUS = 24f;
    private static final float CARD_STRIP = 40f;
    private static final float ICON_SIZE = 140f;
    private static final float TEXT_SIZE = 30f;
    private static final float BORDER_W = 3f;

    /** 角标颜色：桌面启动器的青绿色。 */
    /** Focus style: 1 = floating corner brackets (口袋掌游 style), 2 = edge ring. */
    public static final int FOCUS_BRACKETS = 1;
    public static final int FOCUS_RING = 2;
    public static int FOCUS_STYLE = FOCUS_BRACKETS;

    /** Bracket geometry, in design px relative to BASE_W (scaled by the real card width). */
    private static final float BRACKET_STROKE = 8f;
    private static final float BRACKET_RADIUS = 30f;
    /** How far the focused tile shrinks so the brackets sit outside it, design px. */
    private static final float BRACKET_PAD = 10f;

    private Bitmap icon;
    private int tileColor = 0xFF2858E0;
    private String label = "";
    private boolean highlighted;
    private float focusProgress;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cardPath = new Path();
    private final RectF rect = new RectF();
    private final FocusRing ring = new FocusRing();
    private final FocusBrackets brackets = new FocusBrackets();
    private final Typeface tfRegular = Typeface.create("sans-serif", Typeface.NORMAL);

    public AppCardView(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
        textPaint.setTypeface(tfRegular);
        textPaint.setColor(IconStyle.CARD_TEXT);
        ring.setAccent(FocusRing.ACCENT);
    }

    /** 卡片宽高比（供网格布局计算高度）。 */
    public static float heightForWidth(float width) {
        return width * (BASE_H / BASE_W);
    }

    /** Gamepad selection: four L-shaped corner brackets, toggled instantly (no animation). */
    public void setHighlighted(boolean on) {
        if (highlighted == on) return;
        highlighted = on;
        focusProgress = on ? 1f : 0f;
        ring.setProgress(focusProgress);
        invalidate();
    }

    public void setData(Bitmap icon, int tileColor, String label) {
        this.icon = icon;
        this.tileColor = tileColor;
        this.label = label == null ? "" : label;
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Scale the icon, strip, text and radius proportionally to the card's limiting dimension so a
        // larger card never makes the icon / strip look oversized or overflow the card body.
        float s = Math.min(w / BASE_W, h / (BASE_W * 1.06f));
        float rad = CARD_RADIUS * s;
        float stripH = CARD_STRIP * s;

        // Brackets style: the focused tile shrinks a little so the corner brackets can float
        // outside it (like 口袋掌游's selection), exactly as the reference does.
        float pad = 0f;
        if (FOCUS_STYLE == FOCUS_BRACKETS && focusProgress > 0.01f) {
            pad = BRACKET_PAD * s * focusProgress;
        }

        int outer = c.save();
        if (pad > 0.01f) {
            c.translate(pad, pad);
            c.scale((w - 2f * pad) / w, (h - 2f * pad) / h);
        }

        rect.set(0, 0, w, h);
        cardPath.reset();
        cardPath.addRoundRect(rect, rad, rad, Path.Direction.CW);

        int save = c.save();
        c.clipPath(cardPath);

        // 卡片底色
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(tileColor);
        c.drawRect(rect, paint);

        // 应用图标
        if (icon != null && !icon.isRecycled()) {
            float size = ICON_SIZE * s;
            float cx = w / 2f;
            float cy = (h - stripH) / 2f;
            rect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
            paint.setFilterBitmap(true);
            c.drawBitmap(icon, null, rect, paint);
            paint.setFilterBitmap(false);
        }

        // 名称条：底色 = 卡片底色 x 0.35
        float stripTop = h - stripH;
        paint.setColor(IconStyle.stripColor(tileColor));
        c.drawRect(0, stripTop, w, h, paint);

        // 按下反馈
        if (isPressed()) {
            paint.setColor(0x33FFFFFF);
            c.drawRect(rect, paint);
        }
        c.restoreToCount(save);

        // 描边
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, BORDER_W * s));
        paint.setColor(IconStyle.CARD_BORDER);
        float inset = Math.max(0.5f, BORDER_W * s / 2f);
        rect.set(inset, inset, w - inset, h - inset);
        c.drawRoundRect(rect, Math.max(0f, rad - inset), Math.max(0f, rad - inset), paint);
        paint.setStyle(Paint.Style.FILL);

        // 应用名称
        textPaint.setShader(null);
        textPaint.setTypeface(tfRegular);
        textPaint.setTextSize(TEXT_SIZE * s);
        textPaint.setColor(IconStyle.CARD_TEXT);
        String text = IconStyle.fitText(label, w - 22f * s, textPaint);
        float ty = stripTop + (stripH - (textPaint.ascent() + textPaint.descent())) / 2f;
        c.drawText(text, w / 2f - textPaint.measureText(text) / 2f, ty, textPaint);

        c.restoreToCount(outer);

        // 手柄焦点
        if (focusProgress > 0.01f) {
            if (FOCUS_STYLE == FOCUS_BRACKETS) {
                // 四段青绿圆角标，浮在缩小后的卡片外侧（与口袋掌游同款）
                brackets.setProgress(focusProgress);
                brackets.setStroke(Math.max(4f, BRACKET_STROKE * s));
                brackets.setRadius(Math.max(6f, BRACKET_RADIUS * s));
                brackets.setInset(Math.max(0.5f, s));
                brackets.setBounds(0, 0, w, h);
                brackets.draw(c);
            } else {
                // 贴边一圈细描边
                ring.setProgress(focusProgress);
                ring.setStroke(Math.max(3f, 4.4f * s));
                ring.setRadius(Math.max(0f, rad));
                ring.setBounds(0, 0, w, h);
                ring.draw(c);
            }
        }
    }

}
