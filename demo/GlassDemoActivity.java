package com.zerkinl.glass.demo;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.zerkinl.glass.GlassBackdrop;
import com.zerkinl.glass.GlassPresets;
import com.zerkinl.glass.GlassView;

/**
 * Shortest working example: a panel of glass floating over a moving page.
 *
 * <p>Run it with {@code am start -n <your.package>/.demo.GlassDemoActivity} and
 * copy the four lines marked below into your own screen. The moving page here
 * stands in for the browser's page: the glass only needs a {@code SurfaceView}
 * under the panel and a fresh picture of it.
 */
public class GlassDemoActivity extends Activity {

    private SurfaceView page;
    private GlassView glass;
    private GlassBackdrop backdrop;
    private Choreographer.FrameCallback loop;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        GlassView.enabled = true;

        FrameLayout root = new FrameLayout(this);
        setContentView(root);

        // --- the page ---------------------------------------------------------
        page = new SurfaceView(this);
        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { tick(0); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) { }
        });

        // --- the panel --------------------------------------------------------
        float d = getResources().getDisplayMetrics().density;
        FrameLayout panel = new FrameLayout(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(54 * d));
        plp.gravity = Gravity.BOTTOM;
        plp.leftMargin = Math.round(12 * d);
        plp.rightMargin = Math.round(12 * d);
        plp.bottomMargin = Math.round(24 * d);
        root.addView(panel, plp);

        // 1) the glass itself, over the whole panel
        glass = GlassPresets.bar(this);
        glass.setInset(Math.round(12 * d));
        glass.setTint(Color.argb(56, 32, 33, 36));
        panel.addView(glass, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2) the panel's own content sits above the glass
        TextView label = new TextView(this);
        label.setText("Жидкое стекло");
        label.setTextColor(Color.WHITE);
        label.setGravity(Gravity.CENTER);
        panel.addView(label, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        glass.bringToFront();

        // 3) the picture behind: pad = room for the refraction, fallback = flat colour
        backdrop = new GlassBackdrop(panel, glass);
        backdrop.pad(Math.round(12 * d)).fallback(Color.rgb(32, 33, 36));
        backdrop.refresh();

        // --- refresh loop ----------------------------------------------------
        // In a real app this belongs on scroll (every frame while the page moves),
        // not on a permanent loop: here the page moves by itself, so we follow it.
        loop = new Choreographer.FrameCallback() {
            @Override public void doFrame(long nanos) {
                tick(nanos);
                backdrop.refresh();
                Choreographer.getInstance().postFrameCallback(this);
            }
        };
        Choreographer.getInstance().postFrameCallback(loop);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Choreographer.getInstance().removeFrameCallback(loop);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (loop != null) Choreographer.getInstance().postFrameCallback(loop);
    }

    /** Stand-in for a page: a few bands drifting upwards. */
    private void tick(long nanos) {
        SurfaceHolder h = page.getHolder();
        if (h.getSurface() == null || !h.getSurface().isValid()) return;
        Canvas c = null;
        try {
            c = h.lockCanvas();
            if (c == null) return;
            int w = c.getWidth();
            int hh = c.getHeight();
            c.drawColor(Color.rgb(245, 246, 250));
            Paint p = new Paint();
            float t = (nanos / 1000000L % 4000L) / 4000f;
            for (int i = 0; i < 6; i++) {
                float y = ((i + t * 2) % 6) / 6f * hh;
                p.setColor(i % 2 == 0 ? Color.rgb(90, 120, 220) : Color.rgb(240, 120, 90));
                c.drawRect(w * 0.08f, y, w * 0.92f, y + hh * 0.12f, p);
            }
        } finally {
            if (c != null) h.unlockCanvasAndPost(c);
        }
    }
}
