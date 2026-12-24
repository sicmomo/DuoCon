package com.duo.gestures;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "文档助手" — the in-console document reader. Everything renders inside the console's own white
 * sheet (above any dual-screen game window on the lower display) instead of launching another
 * app: TXT as a text view, HTML in a WebView, PDF page-by-page through PdfRenderer.
 *
 * Three screens: the recent-documents list (home), a built-in file browser over shared storage,
 * and the reader. Reading positions and the font zoom are kept in Prefs.
 */
public class CompanionPanel extends FrameLayout {

    public interface Listener {
        /** Wants to leave the companion page and show the all-apps grid. */
        void onExitCompanion();
        /** Open the system "all files access" screen (the console hides itself first). */
        void onOpenStorageSettings();
        /** The companion screen changed (home / browser / reader): refresh the shared header row. */
        void onHeaderChanged();
        /** Reader header "全屏" tapped: expand the open document to the whole lower display. */
        void onRequestFullscreen();
        /**
         * An input / textarea inside an HTML document gained or lost focus. The console window is
         * non-focusable, so the host shows a small native input bar with the IME when this is true
         * and forwards typed text back into the field.
         */
        void onHtmlInputFocus(boolean focused, String value, String hint, int topPx);
    }

    private static final int TEXT_MAIN_LIGHT = 0xFF2A3138;
    private static final int TEXT_SUB_LIGHT = 0xFF6E7882;
    private static final int STROKE_IDLE_LIGHT = 0xFFD9DDE1;
    private static final int ACCENT = 0xFF2AA79B;
    private static final int ACCENT_DEEP = 0xFF12857B;
    private int TEXT_MAIN, TEXT_SUB, STROKE_IDLE, CARD_BG, ROW_BG, SUBTLE_BG;

    private static final int MODE_HOME = 0;
    private static final int MODE_BROWSER = 1;
    private static final int MODE_READER = 2;

    private static final int DOC_TXT = 0;
    private static final int DOC_HTML = 1;
    private static final int DOC_PDF = 2;

    private static final int MAX_DOC_BYTES = 6 * 1024 * 1024;

    private final Context wc;
    private final Context app;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final LinearLayout root;
    private FrameLayout contentBox;

    private int mode = MODE_HOME;
    private int readerFrom = MODE_HOME;
    private boolean built;              // home was rendered at least once in this session
    private File browserDir;
    private String storageHint;

    // ---- reader state ----
    private File curDoc;
    private int docType = DOC_TXT;
    private int docGen;
    private ScrollView readerScroll;
    private TextView txtView;
    private WebView webView;
    /** True between JS focusin on an editable field and its focusout. */
    private boolean htmlInputActive;
    private String htmlInputValue = "";
    private String htmlInputHint = "";
    private int htmlInputTopDip = 0;

    // PDF: lazily rendered page bitmaps in one vertical scroll view
    private LinearLayout pdfPages;
    private ImageView[] pdfViews;
    private Bitmap[] pdfBitmaps;
    private boolean[] pdfQueued;
    private int[] pdfTops;
    private int[] pdfHeights;
    private int pdfCount;
    private PdfRenderer pdfRenderer;
    private ParcelFileDescriptor pdfPfd;
    private ExecutorService pdfExec;
    private volatile boolean pdfClosed;
    private int pdfTargetW;
    private TextView pdfIndicator, pdfPrev, pdfNext;
    private int pdfCurPage;

    private final Runnable savePosTask = new Runnable() {
        @Override public void run() { savePosNow(); }
    };

