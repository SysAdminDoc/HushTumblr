/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.tumblr.posts.postform.blocks.ImageBlock;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.PatchFamilyForTests;
import app.hushtumblr.extension.tumblr.settings.Settings;
import app.hushtumblr.extension.tumblr.ui.PictureReminderForTests.Choice;

/** A post with a picture nobody described waits for an answer before it's sent. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PictureReminderTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Activity editor = Robolectric.buildActivity(Activity.class).setup().get();
    private final List<Object> blocks = new ArrayList<>();
    private int sent;

    @Before public void setUp() {
        PatchFamilyForTests.inBuild(EnumSet.allOf(PatchFamily.class));
        PatchFamilyForTests.capabilities(EnumSet.allOf(PatchFamily.Capability.class));
        Settings.REMIND_IMAGE_DESCRIPTIONS.save(true);
    }

    @After public void restore() {
        Settings.REMIND_IMAGE_DESCRIPTIONS.resetToDefault();
        PatchFamilyForTests.capabilities(null);
        PatchFamilyForTests.inBuild(null);
    }

    @Test public void onlyAPictureWithNoDescriptionHoldsAPost() {
        blocks.add("some text");
        assertFalse("no pictures", holds(Choice.PUBLISH_NOW));
        blocks.add(new ImageBlock("A cat on a wall"));
        assertFalse("every picture described", holds(Choice.PUBLISH_NOW));
        blocks.add(new ImageBlock("   "));
        for (Choice choice : Choice.values()) {
            boolean shared = choice != Choice.SAVE_AS_DRAFT && choice != Choice.PRIVATE;
            assertEquals(choice.name(), shared, holds(choice));
            assertEquals(choice.name(), shared ? "1 picture has no description." : null, said());
        }
        blocks.add(new ImageBlock(null));
        assertTrue(holds(Choice.SCHEDULE));
        assertEquals("2 pictures have no description.", said());
        Settings.REMIND_IMAGE_DESCRIPTIONS.save(false);
        assertFalse("switch off", holds(Choice.PUBLISH_NOW));
        assertNull("and the last bar goes", said());
        assertEquals("nothing went out on its own", 0, sent);
    }

    @Test public void postAnywaySendsOnceAndIsntAskedAboutTheSamePicturesAgain() {
        blocks.add(new ImageBlock(null));
        assertTrue(holds(Choice.PUBLISH_NOW));
        tap(PictureReminder.POST);
        assertEquals(1, sent);
        assertNull(said());
        assertFalse("Tumblr's method runs through the second time", holds(Choice.PUBLISH_NOW));
        blocks.add(new ImageBlock(""));
        assertTrue("a picture added since is asked about", holds(Choice.PUBLISH_NOW));
    }

    @Test public void addGoesToTheFirstPictureWithNone() {
        ImageBlock described = new ImageBlock("A cat"), bare = new ImageBlock(null);
        List<View> shown = new ArrayList<>();
        FrameLayout list = new FrameLayout(editor) {
            @Override public boolean requestChildRectangleOnScreen(View child, Rect rectangle, boolean immediate) {
                shown.add(child);
                return true;
            }
        };
        View first = new Drawn(editor, described), second = new Drawn(editor, bare);
        list.addView(first);
        list.addView(second);
        editor.setContentView(list);
        blocks.addAll(Arrays.asList(described, bare));
        assertTrue(holds(Choice.ADD_TO_QUEUE));
        tap(PictureReminder.ADD);
        assertNull("the bar closes", said());
        assertEquals(1, shown.size());
        assertSame(second, shown.get(0));
        assertEquals("nothing was sent", 0, sent);
    }

    @Test public void theBarGoesOnceEveryPictureIsDescribed() {
        ImageBlock one = new ImageBlock(null), two = new ImageBlock(null);
        blocks.addAll(Arrays.asList(one, two));
        assertTrue(holds(Choice.PUBLISH_NOW));
        one.describe("A cat");
        editor.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
        assertEquals("1 picture has no description.", said());
        two.describe("A dog");
        editor.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
        assertNull(said());
    }

    private boolean holds(Choice choice) {
        return PictureReminder.holds(editor, choice, blocks, "h", () -> sent++);
    }

    /** What the bar says, or null with no bar up. */
    private String said() {
        ShadowLooper.idleMainLooper();
        View bar = editor.getWindow().getDecorView().findViewWithTag(PictureReminder.BAR);
        return bar == null ? null : ((TextView) bar.findViewWithTag(PictureReminder.LINE)).getText().toString();
    }

    private void tap(String button) {
        View found = editor.getWindow().getDecorView().findViewWithTag(button);
        assertNotNull(button, found);
        found.performClick();
    }

    /** Stands in for the editor's view of a picture, which keeps the picture in a field. */
    private static final class Drawn extends View {
        @SuppressWarnings("unused") private final ImageBlock picture;

        Drawn(Context context, ImageBlock picture) {
            super(context);
            this.picture = picture;
        }
    }
}
