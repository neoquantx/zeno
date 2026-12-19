"""Exports openWakeWord v0.6.0 reference outputs for the Kotlin wake-word pipeline tests.

For each 16 kHz mono 16-bit WAV it writes, into OUT_DIR:
  <name>.wav              the audio (copied)
  <name>.scores.txt       one streaming Model.predict score per 1280-sample chunk
  <name>.embeddings.bin   the embedding added for each chunk, float32 little-endian, 96 per chunk

openWakeWord seeds its embedding buffer with np.random noise; here it is replaced with the same
deterministic noise as WakeWordPipeline.startupNoise(), so Kotlin and Python match from the first chunk.

Usage (with the training venv):
  ~/ZenoTraining/venv/bin/python tools/wakeword_reference.py OUT_DIR clip1.wav [clip2.wav ...]
"""
import os
import shutil
import sys

import numpy as np
from scipy.io import wavfile

TRAINING = os.path.expanduser("~/ZenoTraining")
MODELS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "wakeword")
sys.path.insert(0, os.path.join(TRAINING, "openWakeWord"))
import openwakeword  # noqa: E402

CHUNK = 1280
MASK = (1 << 64) - 1


def startup_noise():
    state, out = 0x5A454E4F, np.empty(16000 * 4, dtype=np.int16)
    for i in range(out.size):
        state = (state * 6364136223846793005 + 1442695040888963407) & MASK
        out[i] = ((state >> 33) % 2000) - 1000
    return out


def main():
    out_dir, clips = sys.argv[1], sys.argv[2:]
    os.makedirs(out_dir, exist_ok=True)
    noise = startup_noise()
    for clip in clips:
        sr, audio = wavfile.read(clip)
        assert sr == 16000 and audio.dtype == np.int16 and audio.ndim == 1, (clip, sr, audio.dtype, audio.shape)
        oww = openwakeword.Model(
            wakeword_models=[os.path.join(MODELS, "zeno.onnx")],
            inference_framework="onnx",
            melspec_model_path=os.path.join(MODELS, "melspectrogram.onnx"),
            embedding_model_path=os.path.join(MODELS, "embedding_model.onnx"),
        )
        oww.preprocessor.feature_buffer = oww.preprocessor._get_embeddings(noise)
        scores, embeddings = [], []
        for i in range(0, len(audio) - CHUNK + 1, CHUNK):
            scores.append(oww.predict(audio[i:i + CHUNK])["zeno"])
            embeddings.append(oww.preprocessor.feature_buffer[-1].astype("<f4"))
        name = os.path.splitext(os.path.basename(clip))[0]
        if os.path.abspath(clip) != os.path.abspath(os.path.join(out_dir, name + ".wav")):
            shutil.copyfile(clip, os.path.join(out_dir, name + ".wav"))
        with open(os.path.join(out_dir, name + ".scores.txt"), "w") as fh:
            fh.writelines(f"{s:.8f}\n" for s in scores)
        np.asarray(embeddings, dtype="<f4").tofile(os.path.join(out_dir, name + ".embeddings.bin"))
        print(f"{name}: {len(scores)} chunks, max score {max(scores):.4f}")


if __name__ == "__main__":
    main()
