package com.sudeep.va;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;

/**
 * Interactive Help / FAQ Section inside Settings (Tech Vision v18).
 * Tapping any question displays the clear answer AND reads it aloud via loud STREAM_MUSIC TTS.
 */
class HelpFaq {
    private static final String[][] QA_EN = {
            {"How do I use OCR Documents & Image Reader?",
                    "Open Documents Reader and choose OCR Documents (PDF, Excel, TXT) or Image Reader (JPG, PNG, Camera). Smooth music plays while uploading, then the extracted text opens for paragraph-by-paragraph reading with Next, Pause, Play, Fast-Forward, Rewind, Previous, Download Audio, and Save to TXT."},
            {"How do I use Live Documents Reader?",
                    "Inside Documents Reader, choose Documents Live Reader and pick any PDF, Photo, Excel, TXT, Audio, or Video. It reads ONLY the document content and lets you switch pages, Pause, Play, Fast-Forward, Rewind, or ask live questions anytime."},
            {"How do I use Quiz Master?",
                    "Open Knowledge Hub > Quiz Master. Your saved Total Marks appear right at the top. Choose Kannada, English, or Hindi, then pick any of the 6 subjects (History, Economics, Geography, Indian Constitution, General Science, Current Affairs) with 3,790+ unique questions!"},
            {"How do I use News Articles & Bookmarks?",
                    "Open Knowledge Hub > News Articles to read Vijay Karnataka and major Kannada, English, and Hindi newspapers ad-free with full playback controls. Tap Bookmark on any story to save it in your Bookmarks list."},
            {"Where do saved TXT files, Audio, and Live History go?",
                    "Open Document Saver from Home. It stores your Saved Articles & Links (with Clear All), Saved TXT files (also downloaded to Downloads/TechVision/), Live History, and Clipboard vault (Voice Typing & Translations)."},
            {"How do I use Photo Guider?",
                    "Open Photo Guider from Home. Point your camera at an object or document and listen to live voice guidance (up, closer/zoom, left, right, lighting). No auto-capture: when clear, tap Capture Photo or say 'Capture photo' to save to Pictures/TechVision/."},
            {"How do I use Currency Finder?",
                    "Open Smart Tools > Currency Finder. It continuously identifies Indian notes in front of the camera and repeats the value aloud until the note is moved away."},
            {"How do I use Voice Typer?",
                    "Tap the bottom-left Voice Button at the extreme left edge of the screen. Start and end chimes play automatically, text copies to clipboard and Clipboard vault, and pastes directly into any active edit box."},
            {"How do I keep audio loud and clear?",
                    "Tech Vision routes all speech through AudioManager.STREAM_MUSIC with audio focus so it plays clearly on both speakerphone and earphones. Use your phone's Media Volume buttons to adjust loudness."},
            {"How do I change Theme, High Contrast, or Large Text?",
                    "Go to Menu > Settings > Accessibility or Themes. Toggle High Contrast, Large Text, Screen Layout, or switch Theme between System, Light, and Dark."}
    };

