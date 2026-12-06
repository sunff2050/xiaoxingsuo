package com.aoto.kidstvlock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 天气图标（自绘，不依赖图片资源）：晴/多云/阴/雨/雷/雪/雾/沙尘/冰雹 */
public class WeatherIconView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String key = "yun";

    public WeatherIconView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void setKey(String k) {
        if (k == null || k.length() == 0) k = "yun";
        if (!k.equals(key)) {
            key = k;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float u = Math.min(w, h);
        float cx = w * 0.5f, cy = h * 0.46f;

        int sun = Color.parseColor("#FFD36B");
        int cloud = Color.parseColor("#B7CDF0");
        int cloudDark = Color.parseColor("#8FA7CC");
        int drop = Color.parseColor("#7FB3FF");
        int white = Color.parseColor("#F2F6FF");

        if (key.equals("qing")) {
            drawSun(canvas, cx, cy, u * 0.26f, sun, u);
        } else if (key.equals("yun")) {
            drawSun(canvas, cx - u * 0.17f, cy - u * 0.16f, u * 0.17f, sun, u * 0.7f);
            drawCloud(canvas, cx + u * 0.06f, cy + u * 0.08f, u * 0.46f, cloud);
        } else if (key.equals("yin")) {
            drawCloud(canvas, cx, cy - u * 0.06f, u * 0.50f, cloudDark);
        } else if (key.equals("yu")) {
            drawCloud(canvas, cx, cy - u * 0.12f, u * 0.48f, cloud);
            p.setColor(drop);
            p.setStrokeWidth(u * 0.05f);
            for (int i = -1; i <= 1; i++) {
                float x = cx + i * u * 0.20f;
                canvas.drawLine(x, cy + u * 0.22f, x - u * 0.05f, cy + u * 0.38f, p);
            }
        } else if (key.equals("lei")) {
            drawCloud(canvas, cx, cy - u * 0.14f, u * 0.48f, cloudDark);
            p.setColor(Color.parseColor("#FFD36B"));
            Path bolt = new Path();
            bolt.moveTo(cx + u * 0.02f, cy + u * 0.10f);
            bolt.lineTo(cx - u * 0.10f, cy + u * 0.30f);
            bolt.lineTo(cx + u * 0.01f, cy + u * 0.30f);
            bolt.lineTo(cx - u * 0.06f, cy + u * 0.50f);
            bolt.lineTo(cx + u * 0.14f, cy + u * 0.24f);
            bolt.lineTo(cx + u * 0.03f, cy + u * 0.24f);
            bolt.lineTo(cx + u * 0.12f, cy + u * 0.10f);
            bolt.close();
            canvas.drawPath(bolt, p);
        } else if (key.equals("xue")) {
            drawCloud(canvas, cx, cy - u * 0.12f, u * 0.48f, cloud);
            p.setColor(white);
            for (int i = -1; i <= 1; i++) {
                float x = cx + i * u * 0.19f;
                float y = cy + u * 0.28f + (i == 0 ? u * 0.04f : 0);
                canvas.drawCircle(x, y, u * 0.045f, p);
            }
        } else if (key.equals("wu")) {
            drawCloud(canvas, cx, cy - u * 0.16f, u * 0.48f, cloudDark);
            p.setColor(Color.parseColor("#C3D3EC"));
            p.setStrokeWidth(u * 0.045f);
            for (int i = 0; i < 3; i++) {
                float y = cy + u * 0.18f + i * u * 0.11f;
                canvas.drawLine(cx - u * 0.26f, y, cx + u * 0.26f, y, p);
            }
        } else if (key.equals("shachen")) {
            drawSun(canvas, cx - u * 0.08f, cy - u * 0.12f, u * 0.16f, Color.parseColor("#E8C58A"), u * 0.7f);
            p.setColor(Color.parseColor("#C9A87C"));
            p.setStrokeWidth(u * 0.04f);
            for (int i = 0; i < 3; i++) {
                float y = cy + u * 0.20f + i * u * 0.10f;
                canvas.drawLine(cx - u * 0.28f, y, cx + u * 0.20f + i * u * 0.03f, y, p);
            }
        } else if (key.equals("bingbao")) {
            drawCloud(canvas, cx, cy - u * 0.14f, u * 0.48f, cloudDark);
            p.setColor(white);
            canvas.drawCircle(cx - u * 0.16f, cy + u * 0.26f, u * 0.05f, p);
            canvas.drawCircle(cx + u * 0.02f, cy + u * 0.36f, u * 0.05f, p);
            canvas.drawCircle(cx + u * 0.18f, cy + u * 0.24f, u * 0.05f, p);
        } else {
            drawCloud(canvas, cx, cy, u * 0.50f, cloud);
        }
    }

    private void drawSun(Canvas c, float x, float y, float r, int color, float rayLen) {
        p.setColor(color);
        c.drawCircle(x, y, r, p);
        p.setStrokeWidth(r * 0.16f);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * i / 4.0;
            float x1 = x + (float) Math.cos(a) * r * 1.32f;
            float y1 = y + (float) Math.sin(a) * r * 1.32f;
            float x2 = x + (float) Math.cos(a) * r * (1.32f + rayLen / (r * 3f));
            float y2 = y + (float) Math.sin(a) * r * (1.32f + rayLen / (r * 3f));
            c.drawLine(x1, y1, x2, y2, p);
        }
    }

    private void drawCloud(Canvas c, float x, float y, float size, int color) {
        p.setColor(color);
        float r1 = size * 0.42f;
        c.drawCircle(x, y, r1, p);
        c.drawCircle(x - size * 0.40f, y + size * 0.10f, size * 0.30f, p);
        c.drawCircle(x + size * 0.42f, y + size * 0.12f, size * 0.27f, p);
        c.drawRect(x - size * 0.40f, y + size * 0.06f, x + size * 0.42f, y + size * 0.40f, p);
        c.drawCircle(x - size * 0.16f, y - size * 0.20f, size * 0.24f, p);
    }
}
