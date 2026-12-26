# Tech Vision v26.0 — Offline OCR (Tesseract4Android + ML Kit) GitHub Actions Guide

## ಕನ್ನಡದಲ್ಲಿ (Kannada Instructions)

ಈ ಪ್ರಾಜೆಕ್ಟ್‌ನಲ್ಲಿ ನಿಮ್ಮ Google Drive ಫೋಲ್ಡರ್‌ನಿಂದ ತಂದ **`eng.traineddata`** (3.9 MB) ಮತ್ತು **`kan.traineddata`** (3.4 MB) ಮಾಡೆಲ್ ಫೈಲ್‌ಗಳು ಈಗಾಗಲೇ `assets/tessdata/` ಒಳಗೆ ಸೇರಿವೆ.

**100% ಆಫ್‌ಲೈನ್ ಇಮೇಜ್/ಸ್ಕ್ಯಾನ್ PDF OCR** ಎಂಜಿನ್ (`Tesseract4Android 4.9.0` + `Google ML Kit`) ಸೇರಿದಂತೆ **ಅದೇ ಸೈನಿಂಗ್ ಕೀ** (`sudeep.keystore` — ಅಂದರೆ Accessibility ಪರ್ಮಿಷನ್ / ಸೆಟ್ಟಿಂಗ್ಸ್ ಹೋಗದಂತೆ) APK ಬಿಲ್ಡ್ ಮಾಡಲು ಈ **3 ಹಂತ** ಪಾಲಿಸಿ:

1. ಈ source ಫೋಲ್ಡರ್ ಅನ್ನು ನಿಮ್ಮ **Private GitHub Repository** ಗೆ ಅಪ್‌ಲೋಡ್ ಮಾಡಿ.
   - ⚠️ **ಎಚ್ಚರಿಕೆ:** `sudeep.keystore` ಮತ್ತು `keystore-password.txt` ಫೈಲ್‌ಗಳನ್ನು GitHub repo ಒಳಗೆ **ಪುಶ್ ಮಾಡಬೇಡಿ** (`.gitignore` ನಲ್ಲಿ ಸೇರಿಸಿ)!
2. GitHub Repository ನಲ್ಲಿ:
   **Settings → Secrets and variables → Actions → New repository secret** ಗೆ ಹೋಗಿ ಈ **3 Secrets** ಸೇರಿಸಿ:
   - `KEYSTORE_BASE64`: ನಿಮ್ಮ `sudeep.keystore` ಫೈಲ್‌ನ base64 ಪಠ್ಯ (ಕೆಳಗಿನ ಕಮಾಂಡ್ ಮೂಲಕ ಪಡೆಯಿರಿ).
   - `KEYSTORE_PASSWORD`: ನಿಮ್ಮ `keystore-password.txt` ಒಳಗಿರುವ ಪಾಸ್‌ವರ್ಡ್.
   - `KEY_ALIAS`: `va`
3. GitHub Repository ನ **Actions** ಟ್ಯಾಬ್‌ಗೆ ಹೋಗಿ:
   **"Build Tech Vision Offline OCR APK"** → **Run workflow** ಒತ್ತಿ.
   - 3–5 ನಿಮಿಷಗಳಲ್ಲಿ ಬಿಲ್ಡ್ ಮುಗಿದು **`TechVision-v26-OfflineOCR-APK`** ಎಂಬ ಡೌನ್‌ಲೋಡ್ ಲಿಂಕ್ ಸಿಗುತ್ತದೆ.
   - ಆ APK ಯನ್ನು ಫೋನ್‌ನಲ್ಲಿ ಅಪ್‌ಡೇಟ್ ಆಗಿ ಇನ್‌ಸ್ಟಾಲ್ ಮಾಡಿದರೆ:
     - Accessibility ಪರ್ಮಿಷನ್ ಮತ್ತು ಹಳೆಯ ಸೆಟ್ಟಿಂಗ್ಸ್ ಹಾಗೆಯೇ ಉಳಿಯುತ್ತವೆ.
     - ಇಂಟರ್ನೆಟ್ ಮತ್ತು API Key ಇಲ್ಲದೆಯೂ ಕನ್ನಡ + ಇಂಗ್ಲಿಷ್ ಫೋಟೋ ಮತ್ತು ಸ್ಕ್ಯಾನ್ PDF ಗಳು ಆಫ್‌ಲೈನ್‌ನಲ್ಲೇ OCR ಆಗುತ್ತವೆ!

---

## English Instructions

### Generate `KEYSTORE_BASE64` locally (never commit the keystore!)
- **Linux / macOS:**
  ```bash
  base64 -w 0 sudeep.keystore > keystore.b64.txt
  ```
  (On macOS: `base64 -i sudeep.keystore | tr -d '\n' > keystore.b64.txt`)
- **Windows (PowerShell):**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("sudeep.keystore")) | Out-File -NoNewline keystore.b64.txt
  ```
Paste the single-line content of `keystore.b64.txt` into the GitHub Secret `KEYSTORE_BASE64`, then delete `keystore.b64.txt`.

### Required GitHub Repository Secrets
| Secret Name | Value |
|---|---|
| `KEYSTORE_BASE64` | Single-line Base64 of `sudeep.keystore` |
| `KEYSTORE_PASSWORD` | Password from `keystore-password.txt` |
| `KEY_ALIAS` | `va` |

### Libraries automatically downloaded by GitHub Actions
- `cz.adaptech.tesseract4android:tesseract4android:4.9.0` (via JitPack)
- `com.google.mlkit:text-recognition:16.0.1`
- `com.google.mlkit:text-recognition-devanagari:16.0.1`
- Bundled models already inside `assets/tessdata/`: `eng.traineddata`, `kan.traineddata`
