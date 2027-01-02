/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.tumblr.rumblr.model.blog;

/** Stands in for Tumblr's TagV2, a tag as its API sends it, whose obfuscated {@code a()} answers the tag. */
public final class TagV2 {
    private final String a;

    public TagV2(String name) {
        a = name;
    }

    public String a() {
        return a;
    }

    public Object b() {
        return null;
    }
}
