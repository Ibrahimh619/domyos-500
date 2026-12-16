package fr.domyos.test;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayDeque;

/** Couleurs et composants dessinés : mêmes choix que l'interface Windows (windows/app.py). */
final class Ui {
    static final int BG = 0xFF0F1117, CARD = 0xFF181C26, BORDER = 0xFF262C3B, SURFACE = 0xFF222836,
            TEXT = 0xFFF3F6FC, MUTED = 0xFF8E9BB0, DIM = 0xFF5A657A,
            WATTS = 0xFFFFB020, CADENCE = 0xFF38BDF8, SPEED = 0xFF34D399, RES = 0xFFC084FC, RES_OFF = 0xFF252B3B,
            HEART = 0xFFF43F5E, PRIMARY = 0xFF2563EB, DANGER = 0xFFDC2626, OK = 0xFF22C55E, WARN = 0xFFF59E0B,
            ERROR = 0xFFEF4444, ERROR_BG = 0xFF2B1419, ERROR_TEXT = 0xFFFCA5A5,
            CHART_BG = 0xFF12151E, GRID = 0xFF232938, LOG_BG = 0xFF0C0E14;
    static final double CHART_WINDOW_S = 120;

    static float density = 1;

    static int dp(float v) { return Math.round(v * density); }

