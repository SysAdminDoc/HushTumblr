/*
 * Copyright 2027 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.settings;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.hushtumblr.extension.shared.L10n;
import app.hushtumblr.extension.tumblr.timeline.PostRules;

/**
 * The end dates of the words to hide, kept beside the list in {@link TextSettings#HIDDEN_WORD_ENDS}
 * so the list itself stays as it was typed. One a line: the date in milliseconds, a space, then the
 * word as {@link PostRules#parseWords} reads it. A word without a line here never ends.
 */
public final class WordEnds {
    private WordEnds() {}

    /** The dates in [saved] by word. A line that doesn't read as one is left out. */
    static Map<String, Long> parse(@Nullable String saved) {
        if (saved == null || saved.isEmpty()) return Collections.emptyMap();
        Map<String, Long> ends = new LinkedHashMap<>();
        for (String line : saved.split("\n")) {
            int space = line.indexOf(' ');
            if (space < 1 || space > 13) continue;
            List<String> word = PostRules.parseWords(line.substring(space + 1));
            try {
                long end = Long.parseLong(line.substring(0, space));
                if (HideUntil.valid(end) && word.size() == 1) ends.put(word.get(0), end);
            } catch (NumberFormatException notADate) {
                // Left out, so the word it's for keeps hiding.
            }
        }
        return ends;
    }

    static String write(Map<String, Long> ends) {
        StringBuilder lines = new StringBuilder();
        for (Map.Entry<String, Long> end : ends.entrySet()) {
            if (lines.length() > 0) lines.append('\n');
            lines.append(end.getValue()).append(' ').append(end.getKey());
        }
        return lines.toString();
    }

    /** [text] as it would have been saved, or null when a line of it isn't a date and one word. */
    @Nullable
    static String validate(String text) {
        String lines = text.trim();
        Map<String, Long> ends = parse(lines);
        return ends.size() == (lines.isEmpty() ? 0 : lines.split("\n").length) ? write(ends) : null;
    }

    /** [saved] with [word] ending at [end], or never when that's no date, {@link HideUntil#FOREVER} included. */
    static String with(String saved, String word, long end) {
        Map<String, Long> ends = new LinkedHashMap<>(parse(saved));
        for (String entry : PostRules.parseWords(word)) {
            if (HideUntil.valid(end)) ends.put(entry, end);
            else ends.remove(entry);
        }
        return write(ends);
    }

    /** [saved] without the dates of words that aren't on every one of [lists]. */
    static String kept(String saved, String... lists) {
        if (saved.isEmpty()) return saved;
        Map<String, Long> ends = new LinkedHashMap<>(parse(saved));
        for (String list : lists) ends.keySet().retainAll(PostRules.parseWords(list));
        return write(ends);
    }

    /** [words] without the ones that ended by [now]. */
    public static List<String> running(List<String> words, @Nullable String saved, long now) {
        if (words.isEmpty() || saved == null || saved.isEmpty()) return words;
        return split(words, saved, now, false);
    }

    /** The ones of [words] that ended by [now]. */
    static List<String> ended(List<String> words, String saved, long now) {
        return split(words, saved, now, true);
    }

    private static List<String> split(List<String> words, String saved, long now, boolean ended) {
        Map<String, Long> ends = parse(saved);
        List<String> chosen = new ArrayList<>(words.size());
        for (String word : words) if (HideUntil.ended(ends.get(word), now) == ended) chosen.add(word);
        return chosen;
    }

    /** Each word in [saved] with its date, [between] them. Empty when there's none. */
    static String shown(String saved, String between) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Long> end : parse(saved).entrySet()) lines.add(line(end.getKey(), end.getValue()));
        return String.join(between, lines);
    }

    /** [word] and when it ends, as one line. */
    static String line(String word, long end) {
        return L10n.isolate(word) + " \u00b7 " + HideUntil.shown(end);
    }
}
