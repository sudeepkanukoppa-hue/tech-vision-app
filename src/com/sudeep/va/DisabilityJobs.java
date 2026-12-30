package com.sudeep.va;

import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.net.HttpURLConnection;
import java.util.*;
import org.json.*;

/**
 * Ad-Free Disability Job Search (Tech Vision v40.0):
 * - Lives strictly inside Smart Tools (not on Home Screen).
 * - Uses Cloudflare Worker proxy (AiProxy.open) with license check — zero BYOK, zero ads.
 * - Searches Govt (SSC, UPSC, Railway, Banking, KPSC) & Private (IT, WFH, BPO) PwD jobs.
 * - Displays Job Title, Organization, Qualification, Last Date, Salary/Location, Official Apply Link,
 *   Read Aloud (TTS / Voice), Save TXT, and Share buttons + Accessible Home/Back bar.
 */
class DisabilityJobs {
    private final Main a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView statusTv;
    private LinearLayout resultsBox;
    private String lastReport = "";
    private String selectedCategory = "All Govt & Private PwD Jobs (SSC, UPSC, Railway, Banking, KPSC, IT, WFH, BPO)";

    private static final String[] CAT_LABELS = {
            "All PwD Jobs (Govt & Private)",
            "SSC / UPSC (Central Govt)",
            "Railway / Banking (PwD)",
            "KPSC / Karnataka State Govt",
            "Private (IT / Work From Home / BPO)"
    };
    private static final String[] CAT_QUERIES = {
            "All Government (SSC, UPSC, Railway, Banking, KPSC) and Private (IT, WFH, BPO) PwD disability-friendly jobs in India",
            "Latest SSC and UPSC PwD / Divyangjan government jobs in India",
            "Latest Railway (RRB) and Banking (IBPS/SBI) PwD reserved jobs in India",
            "Latest KPSC and Karnataka State Government PwD / differently-abled jobs",
            "Latest Private sector PwD-friendly IT, Work From Home (WFH), and BPO jobs in India"
    };

    DisabilityJobs(Main main) {
        this.a = main;
    }

