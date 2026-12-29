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
 * Standalone Nearby Location Finder (exact port of requested Lua behavior).
 * - GPS + Network location updates (target accuracy: 5m, max wait: 60s, radius: 3000m)
 * - Uses last known location immediately while improving accuracy with GPS
 * - Reverse geocoding via Geocoder for current street address
 * - Overpass API search for shops, amenities, malls, and retail places within 3 km
 * - Haversine distance computation, sorted nearest-first, deduplicated
 * - Recomputes distances on each fix; re-queries Overpass only if moved > 100m
 * - Notification tones on location fix/copy, places found, and errors
 * - Actions: Refresh, Copy All (with Google Maps links), Share, Save TXT, Tap item to open Maps, Bottom-Right Close
 */
class NearbyFinder {
    static final int REQ_LOC = 1001;
    private static final double TARGET_ACC = 5.0;
    private static final long MAX_WAIT = 60000L;
    private static final int RADIUS = 3000;

    static class Place {
        final String name;
        final double lat;
        final double lon;
        double distance;
        final String category;
        final String address;

        Place(String name, double lat, double lon, double distance, String category, String address) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.distance = distance;
            this.category = category;
            this.address = address;
        }
    }

    private static class BusStop {
        final String id;
        final String name;
        final double lat;
        final double lon;
        double distance;
        double lastDistance = Double.NaN;
        final Set<Integer> announced = new HashSet<Integer>();

        BusStop(String id, String name, double lat, double lon) {
            this.id = id;
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private final Main a;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager lm;
    private ToneGenerator tone;
    private LocationListener locationListener;
    private Runnable timeoutTask;

    private final List<Place> places = new ArrayList<Place>();
    private final List<BusStop> busStops = new ArrayList<BusStop>();
    private final Map<String, BusStop> busStopState = new HashMap<String, BusStop>();
    private boolean hasLat;
    private double currentLat, currentLon;
    private String currentAddress = "Address not available";
    private float accuracy = 0f;
    private boolean busy, searching, pendingSearch, bestStale;
    private Location bestLoc;
    private boolean hasLastSearch;
    private double lastSearchLat, lastSearchLon;

    private TextView statusText;
    private ArrayAdapter<String> adapter;
    private boolean active;
    private boolean busOnlyMode, busAlertMonitoring, pendingBusStart, busSearching, pendingBusSearch;
    private boolean hasLastBusSearch, initializingModeSpinner = true;
    private int busSearchToken;
    private long lastBusListUpdateAt;
    private double lastBusSearchLat, lastBusSearchLon;
    private Spinner modeSpinner;
    private Button busAlertButton;

    // Lazy constructor — never call Context methods before open()
    NearbyFinder(Main main) {
        this.a = main;
    }

    void open() {
        active = true;
        if (lm == null) {
            try { lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE); } catch (Throwable ignored) { }
        }
        if (tone == null) {
            try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80); } catch (Throwable ignored) { }
        }

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 6));

        TextView title = new TextView(a);
        title.setText("Nearby Location Finder");
        title.setTextSize(22);
        title.setTextColor(0xFF4FC3F7);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 6));
        content.addView(title);

        statusText = new TextView(a);
        statusText.setText("Press Refresh to get your current location.");
        statusText.setTextSize(15);
        statusText.setTextColor(0xFFCFD8DC);
        statusText.setPadding(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 8));
        content.addView(statusText);

        LinearLayout modeRow = new LinearLayout(a);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView modeLabel = new TextView(a);
        modeLabel.setText(Ui.t(a, "Show:", "ತೋರಿಸಿ:"));
        modeLabel.setTextColor(Color.WHITE);
        modeLabel.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.addView(modeLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(a, 48)));
        modeSpinner = new Spinner(a);
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<String>(a, android.R.layout.simple_spinner_item,
                new String[]{Ui.t(a, "All Locations", "ಎಲ್ಲಾ ಸ್ಥಳಗಳು"),
                        Ui.t(a, "Bus Stop Only", "ಬಸ್ ನಿಲ್ದಾಣ ಮಾತ್ರ")});
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);
        modeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (initializingModeSpinner) {
                    initializingModeSpinner = false;
                    return;
                }
                busOnlyMode = position == 1;
                if (!busOnlyMode && busAlertMonitoring) stopBusMonitoring(false);
                updateBusAlertButton();
                updateList();
                if (busOnlyMode && !busAlertMonitoring) {
                    showStatus(Ui.t(a, "Select Start Alerts to monitor nearby bus stops.",
                            "ಹತ್ತಿರದ ಬಸ್ ನಿಲ್ದಾಣಗಳ ಎಚ್ಚರಿಕೆಗಾಗಿ ಅಲರ್ಟ್ ಪ್ರಾರಂಭಿಸಿ."));
                }
            }
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        modeRow.addView(modeSpinner, new LinearLayout.LayoutParams(
                0, Ui.dp(a, 48), 1f));
        content.addView(modeRow);

        busAlertButton = Ui.styledButton(a,
                Ui.t(a, "▶ Start Bus Stop Alerts", "▶ ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆ ಪ್ರಾರಂಭಿಸಿ"),
                0xFF8E24AA, Color.WHITE, new Runnable() {
                    public void run() {
                        if (busAlertMonitoring) stopBusMonitoring(true);
                        else startBusMonitoring();
                    }
                });
        content.addView(busAlertButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 48)));
        updateBusAlertButton();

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
                    int index = busOnlyMode ? position - 6 : (position - 6) / 3;
                    if (busOnlyMode && index >= 0 && index < busStops.size()) {
                        BusStop stop = busStops.get(index);
                        openMapsUri(stop.lat, stop.lon);
                    } else if (!busOnlyMode && index >= 0 && index < places.size()) {
                        openPlace(places.get(index));
                    }
                } else if (position == 1 && hasLat) {
                    openMapsUri(currentLat, currentLon);
                }
            }
        });
        content.addView(placeList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout root = Ui.wrapWithBottomRightClose(a, content,
                "✕ " + Ui.t(a, "Close", "ಕ್ಲೋಸ್"),
                Ui.t(a, "Close Nearby Location Finder", "ನಿಯರ್‌ಬೈ ಲೊಕೇಶನ್ ಫೈಂಡರ್ ಕ್ಲೋಸ್"),
                new Runnable() {
                    public void run() {
                        close();
                        a.showHome();
                    }
                });
        a.setContentView(root);
        refresh();
    }

    void onPermissionResult(int requestCode) {
        if (!active || requestCode != REQ_LOC) return;
        if (hasPermission()) {
            if (pendingBusStart) {
                pendingBusStart = false;
                startBusMonitoring();
            } else {
                startGPS();
            }
        } else {
            pendingBusStart = false;
            showStatus("Location permission denied. Allow location permission in App Settings.");
            Toast.makeText(a, "Location permission is required", Toast.LENGTH_LONG).show();
        }
    }

    void close() {
        active = false;
        busAlertMonitoring = false;
        pendingBusStart = false;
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
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 350);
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

    private static String category(JSONObject tags) {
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
        if ("post_office".equals(v)) return "Post Office";
        if ("fuel".equals(v)) return "Petrol Bunk";
        if ("place_of_worship".equals(v)) return "Place of Worship";
        if ("marketplace".equals(v)) return "Market";
        if (v.length() > 0) return v;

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
                if (busOnlyMode) {
                    adapter.add("NEARBY BUS STOPS: " + busStops.size());
                    if (busStops.isEmpty()) {
                        adapter.add("No bus stops loaded. Start Bus Stop Alerts or press Refresh.");
                    } else {
                        for (int i = 0; i < busStops.size(); i++) {
                            BusStop stop = busStops.get(i);
                            adapter.add((i + 1) + ". " + stop.name + " | about " + formatDistance(stop.distance));
                        }
                    }
                } else {
                    adapter.add("NEARBY PLACES: " + places.size());
                    for (int i = 0; i < places.size(); i++) {
                        Place p = places.get(i);
                        adapter.add((i + 1) + ". " + p.name + " | " + formatDistance(p.distance));
                        adapter.add("   " + p.category);
                        adapter.add("   " + p.address);
                    }
                }
                adapter.notifyDataSetChanged();
            }
        });
    }

    private void recomputeDistances() {
        if (!hasLat) return;
        for (Place p : places) {
            p.distance = distance(currentLat, currentLon, p.lat, p.lon);
        }
        Collections.sort(places, new Comparator<Place>() {
            public int compare(Place p1, Place p2) {
                return Double.compare(p1.distance, p2.distance);
            }
        });
        for (BusStop stop : busStops) {
            stop.distance = distance(currentLat, currentLon, stop.lat, stop.lon);
        }
        Collections.sort(busStops, new Comparator<BusStop>() {
            public int compare(BusStop first, BusStop second) {
                return Double.compare(first.distance, second.distance);
            }
        });
    }

    private void applyLocation(Location loc) {
        hasLat = true;
        currentLat = loc.getLatitude();
        currentLon = loc.getLongitude();
        accuracy = loc.hasAccuracy() ? loc.getAccuracy() : 0f;
        recomputeDistances();
        if (!busOnlyMode || !busAlertMonitoring
                || System.currentTimeMillis() - lastBusListUpdateAt >= 3000L) {
            lastBusListUpdateAt = System.currentTimeMillis();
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
        showStatus("Searching nearby shops, malls, banks and places...");
        hasLastSearch = true;
        lastSearchLat = lat;
        lastSearchLon = lon;

        new Thread() {
            public void run() {
                List<Place> found = new ArrayList<Place>();
                boolean success = false;
                String err = "";
                try {
                    String q = "[out:json][timeout:30];("
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[shop];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon
                            + ")[amenity~\"bank|atm|hospital|clinic|pharmacy|police|bus_station|restaurant|cafe|school|college|post_office|fuel|place_of_worship|marketplace\"];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[leisure=mall];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[landuse=retail];"
                            + ");out center tags;";
                    String encoded = URLEncoder.encode(q, "UTF-8");
                    URL url = new URL("https://overpass-api.de/api/interpreter?data=" + encoded);
                    HttpURLConnection con = (HttpURLConnection) url.openConnection();
                    con.setConnectTimeout(20000);
                    con.setReadTimeout(45000);
                    con.setRequestProperty("User-Agent", "TechVision-NearbyFinder/1.0");
                    con.setRequestMethod("GET");

                    BufferedReader reader = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
                    StringBuilder builder = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        builder.append(line);
                    }
                    reader.close();
                    con.disconnect();

                    JSONObject json = new JSONObject(builder.toString());
                    JSONArray elements = json.getJSONArray("elements");
                    Set<String> seen = new HashSet<String>();
                    for (int i = 0; i < elements.length(); i++) {
                        JSONObject obj = elements.getJSONObject(i);
                        JSONObject tags = obj.optJSONObject("tags");
                        if (tags == null) continue;
                        String name = tags.optString("name", "").trim();
                        if (name.length() == 0) continue;

                        double plat = obj.optDouble("lat", -999);
                        double plon = obj.optDouble("lon", -999);
                        JSONObject center = obj.optJSONObject("center");
                        if ((plat == -999 || plon == -999) && center != null) {
                            plat = center.optDouble("lat", -999);
                            plon = center.optDouble("lon", -999);
                        }
                        if (plat == -999 || plon == -999) continue;

                        String key = name + "_" + String.format(Locale.US, "%.5f", plat)
                                + "_" + String.format(Locale.US, "%.5f", plon);
                        if (seen.add(key)) {
                            found.add(new Place(
                                    name, plat, plon,
                                    distance(lat, lon, plat, plon),
                                    category(tags),
                                    addressFromTags(tags)));
                        }
                    }
                    success = true;
                } catch (Throwable e) {
                    err = String.valueOf(e.getMessage());
                }

                final boolean ok = success;
                final String finalErr = err;
                final List<Place> finalFound = found;
                handler.post(new Runnable() {
                    public void run() {
                        searching = false;
                        if (!active) return;
                        if (ok) {
                            places.clear();
                            places.addAll(finalFound);
                            recomputeDistances();
                            updateList();
                            showStatus("Found " + places.size() + " nearby places.");
                            speakSound(places.size() > 0 ? "found" : "error");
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

    private void searchBusStops(final double lat, final double lon) {
        if (!active || !busAlertMonitoring || !hasLat) return;
        if (busSearching) {
            pendingBusSearch = true;
            return;
        }
        busSearching = true;
        hasLastBusSearch = true;
        lastBusSearchLat = lat;
        lastBusSearchLon = lon;
        final int requestToken = ++busSearchToken;
        showStatus(Ui.t(a, "Searching mapped bus stops nearby...",
                "ಹತ್ತಿರದ ನಕ್ಷೆಯಲ್ಲಿ ದಾಖಲಾದ ಬಸ್ ನಿಲ್ದಾಣಗಳನ್ನು ಹುಡುಕುತ್ತಿದೆ..."));

        new Thread("TV_BusStops") {
            public void run() {
                List<BusStop> found = new ArrayList<BusStop>();
                boolean success = false;
                String error = "";
                HttpURLConnection con = null;
                BufferedReader reader = null;
                try {
                    String q = "[out:json][timeout:20];("
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[highway=bus_stop];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[amenity=bus_station];"
                            + "nwr(around:" + RADIUS + "," + lat + "," + lon + ")[public_transport=platform][bus=yes];"
                            + ");out center tags;";
                    URL url = new URL("https://overpass-api.de/api/interpreter?data="
                            + URLEncoder.encode(q, "UTF-8"));
                    con = (HttpURLConnection) url.openConnection();
                    con.setConnectTimeout(12000);
                    con.setReadTimeout(25000);
                    con.setRequestProperty("User-Agent", "TechVision-NearbyFinder/1.0");
                    con.setRequestMethod("GET");
                    int code = con.getResponseCode();
                    if (code < 200 || code >= 300) throw new IOException("Overpass HTTP " + code);
                    reader = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
                    StringBuilder body = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);

                    JSONArray elements = new JSONObject(body.toString()).getJSONArray("elements");
                    Set<String> seen = new HashSet<String>();
                    for (int i = 0; i < elements.length(); i++) {
                        JSONObject obj = elements.getJSONObject(i);
                        JSONObject tags = obj.optJSONObject("tags");
                        if (tags == null) continue;
                        String name = tags.optString("name", "").trim();
                        if (name.length() == 0) name = tags.optString("local_name", "").trim();
                        if (name.length() == 0) name = tags.optString("ref", "").trim();
                        if (name.length() == 0) name = "Unnamed bus stop";

                        double stopLat = obj.optDouble("lat", Double.NaN);
                        double stopLon = obj.optDouble("lon", Double.NaN);
                        JSONObject center = obj.optJSONObject("center");
                        if ((Double.isNaN(stopLat) || Double.isNaN(stopLon)) && center != null) {
                            stopLat = center.optDouble("lat", Double.NaN);
                            stopLon = center.optDouble("lon", Double.NaN);
                        }
                        if (Double.isNaN(stopLat) || Double.isNaN(stopLon)
                                || stopLat < -90 || stopLat > 90 || stopLon < -180 || stopLon > 180) continue;

                        String key = name.toLowerCase(Locale.US) + "_"
                                + String.format(Locale.US, "%.4f_%.4f", stopLat, stopLon);
                        if (seen.add(key)) found.add(new BusStop(key, name, stopLat, stopLon));
                    }
                    success = true;
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                } finally {
                    if (reader != null) try { reader.close(); } catch (IOException ignored) { }
                    if (con != null) con.disconnect();
                }

                final List<BusStop> result = found;
                final boolean ok = success;
                final String failure = error;
                handler.post(new Runnable() {
                    public void run() {
                        if (requestToken != busSearchToken) return;
                        busSearching = false;
                        if (!active || !busAlertMonitoring) return;
                        if (ok) {
                            List<BusStop> refreshed = new ArrayList<BusStop>();
                            for (BusStop candidate : result) {
                                BusStop existing = busStopState.get(candidate.id);
                                if (existing == null) existing = candidate;
                                busStopState.put(existing.id, existing);
                                refreshed.add(existing);
                            }
                            busStops.clear();
                            busStops.addAll(refreshed);
                            recomputeDistances();
                            updateList();
                            showStatus(String.format(Locale.US,
                                    "Found %d mapped bus stops. GPS accuracy: about %.0f m; route is not known.",
                                    busStops.size(), accuracy));
                        } else {
                            showStatus(Ui.t(a, "Bus stop search failed: ", "ಬಸ್ ನಿಲ್ದಾಣ ಹುಡುಕಾಟ ವಿಫಲ: ") + failure);
                            speakSound("error");
                        }
                        if (pendingBusSearch) {
                            pendingBusSearch = false;
                            searchBusStops(currentLat, currentLon);
                        }
                    }
                });
            }
        }.start();
    }

    private void checkBusStopAlert() {
        if (!busAlertMonitoring || busStops.isEmpty() || accuracy <= 0f || accuracy > 50f) return;
        BusStop stop = busStops.get(0);
        double d = stop.distance;
        int[] thresholds = {500, 200, 100, 50, 2};
        int reached = 0;
        if (Double.isNaN(stop.lastDistance)) {
            if (d <= 500.0) {
                reached = d <= 2.0 ? 2 : d <= 50.0 ? 50 : d <= 100.0 ? 100 : d <= 200.0 ? 200 : 500;
                for (int threshold : thresholds) if (threshold >= reached) stop.announced.add(threshold);
            }
        } else if (d < stop.lastDistance) {
            for (int threshold : thresholds) {
                if (stop.lastDistance > threshold && d <= threshold && !stop.announced.contains(threshold)) {
                    reached = threshold;
                }
            }
            if (reached > 0) {
                for (int threshold : thresholds) {
                    if (threshold >= reached && stop.lastDistance > threshold && d <= reached) {
                        stop.announced.add(threshold);
                    }
                }
            }
        }
        stop.lastDistance = d;
        if (reached > 0) announceBusStop(stop, reached);
    }

    private void announceBusStop(BusStop stop, int threshold) {
        String stopName = "Unnamed bus stop".equals(stop.name)
                ? Ui.t(a, "unnamed bus stop", "ಹೆಸರಿಲ್ಲದ ಬಸ್ ನಿಲ್ದಾಣ") : stop.name;
        String distanceText;
        if (threshold <= 2) {
            distanceText = Ui.t(a,
                    "GPS estimate: about 2 metres or near the mapped stop; accuracy plus or minus "
                            + Math.round(accuracy) + " metres",
                    "GPS ಅಂದಾಜು: ಸುಮಾರು 2 ಮೀಟರ್ ಅಥವಾ ನಕ್ಷೆಯ ನಿಲ್ದಾಣದ ಬಳಿ; ನಿಖರತೆ ಸುಮಾರು "
                            + Math.round(accuracy) + " ಮೀಟರ್ ವ್ಯತ್ಯಾಸ ಇರಬಹುದು");
        } else {
            long estimatedMetres = Math.max(5, Math.round(stop.distance / 5.0) * 5);
            distanceText = Ui.t(a,
                    "about " + estimatedMetres + " metres away; GPS accuracy plus or minus "
                            + Math.round(accuracy) + " metres",
                    "ಸುಮಾರು " + estimatedMetres + " ಮೀಟರ್ ದೂರ; GPS ನಿಖರತೆ ಸುಮಾರು "
                            + Math.round(accuracy) + " ಮೀಟರ್ ವ್ಯತ್ಯಾಸ ಇರಬಹುದು");
        }
        String message = Ui.t(a,
                "Bus stop nearby. " + stopName + " is " + distanceText + ". GPS is approximate; the bus route is not known.",
                "ಹತ್ತಿರದಲ್ಲಿ ಬಸ್ ನಿಲ್ದಾಣವಿದೆ. " + stopName + " " + distanceText
                        + ". GPS ದೂರ ಅಂದಾಜು ಮಾತ್ರ; ಬಸ್ ಮಾರ್ಗ ಖಚಿತವಿಲ್ಲ.");
        speakSound("alert");
        handler.postDelayed(new Runnable() {
            public void run() {
                if (active && busAlertMonitoring) Ui.speakAnnouncement(a, message);
            }
        }, 500L);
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
        new Thread() {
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
            showStatus(String.format(Locale.US, "Done. Accuracy %.0f m. %d places.", accuracy, places.size()));
        }
    }

    private void startGPS() {
        cancelTimeout();
        stopGPS();
        busy = true;
        bestLoc = null;
        bestStale = false;
        hasLat = false;
        places.clear();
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
                if (last == null) {
                    last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                }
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
                    if (!hasLastSearch) {
                        runSearch();
                    }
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

    private void updateBusAlertButton() {
        if (busAlertButton == null) return;
        busAlertButton.setText(busAlertMonitoring
                ? Ui.t(a, "■ Stop Bus Stop Alerts", "■ ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಿ")
                : Ui.t(a, "▶ Start Bus Stop Alerts", "▶ ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆ ಪ್ರಾರಂಭಿಸಿ"));
        busAlertButton.setEnabled(busOnlyMode || busAlertMonitoring);
        busAlertButton.setAlpha(busOnlyMode || busAlertMonitoring ? 1f : 0.5f);
    }

    private void startBusMonitoring() {
        if (!active || !busOnlyMode) return;
        if (!hasPermission()) {
            pendingBusStart = true;
            showStatus(Ui.t(a, "Allow location permission to start bus stop alerts.",
                    "ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆಗಾಗಿ ಲೊಕೇಶನ್ ಅನುಮತಿ ನೀಡಿ."));
            a.requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOC);
            return;
        }
        pendingBusStart = false;
        cancelTimeout();
        stopGPS();
        busAlertMonitoring = true;
        busSearchToken++;
        busSearching = false;
        pendingBusSearch = false;
        busStops.clear();
        busStopState.clear();
        hasLat = false;
        hasLastBusSearch = false;
        lastBusListUpdateAt = 0;
        updateBusAlertButton();
        updateList();
        showStatus(Ui.t(a, "Getting GPS fix and nearby bus stops. Distances are estimates; route data is not available.",
                "GPS ಸ್ಥಳ ಮತ್ತು ಹತ್ತಿರದ ಬಸ್ ನಿಲ್ದಾಣಗಳನ್ನು ಹುಡುಕುತ್ತಿದೆ. ದೂರ ಅಂದಾಜು ಮಾತ್ರ; ಬಸ್ ಮಾರ್ಗದ ಮಾಹಿತಿ ಲಭ್ಯವಿಲ್ಲ."));

        if (lm == null) {
            try { lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE); } catch (Throwable ignored) { }
        }
        if (lm == null) {
            stopBusMonitoring(false);
            showStatus("Location service unavailable.");
            return;
        }

        locationListener = new LocationListener() {
            public void onLocationChanged(Location location) {
                if (!active || !busAlertMonitoring || location == null || !location.hasAccuracy()) return;
                applyLocation(location);
                if (!hasLastBusSearch
                        || distance(lastBusSearchLat, lastBusSearchLon, currentLat, currentLon) > 500.0) {
                    searchBusStops(currentLat, currentLon);
                }
                checkBusStopAlert();
            }
            public void onProviderDisabled(String provider) {
                showStatus(Ui.t(a, "Location is disabled. Enable GPS to receive bus stop alerts.",
                        "ಲೊಕೇಶನ್ ಆಫ್ ಆಗಿದೆ. ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆಗಾಗಿ GPS ಆನ್ ಮಾಡಿ."));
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
            stopBusMonitoring(false);
            showStatus("GPS error: " + e.getMessage());
        }
    }

    private void stopBusMonitoring(boolean announce) {
        boolean wasMonitoring = busAlertMonitoring;
        busAlertMonitoring = false;
        pendingBusStart = false;
        busSearchToken++;
        busSearching = false;
        pendingBusSearch = false;
        cancelTimeout();
        stopGPS();
        updateBusAlertButton();
        if (announce && wasMonitoring) {
            showStatus(Ui.t(a, "Bus stop alerts stopped.", "ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಲಾಗಿದೆ."));
            Ui.speakAnnouncement(a, Ui.t(a, "Bus stop alerts stopped.", "ಬಸ್ ನಿಲ್ದಾಣ ಎಚ್ಚರಿಕೆ ನಿಲ್ಲಿಸಲಾಗಿದೆ."));
        }
    }

    private void refresh() {
        if (busOnlyMode) {
            if (busAlertMonitoring) {
                if (hasLat) searchBusStops(currentLat, currentLon);
            } else {
                startBusMonitoring();
            }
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
            sb.append("My Current Location\n");
            sb.append(currentAddress).append("\n");
            sb.append("Latitude: ").append(currentLat).append("\n");
            sb.append("Longitude: ").append(currentLon).append("\n\n");
            sb.append("Nearby Places:\n");
            for (int i = 0; i < places.size(); i++) {
                Place p = places.get(i);
                sb.append(i + 1).append(". ").append(p.name).append(" - ").append(formatDistance(p.distance)).append("\n");
                sb.append(p.category).append("\n");
                sb.append(p.address).append("\n");
                sb.append("https://www.google.com/maps/search/?api=1&query=").append(p.lat).append(",").append(p.lon).append("\n\n");
            }
        } else {
            sb.append("CURRENT LOCATION\n");
            sb.append(currentAddress).append("\n");
            sb.append(String.format(Locale.US, "Latitude: %.6f\n", currentLat));
            sb.append(String.format(Locale.US, "Longitude: %.6f\n", currentLon));
            sb.append("GPS accuracy: ").append(formatDistance(accuracy)).append("\n\n");
            sb.append("NEARBY PLACES\n");
            for (int i = 0; i < places.size(); i++) {
                Place p = places.get(i);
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
        String text = buildReport(false);
        ClipboardManager cb = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) {
            cb.setPrimaryClip(ClipData.newPlainText("Nearby Locations", text));
        }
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
        openMapsUri(p.lat, p.lon);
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
