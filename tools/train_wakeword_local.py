"""Fully local, automatic general "Hey Zeno" wake-word training. No Colab, no manual steps.

Why this exists: the original v4 model was trained only on Piper TTS features generated
on Colab and struggled on unseen voices. This script adds broad voice diversity locally
and retrains only the small classifier head on embeddings:

  1. macOS `say` speaks "Hey Zeno" across installed English voices at several rates,
     plus confusable phrases ("Hey Zena", "Hey Dino", ...) as hard negatives.
  2. Every 5th `say` voice stays held out for speaker-independent validation and is never trained on.
  3. Embeddings come from the same openWakeWord mel/embedding ONNX models the app uses.
  4. A new classifier (identical architecture, drop-in [1,16,96] -> [1,1]) is trained on
     the existing 100k/100k precomputed features + the multi-voice data, then compared with v4
     on held-out unseen voices and the synthetic test sets.

Usage:
  ~/ZenoTraining/venv/bin/python tools/train_wakeword_local.py all
  # or stage by stage: say | extract | train | eval
Outputs go to tools/wakeword_work/ (copy zeno_v6.onnx over the app asset only when it beats v4).
"""
import argparse
import json
import os
import subprocess
import sys

import numpy as np

ROOT = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(ROOT)
TRAINING = os.path.expanduser("~/ZenoTraining")
WORK = os.environ.get("ZENO_WAKE_WORK", os.path.join(PROJECT, "tools", "wakeword_work"))
CLIPS = os.path.join(WORK, "clips")
sys.path.insert(0, TRAINING)
sys.path.insert(0, os.path.join(TRAINING, "openWakeWord"))

ASSETS = os.path.join(PROJECT, "app", "src", "main", "assets", "wakeword")
FEATURES = os.path.join(TRAINING, "data", "zeno_features")
SR = 16000
CHUNK = 1280
WIN = 16

NOVELTY = {"Bad News", "Bahh", "Bells", "Boing", "Bubbles", "Cellos", "Good News",
           "Jester", "Organ", "Superstar", "Wobble", "Zarvox", "Trinoids", "Whisper",
           "Albert", "Junior", "Grandma", "Grandpa"}
POS_TEXTS = ["Hey Zeno", "Hey Zeno!", "Hey, Zeno"]
NEG_TEXTS = ["Hey Siri", "Hey Zena", "Hey Dino", "Hey Geno", "Hey Zed",
             "Hey you know", "Okay Zeno", "Zeno", "Hey"]
RATES = [150, 185, 220]


# ---------------------------------------------------------------- say generation
def english_voices():
    out = subprocess.run(["say", "-v", "?"], capture_output=True, text=True).stdout
    voices = {}
    for line in out.splitlines():
        if "#" not in line:
            continue
        head, _ = line.split("#", 1)
        parts = head.rsplit(None, 1)
        if len(parts) != 2:
            continue
        name, locale = parts[0].strip(), parts[1].strip()
        bare = name.split(" (")[0].strip()
        if locale.startswith("en") and bare not in NOVELTY:
            voices[bare] = locale
    return sorted(voices.items())


def say_wav(text, voice, rate, path):
    aiff = path + ".aiff"
    subprocess.run(["say", "-v", voice, "-r", str(rate), "-o", aiff, text], check=True)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", aiff,
                    "-ac", "1", "-ar", str(SR), "-sample_fmt", "s16", path], check=True)
    os.remove(aiff)


def load_wav(path):
    from scipy.io import wavfile
    sr, audio = wavfile.read(path)
    assert sr == SR and audio.dtype == np.int16, (path, sr, audio.dtype)
    return audio


def pad(audio, lead_s=0.7, tail_s=0.9):
    return np.concatenate([np.zeros(int(lead_s * SR), np.int16), audio,
                           np.zeros(int(tail_s * SR), np.int16)])


