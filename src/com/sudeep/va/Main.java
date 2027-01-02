package com.sudeep.va;
import android.Manifest;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.*;
import android.hardware.Camera;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Base64;
import android.view.*;
import android.widget.SeekBar;
import android.widget.*;
import java.io.*;
import java.net.*;
import org.json.*;

public class Main extends Activity implements Live.Listener, SensorEventListener {
    private static final String FORM = "https://docs.google.com/forms/d/e/1FAIpQLSfQiVIM6e_yxUx8EOlWCCq7bYG95aKEhGuMQx7ciW95c7680A/";
    static final String WHATSAPP_GROUP_URL = "https://chat.whatsapp.com/H8Bbjwg9YSB6QjNix3F3A5?s=cl&p=a&iam=2";
    static final String YOUTUBE_CHANNEL_URL = "https://youtube.com/@kannadatecvision?si=CAMbE6WgwJDwQJkT";
    private static final String[] VOICES = Ui.ALL_VOICES;
    private static final int REQ_PERM_STEP = 101;
    private final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences prefs;
    final Db db = new Db(this);
    final Tools tools = new Tools(this);
    private final Trial trial = new Trial(this);
    final History history = new History(this);
    private final Notes notes = new Notes(this, tools);
    private final Scanner scanner = new Scanner(this, tools);
    private final ArticleQueue queue = new ArticleQueue(this, tools);
    private final Knowledge knowledge = new Knowledge(this, tools);
    private final NearbyFinder nearbyFinder = new NearbyFinder(this);
    private final BatteryAnnouncer batteryAnnouncer = new BatteryAnnouncer(this);
    private final TimeAnnouncer timeAnnouncer = new TimeAnnouncer(this);
    private final SpeedMeter speedMeter = new SpeedMeter(this);
    private final AgeCalculator ageCalculator = new AgeCalculator(this);
    private final AudioFilePlayer audioFilePlayer = new AudioFilePlayer(this);
    private final MediaEditor mediaEditor = new MediaEditor(this);
    private final QuizMaster quizMaster = new QuizMaster(this);
    private final MoneyReader moneyReader = new MoneyReader(this, tools);
    private final Magnifier magnifier = new Magnifier(this);
    private final SpeakableCompass compass = new SpeakableCompass(this);
    private final SavedDocs savedDocs = new SavedDocs(this, tools, queue, history);
    private final DisabilityJobs disabilityJobs = new DisabilityJobs(this);
    private final java.util.Deque<Runnable> navStack = new java.util.ArrayDeque<Runnable>();
    private boolean atHome = true;
    void openQuizMaster() { navStack.push(new Runnable() { public void run() { home(); } }); atHome = false; quizMaster.open(); }
    void openPhotoGuider() { scanner.start(); }
    private String shared;
    private Live walk;
    private Camera camera;
    private boolean seeing, waiting, turnPending, deepDone, deepPlaying, hasGyro;
    private long asked, moved, turnedAt, gyroAt, lastWalkFrameAt, lastTapTriggerAt, lastBumpAt;
    private final java.util.concurrent.atomic.AtomicBoolean walkFrameBusy = new java.util.concurrent.atomic.AtomicBoolean(false);
    private java.util.concurrent.ExecutorService walkEncoder;
    private long walkCaptureSequence;
    private double heading, toldHeading;
    private int[] before, told;
    private int permStep = -1;
    private boolean waitingSettingsReturn;
    private SurfaceView cameraPreview;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            prefs = getSharedPreferences("va", MODE_PRIVATE);
            if (!prefs.getBoolean("terms_privacy_accepted", false)) {
                showTermsGate();
                return;
            }
            continueLaunch(b == null);
        } catch (Throwable e) {
            VaApp.saveCrash(this, "Main.onCreate", e);
            showCrashLog(String.valueOf(e) + "\n" + android.util.Log.getStackTraceString(e));
        }
    }

    private void continueLaunch(boolean processLaunchIntent) {
        try {
            String lastCrash = VaApp.readCrash(this);
            home();
            if (lastCrash != null && lastCrash.length() > 0) showCrashLog(lastCrash);
            if (processLaunchIntent) handle(getIntent());
            tools.checkForUpdate(false);
            PlayUpdateHelper.check(this, false);
            if (prefs.getBoolean("registered", false) && !prefs.getBoolean("perms_asked_v14", false)) {
                ui.postDelayed(new Runnable() {
                    public void run() { startPermissionWizard(); }
                }, 400);
            }
        } catch (Throwable e) {
            VaApp.saveCrash(this, "Main.continueLaunch", e);
            showCrashLog(String.valueOf(e) + "\n" + android.util.Log.getStackTraceString(e));
        }
    }

    private void showTermsGate() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 24));
        content.setBackgroundColor(Ui.bgColor(this));

        TextView title = new TextView(this);
        title.setText(Ui.localizedString(this, R.string.terms_gate_title, Ui.appLanguage(this)));
        title.setTextColor(0xFF4FC3F7);
        title.setTextSize(Ui.textScale(this, 23));
        title.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        title.setPadding(0, 0, 0, Ui.dp(this, 12));
        content.addView(title);

        TextView details = new TextView(this);
        details.setText(Ui.localizedString(this, R.string.terms_gate_description, Ui.appLanguage(this)));
        details.setTextColor(Ui.textColor(this));
        details.setTextSize(Ui.textScale(this, 16));
        details.setLineSpacing(Ui.dp(this, 4), 1.05f);
        content.addView(details);

        Button privacy = Ui.styledButton(this, Ui.localizedString(this, R.string.privacy_policy_link, Ui.appLanguage(this)), 0xFF1E3A5F,
                0xFF4FC3F7, new Runnable() { public void run() { open(PRIVACY_POLICY_URL); } });
        privacy.setContentDescription(Ui.localizedString(this, R.string.privacy_policy_link, Ui.appLanguage(this)));
        content.addView(privacy);
        Button terms = Ui.styledButton(this, Ui.localizedString(this, R.string.terms_conditions_link, Ui.appLanguage(this)), 0xFF1E3A5F,
                0xFF4FC3F7, new Runnable() { public void run() { open(TERMS_URL); } });
        terms.setContentDescription(Ui.localizedString(this, R.string.terms_conditions_link, Ui.appLanguage(this)));
        content.addView(terms);

        final CheckBox accepted = new CheckBox(this);
        accepted.setText(Ui.localizedString(this, R.string.terms_gate_checkbox, Ui.appLanguage(this)));
        accepted.setTextColor(Ui.textColor(this));
        accepted.setTextSize(Ui.textScale(this, 15));
        accepted.setMinHeight(Ui.dp(this, 54));
        accepted.setContentDescription(Ui.localizedString(this, R.string.terms_gate_checkbox, Ui.appLanguage(this)));
        content.addView(accepted);

        final Button agree = Ui.styledButton(this, Ui.localizedString(this, R.string.terms_gate_agree, Ui.appLanguage(this)), 0xFF1565C0,
                Color.WHITE, new Runnable() {
                    public void run() {
                        if (!accepted.isChecked()) return;
                        prefs.edit().putBoolean("terms_privacy_accepted", true).apply();
                        continueLaunch(true);
                    }
                });
        agree.setEnabled(false);
        agree.setContentDescription(Ui.localizedString(this, R.string.terms_gate_agree, Ui.appLanguage(this)));
        accepted.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton button, boolean checked) { agree.setEnabled(checked); }
        });
        content.addView(agree);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingSettingsReturn) {
            waitingSettingsReturn = false;
            ui.postDelayed(new Runnable() { public void run() { nextPermissionStep(); } }, 300);
        }
        if (prefs != null && prefs.getBoolean("terms_privacy_accepted", false)) {
            if (FlavorConfig.IS_PLAY_STORE) {
                PlayUpdateHelper.check(this, false);
            } else {
                LicenseManager.syncDeviceActivationAsync(this, false, null);
            }
        }
    }

    @Override protected void onPause() {
        DocReader.pauseActive();
        super.onPause();
    }

    @Override protected void onDestroy() {
        DocReader.closeActive();
        nearbyFinder.close();
        batteryAnnouncer.close();
        speedMeter.close();
        ageCalculator.close();
        audioFilePlayer.close();
        mediaEditor.stopPreview();
        quizMaster.close();
        moneyReader.close();
        magnifier.close();
        compass.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERM_STEP && permStep >= 0) {
            ui.postDelayed(new Runnable() { public void run() { nextPermissionStep(); } }, 200);
        } else if (code == NearbyFinder.REQ_LOC) {
            nearbyFinder.onPermissionResult(code);
        } else if (code == SpeedMeter.REQ_LOC) {
            speedMeter.onPermissionResult(code);
        } else if (code == AudioFilePlayer.REQ_AUDIO_PERM) {
            audioFilePlayer.onPermissionResult(code);
        }
    }

    private void startPermissionWizard() {
        if (permStep >= 0 || isFinishing()) return;
        permStep = 0;
        nextPermissionStep();
    }

    private void nextPermissionStep() {
        if (isFinishing() || permStep < 0) return;
        // Step 0: Camera
        if (permStep == 0) {
            permStep = 1;
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != 0) {
                askPermDialog(t("Camera Permission (1/6)", "ಕ್ಯಾಮೆರಾ ಅನುಮತಿ (1/6)"),
                        t("Needed for Walking Assistant, Document Scanner, and Smart Auto-Capture.",
                                "ವಾಕಿಂಗ್ ಅಸಿಸ್ಟೆಂಟ್, ಸ್ಕ್ಯಾನರ್ ಮತ್ತು ಆಟೋ-ಕ್ಯಾಪ್ಚರ್‌ಗಾಗಿ ಕ್ಯಾಮೆರಾ ಅನುಮತಿ ಅಗತ್ಯವಿದೆ."),
                        new Runnable() {
                            public void run() { requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_PERM_STEP); }
                        });
                return;
            }
        }
        // Step 1: Microphone
        if (permStep == 1) {
            permStep = 2;
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0) {
                askPermDialog(t("Microphone Permission (2/6)", "ಮೈಕ್ರೊಫೋನ್ ಅನುಮತಿ (2/6)"),
                        t("Needed for Voice Typer, Live Assistant, Notepad voice input, and Q&A.",
                                "ವಾಯ್ಸ್ ಟೈಪರ್, ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ ಮತ್ತು ನೋಟ್‌ಪ್ಯಾಡ್ ಧ್ವನಿ ಇನ್‌ಪುಟ್‌ಗಾಗಿ ಮೈಕ್ ಅನುಮತಿ ಅಗತ್ಯವಿದೆ."),
                        new Runnable() {
                            public void run() { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_STEP); }
                        });
                return;
            }
        }
        // Step 2: Storage / Media (Android 12–17+ Scoped Storage compliant)
        if (permStep == 2) {
            permStep = 3;
            final String[] storagePerms;
            if (Build.VERSION.SDK_INT >= 33) {
                storagePerms = FlavorConfig.IS_PLAY_STORE
                        ? new String[]{"android.permission.READ_MEDIA_AUDIO"}
                        : new String[]{"android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO"};
            } else if (Build.VERSION.SDK_INT >= 29) {
                storagePerms = new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
            } else {
                storagePerms = new String[]{"android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"};
            }
            boolean missing = false;
            if (Build.VERSION.SDK_INT >= 23) {
                for (String p : storagePerms) if (checkSelfPermission(p) != 0) missing = true;
            }
            if (missing) {
                askPermDialog(t("Storage / Media Permission (3/6)", "ಸ್ಟೋರೇಜ್ ಅನುಮತಿ (3/6)"),
                        t("Needed to read PDF/TXT/audio/video files and save TXT/audio outputs.",
                                "PDF, TXT, ಫೋಟೋ, ಆಡಿಯೋ ಫೈಲ್‌ಗಳನ್ನು ಓದಲು ಮತ್ತು ಸೇವ್ ಮಾಡಲು ಅನುಮತಿ ಅಗತ್ಯವಿದೆ."),
                        new Runnable() {
                            public void run() { requestPermissions(storagePerms, REQ_PERM_STEP); }
                        });
                return;
            }
        }
        // Step 3: Notifications (Android 13+ / API 33+)
        if (permStep == 3) {
            permStep = 4;
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0) {
                askPermDialog(t("Notifications Permission (4/6)", "ನೋಟಿಫಿಕೇಶನ್ ಅನುಮತಿ (4/6)"),
                        t("Needed for floating quick buttons and background voice service status.",
                                "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ಮತ್ತು ಬ್ಯಾಕ್‌ಗ್ರೌಂಡ್ ಸೇವೆಗಾಗಿ ನೋಟಿಫಿಕೇಶನ್ ಅನುಮತಿ ಅಗತ್ಯವಿದೆ."),
                        new Runnable() {
                            public void run() { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_PERM_STEP); }
                        });
                return;
            }
        }
        // Step 4: Display Over Other Apps (Overlay)
        if (permStep == 4) {
            permStep = 5;
            if (!Ui.hasOverlayPermission(this)) {
                askPermDialog(t("Overlay Permission (5/6)", "ಓವರ್‌ಲೇ ಅನುಮತಿ (5/6)"),
                        t("Allows the left-edge Read, Live, and Voice Type buttons to stay visible over any app.",
                                "ಬೇರೆ ಆ್ಯಪ್‌ಗಳ ಮೇಲೆ ಎಡಭಾಗದ ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ಕಾಣಿಸಲು ಈ ಅನುಮತಿ ಅಗತ್ಯವಿದೆ."),
                        new Runnable() {
                            public void run() {
                                waitingSettingsReturn = true;
                                try {
                                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:" + getPackageName())));
                                } catch (Throwable e) {
                                    waitingSettingsReturn = false;
                                    nextPermissionStep();
                                }
                            }
                        });
                return;
            }
        }
        // Step 5: Accessibility Permission (with mandatory Prominent Disclosure)
        if (permStep == 5) {
            permStep = 6;
            if (!Ui.isAccessibilityEnabled(this)) {
                Ui.showAccessibilityDisclosure(this, new Runnable() {
                    public void run() {
                        waitingSettingsReturn = true;
                        try {
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        } catch (Throwable e) {
                            waitingSettingsReturn = false;
                            nextPermissionStep();
                        }
                    }
                });
                return;
            }
        }
        // Done!
        permStep = -1;
        prefs.edit().putBoolean("perms_asked_v14", true).apply();
        Ui.shortToast(this, t("Permissions setup completed!", "ಅನುಮತಿಗಳ ಸೆಟಪ್ ಪೂರ್ಣಗೊಂಡಿದೆ!"));
    }

    private void askPermDialog(String title, String message, final Runnable allow) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setCancelable(false)
                    .setPositiveButton(t("Allow", "ಅನುಮತಿಸಿ"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int i) { allow.run(); }
                    })
                    .setNegativeButton(t("Skip", "ಬಿಡಿ"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int i) { nextPermissionStep(); }
                    })
                    .show();
        } catch (Throwable e) {
            nextPermissionStep();
        }
    }

    private void showCrashLog(final String trace) {
        ErrorReporter.showFormattedDialog(this, trace, true);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (prefs != null && !prefs.getBoolean("terms_privacy_accepted", false)) {
            setIntent(i);
            return;
        }
        handle(i);
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == PlayUpdateHelper.REQ_PLAY_UPDATE) return;
        if (code == 7 && result == RESULT_OK && data != null && data.getData() != null) tools.picked(data.getData());
        if (code == Ui.REQ_SAVE_TXT && result == RESULT_OK && data != null && data.getData() != null) Ui.onSafResult(this, data.getData());
        if (code == Tools.REQ_PICK_LOCAL_APK && result == RESULT_OK && data != null && data.getData() != null) tools.installLocalApk(data.getData());
        if (code == MediaEditor.REQ_PICK_MEDIA) mediaEditor.onActivityResult(result, data);
        if (code == NearbyFinder.REQ_VOICE_NAV) nearbyFinder.onVoiceResult(result, data);
    }
    private void pushNav(Runnable prevScreen) {
        if (prevScreen != null) navStack.push(prevScreen);
        atHome = false;
    }

    void goBackFromSubScreen() {
        if (!navStack.isEmpty()) {
            Runnable prev = navStack.pop();
            prev.run();
        } else if (!atHome) {
            home();
        } else {
            super.onBackPressed();
        }
    }

    @Override public void onBackPressed() {
        if (walk != null) {
            stopCamera();
            home();
            return;
        }
        if (!navStack.isEmpty() || !atHome) {
            goBackFromSubScreen();
            return;
        }
        super.onBackPressed();
    }

    private void handle(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra("go_home", false)) {
            i.removeExtra("go_home");
            home();
            return;
        }
        String quickRead = i.getStringExtra("quick_read");
        if (quickRead != null) {
            i.removeExtra("quick_read");
            if (trial.allowed()) { db.addArticle(quickRead); tools.readQueueItem(quickRead); }
            return;
        }
        String action = i.getAction();
        if (Intent.ACTION_VIEW.equals(action) && i.getData() != null) {
            final Uri docUri = i.getData();
            i.setData(null);
            i.setAction(Intent.ACTION_MAIN);
            if (!prefs.getBoolean("registered", false)) { register(); return; }
            tools.openExternalDocument(docUri);
            return;
        }
        if (Intent.ACTION_SEND.equals(action)) {
            Uri streamUri = null;
            try { streamUri = (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM); } catch (Throwable ignored) { }
            if (streamUri != null) {
                i.removeExtra(Intent.EXTRA_STREAM);
                i.setAction(Intent.ACTION_MAIN);
                if (!prefs.getBoolean("registered", false)) { register(); return; }
                tools.openExternalDocument(streamUri);
                return;
            }
            shared = i.getStringExtra(Intent.EXTRA_TEXT);
        }
        i.setAction(Intent.ACTION_MAIN);
        if (!prefs.getBoolean("registered", false)) return;
        readShared();
    }
    /** Whatever is newly copied anywhere (a link or a passage of text) is queued, without duplicates,
     *  the moment the app is reopened. Android only lets an app read the clipboard while it has focus,
     *  so background apps cannot be watched silently; reopening Vision Assistant is what triggers this. */
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || walk != null || prefs == null || !prefs.getBoolean("registered", false)) return;
        try {
            String text = tools.copied();
            if (text.length() < 8 || text.equals(prefs.getString("own_text", ""))) return;
            queue.addIfNew(text, text);
        } catch (Throwable e) {
            VaApp.saveCrash(this, "Main.onFocus", e);
        }
    }
    private void readShared() {
        if (shared == null) return;
        String s = shared;
        shared = null;
        tools.article(s);
    }

    private boolean kn() { return Ui.isKn(this); }
    private String t(String en, String k) { return kn() ? k : en; }
    private String lang() { return Ui.lang(this); }
    private String voice() { return prefs.getString("voice", "Aoede"); }
    private String key() { return prefs.getString("key", ""); }
    private void say(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private Button button(ViewGroup box, String text, final Runnable action) {
        return styledBtn(box, text, Ui.cardColor(this), Ui.textColor(this), Ui.strokeColor(this), 0, action);
    }
    private Button styledBtn(ViewGroup box, String text, int fillColor, int textColor, int strokeColor, final Runnable action) {
        return styledBtn(box, text, fillColor, textColor, strokeColor, 0, action);
    }
    private Button styledBtn(ViewGroup box, String text, int fillColor, int textColor, int strokeColor, int iconRes, final Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setContentDescription(text);
        b.setAllCaps(false);
        b.setTextSize(Ui.textScale(this, 15.5f));
        b.setTextColor(Ui.highContrast(this) ? 0xFFFFFF00 : textColor);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setBackground(Ui.roundStroke(Ui.highContrast(this) ? Color.BLACK : fillColor,
                Ui.highContrast(this) ? 0xFFFFFF00 : strokeColor,
                Ui.highContrast(this) ? 2 : 1, 14, this));
        b.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11));
        b.setMinHeight(Ui.dp(this, Ui.largeText(this) ? 62 : 54));
        if (iconRes != 0) Ui.applyIcon(this, b, iconRes);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { action.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        box.addView(b, lp);
        return b;
    }
    private Button iconItem(LinearLayout box, int iconRes, String en, String k, Runnable r) {
        return styledBtn(box, t(en, k), Ui.cardColor(this), Ui.textColor(this), Ui.strokeColor(this), iconRes, r);
    }
    private void sectionLabel(LinearLayout box, String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Ui.highContrast(this) ? 0xFFFFFF00 : (Ui.isDarkUi(this) ? 0xFFFFD54F : 0xFF0277BD));
        tv.setTextSize(Ui.textScale(this, 12.5f));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 6));
        box.addView(tv);
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 18));
        l.setBackgroundColor(Ui.bgColor(this));
        return l;
    }
    private void page(View box) {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.bgColor(this));
        s.setFitsSystemWindows(true);
        s.addView(box);
        setContentView(s);
    }
    private EditText field(LinearLayout box, String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF90A4AE);
        e.setTextColor(Ui.textColor(this));
        e.setBackground(Ui.roundStroke(Ui.cardColor(this), Ui.strokeColor(this), 1, 10, this));
        e.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        e.setInputType(type);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 10);
        box.addView(e, lp);
        return e;
    }

    private Bitmap circularPhoto(int resId, int sizePx) {
        Bitmap src = BitmapFactory.decodeResource(getResources(), resId);
        if (src == null) return null;
        int min = Math.min(src.getWidth(), src.getHeight());
        Bitmap sq = Bitmap.createBitmap(src, (src.getWidth() - min) / 2, (src.getHeight() - min) / 2, min, min);
        Bitmap scaled = Bitmap.createScaledBitmap(sq, sizePx, sizePx, true);
        Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = sizePx / 2f;
        cv.drawCircle(r, r, r, p);
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        cv.drawBitmap(scaled, 0, 0, p);
        if (sq != src) sq.recycle();
        if (scaled != sq) scaled.recycle();
        return out;
    }

    void showHome() { home(); }
    void showSettings() { settings(); }
    private void home() {
        if (!prefs.getBoolean("registered", false)) { register(); return; }
        navStack.clear();
        atHome = true;
        LinearLayout box = column();

        // TOP HEADER CARD: Tech Vision Branding
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(Ui.roundStroke(Ui.cardColor(this), 0xCC29B6F6, 2, 18, this));
        header.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));

        FrameLayout photoRing = new FrameLayout(this);
        photoRing.setBackground(Ui.roundStroke(0xFF071A2E, 0xFF4FC3F7, 3, 48, this));
        int ringPad = Ui.dp(this, 3);
        photoRing.setPadding(ringPad, ringPad, ringPad, ringPad);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_tech_vision_logo);
        logo.setContentDescription(t("Tech Vision glowing AI vision logo", "Tech Vision AI ದೃಷ್ಟಿ ಲೋಗೋ"));
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photoRing.addView(logo, new FrameLayout.LayoutParams(Ui.dp(this, 78), Ui.dp(this, 78)));
        header.addView(photoRing);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(Ui.dp(this, 14), 0, 0, 0);

        TextView appTitle = new TextView(this);
        appTitle.setText(t("Tech Vision", "Tech Vision · ಟೆಕ್ ವಿಷನ್"));
        appTitle.setTextColor(Ui.highContrast(this) ? 0xFFFFFF00 : 0xFF29B6F6);
        appTitle.setTextSize(Ui.textScale(this, 21));
        appTitle.setTypeface(null, Typeface.BOLD);
        titleCol.addView(appTitle);

        TextView tagline = new TextView(this);
        tagline.setText(t("Developer: Sudeep  ·  v" + Tools.CURRENT_VERSION + ".0",
                "ಡೆವಲಪರ್: ಸುದೀಪ್  ·  v" + Tools.CURRENT_VERSION + ".0"));
        tagline.setTextColor(Ui.highContrast(this) ? Color.WHITE : 0xFFFFB300);
        tagline.setTextSize(Ui.textScale(this, 13));
        tagline.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 4));
        titleCol.addView(tagline);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.setContentDescription(t("Tech Vision header. Tap to open navigation menu.", "Tech Vision. ಮೆನು ತೆರೆಯಲು ಟ್ಯಾಪ್ ಮಾಡಿ."));
        header.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pushNav(new Runnable() { public void run() { home(); } }); navigation(); } });

        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.bottomMargin = Ui.dp(this, 10);
        box.addView(header, hp);

        // First Menu Row: "Show navigation" side-by-side with "Subscription Plan / Activation (₹49)"
        LinearLayout topMenuRow = new LinearLayout(this);
        topMenuRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.rightMargin = Ui.dp(this, 4);
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        trp.leftMargin = Ui.dp(this, 4);

        Button navBtn = Ui.styledButton(this, "☰ " + t("Show navigation", "ಮೆನು ತೋರಿಸಿ"), 0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
            public void run() { pushNav(new Runnable() { public void run() { home(); } }); navigation(); }
        });
        navBtn.setMinimumHeight(Ui.dp(this, 54));
        navBtn.setTextSize(Ui.textScale(this, 13.5f));
        navBtn.setContentDescription(t("Show navigation menu", "ಮೆನು ತೋರಿಸಿ (Show navigation)"));
        topMenuRow.addView(navBtn, tlp);

        boolean isActive = LicenseManager.hasProAccess(this);
        Button subBtn;
        if (FlavorConfig.IS_PLAY_STORE) {
            boolean hasKey = LicenseManager.hasOwnApiKey(this);
            boolean trialOk = LicenseManager.isPlayTrialAvailableLocally(this);
            String playLabel = hasKey
                    ? "✓ " + t("API Key Ready", "API ಕೀ ಸಿದ್ಧ")
                    : (trialOk ? "★ " + t("Free Trial / Key", "ಉಚಿತ ಟ್ರಯಲ್ / ಕೀ")
                               : "🔑 " + t("Enter API Key", "API ಕೀ ಹಾಕಿ"));
            int playColor = hasKey ? 0xFF2E7D32 : (trialOk ? 0xFF0288D1 : 0xFFE65100);
            subBtn = Ui.styledButton(this, playLabel, playColor, Color.WHITE,
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, PlayByokActivity.class)); } });
            subBtn.setContentDescription(t("Google Gemini API Key settings and 5-minute free trial",
                    "Google Gemini API Key ಸೆಟ್ಟಿಂಗ್ಸ್ ಮತ್ತು 5 ನಿಮಿಷಗಳ ಉಚಿತ ಟ್ರಯಲ್"));
        } else {
            subBtn = Ui.styledButton(this,
                    isActive ? "✓ " + t("Active Plan", "ಸಕ್ರಿಯ ಪ್ಲಾನ್") : "💳 " + t("Subscription (₹49)", "Subscription / ₹49"),
                    isActive ? 0xFF2E7D32 : 0xFF6A1B9A, Color.WHITE,
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, ActivationActivity.class)); } });
            subBtn.setContentDescription(t("Subscription Plan and Activation, 49 rupees per month",
                    "ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ಪ್ಲಾನ್ ಮತ್ತು ಆಕ್ಟಿವೇಷನ್, ತಿಂಗಳಿಗೆ 49 ರೂಪಾಯಿ"));
        }
        subBtn.setMinimumHeight(Ui.dp(this, 54));
        subBtn.setTextSize(Ui.textScale(this, 13.5f));
        topMenuRow.addView(subBtn, trp);

        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = Ui.dp(this, 8);
        box.addView(topMenuRow, rp);

        styledBtn(box, t("Walking assistant", "ವಾಕಿಂಗ್ ಅಸಿಸ್ಟೆಂಟ್"), 0xFF0D47A1, Color.WHITE, 0x884FC3F7, R.drawable.ic_walk,
                new Runnable() { public void run() { startCamera(false); } });
        styledBtn(box, t("Object identifier", "ವಸ್ತು ಗುರುತಿಸುವಿಕೆ"), 0xFF1565C0, Color.WHITE, 0x664FC3F7, R.drawable.ic_search,
                new Runnable() { public void run() { startCamera(true); } });
        styledBtn(box, t("Live Assistant", "ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್"), 0xFF00695C, Color.WHITE, 0x8826A69A, R.drawable.ic_eye,
                new Runnable() { public void run() { startLive(); } });
        styledBtn(box, t("Photo Guider", "ಫೋಟೋ ಗೈಡರ್ (Photo Guider)"), 0xFF2E7D32, Color.WHITE, 0x8866BB6A, R.drawable.ic_camera,
                new Runnable() { public void run() { scanner.start(); } });

        // Primary Hubs (clean reorganized Home!)
        styledBtn(box, t("Documents Reader", "ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್"), 0xFF1565C0, Color.WHITE, 0x8864B5F6, R.drawable.ic_book,
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { home(); } }); tools.openDocumentsReader(); } });
        styledBtn(box, t("Knowledge Hub", "ನಾಲೆಡ್ಜ್ ಹಬ್"), 0xFF00838F, Color.WHITE, 0x884DD0E1, R.drawable.ic_news,
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { home(); } }); knowledge.open(); } });
        styledBtn(box, t("Smart Tools", "ಸ್ಮಾರ್ಟ್ ಟೂಲ್ಸ್"), 0xFF4A148C, Color.WHITE, 0x88BA68C8, R.drawable.ic_bolt,
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { home(); } }); openSmartTools(); } });
        styledBtn(box, t("Document Saver", "ಡಾಕ್ಯುಮೆಂಟ್ ಸೇವರ್"), 0xFFEF6C00, Color.WHITE, 0x88FFB74D, R.drawable.ic_bookmark,
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { home(); } }); savedDocs.open(); } });

        styledBtn(box, t("Close App", "ಕ್ಲೋಸ್"), 0xFF3E2723, 0xFFFFCDD2, 0x88EF5350, R.drawable.ic_close,
                new Runnable() { public void run() { finish(); } });
        page(box);
    }

    /** Dedicated Smart Tools hub containing active smart utilities. */
    private void openSmartTools() {
        atHome = false;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 10));

        TextView head = new TextView(this);
        head.setText("⚡ " + t("Smart Tools", "ಸ್ಮಾರ್ಟ್ ಟೂಲ್ಸ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(this, 22));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(this, 10));
        content.addView(head);

        iconItem(content, R.drawable.ic_compass, "Speakable Compass", "ದಿಕ್ಸೂಚಿ (Speakable Compass)", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); compass.open(); } });
        iconItem(content, R.drawable.ic_note, "Notepad", "ನೋಟ್‌ಪ್ಯಾಡ್ (Notepad)", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); notes.open(); } });
        iconItem(content, R.drawable.ic_magnifier, "Magnifier (Camera Zoom)", "ಮ್ಯಾಗ್ನಿಫೈಯರ್ (ಕ್ಯಾಮೆರಾ ಜೂಮ್)", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); magnifier.open(); } });
        iconItem(content, R.drawable.ic_cleaner, "File Cleaner (Cache Clean)", "ಫೈಲ್ ಕ್ಲೀನರ್ (ಕ್ಯಾಶ್ ಕ್ಲೀನ್)", new Runnable() { public void run() { runFileCleaner(); } });
        iconItem(content, R.drawable.ic_location, "Nearby Location Finder", "ನಿಯರ್‌ಬೈ ಲೊಕೇಶನ್ ಫೈಂಡರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); nearbyFinder.open(); } });
        iconItem(content, R.drawable.ic_battery, "Battery Announcer", "ಬ್ಯಾಟರಿ ಅನೌನ್ಸರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); batteryAnnouncer.open(); } });
        iconItem(content, R.drawable.ic_volume, "Time Announcer", "ಟೈಮ್ ಅನೌನ್ಸರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); timeAnnouncer.open(); } });
        iconItem(content, R.drawable.ic_speed, "Check Internet Speed", "ಇಂಟರ್ನೆಟ್ ಸ್ಪೀಡ್ ಚೆಕ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); speedMeter.open(); } });
        iconItem(content, R.drawable.ic_info, "Age Calculator", "ಏಜ್ ಕ್ಯಾಲ್ಕುಲೇಟರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); ageCalculator.open(); } });
        iconItem(content, R.drawable.ic_music, "Audio Player", "ಆಡಿಯೋ ಪ್ಲೇಯರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); audioFilePlayer.open(); } });
        iconItem(content, R.drawable.ic_cut, "Audio Video Editor", "ಆಡಿಯೋ ವಿಡಿಯೋ ಎಡಿಟರ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); mediaEditor.open(); } });
        iconItem(content, R.drawable.ic_volume, "UPI Payment Announcement Setup", "UPI ಪೇಮೆಂಟ್ ಅನೌನ್ಸ್‌ಮೆಂಟ್", new Runnable() { public void run() { pushNav(new Runnable() { public void run() { openSmartTools(); } }); upiSettings(); } });

        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithAccessibleNav(this, sv,
                new Runnable() { public void run() { goBackFromSubScreen(); } },
                new Runnable() { public void run() { home(); } });
        setContentView(root);
    }

    private void item(LinearLayout box, String en, String k, Runnable r) { button(box, t(en, k), r); }
    private void list(String title, String[] items, final Runnable[] actions) {
        new AlertDialog.Builder(this).setTitle(title).setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int i) { actions[i].run(); }
        }).setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), null).show();
    }
    private void text(String title, String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), null).show();
    }
    private void pageWithClose(View box, final String closeDesc, final Runnable onClose) {
        atHome = false;
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(Ui.bgColor(this));
        s.setFitsSystemWindows(true);
        s.addView(box);
        FrameLayout root = Ui.wrapWithAccessibleNav(this, s,
                new Runnable() { public void run() { if (onClose != null) onClose.run(); else goBackFromSubScreen(); } },
                new Runnable() { public void run() { home(); } });
        setContentView(root);
    }

    private void addNavigateBackHeader(LinearLayout box, String titleText, final Runnable onBack) {
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, Ui.dp(this, 10));

        Button backBtn = Ui.styledButton(this, "← " + t("Back / Navigate", "← ಹಿಂದೆ"),
                0xFF1E3A5F, 0xFF4FC3F7, new Runnable() {
                    public void run() { onBack.run(); }
                });
        backBtn.setTextSize(13);
        backBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        backBtn.setContentDescription(t("Navigate back", "ಹಿಂದಕ್ಕೆ ಹೋಗಿ"));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.rightMargin = Ui.dp(this, 10);
        topBar.addView(backBtn, bp);

        TextView head = new TextView(this);
        head.setText(titleText);
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(this, 20));
        head.setTypeface(null, Typeface.BOLD);
        topBar.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(topBar);
    }

    private void quickSettings() {
        boolean on = Quick.running;
        LinearLayout box = column();
        addNavigateBackHeader(box, t("Floating Quick Buttons", "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು"), new Runnable() {
            public void run() { navigation(); }
        });
        TextView info = new TextView(this);
        info.setText(FlavorConfig.IS_PLAY_STORE
                ? t(
                "Three non-focusable floating buttons on the LEFT EDGE, right above Overview / Back:\n"
                        + "• Top: Article Reader (shows analyzed text first, NO auto-TTS, Voice/TXT/Audio save)\n"
                        + "• Middle: Live Assistant (screen reading, camera, sounds, status)\n"
                        + "• Bottom: Voice Typer (start/end sounds, punctuated typing)\n\n"
                        + "Banking & Payment Safety: Floating buttons stay OFF unless you enable them, and automatically hide when you open payment and banking apps. You can also turn them off temporarily anytime.\n\n"
                        + "Drag vertically to reposition. All Close buttons appear at Bottom Right.",
                "ಮೊಬೈಲ್‌ನ ಎಡಭಾಗದ ಅಂಚಿನಲ್ಲಿ (Overview / Back ಬಟನ್‌ಗಳ ಮೇಲೆ) 3 ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು:\n"
                        + "• ಮೇಲ್ಗಡೆ: ಆರ್ಟಿಕಲ್ ರೀಡಿಂಗ್ (ಮೊದಲು ಟೆಕ್ಸ್ಟ್ ತೋರಿಸುತ್ತದೆ, ಆಟೋ-TTS ಇಲ್ಲ, ವಾಯ್ಸ್/TXT/ಆಡಿಯೋ ಸೇವ್)\n"
                        + "• ಮಧ್ಯ: ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ (ಸ್ಕ್ರೀನ್ ರೀಡಿಂಗ್ + ಕ್ಯಾಮೆರಾ + ಸೌಂಡ್ + ಸ್ಟೇಟಸ್)\n"
                        + "• ಕೆಳಗಡೆ: ವಾಯ್ಸ್ ಟೈಪರ್ (ಸ್ಟಾರ್ಟ್/ಎಂಡ್ ಸೌಂಡ್ + ಕನ್ನಡ/ಇಂಗ್ಲಿಷ್ ಪಂಕ್ಚುವೇಷನ್)\n\n"
                        + "ಬ್ಯಾಂಕಿಂಗ್ ಸುರಕ್ಷತೆ: ಪಾವತಿ ಮತ್ತು ಬ್ಯಾಂಕಿಂಗ್ ಆ್ಯಪ್ ಓಪನ್ ಮಾಡಿದಾಗ ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ತಾನಾಗಿಯೇ ಹೈಡ್ ಆಗುತ್ತವೆ.")
                : t(
                "Three non-focusable floating buttons on the LEFT EDGE, right above Overview / Back:\n"
                        + "• Top: Article Reader (shows analyzed text first, NO auto-TTS, Voice/TXT/Audio save)\n"
                        + "• Middle: Live Assistant (screen share, dual camera, working sounds, open chime & status)\n"
                        + "• Bottom: Voice Typer (WhatsApp-style start/end sounds, punctuated typing)\n\n"
                        + "Banking/UPI Safety: Floating buttons stay OFF unless you enable them, and automatically hide when you open Google Pay, PhonePe, Paytm, BHIM, or banking apps. You can also turn them off temporarily anytime if a strict banking app requests it.\n\n"
                        + "Drag vertically to reposition. All Close buttons appear at Bottom Right.",
                "ಮೊಬೈಲ್‌ನ ಎಡಭಾಗದ ಅಂಚಿನಲ್ಲಿ (Overview / Back ಬಟನ್‌ಗಳ ಮೇಲೆ) 3 ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು:\n"
                        + "• ಮೇಲ್ಗಡೆ: ಆರ್ಟಿಕಲ್ ರೀಡಿಂಗ್ (ಮೊದಲು ಟೆಕ್ಸ್ಟ್ ತೋರಿಸುತ್ತದೆ, ಆಟೋ-TTS ಇಲ್ಲ, ವಾಯ್ಸ್/TXT/ಆಡಿಯೋ ಸೇವ್)\n"
                        + "• ಮಧ್ಯ: ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ (ಸ್ಕ್ರೀನ್ ಶೇರ್ + ಕ್ಯಾಮೆರಾ + ಸೌಂಡ್ ಎಫೆಕ್ಟ್‌ಗಳು + ಸ್ಟೇಟಸ್)\n"
                        + "• ಕೆಳಗಡೆ: ವಾಯ್ಸ್ ಟೈಪರ್ (WhatsApp ಶೈಲಿ ಸ್ಟಾರ್ಟ್/ಎಂಡ್ ಸೌಂಡ್ + ಕನ್ನಡ/ಇಂಗ್ಲಿಷ್ ಪಂಕ್ಚುವೇಷನ್)\n\n"
                        + "ಬ್ಯಾಂಕಿಂಗ್ / UPI ಸುರಕ್ಷತೆ: Google Pay, PhonePe, Paytm, BHIM ಅಥವಾ ಬ್ಯಾಂಕ್ ಆ್ಯಪ್ ಓಪನ್ ಮಾಡಿದಾಗ ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ತಾನಾಗಿಯೇ ಹೈಡ್ ಆಗುತ್ತವೆ. ಅಗತ್ಯವಿದ್ದರೆ ತಾತ್ಕಾಲಿಕವಾಗಿ ಆಫ್ ಮಾಡಬಹುದು."));
        info.setTextSize(16);
        box.addView(info);
        button(box, on ? t("Turn OFF floating buttons", "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳನ್ನು ಆಫ್ ಮಾಡಿ") : t("Turn ON floating buttons", "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳನ್ನು ಆನ್ ಮಾಡಿ"),
                new Runnable() { public void run() { toggleQuick(); } });
        sectionLabel(box, t("LIVE ASSISTANT READING STYLE", "ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ ಓದುವ & ವಿವರಿಸುವ ಶೈಲಿ"));
        addLiveStyleSpinner(box);
        pageWithClose(box, t("Close Floating Settings", "ಫ್ಲೋಟಿಂಗ್ ಸೆಟ್ಟಿಂಗ್ಸ್ ಕ್ಲೋಸ್"), new Runnable() {
            public void run() { home(); }
        });
    }

    private void addLiveStyleSpinner(LinearLayout box) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Ui.roundStroke(Ui.cardColor(this), Ui.strokeColor(this), 1, 12, this));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));

        TextView lbl = new TextView(this);
        lbl.setText(t("Reading & Explanation Style:", "ಓದುವ ಮತ್ತು ವಿವರಿಸುವ ಶೈಲಿ:"));
        lbl.setTextColor(Ui.textColor(this));
        lbl.setTextSize(Ui.textScale(this, 15));
        lbl.setTypeface(null, Typeface.BOLD);
        lbl.setPadding(0, 0, 0, Ui.dp(this, 6));
        row.addView(lbl);

        final Spinner spinner = new Spinner(this);
        final String[] items = Assist.styleLabels(this);
        final boolean[] init = { true };
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(Ui.textColor(Main.this));
                    ((TextView) v).setTextSize(Ui.textScale(Main.this, 15));
                }
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Assist.styleIndex(this));
        spinner.setContentDescription(t("Select Live Assistant reading and explanation style",
                "ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ ಓದುವ ಮತ್ತು ವಿವರಿಸುವ ಶೈಲಿ ಆಯ್ಕೆಮಾಡಿ"));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (init[0]) { init[0] = false; return; }
                Assist.setStyleIndex(Main.this, pos);
                Ui.speakAnnouncement(Main.this, t("Live style: " + items[pos], "ಲೈವ್ ಶೈಲಿ: " + items[pos]));
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        row.addView(spinner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 10);
        box.addView(row, lp);
    }
    private void toggleQuick() {
        if (Quick.running) { stopService(new Intent(this, Quick.class)); ui.postDelayed(new Runnable() { public void run() { quickSettings(); } }, 200); return; }
        if (!Ui.hasOverlayPermission(this)) {
            Toast.makeText(this, t("Allow \"display over other apps\" for Tech Vision, then try again",
                    "ಮೊದಲು Display over other apps ಅನುಮತಿ ಕೊಡಿ, ನಂತರ ಮತ್ತೆ ಒತ್ತಿ"), Toast.LENGTH_LONG).show();
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            return;
        }
        Intent svc = new Intent(this, Quick.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
        ui.postDelayed(new Runnable() { public void run() { quickSettings(); } }, 250);
    }
    private void upiSettings() {
        LinearLayout box = column();
        final boolean on = prefs.getBoolean("upi_on", false);
        button(box, (on ? "Turn OFF" : "Turn ON") + " payment announcements", new Runnable() { public void run() {
            prefs.edit().putBoolean("upi_on", !on).apply();
            if (!on && !isNotificationAccessGranted()) {
                Toast.makeText(Main.this, "Now allow notification access for Tech Vision", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }
            upiSettings();
        } });
        button(box, "Notification access: " + (isNotificationAccessGranted() ? "granted" : "not granted, tap to allow"),
                new Runnable() { public void run() { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } });
        button(box, "Announcement language: " + prefs.getString("upi_lang", lang()), new Runnable() { public void run() {
            list("Announcement language", new String[]{"ಕನ್ನಡ (Kannada)", "English", "हिन्दी (Hindi)"}, new Runnable[]{
                    new Runnable() { public void run() { prefs.edit().putString("upi_lang", "Kannada").apply(); upiSettings(); } },
                    new Runnable() { public void run() { prefs.edit().putString("upi_lang", "English").apply(); upiSettings(); } },
                    new Runnable() { public void run() { prefs.edit().putString("upi_lang", "Hindi").apply(); upiSettings(); } }});
        } });
        TextView volLabel = new TextView(this);
        volLabel.setText("Announcement volume");
        volLabel.setTextColor(Color.WHITE);
        box.addView(volLabel);
        final SeekBar vol = new SeekBar(this);
        vol.setMax(100);
        vol.setProgress(prefs.getInt("upi_vol", 100));
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { prefs.edit().putInt("upi_vol", p).apply(); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(vol);
        button(box, t("Close", "ಕ್ಲೋಸ್"), new Runnable() { public void run() { home(); } });
        page(box);
    }
    private boolean isNotificationAccessGranted() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }
    private void navigation() {
        LinearLayout box = column();
        TextView head = new TextView(this);
        head.setText("☰ " + t("Tech Vision Menu", "Tech Vision ಮೆನು"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(this, 22));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(this, 10));
        box.addView(head);

        // Automatically HIDE Accessibility Permission once enabled; show ONLY when OFF!
        if (!Ui.isAccessibilityEnabled(this)) {
            styledBtn(box, t("Accessibility Permission", "ಆಕ್ಸೆಸಿಬಿಲಿಟಿ ಅನುಮತಿ"), 0xFFE65100, Color.WHITE, 0xFFFFB74D, R.drawable.ic_access,
                    new Runnable() {
                        public void run() {
                            Ui.showAccessibilityDisclosure(Main.this, new Runnable() {
                                public void run() { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                            });
                        }
                    });
        }

        if (FlavorConfig.IS_PLAY_STORE) {
            boolean hasKey = LicenseManager.hasOwnApiKey(this);
            iconItem(box, R.drawable.ic_shield,
                    hasKey ? "Google Gemini API Key (Saved · Free Mode)" : "Google Gemini API Key (100% Free Setup)",
                    hasKey ? "Google Gemini API Key (ಸೇವ್ ಆಗಿದೆ · ಉಚಿತ ಮೋಡ್)" : "Google Gemini API Key (100% ಉಚಿತ ಸೆಟಪ್)",
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, PlayByokActivity.class)); } });
        } else {
            boolean navLicActive = LicenseManager.isActivatedLocally(this);
            String navLicExp = prefs.getString(LicenseManager.PREF_LICENSE_EXPIRY, "").trim();
            iconItem(box, R.drawable.ic_shield,
                    navLicActive ? "Activation / Subscription (Active till " + navLicExp + ")" : "Activation / Subscription (Enter License Key)",
                    navLicActive ? "ಆ್ಯಕ್ಟಿವೇಷನ್ / ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ (ಸಕ್ರಿಯ: " + navLicExp + ")" : "ಆ್ಯಕ್ಟಿವೇಷನ್ / ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ (ಲೈಸೆನ್ಸ್ ಕೀ ಎಂಟ್ರಿ ಮಾಡಿ)",
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, ActivationActivity.class)); } });
        }
        iconItem(box, R.drawable.ic_bolt, "Floating quick buttons (Enable / Disable)", "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು (ಆನ್ / ಆಫ್)",
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { navigation(); } }); quickSettings(); } });
        iconItem(box, R.drawable.ic_settings, "Settings", "ಸೆಟ್ಟಿಂಗ್ಸ್",
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { navigation(); } }); settings(); } });
        iconItem(box, R.drawable.ic_help, "Help / FAQ", "ಹೆಲ್ಪ್ / ಸಹಾಯ", new Runnable() { public void run() { HelpFaq.open(Main.this); } });
        iconItem(box, R.drawable.ic_info, "About & User Guide", "ಆ್ಯಪ್ ಬಗ್ಗೆ & ಯೂಸರ್ ಗೈಡ್",
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { navigation(); } }); about(); } });
        iconItem(box, R.drawable.ic_shield, "Privacy Policy", "ಪ್ರೈವಸಿ ಪಾಲಿಸಿ",
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { navigation(); } }); privacyPolicy(); } });
        if (!FlavorConfig.IS_PLAY_STORE) {
            iconItem(box, R.drawable.ic_update, "Check for update", "ಚೆಕ್ ಫಾರ್ ಅಪ್‌ಡೇಟ್", new Runnable() { public void run() { tools.checkForUpdate(true); } });
        }
        iconItem(box, R.drawable.ic_access, "Permissions Check", "ಅನುಮತಿಗಳ ಪರಿಶೀಲನೆ",
                new Runnable() { public void run() { prefs.edit().putBoolean("perms_asked_v14", false).apply(); startPermissionWizard(); } });
        iconItem(box, R.drawable.ic_share, "Share App", "ಆ್ಯಪ್ ಶೇರ್ ಮಾಡಿ (Share App)", new Runnable() { public void run() { shareApp(); } });
        if (FlavorConfig.ALLOW_DIRECT_UPI_BILLING) {
            styledBtn(box, t("Donate / Support", "ಡೊನೇಷನ್ / ಬೆಂಬಲ"), 0xFF4A148C, Color.WHITE, 0xFFCE93D8, R.drawable.ic_money,
                    new Runnable() { public void run() { pushNav(new Runnable() { public void run() { navigation(); } }); openDonateSupportScreen(); } });
        }

        if (FlavorConfig.IS_PLAY_STORE) {
            sectionLabel(box, t("SUPPORT & COMMUNITY", "ಸಹಾಯ ಮತ್ತು ಸಮುದಾಯ"));
            styledBtn(box, t("Email Support & Feedback", "ಇಮೇಲ್ ಬೆಂಬಲ & ಫೀಡ್‌ಬ್ಯಾಕ್"), 0xFF1565C0, Color.WHITE, 0xFF64B5F6, R.drawable.ic_phone,
                    new Runnable() { public void run() { open("mailto:" + DEV_EMAIL + "?subject=Tech%20Vision%20Feedback"); } });
        } else {
            sectionLabel(box, t("JOIN OUR GROUPS", "ನಮ್ಮ ಗ್ರೂಪ್‌ಗಳಿಗೆ ಸೇರಿ"));
            styledBtn(box, "Join Our WhatsApp Group", 0xFF1B5E20, Color.WHITE, 0xFF66BB6A, R.drawable.ic_whatsapp,
                    new Runnable() { public void run() { open(WHATSAPP_GROUP_URL); } });
            styledBtn(box, "Our YouTube Channel", 0xFFB71C1C, Color.WHITE, 0xFFEF5350, R.drawable.ic_youtube,
                    new Runnable() { public void run() { open(YOUTUBE_CHANNEL_URL); } });
            iconItem(box, R.drawable.ic_phone, "Contact / Feedback", "ಸಂಪರ್ಕಿಸಿ / ಫೀಡ್‌ಬ್ಯಾಕ್",
                    new Runnable() { public void run() { open("https://wa.me/917795805513?text=Tech%20Vision%20feedback%3A%20"); } });
        }
        pageWithClose(box, t("Back from Navigation", "ಮೆನು ಇಂದ ಹಿಂದಕ್ಕೆ"),
                new Runnable() { public void run() { goBackFromSubScreen(); } });
    }

    private void openDonateSupportScreen() {
        if (!FlavorConfig.ALLOW_DIRECT_UPI_BILLING) return;
        LinearLayout box = column();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(0xFF121E33, 0xCCCE93D8, 2, 16, this));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18));

        TextView head = new TextView(this);
        head.setText("💜 " + t("Donate / Support Tech Vision", "ಡೊನೇಷನ್ / Tech Vision ಬೆಂಬಲಿಸಿ"));
        head.setTextColor(0xFFE1BEE7);
        head.setTextSize(Ui.textScale(this, 20));
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(this, 10));
        card.addView(head);

        String knMsg = "ಈ Tech Vision ಆ್ಯಪ್ ಅನ್ನು Google Play Store ನಲ್ಲಿ ಪ್ರಕಟಿಸಲು ಮತ್ತು ಮುಂದಿನ ದಿನಗಳಲ್ಲಿ ಇನ್ನಷ್ಟು ಉತ್ತಮ, ವೇಗವಾದ ಹೊಸ ಫೀಚರ್‌ಗಳನ್ನು ಅಂಧ ಹಾಗೂ ಎಲ್ಲಾ ಬಳಕೆದಾರರಿಗೆ ಉಚಿತವಾಗಿ ನೀಡಲು ನಿಮ್ಮ ಸಣ್ಣ ಸಹಾಯ ಮತ್ತು ಬೆಂಬಲ ತುಂಬಾ ಉಪಯುಕ್ತವಾಗಿದೆ. ಧನ್ಯವಾದಗಳು!";
        String enMsg = "Your kind support helps publish Tech Vision on the Google Play Store and build even better, faster features for blind and everyday users in the future. Thank you!";

        TextView msg = new TextView(this);
        msg.setText(t(enMsg + "\n\n" + knMsg, knMsg + "\n\n" + enMsg));
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(Ui.textScale(this, 16));
        msg.setLineSpacing(Ui.dp(this, 4), 1.05f);
        msg.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        msg.setPadding(0, 0, 0, Ui.dp(this, 14));
        card.addView(msg);

        TextView upiTv = new TextView(this);
        upiTv.setText("UPI ID: 7795805513@ybl  (Sudeep)");
        upiTv.setTextColor(0xFFFFD54F);
        upiTv.setTextSize(Ui.textScale(this, 15));
        upiTv.setTypeface(null, Typeface.BOLD);
        upiTv.setTextIsSelectable(true);
        card.addView(upiTv);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = Ui.dp(this, 14);
        box.addView(card, cp);

        styledBtn(box, "💜  " + t("Donate Now", "ಈಗಲೇ ಸಹಾಯ ಮಾಡಿ"), 0xFF6A1B9A, Color.WHITE, 0xFFCE93D8,
                new Runnable() {
                    public void run() {
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW,
                                    Uri.parse("upi://pay?pa=7795805513@ybl&pn=Sudeep&cu=INR"));
                            startActivity(Intent.createChooser(intent, t("Pay via UPI App", "UPI ಆ್ಯಪ್ ಆಯ್ಕೆಮಾಡಿ")));
                        } catch (Throwable e) {
                            ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                                    .setPrimaryClip(ClipData.newPlainText("upi", "7795805513@ybl"));
                            say(t("UPI ID copied: 7795805513@ybl", "UPI ID ಕಾಪಿ ಆಗಿದೆ: 7795805513@ybl"));
                        }
                    }
                });
        styledBtn(box, "📋  " + t("Copy UPI ID", "UPI ID ಕಾಪಿ ಮಾಡಿ"), 0xFF1E3A5F, 0xFF4FC3F7, 0x884FC3F7,
                new Runnable() {
                    public void run() {
                        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                                .setPrimaryClip(ClipData.newPlainText("upi", "7795805513@ybl"));
                        say(t("UPI ID copied: 7795805513@ybl", "UPI ID ಕಾಪಿ ಆಗಿದೆ: 7795805513@ybl"));
                    }
                });
        styledBtn(box, "✕  " + t("Close", "ಕ್ಲೋಸ್"), 0xFF3E2723, 0xFFFFCDD2, 0x88EF5350,
                new Runnable() { public void run() { navigation(); } });
        page(box);
        say(t(enMsg, knMsg));
    }

    private void shareApp() {
        try {
            String msg = "Check out Tech Vision — Accessibility & AI assistant by Sudeep!\n"
                    + "• Offline/Online Document OCR, Swipe Reader & Quiz Master\n"
                    + "• Ad-Free News Hub, Money Reader, Magnifier & Speakable Compass\n"
                    + "• Voice Typer (Mic + Internal Audio) & Smart Utilities\n\n"
                    + "WhatsApp Group: " + WHATSAPP_GROUP_URL + "\n"
                    + "YouTube Channel: " + YOUTUBE_CHANNEL_URL;
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "Tech Vision App");
            i.putExtra(Intent.EXTRA_TEXT, msg);
            startActivity(Intent.createChooser(i, t("Share Tech Vision", "Tech Vision ಶೇರ್ ಮಾಡಿ")));
        } catch (Throwable e) {
            say("Could not share: " + e.getMessage());
        }
    }

    private void runFileCleaner() {
        long freed = 0;
        try {
            freed += dirBytes(getCacheDir());
            deleteChildren(getCacheDir());
            File ext = getExternalCacheDir();
            if (ext != null) {
                freed += dirBytes(ext);
                deleteChildren(ext);
            }
        } catch (Throwable ignored) { }
        String mb = String.format(java.util.Locale.US, "%.2f MB", freed / (1024f * 1024f));
        String msg = t("Cache cleaned! Freed " + mb, "ಕ್ಯಾಶ್ ಕ್ಲೀನ್ ಆಗಿದೆ! " + mb + " ಜಾಗ ಖಾಲಿಯಾಗಿದೆ.");
        say(msg);
        Ui.speakAnnouncement(this, msg);
    }
    private static long dirBytes(File dir) {
        long total = 0;
        if (dir == null || !dir.exists()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) total += f.isDirectory() ? dirBytes(f) : f.length();
        return total;
    }
    private static void deleteChildren(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) deleteChildren(f);
            try { f.delete(); } catch (Throwable ignored) { }
        }
    }

    private void showDeviceInfo() {
        StatFs sf = new StatFs(getFilesDir().getAbsolutePath());
        long freeMb = (sf.getAvailableBlocksLong() * sf.getBlockSizeLong()) / (1024L * 1024L);
        long totalMb = (sf.getBlockCountLong() * sf.getBlockSizeLong()) / (1024L * 1024L);
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        String info = "App: Tech Vision v" + Tools.CURRENT_VERSION + ".0 (" + getPackageName() + ")\n"
                + "Manufacturer: " + Build.MANUFACTURER + "\n"
                + "Model: " + Build.MODEL + "\n"
                + "Android Version: " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n"
                + "Screen: " + dm.widthPixels + " × " + dm.heightPixels + " px (" + dm.densityDpi + " dpi)\n"
                + "RAM Available: " + (mi.availMem / (1024L * 1024L)) + " MB / " + (mi.totalMem / (1024L * 1024L)) + " MB\n"
                + "Storage Free: " + freeMb + " MB / " + totalMb + " MB\n"
                + "Current Theme: " + Ui.appTheme(this) + "\n"
                + "Accessibility Service: " + (Ui.isAccessibilityEnabled(this) ? "Enabled" : "Disabled");
        new AlertDialog.Builder(this)
                .setTitle(t("Device Information", "ಡಿವೈಸ್ ಮಾಹಿತಿ"))
                .setMessage(info)
                .setPositiveButton(t("Read Aloud", "ಓದಿ ಹೇಳಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) { Ui.speakAnnouncement(Main.this, info); }
                })
                .setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }
    private void open(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException e) { say("No app can open this link"); }
    }
    private void about() {
        LinearLayout box = column();

        // Larger, crisp Developer Photo frame (220dp+)
        LinearLayout photoCard = new LinearLayout(this);
        photoCard.setOrientation(LinearLayout.VERTICAL);
        photoCard.setGravity(Gravity.CENTER_HORIZONTAL);
        photoCard.setBackground(Ui.roundStroke(0xFF121E33, 0xCC29B6F6, 2, 18, this));
        photoCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 16));

        FrameLayout ring = new FrameLayout(this);
        ring.setBackground(Ui.roundStroke(0xFF0B1220, 0xFFFFD54F, 3, 120, this));
        int rp = Ui.dp(this, 4);
        ring.setPadding(rp, rp, rp, rp);
        ImageView photo = new ImageView(this);
        Bitmap largeCirc = circularPhoto(R.drawable.about_photo, Ui.dp(this, 220));
        if (largeCirc != null) photo.setImageBitmap(largeCirc);
        else photo.setImageResource(R.drawable.about_photo);
        photo.setContentDescription(t(
                "Developer photo of Sudeep K M, Kannada Tech Vision, creator of Tech Vision",
                "Tech Vision ಡೆವಲಪರ್ ಸುದೀಪ್ ಕೆ ಎಂ (ಕನ್ನಡ ಟೆಕ್ ವಿಷನ್) ಅವರ ಫೋಟೋ"));
        ring.addView(photo, new FrameLayout.LayoutParams(Ui.dp(this, 220), Ui.dp(this, 220)));
        photoCard.addView(ring);

        TextView devName = new TextView(this);
        devName.setText(t(
                "Tech Vision  ·  v" + Tools.CURRENT_VERSION + ".0\nAI-Powered Assistive Companion for Blind & Visually Impaired Users\n\nSudeep K M (Kannada Tech Vision)\nKanukoppa, Saluru, Thirthahalli Taluk,\nShivamogga District, Karnataka, India\n" + DEV_EMAIL,
                "Tech Vision (ಟೆಕ್ ವಿಷನ್)  ·  v" + Tools.CURRENT_VERSION + ".0\nಅಂಧ ಮತ್ತು ದೃಷ್ಟಿಹೀನ ಬಳಕೆದಾರರಿಗಾಗಿ AI ಆಧಾರಿತ ಸಹಾಯಕ ಆ್ಯಪ್\n\nಸುದೀಪ್ ಕೆ ಎಂ (ಕನ್ನಡ ಟೆಕ್ ವಿಷನ್)\nಕಾನುಕೊಪ್ಪ, ಸಾಲೂರು, ತೀರ್ಥಹಳ್ಳಿ ತಾಲೂಕು,\nಶಿವಮೊಗ್ಗ ಜಿಲ್ಲೆ, ಕರ್ನಾಟಕ, ಭಾರತ\n" + DEV_EMAIL));
        devName.setTextColor(0xFF4FC3F7);
        devName.setTextSize(17);
        devName.setTypeface(null, Typeface.BOLD);
        devName.setGravity(Gravity.CENTER);
        devName.setLineSpacing(Ui.dp(this, 3), 1.05f);
        devName.setPadding(0, Ui.dp(this, 12), 0, 0);
        photoCard.addView(devName);

        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcp.bottomMargin = Ui.dp(this, 12);
        box.addView(photoCard, pcp);

        LinearLayout infoCard = new LinearLayout(this);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setBackground(Ui.roundStroke(0xFF121E33, 0x4429B6F6, 1, 14, this));
        infoCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        TextView tv = new TextView(this);
        tv.setText(t(ABOUT_EN, ABOUT_KN));
        tv.setTextColor(0xFFE0E0E0);
        tv.setTextSize(15);
        tv.setLineSpacing(Ui.dp(this, 4), 1.05f);
        tv.setTextIsSelectable(true);
        infoCard.addView(tv);
        box.addView(infoCard, pcp);

        LinearLayout missionCard = new LinearLayout(this);
        missionCard.setOrientation(LinearLayout.VERTICAL);
        missionCard.setBackground(Ui.roundStroke(0xFF10243A, 0x8864B5F6, 1, 14, this));
        missionCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        TextView missionTitle = new TextView(this);
        missionTitle.setText(Ui.localizedString(this, R.string.developer_mission_title, Ui.appLanguage(this)));
        missionTitle.setTextColor(0xFFFFD54F);
        missionTitle.setTextSize(Ui.textScale(this, 17));
        missionTitle.setTypeface(null, Typeface.BOLD);
        missionCard.addView(missionTitle);
        TextView missionBody = new TextView(this);
        missionBody.setText(Ui.localizedString(this, R.string.developer_mission_body, Ui.appLanguage(this)));
        missionBody.setTextColor(0xFFE0E0E0);
        missionBody.setTextSize(Ui.textScale(this, 15));
        missionBody.setLineSpacing(Ui.dp(this, 4), 1.05f);
        missionBody.setPadding(0, Ui.dp(this, 6), 0, 0);
        missionCard.addView(missionBody);
        LinearLayout.LayoutParams missionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        missionParams.bottomMargin = Ui.dp(this, 12);
        box.addView(missionCard, missionParams);

        styledBtn(box, "📖  " + t("User Guide", "ಯೂಸರ್ ಗೈಡ್ (User Guide)"), 0xFF1565C0, Color.WHITE, 0xFF64B5F6,
                new Runnable() {
                    public void run() {
                        ScrollView sv = new ScrollView(Main.this);
                        TextView guide = new TextView(Main.this);
                        guide.setText(t(ABOUT_EN, ABOUT_KN));
                        guide.setTextSize(15);
                        guide.setPadding(Ui.dp(Main.this, 16), Ui.dp(Main.this, 14), Ui.dp(Main.this, 16), Ui.dp(Main.this, 14));
                        guide.setLineSpacing(Ui.dp(Main.this, 4), 1.05f);
                        guide.setTextIsSelectable(true);
                        sv.addView(guide);
                        new AlertDialog.Builder(Main.this)
                                .setTitle(t("Tech Vision — User Guide", "Tech Vision — ಯೂಸರ್ ಗೈಡ್"))
                                .setView(sv)
                                .setPositiveButton(t("Close", "ಕ್ಲೋಸ್"), null)
                                .show();
                    }
                });

        if (FlavorConfig.ALLOW_DIRECT_UPI_BILLING) {
            LinearLayout whyCard = new LinearLayout(this);
            whyCard.setOrientation(LinearLayout.VERTICAL);
            whyCard.setBackground(Ui.roundStroke(0xFF1A2636, 0xCCFFD54F, 1, 14, this));
            whyCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
            TextView whyTv = new TextView(this);
            whyTv.setText(t(
                    LicenseManager.WHY_49_EN + "\n\n" + LicenseManager.WHY_49_KN,
                    LicenseManager.WHY_49_KN + "\n\n" + LicenseManager.WHY_49_EN));
            whyTv.setTextColor(0xFFFFF8E1);
            whyTv.setTextSize(14.5f);
            whyTv.setLineSpacing(Ui.dp(this, 4), 1.05f);
            whyTv.setTextIsSelectable(true);
            whyTv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            whyCard.addView(whyTv);
            box.addView(whyCard, pcp);

            styledBtn(box, "💳  " + t("Subscription Plan / Activation (₹49)", "ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ ಪ್ಲಾನ್ / ಆಕ್ಟಿವೇಷನ್ (₹49)"),
                    0xFF6A1B9A, Color.WHITE, 0xFFCE93D8,
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, ActivationActivity.class)); } });
            styledBtn(box, "💜  " + t("Donate / Support (UPI)", "ಡೊನೇಶನ್ / ಬೆಂಬಲ (UPI)"),
                    0xFF4A148C, Color.WHITE, 0xFFCE93D8,
                    new Runnable() { public void run() { pushNav(new Runnable() { public void run() { about(); } }); openDonateSupportScreen(); } });
        } else {
            styledBtn(box, "🔑  " + t("Google Gemini API Key (100% Free Mode)", "Google Gemini API Key (100% ಉಚಿತ ಮೋಡ್)"),
                    0xFF0288D1, Color.WHITE, 0xFF4FC3F7,
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, PlayByokActivity.class)); } });
        }
        styledBtn(box, "🛡  " + t("Privacy Policy", "ಪ್ರೈವಸಿ ಪಾಲಿಸಿ"), 0xFF1E3A5F, 0xFFFFD54F, 0x88FFD54F,
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { about(); } }); privacyPolicy(); } });
        styledBtn(box, "🌐  " + t("Open Online Privacy Policy", "ಆನ್‌ಲೈನ್ ಪ್ರೈವಸಿ ಪಾಲಿಸಿ ತೆರೆಯಿರಿ"), 0xFF00695C, Color.WHITE, 0xFF4DB6AC,
                new Runnable() { public void run() { open(PRIVACY_POLICY_URL); } });
        pageWithClose(box, t("Back from About", "About ಇಂದ ಹಿಂದಕ್ಕೆ"),
                new Runnable() { public void run() { goBackFromSubScreen(); } });
    }

    static final String PRIVACY_POLICY_URL = "https://sudeepkanukoppa-hue.github.io/tech-vision-app/privacy-policy.html";
    static final String TERMS_URL = "https://sudeepkanukoppa-hue.github.io/tech-vision-app/terms.html";
    static final String DEV_EMAIL = "sudeep.kanukoppa@gmail.com";

    private void privacyPolicy() {
        LinearLayout box = column();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(0xFF121E33, 0xAA29B6F6, 1, 14, this));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16));

        TextView head = new TextView(this);
        head.setText("🛡 " + t("Tech Vision — Privacy Policy", "Tech Vision — ಪ್ರೈವಸಿ ಪಾಲಿಸಿ"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(20);
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(0, 0, 0, Ui.dp(this, 10));
        card.addView(head);

        TextView body = new TextView(this);
        body.setText(t(PRIVACY_EN, PRIVACY_KN));
        body.setTextColor(0xFFE0E0E0);
        body.setTextSize(15);
        body.setLineSpacing(Ui.dp(this, 4), 1.06f);
        body.setTextIsSelectable(true);
        card.addView(body);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = Ui.dp(this, 14);
        box.addView(card, cp);

        styledBtn(box, "🌐  " + t("Open Online Privacy Policy", "ಆನ್‌ಲೈನ್ ಪ್ರೈವಸಿ ಪಾಲಿಸಿ ತೆರೆಯಿರಿ"), 0xFF0288D1, Color.WHITE, 0xFF4FC3F7,
                new Runnable() { public void run() { open(PRIVACY_POLICY_URL); } });
        styledBtn(box, "🗑  " + t("Clear API Key / Saved Local Data", "API ಕೀ / ಡೇಟಾ ಅಳಿಸಿ"), 0xFF4E342E, 0xFFFFCDD2, 0x88EF5350,
                new Runnable() {
                    public void run() {
                        Ui.clearLocalUserData(Main.this);
                        String m = t("Saved API key / license data cleared from this device.",
                                "ಈ ಫೋನ್‌ನಲ್ಲಿರುವ API ಕೀ / ಲೈಸೆನ್ಸ್ ಡೇಟಾ ಅಳಿಸಲಾಗಿದೆ.");
                        say(m);
                        Ui.speakAnnouncement(Main.this, m);
                    }
                });
        pageWithClose(box, t("Back from Privacy Policy", "ಪ್ರೈವಸಿ ಪಾಲಿಸಿ ಇಂದ ಹಿಂದಕ್ಕೆ"),
                new Runnable() { public void run() { goBackFromSubScreen(); } });
    }

    private static final String PRIVACY_EN =
        "Effective Date: December 30, 2026\n" +
        "App Name: Tech Vision\n" +
        "Developer: Sudeep K M (Kannada Tech Vision)\n" +
        "Location: Kanukoppa, Saluru, Thirthahalli Taluk, Shivamogga District, Karnataka, India\n" +
        "Contact: sudeep.kanukoppa@gmail.com\n\n" +
        "1. Overview\n" +
        "Tech Vision is an assistive app for blind and visually impaired users, committed to protecting user privacy.\n\n" +
        "2. AccessibilityService API Disclosure\n" +
        "Used solely for user-started screen reading and explicit voice-command assistance. While Live Assistant is active, current screen content may be sent over an encrypted connection to Google's Gemini AI to generate the requested guidance. Tech Vision does not intentionally save screen content as a file. Never expose passwords, OTPs, or payment details. Floating overlays automatically hide when payment and banking apps are open. Users can disable it anytime in Android Settings.\n\n" +
        "3. Camera & Microphone\n" +
        "Used only in real time when actively triggered by the user for Walking Assistant, Photo Guider, OCR, and voice commands. Live camera frames are not stored on developer servers.\n\n" +
        "4. Data Storage\n" +
        "Saved TXT and audio files are stored locally on device internal storage. Online AI features process only the active request securely over HTTPS/WSS. No user data is sold or traded.\n\n" +
        "5. Location Permission (GPS)\n" +
        "Used ONLY in the foreground when you open Nearby Location Finder and tap Start for Next Stop alerts. Zero background location tracking.\n\n" +
        "6. Data Deletion\n" +
        "Tap 'Clear API Key / Saved Local Data' below anytime inside the app, or email sudeep.kanukoppa@gmail.com.\n\n" +
        "7. Contact\n" +
        "Sudeep K M — sudeep.kanukoppa@gmail.com — Thirthahalli Taluk, Shivamogga District, Karnataka, India.\n\n" +
        "Online Policy:\n" + PRIVACY_POLICY_URL;

    private static final String PRIVACY_KN =
        "ಜಾರಿ ದಿನಾಂಕ: ಡಿಸೆಂಬರ್ 30, 2026\n" +
        "ಆ್ಯಪ್ ಹೆಸರು: Tech Vision\n" +
        "ಡೆವಲಪರ್: ಸುದೀಪ್ ಕೆ ಎಂ (ಕನ್ನಡ ಟೆಕ್ ವಿಷನ್)\n" +
        "ವಿಳಾಸ: ಕಾನುಕೊಪ್ಪ, ಸಾಲೂರು, ತೀರ್ಥಹಳ್ಳಿ ತಾಲೂಕು, ಶಿವಮೊಗ್ಗ ಜಿಲ್ಲೆ, ಕರ್ನಾಟಕ, ಭಾರತ\n" +
        "ಇಮೇಲ್: sudeep.kanukoppa@gmail.com\n\n" +
        "1. ಅವಲೋಕನ\n" +
        "Tech Vision ಅಂಧ ಮತ್ತು ದೃಷ್ಟಿಹೀನ ಬಳಕೆದಾರರಿಗಾಗಿ ವಿನ್ಯಾಸಗೊಳಿಸಲಾದ ಸಹಾಯಕ ಆ್ಯಪ್ ಆಗಿದ್ದು, ಬಳಕೆದಾರರ ಗೌಪ್ಯತೆಯನ್ನು ರಕ್ಷಿಸಲು ಬದ್ಧವಾಗಿದೆ.\n\n" +
        "2. AccessibilityService API ವಿವರ\n" +
        "ಬಳಕೆದಾರರು ಆರಂಭಿಸಿದ ಸ್ಕ್ರೀನ್ ರೀಡಿಂಗ್ ಮತ್ತು ಸ್ಪಷ್ಟ ಧ್ವನಿ ಆದೇಶಗಳಿಗೆ ಮಾತ್ರ ಬಳಸಲಾಗುತ್ತದೆ. Live Assistant ಸಕ್ರಿಯವಾಗಿರುವಾಗ, ಕೇಳಿದ ಮಾರ್ಗದರ್ಶನ ನೀಡಲು ಪ್ರಸ್ತುತ ಸ್ಕ್ರೀನ್ ವಿಷಯವನ್ನು ಎನ್‌ಕ್ರಿಪ್ಟ್ ಮಾಡಿದ ಸಂಪರ್ಕದ ಮೂಲಕ Google Gemini AI ಗೆ ಕಳುಹಿಸಬಹುದು. Tech Vision ಸ್ಕ್ರೀನ್ ವಿಷಯವನ್ನು ಫೈಲ್ ಆಗಿ ಉದ್ದೇಶಪೂರ್ವಕವಾಗಿ ಉಳಿಸುವುದಿಲ್ಲ. ಪಾಸ್‌ವರ್ಡ್, OTP ಅಥವಾ ಪಾವತಿ ಮಾಹಿತಿಯನ್ನು ತೋರಿಸಬೇಡಿ. ಪಾವತಿ ಮತ್ತು ಬ್ಯಾಂಕಿಂಗ್ ಆ್ಯಪ್‌ಗಳಲ್ಲಿ ಫ್ಲೋಟಿಂಗ್ ಓವರ್‌ಲೇ ತಾನಾಗಿಯೇ ಹೈಡ್ ಆಗುತ್ತದೆ.\n\n" +
        "3. ಕ್ಯಾಮೆರಾ & ಮೈಕ್ರೋಫೋನ್\n" +
        "ವಾಕಿಂಗ್ ಅಸಿಸ್ಟೆಂಟ್, ಫೋಟೋ ಗೈಡರ್, OCR ಮತ್ತು ಧ್ವನಿ ಆದೇಶಗಳನ್ನು ನೀವು ಬಳಸಿದಾಗ ಮಾತ್ರ ನೈಜ ಸಮಯದಲ್ಲಿ ಬಳಸಲಾಗುತ್ತದೆ. ಲೈವ್ ಕ್ಯಾಮೆರಾ ಫ್ರೇಮ್‌ಗಳನ್ನು ಡೆವಲಪರ್ ಸರ್ವರ್‌ನಲ್ಲಿ ಉಳಿಸಲಾಗುವುದಿಲ್ಲ.\n\n" +
        "4. ಡೇಟಾ ಸಂಗ್ರಹಣೆ\n" +
        "ಸೇವ್ ಮಾಡಿದ TXT/ಆಡಿಯೋ ಫೈಲ್‌ಗಳು ನಿಮ್ಮ ಫೋನ್‌ನಲ್ಲೇ ಉಳಿಯುತ್ತವೆ. ಆನ್‌ಲೈನ್ AI ಫೀಚರ್‌ಗಳು ಸುರಕ್ಷಿತ HTTPS/WSS ಮೂಲಕ ಸಕ್ರಿಯ ರಿಕ್ವೆಸ್ಟ್ ಅನ್ನು ಮಾತ್ರ ಪ್ರಕ್ರಿಯೆಗೊಳಿಸುತ್ತವೆ. ಯಾವುದೇ ಡೇಟಾವನ್ನು ಮಾರಾಟ ಮಾಡುವುದಿಲ್ಲ.\n\n" +
        "5. ಸಂಪರ್ಕ\n" +
        "ಸುದೀಪ್ ಕೆ ಎಂ — sudeep.kanukoppa@gmail.com — ತೀರ್ಥಹಳ್ಳಿ ತಾಲೂಕು, ಶಿವಮೊಗ್ಗ ಜಿಲ್ಲೆ, ಕರ್ನಾಟಕ, ಭಾರತ.";

    private static final String ABOUT_EN =
        "Tech Vision — AI-Powered Assistive Companion for Blind & Visually Impaired Users\n\n" +
        "DEVELOPER\n" +
        "Sudeep K M (Kannada Tech Vision)\n" +
        "Kanukoppa, Saluru, Thirthahalli Taluk, Shivamogga District, Karnataka, India\n" +
        "Email: sudeep.kanukoppa@gmail.com\n\n" +
        "PURPOSE\n" +
        "Tech Vision empowers blind, low-vision, and everyday users with fast visual assistance, voice-controlled phone operation, document reading, ad-free News Articles, voice typing, Quiz Master, and daily smart tools.\n\n" +
        "WALKING SAFETY\n" +
        "Hold the phone upright with the camera facing forward. Always keep your white cane or sighted helper with you. Never cross a road solely on app advice.\n\n" +
        "BANKING & PAYMENT COMPATIBILITY\n" +
        "Floating overlay buttons stay OFF unless enabled by you, and automatically hide when payment and banking apps open. If a strict banking app asks, temporarily turn off the overlay or Accessibility Service in Settings.\n\n" +
        "QUICK SETUP\n" +
        "1. Open Show Navigation > Settings to complete setup.\n" +
        "2. Allow Camera, Microphone, Storage, Notifications, Overlay, and Accessibility when prompted.\n" +
        "3. Updates keep all permissions intact (same package & signing key).\n\n" +
        "DETAILED USER GUIDE\n" +
        "• Walking Assistant: Speaks details ahead clearly and responds immediately when you turn.\n" +
        "• Object Identifier: Continuous real-time object identification.\n" +
        "• Photo Guider: Live framing guidance (up, closer/zoom, left, right, lighting) with manual Capture Photo button — saves straight to Pictures/TechVision/.\n" +
        "• Floating Quick Buttons (Left Edge): Top = Article Reader, Middle = Live Assistant, Bottom = Voice Typer.\n" +
        "• Documents Reader: OCR Documents, Live Documents Reader (page navigation, instant Play/Pause/Stop, Rewind/Fast Forward, Q&A, Save TXT/Audio), and Image Reader.\n" +
        "• Knowledge Hub: Ad-free News Articles, Quiz Master (3,790+ unique questions), and Bookmarks.\n" +
        "• Smart Tools: Speakable Compass, Notepad, Magnifier, Nearby Location Finder, Battery Announcer, Time Announcer, Speed Check, Age Calculator, Audio/Video Editor & Player.";

    private static final String ABOUT_KN =
        "Tech Vision — ಅಂಧ ಮತ್ತು ದೃಷ್ಟಿಹೀನ ಬಳಕೆದಾರರಿಗಾಗಿ AI ಆಧಾರಿತ ಸಹಾಯಕ ಆ್ಯಪ್\n\n" +
        "ಡೆವಲಪರ್ (Developer)\n" +
        "ಸುದೀಪ್ ಕೆ ಎಂ (ಕನ್ನಡ ಟೆಕ್ ವಿಷನ್)\n" +
        "ಕಾನುಕೊಪ್ಪ, ಸಾಲೂರು, ತೀರ್ಥಹಳ್ಳಿ ತಾಲೂಕು, ಶಿವಮೊಗ್ಗ ಜಿಲ್ಲೆ, ಕರ್ನಾಟಕ, ಭಾರತ\n" +
        "ಇಮೇಲ್: sudeep.kanukoppa@gmail.com\n\n" +
        "ಉದ್ದೇಶ\n" +
        "Tech Vision (ಟೆಕ್ ವಿಷನ್) ಅಂಧರು, ಮಂದದೃಷ್ಟಿಯವರು ಮತ್ತು ಎಲ್ಲಾ ಬಳಕೆದಾರರಿಗೆ ವೇಗದ ದೃಷ್ಟಿ ಸಹಾಯ, ಧ್ವನಿ ನಿಯಂತ್ರಣ, ಡಾಕ್ಯುಮೆಂಟ್ ರೀಡಿಂಗ್, ಆ್ಯಡ್-ಫ್ರೀ ನ್ಯೂಸ್ ಆರ್ಟಿಕಲ್ಸ್, ವಾಯ್ಸ್ ಟೈಪಿಂಗ್, ಕ್ವಿಜ್ ಮಾಸ್ಟರ್ ಮತ್ತು ದೈನಂದಿನ ಸ್ಮಾರ್ಟ್ ಟೂಲ್‌ಗಳನ್ನು ನೀಡುತ್ತದೆ.\n\n" +
        "ವಾಕಿಂಗ್ ಸುರಕ್ಷತೆ\n" +
        "ಫೋನ್ ನೇರವಾಗಿ ಕ್ಯಾಮೆರಾ ಮುಂದಕ್ಕೆ ಹಿಡಿಯಿರಿ. ವೈಟ್ ಕೇನ್ ಅಥವಾ ಸಹಾಯಕರನ್ನು ಜೊತೆಗೂ ಬಳಸಿ. ಆ್ಯಪ್ ಮಾತು ಕೇಳಿ ಮಾತ್ರ ರಸ್ತೆ ದಾಟಬೇಡಿ.\n\n" +
        "ಬ್ಯಾಂಕಿಂಗ್ & ಪಾವತಿ ಸುರಕ್ಷತೆ\n" +
        "ಪಾವತಿ ಮತ್ತು ಬ್ಯಾಂಕಿಂಗ್ ಆ್ಯಪ್ ಓಪನ್ ಮಾಡಿದಾಗ ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು ತಾನಾಗಿಯೇ ಹೈಡ್ ಆಗುತ್ತವೆ. ಅಗತ್ಯವಿದ್ದರೆ ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ತಾತ್ಕಾಲಿಕವಾಗಿ ಆಫ್ ಮಾಡಬಹುದು.\n\n" +
        "ವಿವರವಾದ ಯೂಸರ್ ಗೈಡ್\n" +
        "• ಫೋಟೋ ಗೈಡರ್: ಲೈವ್ ಗೈಡೆನ್ಸ್ (ಮೇಲೆ, ಹತ್ರ/ಜೂಮ್, ಎಡ, ಬಲ, ಬೆಳಕು) — Pictures/TechVision/ ನಲ್ಲಿ ಸೇವ್ ಆಗುತ್ತದೆ.\n" +
        "• ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್: OCR ಡಾಕ್ಯುಮೆಂಟ್ಸ್, ಲೈವ್ ರೀಡರ್ (Play/Pause/Stop/Rewind/Forward, Ask, Save TXT/Audio) ಮತ್ತು ಇಮೇಜ್ ರೀಡರ್.\n" +
        "• ನಾಲೆಡ್ಜ್ ಹಬ್: News Articles, Quiz Master (6 ವಿಷಯಗಳು, 3,790+ ಪ್ರಶ್ನೆಗಳು), ಬುಕ್‌ಮಾರ್ಕ್ಸ್.\n" +
        "• ಸ್ಮಾರ್ಟ್ ಟೂಲ್ಸ್: ದಿಕ್ಸೂಚಿ, ನೋಟ್‌ಪ್ಯಾಡ್, ಮ್ಯಾಗ್ನಿಫೈಯರ್, ಲೊಕೇಶನ್ ಫೈಂಡರ್, ಬ್ಯಾಟರಿ ಅನೌನ್ಸರ್, ಟೈಮ್ ಅನೌನ್ಸರ್.";

    private void settings() {
        LinearLayout box = column();
        addNavigateBackHeader(box, "⚙ " + t("Settings", "ಸೆಟ್ಟಿಂಗ್ಸ್"), new Runnable() {
            public void run() { navigation(); }
        });

        sectionLabel(box, t("GENERAL & VOICE", "ಸಾಮಾನ್ಯ ಮತ್ತು ಧ್ವನಿ"));
        iconItem(box, R.drawable.ic_search, "App Language: " + Ui.appLangDisplay(this), "ಆ್ಯಪ್ ಭಾಷೆ: " + Ui.appLangDisplay(this),
                new Runnable() { public void run() { Ui.pickLanguageDialog(Main.this, new Runnable() { public void run() { recreate(); } }); } });
        iconItem(box, R.drawable.ic_volume, "AI / Spoken Output Language: " + Ui.langDisplay(this),
                "AI / ಧ್ವನಿ ಉತ್ತರದ ಭಾಷೆ: " + Ui.langDisplay(this),
                new Runnable() { public void run() { Ui.pickOutputLanguageDialog(Main.this, new Runnable() { public void run() { settings(); } }); } });
        sectionLabel(box, t("DEVICE COMPATIBILITY", "ಡಿವೈಸ್ ಹೊಂದಾಣಿಕೆ"));
        iconItem(box, R.drawable.ic_settings, "Background operation help",
                "ಬ್ಯಾಕ್‌ಗ್ರೌಂಡ್ ಕಾರ್ಯಾಚರಣೆ ಸಹಾಯ", new Runnable() { public void run() { backgroundOperationHelp(); } });
        if (FlavorConfig.IS_PLAY_STORE) {
            sectionLabel(box, t("GOOGLE GEMINI API KEY (100% FREE MODE)", "GOOGLE GEMINI API KEY (100% ಉಚಿತ ಮೋಡ್)"));
            boolean hasKey = LicenseManager.hasOwnApiKey(this);
            iconItem(box, R.drawable.ic_shield,
                    hasKey ? "Google Gemini API Key (Saved · Free Mode)" : "Setup Google Gemini API Key (Free)",
                    hasKey ? "Google Gemini API Key (ಸೇವ್ ಆಗಿದೆ · ಉಚಿತ ಮೋಡ್)" : "Google Gemini API Key ಸೆಟಪ್ ಮಾಡಿ (ಉಚಿತ)",
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, PlayByokActivity.class)); } });
        } else {
            sectionLabel(box, t("ACTIVATION / SUBSCRIPTION", "ಆ್ಯಕ್ಟಿವೇಷನ್ / ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ (ಲೈಸೆನ್ಸ್ ಕೀ)"));
            addInlineLicenseCard(box);
            iconItem(box, R.drawable.ic_shield,
                    "Activation / Subscription (QR & WhatsApp)",
                    "ಆ್ಯಕ್ಟಿವೇಷನ್ / ಸಬ್ಸ್ಕ್ರಿಪ್ಷನ್ (QR & WhatsApp)",
                    new Runnable() { public void run() { startActivity(new Intent(Main.this, ActivationActivity.class)); } });
        }

        sectionLabel(box, t("LIVE ASSISTANT READING STYLE", "ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್ ಓದುವ & ವಿವರಿಸುವ ಶೈಲಿ"));
        addLiveStyleSpinner(box);

        iconItem(box, R.drawable.ic_bolt, "Floating quick buttons (Enable / Disable)", "ಫ್ಲೋಟಿಂಗ್ ಬಟನ್‌ಗಳು (ಆನ್ / ಆಫ್)",
                new Runnable() { public void run() { quickSettings(); } });
        iconItem(box, R.drawable.ic_volume, "Voice: " + voice(), "ಧ್ವನಿ: " + voice(),
                new Runnable() { public void run() { voices(); } });
        iconItem(box, R.drawable.ic_book,
                "Live Documents Reader Language: " + DocReader.readingLangDisplay(this),
                "ಲೈವ್ ಡಾಕ್ಯುಮೆಂಟ್ಸ್ ರೀಡರ್ ಭಾಷೆ: " + DocReader.readingLangDisplay(this),
                new Runnable() {
                    public void run() {
                        DocReader.pickLanguageFromSettings(Main.this, new Runnable() {
                            public void run() { settings(); }
                        });
                    }
                });
        if (Quick.getActiveProjection() != null) {
            iconItem(box, R.drawable.ic_close, "Stop Active Screen Share", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ನಿಲ್ಲಿಸಿ",
                    new Runnable() { public void run() { Quick.stopScreenShare(); say(t("Screen share stopped", "ಸ್ಕ್ರೀನ್ ಶೇರ್ ನಿಂತಿದೆ")); settings(); } });
        }

        sectionLabel(box, t("ACCESSIBILITY", "ಆಕ್ಸೆಸಿಬಿಲಿಟಿ"));
        final boolean hc = Ui.highContrast(this);
        iconItem(box, R.drawable.ic_access, "High Contrast: " + (hc ? "ON" : "OFF"),
                "ಹೈ ಕಾಂಟ್ರಾಸ್ಟ್: " + (hc ? "ಆನ್" : "ಆಫ್"),
                new Runnable() { public void run() { Ui.setHighContrast(Main.this, !hc); settings(); } });
        final boolean lt = Ui.largeText(this);
        iconItem(box, R.drawable.ic_access, "Large Text: " + (lt ? "ON" : "OFF"),
                "ದೊಡ್ಡ ಅಕ್ಷರಗಳು: " + (lt ? "ಆನ್" : "ಆಫ್"),
                new Runnable() { public void run() { Ui.setLargeText(Main.this, !lt); settings(); } });
        iconItem(box, R.drawable.ic_access, "Screen Layout: " + Ui.screenLayout(this),
                "ಸ್ಕ್ರೀನ್ ಲೇಔಟ್: " + Ui.screenLayout(this),
                new Runnable() { public void run() {
                    final String[] lays = {"Standard", "Compact", "Extra Large"};
                    list(t("Screen Layout", "ಸ್ಕ್ರೀನ್ ಲೇಔಟ್"), lays, new Runnable[]{
                            new Runnable() { public void run() { Ui.setScreenLayout(Main.this, lays[0]); settings(); } },
                            new Runnable() { public void run() { Ui.setScreenLayout(Main.this, lays[1]); settings(); } },
                            new Runnable() { public void run() { Ui.setScreenLayout(Main.this, lays[2]); settings(); } }
                    });
                } });

        sectionLabel(box, t("THEMES & DEVICE INFO", "ಥೀಮ್ಸ್ ಮತ್ತು ಡಿವೈಸ್ ಮಾಹಿತಿ"));
        iconItem(box, R.drawable.ic_theme, "Choose Theme (Current theme: " + Ui.appTheme(this) + ")",
                "ಥೀಮ್ ಆಯ್ಕೆಮಾಡಿ (ಪ್ರಸ್ತುತ: " + Ui.appTheme(this) + ")",
                new Runnable() { public void run() {
                    final String[] th = {"System", "Light", "Dark"};
                    list(t("Choose Theme", "ಥೀಮ್ ಆಯ್ಕೆಮಾಡಿ"), th, new Runnable[]{
                            new Runnable() { public void run() { Ui.setAppTheme(Main.this, th[0]); settings(); } },
                            new Runnable() { public void run() { Ui.setAppTheme(Main.this, th[1]); settings(); } },
                            new Runnable() { public void run() { Ui.setAppTheme(Main.this, th[2]); settings(); } }
                    });
                } });
        iconItem(box, R.drawable.ic_phone, "Device Information", "ಡಿವೈಸ್ ಮಾಹಿತಿ",
                new Runnable() { public void run() { showDeviceInfo(); } });

        sectionLabel(box, t("UTILITY TOOLS", "ಯುಟಿಲಿಟಿ ಟೂಲ್‌ಗಳು"));
        iconItem(box, R.drawable.ic_cleaner, "File Cleaner (Clean Cache)", "ಫೈಲ್ ಕ್ಲೀನರ್ (ಕ್ಯಾಶ್ ಕ್ಲೀನ್)",
                new Runnable() { public void run() { runFileCleaner(); } });
        final boolean gs = Ui.globalSoundOn(this);
        iconItem(box, R.drawable.ic_volume, "Global Sound Feedback: " + (gs ? "ON" : "OFF"),
                "ಗ್ಲೋಬಲ್ ಸೌಂಡ್ ಫೀಡ್‌ಬ್ಯಾಕ್: " + (gs ? "ಆನ್" : "ಆಫ್"),
                new Runnable() { public void run() { Ui.setGlobalSound(Main.this, !gs); settings(); } });
        iconItem(box, R.drawable.ic_magnifier, "Magnifier (Camera Zoom)", "ಮ್ಯಾಗ್ನಿಫೈಯರ್",
                new Runnable() { public void run() { magnifier.open(); } });
        iconItem(box, R.drawable.ic_compass, "Speakable Compass", "ಧ್ವನಿ ದಿಕ್ಸೂಚಿ",
                new Runnable() { public void run() { compass.open(); } });

        sectionLabel(box, t("NOTIFICATIONS", "ನೋಟಿಫಿಕೇಶನ್"));
        final boolean ns = Ui.notifSoundOn(this);
        iconItem(box, R.drawable.ic_volume, "Notification Sound: " + (ns ? "ON" : "OFF"),
                "ನೋಟಿಫಿಕೇಶನ್ ಸೌಂಡ್: " + (ns ? "ಆನ್" : "ಆಫ್"),
                new Runnable() { public void run() { Ui.setNotifSound(Main.this, !ns); settings(); } });
        final boolean nv = Ui.notifVibrateOn(this);
        iconItem(box, R.drawable.ic_bolt, "Notification Vibration: " + (nv ? "ON" : "OFF"),
                "ನೋಟಿಫಿಕೇಶನ್ ವೈಬ್ರೇಶನ್: " + (nv ? "ಆನ್" : "ಆಫ್"),
                new Runnable() { public void run() { Ui.setNotifVibrate(Main.this, !nv); if (!nv) Ui.pulseVibrate(Main.this, 60); settings(); } });
        iconItem(box, R.drawable.ic_volume, "UPI payment announcement", "UPI ಪೇಮೆಂಟ್ ಅನೌನ್ಸ್‌ಮೆಂಟ್",
                new Runnable() { public void run() { upiSettings(); } });

        sectionLabel(box, t("PERMISSIONS & HELP", "ಅನುಮತಿಗಳು ಮತ್ತು ಸಹಾಯ"));
        iconItem(box, R.drawable.ic_camera, "Allow microphone and camera", "ಮೈಕ್ ಮತ್ತು ಕ್ಯಾಮೆರಾ ಅನುಮತಿ",
                new Runnable() {
                    public void run() {
                        String msg = t(
                                "Camera is used for Walking Assistant, Object Identifier, and Photo Guider. Microphone is used for Voice Typer and Live Assistant.",
                                "ವಾಕಿಂಗ್ ಅಸಿಸ್ಟೆಂಟ್, ವಸ್ತು ಗುರುತಿಸುವಿಕೆ ಮತ್ತು ಫೋಟೋ ಗೈಡರ್‌ಗೆ ಕ್ಯಾಮೆರಾ; ವಾಯ್ಸ್ ಟೈಪರ್ ಮತ್ತು ಲೈವ್ ಅಸಿಸ್ಟೆಂಟ್‌ಗೆ ಮೈಕ್ರೋಫೋನ್ ಅಗತ್ಯವಿದೆ.");
                        Ui.speakAnnouncement(Main.this, msg);
                        askPermDialog(t("Camera & Microphone Permission", "ಕ್ಯಾಮೆರಾ & ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ"), msg,
                                new Runnable() {
                                    public void run() {
                                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}, 1);
                                    }
                                });
                    }
                });
        iconItem(box, R.drawable.ic_access, "Accessibility settings", "ಆಕ್ಸೆಸಿಬಿಲಿಟಿ ಸೆಟ್ಟಿಂಗ್ಸ್",
                new Runnable() {
                    public void run() {
                        Ui.showAccessibilityDisclosure(Main.this, new Runnable() {
                            public void run() { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                        });
                    }
                });
        iconItem(box, R.drawable.ic_help, "Help / FAQ", "ಹೆಲ್ಪ್ / ಸಹಾಯ",
                new Runnable() { public void run() { HelpFaq.open(Main.this); } });
        iconItem(box, R.drawable.ic_shield, "Privacy Policy", "ಪ್ರೈವಸಿ ಪಾಲಿಸಿ",
                new Runnable() { public void run() { pushNav(new Runnable() { public void run() { settings(); } }); privacyPolicy(); } });
        iconItem(box, R.drawable.ic_shield, "Open Online Privacy Policy", "ಆನ್‌ಲೈನ್ ಪ್ರೈವಸಿ ಪಾಲಿಸಿ ತೆರೆಯಿರಿ",
                new Runnable() { public void run() { open(PRIVACY_POLICY_URL); } });
        iconItem(box, R.drawable.ic_close, "Clear API Key / Delete Local Data", "API ಕೀ / ಡೇಟಾ ಅಳಿಸಿ",
                new Runnable() {
                    public void run() {
                        Ui.clearLocalUserData(Main.this);
                        String m = t("Saved API key / license data cleared.", "API ಕೀ / ಲೈಸೆನ್ಸ್ ಡೇಟಾ ಅಳಿಸಲಾಗಿದೆ.");
                        say(m);
                        Ui.speakAnnouncement(Main.this, m);
                        settings();
                    }
                });
        if (!FlavorConfig.IS_PLAY_STORE) {
            iconItem(box, R.drawable.ic_update, "Check for update", "ಚೆಕ್ ಫಾರ್ ಅಪ್‌ಡೇಟ್",
                    new Runnable() { public void run() { tools.checkForUpdate(true); } });
        }
        iconItem(box, R.drawable.ic_share, "Share App", "ಆ್ಯಪ್ ಶೇರ್ ಮಾಡಿ",
                new Runnable() { public void run() { shareApp(); } });

        if (FlavorConfig.ALLOW_DIRECT_UPI_BILLING) {
            sectionLabel(box, t("SUPPORT & DONATION (UPI)", "ಬೆಂಬಲ ಮತ್ತು ಡೊನೇಶನ್ (UPI)"));
            styledBtn(box, t("Donate / Pay via UPI", "UPI ಮೂಲಕ ಡೊನೇಶನ್ / ಪೇಮೆಂಟ್"),
                    0xFF00695C, Color.WHITE, 0x8826A69A, R.drawable.ic_money,
                    new Runnable() { public void run() { openDonationUpi(); } });
        }

        if (FlavorConfig.IS_PLAY_STORE) {
            sectionLabel(box, t("SUPPORT & COMMUNITY", "ಸಹಾಯ ಮತ್ತು ಸಮುದಾಯ"));
            styledBtn(box, t("Email Support & Feedback", "ಇಮೇಲ್ ಬೆಂಬಲ & ಫೀಡ್‌ಬ್ಯಾಕ್"), 0xFF1565C0, Color.WHITE, 0xFF64B5F6, R.drawable.ic_phone,
                    new Runnable() { public void run() { open("mailto:" + DEV_EMAIL + "?subject=Tech%20Vision%20Feedback"); } });
        } else {
            sectionLabel(box, t("JOIN OUR GROUPS", "ನಮ್ಮ ಗ್ರೂಪ್‌ಗಳಿಗೆ ಸೇರಿ"));
            styledBtn(box, "Join Our WhatsApp Group", 0xFF1B5E20, Color.WHITE, 0xFF66BB6A, R.drawable.ic_whatsapp,
                    new Runnable() { public void run() { open(WHATSAPP_GROUP_URL); } });
            styledBtn(box, "Our YouTube Channel", 0xFFB71C1C, Color.WHITE, 0xFFEF5350, R.drawable.ic_youtube,
                    new Runnable() { public void run() { open(YOUTUBE_CHANNEL_URL); } });
            iconItem(box, R.drawable.ic_phone, "Contact and feedback", "ಸಂಪರ್ಕಿಸಿ ಮತ್ತು ಫೀಡ್‌ಬ್ಯಾಕ್",
                    new Runnable() { public void run() { open("https://wa.me/917795805513?text=Tech%20Vision%20feedback%3A%20"); } });
        }

        pageWithClose(box, t("Close Settings", "ಸೆಟ್ಟಿಂಗ್ಸ್ ಕ್ಲೋಸ್"), new Runnable() {
            public void run() { home(); }
        });
    }

    private void backgroundOperationHelp() {
        String message = t(
                "Some phones may pause camera, microphone, or Live Assistant work when battery restrictions are enabled. If a feature stops in the background, open this app's system settings and look for Battery, Background activity, or Auto-start controls. On Vivo, Oppo, Xiaomi/Redmi, Samsung, OnePlus, and Motorola, names and locations vary by OS version. Change only settings you understand; Android or the manufacturer may still stop background work.",
                "ಕೆಲವು ಫೋನ್‌ಗಳಲ್ಲಿ ಬ್ಯಾಟರಿ ನಿರ್ಬಂಧಗಳು ಆನ್ ಇದ್ದರೆ ಕ್ಯಾಮೆರಾ, ಮೈಕ್ರೋಫೋನ್ ಅಥವಾ Live Assistant ಕೆಲಸ ನಿಲ್ಲಬಹುದು. ಬ್ಯಾಕ್‌ಗ್ರೌಂಡ್‌ನಲ್ಲಿ ಫೀಚರ್ ನಿಂತರೆ, ಈ ಆ್ಯಪ್‌ನ ಸಿಸ್ಟಮ್ ಸೆಟ್ಟಿಂಗ್ಸ್ ತೆರೆಯಿರಿ ಮತ್ತು Battery, Background activity ಅಥವಾ Auto-start ಆಯ್ಕೆಗಳನ್ನು ನೋಡಿ. Vivo, Oppo, Xiaomi/Redmi, Samsung, OnePlus ಮತ್ತು Motorola ಫೋನ್‌ಗಳಲ್ಲಿ ಹೆಸರು ಮತ್ತು ಸ್ಥಳ OS ಆವೃತ್ತಿಗೆ ಅನುಗುಣವಾಗಿ ಬದಲಾಗುತ್ತದೆ. ತಿಳಿದಿರುವ ಸೆಟ್ಟಿಂಗ್‌ಗಳನ್ನು ಮಾತ್ರ ಬದಲಿಸಿ; Android ಅಥವಾ ತಯಾರಕರು ಬ್ಯಾಕ್‌ಗ್ರೌಂಡ್ ಕೆಲಸವನ್ನು ಇನ್ನೂ ನಿಲ್ಲಿಸಬಹುದು.");
        new AlertDialog.Builder(this)
                .setTitle(t("Background Operation", "ಬ್ಯಾಕ್‌ಗ್ರೌಂಡ್ ಕಾರ್ಯಾಚರಣೆ"))
                .setMessage(message)
                .setPositiveButton(t("Open App Info", "ಆ್ಯಪ್ ಮಾಹಿತಿ ತೆರೆಯಿರಿ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    }
                })
                .setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }

    /** Dedicated UPI Payment / Donation screen inside Settings (PhonePe, GPay, Paytm, BHIM). */
    private void openDonationUpi() {
        final String savedUpi = prefs.getString("donation_upi_id", "").trim();
        final String savedPayee = prefs.getString("donation_payee_name", "Tech Vision").trim();

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 12));

        TextView head = new TextView(this);
        head.setText("♥ " + t("Donate / Pay via UPI", "UPI ಮೂಲಕ ಡೊನೇಶನ್ / ಪೇಮೆಂಟ್"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(this, 22));
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        TextView desc = new TextView(this);
        desc.setText(t(
                "Support Tech Vision development using any UPI app (PhonePe, Google Pay, Paytm, BHIM).",
                "PhonePe, Google Pay, Paytm, BHIM ಸೇರಿದಂತೆ ಯಾವುದೇ UPI ಆ್ಯಪ್ ಮೂಲಕ Tech Vision ಅನ್ನು ಬೆಂಬಲಿಸಿ."));
        desc.setTextColor(Ui.subTextColor(this));
        desc.setTextSize(14);
        desc.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        content.addView(desc);

        // Saved UPI ID Card
        LinearLayout idCard = new LinearLayout(this);
        idCard.setOrientation(LinearLayout.VERTICAL);
        idCard.setBackground(Ui.roundStroke(Ui.cardColor(this), 0x8826A69A, 1, 12, this));
        idCard.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        TextView idLbl = new TextView(this);
        idLbl.setText(t("UPI ID:", "UPI ID:"));
        idLbl.setTextColor(0xFF81D4FA);
        idLbl.setTextSize(13);
        idCard.addView(idLbl);
        TextView idVal = new TextView(this);
        idVal.setText(savedUpi.length() > 0 ? savedUpi + "  (" + savedPayee + ")"
                : t("Not set yet — tap 'Set / Edit UPI ID' below", "ಇನ್ನೂ ಸೇರಿಸಿಲ್ಲ — ಕೆಳಗಿನ 'UPI ID ಸೇರಿಸಿ / ಬದಲಿಸಿ' ಒತ್ತಿ"));
        idVal.setTextColor(savedUpi.length() > 0 ? Color.WHITE : 0xFFFFD54F);
        idVal.setTextSize(16);
        idVal.setTypeface(null, Typeface.BOLD);
        idVal.setPadding(0, Ui.dp(this, 4), 0, 0);
        idCard.addView(idVal);
        LinearLayout.LayoutParams icp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        icp.bottomMargin = Ui.dp(this, 12);
        content.addView(idCard, icp);

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        bp.bottomMargin = Ui.dp(this, 8);

        Button editBtn = Ui.styledButton(this, "✎ " + t("Set / Edit UPI ID", "UPI ID ಸೇರಿಸಿ / ಬದಲಿಸಿ"),
                0xFF1E3A5F, Color.WHITE, new Runnable() {
                    public void run() { askDonationUpiId(); }
                });
        content.addView(editBtn, bp);

        // Quick Amount Row: ₹50, ₹100, ₹200, ₹500
        TextView amtLbl = new TextView(this);
        amtLbl.setText(t("Choose Amount (INR):", "ಮೊತ್ತವನ್ನು ಆಯ್ಕೆಮಾಡಿ (₹):"));
        amtLbl.setTextColor(Ui.textColor(this));
        amtLbl.setTextSize(15);
        amtLbl.setTypeface(null, Typeface.BOLD);
        amtLbl.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        content.addView(amtLbl);

        final EditText amtInput = new EditText(this);
        amtInput.setSingleLine(true);
        amtInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amtInput.setHint(t("Enter amount in ₹ (e.g. 100)", "ಮೊತ್ತ ನಮೂದಿಸಿ ₹ (ಉದಾ: 100)"));
        amtInput.setText("100");
        amtInput.setTextColor(Ui.textColor(this));
        amtInput.setHintTextColor(Ui.subTextColor(this));

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, Ui.dp(this, 46), 1f);
        pp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        String[] presets = {"50", "100", "200", "500"};
        for (final String amt : presets) {
            Button pb = Ui.styledButton(this, "₹" + amt, 0xFF37474F, Color.WHITE, new Runnable() {
                public void run() { amtInput.setText(amt); }
            });
            pb.setContentDescription("Rupees " + amt);
            presetRow.addView(pb, pp);
        }
        LinearLayout.LayoutParams prp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prp.bottomMargin = Ui.dp(this, 8);
        content.addView(presetRow, prp);
        content.addView(amtInput, bp);

        // Optional Note field
        final EditText noteInput = new EditText(this);
        noteInput.setSingleLine(true);
        noteInput.setHint(t("Optional note (e.g. Support Tech Vision)", "ಐಚ್ಛಿಕ ಟಿಪ್ಪಣಿ (ಉದಾ: Support Tech Vision)"));
        noteInput.setText("Support Tech Vision");
        noteInput.setTextColor(Ui.textColor(this));
        noteInput.setHintTextColor(Ui.subTextColor(this));
        content.addView(noteInput, bp);

        // Pay via UPI App button
        Button payBtn = Ui.styledButton(this, "💸 " + t("Pay via UPI App", "UPI ಆ್ಯಪ್ ಮೂಲಕ ಪಾವತಿಸಿ"),
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() {
                        String upi = prefs.getString("donation_upi_id", "").trim();
                        if (upi.length() == 0 || !upi.contains("@")) {
                            say(t("Please set a valid UPI ID first.", "ದಯವಿಟ್ಟು ಮೊದಲು ಸರಿಯಾದ UPI ID ಸೇರಿಸಿ."));
                            askDonationUpiId();
                            return;
                        }
                        String name = prefs.getString("donation_payee_name", "Tech Vision").trim();
                        String amt = amtInput.getText().toString().trim();
                        String note = noteInput.getText().toString().trim();
                        launchUpiPayment(upi, name.length() == 0 ? "Tech Vision" : name, amt,
                                note.length() == 0 ? "Support Tech Vision" : note);
                    }
                });
        payBtn.setTextSize(16);
        content.addView(payBtn, bp);

        // Copy UPI ID button
        Button copyBtn = Ui.styledButton(this, "📋 " + t("Copy UPI ID", "UPI ID ಕಾಪಿ ಮಾಡಿ"),
                0xFF455A64, Color.WHITE, new Runnable() {
                    public void run() {
                        String upi = prefs.getString("donation_upi_id", "").trim();
                        if (upi.length() == 0) {
                            say(t("No UPI ID saved yet.", "ಇನ್ನೂ UPI ID ಸೇವ್ ಆಗಿಲ್ಲ."));
                            return;
                        }
                        ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                                .setPrimaryClip(ClipData.newPlainText("upi", upi));
                        say(t("UPI ID copied: " + upi, "UPI ID ಕಾಪಿ ಆಗಿದೆ: " + upi));
                    }
                });
        content.addView(copyBtn, bp);

        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        FrameLayout root = Ui.wrapWithBottomRightClose(this, sv,
                "✕ " + t("Close", "ಕ್ಲೋಸ್"),
                t("Close UPI Donation", "UPI ಡೊನೇಶನ್ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { settings(); } });
        setContentView(root);
    }

    private void askDonationUpiId() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 6));

        final EditText idEdit = new EditText(this);
        idEdit.setSingleLine(true);
        idEdit.setHint("example@upi / name@okaxis");
        idEdit.setText(prefs.getString("donation_upi_id", ""));
        form.addView(idEdit);

        final EditText nameEdit = new EditText(this);
        nameEdit.setSingleLine(true);
        nameEdit.setHint(t("Payee name (e.g. Sudeep / Tech Vision)", "ಹೆಸರು (ಉದಾ: Sudeep / Tech Vision)"));
        nameEdit.setText(prefs.getString("donation_payee_name", "Tech Vision"));
        form.addView(nameEdit);

        new AlertDialog.Builder(this)
                .setTitle(t("Set / Edit UPI ID", "UPI ID ಸೇರಿಸಿ / ಬದಲಿಸಿ"))
                .setView(form)
                .setPositiveButton(t("Save", "ಸೇವ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        String upi = idEdit.getText().toString().replaceAll("\\s+", "");
                        String nm = nameEdit.getText().toString().trim();
                        if (upi.length() > 0 && !upi.contains("@")) {
                            say(t("Invalid UPI ID — must contain @ (e.g. name@bank).",
                                    "ತಪ್ಪಾದ UPI ID — @ ಚಿಹ್ನೆ ಇರಬೇಕು (ಉದಾ: name@bank)."));
                            return;
                        }
                        prefs.edit()
                                .putString("donation_upi_id", upi)
                                .putString("donation_payee_name", nm.length() > 0 ? nm : "Tech Vision")
                                .apply();
                        say(t("UPI ID saved", "UPI ID ಉಳಿಸಲಾಗಿದೆ"));
                        openDonationUpi();
                    }
                })
                .setNegativeButton(t("Cancel", "ರದ್ದು"), null)
                .show();
    }

    private void launchUpiPayment(String upiId, String payeeName, String amount, String note) {
        try {
            android.net.Uri.Builder b = new android.net.Uri.Builder()
                    .scheme("upi")
                    .authority("pay")
                    .appendQueryParameter("pa", upiId)
                    .appendQueryParameter("pn", payeeName)
                    .appendQueryParameter("tn", note)
                    .appendQueryParameter("cu", "INR");
            if (amount != null && amount.length() > 0) {
                double val = Double.parseDouble(amount);
                if (val > 0) {
                    b.appendQueryParameter("am", String.format(java.util.Locale.US, "%.2f", val));
                }
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, b.build());
            Intent chooser = Intent.createChooser(intent, t("Pay via UPI App", "UPI ಆ್ಯಪ್ ಆಯ್ಕೆಮಾಡಿ"));
            startActivity(chooser);
        } catch (ActivityNotFoundException e) {
            ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("upi", upiId));
            say(t("No UPI app found. UPI ID copied to clipboard: " + upiId,
                    "UPI ಆ್ಯಪ್ ಸಿಗಲಿಲ್ಲ. UPI ID ಕ್ಲಿಪ್‌ಬೋರ್ಡ್‌ಗೆ ಕಾಪಿ ಆಗಿದೆ: " + upiId));
        } catch (NumberFormatException e) {
            say(t("Please enter a valid amount.", "ದಯವಿಟ್ಟು ಸರಿಯಾದ ಮೊತ್ತವನ್ನು ನಮೂದಿಸಿ."));
        } catch (Throwable e) {
            say(t("Could not open UPI app: ", "UPI ಆ್ಯಪ್ ತೆರೆಯಲು ಆಗಲಿಲ್ಲ: ") + e.getMessage());
        }
    }
    private void addInlineLicenseCard(LinearLayout box) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundStroke(Ui.cardColor(this), 0xFF4FC3F7, 1, 14, this));
        card.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));

        boolean active = LicenseManager.isActivatedLocally(this);
        String exp = prefs.getString(LicenseManager.PREF_LICENSE_EXPIRY, "").trim();
        String savedKey = prefs.getString(LicenseManager.PREF_LICENSE_KEY, "").trim();

        final TextView statusTv = new TextView(this);
        statusTv.setText(active
                ? t("Status: Active until " + exp, "ಸ್ಥಿತಿ: ಸಕ್ರಿಯ (" + exp + " ರವರೆಗೆ)")
                : t(LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN));
        statusTv.setTextColor(active ? 0xFF81C784 : 0xFFFFAB91);
        statusTv.setTextSize(Ui.textScale(this, 14));
        statusTv.setTypeface(null, Typeface.BOLD);
        statusTv.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusTv.setPadding(0, 0, 0, Ui.dp(this, 8));
        card.addView(statusTv);

        final EditText codeEdit = new EditText(this);
        codeEdit.setSingleLine(true);
        codeEdit.setHint(t("License Key / Activation Code (e.g. TV-PRO-1001)",
                "ಲೈಸೆನ್ಸ್ ಕೀ / ಆ್ಯಕ್ಟಿವೇಷನ್ ಕೋಡ್ (ಉದಾ: TV-PRO-1001)"));
        codeEdit.setHintTextColor(0xFF90A4AE);
        codeEdit.setTextColor(Ui.textColor(this));
        codeEdit.setText(savedKey);
        codeEdit.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        codeEdit.setBackground(Ui.roundStroke(Ui.bgColor(this), Ui.strokeColor(this), 1, 10, this));
        codeEdit.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        codeEdit.setContentDescription(t("Enter License Key or Activation Code", "ಲೈಸೆನ್ಸ್ ಕೀ ಅಥವಾ ಆ್ಯಕ್ಟಿವೇಷನ್ ಕೋಡ್ ಎಂಟ್ರಿ ಮಾಡಿ"));
        codeEdit.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        codeEdit.setFocusable(true);
        codeEdit.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 50));
        ep.bottomMargin = Ui.dp(this, 8);
        card.addView(codeEdit, ep);

        final Button actBtn = Ui.styledButton(this,
                t("Activate License Key", "Activate (ಆ್ಯಕ್ಟಿವೇಟ್ ಮಾಡಿ)"),
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() {
                        final String code = codeEdit.getText().toString().trim().toUpperCase(java.util.Locale.US);
                        if (code.length() == 0) {
                            String msg = t(LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
                            statusTv.setText(msg);
                            say(msg);
                            Ui.speakAnnouncement(Main.this, msg);
                            return;
                        }
                        statusTv.setText(t("Verifying license key...", "ಲೈಸೆನ್ಸ್ ಕೀ ಪರಿಶೀಲಿಸಲಾಗುತ್ತಿದೆ..."));
                        new Thread("TV_InlineActivate") {
                            public void run() {
                                try {
                                    JSONObject body = new JSONObject()
                                            .put("license_key", code)
                                            .put("device_id", LicenseManager.getDeviceId(Main.this));
                                    HttpURLConnection conn = (HttpURLConnection) new URL(
                                            LicenseManager.CLOUDFLARE_WORKER_URL + "/activate").openConnection();
                                    conn.setRequestMethod("POST");
                                    conn.setConnectTimeout(10000);
                                    conn.setReadTimeout(10000);
                                    conn.setDoOutput(true);
                                    conn.setRequestProperty("Content-Type", "application/json");
                                    OutputStream os = conn.getOutputStream();
                                    os.write(body.toString().getBytes("UTF-8"));
                                    os.close();
                                    int httpCode = conn.getResponseCode();
                                    InputStream is = (httpCode >= 200 && httpCode < 300) ? conn.getInputStream() : conn.getErrorStream();
                                    if (is == null) throw new IOException("HTTP " + httpCode);
                                    String respStr = read(is);
                                    if (httpCode < 200 || httpCode >= 300) throw new IOException("HTTP " + httpCode);
                                    JSONObject json = new JSONObject(respStr);
                                    final String expiry = json.optString("expiry_date", "");
                                    if (!json.optBoolean("active", false) || expiry.length() < 8) {
                                        throw new IOException("inactive");
                                    }
                                    LicenseManager.saveActivation(Main.this, code, expiry);
                                    if (!LicenseManager.isActivatedLocally(Main.this)) {
                                        prefs.edit().putBoolean(LicenseManager.PREF_LICENSE_ACTIVE, false).apply();
                                        throw new IOException("expired");
                                    }
                                    ui.post(new Runnable() {
                                        public void run() {
                                            String ok = t("License active until " + expiry,
                                                    "ಲೈಸೆನ್ಸ್ ಯಶಸ್ವಿಯಾಗಿ ಆ್ಯಕ್ಟಿವೇಟ್ ಆಗಿದೆ (" + expiry + " ರವರೆಗೆ)");
                                            statusTv.setText(ok);
                                            statusTv.setTextColor(0xFF81C784);
                                            say(ok);
                                            Ui.speakAnnouncement(Main.this, ok);
                                        }
                                    });
                                } catch (Exception e) {
                                    ui.post(new Runnable() {
                                        public void run() {
                                            String err = t(LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
                                            statusTv.setText(err);
                                            statusTv.setTextColor(0xFFFFAB91);
                                            say(err);
                                            Ui.speakAnnouncement(Main.this, err);
                                        }
                                    });
                                }
                            }
                        }.start();
                    }
                });
        actBtn.setTextSize(15);
        actBtn.setContentDescription(t("Activate license key button", "ಲೈಸೆನ್ಸ್ ಕೀ ಆ್ಯಕ್ಟಿವೇಟ್ ಬಟನ್"));
        card.addView(actBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = Ui.dp(this, 10);
        box.addView(card, cp);
    }
    private void askChromeOcrKey() {
        final EditText e = new EditText(this);
        e.setSingleLine();
        e.setText(prefs.getString("chrome_ocr_key", ""));
        e.setHint(t("Optional ScreenAI / Chrome OCR key", "ಐಚ್ಛಿಕ Chrome OCR ಕೀ"));
        new AlertDialog.Builder(this)
                .setTitle(t("Chrome / ScreenAI OCR Key (Optional)", "Chrome OCR ಕೀ (ಐಚ್ಛಿಕ)"))
                .setView(e)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        prefs.edit().putString("chrome_ocr_key", e.getText().toString().replaceAll("\\s", "")).apply();
                        say(t("Saved", "ಉಳಿಸಲಾಗಿದೆ"));
                    }
                })
                .setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), null)
                .show();
    }
    private void voices() {
        LinearLayout box = column();
        box.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        final String[] current = {voice()};
        final java.util.List<RadioButton> radios = new java.util.ArrayList<RadioButton>();
        final Runnable refreshStates = new Runnable() {
            public void run() {
                for (RadioButton rb : radios) {
                    String name = String.valueOf(rb.getTag());
                    boolean sel = name.equals(current[0]);
                    rb.setChecked(sel);
                    rb.setContentDescription(name + ", " + (sel ? "Checked" : "Not Checked"));
                }
            }
        };
        for (final String v : VOICES) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));

            final RadioButton rb = new RadioButton(this);
            rb.setTag(v);
            rb.setText(v);
            rb.setTextSize(17);
            rb.setTextColor(Ui.textColor(this));
            boolean isSel = v.equals(current[0]);
            rb.setChecked(isSel);
            rb.setContentDescription(v + ", " + (isSel ? "Checked" : "Not Checked"));
            rb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View view) {
                    current[0] = v;
                    prefs.edit().putString("voice", v).apply();
                    refreshStates.run();
                    say(v + " " + t("Checked", "ಆಯ್ಕೆಯಾಗಿದೆ"));
                }
            });
            radios.add(rb);
            row.addView(rb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button listenBtn = Ui.styledButton(this, "🔊 " + t("Listen", "ಕೇಳಿಸಿ"), 0xFF0277BD, Color.WHITE, new Runnable() {
                public void run() { preview(v); }
            });
            listenBtn.setContentDescription(t("Listen to ", "ಧ್ವನಿ ಕೇಳಿ ") + v);
            listenBtn.setTextSize(13);
            listenBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            row.addView(listenBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            box.addView(row);
        }
        ScrollView s = new ScrollView(this);
        s.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(t("Select Voice", "ಧ್ವನಿ ಆಯ್ಕೆಮಾಡಿ"))
                .setView(s)
                .setNegativeButton(t("Close", "ಕ್ಲೋಸ್"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { settings(); }
                })
                .show();
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
    private static String post(String url, String type, String header, String value, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", type);
        if (header != null) c.setRequestProperty(header, value);
        OutputStream o = c.getOutputStream();
        o.write(body.getBytes("UTF-8"));
        o.close();
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return read(c.getInputStream());
    }
    private void preview(final String v) {
        if (!LicenseManager.hasProAccess(this)) {
            String msg = FlavorConfig.IS_PLAY_STORE
                    ? t(LicenseManager.MSG_NEED_GEMINI_KEY_EN, LicenseManager.MSG_NEED_GEMINI_KEY_KN)
                    : t(LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
            say(msg);
            Ui.speakAnnouncement(this, msg);
            LicenseManager.openAccessSettings(this);
            return;
        }
        say(t("Loading sample", "ಸ್ಯಾಂಪಲ್ ಬರುತ್ತಿದೆ"));
        final String line = t("Hello, I am your guide.", "ನಮಸ್ಕಾರ, ನಾನು ನಿಮ್ಮ ಮಾರ್ಗದರ್ಶಿ.");
        new Thread() { public void run() {
            try {
                byte[] pcm = Ui.fetchGeminiTtsPcm(key(), line, v);
                AudioTrack a = Ui.makeAudioTrack(24000, AudioFormat.CHANNEL_OUT_MONO, pcm.length, AudioTrack.MODE_STATIC);
                a.write(pcm, 0, pcm.length);
                a.play();
                Thread.sleep(pcm.length / 48 + 300);
                a.release();
            } catch (final Exception e) { ui.post(new Runnable() { public void run() { say("Voice sample failed: " + e.getMessage()); } }); }
        } }.start();
    }

    private void register() {
        LinearLayout box = column();
        TextView info = new TextView(this);
        info.setText("ನೋಂದಣಿ / Register");
        info.setTextSize(22);
        box.addView(info);
        final EditText name = field(box, "ಹೆಸರು / Name", android.text.InputType.TYPE_CLASS_TEXT);
        final EditText phone = field(box, "ಮೊಬೈಲ್ ನಂಬರ್ / Mobile number", android.text.InputType.TYPE_CLASS_PHONE);
        final EditText mail = field(box, "ಇಮೇಲ್ / Email ID", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final CheckBox agree = new CheckBox(this);
        agree.setText("ಈ ವಿವರಗಳನ್ನು ಡೆವಲಪರ್ ಸುದೀಪ್‌ಗೆ ಕಳುಹಿಸಲು ಒಪ್ಪುತ್ತೇನೆ / I agree to send these details to the developer, Sudeep");
        box.addView(agree);
        final Button[] submit = new Button[1];
        submit[0] = button(box, "Submit", new Runnable() { public void run() {
            final String n = name.getText().toString().trim(), m = mail.getText().toString().trim();
            final String p = phone.getText().toString().replaceAll("[^0-9]", "");
            if (n.length() < 2) { say("Enter your name / ಹೆಸರು ಹಾಕಿ"); return; }
            if (p.length() < 10 || p.length() > 15) { say("Enter a valid mobile number / ಸರಿಯಾದ ನಂಬರ್ ಹಾಕಿ"); return; }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(m).matches()) { say("Enter a valid email / ಸರಿಯಾದ ಇಮೇಲ್ ಹಾಕಿ"); return; }
            if (!agree.isChecked()) { say("Tick the agreement box / ಒಪ್ಪಿಗೆ ಗುರುತು ಹಾಕಿ"); return; }
            submit[0].setEnabled(false);
            say("Saving / ಉಳಿಸಲಾಗುತ್ತಿದೆ");
            new Thread() { public void run() {
                String problem = null;
                try { sendToForm(n, p, m); } catch (Exception e) { problem = String.valueOf(e.getMessage()); }
                final String failed = problem;
                ui.post(new Runnable() { public void run() {
                    submit[0].setEnabled(true);
                    if (failed != null) { say("Not saved. Check internet and try again. " + failed); return; }
                    prefs.edit().putBoolean("registered", true).apply();
                    home();
                    readShared();
                } });
            } }.start();
        } });
        button(box, "Close", new Runnable() { public void run() { finish(); } });
        page(box);
    }
    /** Reads the question ids from the live form, then submits to it. */
    private void sendToForm(String name, String phone, String mail) throws Exception {
        String html = read(new URL(FORM + "viewform").openStream());
        int a = html.indexOf("FB_PUBLIC_LOAD_DATA_ = ");
        if (a < 0) throw new IOException("Form is not open to everyone");
        a = html.indexOf('[', a);
        JSONArray items = new JSONArray(html.substring(a, html.indexOf(";</script>", a))).getJSONArray(1).getJSONArray(1);
        String nameId = null, phoneId = null, mailId = null;
        for (int i = 0; i < items.length(); i++) {
            JSONArray item = items.getJSONArray(i);
            JSONArray q = item.optJSONArray(4);
            if (q == null) continue;
            String title = item.optString(1).toLowerCase(), id = "entry." + q.getJSONArray(0).getLong(0);
            if (title.contains("mail")) mailId = id;
            else if (title.contains("name")) nameId = id;
            else if (title.contains("number") || title.contains("mobile") || title.contains("phone")) phoneId = id;
        }
        if (nameId == null || phoneId == null) throw new IOException("Name or number question not found in the form");
        // until the form has an Email question, the email is kept next to the name
        String body = nameId + "=" + URLEncoder.encode(mailId == null ? name + " (" + mail + ")" : name, "UTF-8")
                + "&" + phoneId + "=" + URLEncoder.encode(phone, "UTF-8") + "&emailAddress=" + URLEncoder.encode(mail, "UTF-8");
        if (mailId != null) body += "&" + mailId + "=" + URLEncoder.encode(mail, "UTF-8");
        post(FORM + "formResponse", "application/x-www-form-urlencoded", null, null, body);
    }

    private boolean allowed() {
        if (!LicenseManager.hasProAccess(this)) {
            String msg = FlavorConfig.IS_PLAY_STORE
                    ? t(LicenseManager.MSG_NEED_GEMINI_KEY_EN, LicenseManager.MSG_NEED_GEMINI_KEY_KN)
                    : t(LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN);
            say(msg);
            Ui.speakAnnouncement(this, msg);
            LicenseManager.openAccessSettings(this);
            return false;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0 || checkSelfPermission(Manifest.permission.CAMERA) != 0) {
            String msg = t(
                    "Tech Vision needs Camera permission to describe scenes, objects, and documents, and Microphone permission for voice commands and voice typing. Permissions are used only while you use those features.",
                    "ದೃಶ್ಯಗಳು, ವಸ್ತುಗಳು ಮತ್ತು ಡಾಕ್ಯುಮೆಂಟ್‌ಗಳನ್ನು ವಿವರಿಸಲು ಕ್ಯಾಮೆರಾ ಅನುಮತಿ, ಹಾಗೂ ಧ್ವನಿ ಆದೇಶಗಳು ಮತ್ತು ವಾಯ್ಸ್ ಟೈಪಿಂಗ್‌ಗಾಗಿ ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ ಬೇಕಾಗುತ್ತದೆ. ನೀವು ಆ ಫೀಚರ್ ಬಳಸುವಾಗ ಮಾತ್ರ ಇವು ಬಳಕೆಯಾಗುತ್ತವೆ.");
            askPermDialog(t("Camera & Microphone Permission", "ಕ್ಯಾಮೆರಾ & ಮೈಕ್ರೋಫೋನ್ ಅನುಮತಿ"), msg,
                    new Runnable() {
                        public void run() {
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}, 1);
                        }
                    });
            return false;
        }
        return true;
    }
    private void startLive() {
        if (!allowed()) return;
        if (Assist.running == null) {
            if (Ui.isAccessibilityEnabled(this)) {
                say(t("Reconnecting service, please tap again in 2 seconds.",
                        "ಸರ್ವೀಸ್ ರೀ-ಕನೆಕ್ಟ್ ಆಗುತ್ತಿದೆ, 2 ಸೆಕೆಂಡ್‌ನಲ್ಲಿ ಮತ್ತೆ ಒತ್ತಿ."));
                return;
            }
            Ui.showAccessibilityDisclosure(this, new Runnable() {
                public void run() {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                }
            });
            return;
        }
        Assist.running.start(key(), lang(), voice());
        moveTaskToBack(true);
    }

    private void startCamera(boolean see) {
        if (!allowed()) return;
        if (Assist.running != null) Assist.running.stop();
        seeing = see;
        waiting = turnPending = deepDone = deepPlaying = false;
        before = told = null;
        moved = System.currentTimeMillis();
        heading = toldHeading = 0;
        gyroAt = 0;
        try {
            int camId = 0;
            try {
                int count = Camera.getNumberOfCameras();
                Camera.CameraInfo info = new Camera.CameraInfo();
                for (int ci = 0; ci < count; ci++) {
                    Camera.getCameraInfo(ci, info);
                    if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) {
                        camId = ci;
                        break;
                    }
                }
            } catch (Throwable ignored) { }
            try {
                camera = Camera.open(camId);
            } catch (Throwable firstErr) {
                camera = Camera.open();
            }
            if (camera == null) throw new IOException("No camera available");
            Camera.Parameters p = camera.getParameters();
            Camera.Size best = p.getPreviewSize();
            for (Camera.Size z : p.getSupportedPreviewSizes()) {
                if (z.width >= 480 && z.width <= 960 && Math.abs(z.width - 720) < Math.abs(best.width - 720)) best = z;
            }
            p.setPreviewSize(best.width, best.height);
            try {
                java.util.List<String> focusModes = p.getSupportedFocusModes();
                if (focusModes != null && focusModes.contains("continuous-picture")) p.setFocusMode("continuous-picture");
                else if (focusModes != null && focusModes.contains("auto")) p.setFocusMode("auto");
            } catch (Throwable ignored) { }
            camera.setParameters(p);
        } catch (Exception e) { stopCamera(); say("Camera did not open: " + e.getMessage()); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        cameraPreview = new SurfaceView(this);
        cameraPreview.setContentDescription(t("Live camera preview", "ಲೈವ್ ಕ್ಯಾಮೆರಾ ಪೂರ್ವವೀಕ್ಷಣೆ"));
        cameraPreview.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder holder) {
                if (camera == null) return;
                try {
                    camera.setPreviewDisplay(holder);
                    camera.startPreview();
                } catch (IOException e) {
                    stopCamera();
                    say("Camera preview could not start: " + e.getMessage());
                }
            }
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { }
            public void surfaceDestroyed(SurfaceHolder holder) {
                if (camera != null) {
                    try { camera.stopPreview(); } catch (Throwable ignored) { }
                }
            }
        });
        root.addView(cameraPreview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.BOTTOM | Gravity.END);
        controls.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 14));
        controls.setBackgroundColor(0x66000000);
        controls.addView(Ui.closeButton(this, t("✕ Close camera", "✕ ಕ್ಯಾಮೆರಾ ಕ್ಲೋಸ್"),
                t("Close camera", "ಕ್ಯಾಮೆರಾ ಕ್ಲೋಸ್"),
                new Runnable() { public void run() { stopCamera(); home(); } }));
        FrameLayout.LayoutParams controlParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(controls, controlParams);
        setContentView(root);
        String rules = see
                ? "You are the user's own human eyes in a fast real-time video call. Speak " + lang() + ". "
                + "Look ONLY at the BRAND-NEW live camera view RIGHT NOW — completely forget previous views! "
                + "ZERO INTRO: NEVER say 'In this image', 'I see', 'Looking at', 'This is', 'ಈ ಚಿತ್ರದಲ್ಲಿ', 'ನನಗೆ ಕಾಣಿಸುತ್ತಿದೆ', 'ಅನಾಲೈಸ್ ಮಾಡಲಾಗುತ್ತಿದೆ'. "
                + "Start with the object name immediately in 1 to 2 clear, medium-length natural sentences with complete accurate details (color, shape, readable text, label, position, rough distance, nearby objects — do NOT cut useful details). "
                + "For currency notes or coins, say the currency and value FIRST, then brief visual cue; if unclear, say unsure clearly. Never claim a note is genuine."
                : "You are a blind friend's own human eyes in a fast real-time video call walking right beside them. Speak " + lang() + ". "
                + "LOOK ONLY at the BRAND-NEW live camera frame RIGHT NOW — completely forget earlier frames! "
                + "ZERO INTRO: NEVER say 'In this image', 'I can see', 'Analyzing', 'Your surroundings are as follows', 'ಈ ಚಿತ್ರದಲ್ಲಿ', 'ನನಗೆ ಕಾಣಿಸುತ್ತಿದೆ', 'ಅನಾಲೈಸ್ ಮಾಡಲಾಗುತ್ತಿದೆ', or 'ನೀವು ಇರುವ ಪರಿಸರ ಹೀಗಿದೆ'. "
                + "Start answering on the VERY FIRST WORD with clear, medium-length, accurate walking details (1 to 2 crisp natural sentences, do NOT omit useful safety info!). "
                + "Always give approximate METER DISTANCE whenever visible (e.g. '2 ಮೀಟರ್‌ನಲ್ಲಿ ತಡೆ ಇದೆ', '3 ಮೀಟರ್', '5 ಮೀಟರ್', '10 ಮೀಟರ್‌ನಲ್ಲಿ ವಾಹನ/ಜನರಿದ್ದಾರೆ') AND clear SAFE DIRECTION (e.g. 'ಬಲಗಡೆ ಜಾಗ ಇದೆ, ಬಲಗಡೆ ಹೋಗಬಹುದು', 'ಎಡಗಡೆ ಖಾಲಿ ಇದೆ'). "
                + "Report road/floor condition, potholes, uneven ground, stairs, kerbs, poles, walls, obstacles, people, and vehicles accurately. "
                + "Use a natural friend alert tone FIRST for any hazard (e.g. 'ನಿಲ್ಲು, ಮುಂದೆ 2 ಮೀಟರ್‌ನಲ್ಲಿ ಗುಂಡಿ ಇದೆ, ಬಲಗಡೆ ಜಾಗ ಇದೆ.' / 'ಎಚ್ಚರ, 5 ಮೀಟರ್‌ನಲ್ಲಿ ಎಡದಿಂದ ಬೈಕ್ ಬರ್ತಿದೆ.'). "
                + "Do not invent distances. NEVER say a road with traffic is safe to cross.";
        lastWalkFrameAt = 0;
        lastTapTriggerAt = 0;
        lastBumpAt = 0;
        walkCaptureSequence = 0;
        if (walkEncoder == null || walkEncoder.isShutdown()) {
            walkEncoder = java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "TV_WalkEncoder");
                            t.setDaemon(true);
                            return t;
                        }
                    });
        }
        walk = new Live(key(), rules, "[]", voice(), this);
        walk.setLowLatencyMode(true);
        SensorManager s = (SensorManager) getSystemService(SENSOR_SERVICE);
        Sensor gyro = s.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        hasGyro = gyro != null;
        if (hasGyro) s.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
        Sensor step = s.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        if (step != null) s.registerListener(this, step, SensorManager.SENSOR_DELAY_GAME);
        else {
            Sensor accel = s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (accel != null) s.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME);
        }
        say(t("Starting", "ಶುರುವಾಗುತ್ತಿದೆ"));
    }
    private void stopCamera() {
        ui.removeCallbacks(loop);
        ((SensorManager) getSystemService(SENSOR_SERVICE)).unregisterListener(this);
        if (walk != null) walk.close();
        walk = null;
        if (walkEncoder != null) {
            try { walkEncoder.shutdownNow(); } catch (Throwable ignored) { }
            walkEncoder = null;
        }
        Camera oldCamera = camera;
        camera = null;
        cameraPreview = null;
        if (oldCamera != null) {
            try { oldCamera.setOneShotPreviewCallback(null); oldCamera.stopPreview(); } catch (Throwable ignored) { }
            oldCamera.release();
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    @Override protected void onStop() {
        super.onStop();
        if (walk != null) { stopCamera(); home(); say(t("Camera guide stopped. Stop walking.", "ಮಾರ್ಗದರ್ಶನ ನಿಂತಿದೆ. ನಿಲ್ಲಿ.")); }
    }

    /** Stop talking about the old view (called when the user turns or taps the phone side). */
    private void cut() {
        if (walk == null) return;
        walk.cut(waiting);
        waiting = deepPlaying = false;
    }

    private void vibrateTap() {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(45);
            }
        } catch (Throwable ignored) { }
    }

    private void triggerInstantScan(long now) {
        lastTapTriggerAt = now;
        lastBumpAt = 0;
        vibrateTap();
        cut();
        turnPending = true;
        turnedAt = now - 250; // fire immediately on next frame
        deepDone = false;
    }

    public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        int type = e.sensor.getType();
        double size = Math.sqrt(x * x + y * y + z * z);
        long now = System.currentTimeMillis();

        if (type == Sensor.TYPE_GYROSCOPE) {
            if (size > 0.55) moved = now;
            // Track yaw heading; immediately interrupt old speech on ~28 deg Left/Right turn
            if (gyroAt != 0 && e.timestamp - gyroAt < 200000000L) heading += y * (e.timestamp - gyroAt) / 1e9;
            gyroAt = e.timestamp;
            if (!turnPending && Math.abs(heading - toldHeading) > 0.50) {
                cut();
                turnPending = true;
                turnedAt = now;
            }
            if (turnPending && size > 0.65) turnedAt = now; // tiny settle until turn finishes
            return;
        }

        // Linear Acceleration or Accelerometer Side-Tap / Shake trigger (debounced to ignore normal walking steps)
        double linearMag = type == Sensor.TYPE_LINEAR_ACCELERATION ? size : Math.abs(size - 9.81);
        if (linearMag > 1.4) moved = now;
        if (walk != null && walk.open && now - lastTapTriggerAt > 1800) {
            if (linearMag > 11.5) {
                triggerInstantScan(now);
            } else if (linearMag > 7.2) {
                if (now - lastBumpAt > 120 && now - lastBumpAt < 650) {
                    triggerInstantScan(now);
                } else {
                    lastBumpAt = now;
                }
            }
        }
    }
    public void onAccuracyChanged(Sensor s, int a) { }

    private final Runnable loop = new Runnable() { public void run() {
        if (walk == null || camera == null) return;
        if (waiting && System.currentTimeMillis() - asked > 4500) {
            waiting = false;
        }
        camera.setOneShotPreviewCallback(new Camera.PreviewCallback() { public void onPreviewFrame(byte[] data, Camera c) { frame(data, c); } });
        ui.postDelayed(this, 120);
    } };

    private static int[] grid(byte[] y, int w, int h) {
        int[] g = new int[64];
        for (int r = 0; r < 8; r++) for (int c = 0; c < 8; c++) {
            int sum = 0;
            for (int i = 0; i < 16; i++) sum += y[(r * h / 8 + (i / 4) * h / 32) * w + c * w / 8 + (i % 4) * w / 32] & 255;
            g[r * 8 + c] = sum / 16;
        }
        return g;
    }
    private static int difference(int[] a, int[] b) {
        if (a == null || b == null) return 255;
        int sum = 0;
        for (int i = 0; i < 64; i++) sum += Math.abs(a[i] - b[i]);
        return sum / 64;
    }
    private void frame(byte[] data, Camera c) {
        if (walk == null || !walk.open) return;
        Camera.Parameters params = c.getParameters();
        Camera.Size size = params.getPreviewSize();
        int[] g = grid(data, size.width, size.height);
        int change = difference(g, before), light = 0;
        before = g;
        for (int v : g) light += v;
        if (light / 64 < 45 && params.getSupportedFlashModes() != null && params.getSupportedFlashModes().contains("torch") && !"torch".equals(params.getFlashMode())) {
            try { params.setFlashMode("torch"); c.setParameters(params); } catch (Exception ignored) { }
        }
        long now = System.currentTimeMillis();
        if (change >= (seeing ? 12 : 10)) moved = now;

        // Without gyro, interrupt immediately on a major scene change (> 28)
        if (!hasGyro && change > 28 && !turnPending) {
            cut();
            turnPending = true;
            turnedAt = now;
        }

        // Fast video-call live frame push every 380ms (Live.sendFrame drops any older queued frame)
        if (!waiting && now - lastWalkFrameAt > 380) {
            lastWalkFrameAt = now;
            streamLiveFrameAsync(data, size);
        }

        boolean fresh = difference(g, told) > 15;
        boolean free = walk.quiet() && (!waiting || now - asked > 4000);

        if (turnPending) {
            if (now - turnedAt < 15) return; // instant switch on Left/Right/Front turn
            turnPending = false;
            deepDone = false;
            requestLiveDescription(data, size, true, g, true);
            return;
        }

        if (!free) return;

        if (!deepDone || (seeing && fresh && change < 10)) {
            deepDone = true;
            requestLiveDescription(data, size, true, g, false);
        } else if (!seeing && (now - asked > 1500) && fresh) {
            requestLiveDescription(data, size, false, g, false);
        }
    }

    private void streamLiveFrameAsync(final byte[] nv21, final Camera.Size size) {
        if (!walkFrameBusy.compareAndSet(false, true)) return;
        final java.util.concurrent.ExecutorService exec = walkEncoder;
        if (exec == null || exec.isShutdown()) {
            walkFrameBusy.set(false);
            return;
        }
        final int w = size.width, h = size.height;
        final int maxDim = seeing ? 720 : 640;
        final int jpegQ = seeing ? 68 : 62;
        try {
            exec.execute(new Runnable() {
                public void run() {
                    Bitmap bmp = null;
                    Bitmap rot = null;
                    try {
                        ByteArrayOutputStream raw = new ByteArrayOutputStream(32768);
                        new YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(new Rect(0, 0, w, h), jpegQ, raw);
                        bmp = BitmapFactory.decodeByteArray(raw.toByteArray(), 0, raw.size());
                        if (bmp == null) return;
                        Matrix turn = new Matrix();
                        turn.postRotate(90);
                        float scale = Math.min(1f, (float) maxDim / Math.max(bmp.getWidth(), bmp.getHeight()));
                        turn.postScale(scale, scale);
                        rot = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), turn, true);
                        ByteArrayOutputStream out = new ByteArrayOutputStream(24576);
                        rot.compress(Bitmap.CompressFormat.JPEG, jpegQ, out);
                        if (walk != null && walk.open) walk.sendFrame(out.toByteArray());
                    } catch (Throwable ignored) {
                    } finally {
                        if (rot != null && rot != bmp) rot.recycle();
                        if (bmp != null) bmp.recycle();
                        walkFrameBusy.set(false);
                    }
                }
            });
        } catch (Throwable ignored) {
            walkFrameBusy.set(false);
        }
    }

    private void requestLiveDescription(byte[] data, Camera.Size size, boolean full, int[] g, boolean wasTurn) {
        if (walk == null || !walk.open) return;
        if (wasTurn) walk.cut(false);
        double turned = heading - toldHeading;
        String side = (!wasTurn || Math.abs(turned) <= 0.45) ? "front" : (turned > 0 ? "left" : "right");
        toldHeading = heading;
        told = g;
        waiting = true;
        deepPlaying = full;
        asked = System.currentTimeMillis();
        String prompt;
        if (seeing) {
            prompt = (wasTurn ? "STOP previous view. " : "")
                    + "NEW FRAME. Speak " + lang() + ". ZERO intro words. Identify the object/currency FIRST, then give medium clear accurate details (color, shape, text, position, rough distance, nearby items) in 1-2 natural sentences — do not omit useful info.";
        } else if (wasTurn && ("left".equals(side) || "right".equals(side))) {
            prompt = "STOP previous view. NEW FRAME (" + side.toUpperCase(java.util.Locale.US) + "). Speak " + lang()
                    + ". ZERO intro. Give medium clear walking detail (1-2 sentences): obstacles, people, vehicles, approximate meter distance (e.g. 2m/3m/5m/10m) & safe direction to walk. Alert naturally first for any hazard.";
        } else if (full) {
            prompt = "NEW FRAME. Speak " + lang()
                    + ". ZERO intro. Give medium clear walking guidance (1-2 crisp sentences, full safety detail): road condition, potholes, obstacles, stairs, people, vehicles, approximate meter distance (2m/3m/5m/10m) & safe left/right/straight direction. Natural alert tone first for hazards.";
        } else {
            prompt = "UPDATE. Speak " + lang()
                    + ". ZERO intro. Describe clearly what changed ahead/left/right with approximate meter distance & safe direction; alert naturally for any hazard.";
        }
        final Live session = walk;
        final long captureSequence = ++walkCaptureSequence;
        final byte[] freshFrame = data.clone();
        final String framePrompt = prompt;
        final int width = size.width, height = size.height;
        final int maxDim = seeing ? 720 : 640;
        final int quality = seeing ? 68 : 62;
        final java.util.concurrent.ExecutorService exec = walkEncoder;
        if (exec == null || exec.isShutdown()) {
            waiting = false;
            return;
        }
        try {
            exec.execute(new Runnable() {
                public void run() {
                    if (walk != session || !session.open || captureSequence != walkCaptureSequence) return;
                    Bitmap bitmap = null;
                    Bitmap rotated = null;
                    try {
                        ByteArrayOutputStream raw = new ByteArrayOutputStream(32768);
                        if (!new YuvImage(freshFrame, ImageFormat.NV21, width, height, null)
                                .compressToJpeg(new Rect(0, 0, width, height), quality, raw)) {
                            throw new IOException("Could not encode camera frame");
                        }
                        if (walk != session || !session.open || captureSequence != walkCaptureSequence) return;
                        byte[] jpeg = raw.toByteArray();
                        bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                        if (bitmap == null) throw new IOException("Could not decode camera frame");
                        Matrix rotation = new Matrix();
                        rotation.postRotate(90);
                        float scale = Math.min(1f, (float) maxDim / Math.max(bitmap.getWidth(), bitmap.getHeight()));
                        rotation.postScale(scale, scale);
                        rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), rotation, true);
                        ByteArrayOutputStream encoded = new ByteArrayOutputStream(24576);
                        rotated.compress(Bitmap.CompressFormat.JPEG, quality, encoded);
                        if (walk == session && session.open && captureSequence == walkCaptureSequence) {
                            session.sendImageAndPrompt(encoded.toByteArray(), framePrompt);
                        }
                    } catch (Exception e) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (walk == session) {
                                    waiting = false;
                                    say(t("Camera frame failed. Stop and check the camera.", "ಕ್ಯಾಮೆರಾ ಚಿತ್ರ ಸಿದ್ಧವಾಗಲಿಲ್ಲ. ನಿಲ್ಲಿ ಮತ್ತು ಕ್ಯಾಮೆರಾವನ್ನು ಪರಿಶೀಲಿಸಿ."));
                                }
                            }
                        });
                    } finally {
                        if (rotated != null && rotated != bitmap) rotated.recycle();
                        if (bitmap != null) bitmap.recycle();
                    }
                }
            });
        } catch (Throwable ignored) {
            waiting = false;
        }
    }
    public void ready() { waiting = false; deepDone = false; moved = System.currentTimeMillis(); ui.post(loop); }
    public void heard() { }
    public void turnDone() { waiting = false; deepPlaying = false; }
    public void tools(JSONArray calls) { }
    public void failed(String why) { stopCamera(); home(); say(t("Guide stopped. Stop walking. ", "ಮಾರ್ಗದರ್ಶನ ನಿಂತಿದೆ. ನಿಲ್ಲಿ. ") + why); }
}
