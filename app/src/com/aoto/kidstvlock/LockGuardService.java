package com.aoto.kidstvlock;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 守门服务（无障碍服务）：负责拦住“语音搜索 / 语音助手 / 其它 App”绕过锁屏的行为。
 *
 * 工作方式：
 *  1. 监听窗口切换事件，一旦发现前台不是小星锁自己，且当前处于“未解锁”状态，立即把锁屏拉回前台；
 *  2. 同时用悬浮窗盖一层遮罩兜底：万一系统不允许后台拉起页面（Android 9 有后台启动限制），
 *     孩子看到的也只是遮罩，看不到、点不到节目内容；
 *  3. 600ms 后复查一次，若仍在别处，再发一次返回键并重新拉起锁屏。
 *
 * 只有在“已用孩子密码解锁”的状态下才完全放行，解锁后看电视不受影响。
 */
public class LockGuardService extends AccessibilityService {

    private static final String TAG = "KidTvLockGuard";
    private static final long RE_CHECK_DELAY = 600L;

    private WindowManager wm;
    private View overlay;
    private String overlayPkg = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Prefs prefs;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        prefs = new Prefs(this);
        Log.i(TAG, "守门服务已连接");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cs = event.getPackageName();
        if (cs == null) return;
        String pkg = cs.toString();
        if (pkg.length() == 0) return;
        handleWindow(pkg);
    }

    @Override
    public void onInterrupt() {
        removeOverlay();
    }

    @Override
    public void onDestroy() {
        removeOverlay();
        super.onDestroy();
    }

    private void handleWindow(String pkg) {
        if (prefs == null) prefs = new Prefs(this);

        // 已用密码解锁：放行，守门员休息
        if (prefs.isUnlocked()) {
            removeOverlay();
            return;
        }
        // 自己的页面：放行；系统音量/弹窗浮层：放行（否则会把系统 UI 也盖住）
        if (pkg.equals(getPackageName())) {
            removeOverlay();
            return;
        }
        if (pkg.equals("com.android.systemui")) return;

        Log.i(TAG, "拦截：" + pkg);
        bringLockToFront();
        showOverlay(pkg);
        handler.postDelayed(new Runnable() {
            public void run() { verify(); }
        }, RE_CHECK_DELAY);
    }

    /** 把锁屏拉回最前（单实例，走 onNewIntent，会自动复位成未解锁） */
    private void bringLockToFront() {
        try {
            Intent i = new Intent(this, LockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.putExtra("kidstvlock_guard", true);
            startActivity(i);
        } catch (Throwable e) {
            Log.w(TAG, "拉起锁屏失败", e);
        }
    }

    private void verify() {
        if (prefs == null) prefs = new Prefs(this);
        if (prefs.isUnlocked()) {
            removeOverlay();
            return;
        }
        String top = currentPkg();
        if (top == null || top.equals(getPackageName()) || top.equals("com.android.systemui")) {
            removeOverlay();
            return;
        }
        // 还没回来：发一次返回键把人赶回去，遮罩继续挡着
        Log.i(TAG, "仍在 " + top + "，发返回键");
        performGlobalAction(GLOBAL_ACTION_BACK);
        handler.postDelayed(new Runnable() {
            public void run() { verifyAgain(); }
        }, RE_CHECK_DELAY);
    }

    private void verifyAgain() {
        if (prefs == null) prefs = new Prefs(this);
        if (prefs.isUnlocked()) {
            removeOverlay();
            return;
        }
        String top = currentPkg();
        if (top != null && !top.equals(getPackageName()) && !top.equals("com.android.systemui")) {
            bringLockToFront();
        } else {
            removeOverlay();
        }
    }

    private String currentPkg() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return null;
            CharSequence p = root.getPackageName();
            String s = p == null ? null : p.toString();
            root.recycle();
            return s;
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------ 遮罩

    private void showOverlay(String pkg) {
        if (overlay != null && overlayPkg.equals(pkg)) return;
        removeOverlay();
        if (wm == null) wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        try {
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);

            float d = getResources().getDisplayMetrics().density;

            FrameLayout root = new FrameLayout(this);
            root.setBackgroundColor(Color.parseColor("#F20A1020"));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
            root.addView(col, colLp);

            TextView t1 = new TextView(this);
            t1.setText("需要密码才能继续");
            t1.setTextColor(Color.parseColor("#EAF1FF"));
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            t1.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
            t1.setGravity(Gravity.CENTER);
            col.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText("小星锁已把画面挡住，请等锁屏页面自动回来");
            t2.setTextColor(Color.parseColor("#9FB0D0"));
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t2.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams t2Lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            t2Lp.topMargin = (int) (10 * d);
            col.addView(t2, t2Lp);

            wm.addView(root, lp);
            overlay = root;
            overlayPkg = pkg;
        } catch (Throwable e) {
            Log.w(TAG, "遮罩添加失败（多半是没给悬浮窗权限）", e);
            overlay = null;
            overlayPkg = "";
        }
    }

    private void removeOverlay() {
        if (overlay == null) return;
        try {
            if (wm == null) wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            wm.removeView(overlay);
        } catch (Throwable e) {
            // 视图可能已被系统移除，忽略
        }
        overlay = null;
        overlayPkg = "";
    }
}
