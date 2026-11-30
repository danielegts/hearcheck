package mobile.eaudiologia.low;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.text.InputFilter;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;


import java.util.ArrayList;

public final class LowActivity extends Activity {
    private static final int MISSING = Integer.MIN_VALUE;
    private static final int NO_RESPONSE = Integer.MAX_VALUE;
    private static final int REFERENCE_START = -42;
    private static final int PREVIOUS_LIMIT = -36;
    private static final int LEVEL_STEP = 6;
    private static final long IDLE_LIMIT_MS = 25000;
    private static final int FREQUENCY_COUNT = Signal.HZ.length;
    private static final String LEGACY_POSITION = "guided_position";
    private static final String SELECTED_EAR = "guided_ear";
    private static final int[] GRAPH_LEVELS = {-120, -96, -72, -48, -24, -6};
    private static final int[] EAR_COLOR = {0xff135795, 0xffa62f35};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private AudioManager audio;
    private SharedPreferences results;
    private SharedPreferences profiles;
    private int profileId;
    private int run;
    private Button runButton;
    private Button newRunButton;
    private Button profileButton;
    private RadioGroup earSelector;
    private LinearLayout root;
    private int position;
    private int ear;
    private AudioDeviceInfo routedDevice;
    private boolean playbackStarted;
    private int level;
    private int referenceLevel = REFERENCE_START;
    private TextView volumeLabel;
    private TextView routeLabel;
    private TextView trialLabel;
    private Button playButton;
    private static final String ENABLED_FREQUENCIES = "enabled_test_frequencies";
    private Button referenceButton;
    private TextView status;
    private Chart chart;
    private Button heard;
    private Button unheard;
    private Button barely;
    private Button heardAtMinimum;
    private int heardTrial = -1;
    private int playedLevel = Signal.QUIET;
    private boolean referenceTone;
    private int playedVolume;
    private int baseVolume;
    private int focusRequest;
    private long playbackDeadline;
    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        if (change <= 0) cancelTrial();
    };
    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (player == null || !checkRoute()) return;
            if (!checkPlaybackVolume()) return;
            if (SystemClock.uptimeMillis() >= playbackDeadline) {
                boolean timedOut = playbackStarted && !referenceTone;
                cancelTrial();
                status.setText(timedOut ? "Beep sospesi. Tocca «Avvia beep» per continuare."
                        : "Riproduzione incompleta. Ripeti la prova.");
                return;
            }
            handler.postDelayed(this, 50);
        }
    };

    private void finishTone() {
        if (!referenceTone) {
            playbackError("Sequenza interrotta. Tocca «Avvia beep» per continuare.");
            return;
        }
        if (routedDevice == null) routeLabel.setText("Android non ha indicato l’uscita audio.");
        closePlayer();
        String message = playedLevel < Signal.REFERENCE_LIMIT
                ? "Se era silenzioso, tocca di nuovo il controllo per alzare il tono di 6 dB."
                : "Se è ancora silenzioso, verifica l’uscita audio con un brano a volume basso.";
        status.setText("Controllo a " + playedLevel + " dBFS. " + message);
        referenceLevel = Math.min(Signal.REFERENCE_LIMIT, playedLevel + LEVEL_STEP);
        updateReferenceLabel();
    }

    private void enableAnswers() {
        heard.setEnabled(true);
        unheard.setEnabled(true);
        barely.setEnabled(true);
        boolean minimum = playedLevel == Signal.minimum(heardTrial / 2);
        heardAtMinimum.setVisibility(minimum ? View.VISIBLE : View.GONE);
        heardAtMinimum.setEnabled(minimum);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        profiles = getSharedPreferences("headphone_profiles_v1", MODE_PRIVATE);
        loadProfile(profiles.getInt("active_profile", 0));

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int side = dp(20);
        int top = android.os.Build.VERSION.SDK_INT >= 35 ? dp(44) : side;
        root.setPadding(side, top, side, top);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = label("Esame toni · 20–18.000 Hz");
        title.setTextSize(26);
        label("Usa un profilo per ogni cuffia e collegamento. I risultati sono relativi "
                + "a quella configurazione e non clinicamente calibrati.");
        profileButton = button(profileTitle(), this::showProfiles);
        button("Impostazioni", this::showFrequencySettings);
        runButton = button("", this::showRuns);
        newRunButton = button("Nuova prova", this::newRun);
        volumeLabel = label("");
        label("Orecchio per la prova e il controllo a 440 Hz");
        addEarSelector();
        routeLabel = label("Uscita audio rilevata quando parte il tono.");
        trialLabel = label("");
        trialLabel.setTextSize(20);
        playButton = button("Avvia beep", this::startOrPlay);
        status = label("");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout answers = new LinearLayout(this);
        root.addView(answers);
        unheard = answer(answers, "Non sento", () -> adjust(LEVEL_STEP));
        heard = answer(answers, "Sento", () -> adjust(-LEVEL_STEP));
        barely = button("Appena udibile", () -> {
            if (canAnswer()) save(false, false);
        });
        heardAtMinimum = button("Sento anche al minimo", () -> {
            if (canAnswer()) save(false, true);
        });
        button("Interrompi", this::stopTrial);
        referenceButton = button("", () -> play(true));
        updateReferenceLabel();
        chart = new Chart();
        root.addView(chart, new LinearLayout.LayoutParams(-1, dp(230)));
        label("Sinistro (cerchio blu) · destro (quadrato rosso) · × senza risposta al limite · ↑ udibile al minimo.");
        button("Condividi risultati CSV", this::share);
        cancelTrial();
        updateTrial();
        updateVolume();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setTextSize(16);
        view.setText(text);
        view.setPadding(0, dp(6), 0, dp(6));
        root.addView(view);
        return view;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        root.addView(button);
        return button;
    }

    private Button answer(LinearLayout row, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private String profileName(int id) {
        return id == 0 ? "Risultati precedenti · cuffia non annotata"
                : profiles.getString("profile_name_" + id, "Cuffie " + id);
    }

    private String profileTitle() {
        return profileId == 0 ? "Scegli le cuffie" : "Cuffie · " + profileName(profileId);
    }

    private void loadProfile(int id) {
        profileId = id;
        openRun(id == 0 ? 0 : profiles.getInt("active_run_" + id, 0));
    }

    private void openRun(int selectedRun) {
        run = selectedRun;
        String storage = profileId == 0 ? "relative_lf_v1" : "relative_lf_profile_" + profileId;
        if (run != 0) storage += "_run_" + run;
        results = getSharedPreferences(storage, MODE_PRIVATE);
        int previous = results.getInt(LEGACY_POSITION, 0);
        ear = results.getInt(SELECTED_EAR, previous >= Signal.LOW_COUNT ? 1 : 0);
        position = positionForEar();
        level = initialLevel();
    }

    private void switchProfile(int id) {
        if (id == profileId) return;
        stopTrial();
        loadProfile(id);
        profiles.edit().putInt("active_profile", id).apply();
        earSelector.check(earSelector.getChildAt(ear).getId());
        profileButton.setText(profileTitle());
        updateReferenceLabel();
        routeLabel.setText("Uscita audio rilevata quando parte il tono.");
        updateTrial();
        chart.invalidate();
    }

    private String deletedRunKey(int index) {
        return "deleted_run_" + profileId + "_" + index;
    }

    private void showRuns() {
        stopTrial();
        if (profileId == 0) {
            confirmDeleteRun();
            return;
        }
        int last = profiles.getInt("last_run_" + profileId, 0);
        ArrayList<Integer> indices = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (int index = 0; index <= last; index++) {
            if (profiles.getBoolean(deletedRunKey(index), false)) continue;
            indices.add(index);
            labels.add("Prova " + (index + 1));
        }
        new AlertDialog.Builder(this)
                .setTitle("Prove · " + profileName(profileId))
                .setSingleChoiceItems(labels.toArray(new String[0]), indices.indexOf(run), (dialog, which) -> {
                    dialog.dismiss();
                    int selected = indices.get(which);
                    profiles.edit().putInt("active_run_" + profileId, selected).apply();
                    openRun(selected);
                    earSelector.check(earSelector.getChildAt(ear).getId());
                    updateReferenceLabel();
                    updateTrial();
                    chart.invalidate();
                })
                .setNeutralButton("Elimina prova corrente…", (dialog, which) -> confirmDeleteRun())
                .setNegativeButton("Annulla", null)
                .show();
    }

    private void confirmDeleteRun() {
        new AlertDialog.Builder(this)
                .setTitle(profileId == 0 ? "Eliminare i risultati precedenti?" : "Eliminare la prova " + (run + 1) + "?")
                .setMessage("Verranno cancellati il grafico e le risposte di entrambi gli orecchi per questa prova.")
                .setPositiveButton("Elimina", (dialog, which) -> deleteRun())
                .setNegativeButton("Annulla", null)
                .show();
    }

    private void deleteRun() {
        stopTrial();
        if (profileId == 0) {
            boolean cleared = results.edit().clear().commit();
            openRun(0);
            earSelector.check(earSelector.getChildAt(ear).getId());
            updateReferenceLabel();
            updateTrial();
            chart.invalidate();
            status.setText(cleared ? "Risultati precedenti eliminati." : "Impossibile eliminare i risultati precedenti.");
            return;
        }
        int last = profiles.getInt("last_run_" + profileId, 0);
        int next = last;
        while (next >= 0 && (next == run || profiles.getBoolean(deletedRunKey(next), false))) --next;
        SharedPreferences.Editor edit = profiles.edit().putBoolean(deletedRunKey(run), true);
        if (next < 0) {
            next = last + 1;
            edit.putInt("last_run_" + profileId, next);
        }
        if (!edit.putInt("active_run_" + profileId, next).commit()) {
            status.setText("Impossibile eliminare la prova.");
            return;
        }
        boolean cleared = results.edit().clear().commit();
        openRun(next);
        earSelector.check(earSelector.getChildAt(ear).getId());
        updateReferenceLabel();
        updateTrial();
        chart.invalidate();
        status.setText(cleared ? "Prova eliminata." : "Prova rimossa dall’elenco. Android non ha confermato la cancellazione dei dati.");
    }

    private void newRun() {
        if (profileId == 0) return;
        stopTrial();
        int next = profiles.getInt("last_run_" + profileId, 0) + 1;
        if (!profiles.edit().putInt("last_run_" + profileId, next)
                .putInt("active_run_" + profileId, next).commit()) {
            status.setText("Impossibile iniziare una nuova prova.");
            return;
        }
        openRun(next);
        earSelector.check(earSelector.getChildAt(ear).getId());
        updateReferenceLabel();
        updateTrial();
        chart.invalidate();
        status.setText("Nuova prova. Riproduci il primo tono.");
    }

    private void showProfiles() {
        stopTrial();
        int count = profiles.getInt("profile_count", 0);
        String[] choices = new String[count + 2];
        for (int id = 0; id <= count; id++) choices[id] = profileName(id);
        choices[count + 1] = "Aggiungi cuffie…";
        new AlertDialog.Builder(this)
                .setTitle("Cuffie per questa prova")
                .setSingleChoiceItems(choices, profileId, (dialog, which) -> {
                    dialog.dismiss();
                    if (which > count) createProfile();
                    else switchProfile(which);
                })
                .setNegativeButton("Annulla", null)
                .show();
    }

    private void createProfile() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        input.setHint("Es. CMF Buds 2 Bluetooth");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Aggiungi cuffie")
                .setMessage("Usa un nome diverso per ciascuna coppia o tipo di collegamento.")
                .setView(input)
                .setNegativeButton("Annulla", null)
                .setPositiveButton("Salva", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError("Inserisci il nome delle cuffie.");
                return;
            }
            int id = profiles.getInt("profile_count", 0) + 1;
            for (int previous = 1; previous < id; previous++) {
                if (profileName(previous).equalsIgnoreCase(name)) {
                    input.setError("Esiste già un profilo con questo nome.");
                    return;
                }
            }
            if (!profiles.edit().putInt("profile_count", id).putString("profile_name_" + id, name).commit()) {
                input.setError("Impossibile salvare il profilo.");
                return;
            }
            switchProfile(id);
            dialog.dismiss();
        });
    }

    private void addEarSelector() {
        earSelector = new RadioGroup(this);
        RadioGroup group = earSelector;
        group.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton left = new RadioButton(this);
        left.setId(View.generateViewId());
        left.setText("Sinistro");
        group.addView(left);
        RadioButton right = new RadioButton(this);
        right.setId(View.generateViewId());
        right.setText("Destro");
        group.addView(right);
        root.addView(group);
        group.check(ear == 0 ? left.getId() : right.getId());
        group.setOnCheckedChangeListener((buttons, id) -> selectEar(id == right.getId() ? 1 : 0));
    }

    private void selectEar(int selectedEar) {
        if (selectedEar == ear) return;
        stopTrial();
        ear = selectedEar;
        results.edit().putInt(SELECTED_EAR, ear).apply();
        position = positionForEar();
        level = initialLevel();
        updateReferenceLabel();
        updateTrial();
        if (profileId != 0 && position < FREQUENCY_COUNT) {
            status.setText("Riproduci il tono dell’orecchio " + earLabel() + ".");
        }
    }

    private String earLabel() {
        return ear == 0 ? "sinistro" : "destro";
    }

    private String positionKey() {
        return "guided_position_" + ear;
    }

    private int positionForEar() {
        int previous = results.getInt(LEGACY_POSITION, 0) - ear * Signal.LOW_COUNT;
        int fallback = Math.max(0, Math.min(Signal.LOW_COUNT, previous));
        int saved = results.getInt(positionKey(), fallback);
        return Signal.nextEnabledPosition(saved, enabledFrequencies(), recordedFrequencies());
    }

    private int selectedTrial() {
        return Signal.frequencyAt(position) * 2 + ear;
    }

    private int enabledFrequencies() {
        return profiles.getInt(ENABLED_FREQUENCIES, Signal.ALL_FREQUENCIES);
    }

    private int recordedFrequencies() {
        int mask = 0;
        for (int i = 0; i < FREQUENCY_COUNT; i++) {
            if (results.contains(key(i * 2 + ear))) mask |= 1 << i;
        }
        return mask;
    }

    private void showFrequencySettings() {
        stopTrial();
        int saved = enabledFrequencies();
        String[] choices = new String[FREQUENCY_COUNT];
        boolean[] checked = new boolean[FREQUENCY_COUNT];
        for (int i = 0; i < choices.length; i++) {
            choices[i] = Signal.label(i) + " Hz";
            checked[i] = (saved & (1 << i)) != 0;
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Frequenze incluse nel test")
                .setMultiChoiceItems(choices, checked, (list, which, include) -> checked[which] = include)
                .setNegativeButton("Annulla", null)
                .setPositiveButton("Salva", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int mask = 0;
            for (int i = 0; i < checked.length; i++) {
                if (checked[i]) mask |= 1 << i;
            }
            if (mask == 0) {
                dialog.setTitle("Seleziona almeno una frequenza");
                return;
            }
            if (!profiles.edit().putInt(ENABLED_FREQUENCIES, mask).commit()) {
                dialog.setTitle("Impossibile salvare le impostazioni");
                return;
            }
            position = positionForEar();
            level = initialLevel();
            updateTrial();
            dialog.dismiss();
        });
    }

    private void updateTrial() {
        boolean complete = position == FREQUENCY_COUNT;
        playButton.setText(complete ? "Nuova prova completa" : "Avvia beep");
        runButton.setVisibility(profileId != 0 || hasSavedResults() ? View.VISIBLE : View.GONE);
        newRunButton.setVisibility(profileId == 0 || complete ? View.GONE : View.VISIBLE);
        runButton.setText(profileId == 0 ? "Elimina risultati precedenti…"
                : "Prova " + (run + 1) + " · Gestisci prove");

        if (profileId == 0) {
            playButton.setText("Aggiungi cuffie per iniziare");
            trialLabel.setText("Risultati precedenti · cuffia non annotata");
            status.setText("Scegli un profilo per registrare nuove risposte.");
            return;
        }
        if (complete) {
            trialLabel.setText("Orecchio " + earLabel() + " · prova completata");
            status.setText("Seleziona l’altro orecchio o consulta il grafico.");
            return;
        }
        int trial = selectedTrial();
        int enabled = enabledFrequencies();
        int done = Integer.bitCount(enabled & recordedFrequencies());
        trialLabel.setText((done + 1) + " di " + Integer.bitCount(enabled) + " · " + Signal.label(trial / 2)
                + " Hz · " + earLabel() + "\n" + level + " dBFS");
    }

    private boolean hasSavedResults() {
        for (int trial = 0; trial < FREQUENCY_COUNT * 2; trial++) {
            if (results.contains(key(trial))) return true;
        }
        return false;
    }

    private int initialLevel() {
        return position < FREQUENCY_COUNT ? Signal.startingLevel(selectedTrial() / 2) : Signal.QUIET;
    }

    private void startOrPlay() {
        if (profileId == 0) {
            createProfile();
        } else if (position < FREQUENCY_COUNT) {
            if (player == null || referenceTone) play(false);
            else stopTrial();
        } else {
            newRun();
        }
    }

    private void updateReferenceLabel() {
        referenceButton.setText("Controllo 440 Hz · " + earLabel() + " · " + referenceLevel + " dBFS");
    }

    private void stopTrial() {
        cancelTrial();
        referenceLevel = REFERENCE_START;
        updateReferenceLabel();
    }

    private boolean updateVolume() {
        int volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int limit = Signal.volumeLimit(maxVolume);
        String instruction;
        if (limit < 1) {
            instruction = "Questa uscita non offre un livello compatibile. Prova un’altra uscita stereo.";
        } else if (volume < 1) {
            instruction = "Alza il volume multimediale di uno scatto.";
        } else if (volume > limit) {
            instruction = "Abbassa il volume multimediale con i tasti del telefono fino a " + limit + ".";
        } else {
            instruction = "Pronto. Durante i toni più forti, l’app può salire fino a " + limit + ".";
        }
        volumeLabel.setText("Volume Android " + volume + "/" + maxVolume + "\n" + instruction);
        return volume >= 1 && volume <= limit;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        boolean adjustsVolume = key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN
                || key == KeyEvent.KEYCODE_VOLUME_MUTE;
        if (adjustsVolume && player != null) cancelTrial();
        boolean handled = super.dispatchKeyEvent(event);
        if (adjustsVolume) handler.post(this::updateVolume);
        return handled;
    }

    @Override protected void onResume() {
        super.onResume();
        updateVolume();
    }

    @SuppressWarnings("deprecation")
    private void play(boolean reference) {
        if (!reference && profileId == 0) return;
        cancelTrial();
        if (!updateVolume()) {
            status.setText("Regola il volume Android e riprova.");
            return;
        }
        int volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        focusRequest = audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        if (focusRequest != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status.setText("Uscita audio occupata.");
            return;
        }
        int trial = reference ? -1 : selectedTrial();
        int toneLevel = reference ? referenceLevel : level;
        try {
            referenceTone = reference;
            byte[] wav = reference ? Signal.playbackWave(Signal.reference(ear, toneLevel))
                    : Signal.pulseWave(trial / 2, ear);
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setDataSource(new WaveSource(wav));
            player.setLooping(!reference);
            player.setOnPreparedListener(this::startPreparedTone);
            player.setOnCompletionListener(completed -> {
                if (player == completed && checkRoute() && checkPlaybackVolume()) finishTone();
            });
            player.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) playbackError("Errore di riproduzione WAV (" + what + "/" + extra + ").");
                return true;
            });
            heardTrial = trial;
            playedLevel = toneLevel;
            baseVolume = volume;
            playedVolume = volume;
            status.setText("Preparazione del tono…");
            routeLabel.setText("Rilevamento dell’uscita audio…");
            playbackDeadline = SystemClock.uptimeMillis() + 5000;
            player.prepareAsync();
            handler.postDelayed(monitor, 50);
        } catch (RuntimeException exception) {
            playbackError("Impossibile preparare il tono WAV.");
        }
    }

    private static final class WaveSource extends MediaDataSource {
        private final byte[] wav;

        WaveSource(byte[] wav) {
            this.wav = wav;
        }

        @Override public int readAt(long position, byte[] buffer, int offset, int size) {
            if (size == 0) return 0;
            if (position < 0 || position >= wav.length) return -1;
            int count = Math.min(size, wav.length - (int) position);
            System.arraycopy(wav, (int) position, buffer, offset, count);
            return count;
        }

        @Override public long getSize() {
            return wav.length;
        }

        @Override public void close() {}
    }

    private void startPreparedTone(MediaPlayer ready) {
        if (player != ready || !checkPlaybackVolume()) return;
        try {
            if (!applyToneVolume()) return;
            ready.start();
            playbackStarted = true;
            playbackDeadline = SystemClock.uptimeMillis() + (referenceTone ? 5000 : IDLE_LIMIT_MS);
            if (referenceTone) {
                status.setText("Controllo a 440 Hz in corso…");
            } else {
                playButton.setText("Ferma beep");
                status.setText("Beep in corso · volume Android " + playedVolume);
                handler.postDelayed(() -> {
                    if (player == ready && playbackStarted) enableAnswers();
                }, 120);
            }
        } catch (IllegalStateException | SecurityException exception) {
            playbackError("Impossibile avviare il tono WAV.");
        }
    }

    private boolean applyToneVolume() {
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int target = Signal.toneVolume(baseVolume, max, playedLevel, referenceTone);
        if (target != playedVolume && !audio.isVolumeFixed()) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
            playedVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        }
        if (playedVolume < 1 || playedVolume > Signal.volumeLimit(max)) {
            playbackError("Volume Android fuori limite per questa uscita.");
            return false;
        }
        float gain = referenceTone ? Signal.playbackGain(playedLevel)
                : Signal.loopGain(heardTrial / 2, playedLevel);
        player.setVolume(ear == 0 ? gain : 0f, ear == 1 ? gain : 0f);
        return true;
    }

    private boolean checkPlaybackVolume() {
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == playedVolume) return true;
        playbackError("Prova interrotta: il volume multimediale è cambiato.");
        updateVolume();
        return false;
    }

    private void playbackError(String message) {
        cancelTrial();
        status.setText(message);
    }

    private boolean checkRoute() {
        if (!playbackStarted || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true;
        AudioDeviceInfo device = player.getRoutedDevice();
        if (device == null) return true;
        if (routedDevice != null) {
            if (device.getId() == routedDevice.getId()) return true;
            cancelTrial();
            routeLabel.setText("Uscita cambiata durante il tono.");
            status.setText("Ricollega o seleziona le cuffie e ripeti.");
            return false;
        }
        routedDevice = device;
        int channels = 0;
        for (int count : device.getChannelCounts()) channels = Math.max(channels, count);
        routeLabel.setText("Uscita Android · " + device.getProductName()
                + (channels == 0 ? " · canali non dichiarati" : " · fino a " + channels + " canali"));
        return true;
    }

    @SuppressWarnings("deprecation")
    private void closePlayer() {
        handler.removeCallbacks(monitor);
        routedDevice = null;
        playbackStarted = false;
        if (player != null) {
            MediaPlayer previous = player;
            player = null;
            previous.release();
            if (playedVolume != baseVolume
                    && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == playedVolume) {
                try {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, baseVolume, 0);
                } catch (SecurityException exception) {
                    Log.w("ToniBassi", "Android ha rifiutato il ripristino del volume", exception);
                    updateVolume();
                }
            }
        }
        if (focusRequest == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            audio.abandonAudioFocus(focus);
            focusRequest = 0;
        }
    }

    private void cancelTrial() {
        closePlayer();
        heardTrial = -1;
        referenceTone = false;
        if (heard != null) heard.setEnabled(false);
        if (unheard != null) unheard.setEnabled(false);
        if (barely != null) barely.setEnabled(false);
        if (heardAtMinimum != null) {
            heardAtMinimum.setEnabled(false);
            heardAtMinimum.setVisibility(View.GONE);
        }
        if (playButton != null && profileId != 0 && position < FREQUENCY_COUNT) {
            playButton.setText("Avvia beep");
        }
        if (status != null && position < FREQUENCY_COUNT) {
            status.setText(profileId == 0 ? "Scegli un profilo per registrare nuove risposte."
                    : "Avvia i beep, poi indica come li senti.");
        }
    }

    private String key(int trial) { return "trial_" + trial; }

    private boolean canAnswer() {
        if (player != null && playbackStarted && heardTrial >= 0 && heardTrial == selectedTrial()
                && playedLevel == level && playedVolume == audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
            return true;
        }
        cancelTrial();
        updateVolume();
        status.setText("Riproduci di nuovo il tono prima di rispondere.");
        return false;
    }

    private void adjust(int delta) {
        if (!canAnswer()) return;
        int frequency = selectedTrial() / 2;
        int limit = Signal.limit(frequency);
        int next = Signal.changeLevel(frequency, level, delta);
        if (level == limit && delta > 0) {
            save(true, false);
            return;
        }
        if (next == level) {
            status.setText("Livello minimo. Se il tono è ancora chiaro, premi «Sento anche al minimo».");
            return;
        }
        level = next;
        playedLevel = next;
        try {
            if (!applyToneVolume()) return;
            playbackDeadline = SystemClock.uptimeMillis() + IDLE_LIMIT_MS;
            updateTrial();
            playButton.setText("Ferma beep");
            enableAnswers();
            status.setText("Beep in corso · volume Android " + playedVolume);
        } catch (IllegalStateException | SecurityException exception) {
            playbackError("Impossibile regolare il volume del tono.");
        }
    }

    private int storedLevel(int trial, int result) {
        return result == NO_RESPONSE ? results.getInt(key(trial) + "_limit", PREVIOUS_LIMIT) : result;
    }

    private void save(boolean noResponse, boolean atMinimum) {
        int answered = recordedFrequencies() | (1 << (heardTrial / 2));
        int next = Signal.nextEnabledPosition(position + 1, enabledFrequencies(), answered);
        boolean saved = results.edit().putInt(key(heardTrial), noResponse ? NO_RESPONSE : playedLevel)
                .putBoolean(key(heardTrial) + "_barely", !noResponse && !atMinimum)
                .putBoolean(key(heardTrial) + "_audible_at_minimum", atMinimum)
                .putInt(key(heardTrial) + "_limit", Signal.limit(heardTrial / 2))
                .putInt(key(heardTrial) + "_media", playedVolume)
                .putInt(key(heardTrial) + "_media_base", baseVolume)
                .putInt(key(heardTrial) + "_media_max", audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                .putInt(positionKey(), next)
                .commit();
        cancelTrial();
        if (!saved) {
            status.setText("Errore di salvataggio. Ripeti il tono.");
            return;
        }
        position = next;
        level = initialLevel();
        chart.invalidate();
        updateTrial();
        if (position < FREQUENCY_COUNT) play(false);
    }

    private String csvProfileName() {
        String name = profileName(profileId);
        if (!name.isEmpty() && "=+-@".indexOf(name.charAt(0)) >= 0) name = "'" + name;
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    private void share() {
        StringBuilder csv = new StringBuilder("frequenza_hz,orecchio,risposta,livello_dbfs,volume_media,volume_media_max,calibrazione,volume_media_base,profilo_cuffie,prova\n");
        for (int trial = 0; trial < Signal.HZ.length * 2; trial++) {
            int result = results.getInt(key(trial), MISSING);
            if (result == MISSING) continue;
            csv.append(Signal.HZ[trial / 2]).append(trial % 2 == 0 ? ",sinistro," : ",destro,")
                    .append(result == NO_RESPONSE ? "nessuna_risposta_al_limite,"
                            : results.getBoolean(key(trial) + "_audible_at_minimum", false) ? "udibile_al_minimo,"
                            : results.getBoolean(key(trial) + "_barely", false) ? "appena_udibile," : "percepito,")
                    .append(storedLevel(trial, result)).append(',')
                    .append(results.getInt(key(trial) + "_media", 0)).append(',')
                    .append(results.getInt(key(trial) + "_media_max", 0))
                    .append(",relativa_non_clinicamente_calibrata,")
                    .append(results.getInt(key(trial) + "_media_base", results.getInt(key(trial) + "_media", 0)))
                    .append(',').append(csvProfileName()).append(',').append(run + 1).append('\n');
        }
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_TEXT, csv.toString());
        startActivity(Intent.createChooser(intent, "Condividi risultati"));
    }

    @Override protected void onPause() {
        stopTrial();
        super.onPause();
    }

    private final class Chart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Chart() {
            super(LowActivity.this);
            setContentDescription("Grafico per orecchio. I valori numerici sono disponibili nella condivisione CSV.");
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(0xfffafafa);
            float left = dp(39);
            float top = dp(33);
            float right = getWidth() - dp(18);
            float bottom = getHeight() - dp(30);
            paint.setTextSize(dp(11));
            paint.setStrokeWidth(dp(1));
            paint.setColor(0xff22313a);
            canvas.drawText("dBFS · volume Android nel CSV", dp(10), dp(16), paint);
            for (int level : GRAPH_LEVELS) {
                float y = row(level, top, bottom);
                paint.setColor(0xffcdd5db);
                canvas.drawLine(left, y, right, y, paint);
                paint.setColor(0xff22313a);
                canvas.drawText(Integer.toString(level), dp(8), y + dp(4), paint);
            }
            float lastLabelRight = 0;
            for (int i = 0; i < Signal.HZ.length; i++) {
                float x = left + (right - left)
                        * (float) (Math.log(Signal.HZ[i] / 20) / Math.log(Signal.HZ[Signal.HZ.length - 1] / 20));
                String label = Signal.HZ[i] >= 1000 ? Signal.label(i).replaceFirst("000$", "k") : Signal.label(i);
                float labelWidth = paint.measureText(label);
                float labelLeft = x - labelWidth / 2;
                if (labelLeft >= lastLabelRight + dp(5)) {
                    paint.setColor(0xff22313a);
                    canvas.drawText(label, labelLeft, bottom + dp(20), paint);
                    lastLabelRight = labelLeft + labelWidth;
                }
                for (int channel = 0; channel < 2; channel++) {
                    int value = results.getInt(key(i * 2 + channel), MISSING);
                    if (value == MISSING) continue;
                    float markerX = x + (channel == 0 ? -dp(4) : dp(4));
                    float y = row(storedLevel(i * 2 + channel, value), top, bottom);
                    float r = dp(3);
                    paint.setColor(EAR_COLOR[channel]);
                    if (value == NO_RESPONSE) {
                        canvas.drawLine(markerX - r, y - r, markerX + r, y + r, paint);
                        canvas.drawLine(markerX - r, y + r, markerX + r, y - r, paint);
                    } else if (results.getBoolean(key(i * 2 + channel) + "_audible_at_minimum", false)) {
                        canvas.drawLine(markerX - r, y + r, markerX, y - r, paint);
                        canvas.drawLine(markerX, y - r, markerX + r, y + r, paint);
                    } else if (channel == 0) {
                        canvas.drawCircle(markerX, y, r, paint);
                    } else {
                        canvas.drawRect(markerX - r, y - r, markerX + r, y + r, paint);
                    }
                }
            }
        }

        private float row(int level, float top, float bottom) {
            return top + (bottom - top) * (level - Signal.STANDARD_QUIET) / (Signal.LIMIT - Signal.STANDARD_QUIET);
        }
    }
}
