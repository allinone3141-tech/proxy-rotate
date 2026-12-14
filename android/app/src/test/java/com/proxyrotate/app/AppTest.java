package com.proxyrotate.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.shadows.ShadowWindowManagerImpl;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Smoke tests against a fake relay server on localhost (no real proxy is touched). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AppTest {
    private ServerSocket server;
    private final List<String> calls = new ArrayList<>();
    private volatile String password = "secret1";
    private volatile int directCode = 200;
    private volatile String directBody = "{\"status\":\"success\",\"new_ip\":\"5.6.7.8\"}";
    private volatile String rotateJson =
            "{\"ok\":true,\"severity\":\"success\",\"message\":\"IP changée\",\"newIp\":\"9.9.9.9\",\"attenteMs\":60000}";
    private Context ctx;

    @Before
    public void setUp() throws Exception {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket sock = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
                    String first = in.readLine();
                    String line;
                    while ((line = in.readLine()) != null && !line.isEmpty()) { /* headers */ }
                    String path = first.split(" ")[1];
                    String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
                    synchronized (calls) { calls.add(path); }
                    String body;
                    int status = 200;
                    if (path.startsWith("/actionlinks/")) { body = directBody; status = directCode; }
                    else if (!q.contains("key=GOOD")) body = "{\"ok\":false,\"error\":\"Code d'accès invalide ou retiré.\"}";
                    else if (q.contains("action=rotate")) body = rotateJson;
                    else body = "{\"ok\":true,\"proxy\":{\"type\":\"SOCKS5\",\"server\":\"h.example\",\"port\":\"1234\","
                            + "\"username\":\"user1\",\"password\":\"" + password + "\"},\"ip\":\"1.1.1.1\",\"etat\":\"ok\"}";
                    byte[] b = body.getBytes(StandardCharsets.UTF_8);
                    OutputStream o = sock.getOutputStream();
                    o.write(("HTTP/1.1 " + status + " X\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    o.write(b);
                    o.flush();
                } catch (Exception ignored) { }
            }
        });
        t.setDaemon(true);
        t.start();
        ctx = RuntimeEnvironment.getApplication();
        Api.prefs(ctx).edit().clear().commit();
        BubbleService.running = false;
    }

    @After
    public void tearDown() throws Exception {
        server.close();
    }

    private String link(String key) {
        return "http://127.0.0.1:" + server.getLocalPort() + "/exec?key=" + key;
    }

    private static void waitFor(BooleanSupplier cond) throws InterruptedException {
        long end = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            if (cond.getAsBoolean()) return;
            Thread.sleep(30);
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("condition not reached in time", cond.getAsBoolean());
    }

    private static List<View> views(WindowManager wm) {
        ShadowWindowManagerImpl sw = Shadow.extract(wm);
        return sw.getViews();
    }

    private static void tap(View v) {
        long t = SystemClock.uptimeMillis();
        v.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 5, 5, 0));
        v.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, 5, 5, 0));
    }

    @Test
    public void linkValidation() {
        assertNotNull(Api.checkLink(""));
        assertNotNull(Api.checkLink("http://x/exec?key=a"));
        assertNotNull(Api.checkLink("https://script.google.com/macros/s/AB/exec"));   // serveur sans code
        assertNotNull(Api.checkLink("https://pas un lien"));
        assertNull(Api.checkLink("https://script.google.com/macros/s/AB/exec?key=K7f9Qx2mZt"));
        String fxdx = "https://i.fxdx.in/actionlinks/do/changeip/EXEMPLEtoken1234567890";
        assertNull(Api.checkLink(fxdx));
        assertTrue(Api.isDirect(fxdx));
        assertFalse(Api.isDirect("https://script.google.com/macros/s/AB/exec?key=K7f9Qx2mZt"));
    }

    private String direct() {
        return "http://127.0.0.1:" + server.getLocalPort() + "/actionlinks/do/changeip/TOKEN123";
    }

    @Test
    public void directLinkParsesProviderResponses() throws Exception {
        String link = direct();
        directCode = 200; directBody = "{\"status\":\"success\",\"new_ip\":\"5.6.7.8\"}";
        org.json.JSONObject r = Api.rotateDirect(link);
        assertTrue(r.getBoolean("ok"));
        assertEquals("5.6.7.8", r.getString("newIp"));
        assertEquals("IP changée.", r.getString("message"));
        assertEquals(120000, r.getLong("attenteMs"));   // 2 min apres un changement reussi

        directBody = "<html><body>IP changed. New IP: 5.6.7.9</body></html>";
        r = Api.rotateDirect(link);
        assertTrue(r.getBoolean("ok"));
        assertEquals("5.6.7.9", r.getString("newIp"));
        assertEquals("IP changed. New IP: 5.6.7.9", r.getString("message"));

        directBody = "{\"success\":false,\"message\":\"Please wait 60 seconds\"}";
        r = Api.rotateDirect(link);
        assertFalse(r.getBoolean("ok"));
        assertEquals("Please wait 60 seconds", r.getString("message"));
        assertEquals(60000, r.getLong("attenteMs"));    // temps lu dans le message du fournisseur

        directCode = 429; directBody = "Too many requests";
        r = Api.rotateDirect(link);
        assertFalse(r.getBoolean("ok"));
        assertEquals("Too many requests", r.getString("message"));
        assertFalse(r.has("attenteMs"));
        assertEquals(106000, Api.waitFromMessage("Attends 106 secondes"));
        assertEquals(120000, Api.waitFromMessage("try again in 2 minutes"));
        assertEquals(0, Api.waitFromMessage("Proxy offline"));
    }

    @Test
    public void directLinkInBubbleAndMainScreen() throws Exception {
        Api.prefs(ctx).edit().putString(Api.KEY_LINK, direct()).commit();
        ShadowSettings.setCanDrawOverlays(true);
        ServiceController<BubbleService> sc = Robolectric.buildService(BubbleService.class).create();
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        View root = views(wm).get(0);
        TextView ip = root.findViewById(R.id.ip);
        Button rotate = root.findViewById(R.id.rotate);
        assertEquals("IP : —", ip.getText().toString());

        rotate.performClick();
        waitFor(() -> ip.getText().toString().equals("IP : 5.6.7.8"));
        assertFalse(rotate.isEnabled());
        assertTrue(rotate.getText().toString(), rotate.getText().toString().matches("Attends (2:00|1:5\\d)"));
        synchronized (calls) {
            assertEquals(1, calls.size());   // une seule requete : la rotation, aucune demande d'infos
            assertTrue(calls.get(0).startsWith("/actionlinks/"));
        }
        rotate.performClick();               // pendant l'attente : rien n'est envoye
        Thread.sleep(200);
        synchronized (calls) { assertEquals(1, calls.size()); }

        // bulle fermee puis relancee pendant l'attente : le compte a rebours continue
        sc.destroy();
        Robolectric.buildService(BubbleService.class).create();
        View root2 = null;
        for (View v : views(wm)) if (v.findViewById(R.id.rotate) != null) root2 = v;
        Button rotate2 = root2.findViewById(R.id.rotate);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(rotate2.isEnabled());
        assertTrue(rotate2.getText().toString().startsWith("Attends "));

        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        TextView status = a.findViewById(R.id.infoStatus);
        assertTrue(status.getText().toString().contains("Mode lien direct"));
        assertEquals(0, ((LinearLayout) a.findViewById(R.id.rows)).getChildCount());
        synchronized (calls) { assertEquals(1, calls.size()); }   // l'ecran n'a pas declenche de rotation
    }

    @Test
    public void savingFxdxLinkIsAccepted() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        TextView edit = a.findViewById(R.id.link);
        edit.setText("https://i.fxdx.in/actionlinks/do/changeip/EXEMPLEtoken1234567890");
        a.findViewById(R.id.saveLink).performClick();
        TextView ls = a.findViewById(R.id.linkStatus);
        assertTrue(ls.getText().toString(), ls.getText().toString().startsWith("✅ Lien de rotation enregistré"));
        assertEquals("https://i.fxdx.in/actionlinks/do/changeip/EXEMPLEtoken1234567890", Api.link(ctx));
        synchronized (calls) { assertEquals(0, calls.size()); }   // enregistrer ne change pas l'IP
    }

    @Test
    public void mainScreenShowsProxyAndCopies() throws Exception {
        Api.prefs(ctx).edit().putString(Api.KEY_LINK, link("GOOD")).commit();
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        LinearLayout rows = a.findViewById(R.id.rows);
        waitFor(() -> rows.getChildCount() == 5);
        TextView status = a.findViewById(R.id.infoStatus);
        assertEquals("IP actuelle : 1.1.1.1", status.getText().toString());

        a.findViewById(R.id.copyColon).performClick();
        ClipboardManager cm = ctx.getSystemService(ClipboardManager.class);
        assertEquals("h.example:1234:user1:secret1", cm.getPrimaryClip().getItemAt(0).getText().toString());
        a.findViewById(R.id.copyUrl).performClick();
        assertEquals("socks5://user1:secret1@h.example:1234", cm.getPrimaryClip().getItemAt(0).getText().toString());
    }

    @Test
    public void badCodeShowsServerError() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        TextView edit = a.findViewById(R.id.link);
        edit.setText("https://script.google.com/macros/s/AB/exec");   // serveur sans key= -> refuse localement
        a.findViewById(R.id.saveLink).performClick();
        TextView ls = a.findViewById(R.id.linkStatus);
        assertTrue(ls.getText().toString().contains("key="));

        Api.prefs(ctx).edit().putString(Api.KEY_LINK, link("BAD")).commit();
        a.findViewById(R.id.refresh).performClick();
        TextView status = a.findViewById(R.id.infoStatus);
        waitFor(() -> status.getText().toString().contains("invalide"));
    }

    @Test
    public void bubbleTogglesRotatesAndWarnsOnProxyChange() throws Exception {
        Api.prefs(ctx).edit().putString(Api.KEY_LINK, link("GOOD")).commit();
        ShadowSettings.setCanDrawOverlays(true);
        ServiceController<BubbleService> sc = Robolectric.buildService(BubbleService.class).create();
        BubbleService svc = sc.get();
        assertTrue(BubbleService.running);

        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        List<View> views = views(wm);
        assertEquals(1, views.size());
        View root = views.get(0);
        TextView handle = root.findViewById(R.id.handle);
        View panel = root.findViewById(R.id.panel);
        TextView ip = root.findViewById(R.id.ip);
        Button rotate = root.findViewById(R.id.rotate);
        TextView warn = root.findViewById(R.id.warn);

        // ouverte par defaut, recoit l'IP
        assertEquals(View.VISIBLE, panel.getVisibility());
        waitFor(() -> ip.getText().toString().equals("IP : 1.1.1.1"));

        // fleche : masquer puis afficher
        tap(handle);
        assertEquals(View.GONE, panel.getVisibility());
        assertEquals("◀", handle.getText().toString());
        tap(handle);
        assertEquals(View.VISIBLE, panel.getVisibility());
        assertEquals("▶", handle.getText().toString());

        // changer l'IP -> nouvelle IP + compte a rebours
        rotate.performClick();
        waitFor(() -> ip.getText().toString().equals("IP : 9.9.9.9"));
        assertFalse(rotate.isEnabled());
        assertTrue(rotate.getText().toString().startsWith("Attends "));
        TextView msg = root.findViewById(R.id.msg);
        assertTrue(msg.getText().toString().contains("IP changée"));
        synchronized (calls) {
            assertEquals(1, calls.stream().filter(c -> c.contains("action=rotate")).count());
        }
        // un second appui pendant l'attente ne fait rien
        rotate.performClick();
        Thread.sleep(200);
        synchronized (calls) {
            assertEquals(1, calls.stream().filter(c -> c.contains("action=rotate")).count());
        }

        // le mot de passe du proxy change -> alerte orange dans la bulle
        assertEquals(View.GONE, warn.getVisibility());
        password = "secret2";
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(11)); // relance la verification
        waitFor(() -> warn.getVisibility() == View.VISIBLE);

        // ouvrir l'app marque les infos comme vues -> l'alerte disparait
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        LinearLayout rows = a.findViewById(R.id.rows);
        waitFor(() -> rows.getChildCount() == 5 && warn.getVisibility() == View.GONE);
        TextView status = a.findViewById(R.id.infoStatus);
        assertTrue(status.getText().toString().startsWith("⚠ Le proxy a changé"));

        sc.destroy();
        assertFalse(BubbleService.running);
        assertFalse("bubble must be removed", views(wm).contains(root));
    }

    @Test
    public void rotateFailureReenablesButton() throws Exception {
        rotateJson = "{\"ok\":false,\"severity\":\"error\",\"message\":\"Trop tôt\",\"newIp\":null,\"attenteMs\":null}";
        Api.prefs(ctx).edit().putString(Api.KEY_LINK, link("GOOD")).commit();
        ShadowSettings.setCanDrawOverlays(true);
        Robolectric.buildService(BubbleService.class).create();
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        View root = views(wm).get(0);
        Button rotate = root.findViewById(R.id.rotate);
        TextView msg = root.findViewById(R.id.msg);
        rotate.performClick();
        waitFor(() -> msg.getText().toString().contains("Trop tôt"));
        assertTrue(rotate.isEnabled());
        assertEquals("Changer l'IP", rotate.getText().toString());
    }

    @Test
    public void serviceStopsWithoutOverlayPermission() {
        ShadowSettings.setCanDrawOverlays(false);
        ServiceController<BubbleService> sc = Robolectric.buildService(BubbleService.class).create();
        assertFalse(BubbleService.running);
        assertTrue(shadowOf(sc.get()).isStoppedBySelf());
    }
}