    void open(final Runnable onBack) {
        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        content.setBackgroundColor(Ui.bgColor(a));

        TextView head = new TextView(a);
        head.setText("💼 " + Ui.t(a, "Disability Job Search (Ad-Free)", "ವಿಶೇಷ ಚೇತನರ ಉದ್ಯೋಗ ಹುಡುಕಾಟ (Ad-Free)"));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(Ui.textScale(a, 21));
        head.setTypeface(null, Typeface.BOLD);
        content.addView(head);

        TextView sub = new TextView(a);
        sub.setText(Ui.t(a,
                "PwD Government (SSC, UPSC, Railway, Banking, KPSC) & Private (IT, WFH, BPO) jobs.",
                "ಸರ್ಕಾರಿ (SSC, UPSC, Railway, Banking, KPSC) ಮತ್ತು ಖಾಸಗಿ (IT, WFH, BPO) PwD ಉದ್ಯೋಗ ಮಾಹಿತಿ."));
        sub.setTextColor(Ui.subTextColor(a));
        sub.setTextSize(13.5f);
        sub.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 10));
        content.addView(sub);

        final Spinner catSpinner = new Spinner(a);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, CAT_LABELS) {
            @Override public View getView(int pos, View cv, ViewGroup parent) {
                View v = super.getView(pos, cv, parent);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(Ui.textColor(a));
                    ((TextView) v).setTextSize(14);
                }
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        catSpinner.setAdapter(adapter);
        catSpinner.setBackground(Ui.roundStroke(Ui.cardColor(a), 0xFF4FC3F7, 1, 10, a));
        catSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectedCategory = CAT_QUERIES[pos];
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        content.addView(catSpinner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 48)));

        final EditText queryEdit = new EditText(a);
        queryEdit.setSingleLine(true);
        queryEdit.setHint(Ui.t(a, "Optional keyword (e.g. Bengaluru, Clerk, 10th pass)",
                "ಐಚ್ಛಿಕ ಕೀವರ್ಡ್ (ಉದಾ: Bengaluru, Clerk, Degree)"));
        queryEdit.setHintTextColor(0xFF90A4AE);
        queryEdit.setTextColor(Ui.textColor(a));
        queryEdit.setBackground(Ui.roundStroke(Ui.cardColor(a), Ui.strokeColor(a), 1, 10, a));
        queryEdit.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qp.topMargin = Ui.dp(a, 8);
        qp.bottomMargin = Ui.dp(a, 8);
        content.addView(queryEdit, qp);

        Button searchBtn = Ui.styledButton(a,
                "🔍 " + Ui.t(a, "Search PwD Jobs", "PwD ಉದ್ಯೋಗಗಳನ್ನು ಹುಡುಕಿ"),
                0xFF2E7D32, Color.WHITE, new Runnable() {
                    public void run() { runSearch(queryEdit.getText().toString().trim()); }
                });
        searchBtn.setMinimumHeight(Ui.dp(a, 50));
        content.addView(searchBtn);

        LinearLayout actionRow = new LinearLayout(a);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(0, Ui.dp(a, 48), 1f);
        abp.setMargins(Ui.dp(a, 2), Ui.dp(a, 6), Ui.dp(a, 2), Ui.dp(a, 6));
        actionRow.addView(Ui.styledButton(a, "🔊 " + Ui.t(a, "Read", "ಓದಿ"), 0xFF0288D1, Color.WHITE, new Runnable() {
            public void run() {
                if (lastReport.length() > 0) Ui.speakAnnouncement(a, lastReport);
                else Ui.shortToast(a, Ui.t(a, "Search jobs first", "ಮೊದಲು ಉದ್ಯೋಗ ಹುಡುಕಿ"));
            }
        }), abp);
        actionRow.addView(Ui.styledButton(a, "💾 " + Ui.t(a, "Save TXT", "ಸೇವ್ TXT"), 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() {
                if (lastReport.length() > 0) Ui.saveTxtWithSaf(a, "DisabilityJobs_" + System.currentTimeMillis() + ".txt", lastReport);
                else Ui.shortToast(a, Ui.t(a, "Search jobs first", "ಮೊದಲು ಉದ್ಯೋಗ ಹುಡುಕಿ"));
            }
        }), abp);
        actionRow.addView(Ui.styledButton(a, "↗ " + Ui.t(a, "Share", "ಶೇರ್"), 0xFFEF6C00, Color.WHITE, new Runnable() {
            public void run() {
                if (lastReport.length() == 0) {
                    Ui.shortToast(a, Ui.t(a, "Search jobs first", "ಮೊದಲು ಉದ್ಯೋಗ ಹುಡುಕಿ"));
                    return;
                }
                Intent sh = new Intent(Intent.ACTION_SEND);
                sh.setType("text/plain");
                sh.putExtra(Intent.EXTRA_TEXT, lastReport);
                a.startActivity(Intent.createChooser(sh, Ui.t(a, "Share Job Results", "ಉದ್ಯೋಗ ಮಾಹಿತಿ ಶೇರ್ ಮಾಡಿ")));
            }
        }), abp);
        content.addView(actionRow);

        statusTv = new TextView(a);
        statusTv.setText(Ui.t(a, "Select a category and tap Search PwD Jobs.", "ವಿಭಾಗ ಆಯ್ಕೆಮಾಡಿ ಮತ್ತು ಉದ್ಯೋಗ ಹುಡುಕಿ."));
        statusTv.setTextColor(0xFFFFD54F);
        statusTv.setTextSize(14);
        statusTv.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 8));
        statusTv.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(statusTv);

        resultsBox = new LinearLayout(a);
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(resultsBox);

        ScrollView sv = new ScrollView(a);
        sv.setBackgroundColor(Ui.bgColor(a));
        sv.setFitsSystemWindows(true);
        sv.addView(content);

        FrameLayout root = Ui.wrapWithAccessibleNav(a, sv,
                new Runnable() { public void run() { if (onBack != null) onBack.run(); else a.showHome(); } },
                new Runnable() { public void run() { a.showHome(); } });
        a.setContentView(root);
    }

    private void runSearch(final String extraKeyword) {
        if (!LicenseManager.requireProAccess(a)) return;
        final String lang = Ui.lang(a);
        statusTv.setText(Ui.t(a, "Searching PwD jobs in " + lang + "...", lang + " ನಲ್ಲಿ PwD ಉದ್ಯೋಗಗಳನ್ನು ಹುಡುಕುತ್ತಿದೆ..."));
        resultsBox.removeAllViews();

        new Thread("TV_DisabilityJobs") {
            public void run() {
                try {
                    String prompt = "You are a helpful disability job assistant for India. Language: " + lang + ". "
                            + "Search for current / recurring official job portals and openings matching: "
                            + selectedCategory + (extraKeyword.length() > 0 ? (" Keyword: " + extraKeyword) : "") + ". "
                            + "Return a strict JSON object ONLY (no markdown fences) with schema:\n"
                            + "{\"jobs\":[{\"title\":\"...\",\"organization\":\"...\",\"qualification\":\"...\","
                            + "\"last_date\":\"...\",\"salary_location\":\"...\",\"apply_url\":\"https://...\"}]}\n"
                            + "Include 6 to 8 trustworthy official government/private portals or openings (e.g. ssc.gov.in, upsc.gov.in, rrbcdg.gov.in, ibps.in, kpsc.kar.nic.in, swavlambancard.gov.in, enableindia.org, ncs.gov.in). "
                            + "Do NOT invent fake deadlines — if ongoing/check portal, write 'Check official site'.";
                    JSONObject body = new JSONObject()
                            .put("contents", new JSONArray().put(new JSONObject()
                                    .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                            .put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
                    HttpURLConnection c = AiProxy.open(a, "gemini-2.5-flash", 12000, 45000);
                    AiProxy.write(c, body.toString().getBytes("UTF-8"));
                    int code = AiProxy.checkStatus(a, c);
                    if (code != 200) throw new Exception("HTTP " + code);
                    String raw = new String(Tools.bytes(c.getInputStream()), "UTF-8");
                    JSONArray parts = new JSONObject(raw).getJSONArray("candidates")
                            .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < parts.length(); i++) {
                        String tx = parts.getJSONObject(i).optString("text", "");
                        if (tx.length() > 0) sb.append(tx);
                    }
                    final String textOut = sb.toString().trim();
                    ui.post(new Runnable() {
                        public void run() { renderResults(textOut); }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        public void run() {
                            String msg = LicenseManager.mapServerError(a, e.getMessage(), "");
                            if (msg.equals(Ui.t(a, LicenseManager.MSG_INVALID_LICENSE_EN, LicenseManager.MSG_INVALID_LICENSE_KN))
                                    && LicenseManager.hasProAccess(a)) {
                                msg = Ui.t(a, "Could not load jobs right now: " + e.getMessage(),
                                        "ಉದ್ಯೋಗ ಮಾಹಿತಿ ಪಡೆಯಲು ಆಗಲಿಲ್ಲ: " + e.getMessage());
                            }
                            statusTv.setText(msg);
                            Ui.speakAnnouncement(a, msg);
                        }
                    });
                }
            }
        }.start();
    }

    private void renderResults(String textOut) {
        resultsBox.removeAllViews();
        StringBuilder report = new StringBuilder();
        try {
            int start = textOut.indexOf('{');
            int end = textOut.lastIndexOf('}');
            if (start < 0 || end <= start) throw new Exception("no json");
            JSONObject obj = new JSONObject(textOut.substring(start, end + 1));
            JSONArray jobs = obj.getJSONArray("jobs");
            statusTv.setText(Ui.t(a, "Found " + jobs.length() + " job resources (Ad-Free).",
                    jobs.length() + " PwD ಉದ್ಯೋಗ ಮಾಹಿತಿ ಸಿಕ್ಕಿವೆ (Ad-Free)."));

            for (int i = 0; i < jobs.length(); i++) {
                JSONObject j = jobs.getJSONObject(i);
                final String title = j.optString("title", "Job Opportunity");
                final String org = j.optString("organization", "");
                final String qual = j.optString("qualification", "");
                final String lastDate = j.optString("last_date", "Check official site");
                final String salLoc = j.optString("salary_location", "");
                final String applyUrl = j.optString("apply_url", "");

                String cardTxt = (i + 1) + ". " + title
                        + "\n" + Ui.t(a, "Org: ", "ಸಂಸ್ಥೆ: ") + org
                        + "\n" + Ui.t(a, "Qualification: ", "ವಿದ್ಯಾರ್ಹತೆ: ") + qual
                        + "\n" + Ui.t(a, "Last Date: ", "ಕೊನೆಯ ದಿನಾಂಕ: ") + lastDate
                        + "\n" + Ui.t(a, "Salary/Location: ", "ವೇತನ/ಸ್ಥಳ: ") + salLoc
                        + (applyUrl.length() > 0 ? ("\n" + Ui.t(a, "Link: ", "ಲಿಂಕ್: ") + applyUrl) : "");
                report.append(cardTxt).append("\n\n");

                LinearLayout card = new LinearLayout(a);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(Ui.roundStroke(Ui.cardColor(a), 0x664FC3F7, 1, 12, a));
                card.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));

                TextView tv = new TextView(a);
                tv.setText(cardTxt);
                tv.setTextColor(Ui.textColor(a));
                tv.setTextSize(14.5f);
                tv.setLineSpacing(Ui.dp(a, 3), 1.04f);
                tv.setTextIsSelectable(true);
                card.addView(tv);

                if (applyUrl.startsWith("http")) {
                    Button openBtn = Ui.styledButton(a,
                            "🌐 " + Ui.t(a, "Open Official Apply Link", "ಅಧಿಕೃತ ಅರ್ಜಿ ಲಿಂಕ್ ತೆರೆಯಿರಿ"),
                            0xFF1565C0, Color.WHITE, new Runnable() {
                                public void run() {
                                    try {
                                        a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(applyUrl)));
                                    } catch (Throwable ex) {
                                        Ui.toast(a, Ui.t(a, "Cannot open link", "ಲಿಂಕ್ ತೆರೆಯಲು ಆಗಲಿಲ್ಲ"));
                                    }
                                }
                            });
                    openBtn.setMinimumHeight(Ui.dp(a, 48));
                    card.addView(openBtn);
                }

                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cp.bottomMargin = Ui.dp(a, 10);
                resultsBox.addView(card, cp);
            }
            lastReport = report.toString().trim();
            Ui.speakAnnouncement(a, Ui.t(a,
                    "Found " + jobs.length() + " disability-friendly job listings.",
                    jobs.length() + " ವಿಶೇಷ ಚೇತನರ ಉದ್ಯೋಗ ಮಾಹಿತಿ ಸಿಕ್ಕಿವೆ."));
        } catch (Throwable ignored) {
            lastReport = textOut;
            statusTv.setText(Ui.t(a, "Job search results (Ad-Free):", "ಉದ್ಯೋಗ ಹುಡುಕಾಟ ಫಲಿತಾಂಶಗಳು:"));
            TextView tv = new TextView(a);
            tv.setText(textOut);
            tv.setTextColor(Ui.textColor(a));
            tv.setTextSize(15);
            tv.setTextIsSelectable(true);
            resultsBox.addView(tv);
        }
    }
}
