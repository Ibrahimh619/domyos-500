"""Connexion Bluetooth au vélo Domyos (bleak) + faux vélo pour développer sans matériel."""
import asyncio
import math
import random
import time

from bleak import BleakClient, BleakScanner

import domyos_protocol as P

POLL_S = 0.3      # la console attend une interrogation toutes les 300 ms
REPLY_TIMEOUT = 0.5
INIT_RETRIES = 10


class DomyosBike:
    def __init__(self, on_data, on_log):
        self.on_data, self.on_log = on_data, on_log
        self.client = None
        self.write_char = None
        self.write_with_response = True
        self.reassembler = P.Reassembler()
        self.reply = asyncio.Event()
        self.wanted_resistance = None
        self.last = None
        self.running = False
        self.started_at = time.monotonic()

    async def connect(self, address=None):
        self.on_log("Recherche du vélo…")
        if address:
            dev = await BleakScanner.find_device_by_address(address, timeout=15)
        else:
            dev = await BleakScanner.find_device_by_filter(
                lambda d, ad: (ad.local_name or d.name or "").startswith(P.NAME_PREFIXES), timeout=15)
        if not dev:
            raise RuntimeError("Vélo introuvable : console allumée ? appli E Connected fermée ?")
        self.on_log(f"Trouvé {dev.name} ({dev.address}), connexion…")
        self.client = BleakClient(dev, disconnected_callback=lambda _: self.on_log("Déconnecté"))
        await self.client.connect()
        notify_char, self.write_char = self._find_chars()
        self.write_with_response = "write" in self.write_char.properties
        await self.client.start_notify(notify_char, self._on_notify)
        await self._init()

    def _find_chars(self):
        services = list(self.client.services)
        for s in services:
            self.on_log(f"Service {s.uuid}")
            for c in s.characteristics:
                self.on_log(f"   {c.uuid} {','.join(c.properties)}")
        # Service Domyos connu, sinon tout service "4953…" (variante annoncée 49530001-…)
        candidates = [s for s in services if s.uuid.lower() == P.SERVICE_UUID] + \
                     [s for s in services if s.uuid.lower().startswith("4953")]
        for s in candidates:
            notify = s.get_characteristic(P.NOTIFY_UUID) or next(
                (c for c in s.characteristics if "notify" in c.properties), None)
            write = s.get_characteristic(P.WRITE_UUID) or next(
                (c for c in s.characteristics
                 if {"write", "write-without-response"} & set(c.properties)), None)
            if notify and write:
                self.on_log(f"Utilise notify={notify.uuid} write={write.uuid}")
                return notify, write
        raise RuntimeError("Service Domyos absent (voir la liste des services ci-dessus)")

    def _on_notify(self, _char, data):
        self.on_log("<< " + data.hex(" "))
        is_reply, frame = self.reassembler.feed(data)
        if is_reply:
            self.reply.set()
        st = P.parse_status(frame) if frame else None
        if st:
            self.last = st
            if st.button == "start":  # bouton Start de la console : on relance l'init avec start
                self.start_requested = True
            self.on_data(st, time.monotonic() - self.started_at)

    start_requested = False

    async def send(self, frame, log=True):
        """Envoie une trame et attend la réponse de la console. True si réponse."""
        self.reply.clear()
        if log:
            self.on_log(">> " + frame.hex(" "))
        for part in P.chunks(frame):
            await self.client.write_gatt_char(self.write_char, part, response=self.write_with_response)
        try:
            await asyncio.wait_for(self.reply.wait(), REPLY_TIMEOUT)
            return True
        except asyncio.TimeoutError:
            return False

    async def _init(self, start=False):
        self.on_log("Initialisation de la console…" + (" + start" if start else ""))
        for i, step in enumerate(P.INIT_STEPS + ([P.START_STEP] if start else [])):
            for _ in range(INIT_RETRIES):
                if await self.send(step):
                    break
            else:
                raise RuntimeError(f"La console ne répond pas à l'étape {i + 1}")
        self.started_at = time.monotonic()
        self.on_log("Console prête")

    def set_resistance(self, level):
        self.wanted_resistance = max(1, min(P.MAX_RESISTANCE, int(level)))

    async def run(self, update_display=True):
        self.running = True
        tick = 0
        while self.running and self.client and self.client.is_connected:
            if self.start_requested:
                self.start_requested = False
                self.on_log("Bouton Start de la console")
                await self._init(start=True)
            elif self.wanted_resistance is not None:
                level, self.wanted_resistance = self.wanted_resistance, None
                self.on_log(f"Résistance -> {level}")
                await self.send(P.resistance_frame(level))
            elif update_display and tick % 3 == 0 and self.last:
                d = self.last
                await self.send(P.display_frame(time.monotonic() - self.started_at, d.speed_kmh,
                                                 d.cadence_rpm, d.heart_bpm, d.kcal), log=False)
            else:
                await self.send(P.NOOP, log=False)
            tick += 1
            await asyncio.sleep(POLL_S)

    async def disconnect(self):
        self.running = False
        if self.client:
            await self.client.disconnect()


class FakeBike(DomyosBike):
    """Simule la console : renvoie des trames d'état réalistes, applique la résistance."""

    async def connect(self, address=None):
        self.on_log("FAUX VÉLO : simulation, aucune connexion Bluetooth")
        self.resistance = 5
        self.dist = 0.0
        self.started_at = time.monotonic()

    def _fake_status(self):
        t = time.monotonic() - self.started_at
        cad = max(0, int(75 + 15 * math.sin(t / 8) - 2 * self.resistance + random.randint(-2, 2)))
        speed = cad * 0.33
        self.dist += speed * POLL_S / 3600
        f = bytearray(26)
        f[0:2] = b"\xf0\xbc"
        f[6:8] = int(speed * 10).to_bytes(2, "big")
        f[9] = cad
        f[10:12] = int(t / 6).to_bytes(2, "big")
        f[12:14] = int(self.dist * 10).to_bytes(2, "big")
        f[14] = self.resistance
        f[18] = 110 + cad // 4
        return bytes(f)

    async def send(self, frame, log=True):
        if frame[:2] == b"\xf0\xad" and frame[10] != 0xFF:
            self.resistance = frame[10]
        if log:
            self.on_log(">> " + frame.hex(" "))
        self._on_notify(None, self._fake_status())
        return True

    async def run(self, update_display=True):
        self.running = True
        while self.running:
            if self.wanted_resistance is not None:
                level, self.wanted_resistance = self.wanted_resistance, None
                await self.send(P.resistance_frame(level))
            else:
                await self.send(P.NOOP, log=False)
            await asyncio.sleep(POLL_S)

    async def disconnect(self):
        self.running = False

    def _on_notify(self, _char, data):
        if _char is not None:  # ne pas journaliser les trames simulées
            self.on_log("<< " + data.hex(" "))
        st = P.parse_status(data)
        if st:
            self.last = st
            self.on_data(st, time.monotonic() - self.started_at)
