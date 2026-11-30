package com.danielegts.hearcheck;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class TestArchive {
    private static final String ENTRY = "hearcheck.dat";
    private static final int MAGIC = 0x48435243; // HCRC
    private static final int VERSION = 2;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_FIELDS = Signal.HZ.length * 2 * 9 + 10;
    private static final Pattern POINT = Pattern.compile("trial_(0|[1-9][0-9]?)(.*)");

    static final class Profile {
        final String name;
        final List<Test> tests = new ArrayList<>();

        Profile(String name) {
            this.name = name;
        }
    }

    static final class Test {
        final boolean shown;
        final Map<String, Object> values = new LinkedHashMap<>();

        Test(boolean shown) {
            this.shown = shown;
        }
    }

    static void write(OutputStream destination, List<Profile> profiles) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(payload);
        data.writeInt(MAGIC);
        data.writeInt(VERSION);
        data.writeInt(profiles.size());
        for (Profile profile : profiles) {
            data.writeUTF(profile.name);
            data.writeInt(profile.tests.size());
            for (Test test : profile.tests) {
                data.writeBoolean(test.shown);
                data.writeInt(test.values.size());
                for (Map.Entry<String, Object> field : test.values.entrySet()) {
                    String key = field.getKey();
                    Object value = field.getValue();
                    if (!validField(key, value)) throw invalid();
                    data.writeUTF(key);
                    if (value instanceof Integer) {
                        data.writeByte(1);
                        data.writeInt((Integer) value);
                    } else if (value instanceof Boolean) {
                        data.writeByte(2);
                        data.writeBoolean((Boolean) value);
                    } else {
                        data.writeByte(3);
                        data.writeUTF((String) value);
                    }
                }
                if (payload.size() > MAX_BYTES) throw new IOException("Archivio troppo grande.");
            }
        }
        try (ZipOutputStream zip = new ZipOutputStream(destination)) {
            zip.putNextEntry(new ZipEntry(ENTRY));
            payload.writeTo(zip);
            zip.closeEntry();
        }
    }

    static List<Profile> read(InputStream source) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(source)) {
            ZipEntry entry = zip.getNextEntry();
            if (entry == null || entry.isDirectory() || !ENTRY.equals(entry.getName())) throw invalid();
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = zip.read(buffer)) != -1) {
                if (payload.size() + count > MAX_BYTES) throw new IOException("Archivio troppo grande.");
                payload.write(buffer, 0, count);
            }
            if (zip.getNextEntry() != null) throw invalid();
            return decode(payload.toByteArray());
        }
    }

    private static List<Profile> decode(byte[] payload) throws IOException {
        DataInputStream data = new DataInputStream(new ByteArrayInputStream(payload));
        if (data.readInt() != MAGIC) throw invalid();
        int version = data.readInt();
        if (version != 1 && version != VERSION) throw new IOException("Versione archivio non supportata.");
        int profiles = count(data, 1, payload.length / 9);
        List<Profile> result = new ArrayList<>();
        for (int i = 0; i < profiles; i++) {
            String name = data.readUTF();
            if (name.trim().isEmpty() || name.length() > 120) throw invalid();
            Profile profile = new Profile(name);
            int tests = count(data, 1, data.available() / 5);
            for (int j = 0; j < tests; j++) {
                Test test = new Test(data.readBoolean());
                int fields = count(data, 0, MAX_FIELDS);
                for (int k = 0; k < fields; k++) {
                    String key = data.readUTF();
                    int kind = data.readUnsignedByte();
                    Object value;
                    if (kind == 1) value = data.readInt();
                    else if (kind == 2) value = data.readBoolean();
                    else if (kind == 3 && version >= 2) value = data.readUTF();
                    else throw invalid();
                    if (!validField(key, value) || test.values.put(key, value) != null) throw invalid();
                }
                profile.tests.add(test);
            }
            result.add(profile);
        }
        if (data.read() != -1) throw invalid();
        return result;
    }

    private static int count(DataInputStream data, int min, int max) throws IOException {
        int count = data.readInt();
        if (count < min || count > max) throw invalid();
        return count;
    }

    private static boolean validField(String key, Object value) {
        if (key.equals(SessionMetrics.STEP)) return Integer.valueOf(2).equals(value) || Integer.valueOf(6).equals(value);
        if (key.equals(SessionMetrics.DATE)) return validText(value, 32) && SessionCsv.timestamp((String) value) > 0;
        if (key.equals(SessionMetrics.DEVICE)) return validText(value, 160);
        if (key.equals(SessionMetrics.SYMPTOMS) || key.equals(SessionMetrics.THERAPY)
                || key.equals(SessionMetrics.CONDITIONS)) return validText(value, 1000);
        if (key.equals("guided_ear")) return integerBetween(value, 0, 1);
        if (key.equals("guided_position")) return integerBetween(value, 0, 2 * Signal.LOW_COUNT);
        if (key.equals("guided_position_0") || key.equals("guided_position_1")) {
            return integerBetween(value, 0, Signal.HZ.length);
        }
        Matcher point = POINT.matcher(key);
        if (!point.matches() || Integer.parseInt(point.group(1)) >= Signal.HZ.length * 2) return false;
        switch (point.group(2)) {
            case "":
                return Integer.valueOf(Integer.MAX_VALUE).equals(value) || integerBetween(value, -120, 0);
            case "_limit":
                return integerBetween(value, -120, 0);
            case "_media":
            case "_media_base":
            case "_media_max":
                return integerBetween(value, 0, Integer.MAX_VALUE);
            case "_device":
                return validText(value, 160);
            case "_barely":
            case "_audible_at_minimum":
                return value instanceof Boolean;
            default:
                return false;
        }
    }

    private static boolean validText(Object value, int max) {
        return value instanceof String && ((String) value).length() <= max;
    }

    private static boolean integerBetween(Object value, int min, int max) {
        return value instanceof Integer && (Integer) value >= min && (Integer) value <= max;
    }

    private static IOException invalid() {
        return new IOException("Archivio HearCheck non valido.");
    }
}
