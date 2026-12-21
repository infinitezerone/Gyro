#!/usr/bin/env python3
"""Compare TEN and FireRedVAD on the same 16 kHz mono PCM16 WAV.

Install: pip install sherpa-onnx==2.0.4 onnxruntime numpy kaldi-native-fbank
Models: download ten-vad.onnx and fire_red_vad.onnx from
https://github.com/k2-fsa/sherpa-onnx/releases/tag/asr-models
Optional --reference is a JSON array of [start_seconds, end_seconds] speech intervals.
Example:
  python scripts/compare_vad.py --wav clip.wav --ten-model ten-vad.onnx --fire-model fire_red_vad.onnx
Convert clips with: ffmpeg -i input.mp4 -ar 16000 -ac 1 -c:a pcm_s16le clip.wav
This desktop experiment uses sherpa's TEN segmenter and a separate FireRed
segmenter with five-frame smoothing. Timings include model initialization and
Python frontend overhead, so they are not an Android performance benchmark.
"""
import argparse
import json
import time
import wave
from collections import deque
from pathlib import Path

import kaldi_native_fbank as knf
import numpy as np
import onnxruntime as ort
import sherpa_onnx as sherpa

RATE = 16000


def read_wav(path):
    with wave.open(str(path), "rb") as wav:
        if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth(), wav.getcomptype()) != (
            RATE, 1, 2, "NONE"
        ):
            raise ValueError("Expected 16 kHz mono PCM16 WAV")
        return np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2").copy()


def ten_segments(samples, model):
    config = sherpa.VadModelConfig()
    config.sample_rate = RATE
    config.num_threads = 2
    config.ten_vad = sherpa.TenVadModelConfig(
        model=str(model), threshold=0.38, min_silence_duration=0.4,
        min_speech_duration=0.2, window_size=256, max_speech_duration=8.0,
    )
    detector = sherpa.VoiceActivityDetector(config, buffer_size_in_seconds=30)
    result = []

    def drain():
        while not detector.empty():
            segment = detector.front
            start = int(segment.start)
            end = start + len(segment.samples)
            if end - start >= int(0.18 * RATE):
                result.append((max(0, start - 2400), min(len(samples), end + 2400)))
            detector.pop()

    waveform = samples.astype(np.float32) / 32768
    for offset in range(0, len(waveform), 256):
        detector.accept_waveform(waveform[offset:offset + 256])
        drain()
    detector.flush()
    drain()
    return result


class SpeechSegments:
    """Threshold, minimum duration and silence hold for FireRed frame scores."""

    def __init__(self, length):
        self.length = length
        self.scores = deque(maxlen=5)
        self.start = None
        self.active = False
        self.silence = None
        self.result = []

    def add(self, position, probability):
        self.scores.append(probability)
        speech = sum(self.scores) / len(self.scores) >= 0.38
        if speech:
            self.silence = None
            if self.start is None:
                self.start = position
            if position - self.start >= int(0.2 * RATE):
                self.active = True
        elif not self.active:
            self.start = None
        elif self.silence is None:
            self.silence = position
        elif position - self.silence >= int(0.4 * RATE):
            self.finish_segment(self.silence)
        if self.active and position - self.start >= 8 * RATE:
            self.finish_segment(position)

    def finish_segment(self, end):
        if self.active:
            self.result.append((max(0, self.start - 2400), min(self.length, end + 2400)))
        self.start = None
        self.active = False
        self.silence = None

    def finish(self):
        if self.active:
            self.finish_segment(self.length)
        return self.result


def fire_segments(samples, model):
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    session = ort.InferenceSession(str(model), sess_options=options, providers=["CPUExecutionProvider"])
    meta = session.get_modelmeta().custom_metadata_map
    if meta.get("model_type") != "fire-red-vad" or meta.get("normalize_samples") != "0":
        raise ValueError("Expected sherpa-onnx FireRedVAD streaming export with CMVN metadata")
    if int(meta["sample_rate"]) != RATE or int(meta["feat_dim"]) != 80:
        raise ValueError("Unsupported FireRedVAD frontend")
    mean = np.fromstring(meta["neg_mean"], sep=",", dtype=np.float32)
    scale = np.fromstring(meta["inv_stddev"], sep=",", dtype=np.float32)
    if mean.shape != (80,) or scale.shape != (80,):
        raise ValueError("Invalid CMVN metadata")
    state = np.zeros((int(meta["num_caches"]), 1, int(meta["cache_channels"]),
                      int(meta["cache_length"])), dtype=np.float32)
    opts = knf.FbankOptions()
    opts.frame_opts.samp_freq = RATE
    opts.frame_opts.frame_length_ms = int(meta["frame_length"]) * 1000 / RATE
    opts.frame_opts.frame_shift_ms = int(meta["frame_shift"]) * 1000 / RATE
    opts.frame_opts.dither = 0
    opts.frame_opts.snip_edges = True
    opts.mel_opts.num_bins = 80
    fbank = knf.OnlineFbank(opts)
    # FireRedVAD expects raw PCM amplitudes for its Kaldi frontend.
    fbank.accept_waveform(RATE, samples.astype(np.float32).tolist())
    fbank.input_finished()
    segments = SpeechSegments(len(samples))
    shift = int(meta["frame_shift"])
    for index in range(fbank.num_frames_ready):
        feature = (np.asarray(fbank.get_frame(index), dtype=np.float32) + mean) * scale
        probability, state = session.run(
            ["probs", "caches_out"], {"feat": feature.reshape(1, 1, 80), "caches_in": state}
        )
        segments.add(index * shift, float(probability.reshape(-1)[0]))
    return segments.finish()


def coverage(intervals, length):
    # A 10 ms grid makes overlapping padded intervals count only once.
    mask = np.zeros((length + 159) // 160, dtype=bool)
    for start, end in intervals:
        start = max(0, start)
        end = min(length, end)
        if end > start:
            mask[start // 160:(end + 159) // 160] = True
    return mask


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--wav", type=Path, required=True)
    parser.add_argument("--ten-model", type=Path, required=True)
    parser.add_argument("--fire-model", type=Path, required=True)
    parser.add_argument("--reference", type=Path)
    args = parser.parse_args()
    samples = read_wav(args.wav)
    reference = None
    if args.reference:
        pairs = json.loads(args.reference.read_text(encoding="utf-8"))
        reference = coverage([(round(a * RATE), round(b * RATE)) for a, b in pairs], len(samples))
    report = {"audio_seconds": len(samples) / RATE, "grid_seconds": 0.01}
    for name, run, model in (("ten", ten_segments, args.ten_model),
                             ("fire_red", fire_segments, args.fire_model)):
        started = time.perf_counter()
        intervals = run(samples, model)
        elapsed = time.perf_counter() - started
        detected = coverage(intervals, len(samples))
        result = {
            "elapsed_seconds": round(elapsed, 3),
            "speech_seconds": round(float(detected.sum()) * 0.01, 2),
            "segments_seconds": [[round(a / RATE, 3), round(b / RATE, 3)] for a, b in intervals],
        }
        if reference is not None:
            result["miss_seconds"] = round(float((reference & ~detected).sum()) * 0.01, 2)
            result["false_alarm_seconds"] = round(float((~reference & detected).sum()) * 0.01, 2)
        report[name] = result
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
