/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.rootmute;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import app.hushtumblr.extension.shared.settings.SettingsJson;
import app.hushtumblr.extension.tumblr.settings.HideUntil;

/** A bounded private document. It is never registered as a setting or included in a report. */
final class RootPostMuteStore {
    static final int MAX_ROOTS = 500;
    static final int MAX_ACCOUNTS = 8;
    static final int MAX_BYTES = 256 * 1024;
    /** Room for a date on every entry of every account. */
    static final int MAX_ENDS_BYTES = 512 * 1024;
    static final String BACKUP_FORMAT = "hushtumblr-muted-posts";
    /** A file with no end dates stays at the first schema, which every HushTumblr with mutes reads. */
    static final int BACKUP_SCHEMA = 1, DATED_BACKUP_SCHEMA = 2;
    static final int MAX_BACKUP_BYTES = 64 * 1024;
    private static final SettingsJson.Limits BACKUP_LIMITS = new SettingsJson.Limits(
            4, 2 * MAX_ROOTS + 16, 128, MAX_ROOTS, MAX_BACKUP_BYTES);
    private final LinkedHashMap<String, Set<String>> accounts;
    /** By account, when each entry that has an end date stops hiding. An account with none isn't here. */
    private final Map<String, Map<String, Long>> ends;

    RootPostMuteStore() { this(new LinkedHashMap<>(), new LinkedHashMap<>()); }
    private RootPostMuteStore(LinkedHashMap<String, Set<String>> accounts, Map<String, Map<String, Long>> ends) {
        this.accounts = accounts;
        this.ends = ends;
    }

    static final String REBLOGS = "reblogs:", ORIGINALS = "originals:";

    static boolean validRoot(String id) { return id != null && ROOT.matcher(id).matches(); }
    private static final Pattern ROOT = Pattern.compile("[1-9][0-9]{0,29}"), ACCOUNT = Pattern.compile("[0-9a-f]{64}");
    /** One blog's reblogs or its originals. Blog names are stored lowercased, as Tumblr sends them. */
    static boolean validBlogRule(String entry) { return entry != null && BLOG_RULE.matcher(entry).matches(); }
    private static final Pattern BLOG_RULE = Pattern.compile("(reblogs|originals):[a-z0-9-]{1,64}");
    /** Whether [entries] hold a blog rule, read without a pattern since every dashboard page asks. */
    static boolean anyBlogRule(Set<String> entries) {
        for (String entry : entries) if (entry.startsWith(REBLOGS) || entry.startsWith(ORIGINALS)) return true;
        return false;
    }
    /** A list entry is a post's root ID or a blog rule. The colon keeps the two apart. */
    static boolean validEntry(String entry) { return validRoot(entry) || validBlogRule(entry); }
    static boolean reblogRule(String rule) { return rule.startsWith(REBLOGS); }
    static String ruleBlog(String rule) { return rule.substring(rule.indexOf(':') + 1); }
    private static boolean validAccount(String key) { return key != null && ACCOUNT.matcher(key).matches(); }

    Set<String> roots(String account) {
        Set<String> roots = accounts.get(account);
        return roots == null ? Collections.emptySet() : roots;
    }

    /** The end dates of [account]'s entries, by entry. One that isn't here never ends. */
    Map<String, Long> ends(String account) {
        Map<String, Long> dated = ends.get(account);
        return dated == null ? Collections.emptyMap() : dated;
    }

    /** [account]'s list as [roots], each keeping the end date it had. */
    RootPostMuteStore withRoots(String account, Set<String> roots) { return withRoots(account, roots, ends(account)); }

