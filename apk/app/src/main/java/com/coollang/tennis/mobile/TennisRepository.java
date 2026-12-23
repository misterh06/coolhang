package com.coollang.tennis.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

final class TennisRepository {
    static final String SHEET_ID = "10qu36EgUFDuA5je-NSpqiEe8na9XTAWwWMcB4HCwVzI";
    static final String SYNC_URL = "https://n8n.n8n-sbf-avocats.fr/webhook/coollang-sync";
    static final String PARTNER_URL = "https://n8n.n8n-sbf-avocats.fr/webhook/coollang-seances";
    private static final String COUPS_URL = "https://docs.google.com/spreadsheets/d/" + SHEET_ID + "/gviz/tq?tqx=out:csv&sheet=coups";
    private static final String SEANCES_URL = "https://docs.google.com/spreadsheets/d/" + SHEET_ID + "/gviz/tq?tqx=out:csv&sheet=seances";
    private static final String REGLAGES_URL = "https://docs.google.com/spreadsheets/d/" + SHEET_ID + "/gviz/tq?tqx=out:csv&sheet=reglages";

    final List<Shot> shots = new ArrayList<>();
    final Map<String, String> partners = new LinkedHashMap<>();
    final Map<Integer, String> types = new HashMap<>();
    final Map<Integer, String> hands = new HashMap<>();
    boolean loadedFromCache;

    TennisRepository() {
        types.put(0, "Service");
        types.put(1, "Type 1");
        types.put(2, "Volée");
        types.put(3, "Slice");
        types.put(4, "Lift");
        types.put(5, "Plat");
        hands.put(1, "Coup droit");
        hands.put(0, "Revers");
    }

    void load(Context context) throws Exception {
        SharedPreferences cache = context.getSharedPreferences("tennis_data", Context.MODE_PRIVATE);
        loadedFromCache = false;
        String coupsCsv = fetchOrCache(cache, "coups", COUPS_URL);
        String seancesCsv = fetchOrCache(cache, "seances", SEANCES_URL);
        String reglagesCsv;
        try {
            reglagesCsv = fetchOrCache(cache, "reglages", REGLAGES_URL);
        } catch (Exception ignored) {
            reglagesCsv = "";
        }

        shots.clear();
        partners.clear();
        types.clear();
        hands.clear();
        types.put(0, "Service");
        types.put(1, "Type 1");
        types.put(2, "Volée");
        types.put(3, "Slice");
        types.put(4, "Lift");
        types.put(5, "Plat");
        hands.put(1, "Coup droit");
        hands.put(0, "Revers");

        List<Map<String, String>> rows = parseCsv(coupsCsv);
        for (Map<String, String> row : rows) {
            long ts = parseLong(row.get("ts"), -1);
            int speed = (int) parseLong(row.get("vitesse"), -1);
            if (ts < 0 || ts == 4294967295L || speed < 0) continue;
            shots.add(new Shot(
                    ts,
                    speed,
                    (int) parseLong(row.get("force"), -1),
                    (int) parseLong(row.get("angle"), -1),
                    (int) parseLong(row.get("type_code"), -1),
                    (int) parseLong(row.get("hand_code"), -1),
                    (int) parseLong(row.get("sweet"), 0)));
        }
        shots.sort(Comparator.comparingLong(shot -> shot.ts));

        for (Map<String, String> row : parseCsv(seancesCsv)) {
            String session = value(row, "session");
            if (!session.isEmpty()) partners.put(session, value(row, "partenaire"));
        }
        for (Map<String, String> row : parseCsv(reglagesCsv)) {
            String key = value(row, "cle").toLowerCase(Locale.ROOT);
            String codeText = value(row, "code");
            String label = value(row, "libelle");
            if (codeText.isEmpty() || label.isEmpty()) continue;
            int code = (int) parseLong(codeText, Integer.MIN_VALUE);
            if (code == Integer.MIN_VALUE) continue;
            if (key.contains("type")) types.put(code, label);
            if (key.contains("hand") || key.contains("main")) hands.put(code, label);
        }
    }

    void savePartner(String session, String partner) throws Exception {
        JSONObject body = new JSONObject();
        body.put("session", session);
        body.put("partenaire", partner);
        String response = request(PARTNER_URL, "POST", body.toString());
        if (response.trim().isEmpty()) throw new IllegalStateException("n8n a répondu sans confirmation.");
        JSONObject result = new JSONObject(response);
        if (result.optBoolean("success", true) == false || result.optBoolean("ok", true) == false || result.has("error")) {
            throw new IllegalStateException(result.optString("message", result.optString("error", "n8n a signalé un échec.")));
        }
        partners.put(session, partner);
    }

