package com.duo.gestures;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * All launchable apps for the pull-down panel, styled after the RetroidLauncher ("口袋掌游")
 * desktop: category capsule tabs switched with L1 / R1, plus the launcher's six sort orders
 * (name / recent-use time / launch count, each ascending & descending) and a draggable custom order.
 */
public class AppCatalog {

    // category tabs shown on the panel's top menu (same order as the reference launcher)
    public static final String CAT_ALL = "all";
    public static final String CAT_GAME = "game";
    public static final String CAT_EMU = "emulator";
    public static final String CAT_SYSTEM = "system";
    public static final String[] CAT_VALUES = {CAT_ALL, CAT_GAME, CAT_EMU, CAT_SYSTEM};
    public static final String[] CAT_LABELS = {"全部", "游戏", "模拟器", "系统应用"};

    // Ordering of the app grid, mirroring 口袋掌游's "排序" menu (radio list) + custom.
    public static final String SORT_NAME_ASC = "name_asc";
    public static final String SORT_NAME_DESC = "name_desc";
    public static final String SORT_RECENT_ASC = "recent_asc";
    public static final String SORT_RECENT_DESC = "recent_desc";
    public static final String SORT_COUNT_ASC = "count_asc";
    public static final String SORT_COUNT_DESC = "count_desc";
    public static final String SORT_CUSTOM = "custom";
    public static final String[] SORT_VALUES = {
            SORT_NAME_ASC, SORT_NAME_DESC, SORT_RECENT_ASC, SORT_RECENT_DESC,
            SORT_COUNT_ASC, SORT_COUNT_DESC, SORT_CUSTOM
    };
    public static final String[] SORT_LABELS = {
            "按名称升序", "按名称降序", "按最近使用时间升序", "按最近使用时间降序",
            "按启动次数升序", "按启动次数降序", "自定义顺序"
    };
    /** Short indicator on the panel's top-right sort button. */
    public static final String[] SORT_SHORT = {
            "A/Z ↓", "Z/A ↑", "时间 ↑", "时间 ↓", "次数 ↑", "次数 ↓", "自定义"
    };

    // heuristic classification, reused from the DuoDesktop launcher project
    private static final String[] EMULATOR_WORDS = {
            "azahar", "citra", "eden", "yuzu", "ppsspp", "retroarch", "drastic", "melon",
            "dolphin", "aether", "lemuroid", "mupen", "duckstation", "pcsx", "flycast",
            "armx", "nx2arm", "turnip", "citron", "sudachi", "ryujinx", "skyline",
            "mednafen", "mgba", "swan", "模拟器", "emulator"
    };
    private static final String[] GAME_WORDS = {
            "game", "sdlpal", "jianghu", "模拟游戏", "游戏", "仙剑", "金庸", "群侠",
            "游典", "斗地主", "麻将", "象棋", "mhgu", "recomp", "peanuts", "galstruo"
    };

    /**
     * Dual-screen apps: their launcher activity must run on the upper (default) display so the
     * app can attach a TYPE_PRESENTATION companion window to the lower display. Starting one
     * with --display 2 puts the main activity on the lower display and no dual-screen UI appears.
     */
    private static final String[] DUAL_WORDS = {
            "双屏", "duo", "peanuts", "nxnative", "dualscreen", "dual_screen",
            "secondscreen", "second_screen"
    };

    public static boolean looksDualScreen(String component, String label) {
        String hay = (component + " " + (label == null ? "" : label)).toLowerCase(Locale.ROOT);
        return containsAny(hay, DUAL_WORDS);
    }

    public static final class Item {
        public final String component;
        public final String label;
        public final boolean game;
        public final boolean emulator;
        public final boolean system;
        /** Heuristic: app is likely to use both displays via a presentation window. */
        public final boolean dual;

        Item(String component, String label, boolean game, boolean emulator, boolean system,
             boolean dual) {
            this.component = component;
            this.label = label;
            this.game = game;
            this.emulator = emulator;
            this.system = system;
            this.dual = dual;
        }

        public String pkg() {
            int slash = component == null ? -1 : component.indexOf('/');
            return slash > 0 ? component.substring(0, slash) : component;
        }
    }

    public static String sortLabel(String mode) {
        for (int i = 0; i < SORT_VALUES.length; i++) {
            if (SORT_VALUES[i].equals(mode)) return SORT_LABELS[i];
        }
        return SORT_LABELS[0];
    }

    public static String sortShort(String mode) {
        for (int i = 0; i < SORT_VALUES.length; i++) {
            if (SORT_VALUES[i].equals(mode)) return SORT_SHORT[i];
        }
        return SORT_SHORT[0];
    }

