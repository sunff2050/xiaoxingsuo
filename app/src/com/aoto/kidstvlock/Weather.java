package com.aoto.kidstvlock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 天气：默认走免费的公共接口（open-meteo / wttr.in），不需要任何密钥；
 * 如果填了 PROXY，则优先走自己的天气代理以拿到完整天气卡（温度区间 / 风向 / 空气质量）。
 * 同时把 HTTP 响应头里的服务器时间交给 TimeSync 校准电视时间（不需要 root）。
 */
public class Weather {

    private static final String TAG = "KidTvWeather";

    // 天气代理基址（可选）：留空就直接用下面的公共接口。
    // 想显示完整天气卡，可填自己的代理，比如 "https://你的域名/api/weather/today?city="，
    // 要求返回 JSON：ok / city / wea / icon / tem / temHigh / temLow / airLevel / win / winSpeed。
    private static final String PROXY = "";

    private static final String CITY = "南京";
    private static final String OPEN_METEO =
            "https://api.open-meteo.com/v1/forecast?latitude=32.06&longitude=118.80"
                    + "&current=temperature_2m,weather_code&timezone=Asia%2FShanghai";
    private static final String WTTR = "https://wttr.in/Nanjing?format=%c+%t&lang=zh-cn";

    /** 渲染天气卡片需要的东西 */
    public static class Result {
        public String city = "南京";
        public String tem = "";
        public String wea = "";
        public String icon = "yun";   // qing/yun/yin/yu/lei/xue/wu/shachen/bingbao
        public String high = "";
        public String low = "";
        public String air = "";
        public String win = "";
        public boolean ok = false;
    }

    public interface Callback { void onResult(Result r); }

