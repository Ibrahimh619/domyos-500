import fr.domyos.test.Protocol;

/** Vérifie que Protocol.java produit les mêmes trames que la version Python. Lancé par build.sh. */
public class ProtocolTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) {
        check(Protocol.hex(Protocol.NOOP).equals("f0 ac 9c"), "noop");
        check(Protocol.hex(Protocol.INIT_STEPS[0]).equals("f0 c8 01 b9"), "init1");
        check(Protocol.hex(Protocol.INIT_STEPS[6]).equals("f0 c4 03 b7"), "init7");
        check(Protocol.hex(Protocol.INIT_STEPS[7]).endsWith("ff ff 8b"), "init8");
        check(Protocol.hex(Protocol.INIT_STEPS[8]).endsWith("00 01 ff ff ff ff b6"), "init9");
        check(Protocol.hex(Protocol.INIT_STEPS[9]).endsWith("ff ff 94"), "init10");
        check(Protocol.INIT_STEPS.length == 10 && (Protocol.START_STEP[26] & 0xFF) == 0xBD, "start");
        check(Protocol.hex(Protocol.TELINK_STEPS[3]).equals("f0 cc ff ff ff ff 01 ff b8"), "telink");
        byte[] r = Protocol.resistance(8);
        check(r.length == 23 && r[10] == 8 && r[17] == 0 && r[18] == 1, "resistance");
        check(Protocol.resistance(99)[10] == 15, "clamp");
        check(Protocol.chunks(r).size() == 2 && Protocol.chunks(r).get(1).length == 3, "chunks");
        check(Protocol.display(75, 21.5, 80, 120, 33).length == 27, "display");

        byte[] st = new byte[26];
        st[0] = (byte) 0xF0; st[1] = (byte) 0xBC; st[6] = 0; st[7] = (byte) 215; st[9] = 80;
        st[11] = 33; st[13] = 42; st[14] = 7; st[18] = 120; st[22] = 6;
        Protocol.Reassembler ra = new Protocol.Reassembler();
        check(ra.feed(java.util.Arrays.copyOf(st, 20)) == null && !ra.lastWasReply, "split1");
        byte[] full = ra.feed(java.util.Arrays.copyOfRange(st, 20, 26));
        Protocol.Data d = Protocol.parse(full);
        check(d.speed == 21.5 && d.cadence == 80 && d.kcal == 33 && d.distance == 4.2
              && d.resistance == 7 && d.heart == 120 && d.button.equals("start") && d.watts() > 0, "parse");
        full[5] = (byte) 150;
        check(Protocol.parse(full).watts() == 150, "console watts");
        byte[] df = Protocol.display(29, 28.2, 69, 0, 4);
        check(df[9] == 1 && df[16] == 0x45 && df[15] == 0 && df[20] == 4, "display brut");
        System.out.println("OK - tests Java du protocole");
    }
}