    public static String catLabel(String cat) {
        for (int i = 0; i < CAT_VALUES.length; i++) {
            if (CAT_VALUES[i].equals(cat)) return CAT_LABELS[i];
        }
        return CAT_LABELS[0];
    }

    /** Loads every launchable app in the chosen order. Safe to call off the main thread. */
    public static List<Item> load(Context ctx, Prefs prefs) {
        List<Item> out = new ArrayList<>();
        PackageManager pm = ctx.getPackageManager();
        List<Shell.AppEntry> apps = Shell.getLauncherApps(ctx);
        for (Shell.AppEntry e : apps) {
            if (e == null || e.component == null) continue;
            int slash = e.component.indexOf('/');
            String pkg = slash > 0 ? e.component.substring(0, slash) : e.component;
            String label = e.label == null ? pkg : e.label;
            String hay = (e.component + " " + label).toLowerCase(Locale.ROOT);
            boolean emu = containsAny(hay, EMULATOR_WORDS);
            boolean game = false;
            if (!emu) {
                ApplicationInfo ai = null;
                try { ai = pm.getApplicationInfo(pkg, 0); } catch (Throwable ignored) { }
                if (ai != null && ai.category == ApplicationInfo.CATEGORY_GAME) {
                    game = true;
                } else {
                    game = containsAny((label + " " + pkg).toLowerCase(Locale.ROOT), GAME_WORDS)
                            && !containsAny(hay, new String[]{"gameassistant", "gamelauncher",
                            "gamehub", "gamespace"});
                }
            }
            boolean system = false;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            } catch (Throwable ignored) { }
            out.add(new Item(e.component, label, game, emu, system,
                    looksDualScreen(e.component, label)));
        }
        sort(out, prefs.sortMode(), prefs.customOrder(), prefs.appStats());
        return out;
    }

    /** Keeps only the apps belonging to the active category tab. */
    public static List<Item> filter(List<Item> items, String category) {
        if (items == null) return new ArrayList<>();
        if (CAT_GAME.equals(category) || CAT_EMU.equals(category) || CAT_SYSTEM.equals(category)) {
            List<Item> out = new ArrayList<>();
            for (Item it : items) {
                boolean ok = CAT_GAME.equals(category) ? it.game
                        : CAT_EMU.equals(category) ? it.emulator : it.system;
                if (ok) out.add(it);
            }
            return out;
        }
        return new ArrayList<>(items);
    }

    /** stats: component -> { lastUsedMillis, useCount }. */
    private static void sort(List<Item> items, String mode, List<String> customOrder,
                             Map<String, long[]> stats) {
        final Collator col = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        final Comparator<Item> byName = (a, b) -> {
            int c = col.compare(a.label, b.label);
            return c != 0 ? c : a.component.compareTo(b.component);
        };
        Comparator<Item> cmp;
        switch (mode) {
            case SORT_NAME_DESC:
                cmp = (a, b) -> byName.compare(b, a);
                break;
            case SORT_RECENT_ASC:
                cmp = (a, b) -> compareStat(a, b, stats, 0, true, byName);
                break;
            case SORT_RECENT_DESC:
                cmp = (a, b) -> compareStat(a, b, stats, 0, false, byName);
                break;
            case SORT_COUNT_ASC:
                cmp = (a, b) -> compareStat(a, b, stats, 1, true, byName);
                break;
            case SORT_COUNT_DESC:
                cmp = (a, b) -> compareStat(a, b, stats, 1, false, byName);
                break;
            case SORT_CUSTOM: {
                final Map<String, Integer> rank = new HashMap<>();
                for (int i = 0; i < customOrder.size(); i++) rank.put(customOrder.get(i), i);
                cmp = (a, b) -> {
                    Integer ra = rank.get(a.component), rb = rank.get(b.component);
                    if (ra != null && rb != null) return ra.compareTo(rb);
                    if (ra != null) return -1;
                    if (rb != null) return 1;
                    return byName.compare(a, b);
                };
                break;
            }
            default:
                cmp = byName;
                break;
        }
        items.sort(cmp);
    }

    /** Never-used apps (0) sort last for descending orders, first for ascending ones. */
    private static int compareStat(Item a, Item b, Map<String, long[]> stats,
                                   int slot, boolean asc, Comparator<Item> byName) {
        long[] sa = stats.get(a.component), sb = stats.get(b.component);
        long va = sa == null ? 0 : sa[slot];
        long vb = sb == null ? 0 : sb[slot];
        if (va != vb) {
            if (asc) return Long.compare(va, vb);
            if (va == 0) return 1;
            if (vb == 0) return -1;
            return Long.compare(vb, va);
        }
        return byName.compare(a, b);
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }
}
