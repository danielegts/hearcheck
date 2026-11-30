package com.danielegts.hearcheck;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

final class SessionCsv {
    private static final int MAX_CHARS = 4 * 1024 * 1024;

    static String date(long time) {
        return iso().format(new Date(time));
    }

    static long timestamp(String value) {
        ParsePosition position = new ParsePosition(0);
        Date date = iso().parse(value, position);
        return date != null && position.getIndex() == value.length() ? date.getTime() : 0;
    }

    private static SimpleDateFormat iso() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        format.setLenient(false);
        return format;
    }

    static String quote(String value) {
        if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) value = "'" + value;
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static List<TestArchive.Profile> read(Reader source) throws IOException {
        Reader input = new BufferedReader(source);
        List<List<String>> table = rows(input);
        if (table.size() < 2) throw invalid();
        List<String> header = table.get(0);
        String[] expected = SessionMetrics.LEGACY_HEADER.split(",");
        if (header.size() < expected.length) throw invalid();
        for (int i = 0; i < expected.length; i++) {
            if (!expected[i].equals(header.get(i))) throw invalid();
        }
        Map<String, TestArchive.Profile> profiles = new LinkedHashMap<>();
        Map<String, Map<String, TestArchive.Test>> runs = new LinkedHashMap<>();
        for (int row = 1; row < table.size(); row++) {
            List<String> fields = table.get(row);
            if (fields.size() != header.size()) throw invalid();
            String name = fields.get(8);
            if (name.trim().isEmpty() || name.length() > 120) throw invalid();
            String run = fields.get(9);
            integer(run, 1, Integer.MAX_VALUE);
            TestArchive.Profile profile = profiles.get(name);
            if (profile == null) {
                profile = new TestArchive.Profile(name);
                profiles.put(name, profile);
                runs.put(name, new LinkedHashMap<>());
            }
            Map<String, TestArchive.Test> tests = runs.get(name);
            TestArchive.Test test = tests.get(run);
            if (test == null) {
                test = new TestArchive.Test(false);
                tests.put(run, test);
                profile.tests.add(test);
            }
            readPoint(header, fields, test.values);
        }
        return new ArrayList<>(profiles.values());
    }

    private static void readPoint(List<String> header, List<String> row, Map<String, Object> values) throws IOException {
        int frequency = frequency(row.get(0));
        String ear = row.get(1);
        if (!ear.equals("sinistro") && !ear.equals("destro")) throw invalid();
        String key = "trial_" + (2 * frequency + (ear.equals("sinistro") ? 0 : 1));
        if (values.containsKey(key)) throw invalid();
        int level = integer(row.get(3), -120, 0);
        String response = row.get(2);
        if (response.equals("nessuna_risposta_al_limite")) {
            values.put(key, Integer.MAX_VALUE);
            values.put(key + "_limit", level);
        } else if (response.equals("percepito") || response.equals("appena_udibile") || response.equals("udibile_al_minimo")) {
            values.put(key, level);
            values.put(key + "_barely", response.equals("appena_udibile"));
            values.put(key + "_audible_at_minimum", response.equals("udibile_al_minimo"));
        } else {
            throw invalid();
        }
        values.put(key + "_media", integer(row.get(4), 0, Integer.MAX_VALUE));
        values.put(key + "_media_max", integer(row.get(5), 0, Integer.MAX_VALUE));
        values.put(key + "_media_base", integer(row.get(7), 0, Integer.MAX_VALUE));
        String date = field(header, row, "data_ora_iso8601");
        if (!date.isEmpty() && timestamp(date) <= 0) throw invalid();
        metadata(values, SessionMetrics.DATE, date, 32);
        String device = field(header, row, "dispositivo_audio");
        metadata(values, key + "_device", device, 160);
        String step = field(header, row, "passo_db");
        if (!step.isEmpty()) {
            int resolution = integer(step, 2, 6);
            if (resolution != 2 && resolution != 6) throw invalid();
            if (values.containsKey(SessionMetrics.STEP) && !Integer.valueOf(resolution).equals(values.get(SessionMetrics.STEP))) throw invalid();
            values.put(SessionMetrics.STEP, resolution);
        }
        metadata(values, SessionMetrics.SYMPTOMS, field(header, row, "sintomi"), 1000);
        metadata(values, SessionMetrics.THERAPY, field(header, row, "terapia"), 1000);
        metadata(values, SessionMetrics.CONDITIONS, field(header, row, "condizioni"), 1000);
    }

    private static void metadata(Map<String, Object> values, String key, String value, int max) throws IOException {
        if (value.isEmpty()) return;
        if (value.length() > max || (values.containsKey(key) && !value.equals(values.get(key)))) throw invalid();
        values.put(key, value);
    }

    private static String field(List<String> header, List<String> row, String name) {
        int index = header.indexOf(name);
        return index < 0 ? "" : row.get(index);
    }

    private static int integer(String field, int min, int max) throws IOException {
        try {
            int value = Integer.parseInt(field);
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {}
        throw invalid();
    }

    private static int frequency(String field) throws IOException {
        try {
            double hz = Double.parseDouble(field);
            for (int i = 0; i < Signal.HZ.length; i++) if (Signal.HZ[i] == hz) return i;
        } catch (NumberFormatException ignored) {}
        throw invalid();
    }

    private static List<List<String>> rows(Reader input) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        boolean skipLf = false;
        int read;
        int total = 0;
        while ((read = input.read()) != -1) {
            if (++total > MAX_CHARS) throw invalid();
            char c = (char) read;
            if (total == 1 && c == '\ufeff') continue;
            if (skipLf) {
                skipLf = false;
                if (c == '\n') continue;
            }
            if (quoted) {
                if (c == '"') { quoted = false; closed = true; }
                else field.append(c);
                continue;
            }
            if (c == '"') {
                if (closed) { field.append('"'); closed = false; quoted = true; }
                else if (field.length() == 0) quoted = true;
                else throw invalid();
            } else if (c == ',' || c == '\r' || c == '\n') {
                row.add(field.toString());
                field.setLength(0);
                closed = false;
                if (c != ',') {
                    if (row.size() > 1 || !row.get(0).isEmpty()) rows.add(row);
                    row = new ArrayList<>();
                    skipLf = c == '\r';
                }
            } else if (closed) {
                throw invalid();
            } else {
                field.append(c);
            }
        }
        if (quoted) throw invalid();
        if (!row.isEmpty() || field.length() > 0 || closed) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    private static IOException invalid() {
        return new IOException("CSV HearCheck non valido.");
    }
}
