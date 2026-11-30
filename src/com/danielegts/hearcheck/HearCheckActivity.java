package com.danielegts.hearcheck;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;


import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class HearCheckActivity extends Activity {
    private static final int EXPORT_ZIP = 31;
    private static final int IMPORT_ZIP = 32;
    private static final int IMPORT_CSV = 33;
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
    private static final int[] HISTORY_COLORS = {
            0xff286548, 0xff71368f, 0xff9b5100, 0xff007379, 0xff665200, 0xff5b526e
    };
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
    private TextView chartLegend;
    private TextView baselineWarning;
    private Button protocolButton;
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
        protocolButton = button("", this::selectProtocol);
        button("Storico e confronti", this::showHistory);
        runButton = button("", this::showRuns);
        newRunButton = button("Nuova prova", this::newRun);
        volumeLabel = label("");
        label("Orecchio per la prova e il controllo a 440 Hz");
        addEarSelector();
        routeLabel = label("Uscita audio rilevata quando parte il tono.");
        baselineWarning = label("");
        baselineWarning.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        trialLabel = label("");
        trialLabel.setTextSize(20);
        playButton = button("Avvia beep", this::startOrPlay);
        status = label("");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout answers = new LinearLayout(this);
        root.addView(answers);
        unheard = answer(answers, "Non sento", () -> adjust(protocolStep()));
        heard = answer(answers, "Sento", () -> adjust(-protocolStep()));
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
        label("Sinistro: cerchio e linea continua. Destro: quadrato e linea tratteggiata. "
                + "× senza risposta al limite. ↑ udibile al minimo.");
        chartLegend = label("");
        refreshChart();
        button("Condividi risultati CSV", this::share);
        LinearLayout archives = new LinearLayout(this);
        root.addView(archives);
        answer(archives, "Esporta ZIP", () -> pickArchive(EXPORT_ZIP));
        answer(archives, "Importa ZIP", () -> pickArchive(IMPORT_ZIP));
        button("Importa CSV", () -> pickArchive(IMPORT_CSV));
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
        results = runResults(selectedRun);
        int previous = results.getInt(LEGACY_POSITION, 0);
        ear = results.getInt(SELECTED_EAR, previous >= Signal.LOW_COUNT ? 1 : 0);
        position = positionForEar();
        level = initialLevel();
    }

    private SharedPreferences runResults(int index) {
        return runResults(profileId, index);
    }

    private SharedPreferences runResults(int profile, int index) {
        String storage = profile == 0 ? "relative_lf_v1" : "relative_lf_profile_" + profile;
        if (index != 0) storage += "_run_" + index;
        return getSharedPreferences(storage, MODE_PRIVATE);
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
        refreshChart();
    }

    private String deletedRunKey(int index) {
        return "deleted_run_" + profileId + "_" + index;
    }

    private String shownRunKey(int index) {
        return "shown_run_" + profileId + "_" + index;
    }

    private int historyColor(int index) {
        return HISTORY_COLORS[index % HISTORY_COLORS.length];
    }

    private ArrayList<Integer> availableRuns() {
        return availableRuns(profileId);
    }

    private ArrayList<Integer> availableRuns(int profile) {
        ArrayList<Integer> indices = new ArrayList<>();
        int last = profiles.getInt("last_run_" + profile, 0);
        for (int index = 0; index <= last; index++) {
            if (!profiles.getBoolean("deleted_run_" + profile + "_" + index, false)) indices.add(index);
        }
        return indices;
    }

    private void showRuns() {
        stopTrial();
        if (profileId == 0) {
            confirmDeleteRun(0);
            return;
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(4), dp(16), dp(4));
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Prove e grafico")
                .setView(scroll)
                .setPositiveButton("Chiudi", null)
                .create();
        for (int index : availableRuns()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            list.addView(row);
            boolean current = index == run;
            CheckBox show = new CheckBox(this);
            String date = runResults(index).getString(SessionMetrics.DATE, "");
            show.setText("Prova " + (index + 1) + (current ? " · aperta" : " · mostra nel grafico")
                    + (date.isEmpty() ? "" : " · " + date.substring(0, 10)));
            show.setChecked(current || profiles.getBoolean(shownRunKey(index), false));
            show.setEnabled(!current);
            if (!current) {
                show.setTextColor(historyColor(index));
                show.setOnCheckedChangeListener((button, checked) -> {
                    profiles.edit().putBoolean(shownRunKey(index), checked).apply();
                    refreshChart();
                });
            }
            row.addView(show);
            LinearLayout actions = new LinearLayout(this);
            row.addView(actions);
            if (!current) answer(actions, "Apri", () -> {
                dialog.dismiss();
                profiles.edit().putInt("active_run_" + profileId, index).apply();
                displayRun(index);
            });
            answer(actions, "Elimina", () -> {
                dialog.dismiss();
                confirmDeleteRun(index);
            });
        }
        dialog.show();
    }

    private void confirmDeleteRun(int index) {
        new AlertDialog.Builder(this)
                .setTitle(profileId == 0 ? "Eliminare i risultati precedenti?" : "Eliminare la prova " + (index + 1) + "?")
                .setMessage("Verranno cancellati il grafico e le risposte di entrambi gli orecchi per questa prova.")
                .setPositiveButton("Elimina", (dialog, which) -> deleteRun(index))
                .setNegativeButton("Annulla", null)
                .show();
    }

    private void deleteRun(int index) {
        stopTrial();
        if (profileId == 0) {
            boolean cleared = results.edit().clear().commit();
            displayRun(0);
            status.setText(cleared ? "Risultati precedenti eliminati." : "Impossibile eliminare i risultati precedenti.");
            return;
        }
        SharedPreferences.Editor edit = profiles.edit().putBoolean(deletedRunKey(index), true)
                .remove(shownRunKey(index));
        int next = run;
        if (index == run) {
            ArrayList<Integer> remaining = availableRuns();
            remaining.remove(Integer.valueOf(index));
            if (remaining.isEmpty()) {
                next = profiles.getInt("last_run_" + profileId, 0) + 1;
                edit.putInt("last_run_" + profileId, next);
            } else {
                next = remaining.get(remaining.size() - 1);
            }
            edit.putInt("active_run_" + profileId, next);
        }
        if (!edit.commit()) {
            status.setText("Impossibile eliminare la prova.");
            return;
        }
        boolean cleared = runResults(index).edit().clear().commit();
        if (index == run) displayRun(next);
        else refreshChart();
        status.setText(cleared ? "Prova eliminata." : "Prova rimossa dall’elenco. Android non ha confermato la cancellazione dei dati.");
    }

    private void displayRun(int index) {
        openRun(index);
        earSelector.check(earSelector.getChildAt(ear).getId());
        updateReferenceLabel();
        updateTrial();
        refreshChart();
    }

    private void refreshChart() {
        ArrayList<Integer> overlays = new ArrayList<>();
        SpannableStringBuilder legend = new SpannableStringBuilder();
        if (profileId != 0) {
            legend.append("Prova aperta ").append(Integer.toString(run + 1)).append(" · blu e rosso");
            for (int index : availableRuns()) {
                if (index == run || !profiles.getBoolean(shownRunKey(index), false)) continue;
                overlays.add(index);
                legend.append("   ");
                int start = legend.length();
                legend.append("● Prova ").append(Integer.toString(index + 1));
                legend.setSpan(new ForegroundColorSpan(historyColor(index)), start, legend.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        chartLegend.setText(legend);
        chartLegend.setVisibility(legend.length() > 0 ? View.VISIBLE : View.GONE);
        chart.overlays = overlays;
        chart.invalidate();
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
        displayRun(next);
        results.edit().putString(SessionMetrics.DATE, SessionCsv.date(System.currentTimeMillis())).apply();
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
        protocolButton.setText("Protocollo · " + protocolStep() + " dB");
        protocolButton.setEnabled(profileId != 0);
        updateBaselineWarning(playbackStarted ? routedDevice : null);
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
        if (adjustsVolume) handler.post(() -> {
            updateVolume();
            updateBaselineWarning(null);
        });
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
            if (!reference) updateBaselineWarning(null);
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
        if (!referenceTone) updateBaselineWarning(device);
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
                    Log.w("HearCheck", "Android ha rifiutato il ripristino del volume", exception);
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

    private int storedLevel(SharedPreferences points, int trial, int result) {
        return result == NO_RESPONSE ? points.getInt(key(trial) + "_limit", PREVIOUS_LIMIT) : result;
    }

    private void save(boolean noResponse, boolean atMinimum) {
        int answered = recordedFrequencies() | (1 << (heardTrial / 2));
        int next = Signal.nextEnabledPosition(position + 1, enabledFrequencies(), answered);
        SharedPreferences.Editor save = results.edit();
        if (!hasSavedResults() && !results.contains(SessionMetrics.DATE)) {
            save.putString(SessionMetrics.DATE, SessionCsv.date(System.currentTimeMillis()));
        }
        if (routedDevice != null) {
            String device = audioIdentity(routedDevice);
            save.putString(key(heardTrial) + "_device", device);
        } else {
            save.remove(key(heardTrial) + "_device");
        }
        boolean saved = save.putInt(key(heardTrial), noResponse ? NO_RESPONSE : playedLevel)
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
        refreshChart();
        updateTrial();
        if (position < FREQUENCY_COUNT) play(false);
    }

    private String csvProfileName() {
        String name = profileName(profileId);
        if (!name.isEmpty() && "=+-@".indexOf(name.charAt(0)) >= 0) name = "'" + name;
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    private void share() {
        StringBuilder csv = new StringBuilder(SessionMetrics.LEGACY_HEADER)
                .append(SessionMetrics.EXTRA_HEADER).append('\n');
        Map<String, ?> metadata = results.getAll();
        for (int trial = 0; trial < Signal.HZ.length * 2; trial++) {
            int result = results.getInt(key(trial), MISSING);
            if (result == MISSING) continue;
            csv.append(Signal.HZ[trial / 2]).append(trial % 2 == 0 ? ",sinistro," : ",destro,")
                    .append(result == NO_RESPONSE ? "nessuna_risposta_al_limite,"
                            : results.getBoolean(key(trial) + "_audible_at_minimum", false) ? "udibile_al_minimo,"
                            : results.getBoolean(key(trial) + "_barely", false) ? "appena_udibile," : "percepito,")
                    .append(storedLevel(results, trial, result)).append(',')
                    .append(results.getInt(key(trial) + "_media", 0)).append(',')
                    .append(results.getInt(key(trial) + "_media_max", 0))
                    .append(",relativa_non_clinicamente_calibrata,")
                    .append(results.getInt(key(trial) + "_media_base", results.getInt(key(trial) + "_media", 0)))
                    .append(',').append(csvProfileName()).append(',').append(run + 1)
                    .append(',').append(SessionCsv.quote(SessionMetrics.text(metadata, SessionMetrics.DATE)))
                    .append(',').append(SessionCsv.quote(SessionMetrics.device(metadata, trial)))
                    .append(',').append(protocolStep())
                    .append(',').append(SessionCsv.quote(SessionMetrics.text(metadata, SessionMetrics.SYMPTOMS)))
                    .append(',').append(SessionCsv.quote(SessionMetrics.text(metadata, SessionMetrics.THERAPY)))
                    .append(',').append(SessionCsv.quote(SessionMetrics.text(metadata, SessionMetrics.CONDITIONS)))
                    .append('\n');
        }
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_TEXT, csv.toString());
        startActivity(Intent.createChooser(intent, "Condividi risultati"));
    }

    private int protocolStep() {
        return results.getInt(SessionMetrics.STEP, LEVEL_STEP);
    }

    private void selectProtocol() {
        stopTrial();
        if (hasSavedResults()) {
            new AlertDialog.Builder(this).setTitle("Protocollo della sessione")
                    .setMessage("Questa prova usa il passo di " + protocolStep() + " dB. Crea una nuova prova per cambiarlo.")
                    .setPositiveButton("Chiudi", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Passo della prova")
                .setSingleChoiceItems(new String[]{"Compatibile 1.16 · 6 dB", "Risoluzione fine · 2 dB"},
                        protocolStep() == 2 ? 1 : 0, (dialog, which) -> {
                            results.edit().putInt(SessionMetrics.STEP, which == 0 ? 6 : 2).apply();
                            dialog.dismiss();
                            updateTrial();
                        })
                .setNegativeButton("Annulla", null).show();
    }

    private SessionReview.Record session(int profile, int index) {
        return new SessionReview.Record(profile, index, profileName(profile), runResults(profile, index).getAll());
    }

    private List<SessionReview.Record> sessions() {
        List<SessionReview.Record> entries = new ArrayList<>();
        for (int profile = 0; profile <= profiles.getInt("profile_count", 0); profile++) {
            for (int index : availableRuns(profile)) {
                SessionReview.Record record = session(profile, index);
                for (int trial = 0; trial < FREQUENCY_COUNT * 2; trial++) {
                    if (record.data.containsKey(key(trial))) {
                        entries.add(record);
                        break;
                    }
                }
            }
        }
        return entries;
    }

    private SessionReview.Record baseline() {
        int profile = profiles.getInt("baseline_profile", -1);
        int index = profiles.getInt("baseline_run", -1);
        if (profile < 0 || index < 0 || !availableRuns(profile).contains(index)) return null;
        return session(profile, index);
    }

    private void selectBaseline() {
        List<SessionReview.Record> entries = sessions();
        String[] labels = new String[entries.size() + 1];
        labels[0] = "Nessuna baseline";
        for (int i = 0; i < entries.size(); i++) labels[i + 1] = entries.get(i).title();
        new AlertDialog.Builder(this).setTitle("Scegli una baseline")
                .setItems(labels, (dialog, which) -> {
                    SharedPreferences.Editor change = profiles.edit();
                    if (which == 0) change.remove("baseline_profile").remove("baseline_run");
                    else {
                        SessionReview.Record chosen = entries.get(which - 1);
                        change.putInt("baseline_profile", chosen.profile).putInt("baseline_run", chosen.run);
                    }
                    change.apply();
                    updateBaselineWarning(null);
                    showHistory();
                })
                .setNegativeButton("Annulla", null).show();
    }

    private void showHistory() {
        stopTrial();
        SessionReview.Record before = baseline();
        SessionReview.Record current = session(profileId, run);
        List<SessionReview.Record> history = sessions();
        String[] items = {"Sessioni salvate (" + history.size() + ")", "Scegli baseline",
                "Confronto numerico e indicatori", "Grafico asimmetria", "Andamento nel tempo", "Annotazioni"};
        new AlertDialog.Builder(this).setTitle("Storico e confronti")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0: showSavedSessions(history); break;
                        case 1: selectBaseline(); break;
                        case 2:
                            if (before == null) selectBaseline();
                            else SessionReview.compare(this, before, current);
                            break;
                        case 3: SessionReview.asymmetry(this, current); break;
                        case 4: SessionReview.timeline(this, profileId, history); break;
                        case 5:
                            if (profileId != 0 || hasSavedResults()) editNotes(current);
                            else status.setText("Seleziona una prova per annotarla.");
                            break;
                        default: break;
                    }
                })
                .setNeutralButton(before == null ? "Baseline assente" : "Baseline: prova " + (before.run + 1),
                        (dialog, which) -> selectBaseline())
                .setNegativeButton("Chiudi", null).show();
    }

    private void showSavedSessions(List<SessionReview.Record> entries) {
        String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) labels[i] = entries.get(i).title();
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("Sessioni salvate");
        if (entries.isEmpty()) dialog.setMessage("Nessuna sessione registrata.");
        else dialog.setItems(labels, (list, which) -> {
            SessionReview.Record record = entries.get(which);
            String symptoms = SessionMetrics.text(record.data, SessionMetrics.SYMPTOMS);
            String therapy = SessionMetrics.text(record.data, SessionMetrics.THERAPY);
            String conditions = SessionMetrics.text(record.data, SessionMetrics.CONDITIONS);
            new AlertDialog.Builder(this).setTitle(record.title())
                    .setMessage("Sintomi: " + symptoms + "\nTerapia: " + therapy + "\nCondizioni: " + conditions)
                    .setPositiveButton("Apri", (details, action) -> {
                        if (profileId != record.profile) switchProfile(record.profile);
                        profiles.edit().putInt("active_run_" + profileId, record.run).apply();
                        displayRun(record.run);
                    })
                    .setNeutralButton("Annota", (details, action) -> editNotes(record))
                    .setNegativeButton("Chiudi", null).show();
        });
        dialog.setNegativeButton("Chiudi", null).show();
    }

    private void editNotes(SessionReview.Record record) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(16), 0, dp(16), 0);
        long[] recordedAt = {record.time};
        if (record.time == 0) {
            Button date = new Button(this);
            date.setText("Imposta data e ora della prova precedente");
            fields.addView(date);
            date.setOnClickListener(view -> pickRecordedDate(date, recordedAt));
        }
        EditText symptoms = noteField(fields, "Sintomi", SessionMetrics.text(record.data, SessionMetrics.SYMPTOMS));
        EditText therapy = noteField(fields, "Terapia", SessionMetrics.text(record.data, SessionMetrics.THERAPY));
        EditText conditions = noteField(fields, "Condizioni di misurazione", SessionMetrics.text(record.data, SessionMetrics.CONDITIONS));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        new AlertDialog.Builder(this).setTitle("Annotazioni per la prova " + (record.run + 1))
                .setView(scroll).setNegativeButton("Annulla", null)
                .setPositiveButton("Salva", (dialog, which) -> {
                    SharedPreferences.Editor editor = runResults(record.profile, record.run).edit()
                            .putString(SessionMetrics.SYMPTOMS, symptoms.getText().toString())
                            .putString(SessionMetrics.THERAPY, therapy.getText().toString())
                            .putString(SessionMetrics.CONDITIONS, conditions.getText().toString());
                    if (record.time == 0 && recordedAt[0] > 0) {
                        editor.putString(SessionMetrics.DATE, SessionCsv.date(recordedAt[0]));
                    }
                    editor.apply();
                }).show();
    }

    private void pickRecordedDate(Button button, long[] recordedAt) {
        Calendar value = Calendar.getInstance();
        if (recordedAt[0] > 0) value.setTimeInMillis(recordedAt[0]);
        new DatePickerDialog(this, (picker, year, month, day) -> {
            value.set(year, month, day);
            new TimePickerDialog(this, (clock, hour, minute) -> {
                value.set(Calendar.HOUR_OF_DAY, hour);
                value.set(Calendar.MINUTE, minute);
                value.set(Calendar.SECOND, 0);
                value.set(Calendar.MILLISECOND, 0);
                recordedAt[0] = value.getTimeInMillis();
                button.setText(DateFormat.getDateTimeInstance().format(new Date(recordedAt[0])));
            }, value.get(Calendar.HOUR_OF_DAY), value.get(Calendar.MINUTE), true).show();
        }, value.get(Calendar.YEAR), value.get(Calendar.MONTH), value.get(Calendar.DAY_OF_MONTH)).show();
    }

    private EditText noteField(LinearLayout parent, String title, String value) {
        TextView label = new TextView(this);
        label.setText(title);
        parent.addView(label);
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(1000)});
        field.setText(value);
        parent.addView(field);
        return field;
    }

    private String audioIdentity(AudioDeviceInfo device) {
        String identity = device.getType() + " · " + device.getProductName();
        return identity.substring(0, Math.min(identity.length(), 160));
    }

    private void updateBaselineWarning(AudioDeviceInfo device) {
        if (baselineWarning == null) return;
        SessionReview.Record before = baseline();
        if (before == null || position >= FREQUENCY_COUNT) {
            baselineWarning.setVisibility(View.GONE);
            return;
        }
        StringBuilder text = new StringBuilder("Baseline · ").append(before.title());
        int trial = selectedTrial();
        int expected = SessionMetrics.baseVolume(before.data, trial);
        int expectedMax = SessionMetrics.number(before.data, key(trial) + "_media_max", -1);
        int volume = playbackStarted ? baseVolume : audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (expected > 0 && (volume != expected || (expectedMax > 0 && expectedMax != max))) {
            text.append("\nVolume Android diverso dalla baseline · previsto ").append(expected)
                    .append('/').append(expectedMax > 0 ? String.valueOf(expectedMax) : "?");
        }
        String baselineDevice = SessionMetrics.device(before.data, trial);
        if (before.profile != profileId) text.append("\nProfilo cuffie diverso dalla baseline.");
        if (device != null && !baselineDevice.isEmpty() && !baselineDevice.equals(audioIdentity(device))) {
            text.append("\nUscita audio diversa dalla baseline.");
        } else if (baselineDevice.isEmpty()) {
            text.append("\nUscita della baseline non registrata per questo tono.");
        }
        if (expected <= 0) text.append("\nVolume della baseline non registrato per questo tono.");
        baselineWarning.setText(text);
        baselineWarning.setVisibility(View.VISIBLE);
    }

    private void pickArchive(int request) {
        stopTrial();
        Intent picker = new Intent(request == EXPORT_ZIP ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        if (request == EXPORT_ZIP) {
            if (archiveSnapshot().isEmpty()) {
                status.setText("Nessuna prova con risultati da esportare.");
                return;
            }
            picker.setType("application/zip").putExtra(Intent.EXTRA_TITLE, "HearCheck-prove.zip");
        } else if (request == IMPORT_ZIP) {
            picker.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        } else {
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            picker.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"text/csv", "text/comma-separated-values", "text/plain",
                            "application/vnd.ms-excel", "application/octet-stream"});
        }
        try {
            startActivityForResult(picker, request);
        } catch (android.content.ActivityNotFoundException exception) {
            status.setText("Selettore file Android non disponibile.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == IMPORT_CSV) {
            ArrayList<Uri> sources = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    Uri uri = data.getClipData().getItemAt(i).getUri();
                    if (uri != null) sources.add(uri);
                }
            } else if (data.getData() != null) {
                sources.add(data.getData());
            }
            if (!sources.isEmpty()) importCsv(sources);
        } else if (data.getData() != null) {
            if (request == EXPORT_ZIP) exportArchive(data.getData());
            else if (request == IMPORT_ZIP) importArchive(data.getData());
        }
    }

    private List<TestArchive.Profile> archiveSnapshot() {
        List<TestArchive.Profile> snapshot = new ArrayList<>();
        int count = profiles.getInt("profile_count", 0);
        for (int id = 0; id <= count; id++) {
            TestArchive.Profile item = new TestArchive.Profile(profileName(id));
            for (int index : availableRuns(id)) {
                Map<String, ?> saved = runResults(id, index).getAll();
                boolean hasResults = false;
                for (int trial = 0; trial < FREQUENCY_COUNT * 2; trial++) {
                    if (saved.containsKey(key(trial))) {
                        hasResults = true;
                        break;
                    }
                }
                if (!hasResults) continue;
                TestArchive.Test test = new TestArchive.Test(profiles.getBoolean("shown_run_" + id + "_" + index, false));
                test.values.putAll(saved);
                item.tests.add(test);
            }
            if (!item.tests.isEmpty()) snapshot.add(item);
        }
        return snapshot;
    }

    private void exportArchive(Uri uri) {
        List<TestArchive.Profile> snapshot = archiveSnapshot();
        if (snapshot.isEmpty()) {
            status.setText("Nessuna prova con risultati da esportare.");
            return;
        }
        new Thread(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("Provider returned no stream.");
                TestArchive.write(out, snapshot);
                runOnUiThread(() -> status.setText("Prove esportate in ZIP."));
            } catch (IOException | SecurityException exception) {
                runOnUiThread(() -> status.setText("Impossibile esportare le prove."));
            }
        }, "HearCheck export").start();
    }

    private void importArchive(Uri uri) {
        new Thread(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Provider returned no stream.");
                List<TestArchive.Profile> imported = TestArchive.read(in);
                runOnUiThread(() -> storeImportedTests(imported, false));
            } catch (IOException | SecurityException exception) {
                runOnUiThread(() -> status.setText("Impossibile leggere lo ZIP. Seleziona un archivio HearCheck valido."));
            }
        }, "HearCheck ZIP import").start();
    }

    private void importCsv(List<Uri> sources) {
        new Thread(() -> {
            Map<String, TestArchive.Profile> grouped = new LinkedHashMap<>();
            try {
                for (Uri source : sources) {
                    try (InputStream in = getContentResolver().openInputStream(source)) {
                        if (in == null) throw new IOException("Provider returned no stream.");
                        for (TestArchive.Profile profile : SessionCsv.read(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                            TestArchive.Profile combined = grouped.get(profile.name);
                            if (combined == null) grouped.put(profile.name, profile);
                            else combined.tests.addAll(profile.tests);
                        }
                    }
                }
                List<TestArchive.Profile> imported = new ArrayList<>(grouped.values());
                runOnUiThread(() -> chooseCsvDestination(imported));
            } catch (IOException | SecurityException exception) {
                runOnUiThread(() -> status.setText("Almeno un CSV non è valido. Nessuna prova importata."));
            }
        }, "HearCheck CSV import").start();
    }

    private void chooseCsvDestination(List<TestArchive.Profile> imported) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle("Dove importare le prove CSV?")
                .setItems(new String[]{"Crea profili separati",
                        "Aggiungi ai profili omonimi (stesse cuffie e collegamento)"},
                        (dialog, which) -> storeImportedTests(imported, which == 1))
                .setNegativeButton("Annulla", null).show();
    }

    private void storeImportedTests(List<TestArchive.Profile> imported, boolean merge) {
        if (isFinishing() || isDestroyed()) return;
        stopTrial();
        int count = profiles.getInt("profile_count", 0);
        Set<String> names = new HashSet<>();
        Map<String, Integer> existing = new LinkedHashMap<>();
        for (int id = 1; id <= count; id++) {
            String normalized = profileName(id).toLowerCase(Locale.ROOT);
            names.add(normalized);
            existing.put(normalized, id);
        }

        SharedPreferences.Editor catalog = profiles.edit();
        ArrayList<SharedPreferences> written = new ArrayList<>();
        int id = count;
        int selectedProfile = -1;
        int selectedRun = -1;
        Map<Integer, Integer> lastRuns = new LinkedHashMap<>();
        for (TestArchive.Profile profile : imported) {
            Integer matching = merge ? existing.get(profile.name.toLowerCase(Locale.ROOT)) : null;
            int destination;
            int index;
            if (matching == null) {
                destination = ++id;
                String name = profile.name;
                int suffix = 2;
                while (!names.add(name.toLowerCase(Locale.ROOT))) {
                    String tag = " (" + suffix++ + ")";
                    int end = Math.min(profile.name.length(), 120 - tag.length());
                    name = profile.name.substring(0, end) + tag;
                }
                catalog.putString("profile_name_" + destination, name);
                index = 0;
            } else {
                destination = matching;
                Integer last = lastRuns.get(destination);
                index = (last == null ? profiles.getInt("last_run_" + destination, 0) : last) + 1;
            }
            if (selectedProfile == -1) {
                selectedProfile = destination;
                selectedRun = index;
            }
            int lastIndex = index + profile.tests.size() - 1;
            lastRuns.put(destination, lastIndex);
            catalog.putInt("last_run_" + destination, lastIndex);
            for (TestArchive.Test test : profile.tests) {
                SharedPreferences target = runResults(destination, index);
                written.add(target);
                SharedPreferences.Editor copy = target.edit().clear();
                for (Map.Entry<String, Object> field : test.values.entrySet()) {
                    Object value = field.getValue();
                    if (value instanceof Integer) copy.putInt(field.getKey(), (Integer) value);
                    else if (value instanceof Boolean) copy.putBoolean(field.getKey(), (Boolean) value);
                    else copy.putString(field.getKey(), (String) value);
                }
                if (!copy.commit()) {
                    rollbackImport(written);
                    return;
                }
                catalog.putBoolean("shown_run_" + destination + "_" + index, test.shown);
                index++;
            }
        }
        if (!catalog.putInt("profile_count", id)
                .putInt("active_run_" + selectedProfile, selectedRun).commit()) {
            rollbackImport(written);
            return;
        }
        if (profileId == selectedProfile) displayRun(selectedRun);
        else switchProfile(selectedProfile);
        status.setText("Importate " + written.size() + " prove.");
    }

    private void rollbackImport(List<SharedPreferences> written) {
        for (SharedPreferences copy : written) copy.edit().clear().apply();
        status.setText("Impossibile salvare l’importazione.");
    }

    @Override protected void onPause() {
        stopTrial();
        super.onPause();
    }

    private final class Chart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DashPathEffect rightCurve = new DashPathEffect(new float[]{dp(5), dp(3)}, 0);
        private ArrayList<Integer> overlays = new ArrayList<>();

        Chart() {
            super(HearCheckActivity.this);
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
            float[] xPositions = new float[Signal.HZ.length];
            float lastLabelRight = 0;
            for (int i = 0; i < xPositions.length; i++) {
                float x = left + (right - left)
                        * (float) (Math.log(Signal.HZ[i] / 20) / Math.log(Signal.HZ[Signal.HZ.length - 1] / 20));
                xPositions[i] = x;
                String label = Signal.HZ[i] >= 1000 ? Signal.label(i).replaceFirst("000$", "k") : Signal.label(i);
                float labelWidth = paint.measureText(label);
                float labelLeft = x - labelWidth / 2;
                if (labelLeft >= lastLabelRight + dp(5)) {
                    paint.setColor(0xff22313a);
                    canvas.drawText(label, labelLeft, bottom + dp(20), paint);
                    lastLabelRight = labelLeft + labelWidth;
                }
            }
            for (int index : overlays) {
                int color = historyColor(index);
                drawRun(canvas, runResults(index), xPositions, top, bottom, color, color, false);
            }
            drawRun(canvas, results, xPositions, top, bottom, EAR_COLOR[0], EAR_COLOR[1], true);
        }

        private void drawRun(Canvas canvas, SharedPreferences points, float[] positions,
                float top, float bottom, int leftColor, int rightColor, boolean current) {
            drawEar(canvas, points, positions, top, bottom, 0, leftColor, current);
            drawEar(canvas, points, positions, top, bottom, 1, rightColor, current);
            paint.setPathEffect(null);
        }

        private void drawEar(Canvas canvas, SharedPreferences points, float[] positions,
                float top, float bottom, int channel, int color, boolean current) {
            float previousX = Float.NaN;
            float previousY = 0;
            float radius = dp(current ? 4 : 3);
            paint.setColor(color);
            paint.setStrokeWidth(dp(current ? 2 : 1));
            for (int frequency = 0; frequency < positions.length; frequency++) {
                int trial = frequency * 2 + channel;
                int value = points.getInt(key(trial), MISSING);
                if (value == MISSING) continue;
                float x = positions[frequency] + (channel == 0 ? -dp(3) : dp(3));
                float y = row(storedLevel(points, trial, value), top, bottom);
                boolean atMinimum = points.getBoolean(key(trial) + "_audible_at_minimum", false);
                boolean measured = value != NO_RESPONSE && !atMinimum;
                if (measured && !Float.isNaN(previousX)) {
                    paint.setPathEffect(channel == 0 ? null : rightCurve);
                    canvas.drawLine(previousX, previousY, x, y, paint);
                    paint.setPathEffect(null);
                }
                previousX = measured ? x : Float.NaN;
                previousY = y;
                if (value == NO_RESPONSE) {
                    canvas.drawLine(x - radius, y - radius, x + radius, y + radius, paint);
                    canvas.drawLine(x - radius, y + radius, x + radius, y - radius, paint);
                } else if (atMinimum) {
                    canvas.drawLine(x - radius, y + radius, x, y - radius, paint);
                    canvas.drawLine(x, y - radius, x + radius, y + radius, paint);
                } else if (channel == 0) {
                    canvas.drawCircle(x, y, radius, paint);
                } else {
                    canvas.drawRect(x - radius, y - radius, x + radius, y + radius, paint);
                }
            }
        }

        private float row(int level, float top, float bottom) {
            return top + (bottom - top) * (level - Signal.STANDARD_QUIET) / (Signal.LIMIT - Signal.STANDARD_QUIET);
        }
    }
}
