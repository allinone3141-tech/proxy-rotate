package com.proxyrotate.app;

import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.shadows.ShadowWindowManagerImpl;

import java.io.FileOutputStream;

/** Renders the screens to PNG for a visual check (only when -Dshots.dir is set). */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "w393dp-h852dp-xxhdpi")
public class ScreenshotTest {

    private static void save(View v, int w, int h, String name) throws Exception {
        String dir = System.getProperty("shots.dir");
        if (dir == null) return;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                h > 0 ? View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                      : View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        Bitmap b = Bitmap.createBitmap(v.getMeasuredWidth(), v.getMeasuredHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.parseColor("#9AA3AE"));
        v.draw(c);
        try (FileOutputStream o = new FileOutputStream(dir + "/" + name + ".png")) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }

    @Test
    public void render() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        Api.prefs(ctx).edit().clear()
                .putString(Api.KEY_LINK, "https://script.google.com/macros/s/AKfy-exemple/exec?key=K7f9Qx2mZt")
                .putString(Api.KEY_PROXY, "{\"type\":\"SOCKS5\",\"server\":\"proxy.exemple.com\",\"port\":\"14749\",\"username\":\"utilisateur1\",\"password\":\"xxxxxxxxxxxx\"}")
                .putString(Api.KEY_IP, "203.0.113.45")
                .commit();

        MainActivity a = Robolectric.buildActivity(MainActivity.class).create().start().get();
        a.findViewById(R.id.infoStatus).setVisibility(View.VISIBLE);
        ((android.widget.TextView) a.findViewById(R.id.infoStatus)).setText("IP actuelle : 203.0.113.45");
        java.lang.reflect.Method m = MainActivity.class.getDeclaredMethod("showProxy", org.json.JSONObject.class);
        m.setAccessible(true);
        m.invoke(a, Api.cachedProxy(ctx));
        View content = a.findViewById(android.R.id.content);
        int w = ctx.getResources().getDisplayMetrics().widthPixels;
        save(content, w, 0, "main");

        ShadowSettings.setCanDrawOverlays(true);
        Robolectric.buildService(BubbleService.class).create();
        shadowOf(Looper.getMainLooper()).idle();
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        ShadowWindowManagerImpl sw = Shadow.extract(wm);
        View bubble = null;
        for (View v : sw.getViews()) if (v.findViewById(R.id.rotate) != null) bubble = v;
        android.widget.TextView msg = bubble.findViewById(R.id.msg);
        msg.setText("✅ IP changée");
        msg.setTextColor(0xFF86EFAC);
        msg.setVisibility(View.VISIBLE);
        ((android.widget.TextView) bubble.findViewById(R.id.ip)).setText("IP : 203.0.113.45");
        bubble.findViewById(R.id.warn).setVisibility(View.VISIBLE);
        bubble.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        save(bubble, bubble.getMeasuredWidth(), 0, "bulle_ouverte");
        bubble.findViewById(R.id.panel).setVisibility(View.GONE);
        ((android.widget.TextView) bubble.findViewById(R.id.handle)).setText("◀");
        bubble.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        save(bubble, bubble.getMeasuredWidth(), 0, "bulle_masquee");
    }
}