    public static void refresh(final Context ctx, final Prefs prefs, final Callback cb) {
        new Thread(new Runnable() {
            public void run() {
                Result r = null;
                if (PROXY.length() > 0) {
                    for (int attempt = 0; attempt < 2 && (r == null || !r.ok); attempt++) {
                        try {
                            r = parseProxy(get(PROXY + encode(CITY), 8000));
                        } catch (Exception e) {
                            Log.w(TAG, "天气代理失败: " + e.getClass().getSimpleName());
                        }
                    }
                }
                if (r == null || !r.ok) {
                    try {
                        r = parseOpenMeteo(get(OPEN_METEO, 8000));
                    } catch (Exception e) {
                        Log.w(TAG, "open-meteo 失败: " + e.getClass().getSimpleName());
                    }
                }
                if (r == null || !r.ok) {
                    try {
                        r = parseWttr(get(WTTR, 8000));
                    } catch (Exception e) {
                        Log.w(TAG, "wttr 失败: " + e.getClass().getSimpleName());
                    }
                }
                final Result result = r;
                if (result != null && result.ok && prefs != null) {
                    prefs.setWeather(result.city + " " + result.tem + "°C " + result.wea
                            + "|" + result.icon + "|" + result.high + "|" + result.low
                            + "|" + result.air + "|" + result.win,
                            System.currentTimeMillis());
                }
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() { if (cb != null) cb.onResult(result); }
                });
            }
        }).start();
    }

    private static String encode(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** 缓存串："南京 22°C 多云|yun|29|16|良|西北风 2级" */
    public static Result fromCache(String s) {
        if (s == null || s.length() == 0) return null;
        String[] p = s.split("\\|");
        Result r = new Result();
        r.ok = true;
        String head = p[0].trim();
        String[] hp = head.split(" ");
        if (hp.length >= 2) r.city = hp[0];
        for (int i = 1; i < hp.length; i++) {
            String t = hp[i];
            if (t.endsWith("°C")) { r.tem = t.substring(0, t.length() - 2); break; }
        }
        int sp = head.lastIndexOf(' ');
        if (sp >= 0) r.wea = head.substring(sp + 1);
        if (p.length > 1) r.icon = p[1];
        if (p.length > 2) r.high = p[2];
        if (p.length > 3) r.low = p[3];
        if (p.length > 4) r.air = p[4];
        if (p.length > 5) r.win = p[5];
        return r;
    }

    /** 自建代理 /today 的归一化返回：city/wea/icon/tem/temHigh/temLow/airLevel/win/winSpeed */
    private static Result parseProxy(String body) {
        if (body == null) return null;
        try {
            JSONObject o = new JSONObject(body);
            if (!o.optBoolean("ok", false)) {
                Log.w(TAG, "代理返回失败: " + o.optString("error", "unknown"));
                return null;
            }
            String city = o.optString("city", "");
            String tem = o.optString("tem", "");
            if (city.length() == 0 || tem.length() == 0) return null;
            Result r = new Result();
            r.ok = true;
            r.city = city;
            r.tem = tem.contains(".") ? tem.substring(0, tem.indexOf('.')) : tem;
            r.wea = o.optString("wea", "");
            String img = o.optString("icon", "");
            r.icon = img.length() > 0 ? img : guessIcon(r.wea);
            r.high = o.optString("temHigh", "");
            r.low = o.optString("temLow", "");
            r.air = o.optString("airLevel", "");
            String win = o.optString("win", "");
            String speed = o.optString("winSpeed", "");
            r.win = (win + (speed.length() > 0 ? " " + speed : "")).trim();
            return r;
        } catch (Exception e) {
            Log.w(TAG, "解析代理返回失败: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static Result parseOpenMeteo(String body) {
        if (body == null) return null;
        try {
            JSONObject o = new JSONObject(body);
            JSONObject cur = o.optJSONObject("current");
            if (cur == null) return null;
            Result r = new Result();
            r.ok = true;
            r.city = CITY;
            r.tem = String.valueOf((int) Math.round(cur.optDouble("temperature_2m")));
            int code = cur.optInt("weather_code");
            r.wea = codeToChinese(code);
            r.icon = codeToIcon(code);
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    private static Result parseWttr(String body) {
        if (body == null) return null;
        body = body.trim().replace("Nanjing:", "").trim();
        if (body.length() == 0 || body.toLowerCase().contains("unknown")) return null;
        Result r = new Result();
        r.ok = true;
        r.city = CITY;
        r.tem = body.replaceAll("[^0-9+-]", "");
        String word = body.replaceAll("[0-9+°CF\\s]", "");
        r.wea = word.length() > 0 ? word : "多云";
        r.icon = guessIcon(r.wea);
        return r;
    }

    public static String guessIcon(String wea) {
        if (wea == null) return "yun";
        if (wea.contains("雷")) return "lei";
        if (wea.contains("雪") || wea.contains("冰")) return "xue";
        if (wea.contains("雨")) return "yu";
        if (wea.contains("雾") || wea.contains("霾")) return "wu";
        if (wea.contains("沙") || wea.contains("尘")) return "shachen";
        if (wea.contains("阴")) return "yin";
        if (wea.contains("晴")) return "qing";
        return "yun";
    }

    private static String codeToIcon(int code) {
        switch (code) {
            case 0: case 1: return "qing";
            case 2: return "yun";
            case 3: return "yin";
            case 45: case 48: return "wu";
            case 51: case 53: case 55: case 56: case 57: return "yu";
            case 61: case 63: case 65: case 66: case 67: return "yu";
            case 71: case 73: case 75: case 77: case 85: case 86: return "xue";
            case 80: case 81: case 82: return "yu";
            case 95: case 96: case 99: return "lei";
            default: return "yun";
        }
    }

    private static String codeToChinese(int code) {
        switch (code) {
            case 0: return "晴";
            case 1: return "晴间多云";
            case 2: return "多云";
            case 3: return "阴";
            case 45: case 48: return "雾";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: return "冻雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 66: case 67: return "冻雨";
            case 71: return "小雪";
            case 73: return "中雪";
            case 75: return "大雪";
            case 77: return "雪粒";
            case 80: case 81: case 82: return "阵雨";
            case 85: case 86: return "阵雪";
            case 95: return "雷阵雨";
            case 96: case 99: return "雷暴";
            default: return "多云";
        }
    }

    private static String get(String urlStr, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KidTvLock");
        conn.setInstanceFollowRedirects(true);
        String dateHeader = conn.getHeaderField("Date");
        if (dateHeader != null) TimeSync.offerServerDate(dateHeader);
        InputStream in = conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        conn.disconnect();
        return new String(bos.toByteArray(), "UTF-8");
    }
}
