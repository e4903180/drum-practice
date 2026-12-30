# Training the CRNN transcriber

A small network (163k parameters, conv + bidirectional GRU) that detects all five classes: kick, snare, hi-hat, toms, cymbals. It runs on CPU in the pipeline through onnxruntime.

- Training data: [E-GMD](https://magenta.tensorflow.org/datasets/e-gmd) (CC BY 4.0), human performances on an e-kit rendered with 43 kits. Backing music for augmentation is built from [NSynth](https://magenta.tensorflow.org/datasets/nsynth) notes (CC BY 4.0).
- MDB Drums is only used for measuring and for choosing the five thresholds. It never enters training, so the weights are free of its NonCommercial licence.
- Weights are not in the repo. The pipeline looks for `crnn-egmd.onnx` and `crnn-egmd.json` in the folder named by `DRUM_MODELS`, default `~/.drumpipe/models`. A copy is in the project's shared files under `models/crnn-egmd-v1`.

## On the Windows GPU PC
```
powershell -ExecutionPolicy Bypass -File training\run_gpu.ps1          # score baseline and CRNN on Demucs stems
powershell -ExecutionPolicy Bypass -File training\run_gpu.ps1 -Train   # also train a larger version on the GPU
```

## By hand
```
pip install -r training/requirements.txt
python training/prepare_egmd.py --out <features> --kits 6        # reads single files out of the 90 GB zip; 3.5 GB of features
python training/prepare_backing.py --nsynth nsynth-valid.jsonwav.tar.gz --out <features>/backing.npy
python training/train_crnn.py --data <features> --out <run> --minutes 30
```
Copy `<run>/model.onnx` and `model.json` to the models folder as `crnn-egmd.onnx` and `crnn-egmd.json`, then run the bench with `--transcriber crnn`.
