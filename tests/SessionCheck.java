package com.danielegts.hearcheck;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SessionCheck {
    public static void main(String[] args) throws Exception {
        String first = "31.5,sinistro,appena_udibile,-42,7,15,relativa_non_clinicamente_calibrata,7,\"Cuffie, cavo\",1";
        String second = "31.5,destro,nessuna_risposta_al_limite,-6,9,15,relativa_non_clinicamente_calibrata,7,\"Cuffie, cavo\",1";
        List<TestArchive.Profile> legacy = SessionCsv.read(new StringReader(
                "\ufeff" + SessionMetrics.LEGACY_HEADER + "\r\n" + first + "\r\n" + second));
        Map<String, Object> values = legacy.get(0).tests.get(0).values;
        require(SessionMetrics.threshold(values, 4) == -42, "legacy threshold");
        require(SessionMetrics.threshold(values, 5) == null, "no response");
        require(!values.containsKey(SessionMetrics.DATE), "legacy date stays absent");
        require(!values.containsKey(SessionMetrics.DEVICE), "legacy device stays absent");
        require(!SessionMetrics.mismatch(values, values, 4, 4).isEmpty(), "unknown configuration");

        String date = SessionCsv.date(1760000123456L);
        require(SessionCsv.timestamp(date) == 1760000123456L, "timestamp");
        String notes = "note con \"virgolette\", e\na capo";
        String extra = "," + date + ",Edifier,2," + SessionCsv.quote(notes) + ",terapia,condizioni";
        Map<String, Object> modern = SessionCsv.read(new StringReader(
                SessionMetrics.LEGACY_HEADER + SessionMetrics.EXTRA_HEADER + "\n" + first + extra)).get(0).tests.get(0).values;
        require(notes.equals(modern.get(SessionMetrics.SYMPTOMS)), "quoted multiline metadata");
        require(Integer.valueOf(2).equals(modern.get(SessionMetrics.STEP)), "resolution");
        require(SessionMetrics.mismatch(modern, modern, 4, 4).isEmpty(), "matching measurements");
        Map<String, Object> other = new LinkedHashMap<>(modern);
        other.put("trial_4_media_base", 8);
        require(SessionMetrics.mismatch(modern, other, 4, 4).equals("volume diverso"), "volume mismatch");
        other.put("trial_4_media_base", 7);
        other.put("trial_4_device", "Altro");
        require(SessionMetrics.mismatch(modern, other, 4, 4).equals("uscita diversa"), "device mismatch");
        other.put("trial_4_audible_at_minimum", true);
        require(SessionMetrics.threshold(other, 4) == null, "minimum is a bound");
        require(SessionMetrics.band(100) == 0 && SessionMetrics.band(500) == 1
                && SessionMetrics.band(3000) == 2 && SessionMetrics.band(18000) == 3, "bands");
        System.out.println("PASS: legacy CSV, session metadata, and comparison compatibility");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
