package com.danielegts.hearcheck;

import java.util.Map;

final class SessionMetrics {
    static final String DATE = "session_time";
    static final String DEVICE = "session_device";
    static final String STEP = "session_step";
    static final String SYMPTOMS = "session_symptoms";
    static final String THERAPY = "session_therapy";
    static final String CONDITIONS = "session_conditions";
    static final String LEGACY_HEADER = "frequenza_hz,orecchio,risposta,livello_dbfs,volume_media,"
            + "volume_media_max,calibrazione,volume_media_base,profilo_cuffie,prova";
    static final String EXTRA_HEADER = ",data_ora_iso8601,dispositivo_audio,passo_db,sintomi,terapia,condizioni";
    static final String[] BANDS = {"20–100 Hz", "125–500 Hz", "750–3000 Hz", "4000–18000 Hz"};

    static int number(Map<String, ?> data, String key, int fallback) {
        Object value = data.get(key);
        return value instanceof Integer ? (Integer) value : fallback;
    }

    static String text(Map<String, ?> data, String key) {
        Object value = data.get(key);
        return value instanceof String ? (String) value : "";
    }

    static Integer threshold(Map<String, ?> data, int trial) {
        String key = "trial_" + trial;
        int level = number(data, key, Integer.MAX_VALUE);
        if (level == Integer.MAX_VALUE || Boolean.TRUE.equals(data.get(key + "_audible_at_minimum"))) return null;
        return level;
    }

    static int band(double frequency) {
        if (frequency < 125) return 0;
        if (frequency <= 500) return 1;
        return frequency <= 3000 ? 2 : 3;
    }

    static int baseVolume(Map<String, ?> data, int trial) {
        String key = "trial_" + trial;
        return number(data, key + "_media_base", number(data, key + "_media", -1));
    }

    static String device(Map<String, ?> data, int trial) {
        String device = text(data, "trial_" + trial + "_device");
        return device.isEmpty() ? text(data, DEVICE) : device;
    }

    static String mismatch(Map<String, ?> first, Map<String, ?> second, int a, int b) {
        String keyA = "trial_" + a;
        String keyB = "trial_" + b;
        int volume = number(first, keyA + "_media", -1);
        int max = number(first, keyA + "_media_max", -1);
        int base = baseVolume(first, a);
        int protocol = number(first, STEP, 6);
        String device = device(first, a);
        if (protocol != number(second, STEP, 6)) return "passo diverso";
        if (base >= 0 && baseVolume(second, b) >= 0 && base != baseVolume(second, b)) return "volume diverso";
        if ((volume >= 0 && number(second, keyB + "_media", -1) >= 0
                && volume != number(second, keyB + "_media", -1))
                || (max >= 0 && number(second, keyB + "_media_max", -1) >= 0
                && max != number(second, keyB + "_media_max", -1))) return "volume diverso";
        String other = device(second, b);
        if ("Variabile".equals(device) || "Variabile".equals(other)) return "uscita variabile";
        if (!device.isEmpty() && !other.isEmpty() && !device.equals(other)) return "uscita diversa";
        if (volume <= 0 || max <= 0 || base <= 0 || device.isEmpty() || other.isEmpty()
                || number(second, keyB + "_media", -1) <= 0 || number(second, keyB + "_media_max", -1) <= 0) {
            return "configurazione non verificabile";
        }
        return "";
    }
}
