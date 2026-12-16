package fr.domyos.test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Protocole Domyos : copie fidèle de windows/domyos_protocol.py (garder les deux identiques). */
public final class Protocol {
    public static final String SERVICE = "49535343-fe7d-4ae5-8fa9-9fafd205e455";
    public static final String WRITE = "49535343-8841-43f4-a8d4-ecbe34729bb3";
    public static final String NOTIFY = "49535343-1e4d-4bd9-ba61-23c647249616";
    public static final String CCCD = "00002902-0000-1000-8000-00805f9b34fb";
    public static final int MAX_RESISTANCE = 15;
    private static final int FF = 0xFF;

    static byte[] withChecksum(int... body) {
        byte[] out = new byte[body.length + 1];
        int sum = 0;
        for (int i = 0; i < body.length; i++) { out[i] = (byte) body[i]; sum += body[i] & 0xFF; }
        out[body.length] = (byte) sum;
        return out;
    }

    static int[] cat(int[]... parts) {
        int n = 0;
        for (int[] p : parts) n += p.length;
        int[] out = new int[n];
        int i = 0;
        for (int[] p : parts) for (int v : p) out[i++] = v;
        return out;
    }

    static int[] ff(int n) { int[] a = new int[n]; Arrays.fill(a, FF); return a; }

    public static List<byte[]> chunks(byte[] frame) {
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < frame.length; i += 20) out.add(Arrays.copyOfRange(frame, i, Math.min(frame.length, i + 20)));
        return out;
    }

    public static final byte[] NOOP = withChecksum(0xF0, 0xAC);
    public static final byte[][] INIT_STEPS = {
        withChecksum(0xF0, 0xC8, 0x01),
        withChecksum(0xF0, 0xC9),
        withChecksum(0xF0, 0xA3),
        withChecksum(0xF0, 0xA4),
        withChecksum(0xF0, 0xA5),
        withChecksum(0xF0, 0xAB),
        withChecksum(0xF0, 0xC4, 0x03),
        withChecksum(cat(new int[]{0xF0, 0xAD}, ff(16), new int[]{0x01, FF, FF, FF})),
        withChecksum(cat(new int[]{0xF0, 0xCB, 0x02, 0x00, 0x08}, ff(13), new int[]{0x01, 0x00, 0x00, 0x01, FF, FF, FF, FF})),
        withChecksum(cat(new int[]{0xF0, 0xAD, FF, FF, 0x00, 0x05}, ff(7), new int[]{0x00, 0x00, FF, FF, FF, 0x01, FF, FF, FF})),
    };
    /** Envoyé, après une nouvelle init, quand on appuie sur Start sur la console. */
    public static final byte[] START_STEP =
        withChecksum(cat(new int[]{0xF0, 0xCB}, ff(12), new int[]{0x01, 0x00, 0x14, 0x01}, ff(8)));
    /** Init courte des consoles "Telink" (adresse en 57:…) : uniquement dans l'appli de test, en secours. */
    public static final byte[][] TELINK_STEPS = {
        withChecksum(0xF0, 0xC8, 0x01),
        withChecksum(0xF0, 0xC9),
        withChecksum(0xF0, 0xAC),
        withChecksum(0xF0, 0xCC, FF, FF, FF, FF, 0x01, FF),
    };

    public static byte[] resistance(int level) {
        level = Math.max(1, Math.min(MAX_RESISTANCE, level));
        int[] b = cat(new int[]{0xF0, 0xAD}, ff(15), new int[]{0x00, 0x01, FF, FF, FF});
        b[10] = level;
        return withChecksum(b);
    }

    public static byte[] display(int elapsedS, double speed, int cadence, int heart, int kcal) {
        int[] b = {0xF0, 0xCB, 0x03, 0x00, 0x00, FF, 0x01, 0x00, 0x00, 0x02, 0x01, 0x00, 0x00,
                   0x00, 0x01, 0x00, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, FF, FF, FF, FF};
        b[3] = (elapsedS / 60) & 0xFF; b[4] = elapsedS % 60;
        int sp = (int) (speed * 10) & 0xFFFF; b[7] = sp >> 8; b[8] = sp & 0xFF;
        b[9] = 1; // une décimale : vitesse envoyée ×10
        b[12] = heart & 0xFF;
        int cad = cadence & 0xFFFF; /* brut : ×10 affichait 660 au lieu de 66 */ b[15] = cad >> 8; b[16] = cad & 0xFF;
        int kc = kcal & 0xFFFF; /* brut */ b[19] = kc >> 8; b[20] = kc & 0xFF;
        return withChecksum(b);
    }

    public static final class Data {
        public double speed, distance;
        public int cadence, kcal, resistance, heart, consoleWatts;
        public String button;
        public int watts() {
            if (consoleWatts > 0 && consoleWatts != 0xFFFF) return consoleWatts;
            return estimateWatts(resistance, cadence);
        }
    }

    /** Puissance estimée (la console du vélo 500 envoie 0 W) : profil qdomyos-zwift. */
    public static int estimateWatts(int resistance, int cadence) {
        if (cadence <= 0) return 0;
        return (int) Math.round((10.39 + 1.45 * (resistance - 1)) * Math.exp(0.028 * cadence));
    }

    public static Data parse(byte[] p) {
        if (p == null || p.length != 26) return null;
        Data d = new Data();
        d.speed = u16(p, 6) / 10.0;
        d.cadence = p[9] & 0xFF;
        d.kcal = (p[10] & 0xFF) == 0xFF ? 0 : u16(p, 10);
        d.distance = u16(p, 12) / 10.0;
        d.resistance = Math.max(1, p[14]);
        d.heart = p[18] & 0xFF;
        d.consoleWatts = u16(p, 4);
        d.button = p[22] == 6 ? "start" : p[22] == 7 ? "stop" : "";
        return d;
    }

    static int u16(byte[] p, int i) { return ((p[i] & 0xFF) << 8) | (p[i + 1] & 0xFF); }

    /** Recolle les trames d'état coupées en 20 + 6/7 octets. */
    public static final class Reassembler {
        private byte[] pending;
        public boolean lastWasReply;

        static int needFor(byte[] p) {
            if ((p[0] & 0xFF) != 0xF0) return -1;
            switch (p[1] & 0xFF) { case 0xBC: return 6; case 0xDB: case 0xDD: return 7; default: return -1; }
        }

        /** Renvoie la trame complète, ou null si on attend la suite. */
        public byte[] feed(byte[] data) {
            lastWasReply = data.length != 20;
            if (pending != null) {
                if (needFor(pending) == data.length) {
                    byte[] all = Arrays.copyOf(pending, 20 + data.length);
                    System.arraycopy(data, 0, all, 20, data.length);
                    data = all;
                }
                pending = null;
            }
            if (data.length == 20 && needFor(data) > 0) { pending = data; return null; }
            return data;
        }
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x ", x & 0xFF));
        return sb.toString().trim();
    }
}
