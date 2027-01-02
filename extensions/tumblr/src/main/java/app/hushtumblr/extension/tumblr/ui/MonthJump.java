/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import app.hushtumblr.extension.shared.L10n;
import app.hushtumblr.extension.shared.ResourceType;
import app.hushtumblr.extension.shared.ResourceUtils;
import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.HushTumblrPreferenceFragment;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.ScreenColors;
import app.hushtumblr.extension.tumblr.settings.Settings;

/**
 * Jump to a month (discussion #40). Tumblr's app has no archive, so reaching a blog's old posts means
 * scrolling through everything newer. With the switch on, the menu in a blog's header ends in one more
 * choice. It asks for a month, then has the Posts tab load again the way pulling down does, and
 * {@link MonthJumpPages} sends that one request with Tumblr's own {@code before} on it. Tumblr answers
 * with the posts older than that moment and a link to the page after them, so the tab scrolls on from
 * there by itself. The next pull down is a plain reload, and so is opening the blog again.
 *
 * <p>The Likes tab goes by when each post was liked. Tumblr sorts your own likes either way there, so a
 * month picked while the oldest are on top starts at the month's first like instead of its last. The
 * Posts tab has no such sort, so the same dialog offers a blog's posts from its first one on.
 */
public final class MonthJump {
    static final String STEP = "month jump";
    /** What the report counts: the choice added to a menu, a month that came, and one that didn't. */
    static final String OFFERED = "choice added to a blog's menu", ARRIVED = "month opened", MISSED = "month not opened";
    /** How long the tab has to send its request once a month is picked. */
    static final long WAIT = 15_000L;
    /** Tumblr opened in February 2007. */
    static final int FIRST_YEAR = 2007;
    /** What {@link #monthPage} answers when Tumblr has nothing that old. */
    static final String NOTHING = "";
    private static final String ICON = "material_ic_calendar_black_24dp";
    /** The parameters that say where in a blog a page starts. */
    private static final Set<String> STARTS = new HashSet<>(Arrays.asList(
            "before", "before_id", "after", "after_id", "offset", "page", "page_number", BlogPages.MARKER));

    /** The Posts tab and the Likes tab shown last. Held weakly, like the menu being built. All belong to the main thread. */
    private static WeakReference<HushBlogTab> posts = new WeakReference<>(null), likes = new WeakReference<>(null);
    private static WeakReference<HushBlogSheet> sheet = new WeakReference<>(null);
    private static Jump last;
    /** What the tab's next request is for, taken by the request itself on its own thread. */
    private static final AtomicReference<Jump> NEXT = new AtomicReference<>();

    private MonthJump() {
    }

    /** A month of a blog's posts, a month of its likes, or all its posts from the first one on. */
    enum Kind { POSTS, LIKES, OLDEST }

    /** One pick for one blog. */
    static final class Jump {
        final Kind kind;
        final String blog;
        final int year, month;
        final long until = SystemClock.uptimeMillis() + WAIT;
        /** Whether the Likes tab has the oldest on top. The request says, so it's read from there. */
        boolean rising;

        Jump(Kind kind, String blog, int year, int month) {
            this.kind = kind;
            this.blog = blog;
            this.year = year;
            this.month = month;
        }

        /** The first second, here, of the month [later] months on. */
        long monthStart(int later) {
            return new GregorianCalendar(year, month + later, 1).getTimeInMillis() / 1000L;
        }

        /** The encoded [query] of the tab's own request, asking for this. Tumblr leaves out the moment it's given. */
        String ask(String query) {
            if (kind == Kind.OLDEST) return asking(query, "sort", "asc");
            rising = kind == Kind.LIKES && says(query, "sort_order", "asc");
            return rising ? asking(query, "after", String.valueOf(monthStart(0) - 1)) : asking(query, "before", String.valueOf(monthStart(1)));
        }

