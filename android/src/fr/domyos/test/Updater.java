package fr.domyos.test;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Mise à jour depuis les « Releases » GitHub du projet (publiées par android/publier.ps1).
 * Android n'accepte la mise à jour que si l'APK est signé avec la même clé (android/debug.keystore).
 */
@SuppressWarnings("deprecation")
final class Updater {
    static final String REPO = "Ibrahimh619/domyos-500";
    static final String ACTION_STATUS = "fr.domyos.test.INSTALL_STATUS";
    private static final String DOWNLOAD_PREFIX = "https://github.com/" + REPO + "/releases/download/";

    /** Vérifie la dernière version ; manual = l'utilisateur a appuyé sur « Mettre à jour » (on dit toujours le résultat). */
    static void checkInBackground(MainActivity a, boolean manual) {
        if (manual) a.notice("Recherche d'une mise à jour…");
        new Thread(() -> {
            try {
                JSONObject rel = new JSONObject(new String(get(
                        "https://api.github.com/repos/" + REPO + "/releases/latest", 1_000_000), "UTF-8"));
                int latest = Integer.parseInt(rel.getString("tag_name").replaceAll("\\D", ""));
                int current = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode;
                if (latest <= current) {
                    if (manual) a.notice("Vous avez la dernière version (" + current + ")");
                    return;
                }
                String apk = null;
                JSONArray assets = rel.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    String u = assets.getJSONObject(i).getString("browser_download_url");
                    if (u.startsWith(DOWNLOAD_PREFIX) && u.endsWith(".apk")) apk = u;  // uniquement notre dépôt
                }
                if (apk == null) throw new Exception("pas d'APK dans la version " + latest);
                String url = apk, notes = rel.optString("body", "");
                if (!manual) {  // au démarrage : on signale seulement, sans boîte de dialogue
                    a.runOnUiThread(() -> a.onUpdateAvailable(latest));
                    return;
                }
                a.runOnUiThread(() -> new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Version " + latest + " disponible")
                        .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + "Version installée : " + current)
                        .setPositiveButton("Installer", (d, w) -> install(a, url))
                        .setNegativeButton("Plus tard", null).show());
            } catch (Exception e) {
                if (manual) a.notice("Mise à jour impossible : " + e.getMessage());
            }
        }).start();
    }

    static void install(MainActivity a, String url) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            a.notice("Autorisez « Installer des applis inconnues » pour cette appli, puis appuyez à nouveau sur Installer");
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            return;
        }
        a.notice("Téléchargement de la mise à jour…");
        new Thread(() -> {
            try {
                byte[] apk = get(url, 50_000_000);
                PackageInstaller pi = a.getPackageManager().getPackageInstaller();
                int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (OutputStream out = s.openWrite("domyos.apk", 0, apk.length)) {
                        out.write(apk);
                        s.fsync(out);
                    }
                    Intent status = new Intent(a, MainActivity.class).setAction(ACTION_STATUS)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    PendingIntent p = PendingIntent.getActivity(a, 0, status, PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                    s.commit(p.getIntentSender());
                }
                a.notice("Installation…");
            } catch (Exception e) {
                a.notice("Mise à jour impossible : " + e.getMessage());
            }
        }).start();
    }

    /** Résultat renvoyé par l'installeur Android ; true si l'intent le concernait. */
    static boolean handleStatus(MainActivity a, Intent i) {
        if (i == null || !ACTION_STATUS.equals(i.getAction())) return false;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) a.startActivity(confirm);
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            a.notice("Installation annulée ou refusée : " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
        return true;
    }

    private static byte[] get(String url, int maxBytes) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "domyos-500-app");
        c.setRequestProperty("Accept", url.contains("api.github.com") ? "application/vnd.github+json" : "*/*");
        c.setConnectTimeout(10_000);
        c.setReadTimeout(30_000);
        if (c.getResponseCode() == 404) throw new Exception("aucune version publiée");
        if (c.getResponseCode() != 200) throw new Exception("réponse HTTP " + c.getResponseCode());
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes) throw new Exception("réponse trop grosse");
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
