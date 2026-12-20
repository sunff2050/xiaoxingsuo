package com.aoto.kidstvlock;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 小星锁的配置存储。
 * 密码用 1~6 的字符序列表示（对应 返回/菜单/方向上/方向下/方向左/方向右 六个键）。
 */
public class Prefs {

    public static final String SYMBOL_BACK = "1";
    public static final String SYMBOL_MENU = "2";
    public static final String SYMBOL_UP = "3";
    public static final String SYMBOL_DOWN = "4";
    public static final String SYMBOL_LEFT = "5";
    public static final String SYMBOL_RIGHT = "6";

    /** 默认孩子密码：方向上 → 方向下 → 菜单 → 菜单 */
    public static final String DEFAULT_CHILD_PWD = "3422";
    /** 默认家长密码：方向上 → 方向上 → 方向下 → 方向下 → 返回 → 返回 */
    public static final String DEFAULT_PARENT_PWD = "334411";

    public static final int CHILD_LEN = 4;
    public static final int PARENT_LEN = 6;

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("kidstvlock", Context.MODE_PRIVATE);

        // 家长密码固定重置成默认值
        if (!sp.getBoolean("init_parent", false)) {
            sp.edit().putString("parent_pwd", DEFAULT_PARENT_PWD)
                     .putString("child_pwd", DEFAULT_CHILD_PWD)
                     .putBoolean("init_parent", true).apply();
        }
        migrateToVersion2();
    }

    private void migrateToVersion2() {
        int ver = sp.getInt("ver", 0);
        if (ver < 4) {
            // 第 4 版：默认密码换新（孩子 上下菜菜 / 家长 上上下下返返），老用户一并回到新默认值
            sp.edit().putString("child_pwd", DEFAULT_CHILD_PWD)
                     .putString("parent_pwd", DEFAULT_PARENT_PWD)
                     .putInt("ver", 4).apply();
        }
    }

    public String childPwd() { return sp.getString("child_pwd", DEFAULT_CHILD_PWD); }
    public void setChildPwd(String s) { sp.edit().putString("child_pwd", s).apply(); }

    public String parentPwd() { return sp.getString("parent_pwd", DEFAULT_PARENT_PWD); }
    public void setParentPwd(String s) { sp.edit().putString("parent_pwd", s).apply(); }

    /** 是否已解锁（同一次开机内有效） */
    public boolean isUnlocked() {
        if (!sp.getBoolean("unlocked", false)) return false;
        long unlockAt = sp.getLong("unlock_elapsed", -1L);
        long now = android.os.SystemClock.elapsedRealtime();
        // 开机时间回退说明中间重启过 → 重新锁上
        if (now < unlockAt) {
            sp.edit().putBoolean("unlocked", false).apply();
            return false;
        }
        return true;
    }

    public void setUnlocked(boolean v) {
        sp.edit().putBoolean("unlocked", v)
          .putLong("unlock_elapsed", android.os.SystemClock.elapsedRealtime()).apply();
    }

    public void forceLock() {
        sp.edit().putBoolean("unlocked", false).apply();
    }

    // ---- 输错次数与封禁 ----
    public int failCount() { return sp.getInt("fail_count", 0); }
    public long failWindowStart() { return sp.getLong("fail_window_start", 0L); }
    /** 封禁到期时间；历史数据里若是被错误时钟拉得很远的过期值，直接清掉 */
    public long blockUntil() {
        long v = sp.getLong("block_until", 0L);
        if (v > 0L && v - TimeSync.now() > 3600L * 1000L) {
            clearFails();
            return 0L;
        }
        return v;
    }

    public void clearFails() {
        sp.edit().putInt("fail_count", 0).putLong("fail_window_start", 0L).putLong("block_until", 0L).apply();
    }

    /** 记一次输错；返回 true 表示本次触发了 5 分钟封禁 */
    public boolean registerFail(long now) {
        long win = failWindowStart();
        int cnt = failCount();
        if (win == 0L || now - win > 5L * 60L * 1000L) {
            sp.edit().putInt("fail_count", 1).putLong("fail_window_start", now).apply();
            return false;
        }
        cnt++;
        if (cnt >= 5) {
            sp.edit().putInt("fail_count", 0)
              .putLong("fail_window_start", 0L)
              .putLong("block_until", now + 5L * 60L * 1000L).apply();
            return true;
        }
        sp.edit().putInt("fail_count", cnt).apply();
        return false;
    }

    // ---- 家长密码输错与封禁（与锁屏计数分开算，规则同样是 5 次锁 5 分钟） ----
    public int parentFailCount() { return sp.getInt("parent_fail_count", 0); }

    public long parentBlockUntil() {
        long v = sp.getLong("parent_block_until", 0L);
        if (v > 0L && v - TimeSync.now() > 3600L * 1000L) {
            clearParentFails();
            return 0L;
        }
        return v;
    }

    public void clearParentFails() {
        sp.edit().putInt("parent_fail_count", 0)
          .putLong("parent_fail_window_start", 0L)
          .putLong("parent_block_until", 0L).apply();
    }

    /** 记一次家长密码输错；返回 true 表示本次触发了 5 分钟封禁 */
    public boolean registerParentFail(long now) {
        long win = sp.getLong("parent_fail_window_start", 0L);
        int cnt = sp.getInt("parent_fail_count", 0);
        if (win == 0L || now - win > 5L * 60L * 1000L) {
            sp.edit().putInt("parent_fail_count", 1).putLong("parent_fail_window_start", now).apply();
            return false;
        }
        cnt++;
        if (cnt >= 5) {
            sp.edit().putInt("parent_fail_count", 0)
              .putLong("parent_fail_window_start", 0L)
              .putLong("parent_block_until", now + 5L * 60L * 1000L).apply();
            return true;
        }
        sp.edit().putInt("parent_fail_count", cnt).apply();
        return false;
    }

    // ---- 输入密码时是否显示密码（默认不显示；家长可在家长菜单第 ③ 项开关） ----
    public boolean showPwd() { return sp.getBoolean("show_pwd", false); }
    public void setShowPwd(boolean v) { sp.edit().putBoolean("show_pwd", v).apply(); }

    // ---- 天气缓存 ----
    public String weatherText() { return sp.getString("weather_text", ""); }
    public long weatherTs() { return sp.getLong("weather_ts", 0L); }
    public void setWeather(String text, long ts) {
        sp.edit().putString("weather_text", text).putLong("weather_ts", ts).apply();
    }

    // ---- 内容轮播 ----
    public int contentIndex() { return sp.getInt("content_index", 0); }
    public void setContentIndex(int i) { sp.edit().putInt("content_index", i).apply(); }
}
