package com.coollang.tennis.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class ChartView extends View {
    static final class Series {
        final String name;
        final double[] values;
        final int color;

        Series(String name, double[] values, int color) {
            this.name = name;
            this.values = values;
            this.color = color;
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String title;
    private final String yTitle;
    private final List<String> labels;
    private final List<Series> series;
    private final boolean horizontal;
    private final boolean line;
    private final int textColor;
    private final int mutedColor;
    private final int gridColor;
    private final int cardColor;
    private final double maxValue;
    private List<Integer> barColors;
    private int selectedIndex = -1;

    ChartView(Context context, String title, String yTitle, List<String> labels, List<Series> series,
              boolean horizontal, boolean line, int textColor, int mutedColor, int gridColor, int cardColor) {
        super(context);
        this.title = title;
        this.yTitle = yTitle;
        this.labels = labels == null ? new ArrayList<>() : labels;
        this.series = series == null ? new ArrayList<>() : series;
        this.horizontal = horizontal;
        this.line = line;
        this.textColor = textColor;
        this.mutedColor = mutedColor;
        this.gridColor = gridColor;
        this.cardColor = cardColor;
        double maximum = 0;
        for (Series item : this.series) for (double value : item.values) if (Double.isFinite(value)) maximum = Math.max(maximum, value);
        this.maxValue = maximum <= 0 ? 1 : maximum * 1.12;
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    void setBarColors(List<Integer> colors) {
        barColors = colors;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        float pad = dp(12);
        float titleHeight = dp(24);
        float legendHeight = series.size() > 1 ? dp(28) : 0;
        drawText(canvas, title, pad, pad + dp(14), textColor, dp(14), true);

        if (labels.isEmpty() || series.isEmpty()) {
            drawText(canvas, "Aucune donnée à afficher", pad, pad + titleHeight + dp(20), mutedColor, dp(13), false);
            return;
        }
        if (horizontal) drawHorizontal(canvas, width, height, pad, titleHeight, legendHeight);
        else drawVertical(canvas, width, height, pad, titleHeight, legendHeight);
        if (legendHeight > 0) drawLegend(canvas, width, height, pad);
    }

    private void drawVertical(Canvas canvas, float width, float height, float pad, float titleHeight, float legendHeight) {
        float left = pad + dp(34);
        float right = width - pad;
        float top = pad + titleHeight;
        float bottom = height - pad - legendHeight - dp(28);
        if (bottom <= top || right <= left) return;
        drawYAxis(canvas, left, right, top, bottom);

        int count = Math.max(labels.size(), 1);
        float groupWidth = (right - left) / count;
        for (int i = 0; i < count; i++) {
            float center = left + groupWidth * (i + .5f);
            if (line) {
                for (Series item : series) {
                    if (i >= item.values.length || !Double.isFinite(item.values[i])) continue;
                    if (i > 0 && i - 1 < item.values.length && Double.isFinite(item.values[i - 1])) {
                        float previousX = left + groupWidth * (i - .5f);
                        float previousY = valueY(item.values[i - 1], top, bottom);
                        paint.setColor(item.color);
                        paint.setStrokeWidth(dp(2));
                        canvas.drawLine(previousX, previousY, center, valueY(item.values[i], top, bottom), paint);
                    }
                    paint.setColor(item.color);
                    canvas.drawCircle(center, valueY(item.values[i], top, bottom), dp(3), paint);
                }
            } else {
                float slotWidth = groupWidth * .72f / Math.max(series.size(), 1);
                for (int j = 0; j < series.size(); j++) {
                    Series item = series.get(j);
                    if (i >= item.values.length || !Double.isFinite(item.values[i])) continue;
                    float x = center - slotWidth * series.size() / 2 + slotWidth * j;
                    float y = valueY(item.values[i], top, bottom);
                    paint.setColor(barColors != null && i < barColors.size() ? barColors.get(i) : item.color);
                    canvas.drawRect(x, y, x + slotWidth * .86f, bottom, paint);
                }
            }
            if (count <= 12 || i % Math.max(1, count / 8) == 0) {
                drawTextCentered(canvas, abbreviate(labels.get(i), 12), center, bottom + dp(17), mutedColor, dp(9), false);
            }
        }
    }

    private void drawHorizontal(Canvas canvas, float width, float height, float pad, float titleHeight, float legendHeight) {
        float left = pad + dp(112);
        float right = width - pad - dp(30);
        float top = pad + titleHeight;
        float bottom = height - pad - legendHeight;
        if (bottom <= top || right <= left) return;
        float rowHeight = (bottom - top) / Math.max(labels.size(), 1);
        for (int tick = 0; tick <= 4; tick++) {
            float x = left + (right - left) * tick / 4f;
            paint.setColor(gridColor);
            paint.setStrokeWidth(dp(1));
            canvas.drawLine(x, top, x, bottom, paint);
            drawTextCentered(canvas, String.format(Locale.getDefault(), "%.0f", maxValue * tick / 1.12 / 4), x, bottom + dp(14), mutedColor, dp(9), false);
        }
        for (int i = 0; i < labels.size(); i++) {
            float y = top + rowHeight * (i + .5f);
            drawText(canvas, abbreviate(labels.get(i), 18), pad, y + dp(4), mutedColor, dp(10), false);
            Series item = series.get(0);
            if (i >= item.values.length || !Double.isFinite(item.values[i])) continue;
            float barWidth = (float) Math.max(0, item.values[i] / maxValue) * (right - left);
            paint.setColor(item.color);
            canvas.drawRoundRect(left, y - rowHeight * .28f, left + barWidth, y + rowHeight * .28f, dp(4), dp(4), paint);
            if (selectedIndex == i) drawText(canvas, String.format(Locale.getDefault(), "%.1f", item.values[i]), Math.min(left + barWidth + dp(4), right - dp(20)), y + dp(4), textColor, dp(10), true);
        }
    }

    private void drawYAxis(Canvas canvas, float left, float right, float top, float bottom) {
        for (int tick = 0; tick <= 4; tick++) {
            float y = bottom - (bottom - top) * tick / 4f;
            paint.setColor(gridColor);
            paint.setStrokeWidth(dp(1));
            canvas.drawLine(left, y, right, y, paint);
            drawText(canvas, String.format(Locale.getDefault(), "%.0f", maxValue * tick / 1.12 / 4), dp(2), y + dp(3), mutedColor, dp(9), false);
        }
        if (!yTitle.isEmpty()) {
            canvas.save();
            canvas.rotate(-90, dp(9), (top + bottom) / 2);
            drawTextCentered(canvas, yTitle, dp(9), (top + bottom) / 2, mutedColor, dp(9), false);
            canvas.restore();
        }
    }

    private void drawLegend(Canvas canvas, float width, float height, float pad) {
        float x = pad;
        float y = height - dp(7);
        for (Series item : series) {
            paint.setColor(item.color);
            canvas.drawCircle(x + dp(4), y - dp(5), dp(4), paint);
            String label = abbreviate(item.name, 17);
            drawText(canvas, label, x + dp(12), y, mutedColor, dp(9), false);
            x += dp(20) + measure(label, dp(9)) + dp(12);
            if (x > width - dp(60)) break;
        }
    }

    private float valueY(double value, float top, float bottom) {
        return bottom - (float) Math.max(0, Math.min(1, value / maxValue)) * (bottom - top);
    }

    private void drawText(Canvas canvas, String text, float x, float y, int color, float size, boolean bold) {
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT);
        canvas.drawText(text, x, y, paint);
    }

    private void drawTextCentered(Canvas canvas, String text, float x, float y, int color, float size, boolean bold) {
        drawText(canvas, text, x - measure(text, size) / 2, y, color, size, bold);
    }

    private float measure(String text, float size) {
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    private String abbreviate(String text, int limit) {
        if (text == null || text.length() <= limit) return text == null ? "" : text;
        return text.substring(0, Math.max(0, limit - 1)) + "…";
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        if (event.getAction() == android.view.MotionEvent.ACTION_UP && horizontal) {
            selectedIndex = labels.isEmpty() ? -1 : Math.max(0, Math.min(labels.size() - 1,
                    (int) (event.getY() / Math.max(1, getHeight()) * labels.size())));
            performClick();
            invalidate();
            return true;
        }
        return true;
    }
}
