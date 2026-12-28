#!/usr/bin/env python3
"""
TTS-сервер Erika: tiny-voca-ru (PyTorch CPU) за NDJSON-over-TCP.

Протокол (один запрос = одна строка JSON + \\n):
  {"type":"ping"}                                            -> {"status":"ok","sample_rate":24000}
  {"type":"synthesize","text":"...","voice":"F","speed":1.0}
      -> строка JSON {"status":"ok","bytes":N,"sample_rate":24000} + ровно N байт PCM16 LE (mono)

Сервер — отдельный процесс (ThreadingTCPServer): рестарт Java его НЕ убивает.
Модель загружается лениво при первом запросе (или сразу с --preload),
синтез сериализуется локом (PyTorch CPU-модель не потокобезопасна).
"""
import argparse
import json
import os
import struct
import sys
import threading
from pathlib import Path
from socketserver import StreamRequestHandler, ThreadingTCPServer

import numpy as np

SAMPLE_RATE_FALLBACK = 24000
# Каталог кэша Hugging Face: в Docker — именованный volume (/models),
# локально — ~/.cache/huggingface (по умолчанию huggingface_hub).
MODEL_DIR = os.environ.get("TTS_MODEL_DIR", "").strip() or None


def _has_cached_model(cache_dir: Path) -> bool:
    """Есть ли в HF-кэше уже скачанный model.safetensors (любой snapshot)."""
    try:
        return any(cache_dir.rglob("model.safetensors")) if cache_dir.is_dir() else False
    except OSError:
        return False


class Synth:
    def __init__(self):
        self._lock = threading.Lock()
        self._synth = None
        self._rate = SAMPLE_RATE_FALLBACK

    def load(self):
        with self._lock:
            if self._synth is not None:
                return
            print("[TTS] Loading tiny-voca-ru (torch)…", flush=True)
            from tiny_voca_ru import Synthesizer
            # Кэш в TTS_MODEL_DIR (Docker: volume /models). Если model.safetensors
            # уже есть — это cache hit, скачивание не должно начинаться.
            cached = bool(MODEL_DIR) and _has_cached_model(Path(MODEL_DIR))
            if cached:
                print("[TTS] TTS model found in cache, skipping download", flush=True)
            else:
                print("[TTS] Downloading TTS model…", flush=True)
            # Без backend: auto-выбор — PyTorch, если torch+safetensors установлены
            # (extra [torch]); omograph.onnx для stress="full" качается отдельно.
            self._synth = Synthesizer.from_pretrained(
                "egnch/tiny-voca-ru", cache_dir=MODEL_DIR)
            if not cached:
                print("[TTS] TTS model downloaded successfully", flush=True)
            print("[TTS] TTS model ready", flush=True)
            self._rate = int(getattr(self._synth, "sample_rate", SAMPLE_RATE_FALLBACK))
            print(f"[TTS] Ready, sample_rate={self._rate}", flush=True)

    def synthesize(self, text, voice="F", speed=1.0, pitch_shift=0.0, stress="full"):
        self.load()
        with self._lock:
            result = self._synth.synthesize(
                text, voice=voice, speed=float(speed),
                pitch_shift=float(pitch_shift), stress=stress)
        audio = np.clip(np.asarray(result.audio, dtype=np.float32), -1.0, 1.0)
        pcm = (audio * 32767.0).astype("<i2").tobytes()
        return pcm, int(getattr(result, "sample_rate", self._rate))


SYNTH = Synth()


class Handler(StreamRequestHandler):
    def handle(self):
        rfile, wfile = self.rfile, self.wfile
        while True:
            line = rfile.readline()
            if not line:
                return
            try:
                req = json.loads(line.decode("utf-8").strip())
            except Exception as e:
                self._send_json({"status": "error", "error": f"bad json: {e}"})
                continue
            try:
                kind = req.get("type")
                if kind == "ping":
                    self._send_json({"status": "ok", "sample_rate": SYNTH._rate})
                elif kind == "synthesize":
                    text = str(req.get("text", "")).strip()
                    if not text:
                        self._send_json({"status": "error", "error": "empty text"})
                        continue
                    pcm, rate = SYNTH.synthesize(
                        text,
                        voice=req.get("voice", "F"),
                        speed=req.get("speed", 1.0),
                        pitch_shift=req.get("pitch_shift", 0.0),
                        stress=req.get("stress", "full"),
                    )
                    self._send_json({"status": "ok", "bytes": len(pcm), "sample_rate": rate})
                    wfile.write(pcm)
                    wfile.flush()
                else:
                    self._send_json({"status": "error", "error": f"unknown type: {kind!r}"})
            except Exception as e:
                print(f"[TTS] error: {e}", file=sys.stderr, flush=True)
                self._send_json({"status": "error", "error": str(e)})

    def _send_json(self, obj):
        self.wfile.write((json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8"))
        self.wfile.flush()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default=os.environ.get("TTS_HOST", "0.0.0.0"))
    ap.add_argument("--port", type=int, default=int(os.environ.get("TTS_PORT", "9001")))
    ap.add_argument("--preload", action="store_true", help="загрузить модель сразу при старте")
    args = ap.parse_args()
    if args.preload:
        SYNTH.load()
    server = ThreadingTCPServer((args.host, args.port), Handler)
    server.daemon_threads = True
    print(f"[TTS] Listening on {args.host}:{args.port}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("[TTS] Stopping…", flush=True)
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
