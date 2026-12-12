import hashlib
import json
import math
import os
import shutil
import subprocess
import tempfile
import wave
import zipfile
from pathlib import Path

import numpy as np

SR = 44100
PACK_FORMAT = 104  # Minecraft 26.4 RESOURCE_PACK_FORMAT_MAJOR

ROOT = Path(__file__).resolve().parent
CUSTOM_DIR = ROOT / "custom"
BUILD_DIR = ROOT / "pack_src"
ZIP_PATH = ROOT / "miscolandia-pack.zip"


def midi_to_freq(midi: int) -> float:
    return 440.0 * (2.0 ** ((midi - 69) / 12.0))


class TrackRenderer:
    def __init__(self, duration_sec: float):
        self.n = int(SR * duration_sec)
        self.l = np.zeros(self.n, dtype=np.float64)
        self.r = np.zeros(self.n, dtype=np.float64)

    def _add(self, start_sec: float, wave_l: np.ndarray, wave_r: np.ndarray):
        i0 = int(start_sec * SR)
        if i0 >= self.n or i0 + len(wave_l) <= 0:
            return
        s0 = max(0, -i0)
        d0 = max(0, i0)
        count = min(len(wave_l) - s0, self.n - d0)
        if count <= 0:
            return
        self.l[d0 : d0 + count] += wave_l[s0 : s0 + count]
        self.r[d0 : d0 + count] += wave_r[s0 : s0 + count]

    def piano(self, start_sec: float, midi: int, dur_sec: float, vel: float = 0.28, pan: float = 0.0):
        total = dur_sec + 0.55
        t = np.arange(int(total * SR), dtype=np.float64) / SR
        f = midi_to_freq(midi)
        w = 2.0 * math.pi * f * t
        # Warm C418-style felt piano timbre
        tone = (
            0.58 * np.sin(w)
            + 0.24 * np.sin(2.0 * w) * np.exp(-2.8 * t)
            + 0.11 * np.sin(3.0 * w) * np.exp(-5.0 * t)
            + 0.05 * np.sin(4.0 * w) * np.exp(-7.5 * t)
        )
        atk = np.minimum(1.0, t / 0.012)
        env = atk * np.exp(-2.1 * t)
        rel_samples = max(1, int(0.18 * SR))
        if len(env) > rel_samples:
            fade_idx = max(0, int(dur_sec * SR))
            fade_len = len(env) - fade_idx
            env[fade_idx:] *= np.linspace(1.0, 0.0, fade_len)
        sig = tone * env * vel
        pan_l = math.cos((pan + 1.0) * math.pi / 4.0)
        pan_r = math.sin((pan + 1.0) * math.pi / 4.0)
        self._add(start_sec, sig * pan_l, sig * pan_r)

    def celesta(self, start_sec: float, midi: int, dur_sec: float, vel: float = 0.22, pan: float = 0.0):
        total = dur_sec + 0.65
        t = np.arange(int(total * SR), dtype=np.float64) / SR
        f = midi_to_freq(midi)
        w = 2.0 * math.pi * f * t
        tone = (
            0.66 * np.sin(w)
            + 0.22 * np.sin(2.0 * w) * np.exp(-4.5 * t)
            + 0.12 * np.sin(4.0 * w) * np.exp(-9.0 * t)
        )
        atk = np.minimum(1.0, t / 0.005)
        env = atk * np.exp(-3.0 * t)
        sig = tone * env * vel
        pan_l = math.cos((pan + 1.0) * math.pi / 4.0)
        pan_r = math.sin((pan + 1.0) * math.pi / 4.0)
        self._add(start_sec, sig * pan_l, sig * pan_r)

    def bell(self, start_sec: float, midi: int, vel: float = 0.16, pan: float = 0.0):
        total = 2.4
        t = np.arange(int(total * SR), dtype=np.float64) / SR
        f = midi_to_freq(midi)
        w = 2.0 * math.pi * f * t
        tone = (
            0.55 * np.sin(w)
            + 0.25 * np.sin(2.0 * w) * np.exp(-2.2 * t)
            + 0.12 * np.sin(2.756 * w) * np.exp(-4.2 * t)
            + 0.08 * np.sin(5.404 * w) * np.exp(-6.5 * t)
        )
        atk = np.minimum(1.0, t / 0.004)
        sig = tone * atk * np.exp(-1.55 * t) * vel
        pan_l = math.cos((pan + 1.0) * math.pi / 4.0)
        pan_r = math.sin((pan + 1.0) * math.pi / 4.0)
        self._add(start_sec, sig * pan_l, sig * pan_r)

    def pad_chord(self, start_sec: float, midis: list[int], dur_sec: float, vel: float = 0.065):
        total = dur_sec + 0.6
        t = np.arange(int(total * SR), dtype=np.float64) / SR
        l_acc = np.zeros_like(t)
        r_acc = np.zeros_like(t)
        for m in midis:
            f = midi_to_freq(m)
            wl = 2.0 * math.pi * (f * 0.9985) * t
            wr = 2.0 * math.pi * (f * 1.0015) * t
            l_acc += 0.72 * np.sin(wl) + 0.18 * np.sin(2.0 * wl) + 0.06 * np.sin(3.0 * wl)
            r_acc += 0.72 * np.sin(wr) + 0.18 * np.sin(2.0 * wr) + 0.06 * np.sin(3.0 * wr)
        env = np.minimum(1.0, t / 0.35)
        rel_start = max(0, int(dur_sec * SR))
        if rel_start < len(env):
            env[rel_start:] *= np.linspace(1.0, 0.0, len(env) - rel_start)
        env *= np.minimum(1.0, np.linspace(1.0, 0.85, len(env)))
        scale = vel / max(1, len(midis))
        self._add(start_sec, l_acc * env * scale, r_acc * env * scale)

    def sleigh_bell(self, start_sec: float, vel: float = 0.075, pan: float = 0.2):
        t = np.arange(int(0.14 * SR), dtype=np.float64) / SR
        rng = np.random.default_rng(int(start_sec * 1000) & 0xFFFF)
        metal = (
            np.sin(2.0 * math.pi * 3420 * t)
            + 0.8 * np.sin(2.0 * math.pi * 4790 * t)
            + 0.6 * np.sin(2.0 * math.pi * 6230 * t)
            + 0.35 * rng.normal(0.0, 1.0, len(t))
        )
        env = np.minimum(1.0, t / 0.002) * np.exp(-32.0 * t)
        sig = metal * env * vel
        pan_l = math.cos((pan + 1.0) * math.pi / 4.0)
        pan_r = math.sin((pan + 1.0) * math.pi / 4.0)
        self._add(start_sec, sig * pan_l, sig * pan_r)

    def soft_drum(self, start_sec: float, vel: float = 0.14):
        t = np.arange(int(0.22 * SR), dtype=np.float64) / SR
        freq = 145.0 * np.exp(-16.0 * t) + 64.0
        phase = 2.0 * math.pi * np.cumsum(freq) / SR
        rng = np.random.default_rng(int(start_sec * 997) & 0xFFFF)
        body = np.sin(phase) * np.exp(-14.0 * t) + 0.18 * rng.normal(0.0, 1.0, len(t)) * np.exp(-38.0 * t)
        sig = body * vel
        self._add(start_sec, sig * 0.92, sig * 0.92)

    def add_reverb(self):
        taps = [
            (0.043, 0.24, 0.12),
            (0.071, 0.14, 0.22),
            (0.113, 0.18, 0.10),
            (0.167, 0.09, 0.16),
            (0.241, 0.11, 0.08),
        ]
        out_l = self.l.copy()
        out_r = self.r.copy()
        for delay_s, g_same, g_cross in taps:
            d = int(delay_s * SR)
            if d >= self.n:
                continue
            out_l[d:] += self.l[:-d] * g_same + self.r[:-d] * g_cross
            out_r[d:] += self.r[:-d] * g_same + self.l[:-d] * g_cross
        return out_l, out_r

    def write_wav(self, path: Path):
        l, r = self.add_reverb()
        # Smooth 1.2s fade-out at end
        fade = min(self.n, int(1.2 * SR))
        ramp = np.linspace(1.0, 0.0, fade)
        l[-fade:] *= ramp
        r[-fade:] *= ramp
        peak = max(1e-6, float(np.max(np.abs(l))), float(np.max(np.abs(r))))
        gain = min(0.82 / peak, 1.35)
        l = np.tanh(l * gain * 0.95) * 0.85
        r = np.tanh(r * gain * 0.95) * 0.85
        pcm = np.stack([l, r], axis=1)
        pcm16 = (np.clip(pcm, -1.0, 1.0) * 32767.0).astype(np.int16)
        with wave.open(str(path), "wb") as wf:
            wf.setnchannels(2)
            wf.setsampwidth(2)
            wf.setframerate(SR)
            wf.writeframes(pcm16.tobytes())


