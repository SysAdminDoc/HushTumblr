/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.mutual;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

import app.hushtumblr.extension.shared.L10n;
import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.shared.settings.Setting;
import app.hushtumblr.extension.tumblr.rootmute.RootPostMutes;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;

/**
 * One bounded followers snapshot for the current primary blog, shared by every post header. A blog
 * with more followers than {@link #MAX_PAGES} pages hold keeps the mutuals found in those pages as a
 * partial snapshot ({@link #partial()}): each one is a real mutual, and a blog it doesn't name may
 * still be one.
 *
 * <p>Only posts from mutuals on Following reads the same snapshot ({@link #keptOnFollowing}), and
 * turns the read on by itself when the markers are off.
 */
public final class MutualMarkers {
    private MutualMarkers() {}
    static final int MAX_PAGES = 20, MAX_ENTRIES = 2_000;
    static final long TTL = 5 * 60_000L, TIMEOUT = 30_000L, RETRY = 60_000L;
    /** A partial snapshot costs every page it's allowed, so it's kept longer than a whole one. */
    static final long PARTIAL_TTL = 60 * 60_000L;
    /**
     * How old a whole snapshot may get and still say whose posts stay on Following. Past {@link #TTL}
     * it's read again while the old one answers, so a long scroll doesn't let a page of everyone
     * through every five minutes.
     */
    static final long FILTER_TTL = 30 * 60_000L;
    /** Each failed read for the same login doubles the wait before the next, up to this. */
    static final long LONGEST_RETRY = 60 * 60_000L;
    /** What the report counts for each snapshot that was read to its end, and for each that wasn't. */
    static final String READ_WHOLE = "follower list read to the end", READ_IN_PART = "follower list read in part";
    private static final Object LOCK = new Object();
    private static final Map<TextView, Binding> BINDINGS = new WeakHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern BLOG_NAME = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,30}[a-z0-9])?"), UUID = Pattern.compile("[A-Za-z0-9:_-]+");
    private static boolean observing;
    /** The cache expiry the one pending EXPIRED refresh is for, or 0 when none is posted. */
    private static volatile long scheduledFor;
    private static SharedPreferences watched;
    private static final Runnable ACCOUNT_CHANGED = MutualMarkers::accountChanged;
    private static final Runnable REFRESH = MutualMarkers::refreshSafely;
    private static final Runnable EXPIRED = () -> { scheduledFor = 0; refreshSafely(); };
    /** Held here because SharedPreferences keeps its listeners weakly. */
    private static final SharedPreferences.OnSharedPreferenceChangeListener OPTION_CHANGED = (preferences, key) -> {
        if (Settings.ONLY_MUTUALS.key.equals(key)) told = null;
        if (key == null || Settings.SHOW_MUTUAL_MARKERS.key.equals(key) || Settings.ONLY_MUTUALS.key.equals(key)) MAIN.post(REFRESH);
    };
    /** Why Following shows everyone though only mutuals were asked for. */
    private enum Unknown { READING, TOO_MANY, NO_ANSWER }
    /** The reason a toast gave last, and the sign-in it was for. Null once the filter works again. */
    @Nullable private static volatile Unknown told;
    private static long toldEpoch;
    /** A Following page came before Tumblr had the account's blogs, so the read starts once they're here. */
    private static boolean waiting;
    private static HushMutualSource source = new NativeMutualSource();
    private static Cache cache;
    private static Request pending;
    private static Scope failedScope;
    private static int failures;
    private static long retryAt;
    static LongSupplier clockForTests;
    static Consumer<Runnable> workerForTests;

    private static final class Scope {
        final RootPostMutes.AccountSnapshot account;
        final String primaryUuid, primaryHost;
        /** The names of every blog the account has, lowercased. */
        final Set<String> own;
        Scope(RootPostMutes.AccountSnapshot account, String uuid, String host, Set<String> own) {
            this.account = account; primaryUuid = uuid; primaryHost = host; this.own = own;
        }
        boolean current() { return RootPostMutes.isCurrent(account); }
        /** The same account, signed in once, with the same primary blog. Tumblr sends its details again during a session. */
        boolean sameLogin(Scope other) { return other != null && account.credentialEpoch == other.account.credentialEpoch
                && account.accountKey.equals(other.account.accountKey)
                && primaryUuid.equals(other.primaryUuid) && primaryHost.equals(other.primaryHost); }
        /** Whether another account, or another sign-in, has taken this one's place. */
        boolean replaced() {
            RootPostMutes.AccountSnapshot now = RootPostMutes.accountSnapshot();
            return RootPostMutes.credentialEpoch() != account.credentialEpoch || now != null && !now.accountKey.equals(account.accountKey);
        }
    }
    private static final class Request {
        final Scope scope;
        final HushMutualSource source;
        final long started;
        volatile Object call;
        Request(Scope scope, HushMutualSource source) { this.scope = scope; this.source = source; started = now(); }
    }
    private static final class Cache {
        final Scope scope;
        final Set<String> mutuals;
        /** The mutuals' names, lowercased, or null when one of them came without a name. */
        @Nullable final Set<String> names;
        final boolean partial;
        final long expires, filters;
        Cache(Scope scope, Set<String> mutuals, @Nullable Set<String> names, boolean partial) {
            this.scope = scope; this.mutuals = Collections.unmodifiableSet(new HashSet<>(mutuals)); this.partial = partial;
            this.names = names;
            expires = now() + (partial ? PARTIAL_TTL : TTL);
            filters = now() + (partial ? PARTIAL_TTL : FILTER_TTL);
        }
    }
    private static final class Marker {}
    private static final class Binding {
        final Scope scope;
        final String uuid, nativeText;
        final Marker marker = new Marker();
        CharSequence nativeDescription, appliedDescription;
        Binding(Scope scope, String uuid, CharSequence text) { this.scope = scope; this.uuid = uuid; nativeText = text.toString(); }
    }
    private static long now() { return clockForTests == null ? android.os.SystemClock.elapsedRealtime() : clockForTests.getAsLong(); }
    private static boolean available() {
        return Utils.settingsReady() && PatchFamily.SHOW_MUTUAL_MARKERS.inBuild()
                && PatchFamily.Capability.PRIMARY_BLOG_MUTUALS.installed();
    }
    private static boolean enabled() { return available() && Settings.SHOW_MUTUAL_MARKERS.get(); }
    /** Whether Only posts from mutuals on Following is on. */
    public static boolean onlyMutuals() { return available() && Settings.ONLY_MUTUALS.get(); }
    /** Whether either switch wants the followers list. */
    private static boolean wanted() { return enabled() || onlyMutuals(); }

    /** The native binder supplies the exact blog used for this displayed name. */
    public static void bind(Object nameView, Object nativeBlog, String displayedName) {
        try {
            if (!(nameView instanceof TextView)) return;
            TextView view = (TextView) nameView;
            clear(view);
            if (!enabled() || !(nativeBlog instanceof HushMutualBlog)) return;
            HushMutualBlog blog = (HushMutualBlog) nativeBlog;
            String uuid = uuid(blog.hushMutualUuid());
            if (uuid == null || displayedName == null || !displayedName.equals(blog.hushMutualName()) || TextUtils.isEmpty(view.getText())) return;
            Scope scope = scope();
            if (scope == null || uuid.equals(scope.primaryUuid)) return;
            observe();
            HookStatus.invoked(FamilyNames.SHOW_MUTUAL_MARKERS);
            Binding binding = new Binding(scope, uuid, view.getText());
            BINDINGS.put(view, binding);
            ensureCache(scope);
            Cache snapshot;
            synchronized (LOCK) { snapshot = cache; }
            apply(view, binding, true, snapshot);
            schedule(snapshot);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SHOW_MUTUAL_MARKERS, "mutual header", failure);
        }
    }

    /** Unconditional full-bind and detach cleanup also handles disabled settings and recycled cards. */
    public static void clear(Object header) {
        try {
            Object object = header instanceof HushMutualHeader ? ((HushMutualHeader) header).hushMutualNameView() : header;
            if (!(object instanceof TextView)) return;
            TextView view = (TextView) object;
            Binding binding = BINDINGS.remove(view);
            if (binding != null) removeMarker(view, binding);
            if (BINDINGS.isEmpty() && scheduledFor != 0) { MAIN.removeCallbacks(EXPIRED); scheduledFor = 0; }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SHOW_MUTUAL_MARKERS, "mutual cleanup", failure);
        }
    }

    private static void observe() {
        if (observing) return;
        RootPostMutes.addAccountObserver(ACCOUNT_CHANGED);
        watched = Setting.preferences.preferences; watched.registerOnSharedPreferenceChangeListener(OPTION_CHANGED);
        observing = true;
    }

    /**
     * The blogs whose posts stay on Following while only mutuals' do, their names lowercased: every
     * mutual of the primary blog, and the account's own blogs. Null while that isn't known for
     * sure, and then every post stays: no snapshot for this sign-in yet, one that stopped at the page
     * limit or holds a mutual without a name, or one older than {@link #FILTER_TTL}. A toast says
     * which, once until it changes. Asking starts the same read a header would. Main thread.
     */
    @Nullable public static Set<String> keptOnFollowing() {
        observe();
        Scope scope = scope();
        if (scope == null) {
            waiting = true;
            return unknown(Unknown.READING);
        }
        ensureCache(scope);
        Cache snapshot;
        boolean reading;
        synchronized (LOCK) { snapshot = cache; reading = pending != null; }
        if (snapshot == null || !snapshot.scope.sameLogin(scope) || now() >= snapshot.filters)
            return unknown(reading ? Unknown.READING : Unknown.NO_ANSWER);
        if (snapshot.partial) return unknown(Unknown.TOO_MANY);
        if (snapshot.names == null) return unknown(Unknown.NO_ANSWER);
        told = null;
        Set<String> kept = new HashSet<>(snapshot.names);
        kept.addAll(scope.own);
        return kept;
    }
    @Nullable private static Set<String> unknown(Unknown why) {
        long epoch = RootPostMutes.credentialEpoch();
        if (why == told && epoch == toldEpoch) return null;
        told = why; toldEpoch = epoch;
        Utils.showToastLong(why == Unknown.READING ? L10n.t("Still checking your mutuals. Pull to refresh in a moment.")
                : why == Unknown.TOO_MANY ? L10n.t("Too many followers to check, so Following shows everyone.")
                : L10n.t("Couldn't check your mutuals, so Following shows everyone."));
        return null;
    }

    private static Scope scope() {
        RootPostMutes.AccountSnapshot account = RootPostMutes.accountSnapshot();
        if (account == null || !(account.nativeAccount instanceof HushMutualAccount)) return null;
        List<?> blogs = ((HushMutualAccount) account.nativeAccount).hushMutualBlogs();
        if (blogs == null || blogs.size() > 100) return null;
        Scope found = null;
        Set<String> own = new HashSet<>();
        for (Object value : blogs) {
            if (!(value instanceof HushPrimaryBlog)) return null;
            HushPrimaryBlog blog = (HushPrimaryBlog) value;
            String called = blog.hushMutualName();
            if (called != null) own.add(called.toLowerCase(Locale.ROOT));
            if (!blog.hushMutualPrimary()) continue;
            if (found != null) return null;
            String uuid = uuid(blog.hushMutualUuid()), name = blog.hushMutualName();
            if (uuid == null || name == null || !BLOG_NAME.matcher(name).matches()) return null;
            found = new Scope(account, uuid, name + ".tumblr.com", own);
        }
        return found != null && found.current() ? found : null;
    }
    private static String uuid(String value) {
        return value != null && value.length() <= 256 && UUID.matcher(value).matches() ? value : null;
    }

    private static void ensureCache(Scope scope) {
        Request request;
        synchronized (LOCK) {
            long now = now();
            if (cache != null && cache.scope.sameLogin(scope) && now < cache.expires) return;
            if (pending != null) {
                boolean ours = pending.scope.sameLogin(scope);
                if (ours && now - pending.started < TIMEOUT) return;
                cancel(pending); pending = null;
                if (ours) { backOff(scope); return; }
            }
            if (scope.sameLogin(failedScope) && now < retryAt) return;
            pending = request = new Request(scope, source);
        }
        Runnable task = () -> read(request);
        if (workerForTests != null) workerForTests.accept(task);
        else if (!Utils.runOnBackgroundThread(task)) failed(request);
    }
    private static boolean active(Request request) {
        synchronized (LOCK) { return pending == request && request.source == source && !request.scope.replaced()
                && now() - request.started < TIMEOUT && wanted(); }
    }
    private static void read(Request request) {
        try {
            Set<String> mutuals = new HashSet<>(), names = new HashSet<>(), links = new HashSet<>();
            boolean named = true;
            int entries = 0;
            String next = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                if (!active(request)) { failed(request); return; }
                request.call = page == 0 ? request.source.first(request.scope.primaryHost) : request.source.next(next);
                if (request.call == null || !active(request)) { cancel(request); failed(request); return; }
                long remaining = TIMEOUT - (now() - request.started);
                Object raw = request.source.execute(request.call, Math.min(15_000L, remaining));
                request.call = null;
                if (!active(request) || !(raw instanceof HushMutualResponse)) { failed(request); return; }
                HushMutualResponse response = (HushMutualResponse) raw;
                Object body = response.hushMutualResponse();
                if (response.hushMutualStatus() != 200 || !(body instanceof HushMutualPage)) { failed(request); return; }
                HushMutualPage result = (HushMutualPage) body;
                List<?> users = result.hushMutualUsers();
                if (users == null || users.size() > 100) { failed(request); return; }
                entries += users.size();
                for (Object value : users) {
                    // A follower that can't be read may be a mutual, and then nobody's posts may go.
                    if (!(value instanceof HushMutualFollower)) { named = false; continue; }
                    HushMutualFollower user = (HushMutualFollower) value;
                    if (!user.hushMutualFollowing()) continue;
                    Object blog = user.hushMutualFollowerBlog();
                    String name = null;
                    if (blog instanceof HushMutualBlog) {
                        String uuid = uuid(((HushMutualBlog) blog).hushMutualUuid());
                        if (uuid != null && !uuid.equals(request.scope.primaryUuid)) mutuals.add(uuid);
                        name = ((HushMutualBlog) blog).hushMutualName();
                    }
                    if (TextUtils.isEmpty(name)) named = false;
                    else names.add(name.toLowerCase(Locale.ROOT));
                }
                Object pagination = result.hushMutualPagination();
                if (pagination == null) pagination = result.hushMutualLinks();
                if (pagination != null && !(pagination instanceof HushMutualPagination)) { failed(request); return; }
                Object link = pagination == null ? null : ((HushMutualPagination) pagination).hushMutualNext();
                if (link != null && !(link instanceof HushMutualLink)) { failed(request); return; }
                next = link == null ? null : ((HushMutualLink) link).hushMutualLink();
                if (link != null && TextUtils.isEmpty(next)) { failed(request); return; }
                if (next == null) { publish(request, mutuals, named ? names : null, false); return; }
                if (!safeNext(next, request.scope.primaryHost) || !links.add(next)) { failed(request); return; }
                if (entries >= MAX_ENTRIES) break;
            }
            publish(request, mutuals, named ? names : null, true);
        } catch (Throwable failure) {
            failed(request);
            HookStatus.threw(FamilyNames.SHOW_MUTUAL_MARKERS, "mutual cache read", failure);
        }
    }

    private static void publish(Request request, Set<String> mutuals, @Nullable Set<String> names, boolean partial) {
        synchronized (LOCK) {
            if (!active(request)) { failed(request); return; }
            cache = new Cache(request.scope, mutuals, names, partial); pending = null; failedScope = null; failures = 0;
        }
        HookStatus.counted(FamilyNames.SHOW_MUTUAL_MARKERS, partial ? READ_IN_PART : READ_WHOLE);
        MAIN.post(REFRESH);
    }
    /** Whether the snapshot in use stopped at the page limit, so a blog it doesn't name may still be a mutual. */
    static boolean partial() {
        synchronized (LOCK) { return cache != null && cache.partial && now() < cache.expires; }
    }

    static boolean safeNext(String link, String primaryHost) {
        try {
            if (link == null || link.length() > 4_096) return false;
            URI uri = new URI(link);
            if (uri.getFragment() != null || uri.getUserInfo() != null) return false;
            if (uri.isAbsolute()) {
                if (!"https".equals(uri.getScheme()) || !("api.tumblr.com".equals(uri.getHost()) || "api-http2.tumblr.com".equals(uri.getHost())) || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            } else if (uri.getRawAuthority() != null) return false;
            String path = uri.getPath();
            return ("/v2/blog/" + primaryHost + "/followers").equals(path) || ("blog/" + primaryHost + "/followers").equals(path);
        } catch (Exception invalid) { return false; }
    }
    private static void cancel(Request request) {
        Object call = request.call;
        if (call != null) try { request.source.cancel(call); }
        catch (Throwable failure) { HookStatus.threw(FamilyNames.SHOW_MUTUAL_MARKERS, "mutual read cancellation", failure); }
    }
    private static void failed(Request request) {
        synchronized (LOCK) {
            if (pending != request) return;
            // The same login's last list is past marking anything by now, and may still filter Following for a while.
            pending = null; if (cache != null && !cache.scope.sameLogin(request.scope)) cache = null;
            backOff(request.scope);
        }
        MAIN.post(REFRESH);
    }
    /** Holds LOCK. The next read for [scope]'s login waits twice as long as the last wait did. */
    private static void backOff(Scope scope) {
        failures = scope.sameLogin(failedScope) ? failures + 1 : 1;
        failedScope = scope; retryAt = now() + Math.min(LONGEST_RETRY, RETRY << Math.min(failures - 1, 10));
    }
    private static void accountChanged() {
        MAIN.removeCallbacks(EXPIRED); scheduledFor = 0;
        synchronized (LOCK) {
            // The same login's details coming in again leave the read under way, the list and the wait after a failure as they were.
            if (pending != null && pending.scope.replaced()) { cancel(pending); pending = null; }
            if (cache != null && cache.scope.replaced()) cache = null;
            if (failedScope != null && failedScope.replaced()) { failedScope = null; failures = 0; retryAt = 0; }
        }
        MAIN.post(REFRESH);
    }
    private static void refreshSafely() {
        try { refreshBindings(); }
        catch (Throwable failure) { HookStatus.threw(FamilyNames.SHOW_MUTUAL_MARKERS, "mutual refresh", failure); }
    }
    /** The one walk over every bound header: expiry, cache completion, failures, account change and the option. */
    private static void refreshBindings() {
        boolean enabled = enabled(), wanted = wanted();
        Cache snapshot;
        synchronized (LOCK) {
            snapshot = cache;
            if (!wanted) { if (pending != null) cancel(pending); pending = null; cache = null; snapshot = null; }
        }
        for (Map.Entry<TextView, Binding> entry : new ArrayList<>(BINDINGS.entrySet())) {
            TextView view = entry.getKey();
            if (view != null) apply(view, entry.getValue(), enabled, snapshot);
        }
        schedule(snapshot);
        if (!waiting) return;
        Scope scope = onlyMutuals() ? scope() : null;
        if (scope != null) { waiting = false; ensureCache(scope); }
    }
    private static void apply(TextView view, Binding binding, boolean enabled, Cache snapshot) {
        if (!enabled || binding.scope.replaced()) { clear(view); return; }
        boolean mutual = snapshot != null && snapshot.scope.sameLogin(binding.scope) && now() < snapshot.expires && snapshot.mutuals.contains(binding.uuid);
        if (!mutual) { removeMarker(view, binding); return; }
        if (hasMarker(view, binding)) return;
        if (!binding.nativeText.contentEquals(view.getText())) { BINDINGS.remove(view); return; }
        SpannableStringBuilder text = new SpannableStringBuilder(view.getText());
        int start = text.length(); text.append(" · ").append(L10n.t("Mutual"));
        text.setSpan(binding.marker, start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        view.setText(text);
        binding.nativeDescription = view.getContentDescription();
        if (binding.nativeDescription != null) {
            binding.appliedDescription = TextUtils.concat(binding.nativeDescription, ", ", L10n.t("Mutual"));
            view.setContentDescription(binding.appliedDescription);
        }
    }
    /**
     * One refresh at the cache's expiry takes markers down when their evidence goes stale. Nothing
     * is posted for a cache that already expired, so this never turns into a poll.
     */
    private static void schedule(Cache snapshot) {
        long now = now(), target = snapshot == null || BINDINGS.isEmpty() || now >= snapshot.expires ? 0 : snapshot.expires;
        if (target == scheduledFor) return;
        MAIN.removeCallbacks(EXPIRED); scheduledFor = target;
        if (target != 0) MAIN.postDelayed(EXPIRED, Math.max(1_000L, target - now));
    }
    private static boolean hasMarker(TextView view, Binding binding) {
        return view.getText() instanceof Spanned && ((Spanned) view.getText()).getSpanStart(binding.marker) >= 0;
    }
    private static void removeMarker(TextView view, Binding binding) {
        CharSequence current = view.getText();
        if (current instanceof Spanned) {
            Spanned spanned = (Spanned) current;
            int start = spanned.getSpanStart(binding.marker), end = spanned.getSpanEnd(binding.marker);
            if (start >= 0 && end >= start) { SpannableStringBuilder text = new SpannableStringBuilder(current); text.delete(start, end); text.removeSpan(binding.marker); view.setText(text); }
        }
        if (binding.appliedDescription != null && TextUtils.equals(view.getContentDescription(), binding.appliedDescription)) view.setContentDescription(binding.nativeDescription);
        binding.nativeDescription = null; binding.appliedDescription = null;
    }

    static void resetForTests() {
        for (TextView view : new ArrayList<>(BINDINGS.keySet())) clear(view);
        MAIN.removeCallbacks(EXPIRED); MAIN.removeCallbacks(REFRESH);
        if (watched != null) watched.unregisterOnSharedPreferenceChangeListener(OPTION_CHANGED);
        synchronized (LOCK) { if (pending != null) cancel(pending); pending = null; cache = null; failedScope = null; failures = 0; retryAt = 0; }
        source = new NativeMutualSource(); clockForTests = null; workerForTests = null; observing = false; watched = null; scheduledFor = 0;
        told = null; waiting = false;
    }
    static void sourceForTests(HushMutualSource value) { source = value; }
}
