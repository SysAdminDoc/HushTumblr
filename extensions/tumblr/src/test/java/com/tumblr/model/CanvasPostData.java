/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.tumblr.model;

import com.tumblr.posts.postform.blocks.AskWrapper;

/**
 * Stands in for Tumblr's CanvasPostData, the post being made, which keeps an answer's ask in
 * {@code M} and the id of the post a reblog is of in {@code F}.
 */
public class CanvasPostData {
    private String F;
    private AskWrapper M;

    public CanvasPostData() { }

    public CanvasPostData(AskWrapper ask) {
        M = ask;
    }

    public static CanvasPostData reblogOf(String id) {
        CanvasPostData draft = new CanvasPostData();
        draft.F = id;
        return draft;
    }
}
