# Offline Currency Finder (.tflite) Setup Guide

Tech Vision v19.0 includes a built-in reflection loader in `MoneyReader.java` (`assets/currency_model/` auto-copier + `org.tensorflow.lite.Interpreter`) so a real offline Indian-currency `.tflite` model works automatically with zero Java code changes once added.

**Why not pre-bundled in this build?**
This cloud build environment cannot download external Maven artifacts (`org.tensorflow:tensorflow-lite`) or a trained Indian banknote `.tflite` model from GitHub/TensorFlow Hub.

## Steps to enable 100% offline `.tflite` detection locally
1. Place your trained Indian currency classification model (224×224 RGB float input, normalized 0..1) and label file in:
   - `assets/currency_model/model.tflite`
   - `assets/currency_model/labels.txt` (one denomination per line, e.g. `10`, `20`, `50`, `100`, `200`, `500`)
2. Add the official TensorFlow Lite runtime (`tensorflow-lite` AAR classes + native `.so` libraries under `lib/arm64-v8a/` and `lib/armeabi-v7a/`) to your classpath and APK packaging in `build.sh`.
3. Rebuild with `bash build.sh`. At runtime, `MoneyReader.java` automatically copies the files, loads `org.tensorflow.lite.Interpreter`, and announces **only** the denomination (e.g. `"100 ರೂಪಾಯಿ"`, `"500 ರೂಪಾಯಿ"`) offline.