    public CompanionPanel(Context wc, Context app, Listener l) {
        super(wc);
        this.wc = wc;
        this.app = app;
        this.listener = l;
        if (new Prefs(app).consoleDark()) {
            TEXT_MAIN = 0xFFE8EBEE;
            TEXT_SUB = 0xFF9AA3AB;
            STROKE_IDLE = 0xFF333A40;
            CARD_BG = 0xFF1E2226;
            ROW_BG = 0xFF262B30;
            SUBTLE_BG = 0xFF2C3238;
        } else {
            TEXT_MAIN = TEXT_MAIN_LIGHT;
            TEXT_SUB = TEXT_SUB_LIGHT;
            STROKE_IDLE = STROKE_IDLE_LIGHT;
            CARD_BG = 0xFFFFFFFF;
            ROW_BG = 0xFFF4F6F8;
            SUBTLE_BG = 0xFFF2F4F6;
        }
        setClickable(true);

        root = new LinearLayout(wc);
        root.setOrientation(LinearLayout.VERTICAL);
        addView(root, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // The page has no header of its own: the console's single tab row ("全部应用 | 文档助手"
        // plus this screen's compact controls) is the header, so the document gets the whole height.
        contentBox = new FrameLayout(wc);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        clp.topMargin = Util.dp(wc, 2);
        root.addView(contentBox, clp);
    }

    // ------------------------------------------------------------------ public hooks (ShadePanel)

    /** Console just became visible: keep an open document across visits; first use shows home. */
    public void onConsoleShown() {
        if (!built) {
            built = true;
            mode = MODE_HOME;
            renderHome();
            return;
        }
        if (mode == MODE_HOME) {
            renderHome();     // refresh permission state and the recent list
        } else {
            if (docType == DOC_HTML && webView != null) kickWebViewRedraw();
            notifyHeader();
        }
    }

    /** True when the visible companion content (file list / reader / WebView) is at its very top. */
    public boolean isContentAtTop() {
        if (webView != null) return webView.getScrollY() <= 0;
        if (readerScroll != null) return readerScroll.getScrollY() <= 0;
        if (contentBox != null && contentBox.getChildCount() > 0) {
            View c = contentBox.getChildAt(0);
            if (c instanceof ScrollView) return ((ScrollView) c).getScrollY() <= 0;
        }
        return true;
    }

    /**
     * The console window is detached while collapsed and re-attached on the next pull-down. A
     * WebView kept alive across that detach/attach cycle can keep showing a stale blank frame in
     * full-screen reading until something forces it to repaint; briefly toggle its visibility and
     * nudge the scroll position so the renderer produces a fresh frame without reloading the page
     * (the document's scroll position and in-page state stay intact).
     */
    private void kickWebViewRedraw() {
        final WebView wv = webView;
        if (wv == null) return;
        wv.post(() -> {
            if (wv != webView) return;
            wv.setVisibility(View.INVISIBLE);
            wv.post(() -> {
                if (wv != webView) return;
                wv.setVisibility(View.VISIBLE);
                int x = wv.getScrollX(), y = wv.getScrollY();
                wv.scrollTo(x, y + 1);
                wv.scrollTo(x, y);
                wv.requestLayout();
                wv.invalidate();
            });
        });
    }

    /** Console was collapsed: remember the reading position, keep the document loaded. */
    public void onConsoleHidden() {
        blurHtmlInput();
        savePosNow();
    }

    /** Switched to the "全部应用" tab: same as hiding the console. */
    public void onPageHidden() {
        blurHtmlInput();
        savePosNow();
    }

    /** Push text typed in the native input bar into the focused field of the document. */
    public void syncHtmlInput(String text) {
        WebView wv = webView;
        if (wv == null) return;
        String q = org.json.JSONObject.quote(text == null ? "" : text);
        try {
            wv.evaluateJavascript("(function(){var e=window.__duoLast;if(!e)return;"
                    + "e.value=" + q + ";"
                    + "try{e.dispatchEvent(new Event('input',{bubbles:true}));}catch(_){}})();", null);
        } catch (Throwable ignored) { }
    }

    /** Blur the active field inside an HTML document (fires the JS focusout hooks). */
    public void blurHtmlInput() {
        WebView wv = webView;
        if (wv != null) {
            try {
                wv.evaluateJavascript("(function(){var e=window.__duoLast;"
                        + "if(e&&e.blur){try{e.blur();}catch(_){}}})();", null);
            } catch (Throwable ignored) { }
        }
        reportHtmlInput(false);
    }

    private void reportHtmlInput(boolean active) {
        if (htmlInputActive == active) return;
        htmlInputActive = active;
        if (listener != null) {
            int topPx = -1;
            if (active) {
                WebView wv = webView;
                if (wv != null) {
                    int[] loc = new int[2];
                    try { wv.getLocationOnScreen(loc); } catch (Throwable ignored) { }
                    float density = wc.getResources().getDisplayMetrics().density;
                    topPx = loc[1] + Math.round(htmlInputTopDip * density);
                }
            }
            listener.onHtmlInputFocus(active, active ? htmlInputValue : "",
                    active ? htmlInputHint : "", topPx);
        }
    }

    /** JavaScript bridge: focus / blur events of editable elements in the document. */
    private final class WebInputBridge {
        @JavascriptInterface public void onEditableFocus(String value, String hint, int topDip) {
            main.post(() -> {
                htmlInputValue = value == null ? "" : value;
                htmlInputHint = hint == null ? "" : hint;
                htmlInputTopDip = Math.max(0, topDip);
                reportHtmlInput(true);
            });
        }

        @JavascriptInterface public void onEditableBlur() {
            main.post(() -> reportHtmlInput(false));
        }
    }

    /** True when there is companion state worth keeping across console visits. */
    public boolean hasSession() {
        return built && (mode != MODE_HOME || curDoc != null);
    }

    /** True while a document is open in the reader (full-screen is only available then). */
    public boolean isReaderOpen() {
        return mode == MODE_READER && curDoc != null;
    }

    /** Returns the current document title (or browser path) for the centered title bar. */
    public String getCurrentTitle() {
        if (mode == MODE_READER && curDoc != null) return curDoc.getName();
        if (mode == MODE_BROWSER && browserDir != null) return prettyPath(browserDir.getAbsolutePath());
        return null;
    }

    /** Console entered / left full-screen reading: drop the small top gap of the content area. */
    public void setFullscreenChrome(boolean fs) {
        if (contentBox == null) return;
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) contentBox.getLayoutParams();
        if (clp == null) return;
        int m = fs ? 0 : Util.dp(wc, 2);
        if (clp.topMargin != m) {
            clp.topMargin = m;
            contentBox.setLayoutParams(clp);
        }
    }

    /** Auto exit (long idle / screen off): close the document and forget the session. */
    public void resetSession() {
        savePosNow();
        closeReader(true);
        clearContent();
        browserDir = null;
        mode = MODE_HOME;
        built = false;
    }

    /** Tapping the active "文档助手" tab again returns to the companion home screen. */
    public void goHome() {
        if (!built) return;
        if (mode != MODE_HOME) {
            savePosNow();
            closeReader(true);
            renderHome();
        } else {
            renderHome();
        }
    }

    // ------------------------------------------------------------------ small view helpers