def render_silent_night() -> TrackRenderer:
    # 3/4 Waltz at 88 BPM -> 1 beat = 0.6818s (~48s)
    beat = 60.0 / 88.0
    # (midi, beats) - 48 beats = 16 bars * 3
    melody = [
        (67, 1.5), (69, 0.5), (67, 1.0), (64, 3.0),
        (67, 1.5), (69, 0.5), (67, 1.0), (64, 3.0),
        (74, 2.0), (74, 1.0), (71, 3.0),
        (72, 2.0), (72, 1.0), (67, 3.0),
        (69, 2.0), (69, 1.0), (72, 1.5), (71, 0.5), (69, 1.0),
        (67, 1.5), (69, 0.5), (67, 1.0), (64, 3.0),
        (69, 2.0), (69, 1.0), (72, 1.5), (71, 0.5), (69, 1.0),
        (67, 1.5), (69, 0.5), (67, 1.0), (64, 3.0),
        (74, 2.0), (74, 1.0), (77, 1.5), (74, 0.5), (71, 1.0),
        (72, 3.0), (76, 3.0),
        (72, 1.5), (67, 0.5), (64, 1.0), (67, 1.5), (65, 0.5), (62, 1.0),
        (60, 6.0),
    ]
    chords = [
        (0, 6, [48, 55, 60, 64]),
        (6, 6, [48, 55, 60, 64]),
        (12, 3, [43, 55, 59, 62]),
        (15, 3, [48, 55, 60, 64]),
        (18, 3, [48, 55, 60, 64]),
        (21, 3, [41, 53, 57, 60]),
        (24, 3, [41, 53, 57, 60]),
        (27, 3, [48, 55, 60, 64]),
        (30, 3, [41, 53, 57, 60]),
        (33, 3, [41, 53, 57, 60]),
        (36, 3, [48, 55, 60, 64]),
        (39, 3, [48, 55, 60, 64]),
        (42, 3, [43, 55, 59, 65]),
        (45, 3, [48, 55, 60, 64]),
        (48, 3, [48, 55, 60, 64]),
        (51, 3, [43, 53, 55, 59]),
        (54, 6, [48, 55, 60, 64]),
    ]
    # Add total 60 beats + brief outro shimmer (~44s)
    tr = TrackRenderer(62 * beat + 2.0)
    pos = 0.0
    for m, d in melody:
        tr.piano(pos * beat, m, d * beat, vel=0.31, pan=-0.12)
        if d >= 1.5:
            tr.celesta(pos * beat, m + 12, d * beat, vel=0.14, pan=0.22)
        pos += d
    for b0, bd, ch in chords:
        tr.pad_chord(b0 * beat, ch, bd * beat, vel=0.09)
        for k in range(bd):
            tr.piano((b0 + k) * beat, ch[k % len(ch)], 1.1 * beat, vel=0.14, pan=-0.25 if k == 0 else 0.15)
        if b0 % 6 == 0:
            tr.bell(b0 * beat, ch[-1] + 12, vel=0.12, pan=0.3)
    return tr