    static GradientDrawable box(int fill, int stroke, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    /** Barre segmentée cliquable des niveaux 1..15. */
    static final class ResistanceBar extends View {
        interface OnSelect { void select(int level); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final OnSelect onSelect;
        int level = 5;

        ResistanceBar(Context c, OnSelect onSelect) {
            super(c);
            this.onSelect = onSelect;
        }

        void setLevel(int l) {
            l = Math.max(1, Math.min(Protocol.MAX_RESISTANCE, l));
            if (l != level) { level = l; invalidate(); }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float ratio = Math.max(0f, Math.min(0.9999f, e.getX() / Math.max(1, getWidth())));
            int clicked = (int) (ratio * Protocol.MAX_RESISTANCE) + 1;
            if (clicked != level) { level = clicked; invalidate(); onSelect.select(clicked); }
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            int n = Protocol.MAX_RESISTANCE, w = getWidth(), h = getHeight();
            float gap = dp(3), seg = (w - gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) {
                float x0 = i * (seg + gap), top = dp(10) - dp(6) * i / (float) (n - 1);  // légère montée
                paint.setColor(i + 1 <= level ? RES : RES_OFF);
                c.drawRoundRect(x0, top, x0 + seg, h - dp(4), dp(2), dp(2), paint);
            }
        }
    }

    /**
     * Graphique du programme : résistance de chaque étape (barres, axe gauche 1-15), puissance prévue
     * (pointillés) et puissance réelle (trait plein) sur l'axe droit, temps en bas, trait blanc = maintenant.
     */
    static final class ProgramChart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
                line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Program program;
        int offset;
        double elapsed;                                            // secondes de programme écoulées (hors pauses)
        final java.util.List<double[]> power = new java.util.ArrayList<>();  // {t, watts réels}

        ProgramChart(Context c) {
            super(c);
            setBackground(box(CHART_BG, BORDER, 8));
            text.setTextSize(dp(10));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (program == null) return;
            float padL = dp(28), padR = dp(34), padT = dp(12), padB = dp(22);
            float w = getWidth() - padL - padR, h = getHeight() - padT - padB, bottom = padT + h;
            double total = program.totalSeconds();
            int n = program.steps.size(), max = Protocol.MAX_RESISTANCE;

            // échelle de puissance (axe droit)
            int wMax = 0;
            for (int i = 0; i < n; i++) wMax = Math.max(wMax, program.estimatedWatts(i, offset));
            for (double[] p : power) wMax = Math.max(wMax, (int) p[1]);
            int wTop = Math.max(100, (int) Math.ceil(wMax * 1.1 / 50) * 50);

            // grille horizontale + niveaux de résistance (gauche) et watts (droite)
            paint.setColor(GRID);
            for (int lvl = 0; lvl <= max; lvl += 5) {
                float y = bottom - h * lvl / max;
                c.drawRect(padL, y, padL + w, y + dp(1), paint);
                text.setColor(RES);
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText(lvl == 0 ? "R" : "" + lvl, padL - dp(5), y + dp(4), text);
                text.setColor(WATTS);
                text.setTextAlign(Paint.Align.LEFT);
                c.drawText("" + Math.round(wTop * lvl / (double) max), padL + w + dp(5), y + dp(4), text);
            }

            // graduations de temps
            int stepMin = total <= 600 ? 1 : total <= 1800 ? 5 : total <= 3600 ? 10 : 15;
            text.setColor(DIM);
            text.setTextAlign(Paint.Align.CENTER);
            for (int m = 0; m * 60 <= total; m += stepMin) {
                float x = padL + (float) (m * 60 / total) * w;
                paint.setColor(GRID);
                c.drawRect(x, padT, x + dp(1), bottom, paint);
                c.drawText(m == 0 ? "0" : m + " min", Math.max(padL + dp(8), Math.min(padL + w - dp(14), x)),
                        getHeight() - dp(6), text);
            }

            // barres de résistance
            double t0 = 0;
            text.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < n; i++) {
                double t1 = t0 + program.steps.get(i).seconds;
                float x0 = padL + (float) (t0 / total) * w, x1 = padL + (float) (t1 / total) * w;
                int lvl = program.resistanceAt(i, offset);
                float top = bottom - h * lvl / max;
                boolean current = elapsed >= t0 && elapsed < t1;
                paint.setColor(current ? RES : elapsed >= t1 ? RES_PAST : RES_NEXT);
                c.drawRect(x0, top, Math.max(x0 + 1, x1 - dp(1)), bottom, paint);
                if (x1 - x0 >= dp(16)) {  // numéro du niveau sur les barres assez larges
                    text.setColor(current ? BG : TEXT);
                    c.drawText("" + lvl, (x0 + x1) / 2, top + dp(12), text);
                }
                t0 = t1;
            }

            // puissance prévue (marches en pointillés)
            path.reset();
            t0 = 0;
            for (int i = 0; i < n; i++) {
                double t1 = t0 + program.steps.get(i).seconds;
                float y = bottom - h * (float) Math.min(1, program.estimatedWatts(i, offset) / (double) wTop);
                float x0 = padL + (float) (t0 / total) * w, x1 = padL + (float) (t1 / total) * w;
                if (i == 0) path.moveTo(x0, y); else path.lineTo(x0, y);
                path.lineTo(x1, y);
                t0 = t1;
            }
            line.setColor(WATTS);
            line.setAlpha(150);
            line.setStrokeWidth(dp(1.5f));
            line.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(3)}, 0));
            c.drawPath(path, line);

            // puissance réelle
            if (power.size() > 1) {
                path.reset();
                for (int k = 0; k < power.size(); k++) {
                    float x = padL + (float) Math.min(1, power.get(k)[0] / total) * w;
                    float y = bottom - h * (float) Math.min(1, power.get(k)[1] / wTop);
                    if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                line.setAlpha(255);
                line.setStrokeWidth(dp(2));
                line.setPathEffect(null);
                c.drawPath(path, line);
            }

            // maintenant
            float x = padL + (float) Math.min(1, elapsed / total) * w;
            paint.setColor(TEXT);
            c.drawRect(x - dp(1), padT, x + dp(1), bottom, paint);
        }
    }

    static final int RES_PAST = 0xFF34304A;  // étapes passées
    static final int RES_NEXT = 0xFF5B4677;  // étapes à venir (violet atténué)

    /** Graphique des 2 dernières minutes : puissance (gauche) et cadence (droite). */
    static final class LiveChart extends View {
        private final ArrayDeque<double[]> samples = new ArrayDeque<>();  // {t, watts, cadence}
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
                grid = new Paint();
        private final Path path = new Path();

        LiveChart(Context c) {
            super(c);
            setBackground(box(CHART_BG, BORDER, 8));
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            text.setTextSize(dp(10));
            grid.setColor(GRID);
            grid.setStrokeWidth(dp(1));
        }

        void clear() { samples.clear(); invalidate(); }

        void add(double t, int watts, int cadence) {
            if (!samples.isEmpty() && t < samples.peekLast()[0] - 1) samples.clear();  // nouvelle séance
            samples.add(new double[]{t, watts, cadence});
            while (samples.size() > 2 && samples.peekFirst()[0] < t - CHART_WINDOW_S) samples.pollFirst();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float padL = dp(34), padR = dp(34), padT = dp(10), padB = dp(20);
            float w = getWidth() - padL - padR, h = getHeight() - padT - padB;
            double maxW = 0, maxC = 0;
            for (double[] s : samples) { maxW = Math.max(maxW, s[1]); maxC = Math.max(maxC, s[2]); }
            int wTop = Math.max(150, (int) Math.ceil(Math.max(maxW * 1.15, 1) / 50) * 50);
            int cTop = Math.max(100, (int) Math.ceil(Math.max(maxC * 1.15, 1) / 20) * 20);

            for (int i = 0; i <= 4; i++) {
                float f = i / 4f, y = padT + h * (1 - f);
                grid.setPathEffect(i > 0 ? new DashPathEffect(new float[]{dp(2), dp(4)}, 0) : null);
                c.drawLine(padL, y, padL + w, y, grid);
                text.setColor(WATTS);
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText("" + Math.round(wTop * f), padL - dp(6), y + dp(4), text);
                text.setColor(CADENCE);
                text.setTextAlign(Paint.Align.LEFT);
                c.drawText("" + Math.round(cTop * f), padL + w + dp(6), y + dp(4), text);
            }
            text.setColor(DIM);
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText("-2 min", padL, getHeight() - dp(5), text);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("-1 min", padL + w / 2, getHeight() - dp(5), text);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText("Maintenant", padL + w, getHeight() - dp(5), text);

            if (samples.size() < 2) {
                text.setTextAlign(Paint.Align.CENTER);
                c.drawText("En attente de données du vélo…", padL + w / 2, padT + h / 2, text);
                return;
            }
            double tEnd = samples.peekLast()[0], tStart = tEnd - CHART_WINDOW_S;
            for (int k = 2; k >= 1; k--) {  // cadence d'abord, puissance par-dessus
                path.reset();
                boolean first = true;
                for (double[] s : samples) {
                    float x = padL + (float) Math.max(0, Math.min(1, (s[0] - tStart) / CHART_WINDOW_S)) * w;
                    double top = k == 1 ? wTop : cTop;
                    float y = padT + h * (1 - (float) Math.max(0, Math.min(1, s[k] / top)));
                    if (first) path.moveTo(x, y); else path.lineTo(x, y);
                    first = false;
                }
                line.setColor(k == 1 ? WATTS : CADENCE);
                line.setStrokeWidth(dp(k == 1 ? 2.5f : 2f));
                c.drawPath(path, line);
            }
        }
    }
}
