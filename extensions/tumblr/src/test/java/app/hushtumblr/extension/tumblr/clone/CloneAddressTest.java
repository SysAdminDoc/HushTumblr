/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.clone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ProviderInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** Where a copy of Tumblr made with the Clone app patch looks for its own database. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class CloneAddressTest {
    private final Context context = RuntimeEnvironment.getApplication();
    private final String built = "content://" + context.getPackageName();

    @Before @After
    public void nothingLookedUp() {
        CloneAddress.found = null;
    }

    private void databaseAnswersTo(String authority) {
        ProviderInfo info = new ProviderInfo();
        info.packageName = context.getPackageName();
        info.name = CloneAddress.PROVIDER;
        info.authority = authority;
        info.applicationInfo = context.getApplicationInfo();
        Shadows.shadowOf(context.getPackageManager()).addOrUpdateProvider(info);
    }

    @Test public void aCopyAsksAtTheNameItsDatabaseWasGiven() {
        databaseAnswersTo(context.getPackageName() + "_com.tumblr");
        assertEquals(built + "_com.tumblr", CloneAddress.provider(built));

        // It's looked up once, since Tumblr asks for the address with every table it opens.
        Shadows.shadowOf(context.getPackageManager())
                .removeProvider(new ComponentName(context.getPackageName(), CloneAddress.PROVIDER));
        assertEquals(built + "_com.tumblr", CloneAddress.provider(built));
    }

    @Test public void theFirstOfSeveralNamesIsTheAddress() {
        databaseAnswersTo("one.name;another.name");
        assertEquals("content://one.name", CloneAddress.provider(built));
    }

    @Test public void theRegularTumblrKeepsItsOwnAddress() {
        databaseAnswersTo("somewhere.else");
        assertEquals("content://com.tumblr", CloneAddress.provider("content://com.tumblr"));
        assertNull(CloneAddress.found);
    }

    @Test public void aMissingDatabaseLeavesTheAddressAlone() {
        assertEquals(built, CloneAddress.provider(built));
        assertNull(CloneAddress.found);
    }
}
