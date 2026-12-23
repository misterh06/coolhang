package com.coollang.tennis.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQUEST_BLUETOOTH = 410;
    private static final int BG = Color.rgb(244, 238, 229);
    private static final int CARD = Color.WHITE;
    private static final int TEXT = Color.rgb(51, 37, 31);
    private static final int MUTED = Color.rgb(120, 107, 97);
    private static final int ACCENT = Color.rgb(169, 67, 43);
    private static final int BORDER = Color.rgb(223, 205, 185);
    private static final int[] PALETTE = {
            Color.rgb(169, 67, 43), Color.rgb(86, 120, 74), Color.rgb(212, 168, 78),
            Color.rgb(123, 44, 191), Color.rgb(129, 155, 105), Color.rgb(39, 125, 161)
    };

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final TennisRepository repository = new TennisRepository();
    private LinearLayout root;
    private LinearLayout content;
    private TextView status;
    private TextView batteryStatus;
    private Spinner sessionSpinner;
    private Spinner actionsSpinner;
    private String selectedSession = "ALL";
    private String activeTab = "dashboard";
    private String speedGrouping = "5minutes";
    private boolean pendingBatteryOnly;
    private boolean loading;
    private final Map<String, LinearLayout> navigationItems = new LinkedHashMap<>();
    private final Map<String, NavIconView> navigationIcons = new LinkedHashMap<>();
    private final Map<String, TextView> navigationLabels = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        buildShell();
        reloadData();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void buildShell() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(12), dp(14), dp(8));
        root.setBackgroundColor(BG);

        LinearLayout heading = row();
        TextView title = text("Coollang Tennis", 22, TEXT, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        actionsSpinner = new Spinner(this);
        ArrayAdapter<String> actionsAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, Arrays.asList("Actions", "Synchroniser", "Batterie"));
        actionsAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        actionsSpinner.setAdapter(actionsAdapter);
        actionsSpinner.setSelection(0, false);
        actionsSpinner.setContentDescription("Actions du capteur");
        actionsSpinner.setOnItemSelectedListener(new SimpleSelection(position -> {
            if (position == 1) beginSensorAction(false);
            else if (position == 2) beginSensorAction(true);
            if (position != 0) actionsSpinner.post(() -> actionsSpinner.setSelection(0));
        }));
        heading.addView(actionsSpinner, new LinearLayout.LayoutParams(dp(156), dp(46)));
        root.addView(heading, matchWrap());

        status = text("Chargement...", 13, MUTED, false);
        status.setPadding(0, dp(5), 0, dp(2));
        root.addView(status, matchWrap());
        batteryStatus = text("Batterie : non lue", 12, MUTED, false);
        root.addView(batteryStatus, matchWrap());

        LinearLayout selection = row();
        selection.addView(text("Séance", 14, TEXT, true), wrap());
        sessionSpinner = new Spinner(this);
        selection.addView(sessionSpinner, new LinearLayout.LayoutParams(0, dp(48), 1));
        FrameLayout editPartner = new FrameLayout(this);
        editPartner.setBackground(roundRect(CARD, BORDER, 12));
        editPartner.setContentDescription("Modifier le partenaire");
        editPartner.setFocusable(true);
        editPartner.setOnClickListener(v -> editPartner());
        NavIconView pencil = new NavIconView("edit", ACCENT);
        editPartner.addView(pencil, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        LinearLayout.LayoutParams editParams = new LinearLayout.LayoutParams(dp(46), dp(46));
        editParams.setMargins(dp(6), 0, 0, 0);
        selection.addView(editPartner, editParams);
        root.addView(selection, matchWrap());
        sessionSpinner.setOnItemSelectedListener(new SimpleSelection(position -> {
            if (position == 0) selectedSession = "ALL";
            else {
                List<String> sessions = repository.sessions();
                if (position - 1 < sessions.size()) selectedSession = sessions.get(position - 1);
            }
            if (!loading) showTab();
        }));

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout navigation = row();
        navigation.setPadding(dp(4), dp(4), dp(4), dp(4));
        navigation.setBackground(roundRect(CARD, BORDER, 14));
        addNavigationItem(navigation, "dashboard", "Accueil");
        addNavigationItem(navigation, "analysis", "Analyse");
        addNavigationItem(navigation, "partners", "Partenaires");
        addNavigationItem(navigation, "evolution", "Évolution");
        LinearLayout.LayoutParams navigationParams = new LinearLayout.LayoutParams(-1, dp(62));
        navigationParams.setMargins(0, dp(8), 0, 0);
        root.addView(navigation, navigationParams);
        setContentView(root);
        updateNavigation();
    }

    private void addNavigationItem(LinearLayout navigation, String key, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(4), dp(3), dp(4), dp(3));
        NavIconView icon = new NavIconView(key, MUTED);
        TextView caption = text(label, 10, MUTED, false);
        item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        item.addView(caption, wrap());
        item.setContentDescription(label);
        item.setFocusable(true);
        item.setOnClickListener(v -> {
            activeTab = key;
            showTab();
        });
        navigationItems.put(key, item);
        navigationIcons.put(key, icon);
        navigationLabels.put(key, caption);
        navigation.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
    }

    private void updateNavigation() {
        for (String key : navigationItems.keySet()) {
            boolean selected = key.equals(activeTab);
            navigationItems.get(key).setBackground(selected
                    ? roundRect(Color.rgb(250, 239, 230), Color.rgb(250, 239, 230), 11)
                    : null);
            navigationIcons.get(key).setTint(selected ? ACCENT : MUTED);
            navigationLabels.get(key).setTextColor(selected ? ACCENT : MUTED);
            navigationLabels.get(key).setTypeface(null, selected
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
    }

    private void reloadData() {
        if (loading) return;
        loading = true;
        status.setText("Chargement depuis Google Sheets...");
        io.execute(() -> {
            try {
                repository.load(this);
                runOnUiThread(() -> {
                    loading = false;
                    updateSessionSpinner();
                    status.setText(repository.loadedFromCache
                            ? repository.shots.size() + " coups chargés depuis le cache local."
                            : repository.shots.size() + " coups chargés depuis Google Sheets.");
                    showTab();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    loading = false;
                    status.setText("Chargement impossible : " + safeMessage(error));
                    showTab();
                });
            }
        });
    }

    private void updateSessionSpinner() {
        List<String> options = new ArrayList<>();
        options.add("Toutes les séances");
        options.addAll(repository.sessions());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sessionSpinner.setAdapter(adapter);
        int index = selectedSession.equals("ALL") ? 0 : options.indexOf(selectedSession);
        sessionSpinner.setSelection(Math.max(index, 0), false);
    }

    private void showTab() {
        if (content == null) return;
        updateNavigation();
        content.removeAllViews();
        switch (activeTab) {
            case "analysis":
                renderAnalysis();
                break;
            case "partners":
                renderPartnerComparison();
                break;
            case "evolution":
                renderPartnerEvolution();
                break;
            default:
                renderDashboard();
        }
    }

    private void renderDashboard() {
        List<TennisRepository.Shot> shots = filteredShots();
        addSectionTitle(content, "Tableau de bord");
        LinearLayout kpis = new LinearLayout(this);
        kpis.setOrientation(LinearLayout.HORIZONTAL);
        kpis.setWeightSum(2);
        addKpi(kpis, "Coups", String.valueOf(shots.size()));
        addKpi(kpis, "Vitesse moy.", format(avgSpeeds(shots)) + " km/h");
        addKpi(kpis, "Vitesse max.", shots.isEmpty() ? "—" : maxSpeed(shots) + " km/h");
        addKpi(kpis, "Sweet spot", percentSweet(shots) + " %");
        content.addView(kpis, matchWrap());

        List<Integer> typeCodes = distinctTypes(shots);
        addChartCard(content, "Types de coups", typeCounts(shots), typeLabels(shots), false, false, "Coups");
        addChartCard(content, "Coup droit / revers", handCounts(shots), typeLabels(shots), false, false, "Coups");
        List<TennisRepository.SessionStats> sessions = summarizeSessions(repository.shots);
        List<String> sessionLabels = new ArrayList<>();
        for (TennisRepository.SessionStats session : sessions) sessionLabels.add(session.date);
        Collections.reverse(sessionLabels);
        addChartCard(content, "Évolution par séance", sessionSpeedSeries(sessions), sessionLabels, false, true, "Vitesse km/h");
        List<String> speedLabels = new ArrayList<>();
        List<Integer> speedBinColors = new ArrayList<>();
        for (TennisRepository.Shot shot : shots) {
            int lower = Math.floorDiv(shot.speed, 5) * 5;
            String label = lower + "–" + (lower + 4);
            if (!speedLabels.contains(label)) {
                speedLabels.add(label);
                speedBinColors.add(speedColor(lower));
            }
        }
        Collections.sort(speedLabels, Comparator.comparingInt(label -> Integer.parseInt(label.split("–")[0])));
        speedBinColors.clear();
        for (String label : speedLabels) speedBinColors.add(speedColor(Integer.parseInt(label.split("–")[0])));
        addChartCard(content, "Distribution des vitesses (km/h)", speedDistribution(shots), speedLabels, false, false, "Coups", speedBinColors);

        addSectionTitle(content, "Séances (touchez pour filtrer)");
        for (TennisRepository.SessionStats session : sessions) {
            LinearLayout item = card();
            item.setOrientation(LinearLayout.VERTICAL);
            String partner = repository.partners.getOrDefault(session.date, "—");
            addText(item, session.date + "   " + partner, 15, TEXT, true);
            addText(item, session.count + " coups   •   " + format(session.avgSpeed) + " km/h moy.   •   max " + session.maxSpeed + " km/h", 13, MUTED, false);
            item.setOnClickListener(v -> {
                selectedSession = session.date;
                updateSessionSpinner();
                activeTab = "analysis";
                showTab();
            });
            content.addView(item, cardParams());
        }

        addSectionTitle(content, "Coups par date et heure");
        int start = Math.max(0, shots.size() - 150);
        for (int i = shots.size() - 1; i >= start; i--) {
            TennisRepository.Shot shot = shots.get(i);
            addText(content, shot.dateTime() + "   " + typeName(shot.type) + "   " + format(shot.speed) + " km/h   " +
                    (shot.hand == 1 ? "Coup droit" : shot.hand == 0 ? "Revers" : "—"), 12, TEXT, false);
        }
    }

    private void renderAnalysis() {
        addSectionTitle(content, "Analyse de la séance");
        if (selectedSession.equals("ALL")) {
            addText(content, "Choisissez une séance dans le menu supérieur pour afficher ses statistiques.", 14, MUTED, false);
            return;
        }
        List<TennisRepository.Shot> shots = repository.shotsFor(selectedSession);
        if (shots.isEmpty()) {
            addText(content, "Aucun coup horodaté pour cette séance.", 14, MUTED, false);
            return;
        }

        Spinner typeFilter = spinnerWith("Tous les types", distinctTypes(shots));
        LinearLayout filter = card();
        filter.setOrientation(LinearLayout.VERTICAL);
        addText(filter, "Filtrer par type de coup", 13, MUTED, true);
        filter.addView(typeFilter, matchWrap());
        content.addView(filter, cardParams());
        final int[] selectedType = {-1};
        typeFilter.setOnItemSelectedListener(new SimpleSelection(position -> {
            List<Integer> types = distinctTypes(shots);
            selectedType[0] = position == 0 ? -1 : types.get(position - 1);
            if (!loading) renderAnalysisContent(shots, selectedType[0]);
        }));
        renderAnalysisContent(shots, -1);
    }

    private void renderAnalysisContent(List<TennisRepository.Shot> source, int selectedType) {
        while (content.getChildCount() > 2) content.removeViewAt(content.getChildCount() - 1);
        List<TennisRepository.Shot> shots = new ArrayList<>();
        for (TennisRepository.Shot shot : source) if (selectedType < 0 || shot.type == selectedType) shots.add(shot);
        addText(content, selectedSession + " — " + shots.size() + " coups analysés", 13, MUTED, false);

        List<String> fiveMinuteLabels = new ArrayList<>();
        List<Double> countValues = new ArrayList<>();
        List<Double> speedValues = new ArrayList<>();
        List<Double> forceValues = new ArrayList<>();
        List<Double> forceMaxValues = new ArrayList<>();
        if (!shots.isEmpty()) {
            long first = shots.get(0).ts;
            long last = shots.get(shots.size() - 1).ts;
            int bucketCount = (int) ((last - first) / 300) + 1;
            List<List<TennisRepository.Shot>> buckets = new ArrayList<>();
            for (int i = 0; i < bucketCount; i++) buckets.add(new ArrayList<>());
            for (TennisRepository.Shot shot : shots) buckets.get((int) ((shot.ts - first) / 300)).add(shot);
            for (int i = 0; i < bucketCount; i++) {
                fiveMinuteLabels.add(time(first + i * 300));
                List<TennisRepository.Shot> bucket = buckets.get(i);
                countValues.add((double) bucket.size());
                speedValues.add(bucket.isEmpty() ? Double.NaN : avgSpeeds(bucket));
                List<Integer> forces = new ArrayList<>();
                for (TennisRepository.Shot shot : bucket) if (shot.force >= 0) forces.add(shot.force);
                forceValues.add(forces.isEmpty() ? Double.NaN : avgInt(forces));
                forceMaxValues.add(forces.isEmpty() ? Double.NaN : (double) Collections.max(forces));
            }
        }
        addChartCard(content, "Nombre de coups par tranche de 5 minutes", singleSeries("Coups", countValues, PALETTE[0]), false, false, "Coups");

        LinearLayout groupingCard = card();
        groupingCard.setOrientation(LinearLayout.VERTICAL);
        addText(groupingCard, "Vitesse moyenne (km/h)", 16, TEXT, true);
        Spinner grouping = new Spinner(this);
        List<String> groupingOptions = Arrays.asList("Tranches de 5 minutes", "Paquets de 10 coups");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groupingOptions);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        grouping.setAdapter(adapter);
        grouping.setSelection(speedGrouping.equals("10shots") ? 1 : 0, false);
        groupingCard.addView(grouping, matchWrap());
        grouping.setOnItemSelectedListener(new SimpleSelection(position -> {
            speedGrouping = position == 1 ? "10shots" : "5minutes";
            updateSpeedChart(groupingCard, shots);
        }));
        updateSpeedChart(groupingCard, shots);
        content.addView(groupingCard, cardParams());

        addChartCard(content, "Force moyenne et maximale par tranche de 5 minutes", Arrays.asList(
                new ChartView.Series("Moyenne", doubles(forceValues), PALETTE[3]),
                new ChartView.Series("Maximum", doubles(forceMaxValues), PALETTE[4])
        ), fiveMinuteLabels, false, true, "Force brute");
        addChartCard(content, "Coups par type", typeCounts(shots), typeLabels(shots), false, false, "Coups");
        addChartCard(content, "Vitesses moyenne par type", typeSpeedSeries(shots), typeLabels(shots), false, false, "km/h");

        List<Rally> rallies = rallies(shots);
        List<String> rallyLabels = new ArrayList<>();
        List<Double> rallyCounts = new ArrayList<>();
        for (Rally rally : rallies) if (rally.count >= 2) {
            rallyLabels.add(time(rally.start));
            rallyCounts.add((double) rally.count);
        }
        addChartCard(content, "Échanges estimés — groupes de coups consécutifs", singleSeries("Coups / échange", rallyCounts, PALETTE[0]),
                rallyLabels, false, false, "Coups dans l’échange");
        addChartCard(content, "Chronologie des coups par type et vitesse", singleSeries("Vitesse (km/h)", speeds(shots), PALETTE[1]),
                shotLabels(shots), false, true, "km/h");
    }

    private void updateSpeedChart(LinearLayout chartCard, List<TennisRepository.Shot> shots) {
        List<String> labels = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        if (speedGrouping.equals("10shots")) {
            for (int start = 0; start < shots.size(); start += 10) {
                List<TennisRepository.Shot> bucket = shots.subList(start, Math.min(start + 10, shots.size()));
                labels.add("Coups " + (start + 1) + "–" + (start + bucket.size()));
                values.add(avgSpeeds(bucket));
            }
        } else if (!shots.isEmpty()) {
            long first = shots.get(0).ts;
            int count = (int) ((shots.get(shots.size() - 1).ts - first) / 300) + 1;
            List<List<TennisRepository.Shot>> buckets = new ArrayList<>();
            for (int i = 0; i < count; i++) buckets.add(new ArrayList<>());
            for (TennisRepository.Shot shot : shots) buckets.get((int) ((shot.ts - first) / 300)).add(shot);
            for (int i = 0; i < count; i++) {
                labels.add(time(first + i * 300));
                values.add(buckets.get(i).isEmpty() ? Double.NaN : avgSpeeds(buckets.get(i)));
            }
        }
        ChartView chart = new ChartView(this, "", "km/h", labels, singleSeries("Vitesse moyenne", values, PALETTE[1]),
                false, true, TEXT, MUTED, BORDER, CARD);
        if (chartCard.getChildCount() > 2) chartCard.removeViewAt(2);
        chartCard.addView(chart, new LinearLayout.LayoutParams(-1, dp(230)));
    }

    private void renderPartnerComparison() {
        addSectionTitle(content, "Comparaison par partenaire");
        Map<String, List<TennisRepository.SessionStats>> groups = partnerSessions();
        if (groups.isEmpty()) {
            addText(content, "Attribuez un partenaire à au moins une séance pour afficher les comparaisons.", 14, MUTED, false);
            return;
        }

        List<String> names = sortedNames(groups);
        List<Double> min = new ArrayList<>(), mean = new ArrayList<>(), max = new ArrayList<>();
        for (String name : names) {
            List<TennisRepository.SessionStats> sessions = groups.get(name);
            min.add(avgSessionMetric(sessions, 0));
            mean.add(avgSessionMetric(sessions, 1));
            max.add(avgSessionMetric(sessions, 2));
        }
        addChartCard(content, "Vitesses min., moyenne et max. par séance (km/h)", Arrays.asList(
                new ChartView.Series("Minimum moyen", doubles(min), PALETTE[4]),
                new ChartView.Series("Moyenne", doubles(mean), PALETTE[0]),
                new ChartView.Series("Maximum moyen", doubles(max), PALETTE[2])
        ), names, false, false, "km/h");

        Map<String, Map<Integer, Double>> distributions = partnerSpeedAverages(groups);
        for (String name : names) {
            Map<Integer, Double> bins = distributions.get(name);
            List<Integer> ordered = new ArrayList<>(bins.keySet());
            Collections.sort(ordered);
            List<String> labels = new ArrayList<>();
            List<Double> values = new ArrayList<>();
            List<Integer> colors = new ArrayList<>();
            for (int lower : ordered) {
                labels.add(lower + "–" + (lower + 4));
                values.add(bins.get(lower));
                colors.add(speedColor(lower));
            }
            addChartCard(content, "Distribution moyenne des vitesses — " + name + " (" + groups.get(name).size() + " séances)",
                    Collections.singletonList(new ChartView.Series("Coups moyens / séance", doubles(values), PALETTE[0])),
                    labels, false, false, "Coups moyens / séance", colors);
        }

        List<Double> shotCounts = new ArrayList<>(), exchangeCounts = new ArrayList<>(), shotRate = new ArrayList<>();
        for (String name : names) {
            List<TennisRepository.SessionStats> sessions = groups.get(name);
            double totalShots = 0;
            double totalExchanges = 0;
            double rateTotal = 0;
            int rateSamples = 0;
            for (TennisRepository.SessionStats session : sessions) {
                totalShots += session.count;
                totalExchanges += session.exchanges;
                if (Double.isFinite(session.shotsPerHour)) {
                    rateTotal += session.shotsPerHour;
                    rateSamples++;
                }
            }
            shotCounts.add(totalShots / sessions.size());
            exchangeCounts.add(totalExchanges / sessions.size());
            shotRate.add(rateSamples == 0 ? Double.NaN : rateTotal / rateSamples);
        }
        addChartCard(content, "Coups moyens par séance", singleSeries("Coups / séance", shotCounts, PALETTE[1]), names, true, false, "Coups / séance");
        addChartCard(content, "Échanges moyens par séance", singleSeries("Échanges / séance", exchangeCounts, PALETTE[3]), names, true, false, "Échanges / séance");
        addChartCard(content, "Coups par heure", singleSeries("Coups / heure", shotRate, PALETTE[5]), names, true, false, "Coups / heure");
        addChartCard(content, "Types de coups — part moyenne par séance", typeShareSeries(groups, names), names, false, false, "% des coups");
        addChartCard(content, "Coup droit / revers — part moyenne", handShareSeries(groups, names), names, false, false, "% des coups");
    }

    private void renderPartnerEvolution() {
        addSectionTitle(content, "Évolution par adversaire");
        Map<String, List<TennisRepository.SessionStats>> groups = partnerSessions();
        if (groups.isEmpty()) {
            addText(content, "Attribuez un partenaire à une séance pour afficher ses statistiques.", 14, MUTED, false);
            return;
        }
        List<String> names = sortedNames(groups);
        List<Double> speeds = new ArrayList<>(), rates = new ArrayList<>(), exchanges = new ArrayList<>(), lengths = new ArrayList<>();
        for (String name : names) {
            List<TennisRepository.SessionStats> sessions = groups.get(name);
            speeds.add(median(sessions, 1));
            rates.add(medianFinite(sessions, 3));
            exchanges.add(median(sessions, 4));
            lengths.add(medianFinite(sessions, 5));
        }
        addChartCard(content, "Vitesse moyenne par séance (médiane)", singleSeries("km/h", speeds, PALETTE[0]), names, true, false, "km/h");
        addChartCard(content, "Coups par heure (médiane)", singleSeries("Coups / heure", rates, PALETTE[1]), names, true, false, "Coups / heure");
        addChartCard(content, "Échanges par séance (médiane)", singleSeries("Échanges / séance", exchanges, PALETTE[3]), names, true, false, "Échanges / séance");
        addChartCard(content, "Coups moyens par échange", singleSeries("Coups / échange", lengths, PALETTE[5]), names, true, false, "Coups / échange");
    }

    private void addSectionTitle(LinearLayout target, String value) {
        TextView title = text(value, 18, TEXT, true);
        title.setPadding(0, dp(12), 0, dp(6));
        target.addView(title, matchWrap());
    }

    private void addText(LinearLayout target, String value, int size, int color, boolean bold) {
        TextView view = text(value, size, color, bold);
        view.setPadding(dp(2), dp(4), dp(2), dp(4));
        target.addView(view, matchWrap());
    }

    private void addKpi(LinearLayout container, String label, String value) {
        LinearLayout tile = card();
        tile.setOrientation(LinearLayout.VERTICAL);
        addText(tile, label, 12, MUTED, false);
        addText(tile, value, 16, ACCENT, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        container.addView(tile, params);
    }

    private void addChartCard(LinearLayout target, String title, List<ChartView.Series> series,
                              boolean horizontal, boolean line, String yTitle) {
        List<String> labels = series.isEmpty() ? new ArrayList<>() : defaultLabels(series.get(0).values.length);
        addChartCard(target, title, series, labels, horizontal, line, yTitle);
    }

    private void addChartCard(LinearLayout target, String title, List<ChartView.Series> series,
                              List<String> labels, boolean horizontal, boolean line, String yTitle) {
        addChartCard(target, title, series, labels, horizontal, line, yTitle, null);
    }

    private void addChartCard(LinearLayout target, String title, List<ChartView.Series> series,
                              List<String> labels, boolean horizontal, boolean line, String yTitle, List<Integer> barColors) {
        LinearLayout chartCard = card();
        chartCard.setOrientation(LinearLayout.VERTICAL);
        addText(chartCard, title, 15, TEXT, true);
        ChartView chart = new ChartView(this, "", yTitle, labels, series, horizontal, line, TEXT, MUTED, BORDER, CARD);
        chartCard.addView(chart, new LinearLayout.LayoutParams(-1, dp(horizontal ? Math.max(210, labels.size() * 38 + 60) : 250)));
        if (barColors != null) chart.setBarColors(barColors);
        target.addView(chartCard, cardParams());
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundRect(CARD, BORDER, 10));
        return card;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(view.getTypeface(), android.graphics.Typeface.BOLD);
        return view;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(11);
        button.setAllCaps(false);
        button.setPadding(dp(4), 0, dp(4), 0);
        return button;
    }

    private Spinner spinnerWith(String first, List<Integer> codes) {
        List<String> options = new ArrayList<>();
        options.add(first);
        for (int code : codes) options.add(typeName(code));
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private void beginSensorAction(boolean batteryOnly) {
        pendingBatteryOnly = batteryOnly;
        if (!SensorSync.hasPermissions(this)) {
            requestPermissions(SensorSync.requiredPermissions(), REQUEST_BLUETOOTH);
            return;
        }
        startSensorAction(batteryOnly);
    }

    private void startSensorAction(boolean batteryOnly) {
        setBusy(true);
        status.setText(batteryOnly ? "Lecture de la batterie..." : "Synchronisation Bluetooth...");
        SensorSync sync = new SensorSync(this);
        sync.read(batteryOnly,
                message -> runOnUiThread(() -> {
                    if (message.startsWith("Batterie :")) batteryStatus.setText(message);
                    else status.setText(message);
                }),
                result -> runOnUiThread(() -> {
                    if (result.error != null) {
                        setBusy(false);
                        status.setText("Échec Bluetooth : " + result.error);
                        if (batteryOnly) batteryStatus.setText("Batterie : lecture échouée");
                        return;
                    }
                    if (batteryOnly) {
                        status.setText("Lecture batterie terminée.");
                        setBusy(false);
                    } else {
                        uploadSensorShots(result.shots);
                    }
                }));
    }

    private void uploadSensorShots(List<TennisRepository.Shot> shots) {
        io.execute(() -> {
            try {
                repository.uploadShots(shots);
                repository.load(this);
                runOnUiThread(() -> {
                    setBusy(false);
                    updateSessionSpinner();
                    status.setText("Synchronisation terminée — " + shots.size() + " coups envoyés.");
                    showTab();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    setBusy(false);
                    status.setText("Échec de l’envoi : " + safeMessage(error));
                });
            }
        });
    }

    private void setBusy(boolean busy) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof LinearLayout) {
                LinearLayout layout = (LinearLayout) child;
                for (int j = 0; j < layout.getChildCount(); j++) {
                    View view = layout.getChildAt(j);
                    if (view instanceof Button) view.setEnabled(!busy);
                }
            }
        }
    }

    private void editPartner() {
        List<String> sessions = repository.sessions();
        if (sessions.isEmpty()) {
            Toast.makeText(this, "Aucune séance à modifier.", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout dialog = new LinearLayout(this);
        dialog.setPadding(dp(20), dp(8), dp(20), 0);
        dialog.setOrientation(LinearLayout.VERTICAL);
        Spinner session = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, sessions);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        session.setAdapter(adapter);
        int selected = sessions.indexOf(selectedSession);
        if (selected >= 0) session.setSelection(selected);
        EditText partner = new EditText(this);
        partner.setHint("Nom du partenaire");
        partner.setSingleLine(true);
        partner.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        dialog.addView(session, matchWrap());
        dialog.addView(partner, matchWrap());
        session.setOnItemSelectedListener(new SimpleSelection(position -> {
            if (position < sessions.size()) partner.setText(repository.partners.getOrDefault(sessions.get(position), ""));
        }));
        new AlertDialog.Builder(this)
                .setTitle("Modifier le partenaire")
                .setView(dialog)
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Enregistrer", (d, which) -> {
                    String date = sessions.get(session.getSelectedItemPosition());
                    String value = partner.getText().toString().trim();
                    if (value.isEmpty()) {
                        Toast.makeText(this, "Saisissez un nom de partenaire.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    status.setText("Enregistrement du partenaire...");
                    io.execute(() -> {
                        try {
                            repository.savePartner(date, value);
                            runOnUiThread(() -> {
                                status.setText("Partenaire enregistré.");
                                showTab();
                            });
                        } catch (Exception error) {
                            runOnUiThread(() -> status.setText("Échec de l’enregistrement : " + safeMessage(error)));
                        }
                    });
                }).show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_BLUETOOTH) return;
        boolean granted = grantResults.length > 0;
        for (int result : grantResults) granted &= result == PackageManager.PERMISSION_GRANTED;
        if (granted) startSensorAction(pendingBatteryOnly);
        else status.setText("Autorisez les permissions Bluetooth pour utiliser le capteur.");
    }

    private List<TennisRepository.Shot> filteredShots() {
        if (selectedSession.equals("ALL")) return repository.shots;
        return repository.shotsFor(selectedSession);
    }

    private List<TennisRepository.SessionStats> summarizeSessions(List<TennisRepository.Shot> shots) {
        Map<String, List<TennisRepository.Shot>> grouped = bySession(shots);
        List<TennisRepository.SessionStats> result = new ArrayList<>();
        for (Map.Entry<String, List<TennisRepository.Shot>> entry : grouped.entrySet()) {
            List<TennisRepository.Shot> items = entry.getValue();
            TennisRepository.SessionStats summary = new TennisRepository.SessionStats();
            summary.date = entry.getKey();
            summary.count = items.size();
            summary.minSpeed = minSpeed(items);
            summary.avgSpeed = avgSpeeds(items);
            summary.maxSpeed = maxSpeed(items);
            summary.partner = repository.partners.getOrDefault(summary.date, "");
            summary.minTs = items.get(0).ts;
            List<Rally> rallies = rallies(items);
            for (Rally rally : rallies) if (rally.count >= 2) {
                summary.exchanges++;
                summary.exchangeShots += rally.count;
            }
            summary.avgShotsPerExchange = summary.exchanges == 0 ? Double.NaN : (double) summary.exchangeShots / summary.exchanges;
            long seconds = items.get(items.size() - 1).ts - summary.minTs;
            summary.shotsPerHour = seconds <= 0 ? Double.NaN : summary.count * 3600d / seconds;
            result.add(summary);
        }
        result.sort((a, b) -> Long.compare(b.minTs, a.minTs));
        return result;
    }

    private Map<String, List<TennisRepository.Shot>> bySession(List<TennisRepository.Shot> shots) {
        Map<String, List<TennisRepository.Shot>> grouped = new TreeMap<>(Collections.reverseOrder());
        for (TennisRepository.Shot shot : shots) grouped.computeIfAbsent(shot.session(), key -> new ArrayList<>()).add(shot);
        return grouped;
    }

    private Map<String, List<TennisRepository.SessionStats>> partnerSessions() {
        Map<String, List<TennisRepository.SessionStats>> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (TennisRepository.SessionStats session : summarizeSessions(repository.shots)) {
            String name = session.partner == null ? "" : session.partner.trim();
            if (name.isEmpty()) continue;
            result.computeIfAbsent(name, key -> new ArrayList<>()).add(session);
        }
        return result;
    }

    private List<String> sortedNames(Map<String, ?> values) {
        List<String> names = new ArrayList<>(values.keySet());
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private Map<String, Map<Integer, Double>> partnerSpeedAverages(Map<String, List<TennisRepository.SessionStats>> groups) {
        Map<String, Map<Integer, Double>> result = new LinkedHashMap<>();
        int maxBin = 0;
        for (Map.Entry<String, List<TennisRepository.SessionStats>> partner : groups.entrySet()) {
            Map<String, Map<Integer, Integer>> sessions = new LinkedHashMap<>();
            for (TennisRepository.Shot shot : repository.shots) {
                if (!partner.getValue().stream().anyMatch(session -> session.date.equals(shot.session()))) continue;
                int lower = Math.floorDiv(shot.speed, 5) * 5;
                maxBin = Math.max(maxBin, lower);
                sessions.computeIfAbsent(shot.session(), key -> new HashMap<>()).merge(lower, 1, Integer::sum);
            }
            Map<Integer, Double> averages = new LinkedHashMap<>();
            for (int lower = 0; lower <= maxBin; lower += 5) {
                double total = 0;
                for (TennisRepository.SessionStats session : partner.getValue()) total += sessions.getOrDefault(session.date, Collections.emptyMap()).getOrDefault(lower, 0);
                averages.put(lower, total / partner.getValue().size());
            }
            result.put(partner.getKey(), averages);
        }
        for (Map<Integer, Double> averages : result.values()) for (int lower = 0; lower <= maxBin; lower += 5) averages.putIfAbsent(lower, 0d);
        return result;
    }

    private List<ChartView.Series> typeShareSeries(Map<String, List<TennisRepository.SessionStats>> groups, List<String> names) {
        List<Integer> codes = distinctTypes(repository.shots);
        List<ChartView.Series> result = new ArrayList<>();
        for (int index = 0; index < codes.size(); index++) {
            int code = codes.get(index);
            double[] values = new double[names.size()];
            for (int p = 0; p < names.size(); p++) {
                double total = 0;
                int count = 0;
                for (TennisRepository.SessionStats session : groups.get(names.get(p))) {
                    List<TennisRepository.Shot> shots = repository.shotsFor(session.date);
                    int matching = 0;
                    for (TennisRepository.Shot shot : shots) if (shot.type == code) matching++;
                    total += shots.isEmpty() ? 0 : matching * 100d / shots.size();
                    count++;
                }
                values[p] = count == 0 ? 0 : total / count;
            }
            result.add(new ChartView.Series(typeName(code), values, PALETTE[index % PALETTE.length]));
        }
        return result;
    }

    private List<ChartView.Series> handShareSeries(Map<String, List<TennisRepository.SessionStats>> groups, List<String> names) {
        double[] forehand = new double[names.size()];
        double[] backhand = new double[names.size()];
        for (int p = 0; p < names.size(); p++) {
            double fore = 0, back = 0;
            int count = 0;
            for (TennisRepository.SessionStats session : groups.get(names.get(p))) {
                int f = 0, b = 0;
                for (TennisRepository.Shot shot : repository.shotsFor(session.date)) {
                    if (shot.hand == 1) f++;
                    else if (shot.hand == 0) b++;
                }
                int total = f + b;
                if (total > 0) {
                    fore += f * 100d / total;
                    back += b * 100d / total;
                    count++;
                }
            }
            forehand[p] = count == 0 ? 0 : fore / count;
            backhand[p] = count == 0 ? 0 : back / count;
        }
        return Arrays.asList(new ChartView.Series("Coup droit", forehand, PALETTE[0]), new ChartView.Series("Revers", backhand, PALETTE[4]));
    }

    private double avgSessionMetric(List<TennisRepository.SessionStats> sessions, int metric) {
        double total = 0;
        for (TennisRepository.SessionStats session : sessions) {
            total += metric == 0 ? session.minSpeed : metric == 1 ? session.avgSpeed : session.maxSpeed;
        }
        return sessions.isEmpty() ? 0 : total / sessions.size();
    }

    private double median(List<TennisRepository.SessionStats> sessions, int metric) {
        List<Double> values = new ArrayList<>();
        for (TennisRepository.SessionStats session : sessions) values.add(metric == 1 ? session.avgSpeed : session.exchanges);
        return medianValues(values);
    }

    private double medianFinite(List<TennisRepository.SessionStats> sessions, int metric) {
        List<Double> values = new ArrayList<>();
        for (TennisRepository.SessionStats session : sessions) {
            double value = metric == 3 ? session.shotsPerHour : session.avgShotsPerExchange;
            if (Double.isFinite(value)) values.add(value);
        }
        return medianValues(values);
    }

    private double medianValues(List<Double> values) {
        if (values.isEmpty()) return Double.NaN;
        Collections.sort(values);
        int middle = values.size() / 2;
        return values.size() % 2 == 0 ? (values.get(middle - 1) + values.get(middle)) / 2 : values.get(middle);
    }

    private List<Rally> rallies(List<TennisRepository.Shot> shots) {
        List<TennisRepository.Shot> ordered = new ArrayList<>(shots);
        ordered.sort(Comparator.comparingLong(shot -> shot.ts));
        List<Rally> groups = new ArrayList<>();
        for (TennisRepository.Shot shot : ordered) {
            Rally last = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            double threshold = last != null && (last.lastType == 2 || shot.type == 2) ? 2.5 : 4.5;
            if (last == null || shot.ts - last.end > threshold) {
                last = new Rally();
                last.start = shot.ts;
                groups.add(last);
            }
            last.end = shot.ts;
            last.count++;
            last.lastType = shot.type;
        }
        return groups;
    }

    private List<Integer> distinctTypes(List<TennisRepository.Shot> shots) {
        List<Integer> types = new ArrayList<>();
        for (TennisRepository.Shot shot : shots) if (!types.contains(shot.type)) types.add(shot.type);
        Collections.sort(types);
        return types;
    }

    private List<ChartView.Series> typeCounts(List<TennisRepository.Shot> shots) {
        List<Integer> codes = distinctTypes(shots);
        List<String> labels = new ArrayList<>();
        double[] counts = new double[codes.size()];
        for (int i = 0; i < codes.size(); i++) {
            labels.add(typeName(codes.get(i)));
            for (TennisRepository.Shot shot : shots) if (shot.type == codes.get(i)) counts[i]++;
        }
        return Collections.singletonList(new ChartView.Series("Coups", counts, PALETTE[0]));
    }

    private List<ChartView.Series> handCounts(List<TennisRepository.Shot> shots) {
        List<Integer> codes = distinctTypes(shots);
        List<String> labels = new ArrayList<>();
        List<Double> fore = new ArrayList<>(), back = new ArrayList<>();
        for (int code : codes) {
            labels.add(typeName(code));
            double f = 0, b = 0;
            for (TennisRepository.Shot shot : shots) if (shot.type == code) {
                if (shot.hand == 1) f++;
                if (shot.hand == 0) b++;
            }
            fore.add(f);
            back.add(b);
        }
        return Arrays.asList(
                new ChartView.Series("Coup droit", doubles(fore), PALETTE[0]),
                new ChartView.Series("Revers", doubles(back), PALETTE[4]));
    }

    private List<ChartView.Series> sessionSpeedSeries(List<TennisRepository.SessionStats> sessions) {
        Collections.reverse(sessions);
        List<String> labels = new ArrayList<>();
        List<Double> averages = new ArrayList<>(), maxima = new ArrayList<>();
        for (TennisRepository.SessionStats session : sessions) {
            labels.add(session.date);
            averages.add(session.avgSpeed);
            maxima.add((double) session.maxSpeed);
        }
        return Arrays.asList(new ChartView.Series("Moyenne", doubles(averages), PALETTE[0]),
                new ChartView.Series("Maximum", doubles(maxima), PALETTE[1]));
    }

    private List<ChartView.Series> typeSpeedSeries(List<TennisRepository.Shot> shots) {
        List<Integer> codes = distinctTypes(shots);
        List<String> labels = new ArrayList<>();
        List<Double> speeds = new ArrayList<>();
        for (int code : codes) {
            labels.add(typeName(code));
            double total = 0;
            int n = 0;
            for (TennisRepository.Shot shot : shots) if (shot.type == code && shot.speed >= 0) {
                total += shot.speed;
                n++;
            }
            speeds.add(n == 0 ? Double.NaN : total / n);
        }
        return Collections.singletonList(new ChartView.Series("Vitesse moyenne", doubles(speeds), PALETTE[1]));
    }

    private List<ChartView.Series> speedDistribution(List<TennisRepository.Shot> shots) {
        Map<Integer, Double> bins = new TreeMap<>();
        for (TennisRepository.Shot shot : shots) {
            int lower = Math.floorDiv(shot.speed, 5) * 5;
            bins.merge(lower, 1d, Double::sum);
        }
        List<String> labels = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        for (Map.Entry<Integer, Double> bin : bins.entrySet()) {
            labels.add(bin.getKey() + "–" + (bin.getKey() + 4));
            values.add(bin.getValue());
        }
        return Collections.singletonList(new ChartView.Series("Coups", doubles(values), PALETTE[2]));
    }

    private List<ChartView.Series> singleSeries(String name, List<Double> values, int color) {
        return Collections.singletonList(new ChartView.Series(name, doubles(values), color));
    }

    private List<Double> speeds(List<TennisRepository.Shot> shots) {
        List<Double> result = new ArrayList<>();
        for (TennisRepository.Shot shot : shots) result.add((double) shot.speed);
        return result;
    }

    private List<String> shotLabels(List<TennisRepository.Shot> shots) {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < shots.size(); i++) labels.add(time(shots.get(i).ts));
        return labels;
    }

    private List<String> defaultLabels(int size) {
        List<String> result = new ArrayList<>();
        for (int i = 1; i <= size; i++) result.add(String.valueOf(i));
        return result;
    }

    private double[] doubles(List<Double> values) {
        double[] result = new double[values.size()];
        for (int i = 0; i < values.size(); i++) result[i] = values.get(i) == null ? Double.NaN : values.get(i);
        return result;
    }

    private double avgSpeeds(List<TennisRepository.Shot> shots) {
        if (shots.isEmpty()) return Double.NaN;
        double total = 0;
        int count = 0;
        for (TennisRepository.Shot shot : shots) if (shot.speed >= 0) {
            total += shot.speed;
            count++;
        }
        return count == 0 ? Double.NaN : total / count;
    }

    private double avgInt(List<Integer> values) {
        double total = 0;
        for (int value : values) total += value;
        return values.isEmpty() ? Double.NaN : total / values.size();
    }

    private int maxSpeed(List<TennisRepository.Shot> shots) {
        int max = 0;
        for (TennisRepository.Shot shot : shots) max = Math.max(max, shot.speed);
        return max;
    }

    private int minSpeed(List<TennisRepository.Shot> shots) {
        int min = Integer.MAX_VALUE;
        for (TennisRepository.Shot shot : shots) min = Math.min(min, shot.speed);
        return shots.isEmpty() ? 0 : min;
    }

    private List<String> typeLabels(List<TennisRepository.Shot> shots) {
        List<String> labels = new ArrayList<>();
        for (int code : distinctTypes(shots)) labels.add(typeName(code));
        return labels;
    }

    private int percentSweet(List<TennisRepository.Shot> shots) {
        if (shots.isEmpty()) return 0;
        int count = 0;
        for (TennisRepository.Shot shot : shots) if (shot.sweet == 1) count++;
        return Math.round(count * 100f / shots.size());
    }

    private String typeName(int type) {
        return repository.types.getOrDefault(type, "Type " + type);
    }

    private String time(long seconds) {
        long daySeconds = Math.floorMod(seconds, 86400);
        return String.format(Locale.ROOT, "%02d:%02d:%02d", daySeconds / 3600, (daySeconds / 60) % 60, daySeconds % 60);
    }

    private String format(double value) {
        return Double.isFinite(value) ? String.format(Locale.getDefault(), "%.1f", value) : "—";
    }

    private String safeMessage(Exception error) {
        return error.getMessage() == null ? error.toString() : error.getMessage();
    }

    private GradientDrawable roundRect(int color, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(-2, -2);
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int speedColor(int lower) {
        if (lower >= 120) return Color.rgb(112, 23, 156);
        if (lower >= 100) {
            float progress = (lower - 100) / 20f;
            return Color.HSVToColor(new float[]{360 - progress * 90, .8f, .48f - progress * .13f});
        }
        float progress = Math.max(0, lower / 100f);
        return Color.HSVToColor(new float[]{120 * (1 - progress), .75f, .48f});
    }

    private final class SimpleSelection implements android.widget.AdapterView.OnItemSelectedListener {
        private final java.util.function.IntConsumer listener;
        SimpleSelection(java.util.function.IntConsumer listener) { this.listener = listener; }
        @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { listener.accept(position); }
        @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
    }

    private final class NavIconView extends View {
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String icon;
        private int tint;

        NavIconView(String icon, int tint) {
            super(MainActivity.this);
            this.icon = icon;
            this.tint = tint;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setTint(int tint) {
            this.tint = tint;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            canvas.save();
            canvas.translate(getWidth() / 2f - 12 * density, getHeight() / 2f - 12 * density);
            canvas.scale(density, density);
            iconPaint.setColor(tint);
            iconPaint.setStrokeWidth(1.8f);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            iconPaint.setStrokeJoin(Paint.Join.ROUND);
            iconPaint.setStyle(Paint.Style.STROKE);

            switch (icon) {
                case "dashboard":
                    canvas.drawRoundRect(3, 3, 10, 10, 1.5f, 1.5f, iconPaint);
                    canvas.drawRoundRect(14, 3, 21, 10, 1.5f, 1.5f, iconPaint);
                    canvas.drawRoundRect(3, 14, 10, 21, 1.5f, 1.5f, iconPaint);
                    canvas.drawRoundRect(14, 14, 21, 21, 1.5f, 1.5f, iconPaint);
                    break;
                case "analysis":
                    canvas.drawLine(4, 20, 4, 4, iconPaint);
                    canvas.drawLine(4, 20, 21, 20, iconPaint);
                    Path analysis = new Path();
                    analysis.moveTo(6, 16);
                    analysis.lineTo(10, 12);
                    analysis.lineTo(13, 14);
                    analysis.lineTo(19, 7);
                    canvas.drawPath(analysis, iconPaint);
                    canvas.drawCircle(19, 7, 1.5f, iconPaint);
                    break;
                case "partners":
                    canvas.drawCircle(8, 8, 3, iconPaint);
                    canvas.drawCircle(17, 8, 3, iconPaint);
                    canvas.drawArc(new RectF(2.5f, 12, 13.5f, 21), 180, 180, false, iconPaint);
                    canvas.drawArc(new RectF(11.5f, 12, 22.5f, 21), 180, 180, false, iconPaint);
                    break;
                case "evolution":
                    Path evolution = new Path();
                    evolution.moveTo(3, 18);
                    evolution.lineTo(9, 12);
                    evolution.lineTo(13, 15);
                    evolution.lineTo(21, 6);
                    canvas.drawPath(evolution, iconPaint);
                    canvas.drawLine(15, 6, 21, 6, iconPaint);
                    canvas.drawLine(21, 6, 21, 12, iconPaint);
                    break;
                case "edit":
                    canvas.drawLine(5, 19, 17, 7, iconPaint);
                    canvas.drawLine(4, 20, 8, 19, iconPaint);
                    canvas.drawLine(17, 7, 19, 5, iconPaint);
                    canvas.drawLine(18, 8, 20, 6, iconPaint);
                    canvas.drawLine(17, 5, 20, 8, iconPaint);
                    break;
                default:
                    break;
            }
            canvas.restore();
        }
    }

    private static final class Rally {
        long start;
        long end;
        int count;
        int lastType;
    }
}
