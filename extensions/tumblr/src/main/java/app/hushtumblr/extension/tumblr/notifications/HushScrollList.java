/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.notifications;

/** The patch adds this to the class that keeps a Compose list's scroll position. */
public interface HushScrollList {
    /** The first row in view, 0 for the list's first. */
    int hushFirstRow();
}
