/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import app.hushtumblr.extension.shared.Utils;
import app.hushtumblr.extension.shared.diagnostics.HookStatus;
import app.hushtumblr.extension.tumblr.settings.FamilyNames;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.Settings;
import app.hushtumblr.extension.tumblr.ui.UploadSplit;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Strip photo location. Tumblr uploads a photo for a post as the file has it, EXIF block and all.
 * Measured on 47.6.0.109 (2026-12-25), a gallery JPEG went up at its own length, unconverted:
 * make, model, the body's serial number and the maker note all went with it, and its GPS values
 * were zeros only because Android 10 and later blank them for an app without
 * ACCESS_MEDIA_LOCATION, which Tumblr doesn't ask for. Older Android and a file handed over by
 * another app keep them.
 *
 * <p>This sits first among every OkHttp client's interceptors. For a post save it blanks, in each
 * JPEG part, the GPS directory, the tags that name the camera or a person or hold words somebody
 * wrote, and the small preview: their entries leave their directories and their values are zeroed,
 * so the file keeps its length, every other offset in it still points where it did, and the picture
 * itself isn't touched. Orientation stays. Photoshop's segment, where IPTC keeps a city and a
 * byline, and the file's comments go blank whole, as nothing in them draws the picture. In XMP only
 * the values that tell go ({@link XmpText}), since HDR keeps its own there. The file on the phone is
 * never opened, only the bytes on their way out. PNG, GIF and video parts go as Tumblr wrote them.
 *
 * <p>A motion photo is a JPEG with a short video behind the picture, sound and all, and Samsung
 * adds a block of its own there that can name the country. No program needs either to show the
 * photo, so the file ends where its last picture does. HDR keeps a second picture right behind the
 * first, which stays and is blanked like the first.
 */
public final class PhotoMetadata implements Interceptor {
    private static final PhotoMetadata INSTANCE = new PhotoMetadata();

    /** What the report counts for each photo that went up with something blanked. */
    static final String STRIPPED = "photo details removed";

    private static final int GPS_IFD = 0x8825;
    private static final int EXIF_IFD = 0x8769;
    private static final int ORIENTATION = 0x0112;
    /**
     * MakerNote, BodySerialNumber, LensSerialNumber, CameraOwnerName and the DNG CameraSerialNumber.
     * Then what holds words or names: ImageDescription, Artist, HostComputer, Copyright, UserComment,
     * ImageUniqueID, Windows' title, comment, author, keywords and subject, and the IPTC and XMP
     * blocks a TIFF directory can carry.
     */
    private static final int[] IDENTIFYING = {0x927C, 0xA431, 0xA435, 0xA430, 0xC62F,
            0x010E, 0x013B, 0x013C, 0x8298, 0x9286, 0xA420, 0x9C9B, 0x9C9C, 0x9C9D, 0x9C9E, 0x9C9F, 0x83BB, 0x02BC};
    /** In the preview's own directory: where its strips or its JPEG start, and how long they are. */
    private static final int STRIP_OFFSETS = 0x0111, STRIP_LENGTHS = 0x0117, PREVIEW_OFFSET = 0x0201, PREVIEW_LENGTH = 0x0202;

    private static final byte[] EXIF_HEADER = {'E', 'x', 'i', 'f', 0, 0};
    /** What the segment that lists a file's pictures opens with, and the entry its list is in. */
    private static final byte[] PICTURES_HEADER = {'M', 'P', 'F', 0};
    private static final int PICTURES = 0xB002, PICTURE_ENTRY = 16;
    /** The longest name an APP1 segment opens with before its NUL: XMP's namespace and its extension's. */
    private static final int MOST_APP1_NAME = 64;
    /**
     * What a segment of extended XMP opens with. After it come the packet's MD5 in 32 hex digits, its
     * whole length and where this piece goes in it, four bytes each, and the piece.
     */
    private static final byte[] XMP_EXTENSION = "http://ns.adobe.com/xmp/extension/\0".getBytes(StandardCharsets.US_ASCII);
    private static final int MD5_DIGITS = 32, EXTENSION_HEADER = MD5_DIGITS + 8;

