/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.tumblr.posts.postform.blocks;

/** Stands in for a picture in Tumblr's post editor, which answers its description in {@code h}. */
public final class ImageBlock {
    private String t;

    public ImageBlock(String description) {
        t = description;
    }

    public void describe(String description) {
        t = description;
    }

    public String h() {
        return t;
    }
}
