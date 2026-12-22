/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.timeline;

import androidx.annotation.Nullable;

/**
 * What a post card keeps of its post for {@link DashboardPosts}. The wrapper Tumblr builds a card
 * around drops the post itself, so this is taken from the post while the wrapper is made: the
 * {@link DashboardPosts#facts} bits and the blogs the post was reblogged from.
 */
public final class PostNote {
    /** The note of anything that isn't a post, or can't be read. */
    static final PostNote NONE = new PostNote(0, null, null);

    final int facts;
    /** The blog the post was reblogged from and the blog that made it first, or null for an original. */
    @Nullable final String fromBlog, rootBlog;

    PostNote(int facts, @Nullable String fromBlog, @Nullable String rootBlog) {
        this.facts = facts;
        this.fromBlog = fromBlog;
        this.rootBlog = rootBlog;
    }

    boolean is(int fact) {
        return (facts & fact) != 0;
    }
}