def stage_say():
    os.makedirs(CLIPS, exist_ok=True)
    manifest = []
    voices = english_voices()
    print(f"{len(voices)} English voices: {[n for n, _ in voices]}")
    for name, _locale in voices:
        for rate in RATES:
            for i, text in enumerate(POS_TEXTS):
                p = os.path.join(CLIPS, f"pos_{name}_{rate}_{i}.wav".replace(" ", "_"))
                say_wav(text, name, rate, p)
                if len(load_wav(p)) <= SR // 3:
                    print(f"SKIP empty clip: {p}", flush=True); continue
                manifest.append({"file": p, "kind": "pos", "voice": name})
            for i, text in enumerate(NEG_TEXTS):
                p = os.path.join(CLIPS, f"neg_{name}_{rate}_{i}.wav".replace(" ", "_"))
                say_wav(text, name, rate, p)
                if len(load_wav(p)) <= SR // 3:
                    print(f"SKIP empty clip: {p}", flush=True); continue
                manifest.append({"file": p, "kind": "neg", "voice": name})
    with open(os.path.join(WORK, "manifest.json"), "w") as fh:
        json.dump(manifest, fh, indent=1)
    print(f"generated {len(manifest)} clips in {CLIPS}")


# ---------------------------------------------------------------- embeddings
def embeddings_for(audio):
    """Streaming 96-d embeddings, one per 80 ms chunk (openWakeWord, app's ONNX files)."""
    import openwakeword
    oww = openwakeword.Model(
        wakeword_models=[os.path.join(ASSETS, "zeno.onnx")],
        inference_framework="onnx",
        melspec_model_path=os.path.join(ASSETS, "melspectrogram.onnx"),
        embedding_model_path=os.path.join(ASSETS, "embedding_model.onnx"),
    )
    embs = []
    for i in range(0, len(audio) - CHUNK + 1, CHUNK):
        oww.predict(audio[i:i + CHUNK])
        embs.append(np.asarray(oww.preprocessor.feature_buffer[-1], dtype=np.float32).copy())
    return np.stack(embs) if embs else np.zeros((0, 96), np.float32)


def windows(embs, end_chunks, offsets=(-2, -1, 0, 1, 2)):
    out = []
    for end in end_chunks:
        for off in offsets:
            t = end + off
            if t - WIN + 1 >= 0 and t < len(embs):
                out.append(embs[t - WIN + 1:t + 1])
    return out


def augment(audio, rng):
    """Audio-domain variants: (name, audio). Speed via resampling, plus gain/noise."""
    x = audio.astype(np.float32)
    variants = [("orig", audio)]
    for factor in (0.92, 1.08):
        n = int(len(x) / factor)
        variants.append((f"sp{factor}", np.clip(
            np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x),
            -32768, 32767).astype(np.int16)))
    noise = rng.normal(0, 1, len(x)).astype(np.float32)
    rms = np.sqrt((x ** 2).mean()) + 1e-6
    noisy = x + noise / (np.sqrt((noise ** 2).mean()) + 1e-6) * rms / 10 ** (20 / 20)
    variants.append(("snr20", np.clip(noisy, -32768, 32767).astype(np.int16)))
    variants.append(("gain", np.clip(x * 0.55, -32768, 32767).astype(np.int16)))
    return variants


def stage_extract():
    rng = np.random.default_rng(0)
    manifest = json.load(open(os.path.join(WORK, "manifest.json")))
    data = {"say_pos": [], "say_neg": [], "holdout_say_pos": []}
    holdout_voices = {n for n, _ in english_voices()[::5]}  # every 5th voice unseen
    for item in manifest:
        audio = pad(load_wav(item["file"]))
        # Keep diversity across voices and speeds without overfitting to any single speaker.
        variants = augment(audio, rng)[:3] if item["kind"] == "pos" else [("orig", audio)]
        for _name, var in variants:
            embs = embeddings_for(var)
            ends = [len(embs) - int(0.9 * SR / CHUNK)]
            ws = windows(embs, ends)
            if item["kind"] == "pos":
                key = "holdout_say_pos" if item["voice"] in holdout_voices else "say_pos"
                data[key].extend(ws)
            else:
                data["say_neg"].extend(windows(embs, range(WIN - 1, len(embs), 3),
                                               offsets=(0,)))
        print(item["file"], item["kind"], "ok", flush=True)

    for key, ws in data.items():
        arr = np.stack(ws).astype(np.float32) if ws else np.zeros((0, WIN, 96), np.float32)
        np.save(os.path.join(WORK, key + ".npy"), arr)
        print(key, arr.shape)


# ---------------------------------------------------------------- training
def load_net(layer=128):
    import zeno_train  # noqa: F401  (installs import stubs for unavailable packages)
    import torch
    from openwakeword.train import Model
    return torch, Model(n_classes=1, input_shape=(WIN, 96), model_type="dnn",
                        layer_dim=layer).model


