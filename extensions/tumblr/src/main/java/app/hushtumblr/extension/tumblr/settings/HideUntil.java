/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.text.format.DateFormat;

import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

import app.hushtumblr.extension.shared.L10n;
import app.hushtumblr.extension.shared.Utils;

/**
 * When a hidden word or a muted post stops hiding, in milliseconds since 1970. {@link #FOREVER} is
 * an entry with no end date. One that ended stays on its list, marked as ended, until it's removed.
 */
public final class HideUntil {
    private HideUntil() {}

    public static final long FOREVER = 0;
    private static final long DAY = 24 * 60 * 60 * 1000L;
    /** The most a list or a file may hold, far past any date the choices give. */
    private static final long LAST = 9_999_999_999_999L;
    private static final long[] LENGTHS = {DAY, 7 * DAY, 30 * DAY, FOREVER};

    /** Read by tests in place of the phone's clock. */
    @Nullable
    public static LongSupplier clockForTests;

    public static long now() {
        LongSupplier clock = clockForTests;
        return clock == null ? System.currentTimeMillis() : clock.getAsLong();
    }

    /** Whether [end] is a date a list can hold. {@link #FOREVER} is the lack of one. */
    public static boolean valid(long end) {
        return end > FOREVER && end <= LAST;
    }

    public static boolean ended(@Nullable Long end, long now) {
        return end != null && end != FOREVER && now >= end;
    }

    /** "Ends Jan 8, 9:16 PM", or "Ended" for a date that has passed, or that there's no date. */
    public static String shown(long end) {
        if (end == FOREVER) return L10n.t("No end date");
        long now = now();
        return ended(end, now) ? L10n.f("Ended %1$s", date(end, now)) : L10n.f("Ends %1$s", date(end, now));
    }

    /** The date as this language writes it, in the phone's 12 or 24 hour time. The year shows when it isn't this one. */
    private static String date(long end, long now) {
        Locale locale = L10n.locale();
        Calendar then = new GregorianCalendar(), today = new GregorianCalendar();
        then.setTimeInMillis(end);
        today.setTimeInMillis(now);
        Context context = Utils.getContext();
        String order = (then.get(Calendar.YEAR) == today.get(Calendar.YEAR) ? "" : "y") + "MMMd"
                + (context != null && DateFormat.is24HourFormat(context) ? "Hm" : "hm");
        return new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, order), locale).format(new Date(end));
    }

    /** The lengths to pick from, as a list that isn't shown yet. A pick hands its end date to [picked]. */
    public static AlertDialog.Builder choices(Context context, LongConsumer picked) {
        CharSequence[] labels = {L10n.t("24 hours"), L10n.t("7 days"), L10n.t("30 days"), L10n.t("Forever")};
        return new AlertDialog.Builder(context)
                .setTitle(L10n.t("Hide for how long?"))
                .setItems(labels, (dialog, which) ->
                        picked.accept(LENGTHS[which] == FOREVER ? FOREVER : now() + LENGTHS[which]))
                .setNegativeButton(L10n.t("Cancel"), null);
    }
}