    private static final String[][] QA_KN = {
            {"OCR ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ಮತ್ತು ಇಮೇಜ್ ರೀಡರ್ ಹೇಗೆ ಬಳಸುವುದು?",
                    "ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ ಒಳಗೆ 'OCR ಡಾಕ್ಯುಮೆಂಟ್ಸ್' ಅಥವಾ 'ಇಮೇಜ್ ರೀಡರ್' ಆಯ್ಕೆಮಾಡಿ ಫೈಲ್ ಆರಿಸಿ. ಅಪ್‌ಲೋಡ್ ಆಗುವಾಗ ಸೌಮ್ಯ ಸಂಗೀತ ಬರುತ್ತದೆ. ನಂತರ ಪ್ಯಾರಾಗ್ರಾಫ್-ವೈಸ್ ಓದು, Play, Pause, Fast-Forward, Rewind, Download ಮತ್ತು Save to TXT ಲಭ್ಯವಿರುತ್ತವೆ."},
            {"ಲೈವ್ ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ ಹೇಗೆ?",
                    "ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ ಒಳಗೆ ಲೈವ್ ರೀಡರ್ ಆರಿಸಿ PDF, Photo, Excel, TXT, Audio, Video ತೆರೆಯಿರಿ. ಕೇವಲ ಡಾಕ್ಯುಮೆಂಟ್ ವಿಷಯವನ್ನು ಮಾತ್ರ ಸ್ಪಷ್ಟವಾಗಿ ಓದುತ್ತದೆ ಮತ್ತು ಮಧ್ಯೆ ಪ್ರಶ್ನೆ ಕೇಳಬಹುದು."},
            {"ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ಹೇಗೆ ಬಳಸುವುದು?",
                    "ನಾಲೆಡ್ಜ್ ಹಬ್ > ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ತೆರೆಯಿರಿ. ಮೇಲ್ಭಾಗದಲ್ಲಿ ನಿಮ್ಮ ಒಟ್ಟು ಅಂಕಗಳು ಕಾಣಿಸುತ್ತವೆ. ಭಾಷೆ (ಕನ್ನಡ/ಇಂಗ್ಲಿಷ್/ಹಿಂದಿ) ಆರಿಸಿ, ನಂತರ 'ಕ್ವಿಜ್ ಆಯ್ಕೆ ಮಾಡಿ' ಕೆಳಗಿನ 6 ವಿಷಯಗಳಲ್ಲಿ (ಇತಿಹಾಸ, ಅರ್ಥಶಾಸ್ತ್ರ, ಭೂಗೋಳಶಾಸ್ತ್ರ, ಸಂವಿಧಾನ, ವಿಜ್ಞಾನ, ಪ್ರಚಲಿತ ವಿದ್ಯಮಾನಗಳು) ಒಂದನ್ನು ಆರಿಸಿ."},
            {"ನ್ಯೂಸ್ ಆರ್ಟಿಕಲ್ಸ್ ಮತ್ತು ಬುಕ್‌ಮಾರ್ಕ್ಸ್ ಹೇಗೆ?",
                    "ನಾಲೆಡ್ಜ್ ಹಬ್ > News Articles ತೆರೆದು ವಿಜಯ ಕರ್ನಾಟಕ ಸೇರಿದಂತೆ ಪ್ರಮುಖ ಕನ್ನಡ, ಇಂಗ್ಲಿಷ್, ಹಿಂದಿ ಪತ್ರಿಕೆಗಳನ್ನು ಜಾಹೀರಾತು ರಹಿತವಾಗಿ ಓದಿ."},
            {"ಸೇವ್ ಮಾಡಿದ TXT ಫೈಲ್ ಮತ್ತು ಹಿಸ್ಟರಿ ಎಲ್ಲಿರುತ್ತದೆ?",
                    "ಹೋಮ್ ಸ್ಕ್ರೀನ್‌ನಲ್ಲಿ 'ಡಾಕ್ಯುಮೆಂಟ್ ಸೇವರ್' ತೆರೆಯಿರಿ. ಅಲ್ಲಿ ಆರ್ಟಿಕಲ್‌ಗಳು (Clear All ಸಹಿತ), ಸೇವ್ TXT ಫೈಲ್‌ಗಳು (Downloads/TechVision/ ನಲ್ಲೂ ಇರುತ್ತದೆ), ಲೈವ್ ಹಿಸ್ಟರಿ ಮತ್ತು ಕ್ಲಿಪ್‌ಬೋರ್ಡ್ ಇರುತ್ತವೆ."},
            {"ಫೋಟೋ ಗೈಡರ್ ಹೇಗೆ ಬಳಸುವುದು?",
                    "ಕ್ಯಾಮೆರಾ ಓಪನ್ ಮಾಡಿ ವಸ್ತು ಅಥವಾ ಡಾಕ್ಯುಮೆಂಟ್ ತೋರಿಸಿ. ಅದು ಲೈವ್ ಗೈಡ್ ಮಾಡಿ 'ಈಗ ಕ್ಲಿಯರ್ ಆಗಿ ಕಾಣಿಸ್ತಾ ಇದೆ' ಎಂದು ಹೇಳಿದಾಗ 'ಫೋಟೋ ಕ್ಯಾಪ್ಚರ್' ಬಟನ್ ಒತ್ತಿ ಅಥವಾ 'ಫೋಟೋ ತೆಗಿ' ಎಂದು ಹೇಳಿ. ಫೋಟೋ Pictures/TechVision/ ನಲ್ಲಿ ಸೇವ್ ಆಗುತ್ತದೆ."},
            {"ವಾಯ್ಸ್ ಟೈಪರ್ ಹೇಗೆ ಬಳಸುವುದು?",
                    "ಸ್ಕ್ರೀನ್‌ನ ಅತ್ಯಂತ ಎಡಭಾಗದ ಕೆಳಗಿನ ವಾಯ್ಸ್ ಬಟನ್ ಒತ್ತಿ. ಸ್ಟಾರ್ಟ್ ಮತ್ತು ಎಂಡ್ ಸೌಂಡ್ ಬರುತ್ತದೆ. ಟೆಕ್ಸ್ಟ್ ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ಗೆ ಕಾಪಿ ಆಗಿ ಎಡಿಟ್ ಬಾಕ್ಸ್‌ನಲ್ಲಿ ಪೇಸ್ಟ್ ಆಗುತ್ತದೆ."},
            {"ಥೀಮ್, ಹೈ-ಕಾಂಟ್ರಾಸ್ಟ್, ದೊಡ್ಡ ಅಕ್ಷರ ಹೇಗೆ ಬದಲಾಯಿಸುವುದು?",
                    "ಮೆನು > ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ Accessibility ಮತ್ತು Themes ಆಯ್ಕೆಗಳಿವೆ."}
    };

    static void open(final Main a) {
        ScrollView sv = new ScrollView(a);
        sv.setBackgroundColor(Ui.bgColor(a));
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 10));

        TextView head = new TextView(a);
        head.setText("❓ " + Ui.t(a, "Help & FAQ (Tap any question)", "ಹೆಲ್ಪ್ & FAQ (ಯಾವುದೇ ಪ್ರಶ್ನೆ ಟ್ಯಾಪ್ ಮಾಡಿ)"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 20));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(a, 10));
        content.addView(head);

        String[][] list = Ui.isKn(a) ? QA_KN : QA_EN;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(a, 8);

        for (final String[] qa : list) {
            Button b = Ui.styledButton(a, "❓  " + qa[0], Ui.cardColor(a), Ui.textColor(a), new Runnable() {
                public void run() {
                    new AlertDialog.Builder(a)
                            .setTitle(qa[0])
                            .setMessage(qa[1])
                            .setPositiveButton(Ui.t(a, "Read Aloud", "ಓದಿ ಹೇಳಿ"), new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d, int i) { Ui.speakAnnouncement(a, qa[1]); }
                            })
                            .setNegativeButton(Ui.t(a, "Close", "ಕ್ಲೋಸ್"), null)
                            .show();
                    Ui.speakAnnouncement(a, qa[1]);
                }
            });
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            b.setBackground(Ui.roundStroke(Ui.cardColor(a), Ui.strokeColor(a), 1, 12, a));
            b.setTextSize(Ui.textScale(a, 15));
            b.setContentDescription(qa[0]);
            content.addView(b, lp);
        }

        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(a, sv,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Help", "ಹೆಲ್ಪ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { a.showHome(); } });
        a.setContentView(root);
    }
}
