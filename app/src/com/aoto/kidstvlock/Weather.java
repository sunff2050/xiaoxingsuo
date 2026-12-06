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
                    + "&current=temperature_2m,weather_code,wind_speed_10m,wind_direction_10m"
                    + "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1"
                    + "&timezone=Asia%2FShanghai";
    private static final String WTTR = "https://wttr.in/Nanjing?format=%c+%t&lang=zh-cn";
    /** 空气质量（open-meteo 的独立域名，同样免费、无需密钥） */
    private static final String AIR_QUALITY =
            "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=32.06&longitude=118.80"
                    + "&current=pm2_5&timezone=Asia%2FShanghai";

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
                // 空气质量单独一个接口，取不到不影响其余字段
                if (r != null && r.ok && (r.air == null || r.air.length() == 0)) fillAir(r);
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

            // 当天最高 / 最低
            JSONObject daily = o.optJSONObject("daily");
            if (daily != null) {
                org.json.JSONArray hi = daily.optJSONArray("temperature_2m_max");
                org.json.JSONArray lo = daily.optJSONArray("temperature_2m_min");
                if (hi != null && hi.length() > 0)
                    r.high = String.valueOf((int) Math.round(hi.optDouble(0)));
                if (lo != null && lo.length() > 0)
                    r.low = String.valueOf((int) Math.round(lo.optDouble(0)));
            }

            // 风向 + 风力（km/h 转蒲福风级）
            int deg = cur.optInt("wind_direction_10m", -1);
            double kmh = cur.optDouble("wind_speed_10m", -1);
            if (deg >= 0 && kmh >= 0) r.win = windDir(deg) + " " + windLevel(kmh) + "级";
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** 空气质量：PM2.5 分档，取不到就留空 */
    private static void fillAir(Result r) {
        try {
            JSONObject o = new JSONObject(get(AIR_QUALITY, 6000));
            JSONObject cur = o.optJSONObject("current");
            if (cur == null) return;
            double pm = cur.optDouble("pm2_5", -1);
            if (pm < 0) return;
            r.air = pm25Level(pm);
        } catch (Exception e) {
            Log.w(TAG, "空气质量失败: " + e.getClass().getSimpleName());
        }
    }

    private static String windDir(int deg) {
        String[] dirs = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};
        int idx = (int) Math.round(((deg % 360) / 45.0)) % 8;
        return dirs[idx];
    }

    private static int windLevel(double kmh) {
        double[] up = {1, 6, 12, 20, 29, 39, 50, 62, 75, 89, 103, 118};
        for (int i = 0; i < up.length; i++) if (kmh < up[i]) return i;
        return 12;
    }

    private static String pm25Level(double pm) {
        if (pm <= 35) return "优";
        if (pm <= 75) return "良";
        if (pm <= 115) return "轻度污染";
        if (pm <= 150) return "中度污染";
        if (pm <= 250) return "重度污染";
        return "严重污染";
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
