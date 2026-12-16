package fr.domyos.test;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Appli Domyos 500 : même interface et même protocole que le logiciel Windows,
 * plus les programmes d'entraînement, les outils de test (dans « Détails ») et la mise à jour.
 */
@SuppressWarnings({"deprecation", "MissingPermission"})
public class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder journal = new StringBuilder();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.FRANCE);

    // interface
    private TextView statusDot, statusText, statusDetail, errorText, resTargetLabel, logView, progInfo, progHint;
    private LinearLayout errorBanner, details;
    private Button connectBtn, detailsBtn, progBtn, updateBtn;
    private CheckBox updateDisplay;
    private Ui.ResistanceBar resBar;
    private Ui.LiveChart chart;
    private final TextView[] values = new TextView[8];  // puissance, cadence, vitesse, résistance, temps, distance, kcal, cardio
    private String state = "Déconnecté";

    // séance
    private boolean manualDisconnect, resistanceSynced;
    private int statSamples, statWattsMax, statKcal;
    private double statDuration, statDistance, statWattsSum;

    // Bluetooth
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar, notifyChar;
    private final Semaphore writeDone = new Semaphore(0), replied = new Semaphore(0);
    private final Protocol.Reassembler reassembler = new Protocol.Reassembler();
    private volatile boolean running, sweeping;
    private volatile int wantedResistance = -1, target = 5, initRequest = 0;
    private volatile Protocol.Data last;
    private long startedAt;
    private int packets;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        adapter = ((BluetoothManager) getSystemService(BLUETOOTH_SERVICE)).getAdapter();
        String[] perms = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        requestPermissions(perms, 1);
        log("Appli Domyos " + versionName() + " - " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE);
        Updater.checkInBackground(this, false);
    }

    String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "?"; }
    }

    // ---------------------------------------------------------------- briques d'interface
    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    Button flatButton(String s, int bg) {
        Button bt = new Button(this);
        bt.setText(s);
        bt.setAllCaps(false);
        bt.setTextColor(Ui.TEXT);
        bt.setTypeface(Typeface.DEFAULT_BOLD);
        bt.setBackground(Ui.box(bg, 0, 8));
        bt.setStateListAnimator(null);
        return bt;
    }

    private LinearLayout hbox() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout card(LinearLayout parent, int padDp) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.box(Ui.CARD, Ui.BORDER, 10));
        c.setPadding(Ui.dp(padDp), Ui.dp(padDp - 2), Ui.dp(padDp), Ui.dp(padDp - 2));
        if (parent != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = Ui.dp(10);
            parent.addView(c, lp);
        }
        return c;
    }

    private static LinearLayout.LayoutParams weight(float w, int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, w);
        lp.leftMargin = Ui.dp(leftDp);
        lp.rightMargin = Ui.dp(rightDp);
        return lp;
    }

    private Button addButton(LinearLayout row, String s, int bg, View.OnClickListener l) {
        Button bt = flatButton(s, bg);
        bt.setOnClickListener(l);
        row.addView(bt, weight(1, 3, 3));
        return bt;
    }

    private void buildUi() {
        Ui.density = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(14));
        scroll.addView(root);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(scroll);
        programView = buildProgramView();
        frame.addView(programView);
        setContentView(frame);

        // --- en-tête : titre + état de connexion ---
        LinearLayout header = hbox();
        header.addView(text("DOMYOS 500", 18, Ui.TEXT, true));
        LinearLayout pill = hbox();
        pill.setBackground(Ui.box(Ui.CARD, Ui.BORDER, 20));
        pill.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(12), Ui.dp(4));
        statusDot = text("●", 11, Ui.DIM, false);
        statusText = text("Déconnecté", 12, Ui.MUTED, true);
        pill.addView(statusDot);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.leftMargin = Ui.dp(6);
        pill.addView(statusText, sp);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.leftMargin = Ui.dp(12);
        header.addView(pill, pl);
        header.addView(new View(this), weight(1, 0, 0));
        updateBtn = flatButton("⟳ Mise à jour", Ui.SURFACE);
        updateBtn.setTextSize(12);
        updateBtn.setTextColor(Ui.MUTED);
        updateBtn.setOnClickListener(v -> Updater.checkInBackground(this, true));
        header.addView(updateBtn, new LinearLayout.LayoutParams(-2, Ui.dp(40)));
        root.addView(header);

        statusDetail = text("", 12, Ui.MUTED, false);
        statusDetail.setPadding(0, Ui.dp(4), 0, Ui.dp(8));
        root.addView(statusDetail);

        LinearLayout actions = hbox();
        connectBtn = flatButton("Connecter", Ui.PRIMARY);
        connectBtn.setOnClickListener(v -> onConnectClick());
        actions.addView(connectBtn, weight(2, 0, 4));
        detailsBtn = flatButton("Détails ▸", Ui.SURFACE);
        detailsBtn.setTextColor(Ui.MUTED);
        detailsBtn.setOnClickListener(v -> toggleDetails());
        actions.addView(detailsBtn, weight(1, 4, 0));
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.bottomMargin = Ui.dp(10);
        root.addView(actions, al);

        // --- bandeau d'erreur (masqué par défaut) ---
        errorBanner = hbox();
        errorBanner.setBackground(Ui.box(Ui.ERROR_BG, Ui.ERROR, 8));
        errorBanner.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(6), Ui.dp(8));
        errorText = text("", 13, Ui.ERROR_TEXT, false);
        errorBanner.addView(errorText, weight(1, 0, 0));
        TextView close = text("✕", 16, Ui.ERROR_TEXT, true);
        close.setPadding(Ui.dp(10), 0, Ui.dp(6), 0);
        close.setOnClickListener(v -> errorBanner.setVisibility(View.GONE));
        errorBanner.addView(close);
        errorBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(-1, -2);
        el.bottomMargin = Ui.dp(10);
        root.addView(errorBanner, el);

        // --- 4 indicateurs principaux (2 x 2 sur téléphone) ---
        String[][] hero = {{"PUISSANCE", "W"}, {"CADENCE", "tr/min"}, {"VITESSE", "km/h"},
                {"RÉSISTANCE", "/ " + Protocol.MAX_RESISTANCE}};
        int[] heroColors = {Ui.WATTS, Ui.CADENCE, Ui.SPEED, Ui.RES};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = hbox();
            for (int c = 0; c < 2; c++) {
                int i = r * 2 + c;
                LinearLayout cardV = card(null, 12);
                cardV.setGravity(Gravity.CENTER_HORIZONTAL);
                cardV.addView(text(hero[i][0], 11, Ui.MUTED, true));
                values[i] = text("—", 40, heroColors[i], true);
                cardV.addView(values[i]);
                cardV.addView(text(hero[i][1], 12, Ui.DIM, true));
                row.addView(cardV, weight(1, c == 0 ? 0 : 5, c == 0 ? 5 : 0));
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.bottomMargin = Ui.dp(10);
            root.addView(row, rl);
        }

        // --- indicateurs secondaires ---
        String[][] sub = {{"TEMPS", ""}, {"DISTANCE", "km"}, {"CALORIES", "kcal"}, {"CARDIO", "bpm"}};
        LinearLayout subRow = hbox();
        for (int i = 0; i < 4; i++) {
            LinearLayout cardV = card(null, 8);
            cardV.addView(text(sub[i][0], 10, Ui.MUTED, true));
            values[4 + i] = text("—", 19, Ui.TEXT, true);
            cardV.addView(values[4 + i]);
            if (!sub[i][1].isEmpty()) cardV.addView(text(sub[i][1], 10, Ui.DIM, false));
            subRow.addView(cardV, weight(1, i == 0 ? 0 : 3, i == 3 ? 0 : 3));
        }
        LinearLayout.LayoutParams srl = new LinearLayout.LayoutParams(-1, -2);
        srl.bottomMargin = Ui.dp(10);
        root.addView(subRow, srl);

        // --- résistance : gros boutons − / + et barre cliquable ---
        LinearLayout resCard = card(root, 14);
        LinearLayout resHdr = hbox();
        resHdr.addView(text("RÉSISTANCE", 11, Ui.MUTED, true));
        resTargetLabel = text("Niveau 5 / " + Protocol.MAX_RESISTANCE, 14, Ui.RES, true);
        resTargetLabel.setPadding(Ui.dp(10), 0, 0, 0);
        resHdr.addView(resTargetLabel);
        resCard.addView(resHdr);
        LinearLayout resCtrl = hbox();
        resCtrl.setPadding(0, Ui.dp(8), 0, 0);
        Button minus = flatButton("−", Ui.SURFACE);
        minus.setTextSize(24);
        minus.setOnClickListener(v -> setTarget(target - 1));
        resCtrl.addView(minus, new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(52)));
        resBar = new Ui.ResistanceBar(this, this::setTarget);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, Ui.dp(40), 1);
        bl.leftMargin = Ui.dp(12);
        bl.rightMargin = Ui.dp(12);
        resCtrl.addView(resBar, bl);
        Button plus = flatButton("+", Ui.SURFACE);
        plus.setTextSize(24);
        plus.setOnClickListener(v -> setTarget(target + 1));
        resCtrl.addView(plus, new LinearLayout.LayoutParams(Ui.dp(56), Ui.dp(52)));
        resCard.addView(resCtrl);

        // --- programme d'entraînement ---
        LinearLayout progCard = card(root, 14);
        progCard.addView(text("PROGRAMME", 11, Ui.MUTED, true));
        progInfo = text("Aucun programme chargé", 14, Ui.TEXT, false);
        progInfo.setPadding(0, Ui.dp(4), 0, Ui.dp(4));
        progCard.addView(progInfo);
        progHint = text("", 28, Ui.MUTED, true);
        progHint.setGravity(Gravity.CENTER);
        progCard.addView(progHint);
        LinearLayout progRow = hbox();
        addButton(progRow, "Fichier", Ui.SURFACE, v -> pickProgram());
        addButton(progRow, "Coller", Ui.SURFACE, v -> pasteProgram());
        progBtn = addButton(progRow, "▶ Démarrer", Ui.PRIMARY, v -> toggleProgram());
        progCard.addView(progRow);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
        ol.topMargin = Ui.dp(8);
        progCard.addView(offsetRow(), ol);

        // --- graphique des 2 dernières minutes ---
        LinearLayout chartCard = card(root, 14);
        LinearLayout chartHdr = hbox();
        chartHdr.addView(text("2 DERNIÈRES MINUTES", 11, Ui.MUTED, true), weight(1, 0, 0));
        chartHdr.addView(text("● W  ", 11, Ui.WATTS, true));
        chartHdr.addView(text("● tr/min", 11, Ui.CADENCE, true));
        chartCard.addView(chartHdr);
        chart = new Ui.LiveChart(this);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, Ui.dp(180));
        cl.topMargin = Ui.dp(6);
        chartCard.addView(chart, cl);

        // --- Détails : outils de test, mise à jour, journal technique (caché par défaut) ---
        details = card(root, 10);
        details.setVisibility(View.GONE);
        details.addView(text("OUTILS", 11, Ui.MUTED, true));
        LinearLayout t1 = hbox();
        addButton(t1, "Mettre à jour", Ui.PRIMARY, v -> Updater.checkInBackground(this, true));
        addButton(t1, "Partager le journal", Ui.SURFACE, v -> share());
        details.addView(t1);
        LinearLayout t2 = hbox();
        addButton(t2, "Balayage 1→15", Ui.SURFACE, v -> sweep());
        addButton(t2, "Init + Start", Ui.SURFACE, v -> { initRequest = 1; log("TEST : init + start demandé"); });
        addButton(t2, "Init courte", Ui.SURFACE, v -> { initRequest = 2; log("TEST : init courte demandée"); });
        LinearLayout.LayoutParams t2l = new LinearLayout.LayoutParams(-1, -2);
        t2l.topMargin = Ui.dp(6);
        details.addView(t2, t2l);
        updateDisplay = new CheckBox(this);
        updateDisplay.setText("Envoyer nos valeurs à l'écran de la console");
        updateDisplay.setTextColor(Ui.MUTED);
        updateDisplay.setButtonTintList(ColorStateList.valueOf(Ui.PRIMARY));
        updateDisplay.setChecked(true);
        details.addView(updateDisplay);
        details.addView(text("Version " + versionName(), 11, Ui.DIM, false));
        logView = text("", 10, Ui.MUTED, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setBackground(Ui.box(Ui.LOG_BG, 0, 6));
        logView.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = Ui.dp(6);
        details.addView(logView, ll);
    }

    private void toggleDetails() {
        boolean show = details.getVisibility() != View.VISIBLE;
        details.setVisibility(show ? View.VISIBLE : View.GONE);
        detailsBtn.setText(show ? "Détails ▾" : "Détails ▸");
        detailsBtn.setTextColor(show ? Ui.TEXT : Ui.MUTED);
    }

    /** État de connexion affiché dans la pastille, le bouton et le bandeau d'erreur (appelable depuis tout fil). */
    private void setState(String st, String error) {
        log("ÉTAT : " + st + (error.isEmpty() ? "" : " - " + error));
        ui.post(() -> {
            state = st;
            int color = st.equals("Connecté") ? Ui.OK : st.equals("Erreur") ? Ui.ERROR
                    : st.equals("Déconnecté") ? Ui.DIM : Ui.WARN;
            statusDot.setTextColor(color);
            statusText.setTextColor(st.equals("Déconnecté") ? Ui.MUTED : color);
            statusText.setText(st);
            boolean busy = st.equals("Recherche…") || st.equals("Connexion…");
            connectBtn.setText(st.equals("Connecté") ? "Déconnecter" : busy ? "Annuler" : "Connecter");
            connectBtn.setBackground(Ui.box(st.equals("Connecté") ? Ui.DANGER : busy ? Ui.SURFACE : Ui.PRIMARY, 0, 8));
            if (!error.isEmpty()) { errorText.setText(error); errorBanner.setVisibility(View.VISIBLE); }
            else if (!st.equals("Erreur")) errorBanner.setVisibility(View.GONE);
        });
    }

    /** Détail de ce qui se passe (sous la pastille) + journal. */
    private void setStatus(String s) { ui.post(() -> statusDetail.setText(s)); log("ÉTAT : " + s); }

    /** Vérification au démarrage : une version plus récente existe, le bouton du haut le signale. */
    void onUpdateAvailable(int version) {
        updateBtn.setText("⬇ Version " + version);
        updateBtn.setTextColor(Ui.TEXT);
        updateBtn.setBackground(Ui.box(Ui.PRIMARY, 0, 8));
        setStatus("Nouvelle version " + version + " disponible : appuyez sur le bouton bleu en haut");
    }

    /** Message de la mise à jour (appelable depuis tout fil). */
    void notice(String s) { setStatus(s); }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        Updater.handleStatus(this, i);
    }

    private void log(String s) {
        String line = clock.format(new Date()) + " " + s + "\n";
        synchronized (journal) {
            journal.append(line);
            try {
                if (journalFile == null) {
                    java.io.File f = new java.io.File(getExternalFilesDir(null), "journal-"
                            + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.FRANCE).format(new Date()) + ".txt");
                    journalFile = new java.io.FileWriter(f, true);
                    journal.append("Journal complet : ").append(f.getAbsolutePath()).append("\n");
                }
                journalFile.write(line);
                journalFile.flush();
            } catch (java.io.IOException ignored) { }
        }
        ui.post(() -> {
            if (logView == null) return;
            logView.append(line);
            CharSequence all = logView.getText();  // coupe par longueur : getLineCount() vaut 0 quand le journal est caché
            if (all.length() > 30_000) logView.setText(all.subSequence(all.length() - 15_000, all.length()));
        });
    }

    private java.io.Writer journalFile;

    private void setTarget(int level) {
        target = Math.max(1, Math.min(Protocol.MAX_RESISTANCE, level));
        showTarget();
        wantedResistance = target;
    }

    private void showTarget() {
        resTargetLabel.setText("Niveau " + target + " / " + Protocol.MAX_RESISTANCE);
        resBar.setLevel(target);
    }

    private void sweep() {
        if (sweeping) { sweeping = false; return; }
        sweeping = true;
        log("TEST : balayage de la résistance 1→15, un niveau toutes les 5 s (rappuyer pour arrêter)");
        new Thread(() -> {
            for (int lvl = 1; lvl <= Protocol.MAX_RESISTANCE && sweeping; lvl++) {
                int l = lvl;
                ui.post(() -> setTarget(l));
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                Protocol.Data d = last;
                log("TEST : voulu " + l + " / lu sur la console " + (d == null ? "?" : d.resistance));
            }
            sweeping = false;
        }).start();
    }

    // ---------------------------------------------------------------- séance : affichage et résumé
    private void resetSession() {
        statSamples = statWattsMax = statKcal = 0;
        statDuration = statDistance = statWattsSum = 0;
        resistanceSynced = false;
        last = null;
        for (TextView v : values) v.setText("—");
        values[7].setTextColor(Ui.TEXT);
        chart.clear();
    }

    private void show(Protocol.Data d) {
        double el = (System.currentTimeMillis() - startedAt) / 1000.0;
        ui.post(() -> {
            values[0].setText("" + d.watts());
            values[1].setText("" + d.cadence);
            values[2].setText(String.format(Locale.FRANCE, "%.1f", d.speed));
            values[3].setText("" + d.resistance);
            values[4].setText(Program.mmss((int) el));
            values[5].setText(String.format(Locale.FRANCE, "%.2f", d.distance));
            values[6].setText("" + d.kcal);
            values[7].setText(d.heart == 0 ? "—" : "" + d.heart);
            values[7].setTextColor(d.heart == 0 ? Ui.DIM : Ui.HEART);
            if (!resistanceSynced) {  // au départ, la consigne reprend le niveau de la console
                resistanceSynced = true;
                target = d.resistance;
                showTarget();
            }
            statSamples++;
            statDuration = Math.max(statDuration, el);
            statDistance = Math.max(statDistance, d.distance);
            statKcal = Math.max(statKcal, d.kcal);
            statWattsSum += d.watts();
            statWattsMax = Math.max(statWattsMax, d.watts());
            chart.add(el, d.watts(), d.cadence);
        });
    }

    /** Résumé de séance, une seule fois par séance (appel sur le fil de l'interface). */
    private void showSummary() {
        if (statSamples == 0 || isFinishing()) return;
        String msg = "Durée : " + Program.mmss((int) statDuration)
                + "\nDistance : " + String.format(Locale.FRANCE, "%.2f km", statDistance)
                + "\nCalories : " + statKcal + " kcal"
                + "\nPuissance moyenne : " + Math.round(statWattsSum / statSamples) + " W"
                + "\nPuissance maximale : " + statWattsMax + " W";
        statSamples = 0;
        log("RÉSUMÉ : " + msg.replace("\n", " | "));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Résumé de la séance").setMessage(msg).setPositiveButton("Fermer", null).show();
    }

    // ---------------------------------------------------------------- programmes d'entraînement
    private static final int PICK_PROGRAM = 42;
    private Program program;
    private boolean progRunning, progPaused, progAutoPaused;
    private double progElapsed;            // secondes de programme effectuées (sans les pauses)
    private long progLastTick, idleSince;  // horloge du dernier passage ; début de l'arrêt de pédalage (0 = pédale)
    private int progStep = -1;
    // statistiques de la séance programme
    private double progWattsSum, progPausedS;
    private int progWattsN, progRhythmTicks, progGoodTicks, progPauses;
    private volatile long lastDataMs;
    private android.media.ToneGenerator tone;

    private void pickProgram() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");  // un .txt peut arriver avec un type MIME quelconque
        startActivityForResult(i, PICK_PROGRAM);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != PICK_PROGRAM || res != RESULT_OK || data == null || data.getData() == null) return;
        try (java.io.InputStream in = getContentResolver().openInputStream(data.getData())) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > 200_000) throw new java.io.IOException("fichier trop gros pour un programme");
            }
            loadProgram(new String(out.toByteArray(), "UTF-8"));
        } catch (Exception e) {
            progInfo.setText("Lecture du fichier impossible : " + e.getMessage());
        }
    }

    private void pasteProgram() {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        android.content.ClipData c = cm.getPrimaryClip();
        if (c == null || c.getItemCount() == 0) { progInfo.setText("Presse-papiers vide : copiez d'abord le programme"); return; }
        loadProgram(c.getItemAt(0).coerceToText(this).toString());
    }

    private void loadProgram(String text) {
        if (progRunning) stopProgram("Programme précédent arrêté");
        try {
            program = Program.parse(text);
            setOffset(0);
            log("Programme chargé : " + program.name + " (" + program.steps.size() + " étapes)");
        } catch (IllegalArgumentException e) {
            program = null;
            progInfo.setText("Programme invalide :\n" + e.getMessage());
        }
    }

    /** Résumé du programme chargé (carte de l'écran principal), avant le départ. */
    private void showProgramSummary() {
        if (program == null) return;
        Program.Step s = program.steps.get(0);
        progInfo.setText(program.name + " — " + program.steps.size() + " étapes, "
                + Program.mmss(program.totalSeconds()) + ", ≈ " + program.estimatedKcal(progOffset) + " kcal"
                + "\n1re étape : résistance " + program.resistanceAt(0, progOffset)
                + ", " + Program.mmss(s.seconds) + (s.rpm > 0 ? ", " + s.rpm + " tr/min" : ""));
    }

    /** Démarrer, ou si le programme tourne déjà : afficher son écran. */
    private void toggleProgram() {
        if (progRunning) { showProgramView(true); return; }
        if (program == null) { progInfo.setText("Chargez d'abord un programme (Fichier ou Coller)"); return; }
        progRunning = true;
        progPaused = progAutoPaused = false;
        progElapsed = progWattsSum = progPausedS = 0;
        progWattsN = progRhythmTicks = progGoodTicks = progPauses = 0;
        progLastTick = System.currentTimeMillis();
        idleSince = progLastTick - Program.AUTO_PAUSE_MS;  // sans pédalage au départ : pause auto immédiate
        progStep = -1;
        pvChart.power.clear();
        pvPauseBtn.setText("⏸ Pause");
        pvPauseBtn.setBackground(Ui.box(Ui.SURFACE, 0, 8));
        progBtn.setText("Voir le programme");
        log("PROGRAMME démarré : " + program.name + ", intensité " + offsetText());
        showProgramView(true);
        ui.post(progTick);
    }

    private void stopProgram(String msg) {
        progRunning = progPaused = false;
        ui.removeCallbacks(progTick);
        progBtn.setText("▶ Démarrer");
        progHint.setText("");
        progInfo.setText(msg + (program != null ? " — " + program.name : ""));
        pvStep.setText(msg);
        pvHint.setText("");
        pvRpm.setText("");
        pvNext.setText("");
        pvStopBtn.setVisibility(View.GONE);
        pvPauseBtn.setVisibility(View.GONE);
        log("PROGRAMME : " + msg + " (" + Program.mmss((int) progElapsed) + " effectuées, " + progPauses + " pause(s))");
    }

    /** manual = bouton Pause ; sinon pause automatique (reprend toute seule quand on pédale). */
    private void pauseProgram(boolean manual, String why) {
        if (!progRunning || progPaused) return;
        progPaused = true;
        progAutoPaused = !manual;
        progPauses++;
        pvPauseBtn.setText("▶ Reprendre");
        pvPauseBtn.setBackground(Ui.box(Ui.PRIMARY, 0, 8));
        log("PROGRAMME en pause : " + why);
        beep();
        progTick.run();  // affichage immédiat
    }

    private void resumeProgram(String why) {
        if (!progRunning || !progPaused) return;
        progPaused = progAutoPaused = false;
        idleSince = 0;
        progLastTick = System.currentTimeMillis();
        pvPauseBtn.setText("⏸ Pause");
        pvPauseBtn.setBackground(Ui.box(Ui.SURFACE, 0, 8));
        if (progStep >= 0) setTarget(program.resistanceAt(progStep, progOffset));  // console rallumée ou −/+ pendant la pause
        log("PROGRAMME reprise : " + why);
        beep();
    }

    // --- intensité : décalage de résistance appliqué à toutes les étapes ---
    private int progOffset;
    private final java.util.List<TextView> offsetLabels = new java.util.ArrayList<>();

    private String offsetText() { return progOffset > 0 ? "+" + progOffset : "" + progOffset; }

    private void setOffset(int o) {
        progOffset = Math.max(-(Protocol.MAX_RESISTANCE - 1), Math.min(Protocol.MAX_RESISTANCE - 1, o));
        for (TextView l : offsetLabels) l.setText(offsetText());
        pvChart.offset = progOffset;
        pvChart.invalidate();
        buildStepList();
        if (progRunning && progStep >= 0) {  // en cours : la nouvelle résistance s'applique tout de suite
            setTarget(program.resistanceAt(progStep, progOffset));
            log("PROGRAMME intensité " + offsetText() + " -> résistance " + target);
        } else {
            showProgramSummary();
        }
    }

    /** Ligne « Intensité  −  +1  + » (présente sur l'écran principal et sur l'écran du programme). */
    private LinearLayout offsetRow() {
        LinearLayout row = hbox();
        TextView title = text("Intensité du programme\n(résistance de toutes les étapes)", 12, Ui.MUTED, false);
        row.addView(title, weight(1, 0, 0));
        Button minus = flatButton("−", Ui.SURFACE);
        minus.setTextSize(22);
        minus.setOnClickListener(v -> setOffset(progOffset - 1));
        row.addView(minus, new LinearLayout.LayoutParams(Ui.dp(52), Ui.dp(46)));
        TextView label = text("0", 20, Ui.RES, true);
        label.setGravity(Gravity.CENTER);
        offsetLabels.add(label);
        row.addView(label, new LinearLayout.LayoutParams(Ui.dp(52), -2));
        Button plus = flatButton("+", Ui.SURFACE);
        plus.setTextSize(22);
        plus.setOnClickListener(v -> setOffset(progOffset + 1));
        row.addView(plus, new LinearLayout.LayoutParams(Ui.dp(52), Ui.dp(46)));
        return row;
    }

    // --- écran dédié au programme ---
    private View programView;
    private TextView pvName, pvTime, pvStep, pvRes, pvStepLeft, pvHint, pvRpm, pvNext;
    private TextView sElapsed, sLeft, sTargetW, sNowW, sAvgW, sKcal, sRhythm, sPauses, sCadence, sSpeed, sHeart, sResRead;
    private LinearLayout pvSteps;
    private final java.util.List<TextView> stepRows = new java.util.ArrayList<>();
    private android.widget.ProgressBar pvStepBar;
    private Ui.ProgramChart pvChart;
    private Button pvStopBtn, pvPauseBtn;

    /** Ligne « libellé ........ valeur » d'une carte de statistiques ; renvoie la valeur à mettre à jour. */
    private TextView statRow(LinearLayout parent, String label, int color) {
        LinearLayout row = hbox();
        row.setPadding(0, Ui.dp(3), 0, Ui.dp(3));
        row.addView(text(label, 13, Ui.MUTED, false), weight(1, 0, 0));
        TextView v = text("—", 15, color, true);
        row.addView(v);
        parent.addView(row);
        return v;
    }

    private View buildProgramView() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        sv.setClickable(true);  // les touchers ne traversent pas vers l'écran principal
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(14));
        sv.addView(root);

        LinearLayout top = hbox();
        Button back = flatButton("← Retour", Ui.SURFACE);
        back.setOnClickListener(v -> showProgramView(false));
        top.addView(back, new LinearLayout.LayoutParams(-2, -2));
        pvName = text("", 16, Ui.TEXT, true);
        pvName.setPadding(Ui.dp(12), 0, 0, 0);
        top.addView(pvName, weight(1, 0, 0));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.bottomMargin = Ui.dp(10);
        root.addView(top, tl);

        // graphique détaillé
        LinearLayout prog = card(root, 12);
        LinearLayout ph = hbox();
        ph.addView(text("PROGRESSION", 11, Ui.MUTED, true), weight(1, 0, 0));
        pvTime = text("", 13, Ui.TEXT, true);
        ph.addView(pvTime);
        prog.addView(ph);
        pvChart = new Ui.ProgramChart(this);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, Ui.dp(230));
        pl.topMargin = Ui.dp(6);
        prog.addView(pvChart, pl);
        LinearLayout legend = hbox();
        legend.setPadding(0, Ui.dp(6), 0, 0);
        legend.addView(text("▮ résistance (gauche)  ", 11, Ui.RES, true));
        legend.addView(text("┄ W prévus  ─ W réels (droite)", 11, Ui.WATTS, true));
        prog.addView(legend);

        // étape en cours
        LinearLayout step = card(root, 14);
        pvStep = text("", 15, Ui.TEXT, true);
        step.addView(pvStep);
        LinearLayout big = hbox();
        LinearLayout resBox = new LinearLayout(this);
        resBox.setOrientation(LinearLayout.VERTICAL);
        resBox.setGravity(Gravity.CENTER_HORIZONTAL);
        resBox.addView(text("RÉSISTANCE", 11, Ui.MUTED, true));
        pvRes = text("—", 48, Ui.RES, true);
        resBox.addView(pvRes);
        big.addView(resBox, weight(1, 0, 0));
        LinearLayout leftBox = new LinearLayout(this);
        leftBox.setOrientation(LinearLayout.VERTICAL);
        leftBox.setGravity(Gravity.CENTER_HORIZONTAL);
        leftBox.addView(text("RESTE DANS L'ÉTAPE", 11, Ui.MUTED, true));
        pvStepLeft = text("—", 48, Ui.TEXT, true);
        leftBox.addView(pvStepLeft);
        big.addView(leftBox, weight(1, 0, 0));
        step.addView(big);
        pvStepBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pvStepBar.setMax(1000);
        pvStepBar.setProgressTintList(ColorStateList.valueOf(Ui.RES));
        step.addView(pvStepBar, new LinearLayout.LayoutParams(-1, Ui.dp(10)));
        pvNext = text("", 13, Ui.MUTED, false);
        pvNext.setPadding(0, Ui.dp(6), 0, 0);
        step.addView(pvNext);

        // consigne de rythme
        LinearLayout rhythm = card(root, 14);
        rhythm.setGravity(Gravity.CENTER_HORIZONTAL);
        rhythm.addView(text("RYTHME (±" + Program.RPM_TOLERANCE + " tr/min)", 11, Ui.MUTED, true));
        pvHint = text("", 36, Ui.MUTED, true);
        pvHint.setGravity(Gravity.CENTER);
        rhythm.addView(pvHint);
        pvRpm = text("", 18, Ui.TEXT, true);
        pvRpm.setGravity(Gravity.CENTER);
        rhythm.addView(pvRpm);

        // pause / arrêt
        LinearLayout ctrl = hbox();
        pvPauseBtn = flatButton("⏸ Pause", Ui.SURFACE);
        pvPauseBtn.setOnClickListener(v -> {
            if (progPaused) resumeProgram("bouton Reprendre"); else pauseProgram(true, "bouton Pause");
        });
        ctrl.addView(pvPauseBtn, new LinearLayout.LayoutParams(0, Ui.dp(52), 1));
        pvStopBtn = flatButton("■ Arrêter", Ui.DANGER);
        pvStopBtn.setOnClickListener(v -> stopProgram("Programme arrêté"));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, Ui.dp(52), 1);
        sl.leftMargin = Ui.dp(8);
        ctrl.addView(pvStopBtn, sl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.bottomMargin = Ui.dp(10);
        root.addView(ctrl, cl);

        // détails chiffrés
        LinearLayout stats = card(root, 14);
        stats.addView(text("DÉTAILS DE LA SÉANCE", 11, Ui.MUTED, true));
        sElapsed = statRow(stats, "Temps effectué", Ui.TEXT);
        sLeft = statRow(stats, "Temps restant", Ui.TEXT);
        sTargetW = statRow(stats, "Puissance prévue (étape, au rpm conseillé)", Ui.WATTS);
        sNowW = statRow(stats, "Puissance actuelle (estimée)", Ui.WATTS);
        sAvgW = statRow(stats, "Puissance moyenne du programme", Ui.WATTS);
        sKcal = statRow(stats, "Énergie : faite / prévue", Ui.TEXT);
        sCadence = statRow(stats, "Cadence", Ui.CADENCE);
        sSpeed = statRow(stats, "Vitesse", Ui.SPEED);
        sResRead = statRow(stats, "Résistance lue sur la console", Ui.RES);
        sHeart = statRow(stats, "Cardio", Ui.HEART);
        sRhythm = statRow(stats, "Temps dans le bon rythme", Ui.OK);
        sPauses = statRow(stats, "Pauses", Ui.TEXT);

        // intensité
        LinearLayout inten = card(root, 12);
        inten.addView(offsetRow());

        // liste des étapes
        LinearLayout list = card(root, 12);
        list.addView(text("ÉTAPES  (n° · texte · durée · résistance · rpm · W prévus)", 11, Ui.MUTED, true));
        pvSteps = new LinearLayout(this);
        pvSteps.setOrientation(LinearLayout.VERTICAL);
        list.addView(pvSteps);

        sv.setVisibility(View.GONE);
        return sv;
    }

    /** (Re)construit la liste des étapes avec l'intensité actuelle. */
    private void buildStepList() {
        pvSteps.removeAllViews();
        stepRows.clear();
        if (program == null) return;
        for (int i = 0; i < program.steps.size(); i++) {
            Program.Step s = program.steps.get(i);
            String label = s.label.length() > 16 ? s.label.substring(0, 15) + "…" : s.label;
            TextView row = text(String.format(Locale.FRANCE, "%2d  %-16s %5s  R%-2d %4s  %3d W", i + 1, label,
                    Program.mmss(s.seconds), program.resistanceAt(i, progOffset),
                    s.rpm > 0 ? "" + s.rpm : "libre", program.estimatedWatts(i, progOffset)), 12, Ui.MUTED, false);
            row.setTypeface(Typeface.MONOSPACE);
            row.setPadding(Ui.dp(6), Ui.dp(3), Ui.dp(6), Ui.dp(3));
            pvSteps.addView(row);
            stepRows.add(row);
        }
        highlightStep(progStep);
    }

    private void highlightStep(int current) {
        for (int i = 0; i < stepRows.size(); i++) {
            TextView r = stepRows.get(i);
            r.setTextColor(i == current ? Ui.TEXT : i < current ? Ui.DIM : Ui.MUTED);
            r.setTypeface(Typeface.MONOSPACE, i == current ? Typeface.BOLD : Typeface.NORMAL);
            r.setBackground(i == current ? Ui.box(Ui.RES_PAST, Ui.RES, 6) : null);
        }
    }

    private void showProgramView(boolean show) {
        programView.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && program != null) {
            pvName.setText(program.name);
            pvChart.program = program;
            pvChart.invalidate();
            pvStopBtn.setVisibility(progRunning ? View.VISIBLE : View.GONE);
            pvPauseBtn.setVisibility(progRunning ? View.VISIBLE : View.GONE);
            if (stepRows.size() != program.steps.size()) buildStepList();
        }
    }

    @Override
    public void onBackPressed() {
        if (programView != null && programView.getVisibility() == View.VISIBLE) showProgramView(false);
        else super.onBackPressed();
    }

    private void beep() {
        try {
            if (tone == null) tone = new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90);
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 400);
        } catch (RuntimeException ignored) { }  // pas de son disponible : on continue sans bip
    }

    private final Runnable progTick = new Runnable() {
        @Override
        public void run() {
            ui.removeCallbacks(this);
            if (!progRunning || program == null) return;
            long now = System.currentTimeMillis();
            Protocol.Data d = last;
            boolean fresh = d != null && now - lastDataMs < Program.AUTO_PAUSE_MS;
            boolean pedaling = fresh && d.cadence > 0 && d.speed > 0;  // les deux, au cas où l'un resterait figé

            // pause automatique : seulement si le vélo a déjà envoyé des données (connecté)
            if (d != null && !progPaused) {
                if (pedaling) idleSince = 0;
                else if (idleSince == 0) idleSince = now;
                else if (now - idleSince >= Program.AUTO_PAUSE_MS) {
                    pauseProgram(false, fresh ? "vous ne pédalez plus" : "plus de données du vélo");
                    return;
                }
            }
            if (progPaused && progAutoPaused && pedaling) resumeProgram("vous pédalez à nouveau");

            double dt = Math.min(2, (now - progLastTick) / 1000.0);  // borne si le téléphone a dormi
            progLastTick = now;
            if (progPaused) progPausedS += dt; else progElapsed += dt;

            int t = (int) progElapsed;
            int i = program.stepAt(t);
            if (i < 0) {
                pvChart.elapsed = program.totalSeconds();
                pvChart.invalidate();
                pvTime.setText(Program.mmss(program.totalSeconds()) + " / " + Program.mmss(program.totalSeconds()));
                highlightStep(program.steps.size());
                stopProgram("Programme terminé, bravo !");
                beep();
                return;
            }
            Program.Step s = program.steps.get(i);
            int res = program.resistanceAt(i, progOffset);
            if (i != progStep) {
                progStep = i;
                setTarget(res);
                highlightStep(i);
                log("PROGRAMME étape " + (i + 1) + " : résistance " + res + " (intensité " + offsetText() + "), "
                        + Program.mmss(s.seconds) + ", " + s.rpm + " tr/min " + s.label);
                if (i > 0) beep();
            }

            // statistiques (hors pause)
            int h = 0;
            if (!progPaused && fresh) {
                progWattsSum += d.watts() * dt;
                progWattsN++;
                pvChart.power.add(new double[]{progElapsed, d.watts()});
                if (s.rpm > 0) {
                    h = Program.hint(s.rpm, d.cadence);
                    progRhythmTicks++;
                    if (h == 0) progGoodTicks++;
                }
            }

            int left = program.stepStart(i) + s.seconds - t;
            String next = i + 1 < program.steps.size()
                    ? "Ensuite : résistance " + program.resistanceAt(i + 1, progOffset)
                      + (program.steps.get(i + 1).rpm > 0 ? ", " + program.steps.get(i + 1).rpm + " tr/min" : "")
                      + (program.steps.get(i + 1).label.isEmpty() ? "" : " — " + program.steps.get(i + 1).label)
                    : "Dernière étape";
            String stepTitle = "Étape " + (i + 1) + "/" + program.steps.size() + (s.label.isEmpty() ? "" : " · " + s.label);

            // carte de l'écran principal
            progInfo.setText(program.name + " — " + stepTitle + "\nRésistance " + res + " · encore " + Program.mmss(left)
                    + " · fin dans " + Program.mmss(program.totalSeconds() - t) + "\n" + next);
            // écran du programme
            pvTime.setText(Program.mmss(t) + " / " + Program.mmss(program.totalSeconds()));
            pvChart.elapsed = progElapsed;
            pvChart.invalidate();
            pvStep.setText(stepTitle);
            pvRes.setText("" + res);
            pvStepLeft.setText(Program.mmss(left));
            pvStepBar.setProgress((int) (1000 * (progElapsed - program.stepStart(i)) / s.seconds));
            pvNext.setText(next);

            sElapsed.setText(Program.mmss(t) + " (" + Math.round(100.0 * progElapsed / program.totalSeconds()) + " %)");
            sLeft.setText(Program.mmss(program.totalSeconds() - t));
            sTargetW.setText("≈ " + program.estimatedWatts(i, progOffset) + " W");
            sNowW.setText(fresh ? d.watts() + " W" : "—");
            sAvgW.setText(progElapsed >= 1 ? Math.round(progWattsSum / progElapsed) + " W" : "—");
            sKcal.setText("≈ " + Math.round(progWattsSum / 1000) + " / " + program.estimatedKcal(progOffset) + " kcal");
            sCadence.setText(fresh ? d.cadence + (s.rpm > 0 ? " / " + s.rpm : "") + " tr/min" : "—");
            sSpeed.setText(fresh ? String.format(Locale.FRANCE, "%.1f km/h", d.speed) : "—");
            sResRead.setText(fresh ? "" + d.resistance : "—");
            sHeart.setText(fresh && d.heart > 0 ? d.heart + " bpm" : "—");
            sRhythm.setText(progRhythmTicks > 0 ? Math.round(100.0 * progGoodTicks / progRhythmTicks) + " %" : "—");
            sPauses.setText(progPauses + (progPauses > 0 ? " (" + Program.mmss((int) progPausedS) + ")" : ""));

            String hint, rpm;
            int color;
            if (progPaused) {
                hint = "⏸ EN PAUSE";
                rpm = progAutoPaused ? "Reprend dès que vous pédalez" : "Appuyez sur Reprendre";
                color = Ui.WARN;
            } else if (s.rpm == 0) {
                hint = "Rythme libre"; rpm = fresh ? d.cadence + " tr/min" : ""; color = Ui.MUTED;
            } else if (!fresh) {
                hint = "Visez " + s.rpm; rpm = "tr/min"; color = Ui.MUTED;
            } else {
                h = Program.hint(s.rpm, d.cadence);
                hint = h > 0 ? "▲ ACCÉLÈRE" : h < 0 ? "▼ RALENTIS" : "✔ BON RYTHME";
                rpm = d.cadence + " tr/min · objectif " + s.rpm;
                color = h > 0 ? Ui.WARN : h < 0 ? Ui.ERROR : Ui.OK;
            }
            progHint.setText(hint + (rpm.isEmpty() ? "" : "\n" + rpm));
            progHint.setTextColor(color);
            pvHint.setText(hint);
            pvHint.setTextColor(color);
            pvRpm.setText(rpm);
            ui.postDelayed(this, 500);
        }
    };

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Journal Domyos");
        String all;
        synchronized (journal) { all = journal.toString(); }
        // limite Android ~1 Mo par partage : on garde le début (services, init) et la fin
        if (all.length() > 200_000) all = all.substring(0, 60_000) + "\n[... coupé, voir le fichier complet ...]\n"
                + all.substring(all.length() - 140_000);
        i.putExtra(Intent.EXTRA_TEXT, all);
        startActivity(Intent.createChooser(i, "Envoyer le journal"));
    }

    // ---------------------------------------------------------------- Bluetooth
    private void onConnectClick() {
        if (state.equals("Connecté") || state.equals("Recherche…") || state.equals("Connexion…")) {  // Déconnecter / Annuler
            manualDisconnect = true;
            ui.removeCallbacks(scanTimeout);
            stopScan();
            disconnect();
            setState("Déconnecté", "");
            setStatus("");
            showSummary();
            return;
        }
        manualDisconnect = false;
        resetSession();
        scan();
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            String name = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
            if (name == null) name = r.getDevice().getName();
            if (name == null || !(name.startsWith("Domyos-Bike") || name.startsWith("Domyos-EB"))) return;
            if (device == null) {
                device = r.getDevice();
                log("Trouvé " + name + " " + device.getAddress() + " signal " + r.getRssi() + " dBm");
                if (r.getScanRecord() != null) log("Annonce : " + Protocol.hex(r.getScanRecord().getBytes()));
                ui.removeCallbacks(scanTimeout);
                stopScan();
                setStatus(name + " trouvé");
                ui.post(MainActivity.this::connect);
            }
        }

        @Override
        public void onScanFailed(int code) { setState("Erreur", "La recherche Bluetooth a échoué (code " + code + ")."); }
    };

    private final Runnable scanTimeout = () -> {
        stopScan();
        if (device == null) setState("Erreur",
                "Vélo introuvable. Vérifiez qu'il est allumé, proche du téléphone et non connecté à un autre appareil.");
    };

    private void scan() {
        if (adapter == null || !adapter.isEnabled()) {
            setState("Erreur", "Bluetooth désactivé. Activez le Bluetooth du téléphone puis réessayez.");
            return;
        }
        device = null;
        setState("Recherche…", "");
        setStatus("Recherche du vélo (15 s)…");
        BluetoothLeScanner s = adapter.getBluetoothLeScanner();
        try { s.startScan(scanCb); } catch (SecurityException e) {
            setState("Erreur", "Autorisez « Appareils à proximité » pour cette appli, puis réessayez.");
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}, 1);
            return;
        }
        ui.postDelayed(scanTimeout, 15000);
    }

    private void stopScan() {
        try { adapter.getBluetoothLeScanner().stopScan(scanCb); } catch (Exception ignored) { }
    }

    private void connect() {
        if (device == null || manualDisconnect) return;
        disconnect();
        setState("Connexion…", "");
        gatt = device.connectGatt(this, false, gattCb, BluetoothDevice.TRANSPORT_LE);
    }

    private void disconnect() {
        running = false;
        sweeping = false;
        if (gatt != null) { gatt.disconnect(); gatt.close(); gatt = null; }
    }

    private final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int st, int state) {
            log("Connexion : statut " + st + ", état " + state);
            if (state == BluetoothProfile.STATE_CONNECTED) {
                setStatus("Connecté, recherche des services…");
                g.discoverServices();
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                running = false;
                ui.post(() -> {
                    if (gatt == g) { g.close(); gatt = null; }
                    if (!manualDisconnect) {
                        setState("Erreur", "La connexion Bluetooth a été interrompue. Rapprochez-vous du vélo et reconnectez-vous.");
                        showSummary();
                    }
                });
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int st) {
            log("--- Services du vélo ---");
            for (BluetoothGattService s : g.getServices()) {
                log("Service " + s.getUuid());
                for (BluetoothGattCharacteristic c : s.getCharacteristics())
                    log("   " + c.getUuid() + " propriétés=0x" + Integer.toHexString(c.getProperties()));
            }
            if (!pickCharacteristics(g)) {
                setState("Erreur", "Ce vélo n'expose pas le service Domyos attendu. Partagez le journal (Détails).");
                return;
            }
            g.setCharacteristicNotification(notifyChar, true);
            BluetoothGattDescriptor cccd = notifyChar.getDescriptor(UUID.fromString(Protocol.CCCD));
            if (cccd == null) { log("Pas de descripteur CCCD, on continue"); startWorker(); return; }
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(cccd);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            log("Notifications activées (statut " + st + ")");
            startWorker();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
            if (st != BluetoothGatt.GATT_SUCCESS) log("Écriture refusée, statut " + st);
            writeDone.release();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            received(value);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) received(c.getValue());
        }
    };

    /** Même règle que l'appli Windows : service Domyos connu, sinon tout service "4953…". */
    private boolean pickCharacteristics(BluetoothGatt g) {
        for (BluetoothGattService s : g.getServices()) {
            String u = s.getUuid().toString();
            if (!u.equals(Protocol.SERVICE) && !u.startsWith("4953")) continue;
            BluetoothGattCharacteristic n = s.getCharacteristic(UUID.fromString(Protocol.NOTIFY));
            BluetoothGattCharacteristic w = s.getCharacteristic(UUID.fromString(Protocol.WRITE));
            for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                int p = c.getProperties();
                if (n == null && (p & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) n = c;
                if (w == null && (p & (BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0) w = c;
            }
            if (n != null && w != null) {
                notifyChar = n; writeChar = w;
                log("Utilise notify=" + n.getUuid() + " write=" + w.getUuid());
                return true;
            }
        }
        return false;
    }

    private void received(byte[] v) {
        packets++;
        log("<< " + Protocol.hex(v));
        byte[] frame = reassembler.feed(v);
        if (reassembler.lastWasReply) replied.release();
        Protocol.Data d = Protocol.parse(frame);
        if (d != null) {
            last = d;
            lastDataMs = System.currentTimeMillis();
            show(d);
            if (!d.button.isEmpty()) log("Bouton console : " + d.button);
            if (packets % 20 == 0) log("Lu : " + d.speed + " km/h, " + d.cadence + " tr/min, résistance "
                    + d.resistance + ", puissance console " + d.consoleWatts + " W, affichée " + d.watts() + " W");
            if (d.button.equals("start")) initRequest = 1;
        }
    }

    /** Écrit une trame (morceaux de 20 octets) puis attend la réponse de la console. */
    private boolean send(byte[] frame, boolean verbose) throws InterruptedException {
        replied.drainPermits();
        if (verbose) log(">> " + Protocol.hex(frame));
        boolean withResponse = (writeChar.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0;
        writeChar.setWriteType(withResponse ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        for (byte[] part : Protocol.chunks(frame)) {
            BluetoothGatt g = gatt;
            if (g == null) return false;
            writeDone.drainPermits();
            writeChar.setValue(part);
            if (!g.writeCharacteristic(writeChar)) { log("writeCharacteristic a échoué"); return false; }
            writeDone.tryAcquire(1, TimeUnit.SECONDS);
        }
        return replied.tryAcquire(500, TimeUnit.MILLISECONDS);
    }

    private void startWorker() {
        running = true;
        new Thread(() -> {
            try {
                runInit(Protocol.INIT_STEPS);
                int tick = 0, silent = 0;
                while (running) {
                    int want = wantedResistance;
                    Protocol.Data d = last;
                    boolean r = true;
                    if (initRequest == 1) {
                        initRequest = 0;
                        byte[][] steps = java.util.Arrays.copyOf(Protocol.INIT_STEPS, Protocol.INIT_STEPS.length + 1);
                        steps[steps.length - 1] = Protocol.START_STEP;
                        runInit(steps);
                    } else if (initRequest == 2) {
                        initRequest = 0;
                        runInit(Protocol.TELINK_STEPS);
                    } else if (want > 0) {
                        wantedResistance = -1;
                        log("Résistance demandée : " + want);
                        r = send(Protocol.resistance(want), true);
                    } else if (updateDisplay.isChecked() && tick % 3 == 0 && d != null) {
                        int el = (int) ((System.currentTimeMillis() - startedAt) / 1000);
                        r = send(Protocol.display(el, d.speed, d.cadence, d.heart, d.kcal), false);
                    } else {
                        r = send(Protocol.NOOP, false);
                    }
                    silent = r ? 0 : silent + 1;
                    if (silent == 10) log("ATTENTION : la console ne répond plus depuis 10 envois");
                    tick++;
                    Thread.sleep(300);
                }
            } catch (InterruptedException ignored) { }
            log("Arrêt de la boucle (" + packets + " paquets reçus)");
        }).start();
    }

    private void runInit(byte[][] steps) throws InterruptedException {
        setStatus("Initialisation de la console…");
        boolean ok = true;
        for (int i = 0; i < steps.length && running; i++) {
            int tries = 0;
            while (!send(steps[i], true) && ++tries < 10) log("pas de réponse, nouvel essai");
            if (tries >= 10) { ok = false; log("ÉCHEC étape d'init " + (i + 1) + " : on continue quand même"); }
        }
        if (!running) return;  // annulé ou connexion perdue pendant le démarrage
        startedAt = System.currentTimeMillis();
        setState("Connecté", ok ? "" : "La console n'a pas répondu à toutes les étapes de démarrage. Partagez le journal (Détails).");
        setStatus(ok ? "Pédalez, la résistance se règle ici" : "Démarrage incomplet");
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(progTick);
        ui.removeCallbacks(scanTimeout);
        if (tone != null) tone.release();
        manualDisconnect = true;
        disconnect();
        super.onDestroy();
    }
}