    private TextView pill(String text, boolean accent, float sizeSp) {
        TextView tv = new TextView(wc);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(accent ? 0xFFFFFFFF : TEXT_MAIN);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setIncludeFontPadding(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 17));
        bg.setColor(accent ? ACCENT : CARD_BG);
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), accent ? 0xFF7FD3C7 : STROKE_IDLE);
        tv.setBackground(bg);
        int px = Util.dp(wc, 11);
        tv.setPadding(px, 0, px, 0);
        tv.setClickable(true);
        return tv;
    }

    private void notifyHeader() {
        if (listener != null) listener.onHeaderChanged();
    }

    /** Slim pill for the shared header row (28dp tall, tighter padding). */
    private TextView mini(String text, boolean accent, float sizeSp) {
        TextView tv = pill(text, accent, sizeSp);
        int px = Util.dp(wc, 8);
        tv.setPadding(px, 0, px, 0);
        return tv;
    }

    private LinearLayout.LayoutParams hdrLp(int widthDp, boolean marginStart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                widthDp <= 0 ? LinearLayout.LayoutParams.WRAP_CONTENT : Util.dp(wc, widthDp),
                Util.dp(wc, 28));
        if (marginStart) lp.setMarginStart(Util.dp(wc, 5));
        return lp;
    }

    /**
     * Fills the right side of the console's tab row with this screen's compact controls:
     * home -> [浏览文件]; browser -> [‹] path; reader -> [‹] file name [A-][A+].
     */
    public void bindHeaderControls(final LinearLayout ctx) {
        ctx.removeAllViews();
        ctx.setGravity(Gravity.CENTER_VERTICAL);
        if (mode == MODE_BROWSER) {
            TextView back = mini("‹", false, 14f);
            back.setOnClickListener(v -> browserUp());
            ctx.addView(back, hdrLp(34, false));
            TextView path = new TextView(wc);
            path.setText(prettyPath((browserDir != null ? browserDir : startRoot()).getAbsolutePath()));
            path.setTextColor(TEXT_MAIN);
            path.setTextSize(12f);
            path.setSingleLine(true);
            path.setEllipsize(TextUtils.TruncateAt.START);
            path.setIncludeFontPadding(false);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            plp.setMarginStart(Util.dp(wc, 8));
            ctx.addView(path, plp);
            return;
        }
        if (mode == MODE_READER) {
            TextView back = mini("‹", false, 14f);
            back.setOnClickListener(v -> onBackPressed());
            ctx.addView(back, hdrLp(34, false));
            TextView name = new TextView(wc);
            name.setText(curDoc != null ? curDoc.getName() : "");
            name.setTextColor(TEXT_MAIN);
            name.setTextSize(12f);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            name.setIncludeFontPadding(false);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.setMarginStart(Util.dp(wc, 8));
            nlp.setMarginEnd(Util.dp(wc, 6));
            ctx.addView(name, nlp);
            if (docType != DOC_PDF) {
                TextView minus = mini("A-", false, 11.5f);
                minus.setOnClickListener(v -> changeFont(-10));
                ctx.addView(minus, hdrLp(36, true));
                TextView plus = mini("A+", false, 11.5f);
                plus.setOnClickListener(v -> changeFont(10));
                ctx.addView(plus, hdrLp(38, true));
            }
            // Full-screen reading on the lower display (exit: inward swipe from either side edge).
            TextView fs = mini("全屏", false, 11.5f);
            fs.setOnClickListener(v -> {
                if (listener != null) listener.onRequestFullscreen();
            });
            ctx.addView(fs, hdrLp(42, true));
            return;
        }
        // MODE_HOME: the browse button, right aligned.
        ctx.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView browse = mini("浏览文件", true, 12f);
        browse.setOnClickListener(v -> {
            savePosNow();
            closeReader(true);
            browserDir = startRoot();
            renderBrowser();
        });
        ctx.addView(browse, hdrLp(0, false));
    }

    /** One level up in the browser; at the storage root it returns to the companion home. */
    private void browserUp() {
        File dir = browserDir != null ? browserDir : startRoot();
        if (dir.getAbsolutePath().equals(startRoot().getAbsolutePath())) {
            renderHome();
            return;
        }
        File parent = dir.getParentFile();
        if (parent == null || !parent.isDirectory()) {
            renderHome();
            return;
        }
        browserDir = parent;
        renderBrowser();
    }

    private void clearContent() {
        reportHtmlInput(false);
        contentBox.removeAllViews();
    }

    private void showMsg(String text, int color) {
        clearContent();
        TextView tv = new TextView(wc);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(14f);
        tv.setGravity(Gravity.CENTER);
        tv.setLineSpacing(0, 1.3f);
        tv.setPadding(Util.dp(wc, 16), 0, Util.dp(wc, 16), 0);
        contentBox.addView(tv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private static int typeOf(File f) {
        if (f == null) return -1;
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".txt")) return DOC_TXT;
        if (n.endsWith(".html") || n.endsWith(".htm")) return DOC_HTML;
        if (n.endsWith(".pdf")) return DOC_PDF;
        return -1;
    }

    private TextView typeBadge(int type) {
        TextView tv = new TextView(wc);
        tv.setText(type == DOC_PDF ? "PDF" : type == DOC_HTML ? "HTML" : "TXT");
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(10.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setIncludeFontPadding(false);
        tv.getPaint().setFakeBoldText(true);
        tv.setMinWidth(Util.dp(wc, 46));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 6));
        bg.setColor(type == DOC_PDF ? 0xFFE0554A : type == DOC_HTML ? 0xFFE8912D : 0xFF2AA79B);
        tv.setBackground(bg);
        tv.setPadding(Util.dp(wc, 4), Util.dp(wc, 5), Util.dp(wc, 4), Util.dp(wc, 5));
        return tv;
    }

    private String prettyPath(String path) {
        if (path == null) return "";
        String rootPath = startRoot().getAbsolutePath();
        if (path.equals(rootPath)) return "内部存储";
        if (path.startsWith(rootPath + "/")) return "内部存储" + path.substring(rootPath.length());
        return path;
    }

    private static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return Math.round(bytes / 1024.0) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private File startRoot() {
        File f = null;
        try { f = Environment.getExternalStorageDirectory(); } catch (Throwable ignored) { }
        if (f != null && f.isDirectory()) return f;
        return new File("/sdcard");
    }

    private boolean hasStorage() {
        try { return Environment.isExternalStorageManager(); } catch (Throwable t) { return false; }
    }

    // ------------------------------------------------------------------ navigation

    private void onBackPressed() {
        if (mode == MODE_READER) {
            savePosNow();
            int from = readerFrom;
            closeReader(true);
            if (from == MODE_BROWSER) {
                renderBrowser();
            } else {
                renderHome();
            }
        } else if (mode == MODE_BROWSER) {
            renderHome();
        } else if (listener != null) {
            listener.onExitCompanion();
        }
    }

    // ------------------------------------------------------------------ home: recent documents

    private void renderHome() {
        savePosNow();
        closeReader(true);
        mode = MODE_HOME;
        notifyHeader();
        clearContent();
        ScrollView sv = new ScrollView(wc);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(wc);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Util.dp(wc, 4), 0, Util.dp(wc, 8));
        sv.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        contentBox.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (!hasStorage()) {
            addStorageCard(list);
            return;
        }

        Prefs pr = new Prefs(app);
        List<String> docs = pr.companionDocs();
        List<String> alive = new ArrayList<>();
        for (String p : docs) {
            if (new File(p).isFile()) {
                alive.add(p);
            } else {
                pr.removeCompanionDoc(p);
            }
        }
        if (alive.isEmpty()) {
            TextView hint = new TextView(wc);
            hint.setText("还没有打开过文档\n\n点右上角「浏览文件」，在 Download、Documents 等目录里\n选一个 txt、html 或 pdf，就能直接在控制台里阅读\n上屏的游戏照常运行，不会被切走\n\n打开过的文档会留在这里，并记住读到哪里");
            hint.setTextColor(TEXT_SUB);
            hint.setTextSize(13f);
            hint.setGravity(Gravity.CENTER);
            hint.setLineSpacing(0, 1.3f);
            hint.setPadding(0, Util.dp(wc, 40), 0, 0);
            list.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        TextView cap = new TextView(wc);
        cap.setText("最近打开的文档");
        cap.setTextColor(TEXT_SUB);
        cap.setTextSize(11f);
        cap.setIncludeFontPadding(false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Util.dp(wc, 4);
        clp.bottomMargin = Util.dp(wc, 6);
        list.addView(cap, clp);

        for (String path : alive) addDocRow(list, new File(path));
    }

    private void addStorageCard(LinearLayout list) {
        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Util.dp(wc, 12));
        bg.setColor(ROW_BG);
        bg.setStroke(Math.max(1, Util.dp(wc, 1)), STROKE_IDLE);
        box.setBackground(bg);
        int pad = Util.dp(wc, 14);
        box.setPadding(pad, pad, pad, pad);

        TextView t = new TextView(wc);
        t.setText("需要「所有文件访问权限」才能读取本机的文档（txt / html / pdf）。\n授权一次即可，之后随时在控制台里打开，不用重复授权。");
        t.setTextColor(TEXT_MAIN);
        t.setTextSize(13.5f);
        t.setLineSpacing(0, 1.3f);
        box.addView(t);

        boolean shizuku = ShizukuExec.hasPermission();
        if (shizuku) {
            TextView one = pill("用 Shizuku 一键授权", true, 13f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(wc, 44));
            lp.topMargin = Util.dp(wc, 12);
            one.setOnClickListener(v -> grantByShizuku());
            box.addView(one, lp);
        }
        TextView sys = pill(shizuku ? "或去系统设置里手动授权" : "去系统设置授权", !shizuku, 13f);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Util.dp(wc, 44));
        lp2.topMargin = Util.dp(wc, shizuku ? 8 : 12);
        sys.setOnClickListener(v -> {
            if (listener != null) listener.onOpenStorageSettings();
        });
        box.addView(sys, lp2);

        if (storageHint != null) {
            TextView err = new TextView(wc);
            err.setText(storageHint);
            err.setTextColor(0xFFC0453B);
            err.setTextSize(12f);
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            elp.topMargin = Util.dp(wc, 8);
            box.addView(err, elp);
        }

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Util.dp(wc, 4);
        list.addView(box, blp);
    }

    private void grantByShizuku() {
        Bg.post(() -> {
            ShizukuExec.exec("appops set " + app.getPackageName()
                    + " MANAGE_EXTERNAL_STORAGE allow", 5000);
            main.post(() -> {
                if (hasStorage()) {
                    storageHint = null;
                    if (mode == MODE_HOME) renderHome();
                } else {
                    storageHint = "Shizuku 授权未生效，请改用系统设置授权";
                    if (mode == MODE_HOME) renderHome();
                }
            });
        });
    }

    private void addDocRow(LinearLayout list, final File f) {
        int type = typeOf(f);
        if (type < 0) return;
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable rbg = new GradientDrawable();
        rbg.setCornerRadius(Util.dp(wc, 12));
        rbg.setColor(ROW_BG);
        row.setBackground(rbg);
        row.setClickable(true);
        row.setPadding(Util.dp(wc, 10), Util.dp(wc, 8), Util.dp(wc, 4), Util.dp(wc, 8));
        row.setOnClickListener(v -> openReader(f, MODE_HOME));

        row.addView(typeBadge(type));

        LinearLayout texts = new LinearLayout(wc);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(Util.dp(wc, 10));
        TextView name = new TextView(wc);
        name.setText(f.getName());
        name.setTextColor(TEXT_MAIN);
        name.setTextSize(15f);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView dir = new TextView(wc);
        dir.setText(prettyPath(f.getParent()));
        dir.setTextColor(TEXT_SUB);
        dir.setTextSize(11f);
        dir.setSingleLine(true);
        dir.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        texts.addView(dir);
        row.addView(texts, tlp);

        TextView del = new TextView(wc);
        del.setText("✕");
        del.setTextColor(TEXT_SUB);
        del.setTextSize(15f);
        del.setGravity(Gravity.CENTER);
        del.setClickable(true);
        del.setPadding(Util.dp(wc, 12), Util.dp(wc, 8), Util.dp(wc, 12), Util.dp(wc, 8));
        del.setOnClickListener(v -> {
            new Prefs(app).removeCompanionDoc(f.getAbsolutePath());
            renderHome();
        });
        row.addView(del, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Util.dp(wc, 6);
        list.addView(row, rlp);
    }

    // ------------------------------------------------------------------ browser

    private void renderBrowser() {
        if (browserDir == null || !browserDir.isDirectory()) browserDir = startRoot();
        mode = MODE_BROWSER;
        notifyHeader();
        clearContent();
        ScrollView sv = new ScrollView(wc);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(wc);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Util.dp(wc, 2), 0, Util.dp(wc, 8));
        sv.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        contentBox.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        File[] all = null;
        try { all = browserDir.listFiles(); } catch (Throwable ignored) { }
        List<File> dirs = new ArrayList<>();
        List<File> files = new ArrayList<>();
        if (all != null) {
            for (File f : all) {
                if (f == null) continue;
                String n = f.getName();
                if (n.startsWith(".")) continue;
                if (f.isDirectory()) dirs.add(f);
                else if (typeOf(f) >= 0) files.add(f);
            }
        }
        Comparator<File> cmp = (a, b) -> a.getName().compareToIgnoreCase(b.getName());
        dirs.sort(cmp);
        files.sort(cmp);

        if (dirs.isEmpty() && files.isEmpty()) {
            TextView hint = new TextView(wc);
            hint.setText("这个文件夹里没有子文件夹或 txt / html / pdf 文档");
            hint.setTextColor(TEXT_SUB);
            hint.setTextSize(13f);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(0, Util.dp(wc, 40), 0, 0);
            list.addView(hint, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (File d : dirs) addBrowserRow(list, d, true);
        for (File f : files) addBrowserRow(list, f, false);
    }

    private void addBrowserRow(LinearLayout list, final File f, boolean isDir) {
        LinearLayout row = new LinearLayout(wc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable rbg = new GradientDrawable();
        rbg.setCornerRadius(Util.dp(wc, 10));
        rbg.setColor(ROW_BG);
        row.setBackground(rbg);
        row.setClickable(true);
        row.setPadding(Util.dp(wc, 10), Util.dp(wc, 9), Util.dp(wc, 10), Util.dp(wc, 9));

        TextView name = new TextView(wc);
        name.setTextColor(TEXT_MAIN);
        name.setTextSize(14.5f);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);

        if (isDir) {
            TextView folder = new TextView(wc);
            folder.setText("📁");
            folder.setTextSize(16f);
            folder.setGravity(Gravity.CENTER);
            folder.setIncludeFontPadding(false);
            folder.setMinWidth(Util.dp(wc, 46));
            row.addView(folder);
            name.setText(f.getName());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMarginStart(Util.dp(wc, 10));
            row.addView(name, tlp);
            TextView arrow = new TextView(wc);
            arrow.setText("›");
            arrow.setTextColor(TEXT_SUB);
            arrow.setTextSize(18f);
            arrow.setGravity(Gravity.CENTER);
            row.addView(arrow, new LinearLayout.LayoutParams(
                    Util.dp(wc, 20), LinearLayout.LayoutParams.WRAP_CONTENT));
            row.setOnClickListener(v -> {
                browserDir = f;
                renderBrowser();
            });
        } else {
            row.addView(typeBadge(typeOf(f)));
            name.setText(f.getName());
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMarginStart(Util.dp(wc, 10));
            row.addView(name, tlp);
            TextView size = new TextView(wc);
            size.setText(sizeText(f.length()));
            size.setTextColor(TEXT_SUB);
            size.setTextSize(11f);
            size.setSingleLine(true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.setMarginStart(Util.dp(wc, 8));
            row.addView(size, slp);
            row.setOnClickListener(v -> openReader(f, MODE_BROWSER));
        }

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Util.dp(wc, 4);
        list.addView(row, rlp);
    }

    // ------------------------------------------------------------------ reader

    private void openReader(File file, int from) {
        int type = typeOf(file);
        if (type < 0) return;
        savePosNow();
        closeReader(true);
        readerFrom = from;
        curDoc = file;
        docType = type;
        mode = MODE_READER;
        new Prefs(app).addCompanionDoc(file.getAbsolutePath());
        final int gen = ++docGen;

        notifyHeader();
        clearContent();

        final float frac = new Prefs(app).companionPos(file.getAbsolutePath());
        if (type == DOC_TXT) {
            showMsg("正在打开…", TEXT_SUB);
            Bg.post(() -> {
                String text = null;
                String err = null;
                try { text = readText(file); } catch (Throwable t) { err = "无法读取这个文件"; }
                final String ft = text, fe = err;
                main.post(() -> {
                    if (gen != docGen) return;
                    if (ft == null) { showMsg(fe, 0xFFC0453B); return; }
                    buildTxtView(ft, frac);
                });
            });
        } else if (type == DOC_HTML) {
            buildHtmlView(file, frac);
        } else {
            showMsg("正在打开 PDF…", TEXT_SUB);
            loadPdf(file, frac, gen);
        }
    }

    private void closeReader(boolean clearViews) {
        docGen++;
        main.removeCallbacks(savePosTask);
        if (webView != null) {
            try {
                ViewGroup parent = (ViewGroup) webView.getParent();
                if (parent != null) parent.removeView(webView);
                webView.loadUrl("about:blank");
                webView.destroy();
            } catch (Throwable ignored) { }
            webView = null;
        }
        if (pdfExec != null) {
            final PdfRenderer r = pdfRenderer;
            final ParcelFileDescriptor p = pdfPfd;
            pdfClosed = true;
            try {
                pdfExec.execute(() -> {
                    try { if (r != null) r.close(); } catch (Throwable ignored) { }
                    try { if (p != null) p.close(); } catch (Throwable ignored) { }
                });
                pdfExec.shutdown();
            } catch (Throwable ignored) { }
            pdfExec = null;
        }
        pdfRenderer = null;
        pdfPfd = null;
        pdfClosed = true;
        if (pdfBitmaps != null) {
            for (int i = 0; i < pdfBitmaps.length; i++) {
                if (pdfBitmaps[i] != null) {
                    pdfBitmaps[i].recycle();
                    pdfBitmaps[i] = null;
                }
            }
        }
        pdfBitmaps = null;
        pdfViews = null;
        pdfQueued = null;
        pdfTops = null;
        pdfHeights = null;
        pdfPages = null;
        pdfIndicator = null;
        pdfPrev = null;
        pdfNext = null;
        pdfCurPage = 0;
        readerScroll = null;
        txtView = null;
        curDoc = null;
        if (clearViews) clearContent();
    }

    // ---- reading position ----

    private float currentFrac() {
        if (mode != MODE_READER) return -1f;
        if (docType == DOC_HTML) {
            WebView wv = webView;
            if (wv == null) return -1f;
            float density = wc.getResources().getDisplayMetrics().density;
            int contentPx = (int) (wv.getContentHeight() * density);
            int max = contentPx - wv.getHeight();
            return max > 0 ? clamp01(wv.getScrollY() / (float) max) : -1f;
        }
        ScrollView sv = readerScroll;
        View inner = docType == DOC_PDF ? pdfPages : txtView;
        if (sv == null || inner == null) return -1f;
        int max = inner.getHeight() - sv.getHeight();
        return max > 0 ? clamp01(sv.getScrollY() / (float) max) : -1f;
    }

    private void savePosNow() {
        if (mode != MODE_READER || curDoc == null) return;
        float frac = currentFrac();
        if (frac >= 0f) new Prefs(app).setCompanionPos(curDoc.getAbsolutePath(), frac);
    }

    private void scheduleSavePos() {
        if (mode != MODE_READER) return;
        main.removeCallbacks(savePosTask);
        main.postDelayed(savePosTask, 600);
    }

    // ---- font zoom ----

    private void changeFont(int delta) {
        Prefs p = new Prefs(app);
        int old = p.companionFontPct();
        int pct = Math.max(70, Math.min(200, old + delta));
        if (pct == old) return;
        float frac = currentFrac();
        p.setCompanionFontPct(pct);
        if (docType == DOC_TXT && txtView != null && readerScroll != null) {
            txtView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * pct / 100f);
            if (frac > 0f) restoreScrollFraction(readerScroll, txtView, frac);
        } else if (docType == DOC_HTML && webView != null) {
            final WebView wv = webView;
            wv.getSettings().setTextZoom(pct);
            final float f = Math.max(0f, frac);
            wv.postDelayed(() -> scrollHtmlToFrac(wv, f), 150);
        }
    }

    private void restoreScrollFraction(final ScrollView sv, final View inner, final float frac) {
        if (frac <= 0.001f) return;
        sv.post(() -> {
            int max = inner.getHeight() - sv.getHeight();
            if (max > 0) sv.scrollTo(0, Math.round(frac * max));
        });
    }

    // ---- TXT ----

    private void buildTxtView(String text, final float frac) {
        clearContent();
        readerScroll = new ScrollView(wc);
        readerScroll.setBackgroundColor(Color.WHITE);
        readerScroll.setVerticalScrollBarEnabled(false);
        txtView = new TextView(wc);
        txtView.setText(text);
        txtView.setTextColor(TEXT_MAIN);
        txtView.setLineSpacing(0, 1.32f);
        txtView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * new Prefs(app).companionFontPct() / 100f);
        int px = Util.dp(wc, 12);
        txtView.setPadding(px, Util.dp(wc, 8), px, Util.dp(wc, 16));
        txtView.setTextIsSelectable(true);
        readerScroll.addView(txtView, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        contentBox.addView(readerScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        readerScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> scheduleSavePos());
        restoreScrollFraction(readerScroll, txtView, frac);
    }

    private static byte[] readBytes(File f, int cap) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (FileInputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bos.size() + n > cap) {
                    bos.write(buf, 0, cap - bos.size());
                    break;
                }
                bos.write(buf, 0, n);
            }
        }
        return bos.toByteArray();
    }

    private static String decodeText(byte[] d) {
        int len = d.length;
        if (len >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF) {
            return new String(d, 3, len - 3, StandardCharsets.UTF_8);
        }
        if (len >= 2 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) {
            return new String(d, 2, len - 2, StandardCharsets.UTF_16LE);
        }
        if (len >= 2 && (d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF) {
            return new String(d, 2, len - 2, StandardCharsets.UTF_16BE);
        }
        try {
            CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(d)).toString();
        } catch (Throwable ignored) { }
        try {
            return new String(d, Charset.forName("GB18030"));
        } catch (Throwable ignored) { }
        return new String(d, StandardCharsets.ISO_8859_1);
    }

    private static String readText(File f) throws Exception {
        return decodeText(readBytes(f, MAX_DOC_BYTES));
    }

    // ---- HTML ----

    private void buildHtmlView(final File file, final float frac) {
        clearContent();
        try {
            WebView wv = new WebView(wc);
            webView = wv;
            wv.addJavascriptInterface(new WebInputBridge(), "DuoInput");
            WebSettings s = wv.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setAllowFileAccess(true);
            s.setAllowContentAccess(true);
            try {
                s.setAllowFileAccessFromFileURLs(true);
                s.setAllowUniversalAccessFromFileURLs(true);
            } catch (Throwable ignored) { }
            s.setTextZoom(new Prefs(app).companionFontPct());
            s.setSupportZoom(true);
            s.setBuiltInZoomControls(false);
            s.setDisplayZoomControls(false);
            // Lay pages out at the view's own width (no 980px desktop viewport), otherwise
            // simple HTML without a viewport meta is wider than the panel and shows a
            // horizontal scrollbar.
            s.setUseWideViewPort(false);
            s.setLoadWithOverviewMode(false);
            wv.setBackgroundColor(Color.WHITE);
            wv.setVerticalScrollBarEnabled(false);
            wv.setHorizontalScrollBarEnabled(false);
            wv.setWebViewClient(new WebViewClient() {
                @Override public void onPageFinished(WebView view, String url) {
                    if (webView != view) return;
                    injectInputHooks(view);
                    if (frac > 0.001f) {
                        view.postDelayed(() -> scrollHtmlToFrac(view, frac), 120);
                    }
                }

                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    String u = request != null && request.getUrl() != null
                            ? request.getUrl().toString() : "";
                    // Local file links may stay in the reader; anything else is ignored.
                    return !u.startsWith("file:");
                }
            });
            wv.setOnScrollChangeListener((v, sx, sy, osx, osy) -> scheduleSavePos());
            contentBox.addView(wv, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            wv.loadUrl(Uri.fromFile(file).toString());
        } catch (Throwable t) {
            webView = null;
            clearContent();
            showHtmlFallback(file);
        }
    }

    /**
     * Tells native code when an input / textarea / contenteditable element gains or loses focus.
     * Without this the non-focusable console overlay never asks the system for the IME.
     */
    private void injectInputHooks(WebView view) {
        String js = "(function(){"
                + "if(window.__duoInputHooks)return;window.__duoInputHooks=true;"
                + "function ed(e){if(!e)return false;if(e.nodeType!==1)e=e.parentElement;if(!e)return false;"
                + "var t=e.tagName;return t==='INPUT'||t==='TEXTAREA'||e.isContentEditable===true;}"
                + "function mark(el){window.__duoLast=el;"
                + "try{el.setAttribute('data-duo-last','1');}catch(_){}"
                + "try{var rc=el.getBoundingClientRect();DuoInput.onEditableFocus(String(el.value||''),String(el.placeholder||''),Math.round(rc?rc.top:0));}"
                + "catch(_){}}"
                + "var of=HTMLElement.prototype.focus;"
                + "HTMLElement.prototype.focus=function(){var r;try{r=of.apply(this,arguments);}catch(_){}"
                + "if(ed(this))mark(this);return r;};"
                + "document.addEventListener('touchstart',function(e){var el=e.target;"
                + "if(el&&el.nodeType!==1)el=el.parentElement;"
                + "while(el&&el!==document.body&&!ed(el))el=el.parentElement;"
                + "if(ed(el))mark(el);},true);"
                + "document.addEventListener('focusin',function(e){if(ed(e.target))mark(e.target);},true);"
                + "document.addEventListener('focusout',function(e){if(ed(e.target)){setTimeout(function(){"
                + "if(!ed(document.activeElement)){"
                + "try{DuoInput.onEditableBlur();}catch(_){}}},70);}},true);"
                + "document.addEventListener('visibilitychange',function(){if(document.hidden){"
                + "try{DuoInput.onEditableBlur();}catch(_){}}});"
                + "})();";
        try {
            view.evaluateJavascript(js, null);
        } catch (Throwable ignored) { }
    }

    private void scrollHtmlToFrac(WebView wv, float frac) {
        if (wv == null || wv != webView) return;
        float density = wc.getResources().getDisplayMetrics().density;
        int contentPx = (int) (wv.getContentHeight() * density);
        int max = contentPx - wv.getHeight();
        if (max > 0) wv.scrollTo(0, Math.round(clamp01(frac) * max));
    }

    /** If WebView is unavailable in this window, strip the tags and show the text instead. */
    private void showHtmlFallback(File file) {
        try {
            String html = decodeText(readBytes(file, MAX_DOC_BYTES));
            String text = html
                    .replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "")
                    .replaceAll("(?i)<br\\s*/?>|</p>|</div>|</h[1-6]>|</li>|</tr>", "\n")
                    .replaceAll("<[^>]+>", "")
                    .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&amp;", "&");
            docType = DOC_TXT;
            buildTxtView(text, 0f);
        } catch (Throwable t) {
            showMsg("无法打开这个 HTML 文件", 0xFFC0453B);
        }
    }

    // ---- PDF ----

    private void loadPdf(final File file, final float frac, final int gen) {
        Bg.post(() -> {
            ParcelFileDescriptor pfd = null;
            PdfRenderer renderer = null;
            int[] ws, hs;
            try {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                renderer = new PdfRenderer(pfd);
                int n = renderer.getPageCount();
                if (n <= 0) throw new IllegalStateException("empty");
                ws = new int[n];
                hs = new int[n];
                for (int i = 0; i < n; i++) {
                    PdfRenderer.Page pg = renderer.openPage(i);
                    ws[i] = Math.max(1, pg.getWidth());
                    hs[i] = Math.max(1, pg.getHeight());
                    pg.close();
                }
            } catch (Throwable t) {
                try { if (renderer != null) renderer.close(); } catch (Throwable ignored) { }
                try { if (pfd != null) pfd.close(); } catch (Throwable ignored) { }
                main.post(() -> {
                    if (gen == docGen) showMsg("无法打开这个 PDF（可能已加密或文件已损坏）", 0xFFC0453B);
                });
                return;
            }
            final ParcelFileDescriptor fpfd = pfd;
            final PdfRenderer fr = renderer;
            final int[] fw = ws, fh = hs;
            main.post(() -> {
                if (gen != docGen) {
                    try { fr.close(); } catch (Throwable ignored) { }
                    try { fpfd.close(); } catch (Throwable ignored) { }
                    return;
                }
                buildPdfView(fr, fpfd, fw, fh, frac);
            });
        });
    }

    private void buildPdfView(PdfRenderer renderer, ParcelFileDescriptor pfd,
                              int[] ws, int[] hs, final float frac) {
        clearContent();
        pdfRenderer = renderer;
        pdfPfd = pfd;
        pdfCount = ws.length;
        pdfClosed = false;
        pdfExec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "duo-pdf");
            t.setDaemon(true);
            return t;
        });
        int screenW = wc.getResources().getDisplayMetrics().widthPixels;
        pdfTargetW = Math.max(1, screenW - Util.dp(wc, 64));
        pdfHeights = new int[pdfCount];
        pdfTops = new int[pdfCount];
        pdfViews = new ImageView[pdfCount];
        pdfBitmaps = new Bitmap[pdfCount];
        pdfQueued = new boolean[pdfCount];

        LinearLayout box = new LinearLayout(wc);
        box.setOrientation(LinearLayout.VERTICAL);
        int sidePad = Util.dp(wc, 8);
        int pageGap = Util.dp(wc, 4);
        box.setPadding(sidePad, 0, sidePad, Util.dp(wc, 4));
        int y = 0;
        for (int i = 0; i < pdfCount; i++) {
            int ph = Math.max(1, Math.round((float) pdfTargetW * hs[i] / ws[i]));
            if (ph > 14000) ph = 14000;
            pdfHeights[i] = ph;
            pdfTops[i] = y;
            y += ph + pageGap;
            ImageView iv = new ImageView(wc);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(SUBTLE_BG);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, ph);
            if (i > 0) ilp.topMargin = pageGap;
            box.addView(iv, ilp);
            pdfViews[i] = iv;
        }
        pdfPages = box;

        readerScroll = new ScrollView(wc);
        readerScroll.setBackgroundColor(0xFFE9ECEF);
        readerScroll.setVerticalScrollBarEnabled(false);
        readerScroll.addView(box, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout wrap = new LinearLayout(wc);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(readerScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Slim page bar: just ◀  n / N  ▶ so the page area gets almost all the height.
        int barH = Util.dp(wc, 28);
        pdfIndicator = new TextView(wc);
        pdfIndicator.setTextColor(TEXT_MAIN);
        pdfIndicator.setTextSize(12f);
        pdfIndicator.setGravity(Gravity.CENTER);
        pdfIndicator.setSingleLine(true);
        pdfIndicator.setIncludeFontPadding(false);
        pdfPrev = mini("◀", false, 13f);
        pdfNext = mini("▶", false, 13f);
        pdfPrev.setOnClickListener(v -> gotoPdfPage(pdfCurPage - 1));
        pdfNext.setOnClickListener(v -> gotoPdfPage(pdfCurPage + 1));
        LinearLayout bar = new LinearLayout(wc);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, barH);
        blp.topMargin = Util.dp(wc, 2);
        wrap.addView(bar, blp);
        bar.addView(pdfPrev, new LinearLayout.LayoutParams(0, barH, 1f));
        bar.addView(pdfIndicator, new LinearLayout.LayoutParams(0, barH, 1.2f));
        bar.addView(pdfNext, new LinearLayout.LayoutParams(0, barH, 1f));

        contentBox.addView(wrap, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        readerScroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
            updatePdfVisible();
            updatePdfIndicator();
            scheduleSavePos();
        });
        readerScroll.post(() -> {
            if (readerScroll == null || pdfPages == null) return;
            int max = pdfPages.getHeight() - readerScroll.getHeight();
            if (frac > 0.001f && max > 0) readerScroll.scrollTo(0, Math.round(frac * max));
            updatePdfVisible();
            updatePdfIndicator();
        });
    }

    private void gotoPdfPage(int idx) {
        if (readerScroll == null || pdfTops == null || pdfCount <= 0) return;
        int i = Math.max(0, Math.min(pdfCount - 1, idx));
        readerScroll.smoothScrollTo(0, pdfTops[i]);
    }

    private void updatePdfIndicator() {
        if (pdfIndicator == null || readerScroll == null || pdfTops == null) return;
        int center = readerScroll.getScrollY() + readerScroll.getHeight() / 2;
        int cur = 0;
        for (int i = 0; i < pdfCount; i++) {
            if (pdfTops[i] <= center) cur = i;
        }
        pdfCurPage = cur;
        pdfIndicator.setText((cur + 1) + " / " + pdfCount);
        if (pdfPrev != null) pdfPrev.setAlpha(cur <= 0 ? 0.4f : 1f);
        if (pdfNext != null) pdfNext.setAlpha(cur >= pdfCount - 1 ? 0.4f : 1f);
    }

    private void updatePdfVisible() {
        if (readerScroll == null || pdfViews == null || pdfClosed) return;
        int sy = readerScroll.getScrollY();
        int vh = readerScroll.getHeight();
        if (vh <= 0) return;
        int top = sy, bottom = sy + vh;
        int first = -1, last = -1;
        for (int i = 0; i < pdfCount; i++) {
            int t = pdfTops[i], b = t + pdfHeights[i];
            if (b > top && t < bottom) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0) return;
        int lo = Math.max(0, first - 1), hi = Math.min(pdfCount - 1, last + 1);
        for (int i = lo; i <= hi; i++) requestPdfPage(i);
        // Drop bitmaps far away from the viewport so memory stays bounded on long PDFs.
        for (int i = 0; i < pdfCount; i++) {
            if (i < first - 3 || i > last + 3) {
                Bitmap b = pdfBitmaps[i];
                if (b != null) {
                    ImageView iv = pdfViews[i];
                    if (iv != null) iv.setImageBitmap(null);
                    b.recycle();
                    pdfBitmaps[i] = null;
                    pdfQueued[i] = false;
                }
            }
        }
    }

    private void requestPdfPage(final int i) {
        if (pdfClosed || pdfBitmaps == null || pdfViews == null || pdfQueued == null) return;
        if (i < 0 || i >= pdfCount) return;
        if (pdfBitmaps[i] != null || pdfQueued[i]) return;
        final PdfRenderer r = pdfRenderer;
        final ExecutorService ex = pdfExec;
        if (r == null || ex == null) return;
        pdfQueued[i] = true;
        final int w = pdfTargetW, h = pdfHeights[i];
        try {
            ex.execute(() -> {
                if (pdfClosed) return;
                Bitmap bmp = null;
                try {
                    bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(bmp);
                    c.drawColor(Color.WHITE);
                    PdfRenderer.Page pg = r.openPage(i);
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    pg.close();
                } catch (Throwable t) {
                    if (bmp != null) {
                        bmp.recycle();
                        bmp = null;
                    }
                }
                final Bitmap fb = bmp;
                main.post(() -> {
                    if (pdfClosed || fb == null || pdfBitmaps == null || i >= pdfBitmaps.length) {
                        if (fb != null) fb.recycle();
                        return;
                    }
                    pdfBitmaps[i] = fb;
                    ImageView v = pdfViews != null ? pdfViews[i] : null;
                    if (v != null) {
                        v.setImageBitmap(fb);
                        v.setBackgroundColor(Color.WHITE);
                    }
                });
            });
        } catch (Throwable ignored) {
            pdfQueued[i] = false;
        }
    }
}