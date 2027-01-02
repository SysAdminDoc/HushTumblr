/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

/** The patch adds this to the menu that opens from a blog's header, yours and everyone else's. */
public interface HushBlogSheet {
    /** Closes the menu, as one of its own choices does. */
    void hushClose();
}
