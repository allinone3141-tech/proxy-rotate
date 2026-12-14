package com.proxyrotate.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Appels au serveur relais et donnees gardees sur le telephone. */
final class Api {
    static final String PREFS = "proxyrotate";
    static final String KEY_LINK = "lien";
    static final String KEY_PROXY = "proxy_json";   // dernieres infos recues
    static final String KEY_SIG_SEEN = "sig_vue";   // infos que la personne a deja vues dans l'app
    static final String KEY_SIG_LAST = "sig_last";  // infos les plus recentes
    static final String KEY_IP = "ip";
    static final String KEY_BUBBLE_Y = "bulle_y";
    static final String KEY_BUBBLE_OPEN = "bulle_ouverte";
    static final String KEY_WAIT_UNTIL = "attente_jusqua";   // heure a partir de laquelle on peut rechanger l'IP

    /** Le fournisseur (fxdx) impose 2 min entre deux changements d'IP. */
    static final long DIRECT_COOLDOWN_MS = 120_000L;
    private static final Pattern WAIT_SECONDS = Pattern.compile("(?i)(\\d+)\\s*(?:s\\b|sec|secs|second|seconds|seconde|secondes)");
    private static final Pattern WAIT_MINUTES = Pattern.compile("(?i)(\\d+)\\s*(?:min|mins|minute|minutes)\\b");

    private Api() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String link(Context c) {
        return prefs(c).getString(KEY_LINK, "").trim();
    }

    /**
     * Lien du serveur (Google Apps Script, .../exec?key=CODE) : infos du proxy a jour + rotation.
     * Tout autre lien https (ex. https://i.fxdx.in/actionlinks/do/changeip/...) : lien de rotation direct.
     */
    static boolean isServer(String link) {
        String host = hostOf(link);
        return "script.google.com".equals(host) || link.matches("(?s).*/exec\\?(.*&)?key=.*");
    }

    static boolean isDirect(String link) {
        return !link.isEmpty() && !isServer(link);
    }

    static String hostOf(String link) {
        try {
            String h = new URL(link).getHost();
            return h == null ? null : h.toLowerCase();
        } catch (Exception e) {
            return null;
        }
    }

    /** Verifie la forme du lien ; renvoie un message d'erreur ou null si c'est bon. */
    static String checkLink(String link) {
        if (link.isEmpty()) return "Colle d'abord le lien.";
        if (!link.startsWith("https://")) return "Le lien doit commencer par https://";
        if (link.contains(" ")) return "Le lien ne doit pas contenir d'espace.";
        String host = hostOf(link);
        if (host == null || host.isEmpty() || !host.contains(".")) return "Ce lien n'est pas valide.";
        if (isServer(link) && !link.contains("key=")) return "Il manque ?key=… (ton code d'accès) à la fin du lien du serveur.";
        return null;
    }

    /** action = "info" ou "rotate". A appeler hors du thread principal. */
    static JSONObject call(Context c, String action) throws Exception {
        String base = link(c);
        if (base.isEmpty()) throw new Exception("Aucun lien enregistré. Ouvre l'app pour le coller.");
        if (isDirect(base)) {
            if (!"rotate".equals(action)) throw new Exception("Mode lien direct : pas d'infos du proxy.");
            return rotateDirect(base);
        }
        String url = base + (base.contains("?") ? "&" : "?") + "action=" + action;
        Resp r = get(url);
        try {
            return new JSONObject(r.body);
        } catch (JSONException e) {
            throw new Exception("Réponse illisible du serveur (code " + r.code + "). Vérifie le lien d'accès.");
        }
    }

    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final String[] IP_KEYS = {"new_ip", "newIp", "newip", "ip", "IP", "current_ip", "proxy_ip", "external_ip", "public_ip"};
    private static final String[] MSG_KEYS = {"message", "msg", "result", "detail", "error", "status"};

