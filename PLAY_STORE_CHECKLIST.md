# Tech Vision (v41.0) — Google Play Store Submission Checklist

- **Package Name (`applicationId`):** `com.sudeep.va`
- **Version:** `versionCode 41` / `versionName 41.0`
- **Target SDK:** `35` (Android 15) | **Min SDK:** `24` (Android 7.0)
- **Signing Key:** `sudeep.keystore` (`CN=Sudeep`, alias `va`, APK Signature Scheme v1/v2/v3, 16KB page-size aligned)
- **Play Upload Artifact:** `TechVision-Play.aab` (Android App Bundle)
- **Play Testing APK:** `TechVision-Play.apk`
- **Direct Distribution APK:** `TechVision-Direct.apk` (WhatsApp / GitHub / YouTube)
- **Developer:** Sudeep K M (Kannada Tech Vision) — Kanukoppa, Saluru, Thirthahalli Taluk, Shivamogga District, Karnataka, India
- **Support / Privacy Email:** `sudeep.kanukoppa@gmail.com`
- **Privacy Policy URL:** `https://sudeepkanukoppa-hue.github.io/tech-vision-app/privacy-policy.html`
- **Terms of Service URL:** `https://sudeepkanukoppa-hue.github.io/tech-vision-app/terms.html`

> **GitHub Pages Enabled:** Hosted directly from `sudeepkanukoppa-hue/tech-vision-app` (`main` / root). Keep the repo public while Google Play reviews the app (or switch Pages hosting to a separate public repo before making source code private again!).

---

## 1. Store Listing Copy

### App Name (≤30 chars)
`Tech Vision`

### Short Description (≤80 chars)
`Accessible AI reader, live eye guide, voice typer & tools in 24 languages.` *(74 chars)*

### Full Description (English + Kannada)

**English:**
Tech Vision is an accessible, TalkBack- and Jieshuo-friendly AI assistant built for blind, visually impaired, and everyday Android users across India.

Key Features:
• Walking Assistant & Object Finder (Direct Human-Eye Live Mode): Instant, concise spoken guidance without robotic introductions. Interrupts automatically when you turn your camera to a new direction.
• Live Assistant (5 Reading & Description Styles): Describe surroundings, read labels, identify items, or ask follow-up questions in real time.
• Live Documents Reader & Article Reader: Read PDFs, images, articles, and scanned documents aloud with Play/Pause, Rewind, Fast-Forward, Next/Previous Page, Ask Q&A, Save to TXT, and Save Audio.
• Voice Typer: Fast multilingual dictation with automatic punctuation and direct paste into focused input fields (via AccessibilityService) or clipboard copy.
• Location Finder & Transit Alerts: Search Nearby Places (All Locations, Bus Stops, Malls & Shopping, Public Buildings), receive proximity chimes & "Next Stop" alerts, and launch Google Maps voice navigation.
• Smart Tools: Currency Finder, Speakable Compass, Text to Speech, Voice Translate, Notepad, Age Calculator, Battery Announcer, and Ad-Free Disability Job Search.
• Knowledge Hub: Newspaper Reading, Quiz Master, GK Questions, Bookmarks, and Score Tracker.
• 24 Indian Languages supported with Kannada, English, Hindi, Tamil, Telugu, Malayalam and more.

Free BYOK Mode on Google Play:
This Google Play edition is 100% free to use with your own Google Gemini API Key (create a free key in Google AI Studio). Your key stays stored privately on your device, and you can delete it anytime from Settings.

Safety Note: Tech Vision supplements your awareness and is not a replacement for a white cane, guide dog, or safe mobility judgment.

Developer: Sudeep K M (Kannada Tech Vision), Kanukoppa, Saluru, Thirthahalli Taluk, Shivamogga District, Karnataka, India
Support: sudeep.kanukoppa@gmail.com

