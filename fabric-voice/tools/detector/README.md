# Training the voice detector

Scripts used to train `detector.onnx` (Dec 2026). Audio is not in the repo; paths point at the
scratch folders used then (`/tmp/md` = Matthew's podcast tracks as 16 kHz mono WAV, `/tmp/acro`,
`/tmp/cal`), so adjust them before a rerun.

1. `label_harness.py`: the mod's energy VAD + whisper-server language ID per sentence
   (writes JSON lines with `pen` = p(English)). Sentences with p ≥ 0.8 are English, p < 0.15
   (and no common English words in Whisper's text) Greek.
2. `acro.py`, `pools.py`: extra Greek (Acroamata Graeca, a Homer reading) and other readers'
   English windows.
3. `data.py`, `data2.py`: training examples: Greek with English pieces spliced in (label 1 per
   20 ms frame) and Greek decoy pieces (label 0), mic/EQ/noise augmentation.
4. `model.py`: Whisper log-mel as plain matmuls (exports to ONNX), Whisper-base encoder,
   small conv head. `train.py STEPS UNFREEZE` (2500 steps, last 2 encoder layers tuned).
5. `evaluate.py`, `export.py`: held-out scores, ONNX export (input `audio` [1, n] at 16 kHz,
   output `english` [1, n/320]).

Retraining on real play: the mod keeps every sentence in `.minecraft/koinevoice/audio/`, and
`log2.csv` has Whisper, detector and judge verdicts for each file.
