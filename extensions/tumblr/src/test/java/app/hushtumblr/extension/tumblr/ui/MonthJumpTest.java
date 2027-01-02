/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.Calendar;
import java.util.EnumSet;
import java.util.GregorianCalendar;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.shared.settings.PauseForTests;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.PatchFamilyForTests;
import app.hushtumblr.extension.tumblr.settings.Settings;

/** D#40: a blog's old posts were only reachable by scrolling through everything newer. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MonthJumpTest {
    private static final String HOST = "api-http2.tumblr.com", PATH = "/v2/blog/staff.tumblr.com/posts";
    private static final String LIKES = "/v2/blog/staff.tumblr.com/likes";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

    @Before public void setUp() {
        PatchFamilyForTests.inBuild(EnumSet.allOf(PatchFamily.class));
        PatchFamilyForTests.capabilities(EnumSet.allOf(PatchFamily.Capability.class));
        Settings.JUMP_TO_MONTH.resetToDefault();
        PauseForTests.resume();
        HookStatus.clear();
        MonthJump.resetForTests();
    }

    @After public void restore() {
        Settings.JUMP_TO_MONTH.resetToDefault();
        PatchFamilyForTests.inBuild(null);
        PatchFamilyForTests.capabilities(null);
        PauseForTests.resume();
        HookStatus.clear();
        MonthJump.resetForTests();
    }

    /** A Posts tab that counts its reloads. */
    private static class Tab implements HushBlogTab {
        final String blog;
        final View view;
        int reloads;

        Tab(String blog, View view) {
            this.blog = blog;
            this.view = view;
        }

        @Override public String hushBlog() { return blog; }
        @Override public View hushView() { return view; }
        @Override public void hushReload() { reloads++; }
    }

    private static final class LikesTab extends Tab implements HushLikesTab {
        LikesTab(String blog, View view) { super(blog, view); }
    }

    /** The first second of the month after [month] of [year], as Tumblr's before takes it. */
    private static long after(int year, int month) {
        return new GregorianCalendar(year, month + 1, 1).getTimeInMillis() / 1000L;
    }

    private static String page(String... posts) {
        return "{\"meta\":{\"status\":200},\"response\":{\"posts\":[" + String.join(",", posts) + "],\"_links\":{\"next\":{\"href\":\"/n\"}}}}";
    }

    /** A page of likes. Each post here is a lot older than its like. */
    private static String likes(long... liked) {
        StringBuilder rows = new StringBuilder();
        for (int k = 0; k < liked.length; k++) rows.append(k == 0 ? "" : ",")
                .append("{\"object_type\":\"post\",\"id\":").append(k + 1).append(",\"timestamp\":5,\"liked_timestamp\":").append(liked[k]).append('}');
        return "{\"response\":{\"liked_posts\":[" + rows + "]}}";
    }

    private static String post(int id, long timestamp, boolean pinned) {
        return "{\"object_type\":\"post\",\"id\":" + id + ",\"timestamp\":" + timestamp + (pinned ? ",\"is_pinned\":true}" : "}");
    }

    @Test public void theMenuGainsAChoiceOnlyWithTheSwitchOn() {
        assertFalse(Settings.JUMP_TO_MONTH.defaultValue);
        View content = new View(activity);
        int[] closed = {0};
        HushBlogSheet sheet = () -> closed[0]++;
        MonthJump.opening(sheet);
        assertSame(content, MonthJump.withChoice(content));

        Settings.JUMP_TO_MONTH.save(true);
        View shown = MonthJump.withChoice(content);
        assertNotSame(content, shown);
        LinearLayout whole = (LinearLayout) shown;
        assertSame("Tumblr's own choices stay on top", content, whole.getChildAt(0));
        TextView choice = (TextView) whole.getChildAt(1);
        assertEquals("Jump to a month", choice.getText().toString());
        choice.performClick();
        assertEquals("tapping it closes the menu", 1, closed[0]);
        assertEquals("with neither tab on screen it says where to go", "Open the blog's Posts or Likes tab first.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void aPickedMonthGoesOnTheBlogsNextFirstPageAndOnlyOnce() {
        Tab tab = new Tab("staff", new View(activity));
        MonthJump.jump(tab, "staff", 2014, Calendar.DECEMBER);
        assertEquals(1, tab.reloads);
        assertNull("another blog's posts", MonthJump.take("GET", HOST, "/v2/blog/other.tumblr.com/posts", null));
        assertNull("a later page", MonthJump.take("GET", HOST, PATH, "npf=true&page_number=abc"));
        assertNull("the full-screen viewer's page", MonthJump.take("GET", HOST, PATH, "hush_blog_viewer=next"));
        assertNull("the blog's likes", MonthJump.take("GET", HOST, LIKES, null));
        MonthJump.Jump jump = MonthJump.take("GET", HOST, PATH, "fields%5Bblogs%5D=name&before_id=");
        assertNotNull(jump);
        assertEquals("December runs into the next year", after(2014, Calendar.DECEMBER), jump.monthStart(1));
        assertEquals(new GregorianCalendar(2015, Calendar.JANUARY, 1).getTimeInMillis() / 1000L, jump.monthStart(1));
        assertEquals("npf=true&before=" + after(2014, Calendar.DECEMBER), jump.ask("npf=true"));
        assertNull("it's used up", MonthJump.take("GET", HOST, PATH, null));
    }

    @Test public void aMonthNoRequestCameForIsForgotten() {
        MonthJump.jump(new Tab("staff", new View(activity)), "staff", 2014, Calendar.MAY);
        ShadowSystemClock.advanceBy(Duration.ofMillis(MonthJump.WAIT + 1000));
        assertNull(MonthJump.take("GET", HOST, PATH, null));
    }

    @Test public void theRequestKeepsItsOwnParametersAndTakesTheMonth() {
        assertEquals("before=9", MonthJump.asking(null, "before", "9"));
        assertEquals("fields%5Bblogs%5D=name&npf=true&before=9", MonthJump.asking("fields%5Bblogs%5D=name&before_id=&npf=true", "before", "9"));
    }

    @Test public void theMonthsPageStartsWithTheMonthNotWithAPinnedPost() throws JSONException {
        String body = page(post(1, 500, true), post(2, 90, false), post(3, 80, false));
        JSONObject response = new JSONObject(MonthJump.monthPage(body, false, false, 100)).getJSONObject("response");
        assertEquals(2, response.getJSONArray("posts").length());
        assertEquals(2, response.getJSONArray("posts").getJSONObject(0).getInt("id"));
        assertEquals("the way to the next page stays", "/n", response.getJSONObject("_links").getJSONObject("next").getString("href"));
        String unmarked = page(post(1, 500, false), post(2, 90, false));
        assertEquals("a newer post Tumblr didn't mark as pinned goes too", 1,
                new JSONObject(MonthJump.monthPage(unmarked, false, false, 100)).getJSONObject("response").getJSONArray("posts").length());
        String plain = page(post(2, 90, false));
        assertSame("a page with nothing pinned goes on untouched", plain, MonthJump.monthPage(plain, false, false, 100));
    }

    @Test public void aPageThatIsntTheMonthsIsRefused() throws JSONException {
        assertNull("newer posts", MonthJump.monthPage(page(post(2, 100, false), post(3, 120, false)), false, false, 100));
        assertNull("no list at all", MonthJump.monthPage("{\"response\":{}}", false, false, 100));
        assertEquals("nothing that old", MonthJump.NOTHING, MonthJump.monthPage(page(), false, false, 100));
        assertEquals("only the pinned post", MonthJump.NOTHING, MonthJump.monthPage(page(post(1, 500, true)), false, false, 100));
    }

    @Test public void aMonthOfLikesGoesByWhenEachPostWasLiked() throws JSONException {
        MonthJump.jump(new LikesTab("staff", new View(activity)), "staff", 2014, Calendar.MAY);
        assertNull("the blog's posts", MonthJump.take("GET", HOST, PATH, null));
        MonthJump.Jump jump = MonthJump.take("GET", HOST, LIKES, "sort_order=desc&npf=true");
        long end = after(2014, Calendar.MAY);
        assertEquals("sort_order=desc&npf=true&before=" + end, jump.ask("sort_order=desc&npf=true"));
        String body = likes(end - 1, end - 90);
        assertSame(body, jump.page(body));
        assertNull("the newest likes", jump.page(likes(end + 90, end)));
        assertEquals(MonthJump.NOTHING, jump.page(likes()));
        MonthJump.nothingThen(jump);
        assertEquals("Couldn't find likes from May 2014, so here's the usual list.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void likesWithTheOldestOnTopStartAtTheMonthsFirstLike() throws JSONException {
        MonthJump.jump(new LikesTab("staff", new View(activity)), "staff", 2014, Calendar.MAY);
        MonthJump.Jump jump = MonthJump.take("GET", HOST, LIKES, "sort_order=asc");
        long start = after(2014, Calendar.APRIL);
        assertEquals("Tumblr leaves out the moment it's given", "sort_order=asc&after=" + (start - 1), jump.ask("sort_order=asc"));
        String body = likes(start, start + 90);
        assertSame(body, jump.page(body));
        assertNull("the oldest likes", jump.page(likes(7, 8)));
        MonthJump.arrived(jump);
        assertEquals("Likes from May 2014 and newer. Pull down for the oldest ones.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void oldestFirstSortsTheBlogsPosts() throws JSONException {
        MonthJump.oldestFirst(new Tab("staff", new View(activity)), "staff");
        MonthJump.Jump jump = MonthJump.take("GET", HOST, PATH, "sort=desc&npf=true&before_id=");
        assertEquals("npf=true&sort=asc", jump.ask("sort=desc&npf=true&before_id="));
        String body = page(post(9, 500, true), post(1, 80, false), post(2, 90, false));
        assertSame("a pinned post may sit on top", body, jump.page(body));
        assertNull("still newest first", jump.page(page(post(2, 90, false), post(1, 80, false))));
        assertNull("no posts", jump.page(page()));
    }

    /**
     * The dialog the menu's choice opens with [tab] filling the screen. Robolectric never tells a
     * window that the app is visible, and a tab in a hidden window isn't the one being read.
     */
    private AlertDialog asked(Tab tab) {
        activity.setContentView(tab.view);
        ReflectionHelpers.setField(ReflectionHelpers.callInstanceMethod(tab.view, "getViewRootImpl"), "mAppVisible", true);
        tab.view.getRootView().requestLayout();
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, tab.view.getWindowVisibility());
        MonthJump.resumed(tab);
        MonthJump.offer();
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    @Test public void thePostsTabOffersOldestFirst() {
        Tab tab = new Tab("staff", new View(activity));
        asked(tab).getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(1, tab.reloads);
        assertSame(MonthJump.Kind.OLDEST, MonthJump.take("GET", HOST, PATH, null).kind);
    }

    @Test public void theLikesTabHasOnlyTheMonthSinceTumblrSortsLikesItself() {
        Tab tab = new LikesTab("staff", new View(activity));
        AlertDialog dialog = asked(tab);
        assertEquals(View.GONE, dialog.getButton(AlertDialog.BUTTON_NEUTRAL).getVisibility());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(1, tab.reloads);
        assertSame(MonthJump.Kind.LIKES, MonthJump.take("GET", HOST, LIKES, null).kind);
    }

    @Test public void aPauseOrABuildWithoutTheHooksLeavesTheMenuAlone() {
        Settings.JUMP_TO_MONTH.save(true);
        View content = new View(activity);
        HushBlogSheet sheet = () -> { };
        MonthJump.opening(sheet);
        PatchFamilyForTests.capabilities(EnumSet.complementOf(EnumSet.of(PatchFamily.Capability.MONTH_JUMP)));
        assertSame(content, MonthJump.withChoice(content));
        PatchFamilyForTests.capabilities(EnumSet.allOf(PatchFamily.Capability.class));
        assertTrue(MonthJump.withChoice(content) instanceof LinearLayout);
    }

    /** Whether the menu gains the choice now, for the paused-hooks check. */
    public static boolean offers(Context context) {
        HushBlogSheet sheet = () -> { };
        MonthJump.opening(sheet);
        return MonthJump.withChoice(new View(context)) instanceof LinearLayout;
    }
}
