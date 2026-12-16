"""Tests du protocole : python test_protocol.py"""
from domyos_protocol import (INIT_STEPS, NOOP, START_STEP, Reassembler, chunks,
                             display_frame, parse_status, resistance_frame)

# Trames de référence (octet par octet, d'après qdomyos-zwift)
assert NOOP == bytes.fromhex("f0ac9c")
assert INIT_STEPS[0] == bytes.fromhex("f0c801b9")
assert INIT_STEPS[1] == bytes.fromhex("f0c9b9")
assert INIT_STEPS[6] == bytes.fromhex("f0c403b7")
assert INIT_STEPS[7][-3:] == bytes.fromhex("ffff8b") and len(INIT_STEPS[7]) == 23
assert INIT_STEPS[8][-7:] == bytes.fromhex("0001ffffffffb6")
assert INIT_STEPS[9][-3:] == bytes.fromhex("ffff94")
assert START_STEP[-1] == 0xBD
r = resistance_frame(8)
assert len(r) == 23 and r[10] == 8 and r[17:19] == b"\x00\x01"
assert r[-1] == sum(r[:-1]) & 0xFF
assert resistance_frame(99)[10] == 15 and resistance_frame(0)[10] == 1
assert [len(c) for c in chunks(r)] == [20, 3]
assert len(display_frame(75, 21.5, 80, 120, 33)) == 27

# Trame d'état : 21.5 km/h, 80 tr/min, 33 kcal, 4.2 km, résistance 7, 120 bpm
st = bytearray(26)
st[0:2] = b"\xf0\xbc"
st[6:8] = (215).to_bytes(2, "big")
st[9] = 80
st[10:12] = (33).to_bytes(2, "big")
st[12:14] = (42).to_bytes(2, "big")
st[14], st[18], st[22] = 7, 120, 0x06
d = parse_status(bytes(st))
assert (d.speed_kmh, d.cadence_rpm, d.kcal, d.distance_km, d.resistance, d.heart_bpm, d.button) == \
    (21.5, 80, 33, 4.2, 7, 120, "start")
assert d.watts > 0 and d.console_watts == 0  # 0 -> estimation
st[4:6] = (150).to_bytes(2, "big")
assert parse_status(bytes(st)).watts == 150
st[4:6] = b"\x00\x00"
st[10] = 0xFF
assert parse_status(bytes(st)).kcal == 0
assert parse_status(b"\xf0\xbc") is None

# Trame coupée en 20 + 6
ra = Reassembler()
assert ra.feed(st[:20]) == (False, None)
assert ra.feed(st[20:]) == (True, bytes(st))
assert ra.feed(b"\xf0\xc8\x01\xb9") == (True, b"\xf0\xc8\x01\xb9")
# Trames réelles du vélo (journal du 15/12/2026, Domyos-Bike-0972)
real = parse_status(bytes.fromhex("f0bc000000000115004400040002" "0a00010000011500000001" "2e"))
assert (real.speed_kmh, real.cadence_rpm, real.kcal, real.distance_km, real.resistance, real.heart_bpm) == \
    (27.7, 68, 4, 0.2, 10, 0)
assert resistance_frame(10) == bytes.fromhex("f0adffffffffffffffff0affffffffffff0001ffffff97")
df = display_frame(29, 28.2, 69, 0, 4)
assert df[7:10] == bytes.fromhex("011a01") and df[15:17] == b"\x00\x45" and df[19:21] == b"\x00\x04"

# Rejoue un journal de l'appli Android s'il est présent : toutes les trames d'état doivent se lire
import glob, os
for path in glob.glob(os.path.join(os.path.dirname(__file__), "..", "journal-*.txt")):
    ra, n = Reassembler(), 0
    for line in open(path, encoding="utf-8"):
        if " << " in line:
            _, frame = ra.feed(bytes.fromhex(line.split(" << ")[1].replace(" ", "")))
            if frame and frame[:2] == b"\xf0\xbc":
                d = parse_status(frame)
                assert d and 1 <= d.resistance <= 15 and d.cadence_rpm < 200, line
                n += 1
    print(f"journal {os.path.basename(path)} : {n} trames d'état relues")
print("OK - tous les tests du protocole passent")