    /** [account]'s list as [roots]. Dates in [dated] for anything else are dropped. */
    RootPostMuteStore withRoots(String account, Set<String> roots, Map<String, Long> dated) {
        if (!validAccount(account) || roots.size() > MAX_ROOTS || !roots.stream().allMatch(RootPostMuteStore::validEntry)) {
            throw new IllegalArgumentException("Invalid private mute document");
        }
        Map<String, Map<String, Long>> nextEnds = new LinkedHashMap<>(ends);
        nextEnds.remove(account);
        LinkedHashMap<String, Long> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Long> end : dated.entrySet()) {
            if (!HideUntil.valid(end.getValue())) throw new IllegalArgumentException("Invalid private mute document");
            if (roots.contains(end.getKey())) kept.put(end.getKey(), end.getValue());
        }
        if (!kept.isEmpty()) nextEnds.put(account, Collections.unmodifiableMap(kept));
        LinkedHashMap<String, Set<String>> next = new LinkedHashMap<>(accounts);
        next.remove(account);
        if (!roots.isEmpty()) next.put(account, Collections.unmodifiableSet(new LinkedHashSet<>(roots)));
        while (next.size() > MAX_ACCOUNTS) next.remove(next.keySet().iterator().next());
        nextEnds.keySet().retainAll(next.keySet());
        return new RootPostMuteStore(next, nextEnds);
    }

    private static JSONObject dates(Map<String, Long> ends) throws JSONException {
        JSONObject dates = new JSONObject();
        for (Map.Entry<String, Long> end : ends.entrySet()) dates.put(end.getKey(), end.getValue().longValue());
        return dates;
    }

    /** The dates in [dates] for [entries]. One that can't be read is left out, so its entry keeps hiding. */
    private static Map<String, Long> dated(Set<String> entries, @Nullable JSONObject dates) {
        LinkedHashMap<String, Long> ends = new LinkedHashMap<>();
        if (dates != null) for (String entry : entries) {
            Object date = dates.opt(entry);
            if ((date instanceof Integer || date instanceof Long) && HideUntil.valid(((Number) date).longValue())) {
                ends.put(entry, ((Number) date).longValue());
            }
        }
        return Collections.unmodifiableMap(ends);
    }

    boolean sameEnds(RootPostMuteStore other) { return ends.equals(other.ends); }

    /** Every end date, by account and entry, as a document of its own. */
    String encodeEnds() throws JSONException {
        JSONObject document = new JSONObject();
        for (Map.Entry<String, Map<String, Long>> account : ends.entrySet()) document.put(account.getKey(), dates(account.getValue()));
        return document.toString();
    }

    /** These lists with the dates {@link #encodeEnds} wrote. Nothing in [text] can cost an entry. */
    RootPostMuteStore withEnds(@Nullable String text) {
        if (text == null) return this;
        Map<String, Map<String, Long>> read = new LinkedHashMap<>();
        try {
            JSONObject document = new JSONObject(text);
            for (Map.Entry<String, Set<String>> account : accounts.entrySet()) {
                Map<String, Long> dated = dated(account.getValue(), document.optJSONObject(account.getKey()));
                if (!dated.isEmpty()) read.put(account.getKey(), dated);
            }
        } catch (JSONException damaged) { return this; }
        return new RootPostMuteStore(accounts, read);
    }

    /**
     * The lists without their end dates, which {@link #encodeEnds} writes. A HushTumblr from before
     * end dates refuses a whole document with anything more in it, and then nothing is muted.
     */
    String encode() throws JSONException {
        JSONArray entries = new JSONArray();
        for (Map.Entry<String, Set<String>> account : accounts.entrySet()) {
            JSONArray roots = new JSONArray();
            for (String root : account.getValue()) roots.put(root);
            entries.put(new JSONObject().put("account", account.getKey()).put("roots", roots));
        }
        return new JSONObject().put("version", 1).put("accounts", entries).toString();
    }

    static RootPostMuteStore decode(String text) throws JSONException {
        JSONObject document = new JSONObject(text);
        if (document.length() != 2 || document.getInt("version") != 1) throw invalid();
        JSONArray entries = document.getJSONArray("accounts");
        if (entries.length() > MAX_ACCOUNTS) throw invalid();
        LinkedHashMap<String, Set<String>> accounts = new LinkedHashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            Object key = entry.get("account");
            if (entry.length() != 2 || !(key instanceof String) || !validAccount((String) key) || accounts.containsKey(key)) throw invalid();
            JSONArray ids = entry.getJSONArray("roots");
            if (ids.length() > MAX_ROOTS) throw invalid();
            LinkedHashSet<String> roots = new LinkedHashSet<>();
            for (int j = 0; j < ids.length(); j++) {
                Object id = ids.get(j);
                if (!(id instanceof String) || !validEntry((String) id) || !roots.add((String) id)) throw invalid();
            }
            accounts.put((String) key, Collections.unmodifiableSet(roots));
        }
        return new RootPostMuteStore(accounts, Collections.emptyMap());
    }

    /**
     * Encodes one verified account's entries into an account-scoped JSON backup, with [ends] beside
     * them when any has an end date. No account key or other account's list ever enters this document.
     */
    static String encodeAccountBackup(Set<String> entries, Map<String, Long> ends) throws JSONException {
        if (entries == null || entries.size() > MAX_ROOTS || !entries.stream().allMatch(RootPostMuteStore::validEntry)) {
            throw invalid();
        }
        JSONArray array = new JSONArray();
        for (String entry : entries) array.put(entry);
        JSONObject document = new JSONObject()
                .put("format", BACKUP_FORMAT)
                .put("schema", ends.isEmpty() ? BACKUP_SCHEMA : DATED_BACKUP_SCHEMA)
                .put("entries", array);
        if (!ends.isEmpty()) document.put("ends", dates(ends));
        String json = document.toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BACKUP_BYTES) throw invalid();
        return json;
    }

    /**
     * Validates an account-scoped JSON backup before anything touches storage: size envelope, strict
     * bounded JSON syntax (no duplicate keys, trailing data, or deep nesting), exact format and
     * schema version, bounded entry count, valid root IDs / blog rules, and no duplicates. Answers
     * each entry with its end date, {@link HideUntil#FOREVER} for one without or whose date can't
     * be read.
     */
    static Map<String, Long> decodeAccountBackup(String text) throws JSONException {
        if (text == null || text.trim().isEmpty()) throw invalid();
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_BACKUP_BYTES) throw invalid();
        JSONObject document;
        try {
            document = SettingsJson.parseObject(utf8, BACKUP_LIMITS);
        } catch (IOException malformed) {
            throw invalid();
        }
        Object format = document.opt("format");
        Object schema = document.opt("schema");
        Object rawEntries = document.opt("entries");
        boolean dated = schema instanceof Integer && (Integer) schema == DATED_BACKUP_SCHEMA;
        if (!BACKUP_FORMAT.equals(format) || !(schema instanceof Integer) || (Integer) schema != BACKUP_SCHEMA && !dated
                || !(rawEntries instanceof JSONArray) || document.length() != (dated ? 4 : 3) || dated && !document.has("ends")) {
            throw invalid();
        }
        JSONArray array = (JSONArray) rawEntries;
        if (array.length() > MAX_ROOTS) throw invalid();
        LinkedHashSet<String> entries = new LinkedHashSet<>();
        for (int i = 0; i < array.length(); i++) {
            Object item = array.get(i);
            if (!(item instanceof String) || !validEntry((String) item) || !entries.add((String) item)) {
                throw invalid();
            }
        }
        Map<String, Long> ends = dated(entries, dated ? document.optJSONObject("ends") : null);
        LinkedHashMap<String, Long> found = new LinkedHashMap<>();
        for (String entry : entries) found.put(entry, ends.getOrDefault(entry, HideUntil.FOREVER));
        return Collections.unmodifiableMap(found);
    }

    private static JSONException invalid() { return new JSONException("Invalid private mute document"); }
}
