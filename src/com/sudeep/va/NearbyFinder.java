package com.sudeep.va;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.*;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/**
 * Nearby Location Finder with Category Filter & Proximity TTS Alerts (Tech Vision v37.0):
 * - Merges bus stop proximity alerts from ci/android-apk-build (5503e0c424)
 * - 4-category Dropdown (Spinner):
 *     0: All Locations (ಎಲ್ಲಾ ಸ್ಥಳಗಳು)
 *     1: Bus Stops (ಬಸ್ ನಿಲ್ದಾಣಗಳು)
 *     2: Malls & Shopping (ಮಾಲ್ & ಶಾಪಿಂಗ್)
 *     3: Public Buildings (ಸಾರ್ವಜನಿಕ ಕಟ್ಟಡಗಳು)
 * - Proximity Warning Sound (ToneGenerator.TONE_PROP_BEEP2) + TTS distance announcements
 *   at 500m, 200m, 100m, 50m, and 2m for Bus Stops AND selected category!
 * - Preserves GPS+Network 5m accuracy target, Geocoder address, Overpass 3km search,
 *   Haversine sorting, deduplication, Refresh, Copy All, Share, Save TXT, Maps tap, Bottom-Right Close.
 */
class NearbyFinder {
    static final int REQ_LOC = 1001;
    private static final double TARGET_ACC = 5.0;
    private static final long MAX_WAIT = 60000L;
    private static final int RADIUS = 3000;

    private static final int MODE_ALL = 0;
    private static final int MODE_BUS = 1;
    private static final int MODE_SHOPPING = 2;
    private static final int MODE_PUBLIC = 3;
    private static final int[] THRESHOLDS = {500, 200, 100, 50, 2};

    static class Place {
        final String id;
        final String name;
        final double lat;
        final double lon;
        double distance;
        final String category;
        final String address;
        final boolean isBusStop;
        final boolean isShopping;
        final boolean isPublic;
        double lastDistance = Double.NaN;
        final Set<Integer> announced = new HashSet<Integer>();

        Place(String id, String name, double lat, double lon, double distance,
              String category, String address, boolean isBusStop, boolean isShopping, boolean isPublic) {
            this.id = id;
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.distance = distance;
            this.category = category;
            this.address = address;
            this.isBusStop = isBusStop;
            this.isShopping = isShopping;
            this.isPublic = isPublic;
        }
    }

    private final Main a;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager lm;
    private ToneGenerator tone;
    private LocationListener locationListener;
    private Runnable timeoutTask;

    private final List<Place> allPlaces = new ArrayList<Place>();
    private final List<Place> visiblePlaces = new ArrayList<Place>();
    private final Map<String, Place> alertState = new HashMap<String, Place>();
    private boolean hasLat;
    private double currentLat, currentLon;
    private String currentAddress = "Address not available";
    private float accuracy = 0f;
    private boolean busy, searching, pendingSearch, bestStale;
    private Location bestLoc;
    private boolean hasLastSearch;
    private double lastSearchLat, lastSearchLon;

    private int selectedMode = MODE_ALL;
    private boolean proximityMonitoring, pendingAlertStart, initializingSpinner = true;
    private long lastListUpdateAt;
    private int searchToken;

    private TextView statusText;
    private ArrayAdapter<String> adapter;
    private Spinner modeSpinner;
    private Button alertButton;
    private EditText navEdit;
    private boolean active;
    static final int REQ_VOICE_NAV = 1009;

    // Lazy constructor — never call Context methods before open()
    NearbyFinder(Main main) {
        this.a = main;
    }