def render_drummer_boy() -> TrackRenderer:
    # C major, 92 BPM, 4/4 (~47s)
    beat = 60.0 / 92.0
    # Phrase motifs with iconic pa-ra-pa-pam-pam
    melody = [
        # Bar 1-4
        (60, 2.0), (62, 1.0), (64, 2.5), (64, 0.5), (64, 0.5), (65, 0.5), (64, 0.5), (65, 0.5), (64, 3.0),
        (0, 1.0), (60, 0.5), (60, 0.5), (62, 1.0), (64, 1.0), (64, 1.0), (64, 0.5), (64, 0.5), (65, 0.5), (64, 0.5), (65, 0.5), (64, 3.0),
        # Mid rise
        (0, 1.0), (62, 1.0), (64, 1.0), (65, 1.0), (67, 1.0), (67, 1.0), (67, 1.0), (69, 0.5), (67, 0.5), (65, 0.5), (64, 0.5), (62, 3.0),
        (0, 1.0), (62, 1.0), (64, 1.0), (65, 1.0), (67, 1.0), (67, 1.0), (67, 1.0), (69, 0.5), (70, 0.5), (69, 0.5), (67, 0.5), (65, 2.0),
        # Descending triplets ("rom pom pom pom")
        (69, 0.5), (67, 0.5), (65, 0.5), (64, 2.5),
        (67, 0.5), (65, 0.5), (64, 0.5), (62, 2.5),
        (65, 0.5), (64, 0.5), (62, 0.5), (60, 4.0),
    ]
    total_beats = sum(d for _, d in melody) + 4.0
    tr = TrackRenderer(total_beats * beat)
    pos = 0.0
    for m, d in melody:
        if m > 0:
            tr.piano(pos * beat, m, d * beat, vel=0.30, pan=0.05)
            tr.celesta(pos * beat, m + 12, d * beat, vel=0.11, pan=-0.2)
        pos += d
    # Marching bass & soft drum cadence every beat
    prog = [[48, 55, 60], [48, 55, 64], [43, 55, 59], [41, 53, 57], [48, 55, 60], [43, 55, 59], [48, 55, 60]]
    bar = 0
    b = 0.0
    while b < total_beats - 2:
        ch = prog[bar % len(prog)]
        tr.pad_chord(b * beat, ch, 4 * beat, vel=0.075)
        for k in range(4):
            bt = b + k
            tr.soft_drum(bt * beat, vel=0.15 if k == 0 else 0.09)
            if k in (1, 3):
                tr.soft_drum((bt + 0.5) * beat, vel=0.07)
            tr.piano(bt * beat, ch[k % len(ch)], 0.9 * beat, vel=0.15, pan=-0.28)
        b += 4.0
        bar += 1
    return tr


