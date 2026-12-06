package com.aoto.kidstvlock;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** 夜间深蓝背景：深海蓝渐变 + 星光 + 月亮 + 远处的云。 */
public class DecorView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public DecorView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();

        paint.setShader(new LinearGradient(0, 0, w * 0.2f, h,
                new int[]{Color.parseColor("#0A1224"), Color.parseColor("#112440"), Color.parseColor("#0A1526")},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        // 低饱和的深海色块
        blob(canvas, w * 0.12f, h * 0.10f, w * 0.22f, "#16305A", 0.35f);
        blob(canvas, w * 0.94f, h * 0.34f, w * 0.22f, "#1A2A55", 0.30f);
        blob(canvas, w * 0.70f, h * 0.98f, w * 0.28f, "#103246", 0.30f);

        // 星空
        int[][] stars = {
                {4, 10}, {11, 4}, {18, 22}, {25, 8}, {33, 15}, {41, 5}, {49, 26}, {57, 11},
                {64, 18}, {71, 6}, {78, 24}, {85, 13}, {92, 6}, {96, 30}, {8, 34}, {15, 46},
                {22, 62}, {29, 84}, {38, 70}, {46, 92}, {53, 55}, {60, 82}, {67, 68}, {74, 90},
                {81, 58}, {88, 76}, {95, 88}, {3, 66}, {35, 38}, {58, 36}, {76, 44}, {90, 50}
        };
        for (int i = 0; i < stars.length; i++) {
            int[] s = stars[i];
            float x = w * s[0] / 100f, y = h * s[1] / 100f;
            paint.setColor(Color.parseColor(i % 3 == 0 ? "#BFD6FF" : "#8FA8D8"));
            paint.setAlpha(i % 4 == 0 ? 190 : 110);
            canvas.drawCircle(x, y, w * (i % 5 == 0 ? 0.0026f : 0.0016f), paint);
        }
        paint.setAlpha(255);

        // 月亮 + 光晕
        // 白天太阳 / 夜里月亮
        float cx = w * 0.53f, cy = h * 0.050f, r = h * 0.031f;
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        boolean day = hour >= 6 && hour < 18;
        if (day) {
            paint.setShader(new RadialGradient(cx, cy, r * 3.0f,
                    new int[]{Color.parseColor("#45FFCC66"), Color.parseColor("#00FFCC66")},
                    null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r * 3.0f, paint);
            paint.setShader(null);
            paint.setColor(Color.parseColor("#FFD479"));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setColor(Color.parseColor("#FFE9B0"));
            canvas.drawCircle(cx, cy, r * 0.72f, paint);
            paint.setColor(Color.parseColor("#FFC65C"));
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * i / 6.0;
                float x1 = cx + (float) Math.cos(a) * r * 1.35f;
                float y1 = cy + (float) Math.sin(a) * r * 1.35f;
                float x2 = cx + (float) Math.cos(a) * r * 1.75f;
                float y2 = cy + (float) Math.sin(a) * r * 1.75f;
                canvas.drawLine(x1, y1, x2, y2, paint);
            }
        } else {
            paint.setShader(new RadialGradient(cx, cy, r * 2.1f,
                    new int[]{Color.parseColor("#33FFE9C8"), Color.parseColor("#00FFE9C8")},
                    null, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r * 2.1f, paint);
            paint.setShader(null);
            paint.setColor(Color.parseColor("#F6E9C4"));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setColor(Color.parseColor("#0F1F38"));
            canvas.drawCircle(cx - r * 0.40f, cy - r * 0.30f, r * 0.74f, paint);
        }

        // 云
        cloud(canvas, w * 0.05f, h * 0.975f, w * 0.10f, "#16294A", 60);
        cloud(canvas, w * 0.32f, h * 0.995f, w * 0.08f, "#152744", 55);
        cloud(canvas, w * 0.82f, h * 0.965f, w * 0.09f, "#16294A", 55);

        paint.setStyle(Paint.Style.FILL);
    }

    private void blob(Canvas c, float x, float y, float r, String color, float alpha) {
        paint.setShader(new RadialGradient(x, y, r, Color.parseColor(color), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        paint.setAlpha((int) (255 * alpha));
        c.drawCircle(x, y, r, paint);
        paint.setShader(null);
        paint.setAlpha(255);
    }

    private void cloud(Canvas c, float x, float y, float unit, String color, int alpha) {
        paint.setColor(Color.parseColor(color));
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, unit * 0.55f, paint);
        c.drawCircle(x + unit * 0.6f, y + unit * 0.05f, unit * 0.42f, paint);
        c.drawCircle(x - unit * 0.6f, y + unit * 0.09f, unit * 0.36f, paint);
        paint.setAlpha(255);
    }
}
