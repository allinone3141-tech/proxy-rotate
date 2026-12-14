package com.proxyrotate.app;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Bulle flottante au bord droit de l'ecran, avec le bouton "Changer l'IP". */
public class BubbleService extends Service {
    static final String ACTION_STOP = "com.proxyrotate.app.STOP";
    private static final String CHANNEL = "bulle";
    private static final long POLL_MS = 10 * 60 * 1000L;      // verifie le proxy toutes les 10 min
    private static final long MIN_INFO_GAP_MS = 30 * 1000L;   // pas plus d'une verification / 30 s

    static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private View root, panel, dot;
    private TextView handle, ipText, msgText, warnText;
    private Button rotateBtn;

    private boolean expanded;
    private boolean added;
    private boolean busy;
    private long waitUntil;       // fin du temps d'attente impose entre deux rotations
    private long lastInfoAt;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (p, key) -> main.post(this::updateWarning);

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refreshInfo(true);
            main.postDelayed(this, POLL_MS);
        }
    };

    private final Runnable countdown = new Runnable() {
        @Override public void run() {
            long left = waitUntil - System.currentTimeMillis();
            if (left <= 0) {
                resetButton();
                return;
            }
            rotateBtn.setEnabled(false);
            long sec = (left + 999) / 1000;
            rotateBtn.setText(String.format(java.util.Locale.ROOT, "Attends %d:%02d", sec / 60, sec % 60));
            main.postDelayed(this, 1000);
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        startAsForeground();
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        running = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildBubble();
        Api.prefs(this).registerOnSharedPreferenceChangeListener(prefListener);
        main.post(poll);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        main.removeCallbacksAndMessages(null);
        exec.shutdownNow();
        Api.prefs(this).unregisterOnSharedPreferenceChangeListener(prefListener);
        if (added) {
            try { wm.removeView(root); } catch (IllegalArgumentException ignored) { }
            added = false;
        }
        super.onDestroy();
    }

    // ---------- Notification obligatoire pour rester actif ----------

    private void startAsForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Bulle proxy", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, BubbleService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_sync)
                .setContentTitle("Bulle proxy active")
                .setContentText("Touche pour ouvrir Proxy Rotate")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Masquer la bulle", stop).build())
                .setOngoing(true)
                .build();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }

    // ---------- Bulle ----------

    @SuppressLint({"InflateParams", "ClickableViewAccessibility"})
    private void buildBubble() {
        Context themed = new ContextThemeWrapper(this, R.style.AppTheme);
        root = LayoutInflater.from(themed).inflate(R.layout.bubble, null);
        handle = root.findViewById(R.id.handle);
        panel = root.findViewById(R.id.panel);
        dot = root.findViewById(R.id.dot);
        ipText = root.findViewById(R.id.ip);
        msgText = root.findViewById(R.id.msg);
        warnText = root.findViewById(R.id.warn);
        rotateBtn = root.findViewById(R.id.rotate);

        String ip = Api.prefs(this).getString(Api.KEY_IP, null);
        ipText.setText("IP : " + (ip == null ? (Api.isDirect(Api.link(this)) ? "—" : "…") : ip));
        if (Api.isDirect(Api.link(this))) setDot(null);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = 0;
        lp.y = Api.prefs(this).getInt(Api.KEY_BUBBLE_Y, dp(160));

        setExpanded(Api.prefs(this).getBoolean(Api.KEY_BUBBLE_OPEN, true), false);
        wm.addView(root, lp);
        added = true;

        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        handle.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startY;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        startY = lp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = e.getRawY() - downY;
                        if (Math.abs(dy) > slop) moved = true;
                        if (moved) {
                            int max = getResources().getDisplayMetrics().heightPixels - root.getHeight();
                            lp.y = Math.max(0, Math.min(max, startY + (int) dy));
                            wm.updateViewLayout(root, lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) Api.prefs(BubbleService.this).edit().putInt(Api.KEY_BUBBLE_Y, lp.y).apply();
                        else setExpanded(!expanded, true);
                        return true;
                    default:
                        return false;
                }
            }
        });

        rotateBtn.setOnClickListener(v -> rotate());
        View.OnClickListener openApp = v -> {
            setExpanded(false, true);
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        };
        warnText.setOnClickListener(openApp);
        root.findViewById(R.id.open).setOnClickListener(openApp);

        updateWarning();

        waitUntil = Api.prefs(this).getLong(Api.KEY_WAIT_UNTIL, 0);
        if (waitUntil > System.currentTimeMillis()) main.post(countdown);
    }

    private void setExpanded(boolean open, boolean save) {
        expanded = open;
        panel.setVisibility(open ? View.VISIBLE : View.GONE);
        handle.setText(open ? "▶" : "◀");
        if (save) Api.prefs(this).edit().putBoolean(Api.KEY_BUBBLE_OPEN, open).apply();
        if (open) refreshInfo(false);
    }

    private void updateWarning() {
        if (root == null) return;
        boolean warn = Api.hasUnseenChange(this);
        warnText.setVisibility(warn ? View.VISIBLE : View.GONE);
        handle.setBackgroundResource(warn ? R.drawable.bg_handle_warn : R.drawable.bg_handle);
    }

    private void showMessage(String text, int color) {
        msgText.setText(text);
        msgText.setTextColor(color);
        msgText.setVisibility(View.VISIBLE);
    }

    private void setDot(String etat) {
        int res;
        if ("ok".equals(etat)) res = 0xFF22C55E;
        else if ("lent".equals(etat)) res = 0xFFFFBE5A;
        else if ("ko".equals(etat)) res = 0xFFF87171;
        else res = 0xFF8A80A3;
        dot.getBackground().mutate().setTint(res);
    }

    // ---------- Reseau ----------

    private void refreshInfo(boolean force) {
        if (Api.isDirect(Api.link(this))) return;   // lien direct : pas d'infos a recuperer
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastInfoAt < MIN_INFO_GAP_MS) return;
        lastInfoAt = now;
        exec.execute(() -> {
            try {
                JSONObject r = Api.call(this, "info");
                main.post(() -> onInfo(r));
            } catch (Exception ex) {
                String m = ex.getMessage();
                main.post(() -> { if (!busy) showMessage("⚠ " + m, 0xFFFFBE5A); });
            }
        });
    }

    private void onInfo(JSONObject r) {
        if (root == null) return;
        if (!r.optBoolean("ok")) {
            if (!busy) showMessage("⚠ " + Api.message(r, "Infos indisponibles."), 0xFFFFBE5A);
            return;
        }
        Api.storeInfo(this, r);
        String ip = Api.str(r, "ip");
        ipText.setText("IP : " + (ip == null ? "—" : ip));
        setDot(Api.str(r, "etat"));
        if (!busy && msgText.getText().toString().startsWith("⚠")) msgText.setVisibility(View.GONE);
        updateWarning();
    }

    private void rotate() {
        if (busy || System.currentTimeMillis() < waitUntil) return;
        busy = true;
        rotateBtn.setEnabled(false);
        rotateBtn.setText("Changement…");
        showMessage("Changement d'IP en cours, ça peut prendre quelques secondes…", 0xFFE9E4F7);
        exec.execute(() -> {
            try {
                JSONObject r = Api.call(this, "rotate");
                main.post(() -> onRotated(r));
            } catch (Exception ex) {
                String m = ex.getMessage();
                main.post(() -> {
                    busy = false;
                    resetButton();
                    showMessage("❌ " + m, 0xFFFCA5A5);
                });
            }
        });
    }

    private void onRotated(JSONObject r) {
        busy = false;
        if (root == null) return;
        boolean ok = r.optBoolean("ok");
        String newIp = Api.str(r, "newIp");
        if (ok && newIp != null) {
            ipText.setText("IP : " + newIp);
            Api.prefs(this).edit().putString(Api.KEY_IP, newIp).apply();
            setDot("ok");
        }
        showMessage((ok ? "✅ " : "❌ ") + Api.message(r, ok ? "IP changée." : "Échec du changement d'IP."),
                ok ? 0xFF86EFAC : 0xFFFCA5A5);

        long wait = r.optLong("attenteMs", 0);
        if (wait >= 1000) {
            waitUntil = System.currentTimeMillis() + wait;
            Api.prefs(this).edit().putLong(Api.KEY_WAIT_UNTIL, waitUntil).apply();
            main.removeCallbacks(countdown);
            main.post(countdown);
        } else {
            resetButton();
        }
    }

    private void resetButton() {
        if (busy) return;
        rotateBtn.setEnabled(true);
        rotateBtn.setText("Changer l'IP");
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
