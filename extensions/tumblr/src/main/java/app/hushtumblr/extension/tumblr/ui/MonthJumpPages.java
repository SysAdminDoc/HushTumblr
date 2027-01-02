/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.ui;

import org.json.JSONException;

import java.io.IOException;
import java.util.List;

import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The network side of Jump to a month ({@link MonthJump} has the why). It sits first among every OkHttp
 * client's interceptors, ahead of the ones that sign and send Tumblr's requests and of
 * {@link BlogViewerPages}, which notes the page a post was on by the address this one sends. It changes
 * one request per picked month, and every other request goes on as the app wrote it.
 */
public final class MonthJumpPages implements Interceptor {
    private static final MonthJumpPages INSTANCE = new MonthJumpPages();

    private MonthJumpPages() {
    }

    /** Called first thing in OkHttpClient.Builder.build(): puts this in front of the client's interceptors, once. */
    public static void install(OkHttpClient.Builder builder) {
        try {
            if (!PatchFamily.Capability.MONTH_JUMP.installed()) return;
            List<Interceptor> interceptors = builder.interceptors();
            if (!interceptors.isEmpty() && interceptors.get(0) == INSTANCE) return;
            interceptors.remove(INSTANCE);
            interceptors.add(0, INSTANCE);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, MonthJump.STEP, failure);
        }
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        MonthJump.Jump jump = null;
        Request asked = null;
        try {
            HttpUrl url = request.url();
            jump = MonthJump.take(request.method(), url.host(), url.encodedPath(), url.encodedQuery());
            if (jump != null) asked = request.newBuilder()
                    .url(url.newBuilder().encodedQuery(MonthJump.olderThan(url.encodedQuery(), jump.before)).build()).build();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, MonthJump.STEP, failure);
        }
        if (asked == null) return chain.proceed(request);
        try {
            Response response = chain.proceed(asked);
            String page = response.isSuccessful() ? page(response, jump) : null;
            if (page != null && !page.equals(MonthJump.NOTHING)) {
                MonthJump.arrived(jump);
                return BlogViewerPages.answer(response, page);
            }
            response.close();
            if (page == null) MonthJump.failed();
            else MonthJump.nothingThen(jump);
        } catch (IOException noAnswer) {
            // Leaving the blog cancels its request. Nobody's waiting for that one.
            if (!chain.call().isCanceled()) MonthJump.offline();
            throw noAnswer;
        }
        return chain.proceed(request);
    }

    /** The month's page in [response], or null when it can't be read as one. */
    private static String page(Response response, MonthJump.Jump jump) throws IOException {
        String body = ReplyText.read(response);
        if (body == null) return null;
        try {
            return MonthJump.monthPage(body, jump.before);
        } catch (JSONException failure) {
            HookStatus.threw(FamilyNames.JUMP_TO_MONTH, MonthJump.STEP, failure);
            return null;
        }
    }
}