**ಕನ್ನಡ:**
Tech Vision ಅಂಧರು, ದೃಷ್ಟಿಹೀನರು ಮತ್ತು ಎಲ್ಲಾ Android ಬಳಕೆದಾರರಿಗಾಗಿ ವಿನ್ಯಾಸಗೊಳಿಸಲಾದ ವೇಗವಾದ, TalkBack ಹಾಗೂ Jieshuo ಸ್ನೇಹಿ AI ಅಸಿಸ್ಟೆಂಟ್ ಆ್ಯಪ್ ಆಗಿದೆ.

ಪ್ರಮುಖ ಫೀಚರ್‌ಗಳು:
• ವಾಕಿಂಗ್ ಅಸಿಸ್ಟೆಂಟ್ & ಆಬ್ಜೆಕ್ಟ್ ಫೈಂಡರ್ (Direct Human-Eye Live Mode): ರೋಬೋಟಿಕ್ ಪೀಠಿಕೆ ಇಲ್ಲದೆ, ತಕ್ಷಣ ಮತ್ತು ನೇರವಾಗಿ ಧ್ವನಿ ಮಾರ್ಗದರ್ಶನ.
• ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ (5 ಓದುವ ಶೈಲಿಗಳು): ಸುತ್ತಲಿನ ದೃಶ್ಯ, ಬೋರ್ಡ್‌ಗಳು, ವಸ್ತುಗಳು ಮತ್ತು ಪ್ರಶ್ನೆಗಳಿಗೆ ತಕ್ಷಣ ಉತ್ತರ.
• ಲೈವ್ ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ & ಆರ್ಟಿಕಲ್ ರೀಡರ್: PDF, ಫೋಟೋ ಮತ್ತು ಲೇಖನಗಳನ್ನು Play/Pause/Stop, Rewind, Fast-Forward, Next/Previous Page, Ask, Save TXT ಮತ್ತು Save Audio ಆಯ್ಕೆಗಳೊಂದಿಗೆ ಓದಿ.
• ವಾಯ್ಸ್ ಟೈಪರ್: ಕನ್ನಡ, ಇಂಗ್ಲಿಷ್ ಸೇರಿದಂತೆ ಬಹುಭಾಷೆಗಳಲ್ಲಿ ಸರಿಯಾದ ಪಂಕ್ಚುವೇಷನ್ ಜೊತೆ ವೇಗವಾದ ವಾಯ್ಸ್ ಟೈಪಿಂಗ್.
• ಲೊಕೇಶನ್ ಫೈಂಡರ್: ಬಸ್ ಸ್ಟಾಪ್, ಮಾಲ್, ಸರ್ಕಾರಿ ಕಟ್ಟಡಗಳ ಹುಡುಕಾಟ, "ಮುಂದಿನ ಸ್ಟಾಪ್" ಅಲರ್ಟ್ ಮತ್ತು Google Maps ನ್ಯಾವಿಗೇಷನ್.
• ಸ್ಮಾರ್ಟ್ ಟೂಲ್ಸ್ & ನಾಲೆಡ್ಜ್ ಹಬ್: ಕರೆನ್ಸಿ ಫೈಂಡರ್, ಕಂಪಾಸ್, ವಾಯ್ಸ್ ಟ್ರಾನ್ಸ್‌ಲೇಟ್, ನೋಟ್‌ಪ್ಯಾಡ್, ಡಿಸೆಬಿಲಿಟಿ ಜಾಬ್ ಸರ್ಚ್, ನ್ಯೂಸ್‌ಪೇಪರ್ & ಕ್ವಿಜ್ ಮಾಸ್ಟರ್.
• 24 ಭಾರತೀಯ ಭಾಷೆಗಳ ಬೆಂಬಲ.

Google Play ಆವೃತ್ತಿಯು ನಿಮ್ಮ ಸ್ವಂತ Google Gemini API Key ಬಳಸಿ 100% ಉಚಿತವಾಗಿ ಬಳಸಲು ಲಭ್ಯವಿದೆ (ಯಾವುದೇ ಬಾಹ್ಯ UPI/WhatsApp ಪಾವತಿ ಇಲ್ಲ).