def render_navidad_alegre() -> TrackRenderer:
    # Inspired by "All I Want for Christmas Is You" (G major): sparkling rubato celesta intro + joyful upbeat swing (~48s)
    # Intro (16 beats @ 76 BPM = 12.6s) + Upbeat Chorus/Verse (64 beats @ 136 BPM = 28.2s)
    beat_slow = 60.0 / 76.0
    intro = [
        (67, 1.5), (71, 0.5), (74, 1.0), (78, 1.0), (79, 1.5), (78, 0.5), (74, 1.0), (71, 1.0),
        (72, 1.5), (76, 0.5), (79, 1.0), (83, 1.0), (81, 1.5), (79, 0.5), (76, 1.0), (72, 1.0),
        (72, 1.5), (75, 0.5), (79, 1.0), (82, 1.0), (79, 1.5), (75, 0.5), (72, 1.0), (67, 1.0),
    ]
    intro_chords = [
        (0, 8, [43, 55, 59, 62]),
        (8, 8, [48, 55, 60, 64]),
        (16, 8, [48, 55, 60, 63]),
    ]
    beat_fast = 60.0 / 136.0
    upbeat = [
        # Bouncy joyful festive melody in G major
        (74, 1.0), (74, 0.5), (76, 0.5), (79, 1.0), (74, 1.0), (71, 1.5), (67, 0.5), (69, 1.0), (71, 1.0),
        (72, 1.0), (74, 0.5), (76, 0.5), (79, 1.0), (76, 1.0), (74, 2.0), (0, 2.0),
        (74, 1.0), (74, 0.5), (76, 0.5), (79, 1.0), (78, 1.0), (74, 1.5), (71, 0.5), (69, 1.0), (67, 1.0),
        (69, 1.0), (71, 0.5), (72, 0.5), (74, 1.0), (69, 1.0), (67, 3.0), (0, 1.0),
        # Repeat an octave brighter with flourish
        (79, 1.0), (79, 0.5), (78, 0.5), (76, 1.0), (74, 1.0), (71, 1.0), (74, 1.0), (76, 1.0), (74, 1.0),
        (72, 1.0), (74, 0.5), (76, 0.5), (79, 1.0), (76, 1.0), (74, 2.0), (0, 2.0),
        (79, 1.0), (78, 1.0), (74, 1.0), (71, 1.0), (72, 1.0), (71, 0.5), (69, 0.5), (67, 4.0),
    ]
    t0_up = 24.0 * beat_slow
    total = t0_up + (sum(d for _, d in upbeat) + 4.0) * beat_fast
    tr = TrackRenderer(total)

    p = 0.0
    for m, d in intro:
        tr.celesta(p * beat_slow, m, d * beat_slow, vel=0.25, pan=0.15)
        tr.piano(p * beat_slow, m - 12, d * beat_slow, vel=0.18, pan=-0.15)
        p += d
    for b0, bd, ch in intro_chords:
        tr.pad_chord(b0 * beat_slow, ch, bd * beat_slow, vel=0.095)
        tr.bell(b0 * beat_slow, ch[-1] + 12, vel=0.13)

    p = 0.0
    for m, d in upbeat:
        if m > 0:
            tr.piano(t0_up + p * beat_fast, m, d * beat_fast, vel=0.31, pan=-0.08)
            tr.celesta(t0_up + p * beat_fast, m + 12, d * beat_fast, vel=0.14, pan=0.2)
        p += d

    fast_chords = [
        [43, 55, 59, 62], [43, 55, 59, 62], [48, 55, 60, 64], [43, 55, 59, 62],
        [43, 55, 59, 62], [40, 52, 55, 59], [48, 55, 60, 64], [43, 55, 59, 62],
    ]
    total_fast = sum(d for _, d in upbeat)
    b = 0.0
    idx = 0
    while b < total_fast:
        ch = fast_chords[idx % len(fast_chords)]
        tr.pad_chord(t0_up + b * beat_fast, ch, 4 * beat_fast, vel=0.08)
        for k in range(4):
            bt = t0_up + (b + k) * beat_fast
            tr.piano(bt, ch[0] if k % 2 == 0 else ch[1 + (k % 2)], 0.9 * beat_fast, vel=0.19, pan=-0.3)
            tr.sleigh_bell(bt + 0.5 * beat_fast, vel=0.075, pan=0.35 if k % 2 == 0 else -0.35)
            tr.soft_drum(bt, vel=0.11 if k % 2 == 0 else 0.05)
        b += 4.0
        idx += 1
    return tr


