package com.aoto.kidstvlock;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nlf.calendar.Lunar;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 小星锁 v0.6（深蓝夜间版）
 *
 * 布局：顶部一行 = 大时分秒 + 星期/阳历/农历 + 放大的天气卡
 *       中间诗词卡（题目·作者居中在上，诗句居中在下）
 *       下半区居中的 4 位密码槽 + 清空
 *       最底一行小字说明
 *
 * 输入逻辑（所有地方完全一致）：
 *   ↑ ↓ ← → / 返回 / 菜单 六个键输入；中间确认键 = 清空；输满位数自动进入下一步/自动验证。
 *   家长模式里短按返回是数字“返”，长按返回 5 秒退出家长模式（锁屏是长按返回 5 秒进家长模式）。
 *   密码槽默认只显示星；家长菜单第 ③ 项可开“输入时显示密码”（按下显示真实符号 0.5 秒后变星，按下一位时上一位立刻变星）。
 */
public class LockActivity extends Activity {

    private static final String TAG = "KidTvLock";

    private static final int MODE_LOCK = 0;
    private static final int MODE_PARENT_LOGIN = 1;
    private static final int MODE_PARENT_MENU = 2;
    private static final int MODE_SET_CHILD_1 = 3;
    private static final int MODE_SET_CHILD_2 = 4;
    private static final int MODE_SET_PARENT_1 = 5;
    private static final int MODE_SET_PARENT_2 = 6;

    private static final String C_TEXT = "#EAF1FF";
    private static final String C_SUB = "#9FB0D0";
    private static final String C_DIM = "#6F82A5";
    private static final String C_BLUE = "#7FB3FF";
    private static final String C_LUNAR = "#C9B8FF";
    private static final String C_CARD = "#16243F";
    private static final String C_CARD_BORDER = "#27395B";

    private static final String[] SYMBOL_TEXT = {"返", "菜", "↑", "↓", "←", "→"};
    private static final String SYMBOL_CHARS = "123456";

    private static final long LONG_PRESS_LOCK_MS = 5000L;    // 锁屏：长按返回 5 秒进家长模式
    private static final long LONG_PRESS_PARENT_MS = 5000L;  // 家长模式：长按返回 5 秒退出
    private static final long SHORT_PRESS_MAX_MS = 900L;     // 短按上限，超过就不当“返”输入，避免长按半途被吃成数字
    private static final long SHOW_PWD_MS = 500L;            // 开启“显示密码”时，刚按下的那一位显示真实符号 0.5 秒再变星；按下一位时立刻变星
    private static final String MASK_CHAR = "★";              // 已输入位的遮挡符号

    private Prefs prefs;
    private float density;

    private LinearLayout lockPanel;
    private LinearLayout parentPanel;

    private TextView tvClock, tvWeek, tvSolar, tvLunar;
    private TextView tvWeatherTem, tvWeatherWea, tvWeatherExtra, tvAir;
    private WeatherIconView weatherIcon;

    private TextView tvTag, tvTitle, tvAuthor, tvContent;
    private TextView[] slots = new TextView[4];
    private TextView btnClear, tvStatus, tvHint;

    private TextView parTitle, parSub, parMsg, parClear, parFoot;
    private LinearLayout parSlotRow, parMenu;
    private TextView[] parSlots = new TextView[6];
    private TextView[] parMenuItems = new TextView[4];

    private final StringBuilder input = new StringBuilder();
    /** 每位密码的输入时刻（uptimeMillis），用来决定最后一位是否还在“显示 0.5 秒”的窗口内 */
    private final long[] inputAt = new long[Prefs.PARENT_LEN];
    private Runnable maskRunnable;
    private int mode = MODE_LOCK;
    private int menuIndex = 0;
    private String pendingChild, pendingParent;
    private boolean verifying = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hmsFmt = new SimpleDateFormat("HH:mm:ss", Locale.CHINA);
    private final SimpleDateFormat mdFmt = new SimpleDateFormat("yyyy年M月d日", Locale.CHINA);
    private long backDownAt = 0L;
    private boolean longPressFired = false;
    private Runnable longPressRunnable;
    private Runnable tickRunnable;
    private String lastMinute = "";

    private List<ContentLibrary.Item> contents;
    private int contentIdx = 0;
    private boolean jumped = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        prefs = new Prefs(this);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        hideSystemUi();

        contents = ContentLibrary.poems();
        contentIdx = prefs.contentIndex();
        if (contentIdx < 0 || contentIdx >= contents.size()) contentIdx = new Random().nextInt(contents.size());

        buildUi();

