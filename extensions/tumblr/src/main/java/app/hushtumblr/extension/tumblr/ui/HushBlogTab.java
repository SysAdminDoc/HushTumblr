/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import android.view.View;

/** The patch adds this to a blog's Posts tab, and {@link HushLikesTab} to its Likes, for {@link MonthJump}. */
public interface HushBlogTab {
    /** The name of the blog the tab shows. */
    String hushBlog();

    /** The tab's own view, or null while it has none. */
    View hushView();

    /** Loads the tab's posts again from the top, as pulling down does. */
    void hushReload();
}