def render_jingle_bells_medley() -> TrackRenderer:
    # Jingle Bells + We Wish You a Merry Christmas in C/F, 128 BPM (~46s)
    beat = 60.0 / 128.0
    jb = [
        (76, 1), (76, 1), (76, 2), (76, 1), (76, 1), (76, 2),
        (76, 1), (79, 1), (72, 1.5), (74, 0.5), (76, 4),
        (77, 1), (77, 1), (77, 1.5), (77, 0.5), (77, 1), (76, 1), (76, 1), (76, 0.5), (76, 0.5),
        (76, 1), (74, 1), (74, 1), (76, 1), (74, 2), (79, 2),
        (76, 1), (76, 1), (76, 2), (76, 1), (76, 1), (76, 2),
        (76, 1), (79, 1), (72, 1.5), (74, 0.5), (76, 4),
        (77, 1), (77, 1), (77, 1.5), (77, 0.5), (77, 1), (76, 1), (76, 1), (76, 0.5), (76, 0.5),
        (79, 1), (79, 1), (77, 1), (74, 1), (72, 4),
    ]
    wwy = [
        (67, 1), (72, 1), (72, 0.5), (74, 0.5), (72, 0.5), (71, 0.5), (69, 1), (69, 1), (69, 1),
        (74, 1), (74, 0.5), (76, 0.5), (74, 0.5), (72, 0.5), (71, 1), (67, 1), (67, 1),
        (76, 1), (76, 0.5), (77, 0.5), (76, 0.5), (74, 0.5), (72, 1), (69, 1), (67, 0.5), (67, 0.5),
        (69, 1), (74, 1), (71, 1), (72, 4),
    ]
    notes = jb + wwy
    total_beats = sum(d for _, d in notes) + 4
    tr = TrackRenderer(total_beats * beat)
    p = 0.0
    for m, d in notes:
        tr.piano(p * beat, m, d * beat, vel=0.30, pan=-0.1)
        tr.celesta(p * beat, m, d * beat, vel=0.18, pan=0.25)
        p += d
    chords = [[48, 55, 60, 64], [48, 55, 60, 64], [41, 53, 57, 60], [43, 55, 59, 62]]
    for b in range(0, int(total_beats), 4):
        ch = chords[(b // 4) % len(chords)]
        tr.pad_chord(b * beat, ch, 4 * beat, vel=0.075)
        for k in range(4):
            tr.sleigh_bell((b + k) * beat, vel=0.08, pan=0.3 if k % 2 == 0 else -0.3)
            tr.piano((b + k) * beat, ch[k % len(ch)], 0.9 * beat, vel=0.17, pan=-0.3)
        if b % 8 == 0:
            tr.bell(b * beat, 72, vel=0.12)
    return tr


def render_novena() -> TrackRenderer:
    # Tutaina + Campana sobre Campana in F major, 114 BPM (~46s)
    beat = 60.0 / 114.0
    tutaina = [
        (69, 1), (69, 0.5), (70, 0.5), (72, 1), (70, 0.5), (69, 0.5), (67, 3), (0, 1),
        (67, 1), (67, 0.5), (69, 0.5), (70, 1), (69, 0.5), (67, 0.5), (65, 3), (0, 1),
        (69, 1), (69, 0.5), (70, 0.5), (72, 1), (70, 0.5), (69, 0.5), (67, 3), (0, 1),
        (67, 1), (69, 1), (70, 1), (69, 1), (67, 1), (65, 1), (64, 1), (65, 3), (0, 1),
    ]
    campana = [
        (65, 1), (65, 1), (65, 1), (65, 1), (67, 1), (64, 1), (65, 2),
        (60, 1), (65, 1), (67, 1), (69, 1), (70, 1), (69, 1), (67, 2),
        (72, 1), (72, 1), (70, 1), (69, 1), (67, 1), (69, 1), (70, 1), (67, 1),
        (65, 1), (67, 1), (69, 1), (67, 1), (65, 4),
    ]
    notes = tutaina + campana
    total_beats = sum(d for _, d in notes) + 4
    tr = TrackRenderer(total_beats * beat)
    p = 0.0
    for m, d in notes:
        if m > 0:
            tr.piano(p * beat, m, d * beat, vel=0.31, pan=-0.1)
            tr.bell(p * beat, m + 12, vel=0.10, pan=0.25)
        p += d
    chords = [[41, 53, 57, 60], [48, 55, 60, 64], [46, 53, 58, 62], [41, 53, 57, 60]]
    for b in range(0, int(total_beats), 4):
        ch = chords[(b // 4) % len(chords)]
        tr.pad_chord(b * beat, ch, 4 * beat, vel=0.08)
        for k in range(4):
            tr.piano((b + k) * beat, ch[k % len(ch)], 0.9 * beat, vel=0.16, pan=-0.25)
            tr.sleigh_bell((b + k + 0.5) * beat, vel=0.06, pan=0.3)
    return tr


def render_velitas() -> TrackRenderer:
    # Tranquil C418-style nocturnal ambient piano & celesta in Dmaj9 -> Bm7 -> Gmaj7 -> A6 (72 BPM, ~50s)
    beat = 60.0 / 72.0
    bars = [
        [50, 57, 61, 64, 66],
        [47, 54, 57, 62, 66],
        [43, 50, 54, 59, 64],
        [45, 52, 57, 61, 66],
    ]
    tr = TrackRenderer(60 * beat)
    for idx in range(14):
        ch = bars[idx % len(bars)]
        b0 = idx * 4.0
        tr.pad_chord(b0 * beat, ch[:4], 4 * beat, vel=0.085)
        # Gentle cascading piano notes
        seq = [ch[0], ch[1], ch[2], ch[3], ch[4], ch[3], ch[2], ch[1]]
        for k, n in enumerate(seq):
            t_note = (b0 + k * 0.5) * beat
            tr.piano(t_note, n, 1.8 * beat, vel=0.24, pan=((k % 4) - 1.5) * 0.18)
            if k in (0, 4, 6):
                tr.celesta(t_note + 0.02, n + 12, 1.5 * beat, vel=0.15, pan=-0.25 if k == 4 else 0.25)
        if idx % 2 == 0:
            tr.bell(b0 * beat, ch[-1] + 12, vel=0.11, pan=0.0)
    return tr


def render_halloween() -> TrackRenderer:
    # Spooky D minor nocturnal waltz + deep bell, 96 BPM (~45s)
    beat = 60.0 / 96.0
    melody = [
        (74, 0.5), (73, 0.5), (74, 2.0), (69, 1.0), (70, 2.0), (67, 1.0),
        (69, 2.0), (65, 1.0), (64, 3.0),
        (62, 1.0), (65, 1.0), (69, 1.0), (74, 2.0), (73, 1.0),
        (70, 1.5), (69, 0.5), (67, 1.0), (69, 3.0),
        (74, 0.5), (76, 0.5), (77, 2.0), (76, 1.0), (74, 2.0), (72, 1.0),
        (70, 2.0), (69, 1.0), (67, 3.0),
        (64, 1.0), (67, 1.0), (70, 1.0), (69, 2.0), (64, 1.0),
        (62, 6.0),
    ]
    total_beats = sum(d for _, d in melody) + 4
    tr = TrackRenderer(total_beats * beat)
    p = 0.0
    for m, d in melody:
        tr.piano(p * beat, m, d * beat, vel=0.28, pan=-0.12)
        tr.celesta(p * beat, m - 12, d * beat, vel=0.12, pan=0.25)
        p += d
    chords = [[38, 50, 53, 57], [46, 53, 58, 62], [45, 52, 57, 61], [38, 50, 53, 57]]
    for b in range(0, int(total_beats), 3):
        ch = chords[(b // 3) % len(chords)]
        tr.pad_chord(b * beat, ch, 3 * beat, vel=0.095)
        tr.bell(b * beat, ch[0] + 12, vel=0.14 if b % 6 == 0 else 0.07)
    return tr


def render_fiesta_colombia() -> TrackRenderer:
    # Upbeat festive C-F-G celebration groove, 120 BPM (~44s)
    beat = 60.0 / 120.0
    melody = [
        (72, 0.5), (76, 0.5), (79, 1.0), (76, 0.5), (79, 0.5), (81, 1.0),
        (79, 1.0), (77, 0.5), (76, 0.5), (74, 2.0),
        (74, 0.5), (77, 0.5), (81, 1.0), (79, 0.5), (77, 0.5), (76, 1.0),
        (74, 1.0), (72, 0.5), (71, 0.5), (72, 2.0),
    ] * 4
    total_beats = sum(d for _, d in melody) + 4
    tr = TrackRenderer(total_beats * beat)
    p = 0.0
    for m, d in melody:
        tr.piano(p * beat, m, d * beat, vel=0.29, pan=-0.1)
        tr.celesta(p * beat, m, d * beat, vel=0.18, pan=0.25)
        p += d
    chords = [[48, 55, 60, 64], [41, 53, 57, 60], [43, 55, 59, 62], [48, 55, 60, 64]]
    for b in range(0, int(total_beats), 4):
        ch = chords[(b // 4) % len(chords)]
        tr.pad_chord(b * beat, ch, 4 * beat, vel=0.075)
        for k in range(4):
            tr.soft_drum((b + k) * beat, vel=0.13 if k % 2 == 0 else 0.07)
            tr.sleigh_bell((b + k + 0.5) * beat, vel=0.065)
            tr.piano((b + k) * beat, ch[k % len(ch)], 0.8 * beat, vel=0.16, pan=-0.28)
    return tr


TRACKS = {
    "noche_de_paz": ("music.noche_de_paz", render_silent_night),
    "el_tamborilero": ("music.el_tamborilero", render_drummer_boy),
    "navidad_alegre": ("music.navidad_alegre", render_navidad_alegre),
    "jingle_bells": ("music.jingle_bells", render_jingle_bells_medley),
    "villancico_novena": ("music.villancico_novena", render_novena),
    "velitas_ambiente": ("music.velitas_ambiente", render_velitas),
    "halloween_misterio": ("music.halloween_misterio", render_halloween),
    "fiesta_colombia": ("music.fiesta_colombia", render_fiesta_colombia),
}


def find_custom_override(name: str) -> Path | None:
    if not CUSTOM_DIR.exists():
        return None
    for ext in (".ogg", ".mp3", ".wav", ".flac", ".m4a"):
        cand = CUSTOM_DIR / f"{name}{ext}"
        if cand.exists():
            return cand
    return None


def main():
    CUSTOM_DIR.mkdir(parents=True, exist_ok=True)
    if BUILD_DIR.exists():
        shutil.rmtree(BUILD_DIR)
    sounds_dir = BUILD_DIR / "assets" / "miscolandia" / "sounds" / "music"
    sounds_dir.mkdir(parents=True, exist_ok=True)

    sounds_json = {}
    durations = {}
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        for key, (event_name, gen_fn) in TRACKS.items():
            ogg_out = sounds_dir / f"{key}.ogg"
            custom = find_custom_override(key)
            if custom is not None:
                print(f"[Pack] Usando audio custom: {custom.name} -> {ogg_out.name}")
                subprocess.run(
                    ["ffmpeg", "-y", "-i", str(custom), "-ac", "2", "-ar", "44100", "-c:a", "libvorbis", "-q:a", "3", str(ogg_out)],
                    check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                )
            else:
                print(f"[Pack] Sintetizando pista estilo Minecraft: {key}...")
                tr = gen_fn()
                wav_tmp = tmp_dir / f"{key}.wav"
                tr.write_wav(wav_tmp)
                subprocess.run(
                    ["ffmpeg", "-y", "-i", str(wav_tmp), "-c:a", "libvorbis", "-q:a", "3", str(ogg_out)],
                    check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                )

            probe = subprocess.check_output(
                ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=noprint_wrappers=1:nokey=1", str(ogg_out)],
                text=True,
            ).strip()
            durations[key] = round(float(probe), 1)
            sounds_json[event_name] = {
                "sounds": [{"name": f"miscolandia:music/{key}", "stream": True}]
            }

    pack_mcmeta = {
        "pack": {
            "description": "Miscolandia Forever World - Música de Temporada y Eventos",
            "min_format": PACK_FORMAT,
            "max_format": PACK_FORMAT,
        }
    }
    (BUILD_DIR / "pack.mcmeta").write_text(json.dumps(pack_mcmeta, ensure_ascii=False, indent=2), encoding="utf-8")
    (BUILD_DIR / "assets" / "miscolandia" / "sounds.json").write_text(
        json.dumps(sounds_json, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    if ZIP_PATH.exists():
        ZIP_PATH.unlink()
    with zipfile.ZipFile(ZIP_PATH, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for file_path in sorted(BUILD_DIR.rglob("*")):
            if file_path.is_file():
                zf.write(file_path, file_path.relative_to(BUILD_DIR).as_posix())

    sha1 = hashlib.sha1(ZIP_PATH.read_bytes()).hexdigest().lower()
    size_mb = ZIP_PATH.stat().st_size / (1024 * 1024)
    shutil.rmtree(BUILD_DIR)
    print(f"\n[OK] Resource Pack listo: {ZIP_PATH} ({size_mb:.2f} MB)")
    print(f"[SHA1] {sha1}")
    print("[Duraciones]", json.dumps(durations, ensure_ascii=False))


if __name__ == "__main__":
    main()