        // 开机自动校时：电视断电后系统时间会归零，先拿服务器时间兜住
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = TimeSync.syncNow();
                if (ok) runOnUiThread(new Runnable() {
                    public void run() {
                        renderClock(true);
                        renderStatus();
                    }
                });
            }
        }).start();

        String cached = prefs.weatherText();
        if (cached != null && cached.length() > 0) {
            Weather.Result r = Weather.fromCache(cached);
            if (r != null) renderWeather(r);
        }

        // 从桌面图标点进来 → 重新上锁（手动锁屏按钮）
        if (isLauncherIntent(getIntent())) {
            prefs.forceLock();
        }

        prefs.setUnlocked(false);   // 解锁标记只服务一次跳转，回到锁屏即复位

        showLockPanel();
        refreshWeather(false);
        startTick();
    }

    private boolean isLauncherIntent(Intent i) {
        if (i == null || i.getCategories() == null) return false;
        return i.getCategories().contains(Intent.CATEGORY_LAUNCHER)
                && !i.getCategories().contains(Intent.CATEGORY_HOME);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.addView(new DecorView(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(28), dp(22), dp(28), dp(8));
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---------- 顶部一行：时间 + 星期/阳历/农历 + 天气 ----------
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        column.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(76)));

        tvClock = new TextView(this);
        tvClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
        tvClock.setTextColor(Color.parseColor("#FFFFFF"));
        tvClock.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        tvClock.setText("00:00:00");
        tvClock.setIncludeFontPadding(false);
        header.addView(tvClock);

        View vline = new View(this);
        vline.setBackground(roundBg("#5C8CD8", 1, 0.55f, null, 0));
        LinearLayout.LayoutParams vlLp = new LinearLayout.LayoutParams(dp(1), dp(30));
        vlLp.leftMargin = dp(17);
        vlLp.rightMargin = dp(17);
        header.addView(vline, vlLp);

        LinearLayout cal = new LinearLayout(this);
        cal.setOrientation(LinearLayout.HORIZONTAL);
        cal.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(cal);

        tvWeek = calText(14.5f, C_BLUE, Typeface.BOLD);
        cal.addView(tvWeek);
        addDot(cal);
        tvSolar = calText(12.5f, C_SUB, Typeface.NORMAL);
        cal.addView(tvSolar);
        addDot(cal);
        tvLunar = calText(12.5f, C_LUNAR, Typeface.NORMAL);
        cal.addView(tvLunar);

        header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        // 天气卡（放大版）
        LinearLayout weatherCard = new LinearLayout(this);
        weatherCard.setOrientation(LinearLayout.HORIZONTAL);
        weatherCard.setGravity(Gravity.CENTER_VERTICAL);
        weatherCard.setPadding(dp(14), dp(4), dp(14), dp(4));
        weatherCard.setBackground(roundBg("#152747", 15, 0.92f, "#2C4468", 1));
        header.addView(weatherCard, new LinearLayout.LayoutParams(
                dp(290), dp(66)));

        weatherIcon = new WeatherIconView(this);
        weatherIcon.setKey("yun");
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        icLp.rightMargin = dp(9);
        weatherCard.addView(weatherIcon, icLp);

        tvWeatherTem = new TextView(this);
        tvWeatherTem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
        tvWeatherTem.setTextColor(Color.parseColor("#FFFFFF"));
        tvWeatherTem.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        tvWeatherTem.setText("—");
        tvWeatherTem.setIncludeFontPadding(false);
        LinearLayout.LayoutParams temLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        temLp.width = dp(54);
        weatherCard.addView(tvWeatherTem, temLp);

        LinearLayout wMeta = new LinearLayout(this);
        wMeta.setOrientation(LinearLayout.VERTICAL);
        weatherCard.addView(wMeta, new LinearLayout.LayoutParams(dp(168), ViewGroup.LayoutParams.WRAP_CONTENT));

        // 第一行：城市 · 天气  +  空气质量小标签
        LinearLayout wRow = new LinearLayout(this);
        wRow.setOrientation(LinearLayout.HORIZONTAL);
        wRow.setGravity(Gravity.CENTER_VERTICAL);
        wMeta.addView(wRow);

        tvWeatherWea = new TextView(this);
        tvWeatherWea.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvWeatherWea.setSingleLine(true);
        tvWeatherWea.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvWeatherWea.setTextColor(Color.parseColor("#EAF1FF"));
        tvWeatherWea.setTypeface(Typeface.DEFAULT_BOLD);
        tvWeatherWea.setText("南京 · 天气获取中");
        tvWeatherWea.setIncludeFontPadding(false);
        wRow.addView(tvWeatherWea);

        tvAir = new TextView(this);
        tvAir.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        tvAir.setTextColor(Color.parseColor("#8EE2BE"));
        tvAir.setText("良");
        tvAir.setSingleLine(true);
        tvAir.setGravity(Gravity.CENTER);
        tvAir.setPadding(dp(5), dp(1), dp(5), dp(1));
        tvAir.setBackground(roundBg("#15543F", 5, 0.55f, "#2F9C77", 1));
        tvAir.setIncludeFontPadding(false);
        LinearLayout.LayoutParams airLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        airLp.leftMargin = dp(7);
        wRow.addView(tvAir, airLp);

        // 第二行：最低~最高 ｜ 风向
        tvWeatherExtra = new TextView(this);
        tvWeatherExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvWeatherExtra.setSingleLine(true);
        tvWeatherExtra.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvWeatherExtra.setTextColor(Color.parseColor("#8FA3C6"));
        tvWeatherExtra.setText("—");
        tvWeatherExtra.setIncludeFontPadding(false);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        exLp.topMargin = dp(4);
        wMeta.addView(tvWeatherExtra, exLp);

        // ---------- 锁屏面板 ----------
        lockPanel = new LinearLayout(this);
        lockPanel.setOrientation(LinearLayout.VERTICAL);
        column.addView(lockPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 诗词卡
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(27), dp(16), dp(27), dp(13));
        card.setBackground(roundBg(C_CARD, 15, 0.86f, "#1F3252", 1));
        card.setElevation(dp(3));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(226));
        cardLp.topMargin = dp(12);
        lockPanel.addView(card, cardLp);

        tvTag = new TextView(this);
        tvTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tvTag.setTextColor(Color.parseColor("#9DC4FF"));
        tvTag.setPadding(dp(8), dp(2), dp(8), dp(2));
        tvTag.setBackground(roundBg("#1E3153", 6, 1f, "#2E4A75", 1));
        tvTag.setText("今日古诗");
        tvTag.setIncludeFontPadding(false);
        card.addView(tvTag, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(10);
        card.addView(metaRow, mrLp);

        tvTitle = new TextView(this);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvTitle.setTextColor(Color.parseColor("#FFFFFF"));
        tvTitle.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        tvTitle.setText("《》");
        metaRow.addView(tvTitle);

        tvAuthor = new TextView(this);
        tvAuthor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvAuthor.setTextColor(Color.parseColor(C_DIM));
        LinearLayout.LayoutParams auLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        auLp.leftMargin = dp(8);
        metaRow.addView(tvAuthor, auLp);

        tvContent = new TextView(this);
        tvContent.setTextColor(Color.parseColor(C_TEXT));
        tvContent.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tvContent.setGravity(Gravity.CENTER);
        tvContent.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        tvContent.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        ctLp.topMargin = dp(4);
        card.addView(tvContent, ctLp);

        // 密码区（下半区垂直居中）
        LinearLayout pwdZone = new LinearLayout(this);
        pwdZone.setOrientation(LinearLayout.VERTICAL);
        pwdZone.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        lockPanel.addView(pwdZone, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout slotRow = new LinearLayout(this);
        slotRow.setOrientation(LinearLayout.HORIZONTAL);
        slotRow.setGravity(Gravity.CENTER_VERTICAL);
        pwdZone.addView(slotRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < 4; i++) {
            TextView slot = new TextView(this);
            slot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            slot.setGravity(Gravity.CENTER);
            slot.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(50), dp(50));
            lp.rightMargin = dp(12);
            slotRow.addView(slot, lp);
            slots[i] = slot;
        }

        btnClear = new TextView(this);
        btnClear.setText("清空");
        btnClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnClear.setGravity(Gravity.CENTER);
        btnClear.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(dp(80), dp(50));
        clLp.leftMargin = dp(14);
        slotRow.addView(btnClear, clLp);

        tvStatus = new TextView(this);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvStatus.setTextColor(Color.parseColor(C_DIM));
        tvStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(9);
        pwdZone.addView(tvStatus, stLp);

        // ---------- 底部说明 ----------
        tvHint = new TextView(this);
        tvHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tvHint.setTextColor(Color.parseColor("#5A6B8C"));
        tvHint.setGravity(Gravity.CENTER);
        tvHint.setPadding(0, dp(6), 0, dp(2));
        tvHint.setText("输入：↑ ↓ ← → ／ 返回 ／ 菜单　·　中间确认键 = 清空　·　输满 4 位自动验证　·　长按「返回」5 秒进家长模式　·　错 5 次锁 5 分钟");
        column.addView(tvHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---------- 家长模式 ----------
        parentPanel = new LinearLayout(this);
        parentPanel.setOrientation(LinearLayout.VERTICAL);
        parentPanel.setPadding(dp(30), dp(20), dp(30), dp(16));
        parentPanel.setBackground(roundBg(C_CARD, 15, 0.96f, C_CARD_BORDER, 1));
        parentPanel.setVisibility(View.GONE);
        column.addView(parentPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        parTitle = new TextView(this);
        parTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        parTitle.setTextColor(Color.parseColor(C_BLUE));
        parTitle.setTypeface(Typeface.DEFAULT_BOLD);
        parTitle.setText("家长模式");
        parentPanel.addView(parTitle);

        parSub = new TextView(this);
        parSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        parSub.setTextColor(Color.parseColor(C_SUB));
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psLp.topMargin = dp(6);
        parentPanel.addView(parSub, psLp);

        parSlotRow = new LinearLayout(this);
        parSlotRow.setOrientation(LinearLayout.HORIZONTAL);
        parSlotRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams psrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psrLp.topMargin = dp(12);
        parentPanel.addView(parSlotRow, psrLp);

        for (int i = 0; i < 6; i++) {
            TextView slot = new TextView(this);
            slot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            slot.setGravity(Gravity.CENTER);
            slot.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(50), dp(50));
            lp.rightMargin = dp(10);
            parSlotRow.addView(slot, lp);
            parSlots[i] = slot;
        }

        parClear = new TextView(this);
        parClear.setText("清空");
        parClear.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        parClear.setGravity(Gravity.CENTER);
        parClear.setTypeface(Typeface.DEFAULT_BOLD);
        parSlotRow.addView(parClear, new LinearLayout.LayoutParams(dp(70), dp(40)));

        parMsg = new TextView(this);
        parMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        parMsg.setTextColor(Color.parseColor("#FF8E8E"));
        LinearLayout.LayoutParams pmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmLp.topMargin = dp(8);
        parentPanel.addView(parMsg, pmLp);

        parMenu = new LinearLayout(this);
        parMenu.setOrientation(LinearLayout.VERTICAL);
        parMenu.setVisibility(View.GONE);
        LinearLayout.LayoutParams pmlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmlLp.topMargin = dp(8);
        parentPanel.addView(parMenu, pmlLp);

        String[] items = {"① 修改孩子密码（4 位）", "② 修改家长密码（6 位）", "③ 输入密码时显示密码", "④ 退出家长模式"};
        for (int i = 0; i < items.length; i++) {
            TextView item = new TextView(this);
            item.setText(items[i]);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            item.setTextColor(Color.parseColor(C_TEXT));
            item.setPadding(dp(14), dp(8), dp(14), dp(8));
            item.setBackground(roundBg("#1B2C4C", 8, 1f, "#283D60", 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            parMenu.addView(item, lp);
            parMenuItems[i] = item;
        }

        parFoot = new TextView(this);
        parFoot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        parFoot.setTextColor(Color.parseColor(C_DIM));
        parFoot.setText("长按「返回」5 秒 = 退出家长模式");
        LinearLayout.LayoutParams pfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pfLp.topMargin = dp(8);
        parentPanel.addView(parFoot, pfLp);

        setContentView(root);
        renderSlots();
        renderParentSlots();
        renderMenu();
        renderClearButton();
        renderParentClear();
    }

    private TextView calText(float sp, String color, int style) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(Color.parseColor(color));
        t.setTypeface(Typeface.create("sans-serif", style));
        t.setIncludeFontPadding(false);
        t.setText("—");
        return t;
    }

    private void addDot(LinearLayout parent) {
        TextView dot = new TextView(this);
        dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        dot.setTextColor(Color.parseColor("#44577A"));
        dot.setText("·");
        dot.setIncludeFontPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        lp.rightMargin = dp(8);
        parent.addView(dot, lp);
    }

    private GradientDrawable roundBg(String color, int radiusDp, float alpha, String stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(withAlpha(color, alpha));
        d.setCornerRadius(dp(radiusDp));
        if (stroke != null) d.setStroke(dp(strokeDp), Color.parseColor(stroke));
        return d;
    }

    private int withAlpha(String color, float alpha) {
        int c = Color.parseColor(color);
        return Color.argb((int) (255 * alpha), Color.red(c), Color.green(c), Color.blue(c));
    }

    private int dp(int v) { return (int) (v * density); }
    private int dp(float v) { return (int) (v * density); }

    // ----------------------------------------------------------- 渲染

    private void showLockPanel() {
        mode = MODE_LOCK;
        verifying = false;
        input.setLength(0);
        lockPanel.setVisibility(View.VISIBLE);
        parentPanel.setVisibility(View.GONE);
        tvHint.setVisibility(View.VISIBLE);
        renderSlots();
        renderClearButton();
        renderStatus();
        showContent();
        renderClock(true);
    }

    private void showParentPanel(int m) {
        mode = m;
        input.setLength(0);
        lockPanel.setVisibility(View.GONE);
        parentPanel.setVisibility(View.VISIBLE);
        tvHint.setVisibility(View.GONE);
        parMsg.setText("");
        boolean typing = isTypingMode(m);
        parSlotRow.setVisibility(typing ? View.VISIBLE : View.GONE);
        parMenu.setVisibility(m == MODE_PARENT_MENU ? View.VISIBLE : View.GONE);
        parFoot.setVisibility(View.VISIBLE);
        if (m == MODE_PARENT_MENU) parFoot.setText("↑/↓ 选择 · 中间确认键 确定 · 短按返回 退出");
        else parFoot.setText("长按「返回」5 秒 = 退出家长模式　·　中间确认键 = 清空");

        if (m == MODE_PARENT_LOGIN) {
            long blk = prefs.parentBlockUntil();
            if (blk > TimeSync.now()) {
                parTitle.setText("家长模式");
                parSub.setText("家长密码已暂时锁定，请等 " + ((blk - TimeSync.now()) / 1000L) + " 秒");
                parSub.setTextColor(Color.parseColor("#FF9AA8"));
            } else {
                parTitle.setText("家长模式");
                parSub.setText("请输入 6 位家长密码（错 5 次锁 5 分钟）");
                parSub.setTextColor(Color.parseColor(C_SUB));
            }
        } else if (m == MODE_PARENT_MENU) {
            parTitle.setText("家长模式");
            parSub.setText("请选择要做的操作");
        } else if (m == MODE_SET_CHILD_1) {
            parTitle.setText("设置孩子密码");
            parSub.setText("请设置新的 4 位孩子密码（第 1 / 2 次）");
        } else if (m == MODE_SET_CHILD_2) {
            parTitle.setText("设置孩子密码");
            parSub.setText("请再输一次同样的 4 位密码（第 2 / 2 次）");
        } else if (m == MODE_SET_PARENT_1) {
            parTitle.setText("设置家长密码");
            parSub.setText("请设置新的 6 位家长密码（第 1 / 2 次）");
        } else if (m == MODE_SET_PARENT_2) {
            parTitle.setText("设置家长密码");
            parSub.setText("请再输一次同样的 6 位密码（第 2 / 2 次）");
        }
        renderParentSlots();
        renderParentClear();
        renderMenu();
    }

    private void renderSlots() {
        for (int i = 0; i < slots.length; i++) {
            boolean filled = i < input.length();
            slots[i].setText(slotText(i));
            slots[i].setTextColor(Color.parseColor(filled ? "#CFE2FF" : "#4A5B7C"));
            slots[i].setBackground(filled
                    ? roundBg("#2E5090", 20, 0.95f, "#5C8CD8", 1)
                    : roundBg("#14223A", 20, 0.82f, "#22334F", 1));
        }
    }

    /**
     * 密码槽显示什么：
     *   空位 → “·”；已输入位 → 默认星号；
     *   仅当家长开了“输入密码时显示密码”，且这一位是最后按下的、且按下还不到 0.5 秒，才显示真实符号。
     *   再按下一个键时，上一位立刻变星（任何时刻最多只有一位是明码）。
     */
    private String slotText(int i) {
        if (i >= input.length()) return "·";
        if (prefs.showPwd() && i == input.length() - 1
                && SystemClock.uptimeMillis() - inputAt[i] < SHOW_PWD_MS) {
            int idx = SYMBOL_CHARS.indexOf(input.charAt(i));
            if (idx >= 0) return SYMBOL_TEXT[idx];
        }
        return MASK_CHAR;
    }

    /** 只有最后按下的那一位会露出来，满 0.5 秒后重画一次把它翻成星 */
    private void scheduleMaskRefresh() {
        if (maskRunnable != null) handler.removeCallbacks(maskRunnable);
        maskRunnable = null;
        if (!prefs.showPwd() || input.length() == 0) return;
        long now = SystemClock.uptimeMillis();
        long exp = inputAt[input.length() - 1] + SHOW_PWD_MS;
        if (exp <= now) return;
        long delay = exp - now + 20L;
        maskRunnable = new Runnable() {
            public void run() {
                maskRunnable = null;
                if (mode == MODE_LOCK) renderSlots();
                else if (typingMode()) renderParentSlots();
            }
        };
        handler.postDelayed(maskRunnable, delay);
    }

    /** 家长区按当前位数只显示 4 个或 6 个槽（不再出现“改 4 位却给 6 个框”） */
    private void renderParentSlots() {
        int need = typingMode() ? needLen() : 0;
        for (int i = 0; i < parSlots.length; i++) {
            if (i >= need) {
                parSlots[i].setVisibility(View.GONE);
                continue;
            }
            parSlots[i].setVisibility(View.VISIBLE);
            boolean filled = i < input.length();
            parSlots[i].setText(slotText(i));
            parSlots[i].setTextColor(Color.parseColor(filled ? "#CFE2FF" : "#4A5B7C"));
            parSlots[i].setBackground(filled
                    ? roundBg("#2E5090", 20, 0.95f, "#5C8CD8", 1)
                    : roundBg("#14223A", 20, 0.82f, "#22334F", 1));
        }
        parClear.setVisibility(need > 0 ? View.VISIBLE : View.GONE);
    }

    private void renderClearButton() {
        boolean has = input.length() > 0;
        btnClear.setBackground(roundBg(has ? "#2C4C84" : "#16263F", 13, 1f,
                has ? "#5C8CD8" : "#283D5A", 1));
        btnClear.setTextColor(Color.parseColor(has ? "#CFE2FF" : "#5D6E8F"));
    }

    private void renderParentClear() {
        boolean has = input.length() > 0;
        parClear.setBackground(roundBg(has ? "#2C4C84" : "#16263F", 13, 1f,
                has ? "#5C8CD8" : "#283D5A", 1));
        parClear.setTextColor(Color.parseColor(has ? "#CFE2FF" : "#5D6E8F"));
    }

    private void renderMenu() {
        for (int i = 0; i < parMenuItems.length; i++) {
            boolean sel = i == menuIndex;
            parMenuItems[i].setBackground(roundBg(sel ? "#2E6BE6" : "#1B2C4C", 8, 1f,
                    sel ? "#5C8CD8" : "#283D60", 1));
            parMenuItems[i].setTextColor(Color.parseColor(sel ? "#FFFFFF" : C_TEXT));
        }
        // 第 ③ 项带当前开关状态
        if (parMenuItems[2] != null) {
            parMenuItems[2].setText("③ 输入密码时显示密码：" + (prefs.showPwd() ? "开" : "关"));
        }
    }

    private void renderStatus() {
        long now = TimeSync.now();
        long blockUntil = prefs.blockUntil();
        if (blockUntil > now) {
            long left = (blockUntil - now) / 1000L;
            tvStatus.setTextColor(Color.parseColor("#FF8E9E"));
            tvStatus.setText("试错次数太多，请等 " + left + " 秒后再试");
            return;
        }
        int fails = prefs.failCount();
        if (fails > 0) {
            tvStatus.setTextColor(Color.parseColor("#FFC978"));
            tvStatus.setText("密码不对，还可以再试 " + (5 - fails) + " 次（5 分钟内）");
        } else {
            tvStatus.setTextColor(Color.parseColor(C_DIM));
            tvStatus.setText("5 分钟内最多试 5 次");
        }
    }

    private void showContent() {
        if (contents.isEmpty()) return;
        ContentLibrary.Item it = contents.get(contentIdx % contents.size());
        tvTag.setText(it.tag);
        tvContent.setText(it.text);

        String src = it.source == null ? "" : it.source.trim();
        String author = src;
        String title = "";
        int dot = src.indexOf('·');
        if (dot > 0) {
            author = src.substring(0, dot).trim();
            title = src.substring(dot + 1).trim();
        }
        String dynasty = dynastyOf(author);

        tvTitle.setText(title.length() > 0 ? "《" + title + "》" : "");
        String a = author;
        if (dynasty.length() > 0) a = author + "（" + dynasty + "）";
        tvAuthor.setText(a);

        int lines = 1;
        for (int i = 0; i < it.text.length(); i++) if (it.text.charAt(i) == '\n') lines++;
        float sp;
        if (lines <= 2) sp = 26f;
        else if (lines == 3) sp = 24f;
        else if (lines == 4) sp = 21f;
        else if (lines == 5) sp = 18f;
        else sp = 16f;
        tvContent.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    }

    /** 只给常见作者标朝代，避免张冠李戴 */
    private static String dynastyOf(String author) {
        String[][] map = {
                {"李白", "唐"}, {"杜甫", "唐"}, {"王之涣", "唐"}, {"孟浩然", "唐"},
                {"骆宾王", "唐"}, {"李绅", "唐"}, {"柳宗元", "唐"}, {"杜牧", "唐"},
                {"王维", "唐"}, {"贾岛", "唐"}, {"白居易", "唐"}, {"贺知章", "唐"},
                {"孟郊", "唐"}, {"韩愈", "唐"}, {"李贺", "唐"}, {"卢纶", "唐"},
                {"李峤", "唐"}, {"王昌龄", "唐"}, {"高适", "唐"}, {"刘禹锡", "唐"},
                {"岑参", "唐"}, {"李益", "唐"}, {"王湾", "唐"}, {"韦应物", "唐"},
                {"张志和", "唐"}, {"韩翃", "唐"}, {"王建", "唐"}, {"陈子昂", "唐"},
                {"张继", "唐"}, {"胡令能", "唐"},
                {"于谦", "明"}, {"唐寅", "明"},
                {"杨万里", "宋"}, {"朱熹", "宋"}, {"苏轼", "宋"}, {"叶绍翁", "宋"},
                {"陆游", "宋"}, {"王安石", "宋"}, {"辛弃疾", "宋"}, {"李清照", "宋"},
                {"翁卷", "宋"}, {"范成大", "宋"}, {"林升", "宋"}, {"卢钺", "宋"},
                {"曾几", "宋"}, {"邵雍", "宋"},
                {"王冕", "元"}, {"马致远", "元"},
                {"高鼎", "清"}, {"郑燮", "清"}, {"袁枚", "清"}, {"龚自珍", "清"}, {"谭嗣同", "清"},
                {"曹操", "汉"}, {"曹植", "三国"}, {"北朝民歌", ""},
                {"汉乐府", "汉"}, {"后汉书", "汉"}, {"司马迁", "汉"},
                {"老子", "春秋"}, {"孔子", "春秋"}, {"荀子", "战国"}, {"韩非", "战国"}, {"孟子", "战国"}
        };
        if (author == null || author.length() == 0) return "";
        for (String[] m : map) if (m[0].equals(author)) return m[1];
        return "";
    }

    private void renderClock(boolean force) {
        Date d = new Date(TimeSync.now());
        if (tvClock != null) tvClock.setText(hmsFmt.format(d));

        String minute = mdFmt.format(d) + hmsFmt.format(d).substring(0, 2);
        if (force || !minute.equals(lastMinute)) {
            lastMinute = minute;
            if (tvWeek != null) tvWeek.setText(weekName(d));
            if (tvSolar != null) tvSolar.setText(mdFmt.format(d));
            if (tvLunar != null) tvLunar.setText(lunarText(d));
        }
    }

    private static String weekName(Date d) {
        String[] w = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTime(d);
        return w[c.get(java.util.Calendar.DAY_OF_WEEK) - 1];
    }

    private static String lunarText(Date d) {
        try {
            Lunar lunar = Lunar.fromDate(d);
            return "农历" + lunar.getMonthInChinese() + "月" + lunar.getDayInChinese();
        } catch (Throwable e) {
            return "";
        }
    }

    private void renderWeather(Weather.Result r) {
        if (r == null) return;
        tvWeatherTem.setText(r.tem.length() > 0 ? r.tem + "°" : "—");
        String wea = r.wea == null ? "" : r.wea;
        String city = (r.city == null || r.city.length() == 0) ? "南京" : r.city;
        tvWeatherWea.setText(city + " · " + wea);

        StringBuilder sb = new StringBuilder();
        if (r.low != null && r.low.length() > 0 && r.high != null && r.high.length() > 0)
            sb.append(r.low).append("° ~ ").append(r.high).append("°");
        if (r.win != null && r.win.length() > 0) {
            if (sb.length() > 0) sb.append(" ｜ ");
            sb.append(r.win);
        }
        tvWeatherExtra.setText(sb.length() > 0 ? sb.toString() : "—");
        boolean hasAir = r.air != null && r.air.length() > 0;
        tvAir.setText(hasAir ? "空气 " + r.air : "空气 —");
        tvAir.setVisibility(hasAir ? View.VISIBLE : View.GONE);

        weatherIcon.setKey(r.icon);
    }

    private void nextContent() {
        contentIdx = (contentIdx + 1) % contents.size();
        prefs.setContentIndex(contentIdx);
        showContent();
    }

    // ----------------------------------------------------------- 定时刷新

    private void startTick() {
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        tickRunnable = new Runnable() {
            int sec = 0;
            public void run() {
                sec++;
                renderClock(false);
                if (mode == MODE_LOCK) {
                    renderStatus();
                    renderClearButton();
                } else if (mode == MODE_PARENT_LOGIN) {
                    renderParentLock();
                }
                if (sec % 60 == 0) nextContent();          // 一分钟换一首
                if (sec % 600 == 0) refreshWeather(false); // 十分钟刷一次天气
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(tickRunnable);
    }

    private void refreshWeather(boolean force) {
        long age = System.currentTimeMillis() - prefs.weatherTs();
        String cached = prefs.weatherText();
        if (cached != null && cached.length() > 0) {
            Weather.Result cr = Weather.fromCache(cached);
            if (cr != null) renderWeather(cr);
        }
        if (!force && age < 10L * 60L * 1000L && cached != null && cached.length() > 0) return;
        Weather.refresh(this, prefs, new Weather.Callback() {
            public void onResult(Weather.Result r) {
                if (r != null && r.ok) renderWeather(r);
            }
        });
    }

    // ----------------------------------------------------------- 按键

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        boolean repeat = event.getRepeatCount() > 0;

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (mode == MODE_PARENT_MENU) {
                if (!repeat) exitParent();
                return true;
            }
            if (!repeat) {
                backDownAt = System.currentTimeMillis();
                longPressFired = false;
                scheduleLongPress();
            } else {
                long need = (mode == MODE_LOCK) ? LONG_PRESS_LOCK_MS : LONG_PRESS_PARENT_MS;
                if (!longPressFired && System.currentTimeMillis() - backDownAt >= need) {
                    longPressFired = true;
                    cancelLongPress();
                    if (mode == MODE_LOCK) enterParentLogin();
                    else exitParent();
                }
            }
            return true;
        }

        if (mode == MODE_PARENT_MENU) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (!repeat) moveMenu(keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (!repeat) selectMenu();
                return true;
            }
            return true;
        }

        int sym = symbolOf(keyCode);
        if (sym > 0 && !repeat) {
            addDigit(sym);
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (!repeat) clearInput();
            return true;
        }
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            cancelLongPress();
            long held = System.currentTimeMillis() - backDownAt;
            long need = (mode == MODE_LOCK) ? LONG_PRESS_LOCK_MS : LONG_PRESS_PARENT_MS;
            if (!longPressFired && held >= need && !isParentMenu()) {
                // 有的遥控器长按不上报 repeat，松手时按总时长兜底判定一次
                longPressFired = true;
                if (mode == MODE_LOCK) enterParentLogin();
                else exitParent();
            } else if (!longPressFired && held > 0 && held < SHORT_PRESS_MAX_MS && !isParentMenu()) {
                addDigit(1);   // 短按返回 = 输入数字“返”（锁屏和家长模式一致）
            }
            longPressFired = false;
            return true;
        }
        return true;
    }

    private int symbolOf(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_MENU) return 2;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return 3;
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) return 4;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return 5;
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return 6;
        return 0;
    }

    private void scheduleLongPress() {
        cancelLongPress();
        final long need = (mode == MODE_LOCK) ? LONG_PRESS_LOCK_MS : LONG_PRESS_PARENT_MS;
        longPressRunnable = new Runnable() {
            public void run() {
                long held = System.currentTimeMillis() - backDownAt;
                if (held >= need && !longPressFired) {
                    longPressFired = true;
                    if (mode == MODE_LOCK) enterParentLogin();
                    else exitParent();
                }
            }
        };
        handler.postDelayed(longPressRunnable, need);
    }

    private void cancelLongPress() {
        if (longPressRunnable != null) {
            handler.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    private boolean isParentMenu() { return mode == MODE_PARENT_MENU; }

    private boolean isTypingMode(int m) {
        return m == MODE_PARENT_LOGIN || m == MODE_SET_CHILD_1 || m == MODE_SET_CHILD_2
                || m == MODE_SET_PARENT_1 || m == MODE_SET_PARENT_2;
    }

    private boolean typingMode() { return isTypingMode(mode); }

    // ----------------------------------------------------------- 输入

    private int needLen() {
        if (mode == MODE_PARENT_LOGIN) return Prefs.PARENT_LEN;
        if (mode == MODE_SET_CHILD_1 || mode == MODE_SET_CHILD_2) return Prefs.CHILD_LEN;
        if (mode == MODE_SET_PARENT_1 || mode == MODE_SET_PARENT_2) return Prefs.PARENT_LEN;
        return Prefs.CHILD_LEN;
    }

    private void addDigit(int sym) {
        if (mode == MODE_LOCK) {
            if (prefs.blockUntil() > TimeSync.now()) { renderStatus(); return; }
            if (verifying || input.length() >= Prefs.CHILD_LEN) return;
            input.append(sym);
            inputAt[input.length() - 1] = SystemClock.uptimeMillis();
            renderSlots();
            renderClearButton();
            scheduleMaskRefresh();
            if (input.length() == Prefs.CHILD_LEN) {
                verifying = true;
                handler.postDelayed(new Runnable() {
                    public void run() { verify(); }
                }, 150);
            } else {
                renderStatus();
            }
            return;
        }

        if (!typingMode()) return;
        if (mode == MODE_PARENT_LOGIN && prefs.parentBlockUntil() > TimeSync.now()) {
            renderParentLock();
            return;
        }
        int len = needLen();
        if (input.length() >= len) return;
        input.append(sym);
        inputAt[input.length() - 1] = SystemClock.uptimeMillis();
        renderParentSlots();
        renderParentClear();
        scheduleMaskRefresh();
        if (input.length() == len) {
            handler.postDelayed(new Runnable() {
                public void run() { onParentInputFull(); }
            }, 150);
        }
    }

    private void onParentInputFull() {
        String value = input.toString();
        if (mode == MODE_PARENT_LOGIN) {
            if (value.equals(prefs.parentPwd())) {
                prefs.clearParentFails();
                input.setLength(0);
                menuIndex = 0;
                showParentPanel(MODE_PARENT_MENU);
            } else {
                input.setLength(0);
                renderParentSlots();
                renderParentClear();
                if (prefs.registerParentFail(TimeSync.now())) {
                    parMsg.setTextColor(Color.parseColor("#FF8E8E"));
                    parMsg.setText("家长密码错 5 次，要等 5 分钟才能再试");
                    renderParentLock();
                } else {
                    parMsg.setTextColor(Color.parseColor("#FF8E8E"));
                    parMsg.setText("家长密码不对，还可以再试 " + (5 - prefs.parentFailCount()) + " 次（5 分钟内）");
                }
            }
            return;
        }
        if (mode == MODE_SET_CHILD_1) {
            pendingChild = value;
            input.setLength(0);
            showParentPanel(MODE_SET_CHILD_2);
            return;
        }
        if (mode == MODE_SET_CHILD_2) {
            if (value.equals(pendingChild)) {
                prefs.setChildPwd(value);
                prefs.clearFails();
                input.setLength(0);
                showParentPanel(MODE_PARENT_MENU);
                parMsg.setTextColor(Color.parseColor("#7FE0B0"));
                parMsg.setText("孩子密码已更新");
            } else {
                input.setLength(0);
                showParentPanel(MODE_SET_CHILD_1);
                parMsg.setTextColor(Color.parseColor("#FF8E8E"));
                parMsg.setText("两次不一样，请重新设置");
            }
            return;
        }
        if (mode == MODE_SET_PARENT_1) {
            pendingParent = value;
            input.setLength(0);
            showParentPanel(MODE_SET_PARENT_2);
            return;
        }
        if (mode == MODE_SET_PARENT_2) {
            if (value.equals(pendingParent)) {
                prefs.setParentPwd(value);
                input.setLength(0);
                showParentPanel(MODE_PARENT_MENU);
                parMsg.setTextColor(Color.parseColor("#7FE0B0"));
                parMsg.setText("家长密码已更新，请记牢");
            } else {
                input.setLength(0);
                showParentPanel(MODE_SET_PARENT_1);
                parMsg.setTextColor(Color.parseColor("#FF8E8E"));
                parMsg.setText("两次不一样，请重新设置");
            }
        }
    }

    /** 家长密码被封禁时刷新提示（每秒调一次，用来倒数） */
    private void renderParentLock() {
        if (mode != MODE_PARENT_LOGIN) return;
        long now = TimeSync.now();
        long blk = prefs.parentBlockUntil();
        if (blk <= now) {
            parSub.setTextColor(Color.parseColor(C_SUB));
            parSub.setText("请输入 6 位家长密码（错 5 次锁 5 分钟）");
            return;
        }
        parSub.setTextColor(Color.parseColor("#FF9AA8"));
        parSub.setText("家长密码已暂时锁定，请等 " + ((blk - now) / 1000L) + " 秒");
    }

    private void clearInput() {        verifying = false;
        input.setLength(0);
        if (mode == MODE_LOCK) {
            renderSlots();
            renderClearButton();
            renderStatus();
        } else if (typingMode()) {
            renderParentSlots();
            renderParentClear();
        }
    }

    private void verify() {
        verifying = false;
        if (prefs.blockUntil() > TimeSync.now()) {
            input.setLength(0);
            renderSlots();
            renderStatus();
            return;
        }
        if (input.length() < Prefs.CHILD_LEN) return;
        if (input.toString().equals(prefs.childPwd())) {
            prefs.clearFails();
            prefs.setUnlocked(true);
            input.setLength(0);
            renderSlots();
            jumped = false;   // 关键：每次密码正确都允许重新跳转，避免“跳一次就再也跳不动”
            gotoLauncher();
            return;
        }
        input.setLength(0);
        renderSlots();
        renderClearButton();
        boolean blocked = prefs.registerFail(TimeSync.now());
        renderStatus();
        if (blocked) {
            tvStatus.setTextColor(Color.parseColor("#FF8E9E"));
            tvStatus.setText("5 次都错了，要等 5 分钟才能再试");
        }
    }

    // ----------------------------------------------------------- 家长模式

    private void enterParentLogin() {
        showParentPanel(MODE_PARENT_LOGIN);
    }

    private void exitParent() {
        showLockPanel();
    }

    private void moveMenu(int delta) {
        menuIndex = (menuIndex + delta + parMenuItems.length) % parMenuItems.length;
        renderMenu();
    }

    private void selectMenu() {
        if (menuIndex == 0) showParentPanel(MODE_SET_CHILD_1);
        else if (menuIndex == 1) showParentPanel(MODE_SET_PARENT_1);
        else if (menuIndex == 2) toggleShowPwd();
        else exitParent();
    }

    /** 家长菜单第 ③ 项：切换“输入密码时显示密码”，立即生效并保存 */
    private void toggleShowPwd() {
        boolean on = !prefs.showPwd();
        prefs.setShowPwd(on);
        renderMenu();
        parMsg.setTextColor(Color.parseColor("#7FE0B0"));
        parMsg.setText(on
                ? "已开启：输入时显示 0.5 秒，再变成「" + MASK_CHAR + "」"
                : "已关闭：输入密码时直接显示「" + MASK_CHAR + "」");
    }

    // ----------------------------------------------------------- 解锁后去原桌面

    private void gotoLauncher() {
        if (jumped) return;
        jumped = true;

        // 1) 先试已知的原厂桌面（飞利浦 / 康冠系）
        String[] candidates = {
                "com.ktcp.launcher/.activity.LauncherMainActivity",
                "com.ktcp.launcher/.activity.LauncherHomeActivity"
        };
        for (String c : candidates) {
            if (launchComponent(c)) return;
        }

        // 2) 通用：枚举系统里其它 HOME 应用，跳第一个不是自己的
        try {
            PackageManager pm = getPackageManager();
            Intent probe = new Intent(Intent.ACTION_MAIN);
            probe.addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> homes = pm.queryIntentActivities(probe, 0);
            for (ResolveInfo ri : homes) {
                ActivityInfo ai = ri.activityInfo;
                if (ai == null) continue;
                if (getPackageName().equals(ai.packageName)) continue;
                if (launchComponent(ai.packageName + "/" + ai.name)) return;
            }
        } catch (Exception e) {
            Log.w(TAG, "枚举桌面失败", e);
        }

        // 3) 实在找不到，用通用 HOME intent 兜底
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
            Log.i(TAG, "已通过 HOME intent 回桌面");
        } catch (Exception e) {
            Log.e(TAG, "没能拉起原桌面", e);
        }
    }

    /** 按组件名直接拉起某个 Activity（显式 intent 不走解析，避开“又弹回自己”） */
    private boolean launchComponent(String flat) {
        ComponentName cn = ComponentName.unflattenFromString(flat);
        if (cn == null) return false;
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setComponent(cn);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            Log.i(TAG, "已跳转到原桌面: " + flat);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "跳转失败: " + flat, e);
            return false;
        }
    }

    // ----------------------------------------------------------- 生命周期

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (isLauncherIntent(intent)) {
            prefs.forceLock();
            jumped = false;
        }
        prefs.setUnlocked(false);
        jumped = false;
        if (mode == MODE_LOCK) {
            showLockPanel();
            refreshWeather(false);
            startTick();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        if (mode == MODE_LOCK) {
            renderClock(true);
            renderStatus();
        }
    }

    @Override
    public void onBackPressed() {
        // 返回键是密码键，不退出
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        hideSystemUi();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tickRunnable != null) handler.removeCallbacks(tickRunnable);
        if (maskRunnable != null) handler.removeCallbacks(maskRunnable);
        cancelLongPress();
    }
}
