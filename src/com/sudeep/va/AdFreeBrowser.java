package com.sudeep.va;

import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.ByteArrayInputStream;
import java.util.*;

/**
 * Built-in Ad-Free News & Article Browser for Tech Vision Knowledge Hub:
 * - Host-level ad & tracker blocker via WebViewClient.shouldInterceptRequest()
 * - Cosmetic CSS/JS ad-element hiding on page load
 * - "Reader" button extracts clean article text straight into OcrView (paragraph swipe + TTS + Save TXT/Audio)
 * - Close button strictly at Bottom Right (Gravity.BOTTOM | Gravity.END)
 */
class AdFreeBrowser {
    private static final String[] AD_DOMAINS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.",
            "googletagmanager.com", "googletagservices.com", "google-analytics.com",
            "taboola.com", "outbrain.com", "mgid.com", "criteo.com", "criteo.net",
            "pubmatic.com", "rubiconproject.com", "adnxs.com", "openx.net",
            "casalemedia.com", "advertising.com", "admob.com", "moatads.com",
            "scorecardresearch.com", "chartbeat.com", "quantserve.com", "zedo.com",
            "popads.net", "popcash.net", "propellerads.com", "media.net",
            "revcontent.com", "adsafeprotected.com", "branch.io", "app-measurement.com",
            "amazon-adsystem.com", "facebook.net/en_US/fbevents", "connect.facebook.net",
            "ads.youtube.com", "pagead2.", "analytics.", "telemetry.", "adserver."
    };

    private static final String HIDE_ADS_JS =
            "(function(){try{"
                    + "var s=document.createElement('style');"
                    + "s.innerHTML='iframe[src*=\"ads\"],iframe[src*=\"doubleclick\"],ins.adsbygoogle,.adsbygoogle,"
                    + "[id*=\"google_ads\"],[class*=\"ad-banner\"],[class*=\"ad-container\"],[class*=\"ad-slot\"],"
                    + "[class*=\"adbox\"],[class*=\"sponsored\"],[class*=\"taboola\"],[class*=\"outbrain\"],"
                    + "[id*=\"taboola\"],[id*=\"outbrain\"],.popup-ad,.sticky-ad,.interstitial,[aria-label=\"advertisement\"]"
                    + "{display:none!important;visibility:hidden!important;height:0!important;max-height:0!important;}';"
                    + "document.head&&document.head.appendChild(s);"
                    + "}catch(e){}})();";

    private static final String EXTRACT_TEXT_JS =
            "(function(){try{"
                    + "var clone=document.body.cloneNode(true);"
                    + "var bad=clone.querySelectorAll('script,style,noscript,iframe,nav,footer,header,aside,.adsbygoogle,.taboola,.outbrain');"
                    + "for(var i=0;i<bad.length;i++)bad[i].remove();"
                    + "return (document.title||'') + '\\n\\n' + (clone.innerText||'').replace(/\\n{3,}/g,'\\n\\n').trim();"
                    + "}catch(e){return '';}})();";

    private static boolean isAdUrl(String url) {
        if (url == null) return false;
        String low = url.toLowerCase(Locale.US);
        for (String d : AD_DOMAINS) {
            if (low.contains(d)) return true;
        }
        return low.contains("/ads/") || low.contains("ad_banner") || low.contains("popunder");
    }

    static void open(final Main a, final Tools tools, final String title, final String url, final Runnable onClose) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1220);
        root.setFitsSystemWindows(true);

        // Top Bar
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF121E33);
        top.setPadding(Ui.dp(a, 12), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));

        TextView head = new TextView(a);
        head.setText("🛡 " + (title == null ? "Ad-Free Reader" : title));
        head.setTextColor(0xFF4FC3F7);
        head.setTextSize(15);
        head.setTypeface(null, Typeface.BOLD);
        head.setSingleLine(true);
        top.addView(head, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView blockedBadge = new TextView(a);
        blockedBadge.setText("0 ads blocked");
        blockedBadge.setTextColor(0xFF81C784);
        blockedBadge.setTextSize(11);
        blockedBadge.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        top.addView(blockedBadge);
        root.addView(top);

        final ProgressBar pb = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        root.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 4)));

        final WebView wv = new WebView(a);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setAllowFileAccess(false);
        ws.setMediaPlaybackRequiresUserGesture(false);

        final int[] blockedCount = {0};
        wv.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int newProgress) {
                pb.setProgress(newProgress);
                pb.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }
        });
        wv.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                String reqUrl = req != null && req.getUrl() != null ? req.getUrl().toString() : "";
                if (isAdUrl(reqUrl)) {
                    blockedCount[0]++;
                    final int n = blockedCount[0];
                    a.runOnUiThread(new Runnable() {
                        public void run() { blockedBadge.setText(n + " ads blocked"); }
                    });
                    return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, req);
            }
            @Override public void onPageFinished(WebView view, String loadedUrl) {
                view.evaluateJavascript(HIDE_ADS_JS, null);
                view.postDelayed(new Runnable() {
                    public void run() { try { view.evaluateJavascript(HIDE_ADS_JS, null); } catch (Throwable ignored) { } }
                }, 1200);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u == null) return false;
                String scheme = u.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    if (isAdUrl(u.toString())) return true;
                    return false;
                }
                return true;
            }
        });

        root.addView(wv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Bar: Back, Reader Mode (opens OcrView Swipe Reader!), Refresh, Close (Bottom Right!)
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF121E33);
        bar.setPadding(Ui.dp(a, 8), Ui.dp(a, 7), Ui.dp(a, 10), Ui.dp(a, 9));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMargins(Ui.dp(a, 2), 0, Ui.dp(a, 2), 0);

        bar.addView(Ui.styledButton(a, "◀ " + Ui.t(a, "Back", "ಹಿಂದೆ"), 0xFF263238, Color.WHITE, new Runnable() {
            public void run() { if (wv.canGoBack()) wv.goBack(); }
        }), bp);

        bar.addView(Ui.styledButton(a, "📖 " + Ui.t(a, "Swipe Read", "ರೀಡರ್"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() {
                wv.evaluateJavascript(EXTRACT_TEXT_JS, new ValueCallback<String>() {
                    public void onReceiveValue(String val) {
                        String text = unquoteJs(val);
                        if (text.length() < 40) {
                            Ui.shortToast(a, Ui.t(a, "Page still loading...", "ಪೇಜ್ ಇನ್ನೂ ಲೋಡ್ ಆಗುತ್ತಿದೆ..."));
                            return;
                        }
                        try { wv.destroy(); } catch (Throwable ignored) { }
                        new OcrView(a, tools, title == null ? "News Reader" : title, text);
                    }
                });
            }
        }), bp);

        bar.addView(Ui.styledButton(a, "↻", 0xFF37474F, Color.WHITE, new Runnable() {
            public void run() { wv.reload(); }
        }), bp);

        Button close = Ui.closeButton(a, "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Browser", "ಬ್ರೌಸರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        try { wv.stopLoading(); wv.destroy(); } catch (Throwable ignored) { }
                        if (onClose != null) onClose.run();
                        else a.showHome();
                    }
                });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.leftMargin = Ui.dp(a, 6);
        bar.addView(close, cp);
        root.addView(bar);

        a.setContentView(root);
        wv.loadUrl(url);
    }

    private static String unquoteJs(String s) {
        if (s == null || "null".equals(s)) return "";
        try {
            return new org.json.JSONArray("[" + s + "]").getString(0).trim();
        } catch (Throwable e) {
            return s.replace("\\n", "\n").replace("\\\"", "\"").replaceAll("^\"|\"$", "").trim();
        }
    }
}
