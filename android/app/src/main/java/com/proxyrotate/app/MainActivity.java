package com.proxyrotate.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();

    private EditText linkEdit;
    private TextView linkStatus, infoStatus;
    private Button allowOverlay, toggleBubble;
    private LinearLayout rows, copyAllRow;
    private boolean showPassword;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        linkEdit = findViewById(R.id.link);
        linkStatus = findViewById(R.id.linkStatus);
        infoStatus = findViewById(R.id.infoStatus);
        allowOverlay = findViewById(R.id.allowOverlay);
        toggleBubble = findViewById(R.id.toggleBubble);
        rows = findViewById(R.id.rows);
        copyAllRow = findViewById(R.id.copyAllRow);

        linkEdit.setText(Api.link(this));
        findViewById(R.id.saveLink).setOnClickListener(v -> saveLink());
        findViewById(R.id.refresh).setOnClickListener(v -> loadInfo());
        allowOverlay.setOnClickListener(v -> openOverlaySettings());
        toggleBubble.setOnClickListener(v -> toggleBubble());
        findViewById(R.id.copyColon).setOnClickListener(v -> copyAll(false));
        findViewById(R.id.copyUrl).setOnClickListener(v -> copyAll(true));
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateBubbleUi();
        if (Api.isDirect(Api.link(this))) {
            showDirectMode();
            return;
        }
        showProxy(Api.cachedProxy(this));
        if (!Api.link(this).isEmpty()) loadInfo();
    }

    @Override
    protected void onDestroy() {
        exec.shutdownNow();
        super.onDestroy();
    }

    // ---------- 1. Lien d'acces ----------

    private void saveLink() {
        String link = linkEdit.getText().toString().trim().replace("\n", "");
        String err = Api.checkLink(link);
        if (err != null) {
            setStatus(linkStatus, "❌ " + err, R.color.err);
            return;
        }
        String old = Api.link(this);
        android.content.SharedPreferences.Editor e = Api.prefs(this).edit().putString(Api.KEY_LINK, link);
        if (!link.equals(old)) {
            // nouveau lien : on repart de zero pour l'alerte "proxy modifie"
            e.remove(Api.KEY_SIG_SEEN).remove(Api.KEY_SIG_LAST).remove(Api.KEY_PROXY).remove(Api.KEY_IP)
                    .remove(Api.KEY_WAIT_UNTIL);
        }
        e.apply();
        if (Api.isDirect(link)) {
            setStatus(linkStatus, "✅ Lien de rotation enregistré. Touche « Afficher la bulle », puis « Changer l'IP » pour tester.", R.color.ok);
            showDirectMode();
            return;
        }
        setStatus(linkStatus, "Vérification du lien…", R.color.muted);
        loadInfo();
    }

    /** Lien de rotation direct : le bouton marche, mais l'app ne connait pas les infos du proxy. */
    private void showDirectMode() {
        rows.removeAllViews();
        copyAllRow.setVisibility(View.GONE);
        String ip = Api.prefs(this).getString(Api.KEY_IP, null);
        setStatus(infoStatus, (ip != null ? "Dernière IP : " + ip + "\n\n" : "")
                + "Mode lien direct : le bouton « Changer l'IP » fonctionne, mais l'app ne reçoit pas "
                + "les infos du proxy (serveur, port, mot de passe). Si le proxy change, il faudra coller "
                + "le nouveau lien ici. Pour des infos toujours à jour, utilise le lien du serveur (voir le guide).",
                R.color.muted);
    }

    // ---------- 2. Bulle ----------

    private void updateBubbleUi() {
        boolean allowed = Settings.canDrawOverlays(this);
        allowOverlay.setVisibility(allowed ? View.GONE : View.VISIBLE);
        toggleBubble.setText(BubbleService.running ? "Masquer la bulle" : "Afficher la bulle");
    }

    private void openOverlaySettings() {
        Toast.makeText(this, "Active « Proxy Rotate » puis reviens ici.", Toast.LENGTH_LONG).show();
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private void toggleBubble() {
        if (BubbleService.running) {
            stopService(new Intent(this, BubbleService.class));
            BubbleService.running = false;
            updateBubbleUi();
            return;
        }
        if (Api.link(this).isEmpty()) {
            Toast.makeText(this, "Enregistre d'abord ton lien.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        startForegroundService(new Intent(this, BubbleService.class));
        BubbleService.running = true;
        updateBubbleUi();
        moveTaskToBack(true);
    }

    // ---------- 3. Infos du proxy ----------

    private void loadInfo() {
        if (Api.isDirect(Api.link(this))) {
            showDirectMode();
            return;
        }
        if (Api.link(this).isEmpty()) {
            setStatus(infoStatus, "Enregistre d'abord ton lien d'accès.", R.color.muted);
            return;
        }
        if (loading) return;
        loading = true;
        setStatus(infoStatus, "Chargement…", R.color.muted);
        exec.execute(() -> {
            JSONObject r = null;
            String err = null;
            try {
                r = Api.call(this, "info");
            } catch (Exception ex) {
                err = ex.getMessage();
            }
            JSONObject res = r;
            String error = err;
            main.post(() -> onInfo(res, error));
        });
    }

    private void onInfo(JSONObject r, String error) {
        loading = false;
        if (isFinishing() || isDestroyed()) return;
        if (r == null || !r.optBoolean("ok")) {
            String m = error != null ? error : Api.message(r, "Infos indisponibles.");
            setStatus(infoStatus, "❌ " + m, R.color.err);
            if (linkStatus.getVisibility() == View.VISIBLE) setStatus(linkStatus, "❌ " + m, R.color.err);
            return;
        }
        boolean changed = Api.storeInfo(this, r);
        Api.markSeen(this);
        String ip = Api.str(r, "ip");
        setStatus(infoStatus, changed
                        ? "⚠ Le proxy a changé : mets à jour ton app de proxy avec ces nouvelles infos."
                        : "IP actuelle : " + (ip == null ? "—" : ip),
                changed ? R.color.warn : R.color.ok);
        if (linkStatus.getVisibility() == View.VISIBLE) setStatus(linkStatus, "✅ Lien enregistré et vérifié.", R.color.ok);
        showProxy(r.optJSONObject("proxy"));
    }

    private void showProxy(JSONObject p) {
        rows.removeAllViews();
        copyAllRow.setVisibility(p == null ? View.GONE : View.VISIBLE);
        if (p == null) return;
        addRow("Type", p.optString("type", "SOCKS5"), false);
        addRow("Serveur", p.optString("server"), false);
        addRow("Port", p.optString("port"), false);
        addRow("Identifiant", p.optString("username"), false);
        addRow("Mot de passe", p.optString("password"), true);
    }

    private void addRow(String label, String value, boolean secret) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(12);
        l.setTextColor(getColor(R.color.muted));
        texts.addView(l);

        TextView v = new TextView(this);
        v.setText(secret && !showPassword ? "••••••••" : value);
        v.setTextSize(15);
        v.setTypeface(Typeface.MONOSPACE);
        v.setTextColor(getColor(R.color.text));
        v.setTextIsSelectable(true);
        texts.addView(v);

        if (secret) {
            TextView eye = smallButton(showPassword ? "Cacher" : "Voir");
            eye.setOnClickListener(x -> {
                showPassword = !showPassword;
                showProxy(Api.cachedProxy(this));
            });
            row.addView(eye);
        }
        TextView copy = smallButton("Copier");
        copy.setOnClickListener(x -> copy(label, value));
        row.addView(copy);

        rows.addView(row);
    }

    private TextView smallButton(String text) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(getColor(R.color.accent));
        b.setBackgroundResource(R.drawable.bg_chip);
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(8));
        b.setLayoutParams(lp);
        return b;
    }

    private void copyAll(boolean asUrl) {
        JSONObject p = Api.cachedProxy(this);
        if (p == null) return;
        String s = asUrl
                ? p.optString("type", "SOCKS5").toLowerCase() + "://" + p.optString("username") + ":"
                  + p.optString("password") + "@" + p.optString("server") + ":" + p.optString("port")
                : p.optString("server") + ":" + p.optString("port") + ":"
                  + p.optString("username") + ":" + p.optString("password");
        copy("Proxy", s);
    }

    private void copy(String label, String value) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText(label, value));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, label + " copié", Toast.LENGTH_SHORT).show();
    }

    private void setStatus(TextView t, String text, int colorRes) {
        t.setText(text);
        t.setTextColor(getColor(colorRes));
        t.setVisibility(View.VISIBLE);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
