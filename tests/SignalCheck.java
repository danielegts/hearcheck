package com.danielegts.hearcheck;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class SignalCheck {
    public static void main(String[] args) {
        check(Signal.changeLevel(0, -60, 6) == -54, "salita");
        check(Signal.changeLevel(0, -54, -6) == -60, "discesa");
        check(Signal.changeLevel(0, -24, 6) == -18, "estensione a −18");
        check(Signal.changeLevel(0, -18, 6) == -12, "estensione a −12");
        check(Signal.changeLevel(0, -12, 6) == -6, "tetto esteso dei toni bassi");
        check(Signal.changeLevel(0, -6, 6) == -6, "tetto");
        check(Signal.toneVolume(7, 15, -18, false) == 7, "volume di base");
        check(Signal.toneVolume(7, 15, -12, false) == 8, "primo scatto Android");
        check(Signal.toneVolume(7, 15, -6, false) == 9, "secondo scatto Android");
        check(Signal.toneVolume(8, 15, -6, false) == 9, "limite Android");
        check(Signal.toneVolume(7, 15, -24, true) == 7, "riferimento senza aumento Android");
        check(Signal.changeLevel(0, -72, -6) == -72, "minimo");
        check(Signal.startingLevel(0) == -42 && Signal.startingLevel(Signal.LOW_COUNT) == -78,
                "livelli di partenza");
        check(Signal.changeLevel(Signal.LOW_COUNT, -90, -6) == -96, "minimo esteso");
        check(Signal.changeLevel(Signal.LOW_COUNT, -96, -6) == -102, "nuovi livelli sotto −96");
        check(Signal.changeLevel(Signal.LOW_COUNT, -114, -6) == -120, "nuovo minimo");
        check(Signal.changeLevel(Signal.LOW_COUNT, -120, -6) == -120, "limite inferiore");
        check(Signal.changeLevel(Signal.LOW_COUNT, -12, 6) == -12, "limite superiore");
        short[] quiet = Signal.render(Signal.LOW_COUNT, 0, -120);
        int peakQuiet = 0;
        for (int i = 0; i < quiet.length; i += 2) {
            check(quiet[i + 1] == 0, "canale opposto al minimo");
            peakQuiet = Math.max(peakQuiet, Math.abs(quiet[i]));
        }
        double quietDb = 20 * Math.log10(peakQuiet * Signal.playbackGain(-120) / 32767.0);
        check(Math.abs(quietDb + 120) < 0.12, "ampiezza nominale dopo il guadagno del lettore");
        double[] expected = {20, 25, 31.5, 40, 50, 63, 80, 100};
        int cases = 0;
        for (int i = 0; i < expected.length; i++) {
            for (int ear = 0; ear < 2; ear++) {
                for (int level = -72; level <= -6; level += 3) {
                    short[] pcm = Signal.render(i, ear, level);
                    check(pcm.length == 96000, "durata");
                    check(pcm[ear] == 0 && pcm[pcm.length - 2 + ear] == 0, "rampa");
                    int peak = 0;
                    int first = -1;
                    int last = -1;
                    int cycles = 0;
                    boolean wasPositive = false;
                    for (int frame = 0; frame < 48000; frame++) {
                        check(pcm[frame * 2 + 1 - ear] == 0, "canale opposto");
                        int sample = pcm[frame * 2 + ear];
                        peak = Math.max(Math.abs(sample), peak);
                        if (frame >= 2400 && frame < 45600 && sample > 0 && !wasPositive) {
                            if (first == -1) first = frame;
                            else cycles++;
                            last = frame;
                        }
                        wasPositive = sample > 0;
                    }
                    int expectedPeak = (int) Math.round(32767 * Math.pow(10, level / 20.0));
                    check(peak == expectedPeak && peak <= 16422, "limite di picco");
                    double measured = (double) cycles * 48000 / (last - first);
                    check(Math.abs(measured - expected[i]) < 0.03, "frequenza");
                    cases++;
                }
            }
        }
        int[] original = {125, 250, 500, 750, 1000, 1500, 2000, 3000,
                4000, 6000, 8000, 10000, 12000, 14000, 16000, 18000};
        check(Signal.HZ.length == expected.length + original.length, "numero di frequenze");
        for (int i = 0; i < expected.length; i++) {
            check(Signal.HZ[Signal.frequencyAt(i)] == expected[expected.length - 1 - i],
                    "ordine e identificatori preesistenti");
        }
        for (int i = 0; i < original.length; i++) {
            int position = Signal.LOW_COUNT + i;
            int frequency = Signal.frequencyAt(position);
            check(Signal.HZ[frequency] == original[i], "frequenze originali");
            check(Signal.limit(frequency) == -12, "tetto delle frequenze originali");
            for (int ear = 0; ear < 2; ear++) {
                short[] pcm = Signal.render(frequency, ear, Signal.limit(frequency));
                double matched = 0;
                for (int frame = 2400; frame < 45600; frame++) {
                    check(pcm[frame * 2 + 1 - ear] == 0, "canale opposto nella banda originale");
                    matched += pcm[frame * 2 + ear]
                            * Math.sin(2 * Math.PI * original[i] * frame / Signal.SAMPLE_RATE);
                }
                check(Math.abs(matched * 2 / 43200 - 8231) < 2, "ampiezza alla frequenza originale");
                cases++;
            }
        }
        for (int ear = 0; ear < 2; ear++) {
            short[] pcm = Signal.reference(ear, Signal.REFERENCE_LIMIT);
            ByteBuffer wav = ByteBuffer.wrap(Signal.wave(pcm)).order(ByteOrder.LITTLE_ENDIAN);
            check(wav.getInt(0) == 0x46464952 && wav.getInt(8) == 0x45564157, "RIFF/WAVE");
            check(wav.getShort(22) == 2 && wav.getInt(24) == 48000 && wav.getShort(34) == 16, "formato WAV");
            check(wav.getInt(40) == pcm.length * 2, "lunghezza dati WAV");
            for (int i = 0; i < pcm.length; i++) {
                check(wav.getShort(44 + 2 * i) == pcm[i], "campioni WAV");
            }
            ByteBuffer padded = ByteBuffer.wrap(Signal.playbackWave(pcm)).order(ByteOrder.LITTLE_ENDIAN);
            int lead = 2 * 5760;
            int tail = 2 * 5760;
            check(padded.getInt(40) == (lead + pcm.length + tail) * 2, "durata WAV riproduzione");
            for (int i = 0; i < lead + pcm.length + tail; i++) {
                boolean inTone = i >= lead && i < lead + pcm.length;
                check(padded.getShort(44 + 2 * i) == (inTone ? pcm[i - lead] : 0),
                        "tono e silenzio nel file di riproduzione");
            }
            int crossings = 0;
            int peak = 0;
            for (int frame = 1; frame < Signal.SAMPLE_RATE; frame++) {
                check(pcm[frame * 2 + 1 - ear] == 0, "canale del controllo");
                int sample = pcm[frame * 2 + ear];
                if (sample > 0 && pcm[(frame - 1) * 2 + ear] <= 0) crossings++;
                peak = Math.max(peak, Math.abs(sample));
            }
            check(crossings >= 438 && crossings <= 440 && peak == 2067, "controllo a 440 Hz");
        }
        try {
            Signal.reference(0, -18);
            throw new AssertionError("tetto del riferimento");
        } catch (IllegalArgumentException expectedException) {
            // The reference has its own, lower ceiling.
        }
        int selected = (1 << 0) | (1 << 7) | (1 << 16);
        check(Signal.nextEnabledPosition(0, selected, 0) == 0, "prima frequenza inclusa");
        check(Signal.nextEnabledPosition(1, selected, 1 << 7) == 7, "frequenze escluse saltate");
        check(Signal.nextEnabledPosition(8, selected, (1 << 7) | 1) == 16, "ripresa sulle frequenze alte");
        check(Signal.nextEnabledPosition(17, selected, selected) == Signal.HZ.length, "selezione completata");
        check(Signal.nextEnabledPosition(Signal.HZ.length, selected, (1 << 7) | 1) == 16,
                "riapertura dopo aver incluso una frequenza senza risposta");
        for (int frequency = 0; frequency < Signal.HZ.length; frequency++) {
            for (int ear = 0; ear < 2; ear++) {
                ByteBuffer pulse = ByteBuffer.wrap(Signal.pulseWave(frequency, ear)).order(ByteOrder.LITTLE_ENDIAN);
                int audibleFrames = 4320;
                int totalFrames = 9000;
                check(pulse.getInt(40) == 4 * totalFrames, "cadenza dei beep");
                int peak = 0;
                for (int frame = 0; frame < totalFrames; frame++) {
                    check(pulse.getShort(44 + 4 * frame + 2 * (1 - ear)) == 0, "mute canale opposto");
                    int sample = pulse.getShort(44 + 4 * frame + 2 * ear);
                    if (frame >= audibleFrames) check(sample == 0, "silenzio tra beep");
                    peak = Math.max(peak, Math.abs(sample));
                }
                check(peak > 7000 && peak <= 16422, "livello base del beep");
                double attenuation = 20 * Math.log10(Signal.loopGain(frequency, Signal.minimum(frequency)));
                check(Math.abs(attenuation + Signal.limit(frequency) - Signal.minimum(frequency)) < 0.001,
                        "guadagno in riproduzione");
            }
        }
        System.out.println("PASS: " + cases + " combinazioni e controllo a 440 Hz su entrambi i canali");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
