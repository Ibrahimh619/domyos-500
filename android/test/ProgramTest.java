import fr.domyos.test.Program;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Tests du lecteur de programmes + vérifie que les exemples de ../programmes sont valides. Lancé par build.ps1. */
public class ProgramTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static boolean fails(String text) {
        try { Program.parse(text); return false; } catch (IllegalArgumentException e) { return true; }
    }

    public static void main(String[] a) throws Exception {
        Program p = Program.parse("﻿# Nom : Test\r\n# commentaire\n\n3 ; 1:00 ; 70 ; Échauffement, doux\n8,45,0\n10\t0:30\t95\n");
        check(p.name.equals("Test"), "nom");
        check(p.steps.size() == 3, "3 étapes");
        check(p.steps.get(0).label.equals("Échauffement, doux"), "texte avec virgule");
        check(p.steps.get(1).seconds == 45 && p.steps.get(1).rpm == 0, "secondes + rpm libre");
        check(p.steps.get(2).resistance == 10 && p.steps.get(2).seconds == 30, "tabulations");
        check(p.totalSeconds() == 135, "total");
        check(p.stepAt(0) == 0 && p.stepAt(59) == 0 && p.stepAt(60) == 1 && p.stepAt(134) == 2 && p.stepAt(135) == -1, "stepAt");
        check(p.stepStart(2) == 105, "stepStart");
        check(Program.hint(90, 86) == 1 && Program.hint(90, 87) == 0 && Program.hint(90, 93) == 0
              && Program.hint(90, 94) == -1 && Program.hint(0, 30) == 0, "hint ±3");
        check(p.resistanceAt(0, 2) == 5 && p.resistanceAt(2, 9) == 15 && p.resistanceAt(0, -9) == 1, "intensité");
        check(Program.mmss(65).equals("1:05"), "mmss");
        check(p.estimatedWatts(0, 0) == fr.domyos.test.Protocol.estimateWatts(3, 70)
              && p.estimatedWatts(1, 0) == fr.domyos.test.Protocol.estimateWatts(8, Program.FREE_RPM), "puissance estimée");
        check(p.estimatedKcal(2) > p.estimatedKcal(0) && p.estimatedKcal(0) > 0, "énergie estimée");
        check(fails("16;1:00;80") && fails("5;0;80") && fails("5;1:00") && fails("x;1:00;80") && fails("# vide"), "erreurs");
        check(Program.parse("```text\n# Nom : IA\n5;1:00;80\n```").name.equals("IA"), "bloc ``` d'une IA");
        check(Program.parse("# Nombre de séries : 2\n5;60;80").name.equals("Programme"), "pas un nom");

        int n = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(Paths.get("..", "programmes"), "*.txt")) {
            for (Path f : ds) {
                Program ex = Program.parse(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
                System.out.println("  " + f.getFileName() + " : " + ex.name + ", " + ex.steps.size() + " étapes, "
                        + Program.mmss(ex.totalSeconds()));
                n++;
            }
        }
        check(n > 0, "exemples trouvés");
        System.out.println("OK - tests des programmes");
    }
}