    private PhotoMetadata() {
    }

    /**
     * Called first thing in OkHttpClient.Builder.build(): puts this in front of the client's
     * interceptors, once, when the patch put the hook in this build.
     */
    public static void install(OkHttpClient.Builder builder) {
        try {
            if (!PatchFamily.Capability.PHOTO_UPLOADS.installed()) return;
            List<Interceptor> interceptors = builder.interceptors();
            for (Interceptor each : interceptors) if (each instanceof PhotoMetadata) return;
            interceptors.add(0, INSTANCE);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STRIP_PHOTO_LOCATION, "install", failure);
        }
    }

    /** Whether a post's photos go up blanked: the hook is in, the switch is on and nothing pauses it. */
    public static boolean on() {
        if (!Utils.settingsReady()) return false;
        try {
            return PatchFamily.Capability.PHOTO_UPLOADS.installed() && Settings.STRIP_PHOTO_LOCATION.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STRIP_PHOTO_LOCATION, "switch read", failure);
            return false;
        }
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        Request cleaned = cleaned(request);
        return chain.proceed(cleaned == null ? request : cleaned);
    }

    /** [request] with every JPEG it uploads blanked, or null when it goes as Tumblr wrote it. */
    static Request cleaned(Request request) throws IOException {
        MultipartBody multipart;
        try {
            HttpUrl url = request.url();
            if (!UploadSplit.savesPost(request.method(), url.host(), url.encodedPath())) return null;
            if (!(request.body() instanceof MultipartBody)) return null;
            multipart = (MultipartBody) request.body();
            boolean photos = false;
            for (MultipartBody.Part part : multipart.parts()) photos |= isPhoto(part);
            if (!photos) return null;
            HookStatus.invoked(FamilyNames.STRIP_PHOTO_LOCATION);
            if (!on()) return null;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STRIP_PHOTO_LOCATION, "upload read", failure);
            return null;
        }
        // Tumblr's own photo body reads its file once, so from here a photo that can't be read whole
        // fails the save, which Tumblr offers to retry, rather than going up with its location.
        MultipartBody.Builder builder = new MultipartBody.Builder(multipart.boundary()).setType(multipart.type());
        for (MultipartBody.Part part : multipart.parts()) {
            if (!isPhoto(part)) {
                builder.addPart(part.headers(), part.body());
                continue;
            }
            byte[] bytes;
            try {
                bytes = UploadSplit.bytesOf(part.body());
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.STRIP_PHOTO_LOCATION, "photo read", failure);
                throw new IOException("A photo couldn't be read to blank its location", failure);
            }
            byte[] clean = strip(bytes);
            if (!Arrays.equals(clean, bytes)) HookStatus.counted(FamilyNames.STRIP_PHOTO_LOCATION, STRIPPED);
            builder.addPart(part.headers(), RequestBody.create(clean, part.body().contentType()));
        }
        return request.newBuilder().method(request.method(), builder.build())
                .removeHeader("Content-Length").removeHeader("Content-Type").build();
    }

    /** Whether [part] is a file Tumblr says is a JPEG. Anything else isn't read. */
    private static boolean isPhoto(MultipartBody.Part part) {
        Headers headers = part.headers();
        if (!UploadSplit.isFile(headers == null ? null : headers.get("Content-Disposition"))) return false;
        String type = String.valueOf(part.body().contentType()).toLowerCase(Locale.ROOT);
        return type.startsWith("image/jpeg") || type.startsWith("image/jpg") || type.startsWith("image/pjpeg");
    }

    /**
     * [jpeg] with its location, serial numbers, maker note, small preview and the names and words
     * written into it blanked where they stand, and ending where its last picture does. Anything
     * that isn't a JPEG comes back as it is. An EXIF block too broken to walk keeps only its
     * orientation, and an XMP packet too broken to read goes blank. A file whose first picture has
     * no end to find keeps its length.
     */
    public static byte[] strip(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 4 || !isPicture(jpeg, 0)) return jpeg;
        byte[] out = jpeg.clone();
        // Where a picture may start: behind the one before it, or where the file's own list says.
        TreeSet<Integer> starts = new TreeSet<>();
        starts.add(0);
        int kept = 0;
        while (!starts.isEmpty()) {
            int start = starts.pollFirst();
            if (start < kept || !isPicture(out, start)) continue;
            int end = pictureEnd(out, blankPicture(jpeg, out, start, starts));
            if (end < 0) {
                if (start == 0) return out;
                continue;
            }
            kept = end;
            int next = end;
            while (next < out.length && out[next] == 0) next++;
            starts.add(next);
        }
        return kept == out.length ? out : Arrays.copyOf(out, kept);
    }

    /** Whether a JPEG picture starts at [at]. */
    private static boolean isPicture(byte[] b, int at) {
        return at + 2 <= b.length && (b[at] & 0xFF) == 0xFF && (b[at + 1] & 0xFF) == 0xD8;
    }

    /**
     * Where the picture ends, right after its closing marker, read from the marker at [at]. -1 when
     * the file breaks off or stops making sense first.
     */
    private static int pictureEnd(byte[] b, int at) {
        while (at >= 0 && at + 2 <= b.length && (b[at] & 0xFF) == 0xFF) {
            int marker = b[at + 1] & 0xFF;
            if (marker == 0xFF) {
                at++;
                continue;
            }
            if (marker == 0xD9) return at + 2;
            if (at + 4 > b.length) return -1;
            int length = ((b[at + 2] & 0xFF) << 8) | (b[at + 3] & 0xFF);
            if (length < 2) return -1;
            at += 2 + length;
            // A scan's data runs on behind its header. In it an FF is followed by a zero or a restart's number.
            if (marker == 0xDA) while (at + 2 <= b.length && !endsScan(b, at)) at++;
        }
        return -1;
    }

    private static boolean endsScan(byte[] b, int at) {
        int next = b[at + 1] & 0xFF;
        return (b[at] & 0xFF) == 0xFF && next != 0 && (next < 0xD0 || next > 0xD7);
    }

    /**
     * Blanks what tells in front of the picture that starts at [from] of [out], and adds the other
     * pictures it lists to [starts]. Answers where its first scan starts, or -1 when its segments
     * can't be followed there.
     */
    private static int blankPicture(byte[] jpeg, byte[] out, int from, TreeSet<Integer> starts) {
        // The pieces of each extended XMP packet by its MD5, each from its header to its end.
        Map<String, List<int[]>> extensions = new LinkedHashMap<>();
        List<int[]> packets = new ArrayList<>();
        int at = from + 2, scan = -1;
        while (at + 2 <= out.length) {
            if ((out[at] & 0xFF) != 0xFF) break;
            int marker = out[at + 1] & 0xFF;
            if (marker == 0xFF) {
                at++;
                continue;
            }
            // The picture's own data starts at SOS.
            if (marker == 0xDA || marker == 0xD9) {
                scan = at;
                break;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                at += 2;
                continue;
            }
            if (at + 4 > out.length) break;
            int length = ((out[at + 2] & 0xFF) << 8) | (out[at + 3] & 0xFF);
            int start = at + 4, end = at + 2 + length;
            if (length < 2 || end > out.length) break;
            if (marker == 0xE1) {
                if (startsWith(out, start, end, EXIF_HEADER)) {
                    int tiff = start + EXIF_HEADER.length;
                    if (!new Tiff(out, tiff, end).clean()) keepOnlyOrientation(out, tiff, end, orientation(jpeg, tiff, end));
                } else if (startsWith(out, start, end, XMP_EXTENSION) && end - start >= XMP_EXTENSION.length + EXTENSION_HEADER) {
                    int header = start + XMP_EXTENSION.length;
                    extensions.computeIfAbsent(new String(out, header, MD5_DIGITS, StandardCharsets.ISO_8859_1), md5 -> new ArrayList<>())
                            .add(new int[]{header, end});
                } else {
                    // Any other APP1 segment is XMP behind its namespace's name.
                    int named = nul(out, start, Math.min(end, start + MOST_APP1_NAME));
                    if (named >= 0) {
                        if (!XmpText.clean(out, named + 1, end)) Arrays.fill(out, named + 1, end, (byte) ' ');
                        packets.add(new int[]{named + 1, end});
                    }
                }
            } else if (marker == 0xE2 && startsWith(out, start, end, PICTURES_HEADER)) {
                int tiff = start + PICTURES_HEADER.length;
                for (long offset : new Tiff(out, tiff, end).pictures()) {
                    if (offset > 0 && tiff + offset < out.length) starts.add((int) (tiff + offset));
                }
            } else if (marker == 0xED) {
                // Photoshop's resources, its IPTC block and its own preview among them. A long block runs on
                // into the next segment with no name of its own, so what follows a name is zeroed in each.
                int named = nul(out, start, Math.min(end, start + MOST_APP1_NAME));
                Arrays.fill(out, named < 0 ? start : named + 1, end, (byte) 0);
            } else if (marker == 0xFE) {
                Arrays.fill(out, start, end, (byte) ' ');
            }
            at = end;
        }
        for (Map.Entry<String, List<int[]>> extension : extensions.entrySet()) {
            cleanExtension(out, extension.getKey(), extension.getValue(), packets);
        }
        return scan;
    }

    /**
     * Blanks what tells in the extended XMP packet whose [pieces] are spread over segments of [b]. A
     * reader takes the pieces together only when their MD5 is the one the segments and the main
     * packet name, so a packet that changed gets its new one written in all of them. Pieces that
     * don't make a whole packet go blank.
     */
    private static void cleanExtension(byte[] b, String md5, List<int[]> pieces, List<int[]> packets) {
        long length = u32(b, pieces.get(0)[0] + MD5_DIGITS);
        long held = 0;
        for (int[] piece : pieces) held += piece[1] - piece[0] - EXTENSION_HEADER;
        byte[] whole = held == length ? new byte[(int) length] : null;
        for (int[] piece : pieces) {
            long offset = u32(b, piece[0] + MD5_DIGITS + 4);
            int from = piece[0] + EXTENSION_HEADER;
            if (whole == null || offset + piece[1] - from > length) whole = null;
            else System.arraycopy(b, from, whole, (int) offset, piece[1] - from);
        }
        byte[] before = whole == null ? null : whole.clone();
        if (whole == null || !XmpText.clean(whole, 0, whole.length)) {
            for (int[] piece : pieces) Arrays.fill(b, piece[0] + EXTENSION_HEADER, piece[1], (byte) ' ');
            return;
        }
        if (Arrays.equals(before, whole)) return;
        byte[] name = md5(whole).getBytes(StandardCharsets.US_ASCII);
        for (int[] piece : pieces) {
            int from = piece[0] + EXTENSION_HEADER;
            System.arraycopy(whole, (int) u32(b, piece[0] + MD5_DIGITS + 4), b, from, piece[1] - from);
            System.arraycopy(name, 0, b, piece[0], name.length);
        }
        byte[] old = md5.getBytes(StandardCharsets.ISO_8859_1);
        for (int[] packet : packets) {
            for (int k = packet[0]; k + old.length <= packet[1]; k++) {
                if (startsWith(b, k, packet[1], old)) System.arraycopy(name, 0, b, k, name.length);
            }
        }
    }

    private static String md5(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder(MD5_DIGITS);
            for (byte each : MessageDigest.getInstance("MD5").digest(bytes)) hex.append(String.format(Locale.ROOT, "%02X", each & 0xFF));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static long u32(byte[] b, int at) {
        return (b[at] & 0xFFL) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
    }

    private static boolean startsWith(byte[] b, int from, int end, byte[] prefix) {
        if (end - from < prefix.length) return false;
        for (int k = 0; k < prefix.length; k++) if (b[from + k] != prefix[k]) return false;
        return true;
    }

    /** Where the first NUL in [from, end) is, or -1. */
    private static int nul(byte[] b, int from, int end) {
        for (int k = from; k < end; k++) if (b[k] == 0) return k;
        return -1;
    }

    /** IFD0's orientation in the untouched [jpeg], or 0 when it can't be read. */
    private static int orientation(byte[] jpeg, int tiff, int end) {
        try {
            return new Tiff(jpeg, tiff, end).orientation();
        } catch (RuntimeException unreadable) {
            return 0;
        }
    }

    /**
     * Writes a TIFF block holding only [orientation] (none when it's 0) over the start of the block
     * at [tiff] and zeroes the rest, so the segment keeps its length.
     */
    private static void keepOnlyOrientation(byte[] b, int tiff, int end, int orientation) {
        Arrays.fill(b, tiff, end, (byte) 0);
        byte[] block = orientation <= 0 ? new byte[]{'M', 'M', 0, 42, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0}
                : new byte[]{'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1,
                (byte) (orientation >> 8), (byte) orientation, 0, 0, 0, 0, 0, 0};
        if (end - tiff >= block.length) System.arraycopy(block, 0, b, tiff, block.length);
    }

    /** A TIFF block inside a JPEG segment, read and blanked in place. Any read out of bounds throws. */
    private static final class Tiff {
        private final byte[] b;
        private final int base;
        private final int size;
        private boolean little;

        Tiff(byte[] b, int base, int end) {
            this.b = b;
            this.base = base;
            this.size = end - base;
        }

        private void header() {
            if (size < 8) throw new IllegalStateException("short");
            if (b[base] == 'I' && b[base + 1] == 'I') little = true;
            else if (b[base] == 'M' && b[base + 1] == 'M') little = false;
            else throw new IllegalStateException("byte order");
            if (u16(2) != 42) throw new IllegalStateException("magic");
        }

        /** Blanks the block. False when it couldn't be walked, which may leave it half done. */
        boolean clean() {
            try {
                header();
                long first = u32(4);
                // The directory after the first is the small preview's. Nothing follows it.
                long link = first + 2 + 12L * u16(first);
                long preview = u32(link);
                if (preview != 0) {
                    zeroPreview(preview);
                    put32(link, 0);
                }
                directory(first, 0);
                return true;
            } catch (RuntimeException broken) {
                return false;
            }
        }

        int orientation() {
            header();
            long ifd = u32(4);
            int count = u16(ifd);
            for (int k = 0; k < count; k++) {
                long entry = ifd + 2 + 12L * k;
                if (u16(entry) == ORIENTATION && u16(entry + 2) == 3) return u16(entry + 8);
            }
            return 0;
        }

        /** How far from the block's start each picture this list names begins, none when it can't be read. */
        List<Long> pictures() {
            List<Long> offsets = new ArrayList<>();
            try {
                header();
                long ifd = u32(4);
                int count = u16(ifd);
                for (int k = 0; k < count; k++) {
                    long entry = ifd + 2 + 12L * k;
                    if (u16(entry) != PICTURES) continue;
                    long list = u32(entry + 8), bytes = u32(entry + 4);
                    check(list, bytes);
                    for (long each = list; each + PICTURE_ENTRY <= list + bytes; each += PICTURE_ENTRY) offsets.add(u32(each + 8));
                }
            } catch (RuntimeException unreadable) {
                offsets.clear();
            }
            return offsets;
        }

        /** Takes the location and identifying entries out of the directory at [ifd], and their values. */
        private void directory(long ifd, int depth) {
            if (depth > 2) throw new IllegalStateException("too deep");
            int count = u16(ifd);
            long entries = ifd + 2;
            check(entries, 12L * count + 4);
            int kept = 0;
            for (int k = 0; k < count; k++) {
                long entry = entries + 12L * k;
                int tag = u16(entry);
                boolean drop = false;
                if (tag == GPS_IFD) {
                    zeroDirectory(u32(entry + 8));
                    drop = true;
                } else if (identifying(tag)) {
                    zeroValue(entry);
                    drop = true;
                } else if (tag == EXIF_IFD) {
                    directory(u32(entry + 8), depth + 1);
                }
                if (drop) continue;
                if (kept != k) System.arraycopy(b, at(entry), b, at(entries + 12L * kept), 12);
                kept++;
            }
            if (kept == count) return;
            long next = entries + 12L * count;
            System.arraycopy(b, at(next), b, at(entries + 12L * kept), 4);
            Arrays.fill(b, at(entries + 12L * kept + 4), at(next + 4), (byte) 0);
            put16(ifd, kept);
        }

        /** Zeroes the small preview the directory at [ifd] describes, and then the directory. */
        private void zeroPreview(long ifd) {
            int count = u16(ifd);
            check(ifd + 2, 12L * count + 4);
            long[] offsets = {}, lengths = {};
            for (int k = 0; k < count; k++) {
                long entry = ifd + 2 + 12L * k;
                int tag = u16(entry);
                if (tag == STRIP_OFFSETS || tag == PREVIEW_OFFSET) offsets = numbers(entry);
                else if (tag == STRIP_LENGTHS || tag == PREVIEW_LENGTH) lengths = numbers(entry);
            }
            for (int k = 0; k < offsets.length && k < lengths.length; k++) {
                check(offsets[k], lengths[k]);
                Arrays.fill(b, at(offsets[k]), at(offsets[k] + lengths[k]), (byte) 0);
            }
            zeroDirectory(ifd);
        }

        /** The entry's values, each a SHORT or a LONG. */
        private long[] numbers(long entry) {
            long size = unit(u16(entry + 2)), count = u32(entry + 4);
            if (size != 2 && size != 4) throw new IllegalStateException("not a number");
            long from = size * count <= 4 ? entry + 8 : u32(entry + 8);
            check(from, size * count);
            long[] values = new long[(int) count];
            for (int k = 0; k < values.length; k++) values[k] = size == 2 ? u16(from + 2L * k) : u32(from + 4L * k);
            return values;
        }

        /** Zeroes the directory at [ifd], each value it points to, and nothing past it. */
        private void zeroDirectory(long ifd) {
            int count = u16(ifd);
            check(ifd + 2, 12L * count + 4);
            for (int k = 0; k < count; k++) zeroValue(ifd + 2 + 12L * k);
            Arrays.fill(b, at(ifd), at(ifd + 2 + 12L * count + 4), (byte) 0);
        }

        /** Zeroes the value of the entry at [entry] where it lies outside the entry. */
        private void zeroValue(long entry) {
            long bytes = unit(u16(entry + 2)) * u32(entry + 4);
            if (bytes <= 4) return;
            long offset = u32(entry + 8);
            check(offset, bytes);
            Arrays.fill(b, at(offset), at(offset + bytes), (byte) 0);
        }

        private static long unit(int type) {
            switch (type) {
                case 1: case 2: case 6: case 7: return 1;
                case 3: case 8: return 2;
                case 4: case 9: case 11: case 13: return 4;
                case 5: case 10: case 12: return 8;
                default: throw new IllegalStateException("type " + type);
            }
        }

        private static boolean identifying(int tag) {
            for (int each : IDENTIFYING) if (each == tag) return true;
            return false;
        }

        private void check(long offset, long length) {
            if (offset < 8 || length < 0 || offset + length > size) throw new IllegalStateException("out of the block");
        }

        private int at(long offset) {
            if (offset < 0 || offset > size) throw new IllegalStateException("out of the block");
            return base + (int) offset;
        }

        private int u16(long offset) {
            if (offset < 0 || offset + 2 > size) throw new IllegalStateException("out of the block");
            int first = b[base + (int) offset] & 0xFF, second = b[base + (int) offset + 1] & 0xFF;
            return little ? first | (second << 8) : (first << 8) | second;
        }

        private long u32(long offset) {
            long high = u16(little ? offset + 2 : offset), low = u16(little ? offset : offset + 2);
            return (high << 16) | low;
        }

        private void put16(long offset, int value) {
            int at = at(offset);
            if (offset + 2 > size) throw new IllegalStateException("out of the block");
            b[at] = (byte) (little ? value : value >> 8);
            b[at + 1] = (byte) (little ? value >> 8 : value);
        }

        private void put32(long offset, int value) {
            put16(offset, little ? value : value >>> 16);
            put16(offset + 2, little ? value >>> 16 : value);
        }
    }
}
