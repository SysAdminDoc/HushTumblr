/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Strip photo location: the XMP half. An XMP packet is XML beside the picture, and one packet can
 * hold a city and the photographer's name next to what a phone needs to show the photo in HDR. So
 * this blanks values, not packets: each property that says where, who or what in words, or names the
 * camera itself, keeps its tag, and its text turns to spaces. The packet keeps its length and still
 * parses.
 *
 * <p>A motion photo's packet also says that a clip follows the picture, and how long it is. The
 * clip doesn't go up, so those numbers turn to zeros, which a reader takes for no clip.
 *
 * <p>Properties go by their own name without the prefix, since a file picks its prefixes. Names
 * under {@code rdf:}, {@code xml:} and {@code xmlns:} are the packet's own structure and stay.
 */
final class XmpText {
    private XmpText() {
    }

    /** Lower case. Beside these, {@link #tells} takes any GPS, latitude, longitude or serial number. */
    private static final Set<String> NAMES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            // Where: photoshop, Iptc4xmpCore, Iptc4xmpExt.
            "city", "state", "country", "countrycode", "countryname", "location", "sublocation", "provincestate",
            "worldregion", "locationname", "locationid", "locationcreated", "locationshown",
            // Who: dc, photoshop, tiff, aux, exifEX, xmpRights, Iptc4xmpCore, Iptc4xmpExt, mwg-rs, MP.
            "creator", "contributor", "publisher", "rights", "artist", "copyright", "credit", "source", "captionwriter",
            "authorsposition", "ownername", "cameraownername", "owner", "creatorcontactinfo", "personinimage",
            "personinimagewdetails", "name", "persondisplayname", "webstatement", "usageterms",
            // In words: dc, photoshop, tiff, exif, lr, digiKam, MicrosoftPhoto.
            "title", "description", "imagedescription", "headline", "usercomment", "instructions", "event", "subject",
            "hierarchicalsubject", "weightedflatsubject", "tagslist", "lastkeywordxmp", "lastkeywordiptc", "keywords",
            "imageuniqueid")));

    /** Lower case. What says a clip follows the picture: Android's name for it and the older one. */
    private static final Set<String> CLIP = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "motionphoto", "microvideo", "microvideooffset")));
    /** What a file's list of its parts calls the clip, and where that entry says how long it is. */
    private static final String CLIP_PART = "MotionPhoto", PART_KIND = "semantic", PART_LENGTH = "length";

    /**
     * Blanks those values in the packet at [from, end) of [b], in place. Answers whether the packet
     * could be read to its end. When it couldn't, what's blanked so far isn't all of it.
     */
    static boolean clean(byte[] b, int from, int end) {
        try {
            walk(b, from, end);
            return true;
        } catch (IllegalStateException broken) {
            return false;
        }
    }

    private static void walk(byte[] b, int from, int end) {
        int at = from, depth = 0;
        // The depth of the property being blanked, or 0 outside one.
        int hiding = 0;
        // The same for one that says a clip follows.
        int clip = 0;
        while (at < end) {
            if (b[at] != '<') {
                if (b[at] == 0 && depth > 0) throw new IllegalStateException("not UTF-8 text");
                if (hiding > 0) blank(b, at, at + 1);
                else if (clip > 0) zero(b, at, at + 1);
                at++;
                continue;
            }
            if (starts(b, at, end, "<?")) {
                at = past(b, at, end, "?>");
            } else if (starts(b, at, end, "<!--")) {
                int close = past(b, at, end, "-->");
                if (hiding > 0) blank(b, at + 4, close - 3);
                at = close;
            } else if (starts(b, at, end, "<![CDATA[")) {
                int close = past(b, at, end, "]]>");
                if (hiding > 0) blank(b, at + 9, close - 3);
                at = close;
            } else if (starts(b, at, end, "</")) {
                at = past(b, at, end, ">");
                if (--depth < 0) throw new IllegalStateException("a close with no open");
                if (depth < hiding) hiding = 0;
                if (depth < clip) clip = 0;
            } else {
                int name = at + 1;
                at = nameEnd(b, name, end);
                depth++;
                if (hiding == 0 && tells(b, name, at)) hiding = depth;
                if (clip == 0 && CLIP.contains(local(b, name, at))) clip = depth;
                boolean clipPart = false;
                int length = -1, lengthEnd = -1;
                while (true) {
                    at = space(b, at, end);
                    if (at >= end) throw new IllegalStateException("an open tag");
                    if (clipPart && length >= 0) zero(b, length, lengthEnd);
                    if (b[at] == '>') {
                        at++;
                        break;
                    }
                    if (b[at] == '/') {
                        if (at + 1 >= end || b[at + 1] != '>') throw new IllegalStateException("a slash");
                        at += 2;
                        depth--;
                        if (depth < hiding) hiding = 0;
                        if (depth < clip) clip = 0;
                        break;
                    }
                    int key = at;
                    at = nameEnd(b, key, end);
                    int keyEnd = at;
                    at = space(b, at, end);
                    if (at >= end || b[at] != '=') throw new IllegalStateException("no value");
                    at = space(b, at + 1, end);
                    if (at >= end || b[at] != '"' && b[at] != '\'') throw new IllegalStateException("no quote");
                    byte quote = b[at];
                    int value = ++at;
                    while (at < end && b[at] != quote) at++;
                    if (at >= end) throw new IllegalStateException("an open value");
                    if (tells(b, key, keyEnd) || hiding > 0 && !structure(b, key, keyEnd)) blank(b, value, at);
                    String named = local(b, key, keyEnd);
                    if (CLIP.contains(named)) zero(b, value, at);
                    else if (named.equals(PART_KIND)) clipPart = at - value == CLIP_PART.length() && starts(b, value, at, CLIP_PART);
                    else if (named.equals(PART_LENGTH)) {
                        length = value;
                        lengthEnd = at;
                    }
                    at++;
                }
            }
        }
        if (depth != 0) throw new IllegalStateException("an open element");
    }

    /** Whether the property named at [from, end) is one to blank. */
    private static boolean tells(byte[] b, int from, int end) {
        if (structure(b, from, end)) return false;
        String name = local(b, from, end);
        return name.startsWith("gps") || name.contains("latitude") || name.contains("longitude") || name.contains("longtitude")
                || name.contains("serialnumber") || NAMES.contains(name);
    }

    /** Whether the name at [from, end) belongs to the packet's own structure: RDF and XML's own names, and namespaces. */
    private static boolean structure(byte[] b, int from, int end) {
        return starts(b, from, end, "xmlns") || starts(b, from, end, "xml:") || starts(b, from, end, "x:")
                || starts(b, from, end, "rdf:") && !starts(b, from, end, "rdf:resource");
    }

    private static String local(byte[] b, int from, int end) {
        int start = from;
        for (int k = from; k < end; k++) if (b[k] == ':') start = k + 1;
        return new String(b, start, end - start, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
    }

    private static void blank(byte[] b, int from, int end) {
        for (int k = from; k < end; k++) if (!space(b[k])) b[k] = ' ';
    }

    private static void zero(byte[] b, int from, int end) {
        for (int k = from; k < end; k++) if (b[k] >= '1' && b[k] <= '9') b[k] = '0';
    }

    private static boolean space(byte each) {
        return each == ' ' || each == '\n' || each == '\r' || each == '\t';
    }

    private static int space(byte[] b, int at, int end) {
        while (at < end && space(b[at])) at++;
        return at;
    }

    private static int nameEnd(byte[] b, int from, int end) {
        int at = from;
        while (at < end && !space(b[at]) && b[at] != '=' && b[at] != '>' && b[at] != '/' && b[at] != '<' && b[at] != 0) at++;
        if (at == from) throw new IllegalStateException("no name");
        return at;
    }

    private static boolean starts(byte[] b, int from, int end, String text) {
        if (end - from < text.length()) return false;
        for (int k = 0; k < text.length(); k++) if (b[from + k] != text.charAt(k)) return false;
        return true;
    }

    /** The index right after the next [text] from [from] on. */
    private static int past(byte[] b, int from, int end, String text) {
        for (int at = from; at + text.length() <= end; at++) if (starts(b, at, end, text)) return at + text.length();
        throw new IllegalStateException("no " + text);
    }
}
