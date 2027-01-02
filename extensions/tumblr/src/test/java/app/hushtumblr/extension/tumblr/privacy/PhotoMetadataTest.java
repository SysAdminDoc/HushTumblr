/*
 * Copyright 2026 HushTumblr contributors
 * https://github.com/SysAdminDoc/HushTumblr
 * SPDX-License-Identifier: GPL-3.0-only
 */
package app.hushtumblr.extension.tumblr.privacy;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.media.ExifInterface;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;

import javax.xml.parsers.DocumentBuilderFactory;

import app.hushtumblr.extension.shared.SettingsContextRule;
import app.hushtumblr.extension.shared.settings.HushTumblrPause;
import app.hushtumblr.extension.shared.settings.PauseForTests;
import app.hushtumblr.extension.tumblr.settings.PatchFamily;
import app.hushtumblr.extension.tumblr.settings.PatchFamilyForTests;
import app.hushtumblr.extension.tumblr.settings.Settings;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PhotoMetadataTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String SERIAL = "SN-TEST-0042";
    private static final String MAKER_NOTE = "SECRET-MAKER-NOTE-BYTES!";
    private static final byte[] SCAN = "picture data the strip never reads".getBytes(StandardCharsets.US_ASCII);

    @Before public void installedHook() {
        PatchFamilyForTests.inBuild(EnumSet.of(PatchFamily.STRIP_PHOTO_LOCATION));
        PatchFamilyForTests.capabilities(EnumSet.of(PatchFamily.Capability.PHOTO_UPLOADS));
    }

    @After public void restore() {
        Settings.STRIP_PHOTO_LOCATION.resetToDefault();
        PatchFamilyForTests.inBuild(null);
        PatchFamilyForTests.capabilities(null);
        PauseForTests.resume();
    }

    @Test public void blanksLocationSerialAndMakerNoteButKeepsOrientationAndThePicture() throws IOException {
        byte[] photo = jpeg();
        ExifInterface before = new ExifInterface(new ByteArrayInputStream(photo));
        assertNotNull("the fixture's location isn't readable", before.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
        assertNotNull("the fixture's maker note isn't readable", before.getAttribute(ExifInterface.TAG_MAKER_NOTE));
        assertTrue(contains(photo, SERIAL) && contains(photo, MAKER_NOTE));

        byte[] stripped = PhotoMetadata.strip(photo);

        assertEquals("the photo changed length", photo.length, stripped.length);
        assertFalse("the serial number is still in the bytes", contains(stripped, SERIAL));
        assertFalse("the maker note is still in the bytes", contains(stripped, MAKER_NOTE));
        ExifInterface after = new ExifInterface(new ByteArrayInputStream(stripped));
        assertNull(after.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
        assertNull(after.getAttribute(ExifInterface.TAG_GPS_LONGITUDE));
        assertNull(after.getAttribute(ExifInterface.TAG_MAKER_NOTE));
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90,
                after.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED));
        assertEquals("TestCam Co", after.getAttribute(ExifInterface.TAG_MAKE));
        assertEquals("2026:12:25 10:00:00", after.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL));
        assertArrayEquals("the picture itself changed", Arrays.copyOfRange(photo, photo.length - SCAN.length - 2, photo.length),
                Arrays.copyOfRange(stripped, stripped.length - SCAN.length - 2, stripped.length));
        assertArrayEquals("the caller's photo was written to", jpeg(), photo);

        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 0};
        assertSame("a PNG isn't a JPEG to strip", png, PhotoMetadata.strip(png));
    }

    /** Every place a photo keeps a city, a name, a caption or its small preview as text, beside the values HDR needs. */
    @Test public void blanksWordsNamesAndThePreviewButKeepsWhatHdrReads() throws Exception {
        String[] told = {"Ada Artist", "Cy Copyright", "Di Description", "Uma Comment", "UNIQUE-ID-77", "PREVIEW-JPEG-BYTES",
                "Iptcville", "Iptc Quarter", "Iptcland", "Ivy Byline", "Xmpville", "Xmp Creator", "Xmp Quarter", "12,34.5N",
                "Tagged Person", "Extended Creator", "left by the camera app"};
        String depth = "QUGPSSerialNumberQUFB";
        String container = "<Container:Directory><rdf:Seq><rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"GainMap\""
                + " Item:Mime=\"image/jpeg\" Item:Length=\"4242\"/></rdf:li></rdf:Seq></Container:Directory>";
        String extended = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description xmlns:GDepth=\"http://ns.google.com/photos/1.0/depthmap/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " GDepth:Data=\"" + depth + "\"><dc:creator><rdf:Seq><rdf:li>Extended Creator</rdf:li></rdf:Seq></dc:creator>"
                + "</rdf:Description></rdf:RDF></x:xmpmeta>";
        String main = "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?><x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
                + "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description rdf:about=\"\""
                + " xmlns:photoshop=\"http://ns.adobe.com/photoshop/1.0/\" xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:exif=\"http://ns.adobe.com/exif/1.0/\""
                + " xmlns:Iptc4xmpExt=\"http://iptc.org/std/Iptc4xmpExt/2008-02-29/\" xmlns:xmpNote=\"http://ns.adobe.com/xmp/note/\""
                + " xmlns:mwg-rs=\"http://www.metadataworkinggroup.com/schemas/regions/\""
                + " xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\""
                + " photoshop:City=\"Xmpville\" exif:GPSLatitude='12,34.5N' hdrgm:Version=\"1.0\" xmpNote:HasExtendedXMP=\"" + md5(extended) + "\">"
                + "<dc:creator><rdf:Seq><rdf:li>Xmp Creator</rdf:li></rdf:Seq></dc:creator>"
                + "<Iptc4xmpExt:LocationShown><rdf:Bag><rdf:li Iptc4xmpExt:Sublocation=\"Xmp Quarter\"/></rdf:Bag></Iptc4xmpExt:LocationShown>"
                + "<mwg-rs:Name>Tagged Person</mwg-rs:Name><hdrgm:GainMapMax>2.3</hdrgm:GainMapMax>" + container
                + "</rdf:Description></rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>";
        byte[] long1 = extended.getBytes(StandardCharsets.UTF_8);
        int cut = extended.indexOf("Extended") + 4; // The name runs over two segments.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
        segment(out, 0xE1, "Exif\0\0".getBytes(StandardCharsets.US_ASCII), wordyTiff());
        segment(out, 0xE1, "http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII), main.getBytes(StandardCharsets.UTF_8));
        for (int[] piece : new int[][]{{0, cut}, {cut, long1.length}}) {
            segment(out, 0xE1, "http://ns.adobe.com/xmp/extension/\0".getBytes(StandardCharsets.US_ASCII), md5(extended).getBytes(StandardCharsets.US_ASCII),
                    ByteBuffer.allocate(8).putInt(long1.length).putInt(piece[0]).array(), Arrays.copyOfRange(long1, piece[0], piece[1]));
        }
        segment(out, 0xED, "Photoshop 3.0\0" .getBytes(StandardCharsets.US_ASCII), iptc("Iptcville", 90, "Iptc Quarter", 92, "Iptcland", 101, "Ivy Byline", 80));
        segment(out, 0xFE, "left by the camera app".getBytes(StandardCharsets.US_ASCII));
        out.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2});
        out.write(SCAN);
        byte[] photo = out.toByteArray();
        for (String each : told) assertTrue("the fixture has no " + each, contains(photo, each.equals("Extended Creator") ? "Creator" : each));
        assertTrue("the fixture's preview isn't readable", new ExifInterface(new ByteArrayInputStream(photo)).hasThumbnail());

        byte[] stripped = PhotoMetadata.strip(photo);

        assertEquals("the photo changed length", photo.length, stripped.length);
        for (String each : told) assertFalse(each + " is still in the bytes", contains(stripped, each));
        assertTrue("the picture itself changed", contains(stripped, new String(SCAN, StandardCharsets.US_ASCII)));
        ExifInterface after = new ExifInterface(new ByteArrayInputStream(stripped));
        assertFalse(after.hasThumbnail());
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90,
                after.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED));

        String text = new String(stripped, StandardCharsets.UTF_8);
        Document packet = parse(text.substring(text.indexOf("<x:xmpmeta"), text.indexOf("</x:xmpmeta>") + 12));
        Element described = (Element) packet.getElementsByTagNameNS("*", "Description").item(0);
        assertEquals("1.0", described.getAttribute("hdrgm:Version"));
        assertEquals("", described.getAttribute("photoshop:City").trim());
        assertEquals("2.3", packet.getElementsByTagNameNS("*", "GainMapMax").item(0).getTextContent());
        assertTrue("the gain map's entry changed", text.contains(container));
        // The long packet's two pieces still add up to the MD5 both packets name.
        String header = "http://ns.adobe.com/xmp/extension/\0";
        String raw = new String(stripped, StandardCharsets.ISO_8859_1);
        int first = raw.indexOf(header) + header.length(), second = raw.indexOf(header, first) + header.length();
        String joined = raw.substring(first + 40, first + 40 + cut) + raw.substring(second + 40, second + 40 + long1.length - cut);
        parse(joined);
        assertTrue("the depth map's data changed", joined.contains(depth));
        assertEquals(md5(joined), raw.substring(first, first + 32));
        assertEquals(md5(joined), raw.substring(second, second + 32));
        assertEquals(md5(joined), described.getAttribute("xmpNote:HasExtendedXMP"));
    }

    /** A packet that doesn't parse can't be trusted to name everything in it, so it goes blank. */
    @Test public void blanksAPacketItCantRead() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
        segment(out, 0xE1, "http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII),
                "<x:xmpmeta><a b=\"c\">Somewhere Specific<".getBytes(StandardCharsets.US_ASCII));
        out.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2});
        out.write(SCAN);
        byte[] stripped = PhotoMetadata.strip(out.toByteArray());
        assertFalse(contains(stripped, "Somewhere Specific"));
        assertTrue(contains(stripped, "http://ns.adobe.com/xap/1.0/") && contains(stripped, new String(SCAN, StandardCharsets.US_ASCII)));
    }

    /** A motion photo with an HDR picture, its clip and Samsung's block behind them, then one whose HDR picture stands apart. */
    @Test public void aMotionPhotoLosesItsClipAndKeepsItsHdrPicture() throws Exception {
        String gainMap = "Item:Semantic=\"GainMap\" Item:Mime=\"image/jpeg\" Item:Length=\"4242\"";
        String xmp = "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
                + "<rdf:Description xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\" xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\""
                + " xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\""
                + " hdrgm:Version=\"1.0\" GCamera:MotionPhoto=\"1\" GCamera:MotionPhotoVersion=\"1\" GCamera:MicroVideoOffset=\"9306\">"
                + "<GCamera:MicroVideo>1</GCamera:MicroVideo><Container:Directory><rdf:Seq>"
                + "<rdf:li><Container:Item " + gainMap + "/></rdf:li>"
                + "<rdf:li><Container:Item Item:Mime=\"video/mp4\" Item:Length=\"9306\" Item:Semantic=\"MotionPhoto\"/></rdf:li>"
                + "</rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>";
        byte[] hdr = picture("Exif\0\0".getBytes(StandardCharsets.US_ASCII), wordyTiff());
        // The clip's own bytes hold what looks like the start of a picture.
        byte[] clip = "\0\0\0\u0018ftypmp42 a clip with sound \u00FF\u00D8\u00FF\u00E1 MCC_Data 310 SEFT".getBytes(StandardCharsets.ISO_8859_1);
        byte[] main = picture("http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII), xmp.getBytes(StandardCharsets.UTF_8));

        byte[] stripped = PhotoMetadata.strip(joined(main, hdr, clip));

        assertEquals("the file doesn't end with its HDR picture", main.length + hdr.length, stripped.length);
        assertFalse("the HDR picture's own names are still there", contains(stripped, "Ada Artist"));
        assertArrayEquals("the HDR picture's data changed", Arrays.copyOfRange(hdr, hdr.length - SCAN.length - 2, hdr.length),
                Arrays.copyOfRange(stripped, stripped.length - SCAN.length - 2, stripped.length));
        String text = new String(stripped, StandardCharsets.UTF_8);
        Document packet = parse(text.substring(text.indexOf("<x:xmpmeta"), text.indexOf("</x:xmpmeta>") + 12));
        Element described = (Element) packet.getElementsByTagNameNS("*", "Description").item(0);
        assertEquals("0", described.getAttribute("GCamera:MotionPhoto"));
        assertEquals("0000", described.getAttribute("GCamera:MicroVideoOffset"));
        assertEquals("0", packet.getElementsByTagNameNS("*", "MicroVideo").item(0).getTextContent());
        assertEquals("0000", ((Element) packet.getElementsByTagNameNS("*", "Item").item(1)).getAttribute("Item:Length"));
        assertEquals("1.0", described.getAttribute("hdrgm:Version"));
        assertTrue("the gain map's entry changed", text.contains(gainMap));

        // Bytes that are neither a picture nor padding stand before the second picture, and only the file's list finds it.
        byte[] gap = "not a picture".getBytes(StandardCharsets.US_ASCII);
        int listBlock = 2 + 4 + 4; // The block's start in the file: past SOI, the segment's head and its name.
        ByteBuffer list = ByteBuffer.allocate(58);
        list.put(new byte[]{'M', 'M', 0, 42}).putInt(8).putShort((short) 1);
        entry(list, 0xB002, 7, 32, 26);
        list.putInt(0);
        int listed = 2 + 4 + 4 + list.capacity() + 4 + SCAN.length + 2 + gap.length - listBlock;
        list.putInt(0x20030000).putInt(0).putInt(0).putInt(0).putInt(0).putInt(hdr.length).putInt(listed).putInt(0);
        ByteArrayOutputStream apart = new ByteArrayOutputStream();
        apart.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
        segment(apart, 0xE2, "MPF\0".getBytes(StandardCharsets.US_ASCII), list.array());
        apart.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2});
        apart.write(SCAN);
        apart.write(new byte[]{(byte) 0xFF, (byte) 0xD9});
        byte[] spaced = PhotoMetadata.strip(joined(apart.toByteArray(), gap, hdr, clip));
        assertEquals("the listed picture is cut off", apart.size() + gap.length + hdr.length, spaced.length);
        assertFalse(contains(spaced, "ftyp"));
    }

    /** A whole JPEG with one APP1 segment. Its scan holds a stuffed FF and a restart, which don't end it. */
    private static byte[] picture(byte[]... app1) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0xFF, (byte) 0xD8});
        segment(out, 0xE1, app1);
        out.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2, 7, (byte) 0xFF, 0, 9, (byte) 0xFF, (byte) 0xD3});
        out.write(SCAN);
        out.write(new byte[]{(byte) 0xFF, (byte) 0xD9});
        return out.toByteArray();
    }

    private static byte[] joined(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part);
        return out.toByteArray();
    }

    @Test public void startsOffAndFollowsTheSwitchPauseAndAMissingHook() {
        assertFalse(Settings.STRIP_PHOTO_LOCATION.defaultValue);
        assertFalse(Settings.STRIP_PHOTO_LOCATION.rebootApp);
        assertFalse(PhotoMetadata.on());
        Settings.STRIP_PHOTO_LOCATION.save(true);
        assertTrue(PhotoMetadata.on());
        PauseForTests.pause(HushTumblrPause.Reason.SWITCH);
        assertFalse(PhotoMetadata.on());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse(PhotoMetadata.on()));
        PatchFamilyForTests.capabilities(EnumSet.noneOf(PatchFamily.Capability.class));
        assertFalse(PhotoMetadata.on());
    }

    private static boolean contains(byte[] haystack, String needle) {
        return new String(haystack, StandardCharsets.ISO_8859_1).contains(needle);
    }

    /**
     * A JPEG whose EXIF block, big-endian, has IFD0 (make, model, orientation 6 and pointers to the
     * EXIF and GPS directories), an EXIF directory with the time taken, a maker note and the body's
     * serial number, and a GPS directory with a latitude and longitude, then a scan the strip skips.
     */
    private static byte[] jpeg() {
        ByteBuffer tiff = ByteBuffer.allocate(296);
        tiff.put(new byte[]{'M', 'M', 0, 42}).putInt(8);
        // IFD0 at 8: five entries, data from 74.
        tiff.putShort((short) 5);
        entry(tiff, 0x010F, 2, 11, 74);
        entry(tiff, 0x0110, 2, 8, 85);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
        entry(tiff, 0x8769, 4, 1, 94);
        entry(tiff, 0x8825, 4, 1, 194);
        tiff.putInt(0);
        tiff.put("TestCam Co\0".getBytes(StandardCharsets.US_ASCII)).put("Probe 9\0".getBytes(StandardCharsets.US_ASCII));
        tiff.put((byte) 0);
        // The EXIF directory at 94: three entries, data from 136.
        tiff.putShort((short) 3);
        entry(tiff, 0x9003, 2, 20, 136);
        entry(tiff, 0x927C, 7, MAKER_NOTE.length(), 156);
        entry(tiff, 0xA431, 2, SERIAL.length() + 1, 180);
        tiff.putInt(0);
        tiff.put("2026:12:25 10:00:00\0".getBytes(StandardCharsets.US_ASCII));
        tiff.put(MAKER_NOTE.getBytes(StandardCharsets.US_ASCII));
        tiff.put((SERIAL + "\0").getBytes(StandardCharsets.US_ASCII)).put((byte) 0);
        // The GPS directory at 194: four entries, data from 248.
        tiff.putShort((short) 4);
        tiff.putShort((short) 1).putShort((short) 2).putInt(2).put(new byte[]{'N', 0, 0, 0});
        entry(tiff, 2, 5, 3, 248);
        tiff.putShort((short) 3).putShort((short) 2).putInt(2).put(new byte[]{'E', 0, 0, 0});
        entry(tiff, 4, 5, 3, 272);
        tiff.putInt(0);
        for (int value : new int[]{48, 51, 30, 2, 17, 40}) tiff.putInt(value).putInt(1);
        assertEquals(296, tiff.position());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(0xD8);
        int length = 2 + 6 + tiff.capacity();
        out.write(0xFF);
        out.write(0xE1);
        out.write(length >> 8);
        out.write(length);
        out.write(new byte[]{'E', 'x', 'i', 'f', 0, 0}, 0, 6);
        out.write(tiff.array(), 0, tiff.capacity());
        out.write(new byte[]{(byte) 0xFF, (byte) 0xDA, 0, 2}, 0, 4);
        out.write(SCAN, 0, SCAN.length);
        out.write(0xFF);
        out.write(0xD9);
        return out.toByteArray();
    }

    /** A little-endian EXIF block with rotation 6, five tags of words and a preview in a directory of its own. */
    private static byte[] wordyTiff() {
        String[] words = {"Di Description\0", "Ada Artist\0", "Cy Copyright\0"};
        int[] tags = {0x010E, 0x013B, 0x8298};
        ByteBuffer tiff = ByteBuffer.allocate(400).order(ByteOrder.LITTLE_ENDIAN);
        tiff.put(new byte[]{'I', 'I', 42, 0}).putInt(8);
        // IFD0 at 8: five entries, then the link to the preview's directory at 300. Its words start at 100.
        tiff.putShort((short) 5);
        int at = 100;
        entry(tiff, tags[0], 2, words[0].length(), at);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
        entry(tiff, tags[1], 2, words[1].length(), at + 20);
        entry(tiff, tags[2], 2, words[2].length(), at + 40);
        entry(tiff, 0x8769, 4, 1, 200);
        tiff.putInt(300);
        for (int k = 0; k < words.length; k++) ((ByteBuffer) tiff.position(at + 20 * k)).put(words[k].getBytes(StandardCharsets.US_ASCII));
        tiff.position(200);
        tiff.putShort((short) 2);
        entry(tiff, 0x9286, 7, 19, 240);
        entry(tiff, 0xA420, 2, 13, 264);
        tiff.putInt(0);
        ((ByteBuffer) tiff.position(240)).put("ASCII\0\0\0Uma Comment".getBytes(StandardCharsets.US_ASCII));
        ((ByteBuffer) tiff.position(264)).put("UNIQUE-ID-77\0".getBytes(StandardCharsets.US_ASCII));
        byte[] preview = "\u00FF\u00D8PREVIEW-JPEG-BYTES\u00FF\u00D9".getBytes(StandardCharsets.ISO_8859_1);
        tiff.position(300);
        tiff.putShort((short) 3);
        tiff.putShort((short) 0x0103).putShort((short) 3).putInt(1).putShort((short) 6).putShort((short) 0);
        entry(tiff, 0x0201, 4, 1, 350);
        entry(tiff, 0x0202, 4, 1, preview.length);
        tiff.putInt(0);
        ((ByteBuffer) tiff.position(350)).put(preview);
        return tiff.array();
    }

    /** A Photoshop IPTC resource holding each text under its dataset number. */
    private static byte[] iptc(Object... textAndNumber) throws IOException {
        ByteArrayOutputStream sets = new ByteArrayOutputStream();
        for (int k = 0; k < textAndNumber.length; k += 2) {
            byte[] text = ((String) textAndNumber[k]).getBytes(StandardCharsets.US_ASCII);
            sets.write(new byte[]{0x1C, 2, ((Integer) textAndNumber[k + 1]).byteValue(), 0, (byte) text.length});
            sets.write(text);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("8BIM\u0004\u0004\0\0".getBytes(StandardCharsets.ISO_8859_1));
        out.write(ByteBuffer.allocate(4).putInt(sets.size()).array());
        out.write(sets.toByteArray());
        return out.toByteArray();
    }

    private static void segment(ByteArrayOutputStream out, int marker, byte[]... parts) throws IOException {
        int length = 2;
        for (byte[] part : parts) length += part.length;
        out.write(new byte[]{(byte) 0xFF, (byte) marker, (byte) (length >> 8), (byte) length});
        for (byte[] part : parts) out.write(part);
    }

    private static String md5(String text) throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte each : MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8))) hex.append(String.format(Locale.ROOT, "%02X", each & 0xFF));
        return hex.toString();
    }

    private static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static void entry(ByteBuffer tiff, int tag, int type, int count, int offset) {
        tiff.putShort((short) tag).putShort((short) type).putInt(count).putInt(offset);
    }
}
