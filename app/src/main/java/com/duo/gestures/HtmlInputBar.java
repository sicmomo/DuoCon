package com.duo.gestures;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Small focusable overlay bar used to type into an input inside an HTML document. The console
 * itself stays FLAG_NOT_FOCUSABLE (so it never takes the upper screen's focus); this separate
 * window is shown only while editing, hosts a real EditText so the system IME opens normally on
 * the lower display, and forwards every change to the document's field via JavaScript.
 */
public class HtmlInputBar extends FrameLayout {

    public interface Callback {
        void onText(String text);
        void onDone();
    }

    private static final int TEXT_MAIN = 0xFF2A3138;
    private static final int TEXT_HINT = 0xFF8A949C;
    private static final int ACCENT_DEEP = 0xFF12857B;
    private static final int ACCENT_SOFT = 0xFFE3F3F1;

    private final EditText edit;
    private final LinearLayout bar;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Callback cb;
    private boolean settingText;
    private final Runnable focusTask = new Runnable() {
        @Override public void run() {
            if (!hasWindowFocus()) return;
            if (!edit.isFocused()) {
                edit.requestFocus();
                edit.requestFocusFromTouch();
            }
            edit.setSelection(edit.getText().length());
            InputMethodManager imm = (InputMethodManager)
                    getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT);
        }
    };

    public HtmlInputBar(Context wc, Callback cb) {
        super(wc);
        this.cb = cb;
        setClickable(true);
        setBackgroundColor(Color.TRANSPARENT);
        setOnClickListener(v -> cb.onDone());

        bar = new LinearLayout(wc);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClickable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFEFEFE);
        bg.setCornerRadius(Util.dp(wc, 16));
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), 0xFFD9DDE1);
        bar.setBackground(bg);
        bar.setElevation(Util.dp(wc, 6));
        bar.setPadding(Util.dp(wc, 10), 0, Util.dp(wc, 6), 0);
        // Match the document's own search bar position, just below the console header.
        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, Util.dp(wc, 46));
        blp.gravity = Gravity.TOP | Gravity.START;
        blp.topMargin = Util.dp(wc, 94);
        blp.setMarginStart(Util.dp(wc, 14));
        blp.setMarginEnd(Util.dp(wc, 14));
        addView(bar, blp);

        TextView glyph = new TextView(wc);
        glyph.setText("🔍");
        glyph.setTextSize(15f);
        glyph.setGravity(Gravity.CENTER);
        bar.addView(glyph, new LinearLayout.LayoutParams(
                Util.dp(wc, 28), LinearLayout.LayoutParams.WRAP_CONTENT));

        edit = new EditText(wc) {
            @Override public boolean onKeyPreIme(int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) cb.onDone();
                    return true;
                }
                return super.onKeyPreIme(keyCode, event);
            }
        };
        edit.setSingleLine(true);
        edit.setTextSize(16f);
        edit.setTextColor(TEXT_MAIN);
        edit.setHintTextColor(TEXT_HINT);
        edit.setBackground(null);
        edit.setPadding(0, 0, Util.dp(wc, 6), 0);
        edit.setInputType(InputType.TYPE_CLASS_TEXT);
        edit.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        edit.setSelectAllOnFocus(false);
        edit.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (!settingText) cb.onText(s == null ? "" : s.toString());
            }
        });
        edit.setOnEditorActionListener((v, actionId, event) -> {
            cb.onDone();
            return true;
        });
        bar.addView(edit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        TextView done = new TextView(wc);
        done.setText("完成");
        done.setTextColor(ACCENT_DEEP);
        done.setTextSize(14f);
        done.getPaint().setFakeBoldText(true);
        done.setGravity(Gravity.CENTER);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(ACCENT_SOFT);
        pill.setCornerRadius(Util.dp(wc, 11));
        done.setBackground(pill);
        done.setPadding(Util.dp(wc, 14), Util.dp(wc, 8), Util.dp(wc, 14), Util.dp(wc, 8));
        done.setOnClickListener(v -> cb.onDone());
        bar.addView(done, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    public void setInitial(String value, String hint) {
        settingText = true;
        edit.setText(value == null ? "" : value);
        settingText = false;
        edit.setHint(isBlank(hint) ? "输入内容" : hint);
        edit.setSelection(edit.getText().length());
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public EditText getEdit() {
        return edit;
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        main.removeCallbacks(focusTask);
        if (hasWindowFocus) {
            // The window only becomes focusable after addView(); focus + show the IME then.
            main.postDelayed(focusTask, 40);
            main.postDelayed(focusTask, 240);
        }
    }

    /** Give the EditText focus and bring up the system keyboard on the lower display. */
    public void showIme() {
        main.removeCallbacks(focusTask);
        main.postDelayed(focusTask, 70);
        main.postDelayed(focusTask, 300);
    }

    /** Place the bar at the focused field's vertical position inside the WebView (screen px). */
    public void setBarTopPx(int topPx) {
        ViewGroup.LayoutParams lp = bar.getLayoutParams();
        if (lp instanceof MarginLayoutParams) {
            ((MarginLayoutParams) lp).topMargin = topPx;
            bar.setLayoutParams(lp);
        }
    }

    public void hideIme() {
        InputMethodManager imm = (InputMethodManager)
                getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && edit.getWindowToken() != null) {
            imm.hideSoftInputFromWindow(edit.getWindowToken(), 0);
        }
    }
}