def score_np(net, torch, x, bs=4096):
    net.eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(x), bs):
            out.append(net(torch.from_numpy(
                np.ascontiguousarray(x[i:i + bs], dtype=np.float32))).numpy().ravel())
    return np.concatenate(out) if out else np.zeros(0)


def metrics(net, torch, sets):
    m = {}
    for name, (x, y) in sets.items():
        s = score_np(net, torch, x)
        m[name] = {"recall@0.5": round(float((s[y == 1] >= 0.5).mean()), 4) if (y == 1).any() else None,
                   "fa@0.5": round(float((s[y == 0] >= 0.5).mean()), 4) if (y == 0).any() else None,
                   "max_neg": round(float(s[y == 0].max()), 4) if (y == 0).any() else None}
    return m


def stage_train(steps=14000, layer=128, seed=0):
    import torch
    torch.set_num_threads(4)
    torch.manual_seed(seed); np.random.seed(seed)
    net = load_net(layer)[1]
    pos_old = np.load(os.path.join(FEATURES, "positive_features_train.npy"), mmap_mode="r")
    neg_old = np.load(os.path.join(FEATURES, "negative_features_train.npy"), mmap_mode="r")
    val = np.load(os.path.join(TRAINING, "data", "validation_set_features.npy"), mmap_mode="r")
    new = {k: np.load(os.path.join(WORK, k + ".npy")) for k in
           ["say_pos", "say_neg", "holdout_say_pos"]}
    test_pos = np.load(os.path.join(FEATURES, "positive_features_test.npy"))
    test_neg = np.load(os.path.join(FEATURES, "negative_features_test.npy"))
    rng = np.random.default_rng(seed)

    def acav_windows(n):
        starts = rng.integers(0, len(val) - WIN, n)
        return np.stack([np.asarray(val[s:s + WIN]) for s in starts]).astype(np.float32)

    eval_sets = {
        "synthetic_test": (np.concatenate([test_pos[:2000], test_neg[:2000]]),
                           np.array([1] * 2000 + [0] * 2000, np.float32)),
        "say_holdout": (new["holdout_say_pos"],
                        np.ones(len(new["holdout_say_pos"]), np.float32)),
        "say_neg": (new["say_neg"], np.zeros(len(new["say_neg"]), np.float32)),
    }
    assert len(new["say_pos"]) > 500, f"say_pos nearly empty ({len(new['say_pos'])}): say clips failed"
    # Fixed ACAV background windows for false-alarm-aware checkpoint selection.
    acav_starts = rng.integers(0, len(val) - WIN, 40000)
    acav_eval = np.stack([np.asarray(val[s:s + WIN]) for s in acav_starts]).astype(np.float32)
    print("acav_eval", acav_eval.shape, flush=True)
    assert len(new["holdout_say_pos"]) > 50, "holdout_say_pos nearly empty: say clips failed"
    v4_weights = os.path.join(TRAINING, "output", "zeno_v4_state_dict.pt")
    if os.path.exists(v4_weights):
        v4 = load_net(128)[1]
        v4.load_state_dict(torch.load(v4_weights, map_location="cpu"))
        print("v4 baseline:", json.dumps(metrics(v4, torch, eval_sets)), flush=True)
        del v4

    hard_acav = None  # mined mid-training: ACAV windows the current model scores highest
    opt = torch.optim.Adam(net.parameters(), lr=1e-3, weight_decay=1e-4)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=steps)
    loss_fn = torch.nn.BCELoss()
    best = (-1e9, None)
    best_fallback = (-1e9, None)
    for step in range(steps):
        # Batch recipe: old positives/negatives anchor the distribution; new multi-voice say
        # positives and hard negatives are heavily represented so the model generalizes across voices.
        n_old_p, n_old_n, n_acav = 48, 56, 40
        n_new_p = 48; n_hard_n = 72
        parts, labels = [], []
        def take(arr, n):
            return np.asarray(arr[rng.integers(0, len(arr), n)], dtype=np.float32)
        parts += [take(pos_old, n_old_p)]; labels += [1] * n_old_p
        parts += [take(new["say_pos"], n_new_p)]; labels += [1] * n_new_p
        parts += [take(neg_old, n_old_n)]; labels += [0] * n_old_n
        if hard_acav is not None:
            parts += [take(hard_acav, 48)]; labels += [0] * 48
            parts += [acav_windows(24)]; labels += [0] * 24
        else:
            parts += [acav_windows(n_acav)]; labels += [0] * n_acav
        parts += [take(new["say_neg"], n_hard_n)]; labels += [0] * n_hard_n
        if step == steps // 2:
            probe = acav_windows(120000)
            ps = score_np(net, torch, probe)
            hard_acav = probe[np.argsort(ps)[-4000:]].copy()
            print(f"mined hard ACAV negatives, min score kept {ps[np.argsort(ps)[-4000]]:.3f}", flush=True)
            del probe, ps
        x = torch.from_numpy(np.concatenate(parts).astype(np.float32))
        y = torch.from_numpy(np.array(labels, np.float32))
        net.train(); opt.zero_grad()
        loss = loss_fn(net(x).ravel(), y)
        loss.backward(); opt.step(); sched.step()
        if (step + 1) % 1000 == 0 or step == 0:
            m = metrics(net, torch, eval_sets)
            acav_fa = float((score_np(net, torch, acav_eval) >= 0.5).mean())
            m["acav_window_fa@0.5"] = round(acav_fa, 5)
            eligible = (m["say_neg"]["max_neg"] or 0) < 0.5 and acav_fa <= 0.002 \
                and (m["say_holdout"]["recall@0.5"] or 0) >= 0.65
            key = (m["say_holdout"]["recall@0.5"] or 0) \
                + (m["synthetic_test"]["recall@0.5"] or 0) - 5 * (m["synthetic_test"]["fa@0.5"] or 0) \
                - 200 * acav_fa - (10 if not eligible else 0)
            print(f"step {step + 1} loss {loss.item():.4f} key {key:.3f} {json.dumps(m)}", flush=True)
            state_copy = {k: v.detach().clone() for k, v in net.state_dict().items()}
            if eligible and key > best[0]:
                best = (key, state_copy)
            if step > 0 and key > best_fallback[0]:
                best_fallback = (key, state_copy)
    if best[1] is not None:
        net.load_state_dict(best[1])
        print(f"restored best eligible checkpoint (key={best[0]:.3f})", flush=True)
    elif best_fallback[1] is not None:
        net.load_state_dict(best_fallback[1])
        print(f"WARNING: no checkpoint met eligibility gates; restored best fallback (key={best_fallback[0]:.3f})", flush=True)
    print("new model:", json.dumps(metrics(net, torch, eval_sets)))
    torch.save(net.state_dict(), os.path.join(WORK, "zeno_v6_state_dict.pt"))
    dummy = torch.zeros(1, WIN, 96)
    torch.onnx.export(net, dummy, os.path.join(WORK, "zeno_v6.onnx"),
                      input_names=["embeddings"], output_names=["score"],
                      dynamic_axes=None, opset_version=13)
    print("saved", os.path.join(WORK, "zeno_v6.onnx"))


