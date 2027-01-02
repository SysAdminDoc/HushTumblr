/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import android.app.Activity;

import com.tumblr.posts.postform.blocks.ImageBlock;

import org.robolectric.Robolectric;

import java.util.Collections;

/** Posts from the editor with one picture nobody described, for tests in other packages. */
public final class PictureReminderForTests {
    enum Choice { PUBLISH_NOW, SAVE_AS_DRAFT, ADD_TO_QUEUE, SCHEDULE, PRIVATE }

    private PictureReminderForTests() {}

    public static boolean thePostIsHeld() {
        return PictureReminder.holds(Robolectric.buildActivity(Activity.class).setup().get(), Choice.PUBLISH_NOW,
                Collections.singletonList(new ImageBlock(null)), "h", () -> {});
    }
}