        /** Tumblr's answer [body] as the tab gets it, {@link #NOTHING} or null, as {@link #monthPage} has it. */
        String page(String body) throws JSONException {
            return kind == Kind.OLDEST ? oldestPage(body) : monthPage(body, kind == Kind.LIKES, rising, monthStart(rising ? 0 : 1));
        }

        /** The month as this language writes it. */
        String name() {
            Locale locale = L10n.locale();
            return new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale)
                    .format(new Date(new GregorianCalendar(year, month, 1).getTimeInMillis()));
        }
    }

    private static boolean on() {
        if (!Utils.settingsReady() || !PatchFamily.Capability.MONTH_JUMP.installed()) return false;
        HookStatus.invoked(FamilyNames.JUMP_TO_MONTH);
        return Settings.JUMP_TO_MONTH.get();
    }

    /** Called as any tab of a blog's page comes to the front. */
    public static void resumed(Object fragment) {
        if (fragment instanceof HushLikesTab) likes = new WeakReference<>((HushBlogTab) fragment);
        else if (fragment instanceof HushBlogTab) posts = new WeakReference<>((HushBlogTab) fragment);
    }

    /** Called first thing as the menu in a blog's header builds its view. */
    public static void opening(Object fragment) {
        sheet = new WeakReference<>(fragment instanceof HushBlogSheet ? (HushBlogSheet) fragment : null);
    }

    /** Called with the [content] the menu built, right before it's handed back. Answers what the menu shows. Never throws. */
    public static View withChoice(View content) {
        try {
            HushBlogSheet menu = sheet.get();
            if (content == null || menu == null || !on()) return content;
            Context context = content.getContext();
            LinearLayout whole = new LinearLayout(context);
            whole.setOrientation(LinearLayout.VERTICAL);
            TextView choice = choice(context);
            choice.setOnClickListener(pressed -> {
                try {
                    menu.hushClose();
                } catch (Throwable failure) {
                    HookStatus.threw(FamilyNames.JUMP_TO_MONTH, STEP, failure);
                }
                offer();
            });
            whole.setOnApplyWindowInsetsListener(MonthJump::overTheNavigationBar);
            // The choice keeps its height and Tumblr's own list takes what's left, so a short screen still shows it.
            whole.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            whole.addView(choice, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            HookStatus.counted(FamilyNames.JUMP_TO_MONTH, OFFERED);
            return whole;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, STEP, failure);
            return content;
        }
    }

    /** Your own blog's older header has a plain options menu. Called as it's filled. Never throws. */
    public static void menu(Menu menu) {
        try {
            if (menu == null || !on()) return;
            menu.add(L10n.t("Jump to a month")).setOnMenuItemClickListener(item -> {
                offer();
                return true;
            });
            HookStatus.counted(FamilyNames.JUMP_TO_MONTH, OFFERED);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, STEP, failure);
        }
    }

    /** Tumblr's list keeps clear of the navigation bar at its own bottom. The choice under it does that now, for both. */
    private static WindowInsets overTheNavigationBar(View whole, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Insets bars = insets.getInsets(WindowInsets.Type.navigationBars());
            whole.setPadding(0, 0, 0, bars.bottom);
            return new WindowInsets.Builder(insets)
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(bars.left, bars.top, bars.right, 0)).build();
        }
        whole.setPadding(0, 0, 0, insets.getSystemWindowInsetBottom());
        return insets.replaceSystemWindowInsets(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), 0);
    }

    private static TextView choice(Context context) {
        TextView choice = new TextView(context);
        choice.setText(L10n.t("Jump to a month"));
        choice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        ColorStateList color = AltTextCaptions.captionColor(context, choice);
        choice.setTextColor(color);
        choice.setGravity(Gravity.CENTER_VERTICAL);
        choice.setMinHeight(dp(context, 48));
        choice.setPaddingRelative(dp(context, 16), 0, dp(context, 16), 0);
        int icon = ResourceUtils.getIdentifier(context, ResourceType.DRAWABLE, ICON);
        Drawable calendar = icon == 0 ? null : context.getDrawable(icon);
        if (calendar != null) {
            calendar = calendar.mutate();
            calendar.setTintList(color);
            calendar.setBounds(0, 0, dp(context, 24), dp(context, 24));
            choice.setCompoundDrawablesRelative(calendar, null, null, null);
            choice.setCompoundDrawablePadding(dp(context, 16));
        }
        TypedArray pressed = context.obtainStyledAttributes(new int[] {android.R.attr.selectableItemBackground});
        choice.setBackground(pressed.getDrawable(0));
        pressed.recycle();
        return choice;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** Asks which month of the blog on screen to go to. */
    static void offer() {
        try {
            HushBlogTab tab = front(posts.get());
            if (tab == null) tab = front(likes.get());
            String blog = tab == null ? null : tab.hushBlog();
            if (blog == null || blog.isEmpty()) {
                Utils.showToastShort(L10n.t("Open the blog's Posts or Likes tab first."));
                return;
            }
            pick(tab, tab.hushView().getContext(), blog);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, STEP, failure);
        }
    }

    /** [tab] when it's the one being looked at, or null. */
    private static HushBlogTab front(HushBlogTab tab) {
        View view = tab == null ? null : tab.hushView();
        return view != null && onScreen(view) ? tab : null;
    }

    /** Whether the tab [view] is the one being looked at, not a neighbor waiting off to the side or a page under this one. */
    private static boolean onScreen(View view) {
        if (!view.isShown() || view.getWindowVisibility() != View.VISIBLE) return false;
        int[] at = new int[2];
        view.getLocationInWindow(at);
        int middle = at[0] + view.getWidth() / 2;
        return middle >= 0 && middle <= view.getRootView().getWidth();
    }

    private static void pick(HushBlogTab tab, Context screen, String blog) {
        Context context = HushTumblrPreferenceFragment.themed(screen);
        Calendar now = Calendar.getInstance();
        int thisYear = now.get(Calendar.YEAR), thisMonth = now.get(Calendar.MONTH);
        Jump again = last != null && last.blog.equals(blog) ? last : null;
        NumberPicker year = wheel(context, L10n.t("Year"), FIRST_YEAR, thisYear, again == null ? thisYear : again.year);
        NumberPicker month = wheel(context, L10n.t("Month"), 0, 11, 0);
        month.setDisplayedValues(months());
        // No month that hasn't come yet.
        month.setMaxValue(year.getValue() == thisYear ? thisMonth : 11);
        month.setValue(again == null ? thisMonth : again.month);
        year.setOnValueChangedListener((wheel, old, picked) -> month.setMaxValue(picked == thisYear ? thisMonth : 11));
        LinearLayout both = new LinearLayout(context);
        both.setGravity(Gravity.CENTER_HORIZONTAL);
        String order = DateFormat.getBestDateTimePattern(L10n.locale(), "yMMMM");
        boolean yearFirst = order.indexOf('y') < Math.max(order.indexOf('M'), order.indexOf('L'));
        both.addView(yearFirst ? year : month);
        both.addView(yearFirst ? month : year);
        both.setPadding(0, dp(context, 8), 0, 0);
        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(L10n.t("Jump to a month"))
                .setView(both)
                .setNegativeButton(L10n.t("Cancel"), null)
                .setPositiveButton(L10n.t("Jump"), (shown, which) -> jump(tab, blog, year.getValue(), month.getValue()));
        // Tumblr has its own sort at the top of your likes.
        if (!(tab instanceof HushLikesTab))
            builder.setNeutralButton(L10n.t("Oldest first"), (shown, which) -> oldestFirst(tab, blog));
        AlertDialog dialog = builder.create();
        dialog.show();
        ScreenColors.dialog(dialog);
    }

    private static NumberPicker wheel(Context context, String name, int least, int most, int value) {
        NumberPicker wheel = new NumberPicker(context);
        wheel.setContentDescription(name);
        // Turned, not typed into, so no keyboard comes up over the dialog.
        wheel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        wheel.setMinValue(least);
        wheel.setMaxValue(most);
        wheel.setValue(value);
        wheel.setWrapSelectorWheel(false);
        return wheel;
    }

    private static String[] months() {
        SimpleDateFormat name = new SimpleDateFormat("LLLL", L10n.locale());
        String[] months = new String[12];
        for (int k = 0; k < months.length; k++) months[k] = name.format(new Date(new GregorianCalendar(2007, k, 1).getTimeInMillis()));
        return months;
    }

    /** Has the tab load again, its next request meant for the picked month. */
    static void jump(HushBlogTab tab, String blog, int year, int month) {
        last = new Jump(tab instanceof HushLikesTab ? Kind.LIKES : Kind.POSTS, blog, year, month);
        reload(tab, last);
    }

    /** Has the Posts tab load again from the blog's first post on. */
    static void oldestFirst(HushBlogTab tab, String blog) {
        reload(tab, new Jump(Kind.OLDEST, blog, FIRST_YEAR, 0));
    }

    private static void reload(HushBlogTab tab, Jump jump) {
        try {
            toTop(tab.hushView());
            NEXT.set(jump);
            tab.hushReload();
        } catch (Throwable failure) {
            NEXT.compareAndSet(jump, null);
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, STEP, failure);
            offline(jump);
        }
    }

    /** A reload fills the list again but leaves it where it was scrolled, so it goes to its top first. */
    private static void toTop(View view) {
        if (view == null) return;
        int screen = Math.max(view.getHeight(), 1) * 4;
        for (int k = 0; k < 50 && view.canScrollVertically(-1); k++) view.scrollBy(0, -screen);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int k = 0; k < group.getChildCount(); k++) toTop(group.getChildAt(k));
        }
    }

    /** The pick, when this is its blog's own request for the top of that list. It's handed out once. */
    static Jump take(String method, String host, String path, String query) {
        Jump jump = NEXT.get();
        if (jump == null) return null;
        if (SystemClock.uptimeMillis() > jump.until) {
            NEXT.compareAndSet(jump, null);
            return null;
        }
        if (!BlogPages.blogList(method, host, path, jump.kind == Kind.LIKES ? "/likes" : "/posts")
                || !BlogPages.pageOf(path, jump.blog) || !fromTheTop(query)) return null;
        return NEXT.compareAndSet(jump, null) ? jump : null;
    }

    /** Whether the encoded [query] starts at the top of a list. Tumblr sends some of its parameters empty. */
    private static boolean fromTheTop(String query) {
        if (query == null) return true;
        for (String pair : query.split("&", -1)) {
            int is = pair.indexOf('=');
            if (is >= 0 && is < pair.length() - 1 && STARTS.contains(pair.substring(0, is))) return false;
        }
        return true;
    }

    /** Whether the encoded [query] gives [name] the [value]. */
    static boolean says(String query, String name, String value) {
        return query != null && Arrays.asList(query.split("&", -1)).contains(name + "=" + value);
    }

    /** The encoded [query] with [name] at [value], and nothing else that says where its list starts. */
    static String asking(String query, String name, String value) {
        StringBuilder asked = new StringBuilder();
        if (query != null) for (String pair : query.split("&", -1)) {
            int is = pair.indexOf('=');
            String its = is < 0 ? pair : pair.substring(0, is);
            if (its.isEmpty() || its.equals(name) || STARTS.contains(its)) continue;
            asked.append(pair).append('&');
        }
        return asked.append(name).append('=').append(value).toString();
    }

    /** Whether the list's entry [row] is a post. Tumblr puts cards between them. */
    private static boolean isPost(JSONObject row) {
        return row != null && "post".equals(row.optString("object_type", "post"));
    }

    /**
     * Tumblr's answer [body] from the month on, without any post on the wrong side of [edge], in Unix
     * seconds: posts go on from just before it, and with [rising] from it on. [liked] posts go by when
     * the blog liked them. The post pinned to a blog's top goes too. {@link #NOTHING} when that leaves
     * nothing because there was nothing, and null when no post was on the right side, which means
     * Tumblr didn't go by the month.
     */
    static String monthPage(String body, boolean liked, boolean rising, long edge) throws JSONException {
        JSONObject root = new JSONObject(body);
        JSONObject response = root.optJSONObject("response");
        String list = liked ? "liked_posts" : "posts";
        JSONArray rows = response == null ? null : response.optJSONArray(list);
        if (rows == null) return null;
        JSONArray kept = new JSONArray();
        boolean right = false, wrong = false;
        for (int k = 0; k < rows.length(); k++) {
            JSONObject row = rows.optJSONObject(k);
            if (isPost(row)) {
                if (!liked && !right && row.optBoolean("is_pinned")) continue;
                long at = row.optLong(liked ? "liked_timestamp" : "timestamp");
                if (at > 0 && rising == at < edge) {
                    wrong = true;
                    continue;
                }
                right |= at > 0;
            }
            kept.put(rows.get(k));
        }
        if (!right) return wrong || kept.length() > 0 ? null : NOTHING;
        if (kept.length() == rows.length()) return body;
        response.put(list, kept);
        return root.toString();
    }

    /** Tumblr's answer [body] when its posts do go from older to newer, or null. A pinned post may still be on top. */
    static String oldestPage(String body) throws JSONException {
        JSONObject response = new JSONObject(body).optJSONObject("response");
        JSONArray rows = response == null ? null : response.optJSONArray("posts");
        if (rows == null) return null;
        long last = 0;
        for (int k = 0; k < rows.length(); k++) {
            JSONObject row = rows.optJSONObject(k);
            if (!isPost(row) || row.optBoolean("is_pinned")) continue;
            long made = row.optLong("timestamp");
            if (made < last) return null;
            last = made;
        }
        return last == 0 ? null : body;
    }

    static void arrived(Jump jump) {
        HookStatus.counted(FamilyNames.JUMP_TO_MONTH, ARRIVED);
        Utils.showToastLong(jump.kind == Kind.OLDEST ? L10n.t("Oldest posts first. Pull down for the newest ones.")
                : jump.kind == Kind.POSTS ? L10n.f("Posts from %1$s and older. Pull down for the newest ones.", jump.name())
                : jump.rising ? L10n.f("Likes from %1$s and newer. Pull down for the oldest ones.", jump.name())
                : L10n.f("Likes from %1$s and older. Pull down for the newest ones.", jump.name()));
    }

    /** The blog has nothing from that month or past it. */
    static void nothingThen(Jump jump) {
        if (jump.kind == Kind.POSTS) missed(L10n.f("Nothing from %1$s or earlier, so here are the newest posts.", jump.name()));
        else failed(jump);
    }

    /** Tumblr's answer wasn't what was asked for, so the tab gets its usual list. */
    static void failed(Jump jump) {
        missed(jump.kind == Kind.OLDEST ? L10n.t("Couldn't sort the posts, so here are the newest ones.")
                : jump.kind == Kind.LIKES ? L10n.f("Couldn't find likes from %1$s, so here's the usual list.", jump.name())
                : L10n.t("Couldn't get that month, so here are the newest posts."));
    }

    /** No answer at all, so the tab keeps what it had. */
    static void offline(Jump jump) {
        missed(jump.kind == Kind.OLDEST ? L10n.t("Couldn't get the oldest posts. Try again.") : L10n.t("Couldn't get that month. Try again."));
    }

    private static void missed(String words) {
        HookStatus.counted(FamilyNames.JUMP_TO_MONTH, MISSED);
        Utils.showToastLong(words);
    }

    static void resetForTests() {
        posts = likes = new WeakReference<>(null);
        sheet = new WeakReference<>(null);
        last = null;
        NEXT.set(null);
    }
}
