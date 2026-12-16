"""Domyos 500 - application Windows.

    python app.py          -> vrai vélo
    python app.py --fake   -> faux vélo (tests sans matériel)
"""
import asyncio
from collections import deque
import ctypes
import math
import queue
import sys
import threading
import tkinter as tk

from bike import DomyosBike, FakeBike
from domyos_protocol import MAX_RESISTANCE

FAKE = "--fake" in sys.argv
CHART_WINDOW_S = 120.0

# Palette sombre moderne, contrastée pour la lecture à distance
COLORS = {
    "bg": "#0F1117",
    "card": "#181C26",
    "card_border": "#262C3B",
    "surface": "#222836",
    "surface_hover": "#2E364A",
    "text": "#F3F6FC",
    "muted": "#8E9BB0",
    "dim": "#5A657A",
    "watts": "#FFB020",
    "cadence": "#38BDF8",
    "speed": "#34D399",
    "resistance": "#C084FC",
    "resistance_off": "#252B3B",
    "heart": "#F43F5E",
    "primary": "#2563EB",
    "primary_hover": "#1D4ED8",
    "danger": "#DC2626",
    "danger_hover": "#B91C1C",
    "ok": "#22C55E",
    "warn": "#F59E0B",
    "error": "#EF4444",
    "error_bg": "#2B1419",
    "chart_bg": "#12151E",
    "grid": "#232938",
    "log_bg": "#0C0E14",
}

FONT_FAMILY = "Segoe UI"


def format_duration(seconds):
    total = max(0, int(seconds))
    hours, rem = divmod(total, 3600)
    minutes, secs = divmod(rem, 60)
    if hours:
        return f"{hours}:{minutes:02d}:{secs:02d}"
    return f"{minutes}:{secs:02d}"


def format_error(exc):
    msg = str(exc).strip()
    low = msg.lower()
    if isinstance(exc, TimeoutError) or "timeout" in low or "not found" in low or "introuvable" in low:
        return (
            "Vélo introuvable. Vérifiez qu'il est allumé, proche du PC "
            "et non connecté à un autre appareil."
        )
    if any(k in low for k in ("bluetooth", "adapter", "radio", "powered off", "winrt", "device not ready")):
        return (
            "Bluetooth indisponible. Vérifiez que le Bluetooth de Windows "
            "est bien activé puis réessayez."
        )
    if any(k in low for k in ("disconnect", "gatt", "connection", "cancel")):
        return (
            "La connexion Bluetooth a été interrompue. "
            "Rapprochez-vous du vélo et reconnectez-vous."
        )
    if msg:
        return f"Erreur de connexion : {msg}"
    return "Une erreur Bluetooth est survenue. Ouvrez « Détails » pour voir le journal technique."


def apply_dark_titlebar(window):
    """Active la barre de titre sombre sur Windows 10/11 (sans effet ailleurs)."""
    if sys.platform != "win32":
        return
    try:
        window.update_idletasks()
        hwnd = ctypes.windll.user32.GetParent(window.winfo_id())
        value = ctypes.c_int(1)
        for attr in (20, 19):  # DWMWA_USE_IMMERSIVE_DARK_MODE (Win11 / Win10)
            ctypes.windll.dwmapi.DwmSetWindowAttribute(
                hwnd, attr, ctypes.byref(value), ctypes.sizeof(value)
            )
    except Exception:
        pass


