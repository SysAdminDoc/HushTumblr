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
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.shadows.ShadowToast;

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
    private static final class Tab implements HushBlogTab {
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

    /** The first second of the month after [month] of [year], as Tumblr's before takes it. */
    private static long after(int year, int month) {
        return new GregorianCalendar(year, month + 1, 1).getTimeInMillis() / 1000L;
    }

    private static String page(String... posts) {
        return "{\"meta\":{\"status\":200},\"response\":{\"posts\":[" + String.join(",", posts) + "],\"_links\":{\"next\":{\"href\":\"/n\"}}}}";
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
        assertEquals("with no Posts tab on screen it says where to go", "Open the blog's Posts tab first.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void aPickedMonthGoesOnTheBlogsNextFirstPageAndOnlyOnce() {
        Tab tab = new Tab("staff", new View(activity));
        MonthJump.jump(tab, "staff", 2014, Calendar.DECEMBER);
        assertEquals(1, tab.reloads);
        assertNull("another blog's posts", MonthJump.take("GET", HOST, "/v2/blog/other.tumblr.com/posts", null));
        assertNull("a later page", MonthJump.take("GET", HOST, PATH, "npf=true&page_number=abc"));
        assertNull("the full-screen viewer's page", MonthJump.take("GET", HOST, PATH, "hush_blog_viewer=next"));
        assertNull("the blog's likes", MonthJump.take("GET", HOST, "/v2/blog/staff.tumblr.com/likes", null));
        MonthJump.Jump jump = MonthJump.take("GET", HOST, PATH, "fields%5Bblogs%5D=name&before_id=");
        assertNotNull(jump);
        assertEquals("December runs into the next year", after(2014, Calendar.DECEMBER), jump.before);
        assertEquals(new GregorianCalendar(2015, Calendar.JANUARY, 1).getTimeInMillis() / 1000L, jump.before);
        assertNull("it's used up", MonthJump.take("GET", HOST, PATH, null));
    }

    @Test public void aMonthNoRequestCameForIsForgotten() {
        MonthJump.jump(new Tab("staff", new View(activity)), "staff", 2014, Calendar.MAY);
        ShadowSystemClock.advanceBy(Duration.ofMillis(MonthJump.WAIT + 1000));
        assertNull(MonthJump.take("GET", HOST, PATH, null));
    }

    @Test public void theRequestKeepsItsOwnParametersAndTakesTheMonth() {
        assertEquals("before=9", MonthJump.olderThan(null, 9));
        assertEquals("fields%5Bblogs%5D=name&npf=true&before=9", MonthJump.olderThan("fields%5Bblogs%5D=name&before_id=&npf=true", 9));
    }

    @Test public void theMonthsPageStartsWithTheMonthNotWithAPinnedPost() throws JSONException {
        String body = page(post(1, 500, true), post(2, 90, false), post(3, 80, false));
        JSONObject response = new JSONObject(MonthJump.monthPage(body, 100)).getJSONObject("response");
        assertEquals(2, response.getJSONArray("posts").length());
        assertEquals(2, response.getJSONArray("posts").getJSONObject(0).getInt("id"));
        assertEquals("the way to the next page stays", "/n", response.getJSONObject("_links").getJSONObject("next").getString("href"));
        String unmarked = page(post(1, 500, false), post(2, 90, false));
        assertEquals("a newer post Tumblr didn't mark as pinned goes too", 1,
                new JSONObject(MonthJump.monthPage(unmarked, 100)).getJSONObject("response").getJSONArray("posts").length());
        String plain = page(post(2, 90, false));
        assertSame("a page with nothing pinned goes on untouched", plain, MonthJump.monthPage(plain, 100));
    }

    @Test public void aPageThatIsntTheMonthsIsRefused() throws JSONException {
        assertNull("newer posts", MonthJump.monthPage(page(post(2, 100, false), post(3, 120, false)), 100));
        assertNull("no list at all", MonthJump.monthPage("{\"response\":{}}", 100));
        assertEquals("nothing that old", MonthJump.NOTHING, MonthJump.monthPage(page(), 100));
        assertEquals("only the pinned post", MonthJump.NOTHING, MonthJump.monthPage(page(post(1, 500, true)), 100));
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
