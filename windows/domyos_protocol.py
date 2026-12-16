"""Protocole Bluetooth Domyos (consoles "Chang Yow", ex. vélo 500).

Source : projet libre qdomyos-zwift (src/devices/domyosbike), code réécrit.
Recoupé avec l'APK E Connected décompilé (com.appdevice.domyos.commands :
DCGetInfoValueCommand = trame d'état, DCSetInfoValueCommand = résistance).
Pas encore confirmé sur le vélo lui-même (voir l'appli Android de test).
Toutes les trames commencent par 0xF0 et finissent par un octet de somme
(somme de tous les octets précédents, modulo 256).
"""
import math
from dataclasses import dataclass

SERVICE_UUID = "49535343-fe7d-4ae5-8fa9-9fafd205e455"
WRITE_UUID = "49535343-8841-43f4-a8d4-ecbe34729bb3"
NOTIFY_UUID = "49535343-1e4d-4bd9-ba61-23c647249616"
NAME_PREFIXES = ("Domyos-Bike", "Domyos-EB")

MAX_RESISTANCE = 15
MTU_CHUNK = 20  # la console n'accepte que 20 octets par écriture


def with_checksum(body):
    body = bytes(body)
    return body + bytes([sum(body) & 0xFF])


def chunks(frame):
    """Découpe une trame en morceaux de 20 octets (une écriture BLE chacun)."""
    return [frame[i:i + MTU_CHUNK] for i in range(0, len(frame), MTU_CHUNK)]


FF = 0xFF
NOOP = with_checksum([0xF0, 0xAC])

# Séquence d'ouverture (sans "start") : chaque étape = une trame complète, envoyée en
# morceaux de 20 octets ; on attend une réponse de la console après chaque étape.
INIT_STEPS = [
    with_checksum([0xF0, 0xC8, 0x01]),          # vitesse/inclinaison à 0
    with_checksum([0xF0, 0xC9]),
    with_checksum([0xF0, 0xA3]),
    with_checksum([0xF0, 0xA4]),
    with_checksum([0xF0, 0xA5]),
    with_checksum([0xF0, 0xAB]),
    with_checksum([0xF0, 0xC4, 0x03]),
    with_checksum([0xF0, 0xAD] + [FF] * 16 + [0x01, FF, FF, FF]),           # icône BT
    with_checksum([0xF0, 0xCB, 0x02, 0x00, 0x08] + [FF] * 13
                  + [0x01, 0x00, 0x00, 0x01, FF, FF, FF, FF]),              # mot "BT"
    with_checksum([0xF0, 0xAD, FF, FF, 0x00, 0x05] + [FF] * 7
                  + [0x00, 0x00, FF, FF, FF, 0x01, FF, FF, FF]),
]
# Envoyé, après une nouvelle init, quand on appuie sur Start sur la console
START_STEP = with_checksum([0xF0, 0xCB] + [FF] * 12 + [0x01, 0x00, 0x14, 0x01] + [FF] * 8)


def resistance_frame(level):
    level = max(1, min(MAX_RESISTANCE, int(level)))
    body = [0xF0, 0xAD] + [FF] * 15 + [0x00, 0x01, FF, FF, FF]
    body[10] = level
    return with_checksum(body)


def display_frame(elapsed_s, speed_kmh, cadence, heart, kcal):
    """Valeurs affichées sur l'écran de la console pendant la connexion."""
    b = [0xF0, 0xCB, 0x03, 0x00, 0x00, FF, 0x01, 0x00, 0x00, 0x02, 0x01, 0x00, 0x00,
         0x00, 0x01, 0x00, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, FF, FF, FF, FF]
    elapsed_s = int(elapsed_s)
    b[3], b[4] = (elapsed_s // 60) & 0xFF, elapsed_s % 60
    sp = int(speed_kmh * 10) & 0xFFFF
    b[7], b[8] = sp >> 8, sp & 0xFF
    b[9] = 1  # une décimale : la vitesse est envoyée ×10 (vérifié sur la console : 27.7)
    b[12] = int(heart) & 0xFF
    cad = int(cadence) & 0xFFFF  # valeur brute (×10 affichait 660 au lieu de 66)
    b[15], b[16] = cad >> 8, cad & 0xFF
    kc = int(kcal) & 0xFFFF  # valeur brute (×10 affichait 040 au lieu de 4)
    b[19], b[20] = kc >> 8, kc & 0xFF
    return with_checksum(b)


@dataclass
class BikeData:
    speed_kmh: float
    cadence_rpm: int
    kcal: int
    distance_km: float
    resistance: int
    heart_bpm: int
    button: str  # "", "start" ou "stop"
    console_watts: int = 0xFFFF  # puissance envoyée par la console (0xFFFF = absente)

    @property
    def watts(self):
        if 0 < self.console_watts != 0xFFFF:
            return self.console_watts
        return estimate_watts(self.resistance, self.cadence_rpm)


def parse_status(p):
    """Trame d'état de 26 octets (F0 BC …) envoyée par la console en réponse à F0 AC."""
    if len(p) != 26:
        return None
    kcal = 0 if p[10] == 0xFF else (p[10] << 8) | p[11]  # 0xFFFF au démarrage
    return BikeData(
        speed_kmh=((p[6] << 8) | p[7]) / 10,
        cadence_rpm=p[9],
        kcal=kcal,
        distance_km=((p[12] << 8) | p[13]) / 10,
        resistance=max(1, p[14]),
        heart_bpm=p[18],
        button={0x06: "start", 0x07: "stop"}.get(p[22], ""),
        console_watts=(p[4] << 8) | p[5],
    )


def estimate_watts(resistance, cadence):
    # Secours si la console n'envoie pas de puissance : estimation (profil qdomyos-zwift).
    if cadence <= 0:
        return 0
    return round((10.39 + 1.45 * (resistance - 1)) * math.exp(0.028 * cadence))


class Reassembler:
    """Recolle les trames d'état coupées en 20 + 6 octets.

    feed() renvoie (est_une_reponse, trame_complete_ou_None).
    Une notification de longueur != 20 vaut réponse à notre dernière écriture.
    """
    _SPLIT_HEADERS = {(0xF0, 0xBC): 6, (0xF0, 0xDB): 7, (0xF0, 0xDD): 7}

    def __init__(self):
        self.pending = b""

    def feed(self, data):
        data = bytes(data)
        is_reply = len(data) != 20
        if self.pending:
            need = self._SPLIT_HEADERS.get(tuple(self.pending[:2]))
            if need == len(data):
                data = self.pending + data
            self.pending = b""
        if len(data) == 20 and tuple(data[:2]) in self._SPLIT_HEADERS:
            self.pending = data
            return is_reply, None
        return is_reply, data