class ResistanceBar(tk.Canvas):
    """Barre segmentée cliquable représentant les niveaux 1..MAX_RESISTANCE."""

    def __init__(self, master, max_level, on_select, **kwargs):
        super().__init__(
            master,
            height=38,
            bg=COLORS["card"],
            highlightthickness=0,
            cursor="hand2",
            **kwargs,
        )
        self.max_level = max_level
        self.on_select = on_select
        self.level = 5
        self.bind("<Configure>", lambda _: self.redraw())
        self.bind("<Button-1>", self._on_click)
        self.bind("<B1-Motion>", self._on_click)

    def set_level(self, level):
        level = max(1, min(self.max_level, int(level)))
        if level != self.level:
            self.level = level
            self.redraw()

    def _on_click(self, event):
        width = max(1, self.winfo_width())
        ratio = max(0.0, min(0.9999, event.x / width))
        clicked = int(ratio * self.max_level) + 1
        if clicked != self.level:
            self.level = clicked
            self.redraw()
            self.on_select(clicked)

    def redraw(self):
        self.delete("all")
        w = self.winfo_width()
        h = self.winfo_height()
        if w < 20 or h < 10:
            return
        gap = 4
        seg_w = (w - gap * (self.max_level - 1)) / self.max_level
        for i in range(self.max_level):
            x0 = i * (seg_w + gap)
            x1 = x0 + seg_w
            active = (i + 1) <= self.level
            fill = COLORS["resistance"] if active else COLORS["resistance_off"]
            # Progression de hauteur légère pour une lecture immédiate
            top_pad = 10 - int(6 * (i / max(1, self.max_level - 1)))
            self.create_rectangle(x0, top_pad, x1, h - 4, fill=fill, outline="")


class LiveChart(tk.Canvas):
    """Graphique temps réel sur les 2 dernières minutes (puissance & cadence)."""

    def __init__(self, master, **kwargs):
        super().__init__(
            master,
            height=175,
            bg=COLORS["chart_bg"],
            highlightthickness=1,
            highlightbackground=COLORS["card_border"],
            **kwargs,
        )
        self.samples = deque(maxlen=1200)  # (elapsed_s, watts, cadence_rpm)
        self.bind("<Configure>", lambda _: self.redraw())

    def clear(self):
        self.samples.clear()
        self.redraw()

    def add_point(self, elapsed_s, watts, cadence_rpm):
        t = float(elapsed_s)
        # Si une nouvelle séance redémarre à 0, on réinitialise le tampon
        if self.samples and t < self.samples[-1][0] - 1.0:
            self.samples.clear()
        self.samples.append((t, float(watts), float(cadence_rpm)))
        cutoff = t - CHART_WINDOW_S
        while len(self.samples) > 2 and self.samples[0][0] < cutoff:
            self.samples.popleft()
        self.redraw()

    def redraw(self):
        self.delete("all")
        w = self.winfo_width()
        h = self.winfo_height()
        if w < 120 or h < 60:
            return

        pad_l, pad_r, pad_t, pad_b = 44, 44, 14, 24
        plot_w = w - pad_l - pad_r
        plot_h = h - pad_t - pad_b
        if plot_w <= 10 or plot_h <= 10:
            return

        # Échelles verticales lisibles avec plancher minimal
        if self.samples:
            max_w = max(s[1] for s in self.samples)
            max_c = max(s[2] for s in self.samples)
        else:
            max_w, max_c = 0.0, 0.0

        w_top = max(150, int(math.ceil(max(max_w * 1.15, 1.0) / 50.0) * 50))
        c_top = max(100, int(math.ceil(max(max_c * 1.15, 1.0) / 20.0) * 20))

        # Grille horizontale + graduations gauche (W) et droite (tr/min)
        steps = 4
        for i in range(steps + 1):
            frac = i / steps
            y = pad_t + plot_h * (1.0 - frac)
            self.create_line(
                pad_l, y, pad_l + plot_w, y,
                fill=COLORS["grid"], dash=(2, 4) if i > 0 else None,
            )
            w_val = int(round(w_top * frac))
            c_val = int(round(c_top * frac))
            self.create_text(
                pad_l - 8, y, text=str(w_val), anchor="e",
                fill=COLORS["watts"], font=(FONT_FAMILY, 8),
            )
            self.create_text(
                pad_l + plot_w + 8, y, text=str(c_val), anchor="w",
                fill=COLORS["cadence"], font=(FONT_FAMILY, 8),
            )

        # Axe temporel (-2 min, -1 min, Maintenant)
        for frac, label in ((0.0, "-2 min"), (0.5, "-1 min"), (1.0, "Maintenant")):
            x = pad_l + plot_w * frac
            anchor = "w" if frac == 0.0 else ("e" if frac == 1.0 else "center")
            self.create_text(
                x, h - 8, text=label, anchor=anchor,
                fill=COLORS["dim"], font=(FONT_FAMILY, 8),
            )

        if len(self.samples) < 2:
            self.create_text(
                pad_l + plot_w / 2, pad_t + plot_h / 2,
                text="En attente de données du vélo…",
                fill=COLORS["dim"], font=(FONT_FAMILY, 10),
            )
            return

        t_end = self.samples[-1][0]
        t_start = t_end - CHART_WINDOW_S

        pts_watts = []
        pts_cadence = []
        for t, watts, cad in self.samples:
            x_ratio = max(0.0, min(1.0, (t - t_start) / CHART_WINDOW_S))
            x = pad_l + x_ratio * plot_w
            yw = pad_t + plot_h * (1.0 - max(0.0, min(1.0, watts / w_top)))
            yc = pad_t + plot_h * (1.0 - max(0.0, min(1.0, cad / c_top)))
            pts_watts.extend((x, yw))
            pts_cadence.extend((x, yc))

        self.create_line(*pts_cadence, fill=COLORS["cadence"], width=2, smooth=False)
        self.create_line(*pts_watts, fill=COLORS["watts"], width=2.5, smooth=False)