    /** Ouvre le lien de rotation du fournisseur et traduit sa reponse (JSON ou texte). */
    static JSONObject rotateDirect(String link) throws Exception {
        Resp r = get(link);
        String text = r.body == null ? "" : r.body.trim();
        String ip = null, msg = null;
        Boolean success = null;
        try {
            JSONObject j = new JSONObject(text);
            JSONObject data = j.optJSONObject("data");
            ip = first(j, IP_KEYS);
            if (ip == null && data != null) ip = first(data, IP_KEYS);
            msg = first(j, MSG_KEYS);
            if (j.has("success")) success = j.optBoolean("success");
            else if (j.has("ok")) success = j.optBoolean("ok");
            String st = j.optString("status", "").toLowerCase();
            if (st.equals("error") || st.equals("fail") || st.equals("failed") || st.equals("ko")) success = false;
        } catch (JSONException notJson) {
            msg = text.replaceAll("(?s)<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        }
        if (ip == null) {
            Matcher m = IPV4.matcher(text);
            if (m.find()) ip = m.group();
        }
        boolean ok = r.code >= 200 && r.code < 300 && !Boolean.FALSE.equals(success);
        if (msg == null || msg.isEmpty() || (ok && msg.matches("(?i)(success|ok|done|true|changed)"))) {
            msg = ok ? "IP changée." : "Échec du changement d'IP (code " + r.code + ").";
        }
        if (msg.length() > 140) msg = msg.substring(0, 140) + "…";
        JSONObject out = new JSONObject();
        out.put("ok", ok);
        out.put("message", msg);
        if (ip != null) out.put("newIp", ip);
        long wait = ok ? DIRECT_COOLDOWN_MS : waitFromMessage(msg);
        if (wait > 0) out.put("attenteMs", wait);
        return out;
    }

    /** "Please wait 106 seconds" -> 106000 ; "attends 2 minutes" -> 120000 ; sinon 0. */
    static long waitFromMessage(String msg) {
        if (msg == null) return 0;
        Matcher m = WAIT_SECONDS.matcher(msg);
        if (m.find()) return Math.min(600, Long.parseLong(m.group(1))) * 1000L;
        m = WAIT_MINUTES.matcher(msg);
        if (m.find()) return Math.min(10, Long.parseLong(m.group(1))) * 60_000L;
        return 0;
    }

    private static String first(JSONObject o, String[] keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
        }
        return null;
    }

    static final class Resp {
        final int code;
        final String body;
        Resp(int code, String body) { this.code = code; this.body = body; }
    }

    private static Resp get(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(90000);
        con.setInstanceFollowRedirects(true);
        con.setRequestProperty("Accept", "application/json, text/plain, */*");
        try {
            int code = con.getResponseCode();
            InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
            return new Resp(code, in == null ? "" : read(in));
        } catch (java.net.UnknownHostException | java.net.SocketTimeoutException e) {
            throw new Exception("Pas de connexion Internet ou serveur trop lent. Réessaie.");
        } finally {
            con.disconnect();
        }
    }

    /** Garde les infos recues et renvoie true si elles different de celles deja vues. */
    static boolean storeInfo(Context c, JSONObject r) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit();
        String ip = str(r, "ip");
        if (ip != null) e.putString(KEY_IP, ip);
        JSONObject proxy = r.optJSONObject("proxy");
        boolean changed = false;
        if (proxy != null) {
            String sig = signature(proxy);
            e.putString(KEY_PROXY, proxy.toString());
            e.putString(KEY_SIG_LAST, sig);
            String seen = p.getString(KEY_SIG_SEEN, null);
            if (seen == null) e.putString(KEY_SIG_SEEN, sig);
            else changed = !seen.equals(sig);
        }
        e.apply();
        return changed;
    }

    static boolean hasUnseenChange(Context c) {
        SharedPreferences p = prefs(c);
        String seen = p.getString(KEY_SIG_SEEN, null);
        String last = p.getString(KEY_SIG_LAST, null);
        return seen != null && last != null && !seen.equals(last);
    }

    static void markSeen(Context c) {
        SharedPreferences p = prefs(c);
        String last = p.getString(KEY_SIG_LAST, null);
        if (last != null) p.edit().putString(KEY_SIG_SEEN, last).apply();
    }

    static JSONObject cachedProxy(Context c) {
        String s = prefs(c).getString(KEY_PROXY, null);
        if (s == null) return null;
        try { return new JSONObject(s); } catch (JSONException e) { return null; }
    }

    static String signature(JSONObject p) {
        return p.optString("server") + "|" + p.optString("port") + "|"
                + p.optString("username") + "|" + p.optString("password");
    }

    /** Valeur texte ou null (gere les null JSON). */
    static String str(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        String v = o.optString(key, "");
        return v.isEmpty() ? null : v;
    }

    /** Message lisible d'une reponse du serveur. */
    static String message(JSONObject r, String fallback) {
        String m = str(r, "message");
        if (m == null) m = str(r, "error");
        return m == null ? fallback : m;
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