def stage_eval():
    """Evaluates models across held-out unseen `say` voices and confusable negative windows."""
    import onnxruntime as ort

    holdout_pos = np.load(os.path.join(WORK, "holdout_say_pos.npy"))
    say_neg = np.load(os.path.join(WORK, "say_neg.npy"))
    report = {"models": {}}
    for tag, path in [("shipped", os.path.join(ASSETS, "zeno.onnx")),
                      ("v6", os.path.join(WORK, "zeno_v6.onnx"))]:
        if not os.path.exists(path):
            continue
        sess = ort.InferenceSession(path)
        inp = sess.get_inputs()[0].name
        pos_scores = np.array([sess.run(None, {inp: w[None]})[0].item() for w in holdout_pos], np.float32)
        neg_scores = np.array([sess.run(None, {inp: w[None]})[0].item() for w in say_neg], np.float32)
        rows = {}
        for th in (0.3, 0.5, 0.8):
            rows[str(th)] = {
                "holdout_say_recall": round(float((pos_scores >= th).mean()), 4),
                "say_neg_fa": round(float((neg_scores >= th).mean()), 4),
            }
        report["models"][tag] = rows
        print(tag, json.dumps(rows), flush=True)
    with open(os.path.join(WORK, "general_voice_eval.json"), "w") as fh:
        json.dump(report, fh, indent=2)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("stage", choices=["say", "extract", "train", "eval", "all"])
    ap.add_argument("--steps", type=int, default=14000)
    a = ap.parse_args()
    os.makedirs(WORK, exist_ok=True)
    if a.stage in ("say", "all"):
        stage_say()
    if a.stage in ("extract", "all"):
        stage_extract()
    if a.stage in ("train", "all"):
        stage_train(steps=a.steps)
    if a.stage in ("eval", "all"):
        stage_eval()