class App:
    def __init__(self, root):
        self.root = root
        self.events = queue.Queue()
        self.loop = asyncio.new_event_loop()
        threading.Thread(target=self.loop.run_forever, daemon=True).start()

        self.bike = None
        self.session_id = 0
        self.summarized_session_id = 0
        self.manual_disconnect = False
        self.closing = False
        self.state = "Déconnecté"
        self.details_visible = False
        self.res_level = 5
        self.resistance_synced = False
        self.stats = self._new_stats()
        self._after_id = None

        self._build_ui()
        apply_dark_titlebar(root)

        self.root.bind("<Up>", lambda _: self.bump(1))
        self.root.bind("<Down>", lambda _: self.bump(-1))
        self._after_id = self.root.after(100, self.pump)
        self.root.protocol("WM_DELETE_WINDOW", self.quit)

    @staticmethod
    def _new_stats():
        return {
            "samples": 0,
            "duration_s": 0.0,
            "distance_km": 0.0,
            "kcal": 0,
            "watts_sum": 0.0,
            "watts_max": 0,
        }

    def _build_ui(self):
        self.root.title("Domyos 500" + (" — FAUX VÉLO" if FAKE else ""))
        self.root.geometry("880x680")
        self.root.minsize(760, 580)
        self.root.configure(bg=COLORS["bg"])

        main = tk.Frame(self.root, bg=COLORS["bg"], padx=18, pady=14)
        main.pack(fill="both", expand=True)

        # --- Barre supérieure : titre, état de connexion, actions ---
        header = tk.Frame(main, bg=COLORS["bg"])
        header.pack(fill="x", pady=(0, 12))

        left_hdr = tk.Frame(header, bg=COLORS["bg"])
        left_hdr.pack(side="left")

        tk.Label(
            left_hdr, text="DOMYOS 500",
            bg=COLORS["bg"], fg=COLORS["text"],
            font=(FONT_FAMILY, 16, "bold"),
        ).pack(side="left")

        if FAKE:
            tk.Label(
                left_hdr, text="SIMULATION",
                bg="#332610", fg=COLORS["warn"],
                font=(FONT_FAMILY, 8, "bold"),
                padx=8, pady=3,
            ).pack(side="left", padx=(10, 0))

        self.status_frame = tk.Frame(
            left_hdr, bg=COLORS["card"],
            highlightthickness=1, highlightbackground=COLORS["card_border"],
            padx=10, pady=4,
        )
        self.status_frame.pack(side="left", padx=(14, 0))

        self.status_dot = tk.Label(
            self.status_frame, text="●",
            bg=COLORS["card"], fg=COLORS["dim"],
            font=(FONT_FAMILY, 10),
        )
        self.status_dot.pack(side="left", padx=(0, 6))

        self.status_label = tk.Label(
            self.status_frame, text="Déconnecté",
            bg=COLORS["card"], fg=COLORS["muted"],
            font=(FONT_FAMILY, 10, "bold"),
        )
        self.status_label.pack(side="left")

        right_hdr = tk.Frame(header, bg=COLORS["bg"])
        right_hdr.pack(side="right")

        self.details_btn = tk.Button(
            right_hdr, text="Détails ▸", command=self.toggle_details,
            bg=COLORS["surface"], fg=COLORS["muted"],
            activebackground=COLORS["surface_hover"], activeforeground=COLORS["text"],
            font=(FONT_FAMILY, 10, "bold"), relief="flat", bd=0,
            padx=14, pady=8, cursor="hand2",
        )
        self.details_btn.pack(side="right", padx=(8, 0))

        self.connect_btn = tk.Button(
            right_hdr, text="Connecter", command=self.toggle,
            bg=COLORS["primary"], fg=COLORS["text"],
            activebackground=COLORS["primary_hover"], activeforeground=COLORS["text"],
            font=(FONT_FAMILY, 10, "bold"), relief="flat", bd=0,
            padx=18, pady=8, cursor="hand2",
        )
        self.connect_btn.pack(side="right")

        # --- Bandeau d'erreur (masqué par défaut) ---
        self.error_banner = tk.Frame(
            main, bg=COLORS["error_bg"],
            highlightthickness=1, highlightbackground=COLORS["error"],
            padx=12, pady=8,
        )
        self.error_text = tk.Label(
            self.error_banner, text="",
            bg=COLORS["error_bg"], fg="#FCA5A5",
            font=(FONT_FAMILY, 10), justify="left", anchor="w", wraplength=740,
        )
        self.error_text.pack(side="left", fill="x", expand=True)
        tk.Button(
            self.error_banner, text="✕", command=self._hide_error,
            bg=COLORS["error_bg"], fg="#FCA5A5",
            activebackground="#451A22", activeforeground=COLORS["text"],
            font=(FONT_FAMILY, 10, "bold"), relief="flat", bd=0,
            padx=6, pady=2, cursor="hand2",
        ).pack(side="right")

        # --- 4 indicateurs principaux (lisibles de loin) ---
        self.hero_grid = tk.Frame(main, bg=COLORS["bg"])
        self.hero_grid.pack(fill="x", pady=(0, 10))
        hero_grid = self.hero_grid

        self.values = {}
        hero_specs = [
            ("watts", "PUISSANCE", "W", COLORS["watts"]),
            ("cadence", "CADENCE", "tr/min", COLORS["cadence"]),
            ("speed", "VITESSE", "km/h", COLORS["speed"]),
            ("resistance", "RÉSISTANCE", f"/ {MAX_RESISTANCE}", COLORS["resistance"]),
        ]
        for col, (key, title, unit, accent) in enumerate(hero_specs):
            card = tk.Frame(
                hero_grid, bg=COLORS["card"],
                highlightthickness=1, highlightbackground=COLORS["card_border"],
                padx=12, pady=12,
            )
            pad_l = 0 if col == 0 else 5
            pad_r = 0 if col == len(hero_specs) - 1 else 5
            card.grid(row=0, column=col, sticky="nsew", padx=(pad_l, pad_r))
            hero_grid.columnconfigure(col, weight=1, uniform="hero")

            tk.Label(
                card, text=title,
                bg=COLORS["card"], fg=COLORS["muted"],
                font=(FONT_FAMILY, 9, "bold"),
            ).pack()
            val_lbl = tk.Label(
                card, text="—",
                bg=COLORS["card"], fg=accent,
                font=(FONT_FAMILY, 44, "bold"),
            )
            val_lbl.pack(pady=(2, 0))
            tk.Label(
                card, text=unit,
                bg=COLORS["card"], fg=COLORS["dim"],
                font=(FONT_FAMILY, 10, "bold"),
            ).pack()
            self.values[key] = val_lbl

        # --- Bandeau des indicateurs secondaires ---
        sub_grid = tk.Frame(main, bg=COLORS["bg"])
        sub_grid.pack(fill="x", pady=(0, 10))

        sub_specs = [
            ("time", "TEMPS", ""),
            ("distance", "DISTANCE", "km"),
            ("kcal", "CALORIES", "kcal"),
            ("heart", "CARDIO", "bpm"),
        ]
        for col, (key, title, unit) in enumerate(sub_specs):
            card = tk.Frame(
                sub_grid, bg=COLORS["card"],
                highlightthickness=1, highlightbackground=COLORS["card_border"],
                padx=12, pady=8,
            )
            pad_l = 0 if col == 0 else 5
            pad_r = 0 if col == len(sub_specs) - 1 else 5
            card.grid(row=0, column=col, sticky="nsew", padx=(pad_l, pad_r))
            sub_grid.columnconfigure(col, weight=1, uniform="sub")

            tk.Label(
                card, text=title,
                bg=COLORS["card"], fg=COLORS["muted"],
                font=(FONT_FAMILY, 8, "bold"),
            ).pack(anchor="w")

            row_val = tk.Frame(card, bg=COLORS["card"])
            row_val.pack(fill="x", pady=(2, 0))

            val_lbl = tk.Label(
                row_val, text="—",
                bg=COLORS["card"], fg=COLORS["text"],
                font=(FONT_FAMILY, 20, "bold"),
            )
            val_lbl.pack(side="left")
            if unit:
                tk.Label(
                    row_val, text=unit,
                    bg=COLORS["card"], fg=COLORS["dim"],
                    font=(FONT_FAMILY, 10),
                ).pack(side="left", padx=(6, 0), anchor="s", pady=(0, 3))
            self.values[key] = val_lbl

        # --- Contrôle de la résistance (gros boutons − / + et barre cliquable) ---
        res_card = tk.Frame(
            main, bg=COLORS["card"],
            highlightthickness=1, highlightbackground=COLORS["card_border"],
            padx=14, pady=12,
        )
        res_card.pack(fill="x", pady=(0, 10))

        res_hdr = tk.Frame(res_card, bg=COLORS["card"])
        res_hdr.pack(fill="x", pady=(0, 8))
        tk.Label(
            res_hdr, text="RÉSISTANCE",
            bg=COLORS["card"], fg=COLORS["muted"],
            font=(FONT_FAMILY, 9, "bold"),
        ).pack(side="left")
        self.res_target_label = tk.Label(
            res_hdr, text=f"Niveau {self.res_level} / {MAX_RESISTANCE}",
            bg=COLORS["card"], fg=COLORS["resistance"],
            font=(FONT_FAMILY, 11, "bold"),
        )
        self.res_target_label.pack(side="left", padx=(10, 0))
        tk.Label(
            res_hdr, text="Raccourcis : ↑ / ↓",
            bg=COLORS["card"], fg=COLORS["dim"],
            font=(FONT_FAMILY, 9),
        ).pack(side="right")

        res_ctrl = tk.Frame(res_card, bg=COLORS["card"])
        res_ctrl.pack(fill="x")

        tk.Button(
            res_ctrl, text="−", command=lambda: self.bump(-1),
            bg=COLORS["surface"], fg=COLORS["text"],
            activebackground=COLORS["resistance"], activeforeground="#0F1117",
            font=(FONT_FAMILY, 22, "bold"), relief="flat", bd=0,
            width=4, pady=2, cursor="hand2",
        ).pack(side="left")

        self.res_bar = ResistanceBar(
            res_ctrl, max_level=MAX_RESISTANCE, on_select=self.set_resistance_level
        )
        self.res_bar.pack(side="left", fill="x", expand=True, padx=14)

        tk.Button(
            res_ctrl, text="+", command=lambda: self.bump(1),
            bg=COLORS["surface"], fg=COLORS["text"],
            activebackground=COLORS["resistance"], activeforeground="#0F1117",
            font=(FONT_FAMILY, 22, "bold"), relief="flat", bd=0,
            width=4, pady=2, cursor="hand2",
        ).pack(side="right")

        # --- Graphique temps réel (2 dernières minutes) ---
        chart_card = tk.Frame(
            main, bg=COLORS["card"],
            highlightthickness=1, highlightbackground=COLORS["card_border"],
            padx=14, pady=10,
        )
        chart_card.pack(fill="both", expand=True)

        chart_hdr = tk.Frame(chart_card, bg=COLORS["card"])
        chart_hdr.pack(fill="x", pady=(0, 6))
        tk.Label(
            chart_hdr, text="2 DERNIÈRES MINUTES",
            bg=COLORS["card"], fg=COLORS["muted"],
            font=(FONT_FAMILY, 9, "bold"),
        ).pack(side="left")

        legend = tk.Frame(chart_hdr, bg=COLORS["card"])
        legend.pack(side="right")
        tk.Label(
            legend, text="● Puissance (W)",
            bg=COLORS["card"], fg=COLORS["watts"],
            font=(FONT_FAMILY, 9, "bold"),
        ).pack(side="left", padx=(0, 12))
        tk.Label(
            legend, text="● Cadence (tr/min)",
            bg=COLORS["card"], fg=COLORS["cadence"],
            font=(FONT_FAMILY, 9, "bold"),
        ).pack(side="left")

        self.chart = LiveChart(chart_card)
        self.chart.pack(fill="both", expand=True)

        # --- Journal technique (caché par défaut, affiché par « Détails ») ---
        self.log_frame = tk.Frame(
            main, bg=COLORS["card"],
            highlightthickness=1, highlightbackground=COLORS["card_border"],
            padx=8, pady=8,
        )
        log_scroll = tk.Scrollbar(self.log_frame)
        log_scroll.pack(side="right", fill="y")
        self.log = tk.Text(
            self.log_frame, height=7,
            bg=COLORS["log_bg"], fg=COLORS["muted"],
            insertbackground=COLORS["text"],
            font=("Consolas", 9), relief="flat", bd=0,
            state="disabled", yscrollcommand=log_scroll.set,
        )
        self.log.pack(side="left", fill="both", expand=True)
        log_scroll.config(command=self.log.yview)

    # --- appelés depuis le fil Bluetooth : on passe par la file d'événements ---
    def on_data(self, d, elapsed):
        self.events.put(("data", d, elapsed))

    def on_log(self, text):
        self.events.put(("log", text))

    def pump(self):
        if self.closing:
            return
        while not self.events.empty():
            ev = self.events.get()
            kind = ev[0]
            if kind == "log":
                self._append_log(ev[1])
            elif kind == "state":
                self._set_state(ev[1], ev[2] if len(ev) > 2 else "")
            elif kind == "ended":
                _, sid, had_error, err_msg = ev
                if sid == self.session_id:
                    if had_error and not self.manual_disconnect:
                        self._set_state("Erreur", err_msg)
                    else:
                        self._set_state("Déconnecté")
                    self._maybe_show_summary(sid)
            elif kind == "data":
                self._handle_data(ev[1], ev[2])
        self._after_id = self.root.after(100, self.pump)

    def _append_log(self, text):
        self.log.config(state="normal")
        self.log.insert("end", text + "\n")
        if int(self.log.index("end").split(".")[0]) > 2000:
            self.log.delete("1.0", "500.0")
        self.log.see("end")
        self.log.config(state="disabled")

    def _set_state(self, state, error_msg=""):
        self.state = state
        palette = {
            "Déconnecté": (COLORS["dim"], COLORS["muted"]),
            "Connexion…": (COLORS["warn"], COLORS["warn"]),
            "Connecté": (COLORS["ok"], COLORS["ok"]),
            "Erreur": (COLORS["error"], COLORS["error"]),
        }
        dot_fg, lbl_fg = palette.get(state, (COLORS["dim"], COLORS["muted"]))
        self.status_dot.config(fg=dot_fg)
        self.status_label.config(text=state, fg=lbl_fg)

        if state == "Connecté":
            self.connect_btn.config(
                text="Déconnecter", bg=COLORS["danger"], activebackground=COLORS["danger_hover"]
            )
            self._hide_error()
        elif state == "Connexion…":
            self.connect_btn.config(
                text="Annuler", bg=COLORS["surface"], activebackground=COLORS["surface_hover"]
            )
            self._hide_error()
        else:
            self.connect_btn.config(
                text="Connecter", bg=COLORS["primary"], activebackground=COLORS["primary_hover"]
            )
            if state == "Erreur" and error_msg:
                self._show_error(error_msg)
            elif state == "Déconnecté":
                self._hide_error()

    def _show_error(self, message):
        self.error_text.config(text=message)
        if not self.error_banner.winfo_ismapped():
            self.error_banner.pack(fill="x", pady=(0, 10), before=self.hero_grid)

    def _hide_error(self):
        if self.error_banner.winfo_ismapped():
            self.error_banner.pack_forget()

    def _handle_data(self, d, elapsed):
        el = max(0.0, float(elapsed))
        v = self.values
        v["watts"].config(text=str(d.watts))
        v["cadence"].config(text=str(d.cadence_rpm))
        v["speed"].config(text=f"{d.speed_kmh:.1f}")
        v["resistance"].config(text=str(d.resistance))
        v["time"].config(text=format_duration(el))
        v["distance"].config(text=f"{d.distance_km:.2f}")
        v["kcal"].config(text=str(d.kcal))
        if d.heart_bpm:
            v["heart"].config(text=str(d.heart_bpm), fg=COLORS["heart"])
        else:
            v["heart"].config(text="—", fg=COLORS["dim"])

        if not self.resistance_synced and 1 <= d.resistance <= MAX_RESISTANCE:
            self.resistance_synced = True
            self.res_level = d.resistance
            self._update_resistance_ui()

        # Statistiques de séance
        self.stats["samples"] += 1
        self.stats["duration_s"] = max(self.stats["duration_s"], el)
        self.stats["distance_km"] = max(self.stats["distance_km"], float(d.distance_km))
        self.stats["kcal"] = max(self.stats["kcal"], int(d.kcal))
        self.stats["watts_sum"] += float(d.watts)
        if d.watts > self.stats["watts_max"]:
            self.stats["watts_max"] = int(d.watts)

        self.chart.add_point(el, d.watts, d.cadence_rpm)

    def _reset_display(self):
        for key, lbl in self.values.items():
            lbl.config(text="—")
            if key == "heart":
                lbl.config(fg=COLORS["text"])
        self.chart.clear()

    def toggle_details(self):
        self.details_visible = not self.details_visible
        if self.details_visible:
            self.log_frame.pack(fill="x", pady=(10, 0))
            self.details_btn.config(text="Détails ▾", fg=COLORS["text"])
        else:
            self.log_frame.pack_forget()
            self.details_btn.config(text="Détails ▸", fg=COLORS["muted"])

    def toggle(self):
        if self.bike:
            self.manual_disconnect = True
            bike = self.bike
            sid = self.session_id
            self.bike = None
            asyncio.run_coroutine_threadsafe(bike.disconnect(), self.loop)
            self._set_state("Déconnecté")
            self._maybe_show_summary(sid)
        else:
            self.session_id += 1
            sid = self.session_id
            self.manual_disconnect = False
            self.resistance_synced = False
            self.stats = self._new_stats()
            self._reset_display()
            self.bike = (FakeBike if FAKE else DomyosBike)(self.on_data, self.on_log)
            asyncio.run_coroutine_threadsafe(self.session(self.bike, sid), self.loop)

    async def session(self, bike, sid):
        had_error = False
        err_msg = ""
        try:
            self.events.put(("state", "Connexion…"))
            await bike.connect()
            self.events.put(("state", "Connecté"))
            await bike.run()
        except Exception as e:
            had_error = True
            err_msg = format_error(e)
            self.on_log(f"ERREUR : {e}")
        if self.bike is bike:
            self.bike = None
        try:
            await bike.disconnect()
        except Exception as e:
            self.on_log(f"Erreur lors de la déconnexion : {e}")
        self.events.put(("ended", sid, had_error, err_msg))

    def _maybe_show_summary(self, sid):
        if self.closing or sid == self.summarized_session_id or self.stats["samples"] == 0:
            return
        self.summarized_session_id = sid
        self._show_summary_dialog(dict(self.stats))

    def _show_summary_dialog(self, stats):
        avg_watts = round(stats["watts_sum"] / max(1, stats["samples"]))

        dlg = tk.Toplevel(self.root)
        dlg.title("Résumé de la séance")
        dlg.configure(bg=COLORS["bg"])
        dlg.resizable(False, False)
        dlg.transient(self.root)
        dlg.grab_set()
        apply_dark_titlebar(dlg)

        box = tk.Frame(dlg, bg=COLORS["bg"], padx=24, pady=20)
        box.pack(fill="both", expand=True)

        tk.Label(
            box, text="Résumé de la séance",
            bg=COLORS["bg"], fg=COLORS["text"],
            font=(FONT_FAMILY, 16, "bold"),
        ).pack(anchor="w")
        tk.Label(
            box, text="Voici les statistiques enregistrées avant la déconnexion.",
            bg=COLORS["bg"], fg=COLORS["muted"],
            font=(FONT_FAMILY, 9),
        ).pack(anchor="w", pady=(2, 16))

        rows = [
            ("Durée", format_duration(stats["duration_s"]), COLORS["text"]),
            ("Distance", f"{stats['distance_km']:.2f} km", COLORS["speed"]),
            ("Calories", f"{stats['kcal']} kcal", COLORS["text"]),
            ("Puissance moyenne", f"{avg_watts} W", COLORS["watts"]),
            ("Puissance maximale", f"{stats['watts_max']} W", COLORS["watts"]),
        ]
        card = tk.Frame(
            box, bg=COLORS["card"],
            highlightthickness=1, highlightbackground=COLORS["card_border"],
            padx=16, pady=10,
        )
        card.pack(fill="x")

        for i, (label, value, color) in enumerate(rows):
            row = tk.Frame(card, bg=COLORS["card"], pady=6)
            row.pack(fill="x")
            tk.Label(
                row, text=label,
                bg=COLORS["card"], fg=COLORS["muted"],
                font=(FONT_FAMILY, 10),
            ).pack(side="left")
            tk.Label(
                row, text=value,
                bg=COLORS["card"], fg=color,
                font=(FONT_FAMILY, 13, "bold"),
            ).pack(side="right")
            if i < len(rows) - 1:
                tk.Frame(card, bg=COLORS["card_border"], height=1).pack(fill="x")

        tk.Button(
            box, text="Fermer", command=dlg.destroy,
            bg=COLORS["primary"], fg=COLORS["text"],
            activebackground=COLORS["primary_hover"], activeforeground=COLORS["text"],
            font=(FONT_FAMILY, 10, "bold"), relief="flat", bd=0,
            padx=22, pady=8, cursor="hand2",
        ).pack(pady=(16, 0))

        dlg.bind("<Return>", lambda _: dlg.destroy())
        dlg.bind("<Escape>", lambda _: dlg.destroy())

        # Centrer sur la fenêtre principale
        dlg.update_idletasks()
        x = self.root.winfo_x() + (self.root.winfo_width() - dlg.winfo_width()) // 2
        y = self.root.winfo_y() + (self.root.winfo_height() - dlg.winfo_height()) // 2
        dlg.geometry(f"+{max(0, x)}+{max(0, y)}")

    def bump(self, delta):
        self.set_resistance_level(self.res_level + delta)

    def set_resistance_level(self, level):
        self.res_level = max(1, min(MAX_RESISTANCE, int(round(level))))
        self._update_resistance_ui()
        if self.bike:
            self.bike.set_resistance(self.res_level)

    def _update_resistance_ui(self):
        self.res_target_label.config(text=f"Niveau {self.res_level} / {MAX_RESISTANCE}")
        self.res_bar.set_level(self.res_level)

    def quit(self):
        self.closing = True
        if self._after_id is not None:
            try:
                self.root.after_cancel(self._after_id)
            except Exception:
                pass
            self._after_id = None
        if self.bike:
            fut = asyncio.run_coroutine_threadsafe(self.bike.disconnect(), self.loop)
            try:
                fut.result(timeout=3)
            except Exception:
                pass
            self.bike = None
        try:
            self.loop.call_soon_threadsafe(self.loop.stop)
        except Exception:
            pass
        self.root.destroy()


if __name__ == "__main__":
    root = tk.Tk()
    App(root)
    root.mainloop()