    void open() {
        active = true;
        initializingSpinner = true;
        if (lm == null) {
            try { lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE); } catch (Throwable ignored) { }
        }
        if (tone == null) {
            try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90); } catch (Throwable ignored) { }
        }

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 6));

        TextView title = new TextView(a);
        title.setText(Ui.t(a, "Nearby Location Finder", "ನಿಯರ್‌ಬೈ ಲೊಕೇಶನ್ ಫೈಂಡರ್"));
        title.setTextSize(22);
        title.setTextColor(0xFF4FC3F7);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 6));
        content.addView(title);

        statusText = new TextView(a);
        statusText.setText(Ui.t(a, "Press Refresh to get your current location.", "ನಿಮ್ಮ ಸ್ಥಳ ಪಡೆಯಲು Refresh ಒತ್ತಿ."));
        statusText.setTextSize(14);
        statusText.setTextColor(0xFFCFD8DC);
        statusText.setPadding(Ui.dp(a, 4), Ui.dp(a, 2), Ui.dp(a, 4), Ui.dp(a, 6));
        content.addView(statusText);

        // Google Maps Search & Voice Turn-by-Turn Navigation Guide
        LinearLayout navRow = new LinearLayout(a);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.setPadding(0, 0, 0, Ui.dp(a, 6));

        navEdit = new EditText(a);
        navEdit.setSingleLine(true);
        navEdit.setHint(Ui.t(a, "Where to go? (Search place)", "ಎಲ್ಲಿಗೆ ಹೋಗಬೇಕು? (ಸ್ಥಳ ಹುಡುಕಿ)"));
        navEdit.setHintTextColor(0xFF90A4AE);
        navEdit.setTextColor(Color.WHITE);
        navEdit.setTextSize(14);
        navEdit.setBackground(Ui.roundStroke(0xFF1A2636, 0xFF4FC3F7, 1, 8, a));
        navEdit.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
        navEdit.setContentDescription(Ui.t(a, "Type destination for Google Maps navigation", "Google Maps ನ್ಯಾವಿಗೇಶನ್‌ಗಾಗಿ ಸ್ಥಳ ಟೈಪ್ ಮಾಡಿ"));
        navRow.addView(navEdit, new LinearLayout.LayoutParams(0, Ui.dp(a, 44), 1f));

        Button voiceNavBtn = Ui.styledButton(a, "🎤", 0xFF00838F, Color.WHITE, new Runnable() {
            public void run() { startVoiceNavSearch(); }
        });
        voiceNavBtn.setTextSize(16);
        voiceNavBtn.setContentDescription(Ui.t(a, "Voice search destination", "ಧ್ವನಿಯ ಮೂಲಕ ಸ್ಥಳ ಹುಡುಕಿ"));
        LinearLayout.LayoutParams vnp = new LinearLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 44));
        vnp.leftMargin = Ui.dp(a, 4);
        navRow.addView(voiceNavBtn, vnp);

        Button goMapsBtn = Ui.styledButton(a, "🧭 " + Ui.t(a, "Go", "ನಡೆ"), 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { launchGoogleMapsNavigation(navEdit.getText().toString().trim()); }
        });
        goMapsBtn.setTextSize(13);
        goMapsBtn.setContentDescription(Ui.t(a, "Start Google Maps voice navigation", "Google Maps ವಾಯ್ಸ್ ನ್ಯಾವಿಗೇಶನ್ ಪ್ರಾರಂಭಿಸಿ"));
        LinearLayout.LayoutParams gmp = new LinearLayout.LayoutParams(Ui.dp(a, 78), Ui.dp(a, 44));
        gmp.leftMargin = Ui.dp(a, 4);
        navRow.addView(goMapsBtn, gmp);
        content.addView(navRow);

        // 4-Category Dropdown (Spinner)
        LinearLayout modeRow = new LinearLayout(a);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView modeLabel = new TextView(a);
        modeLabel.setText(Ui.t(a, "Category: ", "ವಿಭಾಗ: "));
        modeLabel.setTextColor(Color.WHITE);
        modeLabel.setTextSize(14);
        modeRow.addView(modeLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 46)));

        modeSpinner = new Spinner(a);
        String[] modeItems = {
                Ui.t(a, "All Locations", "ಎಲ್ಲಾ ಸ್ಥಳಗಳು (All Locations)"),
                Ui.t(a, "Bus Stops", "ಬಸ್ ನಿಲ್ದಾಣಗಳು (Bus Stops)"),
                Ui.t(a, "Malls & Shopping", "ಮಾಲ್ & ಶಾಪಿಂಗ್ (Malls & Shopping)"),
                Ui.t(a, "Public Buildings", "ಸಾರ್ವಜನಿಕ ಕಟ್ಟಡಗಳು (Public Buildings)")
        };
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item, modeItems) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(Color.WHITE);
                    ((TextView) v).setTextSize(14);
                }
                return v;
            }
        };
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);
        modeSpinner.setSelection(selectedMode);
        modeSpinner.setBackground(Ui.roundStroke(0xFF1E3A5F, 0xFF4FC3F7, 1, 8, a));
        modeSpinner.setContentDescription(Ui.t(a, "Filter nearby places category", "ಹತ್ತಿರದ ಸ್ಥಳಗಳ ವಿಭಾಗ ಆಯ್ಕೆಮಾಡಿ"));
        modeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (initializingSpinner) {
                    initializingSpinner = false;
                    return;
                }
                selectedMode = position;
                applyFilterAndSort();
                updateList();
                updateAlertButton();
                String catName = modeTitle(selectedMode);
                speakSound("alert");
                if (!visiblePlaces.isEmpty()) {
                    Place top = visiblePlaces.get(0);
                    String msg = Ui.t(a,
                            catName + ": " + visiblePlaces.size() + " found. Nearest is " + top.name + ", " + formatDistance(top.distance),
                            catName + ": " + visiblePlaces.size() + " ಸಿಕ್ಕಿವೆ. ಹತ್ತಿರದ ಸ್ಥಳ " + top.name + ", " + formatDistance(top.distance));
                    showStatus(msg);
                    Ui.speakAnnouncement(a, msg);
                } else {
                    String msg = Ui.t(a,
                            "Selected " + catName + ". Tap Refresh or Start Proximity Alerts.",
                            catName + " ಆಯ್ಕೆಮಾಡಲಾಗಿದೆ. Refresh ಅಥವಾ ದೂರದ ಎಚ್ಚರಿಕೆ ಒತ್ತಿ.");
                    showStatus(msg);
                    Ui.speakAnnouncement(a, msg);
                }
                if (hasLat && !searching) {
                    checkProximityAlerts();
                }
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        modeRow.addView(modeSpinner, new LinearLayout.LayoutParams(0, Ui.dp(a, 46), 1f));
        content.addView(modeRow);

        // Proximity Alerts Toggle (500m, 200m, 100m, 50m, 2m warning tone + TTS)
        alertButton = Ui.styledButton(a,
                Ui.t(a, "▶ Start Proximity Alerts (500m–2m)", "▶ ದೂರದ ಎಚ್ಚರಿಕೆ ಪ್ರಾರಂಭಿಸಿ (500m–2m)"),
                0xFF8E24AA, Color.WHITE, new Runnable() {
                    public void run() {
                        if (proximityMonitoring) stopProximityMonitoring(true);
                        else startProximityMonitoring();
                    }
                });
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 46));
        abp.topMargin = Ui.dp(a, 6);
        abp.bottomMargin = Ui.dp(a, 6);
        content.addView(alertButton, abp);
        updateAlertButton();

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMargins(Ui.dp(a, 3), 0, Ui.dp(a, 3), Ui.dp(a, 6));

        LinearLayout row1 = new LinearLayout(a);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.addView(Ui.styledButton(a, "🔄 Refresh", 0xFF1565C0, Color.WHITE, new Runnable() {
            public void run() { refresh(); }
        }), bp);
        row1.addView(Ui.styledButton(a, "📋 Copy All", 0xFF2E7D32, Color.WHITE, new Runnable() {
            public void run() { copyAll(); }
        }), bp);
        content.addView(row1);

        LinearLayout row2 = new LinearLayout(a);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.addView(Ui.styledButton(a, "↗ Share", 0xFFEF6C00, Color.WHITE, new Runnable() {
            public void run() { shareAll(); }
        }), bp);
        row2.addView(Ui.styledButton(a, "💾 Save TXT", 0xFF6A1B9A, Color.WHITE, new Runnable() {
            public void run() { saveTxt(); }
        }), bp);
        content.addView(row2);

        ListView placeList = new ListView(a);
        placeList.setBackground(Ui.roundStroke(0xFF1A222B, 0x33FFFFFF, 1, 10, a));
        adapter = new ArrayAdapter<String>(a, android.R.layout.simple_list_item_1) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextColor(Color.WHITE);
                    tv.setTextSize(15);
                }
                return v;
            }
        };
        placeList.setAdapter(adapter);
        placeList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 6) {
                    int index = (position - 6) / 3;
                    if (index >= 0 && index < visiblePlaces.size()) {
                        openPlace(visiblePlaces.get(index));
                    }
                } else if (position == 1 && hasLat) {
                    openMapsUri(currentLat, currentLon);
                }
            }
        });
        content.addView(placeList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout root = Ui.wrapWithAccessibleNav(a, content,
                new Runnable() {
                    public void run() {
                        close();
                        a.goBackFromSubScreen();
                    }
                },
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        a.setContentView(root);
        refresh();
    }

    private String modeTitle(int mode) {
        if (mode == MODE_BUS) return Ui.t(a, "Bus Stops", "ಬಸ್ ನಿಲ್ದಾಣಗಳು");
        if (mode == MODE_SHOPPING) return Ui.t(a, "Malls & Shopping", "ಮಾಲ್ & ಶಾಪಿಂಗ್");
        if (mode == MODE_PUBLIC) return Ui.t(a, "Public Buildings", "ಸಾರ್ವಜನಿಕ ಕಟ್ಟಡಗಳು");
        return Ui.t(a, "All Locations", "ಎಲ್ಲಾ ಸ್ಥಳಗಳು");
    }

    void onPermissionResult(int requestCode) {
        if (!active || requestCode != REQ_LOC) return;
        if (hasPermission()) {
            if (pendingAlertStart) {
                pendingAlertStart = false;
                startProximityMonitoring();
            } else {
                startGPS();
            }
        } else {
            pendingAlertStart = false;
            showStatus(Ui.t(a, "Location permission denied. Allow location permission in App Settings.",
                    "ಲೊಕೇಶನ್ ಅನುಮತಿ ನಿರಾಕರಿಸಲಾಗಿದೆ. ಸೆಟ್ಟಿಂಗ್ಸ್‌ನಲ್ಲಿ ಅನುಮತಿ ನೀಡಿ."));
            Toast.makeText(a, Ui.t(a, "Location permission is required", "ಲೊಕೇಶನ್ ಅನುಮತಿ ಅಗತ್ಯವಿದೆ"), Toast.LENGTH_LONG).show();
        }
    }

    void close() {
        active = false;
        proximityMonitoring = false;
        pendingAlertStart = false;
        searchToken++;
        cancelTimeout();
        stopGPS();
        if (tone != null) {
            try { tone.release(); } catch (Throwable ignored) { }
            tone = null;
        }
    }

    private void speakSound(String kind) {
        try {
            if (tone == null) return;
            if ("location".equals(kind)) {
                tone.startTone(ToneGenerator.TONE_PROP_ACK, 180);
            } else if ("found".equals(kind)) {
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250);
            } else if ("alert".equals(kind)) {
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 380);
            } else {
                tone.startTone(ToneGenerator.TONE_PROP_NACK, 180);
            }
        } catch (Throwable ignored) { }
    }

    private void showStatus(final String message) {
        handler.post(new Runnable() {
            public void run() {
                if (active && statusText != null) statusText.setText(message);
            }
        });
    }

    private static double distance(double lat1, double lon1, double lat2, double lon2) {
        double R = 6371000.0;
        double rad = Math.PI / 180.0;
        double dLat = (lat2 - lat1) * rad;
        double dLon = (lon2 - lon1) * rad;
        double x = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(lat1 * rad) * Math.cos(lat2 * rad)
                * Math.sin(dLon / 2.0) * Math.sin(dLon / 2.0);
        return R * 2.0 * Math.atan2(Math.sqrt(x), Math.sqrt(Math.max(0.0, 1.0 - x)));
    }

    private static String formatDistance(double m) {
        if (m < 1000.0) {
            return String.format(Locale.US, "%.0f metres", m);
        }
        return String.format(Locale.US, "%.2f km", m / 1000.0);
    }

    private static boolean isBusStopTags(JSONObject tags) {
        String highway = tags.optString("highway", "");
        String amenity = tags.optString("amenity", "");
        String pt = tags.optString("public_transport", "");
        String bus = tags.optString("bus", "");
        return "bus_stop".equals(highway) || "bus_station".equals(amenity)
                || ("platform".equals(pt) && "yes".equals(bus));
    }

    private static boolean isShoppingTags(JSONObject tags) {
        String shop = tags.optString("shop", "");
        String leisure = tags.optString("leisure", "");
        String landuse = tags.optString("landuse", "");
        String amenity = tags.optString("amenity", "");
        String building = tags.optString("building", "");
        return shop.length() > 0 || "mall".equals(leisure) || "retail".equals(landuse)
                || "marketplace".equals(amenity) || "retail".equals(building) || "commercial".equals(building);
    }

    private static boolean isPublicTags(JSONObject tags) {
        String amenity = tags.optString("amenity", "");
        String office = tags.optString("office", "");
        String building = tags.optString("building", "");
        if ("government".equals(office) || "public".equals(building) || "civic".equals(building)
                || "hospital".equals(building) || "school".equals(building) || "university".equals(building)) {
            return true;
        }
        return "hospital".equals(amenity) || "clinic".equals(amenity) || "pharmacy".equals(amenity)
                || "police".equals(amenity) || "school".equals(amenity) || "college".equals(amenity)
                || "university".equals(amenity) || "post_office".equals(amenity) || "bank".equals(amenity)
                || "atm".equals(amenity) || "townhall".equals(amenity) || "courthouse".equals(amenity)
                || "library".equals(amenity) || "community_centre".equals(amenity) || "fire_station".equals(amenity)
                || "place_of_worship".equals(amenity);
    }

    private static String category(JSONObject tags) {
        if ("bus_stop".equals(tags.optString("highway", ""))
                || ("platform".equals(tags.optString("public_transport", "")) && "yes".equals(tags.optString("bus", "")))) {
            return "Bus Stop";
        }
        String v = tags.optString("shop", "");
        if (v.length() > 0) return "Shop - " + v;

        v = tags.optString("amenity", "");
        if ("bank".equals(v)) return "Bank";
        if ("atm".equals(v)) return "ATM";
        if ("hospital".equals(v)) return "Hospital";
        if ("clinic".equals(v)) return "Clinic";
        if ("pharmacy".equals(v)) return "Medical Shop";
        if ("police".equals(v)) return "Police Station";
        if ("bus_station".equals(v)) return "Bus Station";
        if ("restaurant".equals(v)) return "Restaurant";
        if ("cafe".equals(v)) return "Cafe";
        if ("school".equals(v)) return "School";
        if ("college".equals(v)) return "College";
        if ("university".equals(v)) return "University";
        if ("post_office".equals(v)) return "Post Office";
        if ("fuel".equals(v)) return "Petrol Bunk";
        if ("townhall".equals(v)) return "Town Hall / Govt";
        if ("courthouse".equals(v)) return "Courthouse";
        if ("library".equals(v)) return "Library";
        if ("community_centre".equals(v)) return "Community Centre";
        if ("fire_station".equals(v)) return "Fire Station";
        if ("place_of_worship".equals(v)) return "Place of Worship";
        if ("marketplace".equals(v)) return "Market";
        if (v.length() > 0) return v;

        v = tags.optString("office", "");
        if ("government".equals(v)) return "Government Office";

        v = tags.optString("leisure", "");
        if ("mall".equals(v)) return "Mall";
        if (v.length() > 0) return v;

        v = tags.optString("landuse", "");
        if (v.length() > 0) return v;

        return "Nearby Place";
    }

    private static String addressFromTags(JSONObject tags) {
        String full = tags.optString("addr:full", "");
        if (full.length() > 0) return full;

        String[] keys = {"addr:housenumber", "addr:street", "addr:suburb", "addr:city", "addr:postcode"};
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            String val = tags.optString(key, "");
            if (val.length() > 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(val);
            }
        }
        return sb.length() > 0 ? sb.toString() : "Address not available";
    }

    private boolean matchesSelectedMode(Place p) {
        if (selectedMode == MODE_BUS) return p.isBusStop;
        if (selectedMode == MODE_SHOPPING) return p.isShopping;
        if (selectedMode == MODE_PUBLIC) return p.isPublic;
        return true;
    }

    private void applyFilterAndSort() {
        visiblePlaces.clear();
        for (Place p : allPlaces) {
            if (hasLat) p.distance = distance(currentLat, currentLon, p.lat, p.lon);
            if (matchesSelectedMode(p)) visiblePlaces.add(p);
        }
        Collections.sort(visiblePlaces, new Comparator<Place>() {
            public int compare(Place p1, Place p2) {
                return Double.compare(p1.distance, p2.distance);
            }
        });
    }

    private void updateList() {
        handler.post(new Runnable() {
            public void run() {
                if (!active || adapter == null) return;
                adapter.clear();
                if (!hasLat) {
                    adapter.add("Waiting for location... (go outdoors for GPS)");
                    adapter.notifyDataSetChanged();
                    return;
                }
                adapter.add("CURRENT LOCATION");
                adapter.add(currentAddress);
                adapter.add(String.format(Locale.US, "Latitude: %.6f | Longitude: %.6f", currentLat, currentLon));
                adapter.add("GPS accuracy: " + String.format(Locale.US, "%.0f metres", accuracy));
                adapter.add(" ");
                adapter.add(modeTitle(selectedMode).toUpperCase(Locale.US) + ": " + visiblePlaces.size());
                if (visiblePlaces.isEmpty()) {
                    adapter.add("No matching places within 3 km.");
                } else {
                    for (int i = 0; i < visiblePlaces.size(); i++) {
                        Place p = visiblePlaces.get(i);
                        adapter.add((i + 1) + ". " + p.name + " | " + formatDistance(p.distance));
                        adapter.add("   " + p.category);
                        adapter.add("   " + p.address);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });
    }

    private void applyLocation(Location loc) {
        hasLat = true;
        currentLat = loc.getLatitude();
        currentLon = loc.getLongitude();
        accuracy = loc.hasAccuracy() ? loc.getAccuracy() : 0f;
        applyFilterAndSort();
        if (!proximityMonitoring || System.currentTimeMillis() - lastListUpdateAt >= 2500L) {
            lastListUpdateAt = System.currentTimeMillis();
            updateList();
        }
    }

    private String getAddress(double lat, double lon) {
        try {
            Geocoder geocoder = new Geocoder(a);
            List<Address> list = geocoder.getFromLocation(lat, lon, 1);
            if (list != null && !list.isEmpty()) {
                String line = list.get(0).getAddressLine(0);
                if (line != null && line.length() > 0) return line;
            }
        } catch (Throwable ignored) { }
        return "Address not available";
    }

    private void runSearch() {
        if (!hasLat || !active) return;
        if (searching) {
            pendingSearch = true;
            return;
        }
        searching = true;
        searchNearby(currentLat, currentLon);
    }

    private void searchNearby(final double lat, final double lon) {
        final int token = ++searchToken;
        showStatus(Ui.t(a, "Searching nearby locations, bus stops, malls & public buildings...",
                "ಹತ್ತಿರದ ಸ್ಥಳಗಳು, ಬಸ್ ನಿಲ್ದಾಣ, ಮಾಲ್ ಮತ್ತು ಸಾರ್ವಜನಿಕ ಕಟ್ಟಡಗಳನ್ನು ಹುಡುಕುತ್ತಿದೆ..."));
        hasLastSearch = true;
        lastSearchLat = lat;
        lastSearchLon = lon;

        new Thread("TV_NearbySearch") {
            public void run() {
                List<Place> found = new ArrayList<Place>();
                boolean success = false;
                String err = "";
                HttpURLConnection con = null;
                BufferedReader reader = null;
                try {
                    String q = "[out:json][timeout:25];("
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[highway=bus_stop];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[public_transport=platform][bus=yes];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[shop];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon
                            + ")[amenity~\"bank|atm|hospital|clinic|pharmacy|police|bus_station|restaurant|cafe|school|college|university|post_office|fuel|townhall|courthouse|library|community_centre|fire_station|place_of_worship|marketplace\"];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[office=government];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[leisure=mall];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[landuse=retail];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[building~\"public|civic|retail|commercial\"];"
                            + ");out center tags;";
                    String encoded = URLEncoder.encode(q, "UTF-8");
                    URL url = new URL("https://overpass-api.de/api/interpreter?data=" + encoded);
                    con = (HttpURLConnection) url.openConnection();
                    con.setConnectTimeout(15000);
                    con.setReadTimeout(35000);
                    con.setRequestProperty("User-Agent", "TechVision-NearbyFinder/2.0");
                    con.setRequestMethod("GET");

                    reader = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
                    StringBuilder builder = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        builder.append(line);
                    }

                    JSONObject json = new JSONObject(builder.toString());
                    JSONArray elements = json.getJSONArray("elements");
                    Set<String> seen = new HashSet<String>();
                    for (int i = 0; i < elements.length(); i++) {
                        JSONObject obj = elements.getJSONObject(i);
                        JSONObject tags = obj.optJSONObject("tags");
                        if (tags == null) continue;
                        boolean bus = isBusStopTags(tags);
                        boolean shop = isShoppingTags(tags);
                        boolean pub = isPublicTags(tags);
                        String name = tags.optString("name", "").trim();
                        if (name.length() == 0) name = tags.optString("local_name", "").trim();
                        if (name.length() == 0 && bus) {
                            name = tags.optString("ref", "").trim();
                            if (name.length() == 0) name = "Unnamed bus stop";
                        }
                        if (name.length() == 0) continue;

                        double plat = obj.optDouble("lat", -999);
                        double plon = obj.optDouble("lon", -999);
                        JSONObject center = obj.optJSONObject("center");
                        if ((plat == -999 || plon == -999) && center != null) {
                            plat = center.optDouble("lat", -999);
                            plon = center.optDouble("lon", -999);
                        }
                        if (plat == -999 || plon == -999) continue;

                        String key = name.toLowerCase(Locale.US) + "_"
                                + String.format(Locale.US, "%.4f_%.4f", plat, plon);
                        if (seen.add(key)) {
                            found.add(new Place(
                                    key, name, plat, plon,
                                    distance(lat, lon, plat, plon),
                                    category(tags),
                                    addressFromTags(tags),
                                    bus, shop, pub));
                        }
                    }
                    success = true;
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                } finally {
                    if (reader != null) try { reader.close(); } catch (IOException ignored) { }
                    if (con != null) con.disconnect();
                }

                final boolean ok = success;
                final String finalErr = err;
                final List<Place> finalFound = found;
                handler.post(new Runnable() {
                    public void run() {
                        if (token != searchToken) return;
                        searching = false;
                        if (!active) return;
                        if (ok) {
                            List<Place> refreshed = new ArrayList<Place>();
                            for (Place cand : finalFound) {
                                Place existing = alertState.get(cand.id);
                                if (existing == null) {
                                    existing = cand;
                                    alertState.put(cand.id, existing);
                                }
                                refreshed.add(existing);
                            }
                            allPlaces.clear();
                            allPlaces.addAll(refreshed);
                            applyFilterAndSort();
                            updateList();
                            showStatus(String.format(Locale.US, "Found %d places (%s: %d).",
                                    allPlaces.size(), modeTitle(selectedMode), visiblePlaces.size()));
                            speakSound(visiblePlaces.size() > 0 ? "found" : "error");
                            if (proximityMonitoring) checkProximityAlerts();
                        } else {
                            showStatus("Nearby search failed: " + finalErr);
                            speakSound("error");
                        }
                        if (pendingSearch) {
                            pendingSearch = false;
                            runSearch();
                        }
                    }
                });
            }
        }.start();
    }

    /** Fires warning tone + TTS distance announcement at 500m, 200m, 100m, 50m, and 2m. */
    private void checkProximityAlerts() {
        if (!proximityMonitoring || visiblePlaces.isEmpty() || accuracy <= 0f || accuracy > 50f) return;
        Place nearest = visiblePlaces.get(0);
        double d = nearest.distance;
        int reached = 0;
        if (Double.isNaN(nearest.lastDistance)) {
            if (d <= 500.0) {
                reached = d <= 2.0 ? 2 : d <= 50.0 ? 50 : d <= 100.0 ? 100 : d <= 200.0 ? 200 : 500;
                for (int th : THRESHOLDS) if (th >= reached) nearest.announced.add(th);
            }
        } else if (d < nearest.lastDistance) {
            for (int th : THRESHOLDS) {
                if (nearest.lastDistance > th && d <= th && !nearest.announced.contains(th)) {
                    reached = th;
                }
            }
            if (reached > 0) {
                for (int th : THRESHOLDS) {
                    if (th >= reached && nearest.lastDistance > th && d <= reached) {
                        nearest.announced.add(th);
                    }
                }
            }
        }
        nearest.lastDistance = d;
        if (reached > 0) announceProximity(nearest, reached);
    }

    private void announceProximity(Place p, int threshold) {
        String displayName = "Unnamed bus stop".equals(p.name)
                ? Ui.t(a, "unnamed bus stop", "ಹೆಸರಿಲ್ಲದ ಬಸ್ ನಿಲ್ದಾಣ") : p.name;
        final String message;
        if (threshold <= 2) {
            message = Ui.t(a,
                    "Arriving at next stop: " + displayName + ", about 2 metres away (GPS ±" + Math.round(accuracy) + " m).",
                    "ಮುಂದಿನ ಸ್ಟಾಪ್ " + displayName + ", ಇನ್ನು ಸುಮಾರು 2 ಮೀಟರ್ ದೂರದಲ್ಲಿದೆ (GPS ±" + Math.round(accuracy) + " ಮೀ).");
        } else {
            message = Ui.t(a,
                    "Next stop: " + displayName + ", " + threshold + " metres away (GPS ±" + Math.round(accuracy) + " m).",
                    "ಮುಂದಿನ ಸ್ಟಾಪ್ " + displayName + ", ಇನ್ನು " + threshold + " ಮೀಟರ್ ದೂರದಲ್ಲಿದೆ (GPS ±" + Math.round(accuracy) + " ಮೀ).");
        }
        speakSound("alert");
        showStatus(message);
        handler.postDelayed(new Runnable() {
            public void run() {
                if (active && proximityMonitoring) Ui.speakAnnouncement(a, message);
            }
        }, 400L);
    }

    private void updateAlertButton() {
        if (alertButton == null) return;
        alertButton.setText(proximityMonitoring
                ? Ui.t(a, "■ Stop", "■ Stop (ನಿಲ್ಲಿಸಿ)")
                : Ui.t(a, "▶ Start Next Stop Alerts (500m–2m)", "▶ Start (ಮುಂದಿನ ಸ್ಟಾಪ್ ಅಲರ್ಟ್ 500m–2m)"));
        alertButton.setContentDescription(proximityMonitoring
                ? Ui.t(a, "Stop proximity alerts", "ದೂರದ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಿ")
                : Ui.t(a, "Start next stop proximity alerts", "ಮುಂದಿನ ಸ್ಟಾಪ್ ದೂರದ ಎಚ್ಚರಿಕೆ ಪ್ರಾರಂಭಿಸಿ"));
        alertButton.setBackground(Ui.round(proximityMonitoring ? 0xFFC62828 : 0xFF8E24AA, 10, a));
    }

    private void startProximityMonitoring() {
        if (!active) return;
        if (!hasPermission()) {
            pendingAlertStart = true;
            String msg = Ui.t(a,
                    "Location is used ONLY while you tap Start here to announce nearby stops and directions. It is never tracked in the background.",
                    "ಹತ್ತಿರದ ಬಸ್ ಸ್ಟಾಪ್ ಮತ್ತು ದಿಕ್ಕುಗಳನ್ನು ತಿಳಿಸಲು ನೀವು Start ಒತ್ತಿದಾಗ ಮಾತ್ರ ಲೊಕೇಶನ್ ಬಳಸಲಾಗುತ್ತದೆ. ಹಿನ್ನೆಲೆಯಲ್ಲಿ ಟ್ರ್ಯಾಕ್ ಮಾಡುವುದಿಲ್ಲ.");
            showStatus(msg);
            Ui.speakAnnouncement(a, msg);
            new android.app.AlertDialog.Builder(a)
                    .setTitle(Ui.t(a, "Location Permission", "ಲೊಕೇಶನ್ ಅನುಮತಿ"))
                    .setMessage(msg)
                    .setPositiveButton(Ui.t(a, "Allow", "ಅನುಮತಿಸಿ"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            a.requestPermissions(new String[]{
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                            }, REQ_LOC);
                        }
                    })
                    .setNegativeButton(Ui.t(a, "Cancel", "ರದ್ದು"), null)
                    .show();
            return;
        }
        pendingAlertStart = false;
        cancelTimeout();
        stopGPS();
        proximityMonitoring = true;
        updateAlertButton();
        showStatus(Ui.t(a, "Proximity alerts ON (500m, 200m, 100m, 50m, 2m) for " + modeTitle(selectedMode),
                "ದೂರದ ಎಚ್ಚರಿಕೆ ಆನ್ (500m, 200m, 100m, 50m, 2m): " + modeTitle(selectedMode)));
        Ui.speakAnnouncement(a, Ui.t(a, "Proximity alerts started for " + modeTitle(selectedMode),
                modeTitle(selectedMode) + " ದೂರದ ಎಚ್ಚರಿಕೆ ಪ್ರಾರಂಭವಾಗಿದೆ"));

        if (lm == null) {
            try { lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE); } catch (Throwable ignored) { }
        }
        if (lm == null) {
            stopProximityMonitoring(false);
            showStatus("Location service unavailable.");
            return;
        }
        locationListener = new LocationListener() {
            public void onLocationChanged(Location location) {
                if (!active || !proximityMonitoring || location == null || !location.hasAccuracy()) return;
                applyLocation(location);
                if (!hasLastSearch || distance(lastSearchLat, lastSearchLon, currentLat, currentLon) > 250.0) {
                    runSearch();
                } else {
                    checkProximityAlerts();
                }
            }
            public void onProviderDisabled(String provider) {
                showStatus(Ui.t(a, "Location is disabled. Enable GPS.", "ಲೊಕೇಶನ್ ಆಫ್ ಆಗಿದೆ. GPS ಆನ್ ಮಾಡಿ."));
            }
            public void onProviderEnabled(String provider) {
                showStatus(Ui.t(a, "Location enabled. Waiting for GPS...", "ಲೊಕೇಶನ್ ಆನ್ ಆಗಿದೆ. GPS ಕಾಯುತ್ತಿದೆ..."));
            }
            public void onStatusChanged(String provider, int status, Bundle extras) { }
        };
        try {
            boolean requested = false;
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
                requested = true;
            } catch (Throwable ignored) { }
            try {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
                requested = true;
            } catch (Throwable ignored) { }
            if (!requested) throw new IllegalStateException("No location provider is available");
        } catch (Throwable e) {
            stopProximityMonitoring(false);
            showStatus("GPS error: " + e.getMessage());
        }
        if (hasLat && !allPlaces.isEmpty()) checkProximityAlerts();
        else if (hasLat) runSearch();
    }

    private void stopProximityMonitoring(boolean announce) {
        boolean was = proximityMonitoring;
        proximityMonitoring = false;
        pendingAlertStart = false;
        cancelTimeout();
        stopGPS();
        updateAlertButton();
        if (announce && was) {
            showStatus(Ui.t(a, "Proximity alerts stopped.", "ದೂರದ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಲಾಗಿದೆ."));
            Ui.speakAnnouncement(a, Ui.t(a, "Proximity alerts stopped.", "ದೂರದ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಲಾಗಿದೆ."));
        }
    }

    private void stopGPS() {
        try {
            if (lm != null && locationListener != null) {
                lm.removeUpdates(locationListener);
                locationListener = null;
            }
        } catch (Throwable ignored) { }
    }

    private void cancelTimeout() {
        if (timeoutTask != null) {
            handler.removeCallbacks(timeoutTask);
            timeoutTask = null;
        }
    }

    private void finishFix() {
        cancelTimeout();
        stopGPS();
        busy = false;
        if (!active) return;
        if (bestLoc == null) {
            showStatus("Location not found. Turn on Location, go outdoors and press Refresh.");
            speakSound("error");
            return;
        }
        applyLocation(bestLoc);
        speakSound("location");
        showStatus(String.format(Locale.US, "Final accuracy: %.0f m. Getting address...", accuracy));

        final double lat = currentLat;
        final double lon = currentLon;
        new Thread("TV_Geocoder") {
            public void run() {
                final String addr = getAddress(lat, lon);
                handler.post(new Runnable() {
                    public void run() {
                        if (!active) return;
                        currentAddress = addr;
                        updateList();
                    }
                });
            }
        }.start();

        if (!hasLastSearch || distance(lastSearchLat, lastSearchLon, lat, lon) > 100.0) {
            runSearch();
        } else {
            showStatus(String.format(Locale.US, "Done. Accuracy %.0f m. %d places.", accuracy, visiblePlaces.size()));
        }
    }

    private void startGPS() {
        cancelTimeout();
        stopGPS();
        busy = true;
        bestLoc = null;
        bestStale = false;
        hasLat = false;
        allPlaces.clear();
        visiblePlaces.clear();
        hasLastSearch = false;
        currentAddress = "Getting address...";
        accuracy = 0f;
        updateList();
        showStatus("Getting location... please wait");

        if (lm == null) {
            busy = false;
            showStatus("Location service unavailable.");
            return;
        }

        try {
            try {
                Location last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (last == null) last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (last != null) {
                    bestLoc = last;
                    bestStale = true;
                    applyLocation(last);
                    showStatus("Using last known location. Improving with GPS...");
                    runSearch();
                }
            } catch (Throwable ignored) { }

            locationListener = new LocationListener() {
                public void onLocationChanged(Location location) {
                    if (!active || location == null || !location.hasAccuracy()) return;
                    float acc = location.getAccuracy();
                    if (bestLoc == null || bestStale || acc <= bestLoc.getAccuracy()) {
                        bestLoc = location;
                        bestStale = false;
                        applyLocation(location);
                    }
                    if (!hasLastSearch) runSearch();
                    if (bestLoc.getAccuracy() <= TARGET_ACC) {
                        finishFix();
                    } else {
                        showStatus(String.format(Locale.US,
                                "Improving accuracy: %.0f m (target %.0f m)...",
                                bestLoc.getAccuracy(), TARGET_ACC));
                    }
                }
                public void onProviderDisabled(String provider) {
                    showStatus("Location is disabled. Please enable location.");
                }
                public void onProviderEnabled(String provider) {
                    showStatus("Location enabled. Waiting...");
                }
                public void onStatusChanged(String provider, int status, Bundle extras) { }
            };

            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
            } catch (Throwable ignored) { }
            try {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
            } catch (Throwable ignored) { }

            timeoutTask = new Runnable() {
                public void run() {
                    if (busy && active) finishFix();
                }
            };
            handler.postDelayed(timeoutTask, MAX_WAIT);
        } catch (Throwable e) {
            busy = false;
            showStatus("GPS error: " + e.getMessage());
            Toast.makeText(a, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void refresh() {
        if (proximityMonitoring) {
            if (hasLat) runSearch();
            else startProximityMonitoring();
            return;
        }
        if (!hasPermission()) {
            showStatus("Please allow location permission, then press Refresh.");
            a.requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOC);
            return;
        }
        startGPS();
    }

    private String buildReport(boolean forShare) {
        StringBuilder sb = new StringBuilder();
        if (forShare) {
            sb.append("My Current Location\n").append(currentAddress).append("\n");
            sb.append("Latitude: ").append(currentLat).append("\n");
            sb.append("Longitude: ").append(currentLon).append("\n\n");
            sb.append(modeTitle(selectedMode)).append(":\n");
            for (int i = 0; i < visiblePlaces.size(); i++) {
                Place p = visiblePlaces.get(i);
                sb.append(i + 1).append(". ").append(p.name).append(" - ").append(formatDistance(p.distance)).append("\n");
                sb.append(p.category).append("\n").append(p.address).append("\n");
                sb.append("https://www.google.com/maps/search/?api=1&query=").append(p.lat).append(",").append(p.lon).append("\n\n");
            }
        } else {
            sb.append("CURRENT LOCATION\n").append(currentAddress).append("\n");
            sb.append(String.format(Locale.US, "Latitude: %.6f\n", currentLat));
            sb.append(String.format(Locale.US, "Longitude: %.6f\n", currentLon));
            sb.append("GPS accuracy: ").append(formatDistance(accuracy)).append("\n\n");
            sb.append(modeTitle(selectedMode).toUpperCase(Locale.US)).append("\n");
            for (int i = 0; i < visiblePlaces.size(); i++) {
                Place p = visiblePlaces.get(i);
                sb.append(i + 1).append(". ").append(p.name).append("\n");
                sb.append("Category: ").append(p.category).append("\n");
                sb.append("Distance: ").append(formatDistance(p.distance)).append("\n");
                sb.append("Address: ").append(p.address).append("\n");
                sb.append("Maps: https://www.google.com/maps/search/?api=1&query=").append(p.lat).append(",").append(p.lon).append("\n\n");
            }
        }
        return sb.toString();
    }

    private void copyAll() {
        if (!hasLat) {
            Toast.makeText(a, "Location is not available yet", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cb = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Nearby Locations", buildReport(false)));
        Toast.makeText(a, "All location details copied", Toast.LENGTH_SHORT).show();
        speakSound("location");
    }

    private void shareAll() {
        if (!hasLat) {
            Toast.makeText(a, "Location is not available yet", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, buildReport(true));
        a.startActivity(Intent.createChooser(intent, "Share Location Details"));
    }

    private void saveTxt() {
        if (!hasLat) {
            Toast.makeText(a, "Location is not available yet", Toast.LENGTH_SHORT).show();
            return;
        }
        Ui.saveTxtWithSaf(a, "NearbyLocations_" + System.currentTimeMillis() + ".txt", buildReport(false));
    }

    private void openPlace(Place p) {
        launchGoogleMapsNavigation(p.lat + "," + p.lon);
    }

    private void startVoiceNavSearch() {
        try {
            Intent intent = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            String langPref = a.prefs.getString("lang", "English");
            String locale = "Kannada".equals(langPref) ? "kn-IN"
                    : "Hindi".equals(langPref) ? "hi-IN" : "en-IN";
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, locale);
            intent.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,
                    Ui.t(a, "Speak destination name", "ಹೋಗಬೇಕಾದ ಸ್ಥಳದ ಹೆಸರು ಹೇಳಿ"));
            a.startActivityForResult(intent, REQ_VOICE_NAV);
        } catch (Throwable e) {
            Ui.toast(a, Ui.t(a, "Voice search unavailable on this device", "ಈ ಫೋನ್‌ನಲ್ಲಿ ವಾಯ್ಸ್ ಸರ್ಚ್ ಲಭ್ಯವಿಲ್ಲ"));
        }
    }

    void onVoiceResult(int resultCode, Intent data) {
        if (!active || resultCode != android.app.Activity.RESULT_OK || data == null) return;
        ArrayList<String> matches = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (matches != null && !matches.isEmpty()) {
            String dest = matches.get(0).trim();
            if (navEdit != null) navEdit.setText(dest);
            launchGoogleMapsNavigation(dest);
        }
    }

    private void launchGoogleMapsNavigation(String destination) {
        String q = destination == null ? "" : destination.trim();
        if (q.length() == 0) {
            String msg = Ui.t(a, "Enter or speak a destination first", "ಮೊದಲು ಸ್ಥಳವನ್ನು ಟೈಪ್ ಮಾಡಿ ಅಥವಾ ಮಾತನಾಡಿ");
            Toast.makeText(a, msg, Toast.LENGTH_SHORT).show();
            Ui.speakAnnouncement(a, msg);
            return;
        }
        Ui.speakAnnouncement(a, Ui.t(a, "Starting Google Maps navigation to " + q,
                q + " ಗೆ Google Maps ನ್ಯಾವಿಗೇಶನ್ ಪ್ರಾರಂಭವಾಗುತ್ತಿದೆ"));
        try {
            Uri navUri = Uri.parse("google.navigation:q=" + Uri.encode(q));
            Intent mapIntent = new Intent(Intent.ACTION_VIEW, navUri);
            mapIntent.setPackage("com.google.android.apps.maps");
            a.startActivity(mapIntent);
        } catch (Throwable e) {
            try {
                Uri webUri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(q));
                a.startActivity(new Intent(Intent.ACTION_VIEW, webUri));
            } catch (Throwable ex) {
                Toast.makeText(a, Ui.t(a, "No maps app available", "ಮ್ಯಾಪ್ಸ್ ಆ್ಯಪ್ ಲಭ್ಯವಿಲ್ಲ"), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void openMapsUri(double lat, double lon) {
        try {
            Uri uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=" + lat + "," + lon);
            a.startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Throwable e) {
            Toast.makeText(a, "No maps app available", Toast.LENGTH_SHORT).show();
        }
    }
}
