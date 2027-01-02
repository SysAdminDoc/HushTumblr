/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.clone;

import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import androidx.annotation.Nullable;

import app.hushtumblr.extension.shared.Logger;

/**
 * Tumblr reaches its own database (your blogs, Activity, messages) at "content://" plus its package
 * name, and declares the database under that name. Morphe's Clone app patch has to rename both, and
 * it gives the database a longer name than the package, so the copy asks at an address nobody
 * answers. This hands the copy the address its database was really given.
 */
public final class CloneAddress {
    /** The regular Tumblr's, where the two always match. */
    static final String REGULAR = "content://com.tumblr";

    /** The database's class. The manifest names it, so neither R8 nor the clone renames it. */
    static final String PROVIDER = "com.tumblr.content.TumblrProvider";

    /** What this copy's database answers to, once it's been looked up. */
    @Nullable static volatile String found;

    private CloneAddress() {}

    /** Placed just before Tumblr hands back the address it built. */
    public static String provider(String built) {
        if (built == null || REGULAR.equals(built)) return built;
        String known = found;
        if (known != null) return known;
        try {
            Context app = application();
            if (app == null) {
                Logger.printException(() -> "No app to look up this copy's database with, keeping " + built);
                return built;
            }
            String declared = declared(app);
            if (declared == null) return built;
            found = declared;
            if (!declared.equals(built)) Logger.printInfo(() -> "This copy's database is at " + declared + ", not " + built);
            return declared;
        } catch (ReflectiveOperationException | PackageManager.NameNotFoundException | RuntimeException ex) {
            Logger.printException(() -> "Could not look up this copy's database, keeping " + built, ex);
            return built;
        }
    }

    @Nullable
    private static String declared(Context app) throws PackageManager.NameNotFoundException {
        String authority = app.getPackageManager()
                .getProviderInfo(new ComponentName(app.getPackageName(), PROVIDER), 0).authority;
        if (authority == null || authority.isEmpty()) return null;
        // A provider can answer to several names, split by semicolons. Any of them will do.
        int end = authority.indexOf(';');
        return "content://" + (end < 0 ? authority : authority.substring(0, end));
    }

    /**
     * The running app. Android starts the database before the app's onCreate, which is where the
     * rest of HushTumblr gets its context, so this asks Android for it.
     */
    @Nullable
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    private static Context application() throws ReflectiveOperationException {
        return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
    }
}
