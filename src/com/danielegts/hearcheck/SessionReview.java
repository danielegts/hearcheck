package com.danielegts.hearcheck;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class SessionReview {
    private static final int BLUE = 0xff135795;
    private static final int RED = 0xffa62f35;
    private static final int MUTED = 0xff6c737c;

    static final class Record {
        final int profile;
        final int run;
        final String profileName;
        final Map<String, ?> data;
        final long time;

        Record(int profile, int run, String profileName, Map<String, ?> data) {
            this.profile = profile;
            this.run = run;
            this.profileName = profileName;
            this.data = data;
            time = SessionCsv.timestamp(SessionMetrics.text(data, SessionMetrics.DATE));
        }

        String title() {
            return profileName + " · Prova " + (run + 1) + " · "
                    + (time == 0 ? "data assente" : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(new Date(time)));
        }
    }

    private static final class Point {
        final double x;
        final int y;
        final int color;
        final boolean join;

        Point(double x, int y, int color, boolean join) {
            this.x = x;
            this.y = y;
            this.color = color;
            this.join = join;
        }
    }

    static void compare(Context context, Record baseline, Record current) {
        Panel panel = new Panel(context, "Confronto con baseline");
        panel.line("Baseline · " + baseline.title());
        panel.line("Prova · " + current.title());
        panel.line("Variazione = prova − baseline. Un valore negativo indica un livello digitale più basso.");
        List<String> rows = new ArrayList<>();
        int[] bandSum = new int[SessionMetrics.BANDS.length];
        int[] bandCount = new int[bandSum.length];
        int sum = 0;
        int count = 0;
        int best = Integer.MIN_VALUE;
        int excluded = 0;
        for (int trial = 0; trial < Signal.HZ.length * 2; trial++) {
            Integer before = SessionMetrics.threshold(baseline.data, trial);
            Integer after = SessionMetrics.threshold(current.data, trial);
            if (before == null || after == null) continue;
            int delta = after - before;
            String mismatch = SessionMetrics.mismatch(baseline.data, current.data, trial, trial);
            if (baseline.profile != current.profile && mismatch.isEmpty()) mismatch = "profilo cuffie diverso";
            rows.add(Signal.label(trial / 2) + " Hz · " + (trial % 2 == 0 ? "S" : "D") + " · "
                    + signed(delta) + (mismatch.isEmpty() ? "" : " · " + mismatch));
            if (!mismatch.isEmpty()) {
                excluded++;
                continue;
            }
            int band = SessionMetrics.band(Signal.HZ[trial / 2]);
            bandSum[band] -= delta;
            bandCount[band]++;
            sum -= delta;
            count++;
            best = Math.max(best, -delta);
        }
        if (count == 0) {
            panel.line("Nessuna coppia con configurazione e passo verificabili.");
        } else {
            panel.line("Miglioramento relativo medio " + average(sum, count) + " · massimo " + signed(best)
                    + " · " + count + " coppie");
            for (int band = 0; band < bandCount.length; band++) {
                if (bandCount[band] > 0) panel.line(SessionMetrics.BANDS[band] + " · "
                        + average(bandSum[band], bandCount[band]) + " · " + bandCount[band] + " coppie");
            }
        }
        if (excluded != 0) panel.line(excluded + " coppie escluse dagli indicatori. Le differenze grezze sono riportate sotto.");
        if (rows.isEmpty()) panel.line("Nessuna frequenza con una soglia registrata in entrambe le prove.");
        for (String row : rows) panel.line(row);
        panel.show();
    }

    static void asymmetry(Context context, Record record) {
        Panel panel = new Panel(context, "Asimmetria interaurale");
        panel.line(record.title());
        panel.line("Differenza digitale destra − sinistra. Grigio: configurazione diversa o non verificabile.");
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < Signal.HZ.length; i++) {
            Integer left = SessionMetrics.threshold(record.data, i * 2);
            Integer right = SessionMetrics.threshold(record.data, i * 2 + 1);
            if (left == null || right == null) continue;
            String mismatch = SessionMetrics.mismatch(record.data, record.data, i * 2, i * 2 + 1);
            points.add(new Point(Math.log(Signal.HZ[i]), right - left, mismatch.isEmpty() ? BLUE : MUTED,
                    mismatch.isEmpty()));
        }
        if (points.isEmpty()) {
            panel.line("Servono soglie di entrambi gli orecchi alla stessa frequenza.");
        } else {
            panel.chart(points, Collections.emptyList(), Math.log(20), Math.log(18000), true, "20 Hz", "18 kHz");
            int index = 0;
            for (int i = 0; i < Signal.HZ.length; i++) {
                Integer left = SessionMetrics.threshold(record.data, i * 2);
                Integer right = SessionMetrics.threshold(record.data, i * 2 + 1);
                if (left != null && right != null) {
                    Point point = points.get(index++);
                    panel.line(Signal.label(i) + " Hz · " + signed(point.y)
                            + (point.color == MUTED ? " · verifica configurazione" : ""));
                }
            }
        }
        panel.show();
    }

    static void timeline(Context context, int profile, List<Record> history) {
        String[] labels = new String[Signal.HZ.length];
        for (int i = 0; i < labels.length; i++) labels[i] = Signal.label(i) + " Hz";
        new AlertDialog.Builder(context).setTitle("Frequenza per il grafico nel tempo")
                .setItems(labels, (dialog, selected) -> showTimeline(context, profile, history, selected))
                .setNegativeButton("Annulla", null).show();
    }

    private static void showTimeline(Context context, int profile, List<Record> history, int frequency) {
        List<Record> dates = new ArrayList<>();
        for (Record record : history) if (record.profile == profile && record.time > 0) dates.add(record);
        Collections.sort(dates, (left, right) -> Long.compare(left.time, right.time));
        Panel panel = new Panel(context, "Andamento · " + Signal.label(frequency) + " Hz");
        panel.line("dBFS relativi · sinistro blu, destro rosso. Le linee si interrompono se cambia la configurazione.");
        List<Point> left = new ArrayList<>();
        List<Point> right = new ArrayList<>();
        Record previousLeft = null;
        Record previousRight = null;
        double start = Double.POSITIVE_INFINITY;
        double end = 0;
        for (Record record : dates) {
            int trial = frequency * 2;
            Integer l = SessionMetrics.threshold(record.data, trial);
            Integer r = SessionMetrics.threshold(record.data, trial + 1);
            if (l == null && r == null) continue;
            start = Math.min(start, record.time);
            end = Math.max(end, record.time);
            if (l != null) {
                left.add(new Point(record.time, l, BLUE, previousLeft != null
                        && SessionMetrics.mismatch(previousLeft.data, record.data, trial, trial).isEmpty()));
                previousLeft = record;
            }
            if (r != null) {
                right.add(new Point(record.time, r, RED, previousRight != null
                        && SessionMetrics.mismatch(previousRight.data, record.data, trial + 1, trial + 1).isEmpty()));
                previousRight = record;
            }
        }
        if (left.isEmpty() && right.isEmpty()) {
            panel.line("Nessuna soglia con data disponibile per questa frequenza nel profilo aperto.");
        } else {
            DateFormat day = DateFormat.getDateInstance(DateFormat.SHORT);
            panel.chart(left, right, start, end, false, day.format(new Date((long) start)), day.format(new Date((long) end)));
            for (Record record : dates) {
                Integer l = SessionMetrics.threshold(record.data, frequency * 2);
                Integer r = SessionMetrics.threshold(record.data, frequency * 2 + 1);
                if (l != null || r != null) panel.line(record.title() + "\nS " + level(l) + " · D " + level(r));
            }
        }
        panel.show();
    }

    private static String signed(int value) {
        return String.format(Locale.ITALIAN, "%+d dB", value);
    }

    private static String average(int sum, int count) {
        return String.format(Locale.ITALIAN, "%+.1f dB", (double) sum / count);
    }

    private static String level(Integer value) {
        return value == null ? "—" : value + " dBFS";
    }

    private static final class Panel {
        final Context context;
        final String title;
        final LinearLayout rows;

        Panel(Context context, String title) {
            this.context = context;
            this.title = title;
            rows = new LinearLayout(context);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setPadding(dp(context, 18), dp(context, 8), dp(context, 18), dp(context, 8));
        }

        void line(String value) {
            TextView text = new TextView(context);
            text.setText(value);
            text.setTextSize(15);
            text.setPadding(0, dp(context, 4), 0, dp(context, 4));
            rows.addView(text);
        }

        void chart(List<Point> first, List<Point> second, double start, double end, boolean symmetric,
                String startLabel, String endLabel) {
            rows.addView(new Plot(context, first, second, start, end, symmetric, startLabel, endLabel),
                    new LinearLayout.LayoutParams(-1, dp(context, 225)));
        }

        void show() {
            ScrollView scroll = new ScrollView(context);
            scroll.addView(rows);
            new AlertDialog.Builder(context).setTitle(title).setView(scroll).setPositiveButton("Chiudi", null).show();
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static final class Plot extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Point> first;
        final List<Point> second;
        final double start;
        final double end;
        final boolean symmetric;
        final String startLabel;
        final String endLabel;

        Plot(Context context, List<Point> first, List<Point> second, double start, double end,
                boolean symmetric, String startLabel, String endLabel) {
            super(context);
            this.first = first;
            this.second = second;
            this.start = start;
            this.end = end;
            this.symmetric = symmetric;
            this.startLabel = startLabel;
            this.endLabel = endLabel;
            setContentDescription("Grafico. Valori numerici disponibili sotto.");
        }

        @Override protected void onDraw(Canvas canvas) {
            float left = dp(getContext(), 40);
            float right = getWidth() - dp(getContext(), 15);
            float top = dp(getContext(), 15);
            float bottom = getHeight() - dp(getContext(), 25);
            int max = symmetric ? 12 : 0;
            if (symmetric) for (Point point : first) max = Math.max(max, ((Math.abs(point.y) + 5) / 6) * 6);
            int min = symmetric ? -max : -120;
            int step = symmetric ? max : 30;
            paint.setTextSize(dp(getContext(), 11));
            for (int v = min; v <= max; v += step) {
                float y = bottom - (bottom - top) * (v - min) / (max - min);
                paint.setColor(0xffc6cdd3);
                paint.setStrokeWidth(1);
                canvas.drawLine(left, y, right, y, paint);
                paint.setColor(0xff333c44);
                canvas.drawText(String.valueOf(v), 0, y, paint);
            }
            canvas.drawText(startLabel, left, getHeight() - 2, paint);
            if (!startLabel.equals(endLabel)) {
                canvas.drawText(endLabel, right - paint.measureText(endLabel), getHeight() - 2, paint);
            }
            drawPoints(canvas, first, left, right, top, bottom, min, max);
            drawPoints(canvas, second, left, right, top, bottom, min, max);
        }

        private void drawPoints(Canvas canvas, List<Point> points, float left, float right,
                float top, float bottom, int min, int max) {
            Point previous = null;
            float lastX = 0;
            float lastY = 0;
            for (Point point : points) {
                float x = start == end ? (left + right) / 2
                        : left + (right - left) * (float) ((point.x - start) / (end - start));
                float y = bottom - (bottom - top) * (point.y - min) / (max - min);
                paint.setColor(point.color);
                paint.setStrokeWidth(dp(getContext(), 2));
                if (previous != null && point.join && (!symmetric || previous.join)) {
                    canvas.drawLine(lastX, lastY, x, y, paint);
                }
                canvas.drawCircle(x, y, dp(getContext(), 3), paint);
                previous = point;
                lastX = x;
                lastY = y;
            }
        }
    }
}