    void uploadShots(List<Shot> newShots) throws Exception {
        JSONArray array = new JSONArray();
        for (Shot shot : newShots) {
            JSONObject item = new JSONObject();
            item.put("id", shot.ts + "-" + shot.sensorId);
            item.put("ts", shot.ts);
            item.put("date", shot.dateTime());
            item.put("session", shot.session());
            item.put("type_code", shot.type);
            item.put("hand_code", shot.hand);
            item.put("vitesse", shot.speed);
            item.put("force", shot.force);
            item.put("angle", shot.angle);
            item.put("sweet", shot.sweet);
            item.put("jour_capteur", shot.sensorDay);
            array.put(item);
        }
        JSONObject body = new JSONObject();
        body.put("coups", array);
        request(SYNC_URL, "POST", body.toString());
    }

    List<String> sessions() {
        List<String> sessions = new ArrayList<>();
        for (Shot shot : shots) if (!sessions.contains(shot.session())) sessions.add(shot.session());
        sessions.sort(Collections.reverseOrder());
        return sessions;
    }

    List<Shot> shotsFor(String session) {
        List<Shot> result = new ArrayList<>();
        for (Shot shot : shots) if (session.equals(shot.session())) result.add(shot);
        return result;
    }

    private String fetchOrCache(SharedPreferences cache, String key, String url) throws Exception {
        try {
            String csv = request(url, "GET", null);
            cache.edit().putString(key, csv).apply();
            return csv;
        } catch (Exception networkError) {
            String cached = cache.getString(key, null);
            if (cached == null) throw networkError;
            loadedFromCache = true;
            return cached;
        }
    }

    private static String request(String address, String method, String body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept", "text/csv, application/json, */*");
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        try {
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String response = readFully(stream);
            if (status < 200 || status >= 300) throw new IllegalStateException("HTTP " + status + (response.isEmpty() ? "" : ": " + response));
            return response;
        } finally {
            connection.disconnect();
        }
    }

    private static String readFully(InputStream stream) throws Exception {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static List<Map<String, String>> parseCsv(String csv) {
        List<List<String>> records = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < csv.length(); i++) {
            char current = csv.charAt(i);
            if (current == '"') {
                if (quoted && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && current == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (!quoted && (current == '\n' || current == '\r')) {
                row.add(field.toString());
                field.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) records.add(row);
                row = new ArrayList<>();
                if (current == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
            } else {
                field.append(current);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            records.add(row);
        }
        List<Map<String, String>> result = new ArrayList<>();
        if (records.isEmpty()) return result;
        List<String> headers = records.get(0);
        if (!headers.isEmpty()) headers.set(0, headers.get(0).replace("\uFEFF", "").trim());
        for (int i = 1; i < records.size(); i++) {
            Map<String, String> item = new HashMap<>();
            List<String> values = records.get(i);
            for (int j = 0; j < headers.size(); j++) {
                item.put(headers.get(j).trim().toLowerCase(Locale.ROOT), j < values.size() ? values.get(j).trim() : "");
            }
            result.add(item);
        }
        return result;
    }

    private static String value(Map<String, String> row, String key) {
        String result = row.get(key);
        return result == null ? "" : result.trim();
    }

    private static long parseLong(String value, long fallback) {
        if (value == null || value.trim().isEmpty()) return fallback;
        try {
            return Math.round(Double.parseDouble(value.trim().replace(',', '.')));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    static final class Shot {
        final long ts;
        final int speed;
        final int force;
        final int angle;
        final int type;
        final int hand;
        final int sweet;
        int sensorId;
        int sensorDay;

        Shot(long ts, int speed, int force, int angle, int type, int hand, int sweet) {
            this.ts = ts;
            this.speed = speed;
            this.force = force;
            this.angle = angle;
            this.type = type;
            this.hand = hand;
            this.sweet = sweet;
        }

        String session() {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(ts * 1000));
        }

        String dateTime() {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(ts * 1000));
        }

        String time() {
            SimpleDateFormat format = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format(new Date(ts * 1000));
        }
    }

    static final class SessionStats {
        String date;
        String partner;
        int count;
        int minSpeed;
        int maxSpeed;
        double avgSpeed;
        double shotsPerHour;
        int exchanges;
        int exchangeShots;
        double avgShotsPerExchange;
        long minTs;
    }
}
