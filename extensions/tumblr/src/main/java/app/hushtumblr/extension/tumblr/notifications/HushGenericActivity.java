/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.notifications;

import androidx.annotation.Nullable;

/**
 * An activity item in the one format Tumblr's server can use for every kind, which its model implements
 * once patched. Its type is always "generic". The kind it stands for is beside that, under the name the
 * server has for it.
 */
public interface HushGenericActivity {
    /** The server's name for the kind, "reblog_naked" say. */
    @Nullable String hushSubtype();
}