ಡೆವಲಪರ್: ಸುದೀಪ್ ಕೆ ಎಂ (ಕನ್ನಡ ಟೆಕ್ ವಿಷನ್), ಕಾನುಕೊಪ್ಪ, ಸಾಲೂರು, ತೀರ್ಥಹಳ್ಳಿ ತಾಲೂಕು, ಶಿವಮೊಗ್ಗ ಜಿಲ್ಲೆ, ಕರ್ನಾಟಕ, ಭಾರತ
ಸಂಪರ್ಕ: sudeep.kanukoppa@gmail.com

---

## 2. Google Play Data Safety Form (Exact Yes / No Answers)

| Question | Answer | Notes |
| --- | --- | --- |
| Does your app collect or share any of the required user data types? | **Yes** | Data is sent encrypted only when user invokes AI / location / support features (via user's own Gemini API key in Play edition). |
| Is all of the user data collected by your app encrypted in transit? | **Yes** | All HTTPS/WSS calls use TLS encryption. |
| Do you provide a way for users to request that their data is deleted? | **Yes** | In-app button: *Settings → Clear API Key / Delete Local Data* + email `Sudeep.kanukoppa@gmail.com`. |
| Does your app store user camera frames, audio, or documents on developer servers? | **No** | Processed transiently by AI provider; zero permanent developer server storage. |
| Is any data sold or shared with third-party advertisers / data brokers? | **No** | Zero ad SDKs, zero tracking, zero data selling. |
| Location (Approximate / Precise) | **App functionality only (Not stored on server)** | Foreground only for Nearby Location Finder & Google Maps handoff. |
| Photos / Videos (Camera frames) | **Processed ephemerally for AI descriptions** | Never stored permanently on developer servers. |
| Audio (Microphone) | **Processed ephemerally for voice typing / AI Q&A** | Voice recordings stay only on user's local device. |
| Personal Info (Name / Email / Phone) | **No (Play BYOK edition does not require registration)** | Only optional if user emails support directly. |
| Financial Info / Payment Info | **No** | Play flavor has zero direct payment or license billing. |
| App Activity / Crash Logs / Device IDs | **No** (Play flavor) | No analytics or advertising ID SDKs bundled. |

---

## 3. AccessibilityService Declaration (Play Console)

- **Is this app an accessibility tool (`android:isAccessibilityTool="true"`)?** **Yes**
- **Declaration Text (copy-paste into Play Console):**
  > Tech Vision is a dedicated assistive technology app built for blind and visually impaired users (`isAccessibilityTool="true"`). It uses the Android AccessibilityService API strictly for user-initiated assistive tasks: (1) reading on-screen text aloud when the user activates Live Assistant, (2) pasting dictated multilingual speech from Voice Typer directly into the currently focused text box, and (3) guiding step-by-step navigation/actions in third-party apps (such as food delivery apps or messaging apps) ONLY after explicit spoken user confirmation (no autonomous multi-step tasks or auto-booking in the Play build). A prominent disclosure dialog with "Agree & Continue" and "Cancel / Decline" buttons is presented before opening Android Accessibility Settings. Tech Vision never changes user settings without permission, never collects passwords, OTPs, or payment details, never records calls, and automatically hides overlays and suspends scanning whenever payment and banking apps are in the foreground. Declining Accessibility leaves Walking Assistant, Location Finder, and Document Reader functional.

- **Restricted Permissions Audit (Play Flavor):**
  - `READ_SMS` / `SEND_SMS` / `RECEIVE_SMS`: **Not used**
  - `READ_CALL_LOG`: **Not used**
  - `READ_CONTACTS`: **Not used**
  - `MANAGE_EXTERNAL_STORAGE`: **Not used** (all document/PDF/image picking uses Android SAF `ACTION_OPEN_DOCUMENT`)
  - `QUERY_ALL_PACKAGES`: **Not used**
  - `ACCESS_BACKGROUND_LOCATION`: **Not used** (`ACCESS_FINE_LOCATION` requested strictly at runtime when opening Location Finder / Speed Check)
  - `READ_MEDIA_IMAGES` & `READ_MEDIA_VIDEO`: **Removed in `play` flavor** (`app/src/play/AndroidManifest.xml`)
  - `REQUEST_INSTALL_PACKAGES`: **Removed in `play` flavor** (`app/src/play/AndroidManifest.xml`)
  - `upi://` `<queries>` & `ActivationActivity`: **Removed in `play` flavor**

---

## 4. 1–2 Minute Unlisted Demo Video Script (with English Subtitles)

Upload as **Unlisted** and paste the link (`https://youtu.be/K7V9k1s6jY4`) into Play Console → App Content → AccessibilityService declaration.

| Time | Action on Screen | Narration / English Subtitle |
| --- | --- | --- |
| **0:00 – 0:15** | Launch **Tech Vision** with TalkBack ON. Show Home screen (`Show navigation`, `Gemini API Key`). | *"Hello, this is Tech Vision, an accessibility app built for blind and visually impaired users. This Play Store edition is 100% free using the user's own Google Gemini API key."* |
| **0:15 – 0:30** | Tap **Settings → Google Gemini API Key**. Show the input field, **Get API Key (Google AI Studio)** button, tutorial link, and **Clear API Key / Delete Local Data** button. | *"Users enter their own Google Gemini API key here. No external payment or license key is present. Users can clear their key and local data at any time."* |
| **0:30 – 0:55** | Tap **Show navigation → Accessibility Permission**. Pause clearly on the **Accessibility Service Disclosure** dialog showing both **Accept** and **Decline** buttons. | *"Before opening Android Accessibility Settings, Tech Vision displays this prominent disclosure explaining why AccessibilityService is used. Users may tap Decline and still use Walking Assistant, Location Finder, and Document Reader."* |
| **0:55 – 1:15** | Tap **Accept** → enable **Tech Vision** in Android Accessibility Settings → return to app. Trigger **Live Assistant**. | *"After enabling Tech Vision, Live Assistant reads on-screen text aloud and requires explicit step-by-step confirmation before any third-party action."* |
| **1:15 – 1:35** | Open a text field (e.g., Notepad) → tap floating **Voice Typer** button → speak a short English/Kannada sentence → tap again to stop and auto-paste text into the EditText. | *"Voice Typer uses the AccessibilityService API to paste dictated multilingual text directly into the active text box, or copy it to the clipboard if no input box is focused."* |
| **1:35 – 1:55** | Briefly show **Privacy Policy** screen & **Open Online Privacy Policy** link. Show **Tech Vision → Walking Assistant** permission rationale dialog (Camera/Mic) & **Location Finder** foreground permission rationale. | *"Runtime permissions for Camera, Microphone, and foreground-only Location are explained before requesting. Our Privacy Policy and data deletion instructions are accessible directly inside Settings and online. Thank you for reviewing Tech Vision."* |

---

## 5. Pre-Submission Release Checklist
- [x] `direct` flavor builds `TechVision-Direct.apk` (all direct features preserved untouched).
- [x] `play` flavor builds `TechVision-Play.aab` + `TechVision-Play.apk` (zero external payment/license UI, `REQUEST_INSTALL_PACKAGES`/`READ_MEDIA_IMAGES`/`READ_MEDIA_VIDEO` removed, 100% Free + BYOK, no autonomous multi-step third-party actions).
- [x] `targetSdkVersion 35` (Android 15) + 16KB page-size alignment + `arm64-v8a` & `armeabi-v7a` + v1/v2/v3 signatures.
- [x] `android:isAccessibilityTool="true"` + prominent disclosure dialog (`Accept` / `Decline`).
- [x] Runtime rationale dialogs for Camera, Microphone, and foreground Location.
- [x] `privacy-policy.html` & `terms.html` created (publish to GitHub Pages).
- [ ] Verify Unlisted demo video (`https://youtu.be/K7V9k1s6jY4`) is playable with English subtitles.
- [ ] Create app in Google Play Console, paste Store Listing, Data Safety answers, Accessibility declaration, Privacy Policy URL, and upload `TechVision-Play.aab` to Internal/Closed Testing track.
- [ ] Complete Play Console closed testing (12 testers for 14 days if personal developer account) before applying for Production.
