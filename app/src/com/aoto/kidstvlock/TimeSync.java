package com.aoto.kidstvlock;

import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 时间校准：电视断电久了系统时间会归零（比如回到 2009-01-01），
 * 这里用 HTTP 响应头里的服务器时间，配合 SystemClock.elapsedRealtime()
 * （开机后单调递增、不受系统时间跳变影响）做锚点，
 * 等于开机后自动校时，且系统时间被改也不会影响显示（不需要 root）。
 */
public class TimeSync {

    private static final String TAG = "KidTvTime";

    private static volatile boolean synced = false;
    private static volatile long anchorServerMs = 0L;    // 锚点：服务器时间
    private static volatile long anchorElapsedMs = 0L;   // 锚点：elapsedRealtime
    private static volatile long lastSyncAt = 0L;

    private static final SimpleDateFormat HTTP_DATE =
            new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);

    static {
        HTTP_DATE.setTimeZone(TimeZone.getTimeZone("GMT"));
    }

    public static boolean isSynced() {
        return synced;
    }

    /** 当前（校准后的）时间戳：单调递增，不受系统时间被改影响 */
    public static long now() {
        if (synced) {
            long e = android.os.SystemClock.elapsedRealtime();
            return anchorServerMs + (e - anchorElapsedMs);
        }
        return System.currentTimeMillis();
    }

    public static Date nowDate() {
        return new Date(now());
    }

    /** 与系统时间的差值（毫秒），仅用于日志/兼容 */
    public static long offset() {
        return now() - System.currentTimeMillis();
    }

    public static long lastSyncAt() {
        return lastSyncAt;
    }

    /** 收到 HTTP 的 Date 头就喂进来 */
    public static synchronized void offerServerDate(String header) {
        if (header == null) return;
        try {
            Date server = HTTP_DATE.parse(header);
            long serverMs = server.getTime() + 500L;   // Date 头只到整秒，取中点
            long elapsed = android.os.SystemClock.elapsedRealtime();
            if (!synced || Math.abs(serverMs - now()) > 2000L) {
                anchorServerMs = serverMs;
                anchorElapsedMs = elapsed;
                synced = true;
                lastSyncAt = System.currentTimeMillis();
                Log.i(TAG, "校时成功 -> " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                        Locale.CHINA).format(new Date(serverMs)));
            }
        } catch (Exception e) {
            Log.w(TAG, "解析 Date 头失败: " + e.getClass().getSimpleName());
        }
    }

    /** 主动拿一次服务器时间（读响应头 Date），失败返回 false */
    public static boolean syncNow() {
        String[] probes = {
                "https://www.baidu.com/",
                "https://api.open-meteo.com/v1/forecast?latitude=32.06&longitude=118.80&current=temperature_2m",
                "https://www.bing.com/"
        };
        for (String u : probes) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KidTvLock");
                conn.setInstanceFollowRedirects(true);
                String d = conn.getHeaderField("Date");
                if (d != null) {
                    offerServerDate(d);
                    if (synced) return true;
                }
                try {
                    InputStream in = conn.getInputStream();
                    in.close();
                } catch (Exception ignored) {
                }
            } catch (Exception e) {
                Log.w(TAG, "校时探测失败: " + e.getClass().getSimpleName());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return synced;
    }
}
