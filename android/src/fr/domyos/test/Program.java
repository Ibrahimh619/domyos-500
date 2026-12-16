package fr.domyos.test;

import java.util.ArrayList;
import java.util.List;

/**
 * Programme d'entraînement lu depuis un fichier texte simple (voir programmes/README.md) :
 *
 *   # Nom : Intervalles débutant
 *   3 ; 3:00 ; 70 ; Échauffement
 *   8 ; 45   ; 95 ; Sprint
 *
 * Une ligne = une étape : résistance (1-15) ; durée (mm:ss ou secondes) ; rpm conseillé (0 = libre) ; texte facultatif.
 * Java pur (sans Android) pour être testé par ProgramTest.
 */
public final class Program {
    public static final int RPM_TOLERANCE = 3;
    public static final int FREE_RPM = 75;           // cadence supposée pour estimer la puissance d'une étape « rythme libre »
    public static final long AUTO_PAUSE_MS = 5000;   // pause auto après 5 s sans pédaler

    public static final class Step {
        public final int resistance, seconds, rpm;
        public final String label;
        Step(int resistance, int seconds, int rpm, String label) {
            this.resistance = resistance; this.seconds = seconds; this.rpm = rpm; this.label = label;
        }
    }

    public String name = "Programme";
    public final List<Step> steps = new ArrayList<>();

    /** Lit le texte d'un programme ; IllegalArgumentException avec le numéro de ligne si une ligne est fausse. */
    public static Program parse(String text) {
        Program p = new Program();
        String[] lines = text.replace("﻿", "").split("\r?\n");
        for (int n = 0; n < lines.length; n++) {
            String line = lines[n].trim();
            if (line.isEmpty() || line.startsWith("```")) continue;  // les IA entourent souvent le texte de ```
            if (line.startsWith("#")) {
                String c = line.substring(1).trim();
                if (c.matches("(?i)^nom\\s*[:=].*")) p.name = c.replaceFirst("(?i)^nom\\s*[:=]\\s*", "").trim();
                continue;
            }
            String[] f = line.split("[;,\t]", 4);
            try {
                if (f.length < 3) throw new IllegalArgumentException("il faut au moins 3 valeurs séparées par ;");
                int res = Integer.parseInt(f[0].trim());
                int sec = duration(f[1].trim());
                int rpm = Integer.parseInt(f[2].trim());
                if (res < 1 || res > Protocol.MAX_RESISTANCE) throw new IllegalArgumentException("résistance hors de 1-15");
                if (sec < 1 || sec > 4 * 3600) throw new IllegalArgumentException("durée invalide");
                if (rpm < 0 || rpm > 200) throw new IllegalArgumentException("rpm hors de 0-200");
                p.steps.add(new Step(res, sec, rpm, f.length > 3 ? f[3].trim() : ""));
            } catch (IllegalArgumentException e) {  // NumberFormatException comprise
                throw new IllegalArgumentException("Ligne " + (n + 1) + " « " + line + " » : " + e.getMessage());
            }
        }
        if (p.steps.isEmpty()) throw new IllegalArgumentException("Aucune étape trouvée dans le programme");
        return p;
    }

    static int duration(String s) {
        if (!s.contains(":")) return Integer.parseInt(s);
        String[] mmss = s.split(":");
        return Integer.parseInt(mmss[0].trim()) * 60 + Integer.parseInt(mmss[1].trim());
    }

    public int totalSeconds() {
        int t = 0;
        for (Step s : steps) t += s.seconds;
        return t;
    }

    /** Index de l'étape en cours à t secondes du début, ou -1 si le programme est fini. */
    public int stepAt(int t) {
        for (int i = 0; i < steps.size(); i++) {
            t -= steps.get(i).seconds;
            if (t < 0) return i;
        }
        return -1;
    }

    /** Résistance de l'étape i avec le réglage d'intensité (décalage −/+ sur tout le programme), bornée à 1-15. */
    public int resistanceAt(int i, int offset) {
        return Math.max(1, Math.min(Protocol.MAX_RESISTANCE, steps.get(i).resistance + offset));
    }

    /** Puissance estimée de l'étape i si l'on tient le rpm conseillé. */
    public int estimatedWatts(int i, int offset) {
        int rpm = steps.get(i).rpm > 0 ? steps.get(i).rpm : FREE_RPM;
        return Protocol.estimateWatts(resistanceAt(i, offset), rpm);
    }

    /** Énergie estimée du programme en kcal (1 kJ de travail sur vélo ≈ 1 kcal dépensée). */
    public int estimatedKcal(int offset) {
        double kj = 0;
        for (int i = 0; i < steps.size(); i++) kj += estimatedWatts(i, offset) * steps.get(i).seconds / 1000.0;
        return (int) Math.round(kj);
    }

    /** Secondes écoulées avant le début de l'étape i. */
    public int stepStart(int i) {
        int t = 0;
        for (int k = 0; k < i; k++) t += steps.get(k).seconds;
        return t;
    }

    /** Consigne de rythme : +1 accélérer, -1 ralentir, 0 bon rythme (ou pas de consigne). */
    public static int hint(int targetRpm, int rpm) {
        if (targetRpm <= 0) return 0;
        if (rpm < targetRpm - RPM_TOLERANCE) return 1;
        if (rpm > targetRpm + RPM_TOLERANCE) return -1;
        return 0;
    }

    public static String mmss(int s) {
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }
}
