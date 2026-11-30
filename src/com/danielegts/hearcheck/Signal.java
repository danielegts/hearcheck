package com.danielegts.hearcheck;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class Signal {
    static final int LOW_COUNT = 8;
    static final double[] HZ = {
        20, 25, 31.5, 40, 50, 63, 80, 100,
        125, 250, 500, 750, 1000, 1500, 2000, 3000, 4000, 6000, 8000,
        10000, 12000, 14000, 16000, 18000
    };
    static final int ALL_FREQUENCIES = (1 << HZ.length) - 1;
    static final int SAMPLE_RATE = 48000;
    static final int QUIET = -72;
    static final int STANDARD_QUIET = -120;
    static final int LIMIT = -6;
    static final int STANDARD_LIMIT = -12;
    static final int REFERENCE_LIMIT = -24;
    static final int STEP = 3;
    static final int SIZE = 2 * SAMPLE_RATE;

    static int changeLevel(int frequency, int level, int delta) {
        return Math.max(minimum(frequency), Math.min(limit(frequency), level + delta));
    }

    static int minimum(int frequency) {
        return frequency < LOW_COUNT ? QUIET : STANDARD_QUIET;
    }

    static int startingLevel(int frequency) {
        return frequency < LOW_COUNT ? -42 : -78;
    }

    static int pcmLevel(int level) {
        return level < QUIET ? -54 : level;
    }

    static float playbackGain(int level) {
        return (float) Math.pow(10, (level - pcmLevel(level)) / 20.0);
    }

    static int frequencyAt(int position) {
        return position < LOW_COUNT ? LOW_COUNT - 1 - position : position;
    }

    static int nextEnabledPosition(int start, int enabled, int recorded) {
        int pending = enabled & ~recorded;
        for (int step = 0; step < HZ.length; step++) {
            int position = (start + step) % HZ.length;
            if ((pending & (1 << frequencyAt(position))) != 0) return position;
        }
        return HZ.length;
    }

    static int limit(int frequency) {
        return frequency < LOW_COUNT ? LIMIT : STANDARD_LIMIT;
    }

    static int volumeLimit(int maxVolume) {
        return maxVolume * 3 / 5;
    }

    static int toneVolume(int base, int maxVolume, int level, boolean reference) {
        int steps = 0;
        if (!reference && level >= STANDARD_LIMIT) {
            steps = level >= LIMIT ? 2 : 1;
        }
        return Math.min(volumeLimit(maxVolume), base + steps);
    }

    static short[] render(int frequency, int ear, int level) {
        if (level < minimum(frequency) || level > limit(frequency)) {
            throw new IllegalArgumentException("Livello fuori intervallo per la frequenza");
        }
        return renderHz(HZ[frequency], ear, pcmLevel(level));
    }

    static short[] reference(int ear, int level) {
        if (level > REFERENCE_LIMIT) {
            throw new IllegalArgumentException("Livello del riferimento fuori intervallo");
        }
        return renderHz(440.0, ear, level);
    }

    static byte[] pulseWave(int frequency, int ear) {
        int toneFrames = SAMPLE_RATE * 90 / 1000;
        int gapFrames = SAMPLE_RATE * 195 / 2000;
        short[] pulse = new short[2 * (toneFrames + gapFrames)];
        short[] tone = renderHz(HZ[frequency], ear, limit(frequency), toneFrames, SAMPLE_RATE / 100);
        System.arraycopy(tone, 0, pulse, 0, tone.length);
        return wave(pulse);
    }

    static float loopGain(int frequency, int level) {
        return (float) Math.pow(10, (level - limit(frequency)) / 20.0);
    }

    private static short[] renderHz(double frequency, int ear, int level) {
        return renderHz(frequency, ear, level, SAMPLE_RATE, SAMPLE_RATE / 20);
    }

    private static short[] renderHz(double frequency, int ear, int level, int frameCount, int fade) {
        if (ear < 0 || ear > 1 || level < QUIET || level > LIMIT) {
            throw new IllegalArgumentException("Canale o livello fuori intervallo");
        }
        short[] pcm = new short[2 * frameCount];
        double amplitude = 32767 * Math.pow(10, level / 20.0);
        double phaseStep = 2 * Math.PI * frequency / SAMPLE_RATE;
        for (int i = 0; i < frameCount; i++) {
            int edge = Math.min(i, frameCount - 1 - i);
            double envelope = edge >= fade ? 1 : (1 - Math.cos(Math.PI * edge / fade)) / 2;
            pcm[2 * i + ear] = (short) Math.round(amplitude * envelope * Math.sin(i * phaseStep));
        }
        return pcm;
    }

    static byte[] playbackWave(short[] tone) {
        int leadSamples = 2 * SAMPLE_RATE * 120 / 1000;
        int tailSamples = 2 * SAMPLE_RATE * 120 / 1000;
        short[] padded = new short[leadSamples + tone.length + tailSamples];
        System.arraycopy(tone, 0, padded, leadSamples, tone.length);
        return wave(padded);
    }

    static byte[] wave(short[] pcm) {
        int bytes = pcm.length * Short.BYTES;
        ByteBuffer buffer = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(0x46464952); // RIFF
        buffer.putInt(36 + bytes);
        buffer.putInt(0x45564157); // WAVE
        buffer.putInt(0x20746d66); // fmt
        buffer.putInt(16);
        buffer.putShort((short) 1); // PCM
        buffer.putShort((short) 2);
        buffer.putInt(SAMPLE_RATE);
        buffer.putInt(SAMPLE_RATE * 4);
        buffer.putShort((short) 4);
        buffer.putShort((short) 16);
        buffer.putInt(0x61746164); // data
        buffer.putInt(bytes);
        buffer.asShortBuffer().put(pcm);
        return buffer.array();
    }

    static String label(int frequency) {
        return frequency == 2 ? "31,5" : Integer.toString((int) HZ[frequency]);
    }
}
