package com.zerkinl.glass;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

/**
 * Liquid glass for panels and sheets, drawn by the GPU.
 *
 * <h3>What it does</h3>
 * Takes a picture of whatever lies behind the panel ({@link #setBackdrop}),
 * uploads it as a texture and draws it back inside a rounded shape: the middle is
 * frosted, a narrow lip along the rim is taken from the sharp picture and pulled
 * outwards along the surface normal — that is the refraction, and it is what makes
 * this read as glass rather than as a blurred rectangle.
 *
 * <h3>Why the backdrop is passed in</h3>
 * The glass cannot see the window it sits in. A {@code SurfaceView}, a video, another
 * app's window: none of them are in a bitmap this view could sample. So the caller
 * hands over the pixels: one picture of the area behind the panel, with a little
 * spare page around it, and calls {@link #setBackdrop} again when that area changes.
 *
 * <h3>Threads</h3>
 * Nothing GL happens on the UI thread. A surface arrives, and a thread of our own
 * takes it: it builds the context, uploads the picture, runs the two blur passes and
 * draws the panel. The UI thread only hands a bitmap over — a rectangle and a few
 * numbers — and goes back to scrolling. This is the difference between a feed that
 * runs at 60 and a feed that stutters: the whole cost of the glass used to sit
 * inside the frame the list was trying to draw.
 *
 * <p>The picture handed over is <em>borrowed</em>: the GL thread calls the
 * {@code release} you passed once the pixels are in the texture, which is where
 * {@link GlassBackdrop} gets its bitmap back for the next capture. Two of them are
 * enough to keep the readback busy without ever copying pixels twice.
 *
 * <h3>What it costs</h3>
 * A frame is drawn when a picture arrives, when the look changes, or while the body
 * is still settling. There is no animation loop and no per-frame copy.
 *
 * <h3>Turning it on and off</h3>
 * Everything hangs off {@link #enabled}. Off: the surface stays transparent, nothing
 * is drawn, and the view under it shows through.
 *
 * <h3>Removing it</h3>
 * Delete these six files and the branch that creates the view.
 */
public class GlassView extends TextureView implements TextureView.SurfaceTextureListener {

    /**
     * The one switch. Off by default: the view draws nothing and stays transparent, so
     * a call site that has not been touched keeps its own background.
     */
    public static volatile boolean enabled = false;

    /** Flip the switch and bring every glass view under {@code root} up to date. */
    public static void applyTo(View root, boolean on) {
        enabled = on;
        if (root == null) return;
        if (root instanceof GlassView) {
            ((GlassView) root).refresh();
        } else if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0, n = g.getChildCount(); i < n; i++) applyTo(g.getChildAt(i), on);
        }
    }

    /**
     * True when this device can draw the layer at all. Deliberately independent of
     * {@link #enabled}: this is what a settings screen asks before offering the switch.
     */
    public static boolean supported(Context c) {
        if (c == null || Build.VERSION.SDK_INT < 26) return false;
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return true;
        return am.getDeviceConfigurationInfo().reqGlEsVersion >= 0x20000;
    }

    // --- the look, in pixels ------------------------------------------------------

    float radiusPx = 36;
    float lipPx = 12;
    float bevelPx = 24;
    float refractPx = 12;
    float lensK = 0.015f;
    /** how far the body may squash, as a fraction of its size */
    float liquidK = 0.035f;
    float chromaK = 0.05f;
    float haloPx = 0.8f;
    float blurPx = 12;
    float clarityK = 0.3f;
    float satK = 1.3f;
    float gradK = 0.03f;
    float rimK = 0.55f;
    float shadowK = 0.5f;
    float tintR = 1f, tintG = 1f, tintB = 1f, tintA = 0.045f;
    /** room inside the view for the shadow to fall into */
    float inset = 0;
    float lightX = -0.4f, lightY = -0.85f;

    // --- the handoff to the GL thread ---------------------------------------------

    /** guards everything below that both threads touch */
    private final Object lock = new Object();

    /** all of this lives on the GL thread, and only there */
    private final GlassScene scene = new GlassScene();

    private GLThread gl;
    private volatile boolean glReady;

    /** the picture waiting to be uploaded; the newest one wins */
    private Bitmap nextPic;
    private int nextPadX, nextPadY, nextW, nextH;
    private float nextBlur;
    private Runnable nextRelease;
    private boolean nextStale;
    /** the look changed: resend the uniforms and draw once more */
    private boolean lookDirty = true;

    /** size of the surface in pixels, written by the UI thread, read by the GL thread */
    private volatile int viewW, viewH;

    // the body of the glass: one spring per axis, as fractions of its own size.
    // Stepped on the GL thread under `lock`, read by the shader.
    float sqX, sqY;
    private float sqVX, sqVY;
    private long springAt;

    // --- scratch on the UI thread -------------------------------------------------

    private final Rect panelRect = new Rect();
    private final Rect cropRect = new Rect();
    private final Rect dstRect = new Rect();
    private final Paint copyPaint = new Paint();
    /** two copies for callers that hand over a page plus a rect, instead of the crop */
    private final Bitmap[] copy = new Bitmap[2];
    private final boolean[] copyBusy = new boolean[2];

    /** the flat colour to show when there is nothing to photograph, 0 if none */
    private int lastColor;
    private Bitmap flat;

    /**
     * Asked when the context is new and there is nothing to show: the backdrop sets
     * this to take a fresh picture. Without it the pane would stay empty after a
     * surface was recreated, until the page happened to move.
     */
    volatile Runnable onPictureNeeded;

    public GlassView(Context c) {
        super(c);
        setOpaque(false);
        setSurfaceTextureListener(this);
        setClickable(false);
        setFocusable(false);
    }

    // --- the look -----------------------------------------------------------------

    /** corner radius in pixels; negative = a pill */
    public void setRadius(float px) {
        radiusPx = px < 0 ? 1e6f : Math.max(0f, px);
        refresh();
    }

    /** how far inside the edge the picture stays sharp, in pixels; 8–14 is glass */
    public void setLip(float px) {
        lipPx = Math.max(1f, px);
        refresh();
    }

    /** where the bevel ramp ends, in pixels; must be at least the lip */
    public void setBevel(float px) {
        bevelPx = Math.max(lipPx, px);
        refresh();
    }

    /**
     * The refraction itself: how far the rim pulls the page along the normal, in
     * pixels. 0 leaves a plain pane; 8–16 reads as a bevelled slab. This is the knob
     * that Canvas cannot offer at all.
     */
    public void setRefract(float px) {
        refractPx = Math.max(0f, px);
        refresh();
    }

    /** a whole-panel magnification, 0..0.1: makes the slab feel thick */
    public void setLens(float k) {
        lensK = Math.max(0f, Math.min(0.2f, k));
        refresh();
    }

    /** the red/blue split at the lip, 0..0.05 */
    public void setChroma(float k) {
        chromaK = Math.max(0f, k);
        refresh();
    }

    /** blur radius in pixels; 0 leaves an almost clear pane */
    public void setBlur(float px) {
        blurPx = Math.max(0f, px);
        refresh();
    }

    /** how much of the sharp page shows through the frost, 0..1 */
    public void setClarity(float k) {
        clarityK = Math.max(0f, Math.min(1f, k));
        refresh();
    }

    /** colour, kept alive behind the frost; 1 = as it is, 1.3 = a little livelier */
    public void setSaturation(float k) {
        satK = Math.max(0f, k);
        refresh();
    }

    /** a slight vertical gradient across the slab, 0..0.1 */
    public void setGradient(float k) {
        gradK = Math.max(0f, Math.min(0.2f, k));
        refresh();
    }

    /** the bright rim on the lit side, 0..1.5 */
    public void setRim(float k) {
        rimK = Math.max(0f, Math.min(1.5f, k));
        refresh();
    }

    /** the red/blue halo where the page under the lip is busy, in pixels */
    public void setHalo(float px) {
        haloPx = Math.max(0f, px);
        refresh();
    }

    /** an ARGB tint; only its alpha matters much, and small is right */
    public void setTint(int argb) {
        tintR = Color.red(argb) / 255f;
        tintG = Color.green(argb) / 255f;
        tintB = Color.blue(argb) / 255f;
        tintA = Color.alpha(argb) / 255f;
        refresh();
    }

    /** how strong the drop shadow is, 0..1.5 */
    public void setShadow(float k) {
        shadowK = Math.max(0f, Math.min(1.5f, k));
        refresh();
    }

    /** the same call as the Canvas variant, so a call site does not change */
    @Override public void setElevation(float px) {
        float d = getResources().getDisplayMetrics().density;
        setShadow(px / (12f * Math.max(1f, d)));
    }

    /** leave room inside the view for the shadow; 0 = the panel is the whole view */
    public void setInset(float px) {
        inset = Math.max(0f, px);
        refresh();
    }

    /** where the light comes from, in -1..1 on each axis */
    public void setLight(float x, float y) {
        lightX = x;
        lightY = y;
        refresh();
    }

    /**
     * How far the body squashes when it is pushed, as a fraction of its size, 0..0.08.
     * The glass leans into the movement and springs back with a short wobble; with
     * this at 0 it is a rigid pane again.
     */
    public void setLiquid(float k) {
        liquidK = Math.max(0f, Math.min(0.08f, k));
        refresh();
    }

    /**
     * Push the glass sideways: {@code dx}, {@code dy} are the pixels it was just
     * moved by. Dim the movement and it wobbles — the mass is real, so the shape
     * follows a little behind and settles.
     */
    public void kick(float dx, float dy) {
        if (!enabled || liquidK <= 0f) return;
        int w = viewW, h = viewH;
        if (w <= 0 || h <= 0) return;
        float kx = Math.max(-1f, Math.min(1f, dx / w));
        float ky = Math.max(-1f, Math.min(1f, dy / h));
        synchronized (lock) {
            sqVX += kx * 1.2f;
            sqVY += ky * 1.2f;
            springAt = 0;
            lock.notifyAll();
        }
    }

    /** true while the body is still settling, so a frame has to be drawn */
    private boolean springBusy() {
        return Math.abs(sqX) > 0.0006f || Math.abs(sqY) > 0.0006f
                || Math.abs(sqVX) > 0.003f || Math.abs(sqVY) > 0.003f;
    }

    private void stepSpring() {
        long now = System.nanoTime();
        float dt = springAt == 0 ? 1f / 60f : (now - springAt) / 1e9f;
        if (dt > 0.05f) dt = 0.05f;
        springAt = now;
        // stiff enough not to feel like jelly on a plate, damped enough to stop
        // after a swing and a half
        float k = 150f, c = 13f;
        sqVX += (-k * sqX - c * sqVX) * dt;
        sqVY += (-k * sqY - c * sqVY) * dt;
        sqX += sqVX * dt;
        sqY += sqVY * dt;
        float lim = Math.max(0.004f, liquidK * 1.6f);
        if (sqX < -lim) { sqX = -lim; if (sqVX < 0f) sqVX = 0f; }
        if (sqX > lim) { sqX = lim; if (sqVX > 0f) sqVX = 0f; }
        if (sqY < -lim) { sqY = -lim; if (sqVY < 0f) sqVY = 0f; }
        if (sqY > lim) { sqY = lim; if (sqVY > 0f) sqVY = 0f; }
    }

    /** something about the panel changed: draw again with the picture it already has */
    public void refresh() {
        synchronized (lock) {
            lookDirty = true;
            lock.notifyAll();
        }
    }

    // --- the picture --------------------------------------------------------------

    /** The area behind the panel, cropped to the panel's own bounds. */
    public void setBackdrop(Bitmap picture) {
        setBackdrop(picture, null, 0f, null);
    }

    /** The same, from a larger picture: {@code from} is the part under the panel. */
    public void setBackdrop(Bitmap picture, Rect from) {
        setBackdrop(picture, from, 0f, null);
    }

    /**
     * The same, with spare page around the panel: {@code margin} view pixels of it on
     * every side, so the lip has real neighbouring page to bend instead of stretching
     * the crop's own edge.
     */
    public void setBackdrop(Bitmap picture, Rect from, float margin) {
        setBackdrop(picture, from, margin, null);
    }

    /**
     * The same, and the picture is borrowed rather than copied: when the crop is the
     * whole picture the pixels go into the texture as they are, and {@code release}
     * is called as soon as they are there — from the GL thread — so the caller can
     * reuse the bitmap for the next capture without a copy in between.
     *
     * <p>The picture must not be modified until {@code release} runs.
     */
    public void setBackdrop(Bitmap picture, Rect from, float margin, Runnable release) {
        if (picture == null || picture.isRecycled()) {
            if (release != null) release.run();
            return;
        }
        final int w = viewW > 0 ? viewW : getWidth();
        final int h = viewH > 0 ? viewH : getHeight();
        final int pw = picture.getWidth(), ph = picture.getHeight();
        final Rect panel = panelRect;
        if (from != null) panel.set(from); else panel.set(0, 0, pw, ph);
        if (!panel.intersect(0, 0, pw, ph) || panel.isEmpty()) {
            if (release != null) release.run();
            return;
        }

        // margin is given in view pixels; the picture may be smaller than the view
        float sx = w > 0 ? panel.width() / (float) w : 1f;
        float sy = h > 0 ? panel.height() / (float) h : 1f;
        int mx = Math.round(Math.max(0f, margin) * sx);
        int my = Math.round(Math.max(0f, margin) * sy);

        final Rect crop = cropRect;
        crop.set(panel);
        crop.inset(-mx, -my);
        if (!crop.intersect(0, 0, pw, ph)) {
            if (release != null) release.run();
            return;
        }
        final int padL = panel.left - crop.left;
        final int padT = panel.top - crop.top;

        final boolean whole = crop.left == 0 && crop.top == 0
                && crop.width() == pw && crop.height() == ph;
        if (whole) {
            handOver(picture, padL, padT, w, h, release);
            return;
        }

        // the crop really is a part of the picture: copy it, into a spare bitmap of
        // our own so that handing it to the other thread costs nothing
        int slot = takeCopy(crop.width(), crop.height());
        if (slot < 0) {
            if (release != null) release.run();
            return;
        }
        Canvas cv = new Canvas(copy[slot]);
        dstRect.set(0, 0, crop.width(), crop.height());
        cv.drawBitmap(picture, crop, dstRect, copyPaint);
        if (release != null) release.run();
        handOver(copy[slot], padL, padT, w, h, releaseCopy(slot));
    }

    /** No picture yet: a flat colour, blurred to the same softness. */
    public void setBackdrop(int color) {
        lastColor = color | 0xFF000000;
        if (flat == null) {
            try {
                flat = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            } catch (Throwable t) {
                return;
            }
        }
        new Canvas(flat).drawColor(lastColor);
        handOver(flat, 0, 0, getWidth(), getHeight(), null);
    }

    private void handOver(Bitmap pic, int padL, int padT, int w, int h, Runnable release) {
        synchronized (lock) {
            // the previous picture never made it into a texture: give it back instead
            // of leaking the slot the caller is waiting for
            if (nextRelease != null) nextRelease.run();
            nextPic = pic;
            nextPadX = padL;
            nextPadY = padT;
            nextW = w;
            nextH = h;
            nextBlur = blurPx;
            nextRelease = release;
            nextStale = true;
            lock.notifyAll();
        }
    }

    /** a free engine bitmap of that size, or -1 when both are still in flight */
    private int takeCopy(int w, int h) {
        if (w <= 0 || h <= 0) return -1;
        synchronized (lock) {
            for (int i = 0; i < copy.length; i++) {
                if (copyBusy[i]) continue;
                if (copy[i] == null || copy[i].getWidth() != w || copy[i].getHeight() != h) {
                    Bitmap fresh;
                    try {
                        fresh = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    } catch (Throwable t) {
                        return -1;
                    }
                    if (copy[i] != null) copy[i].recycle();
                    copy[i] = fresh;
                }
                copyBusy[i] = true;
                return i;
            }
        }
        return -1;
    }

    private Runnable releaseCopy(final int slot) {
        return new Runnable() {
            @Override public void run() {
                synchronized (lock) {
                    copyBusy[slot] = false;
                }
            }
        };
    }

    // --- view lifecycle -----------------------------------------------------------

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        viewW = w;
        viewH = h;
        // the uniforms carry the size, and the frost depends on how big a view pixel is
        refresh();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startGL();
    }

    @Override protected void onDetachedFromWindow() {
        stopGL();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == VISIBLE) startGL();
        else stopGL();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        viewW = w;
        viewH = h;
        startGL();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        viewW = w;
        viewH = h;
        refresh();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        stopGL();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }

    /** Nothing here takes a touch: the layer sits under the controls, not over them. */
    @Override public boolean onTouchEvent(MotionEvent e) {
        return false;
    }

    private void startGL() {
        if (gl != null && !gl.isAlive()) gl = null;
        if (gl != null || !isAttachedToWindow() || getVisibility() != VISIBLE) return;
        SurfaceTexture st = getSurfaceTexture();
        if (st == null) return;
        GLThread t = new GLThread(st);
        gl = t;
        t.start();
        // the context is new and it has nothing: take a fresh picture instead of
        // showing an empty pane until the page happens to move
        final Runnable need = onPictureNeeded;
        if (need != null && lastColor == 0) post(need);
    }

    private void stopGL() {
        GLThread t = gl;
        gl = null;
        if (t == null) return;
        t.quit();
        try {
            t.join(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- the GL thread ------------------------------------------------------------

    /**
     * Owns the context, the textures and the frames. It waits when there is nothing
     * to do, so it costs nothing while the panel sits still.
     */
    private final class GLThread extends Thread {

        private final SurfaceTexture st;
        private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
        private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
        private EGLSurface surf = EGL14.EGL_NO_SURFACE;
        private volatile boolean alive = true;

        GLThread(SurfaceTexture st) {
            super("glass-gl");
            this.st = st;
        }

        void quit() {
            alive = false;
            synchronized (lock) {
                lock.notifyAll();
            }
        }

        @Override public void run() {
            try {
                if (!begin()) return;
                glReady = true;
                if (lastColor != 0 && flat != null) {
                    // the colour is still the right answer, and it costs one tiny upload
                    scene.picture(flat, 0, 0, 0f, viewW, viewH);
                }
                loop();
            } finally {
                glReady = false;
                releaseQueued();
                teardown();
            }
        }

        /** build the context and make it current on this thread; false — no GL here */
        private boolean begin() {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (dpy == EGL14.EGL_NO_DISPLAY) return false;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) {
                dpy = EGL14.EGL_NO_DISPLAY;
                return false;
            }

            int[] attribs = {
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_NONE};
            EGLConfig[] cfg = new EGLConfig[1];
            int[] num = new int[1];
            if (!EGL14.eglChooseConfig(dpy, attribs, 0, cfg, 0, 1, num, 0) || num[0] == 0) {
                return false;
            }

            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
            ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (ctx == EGL14.EGL_NO_CONTEXT) return false;

            int[] surfAttribs = {EGL14.EGL_NONE};
            surf = EGL14.eglCreateWindowSurface(dpy, cfg[0], st, surfAttribs, 0);
            if (surf == EGL14.EGL_NO_SURFACE) return false;
            if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) return false;

            // no vsync wait: the picture arrives when it arrives, and the few frames
            // of a wobble are paced below. Blocking here would only hold the thread
            EGL14.eglSwapInterval(dpy, 0);
            scene.setup();
            return scene.ready();
        }

        private void loop() {
            while (true) {
                Bitmap pic;
                Runnable rel;
                int px, py, pw, ph;
                float blur;
                boolean look;

                synchronized (lock) {
                    stepSpring();
                    while (!nextStale && !lookDirty && !springBusy()) {
                        if (!alive) return;
                        try {
                            lock.wait();
                        } catch (InterruptedException e) {
                            return;
                        }
                        stepSpring();
                    }
                    if (!alive) return;
                    pic = nextPic;
                    rel = nextRelease;
                    nextPic = null;
                    nextRelease = null;
                    px = nextPadX;
                    py = nextPadY;
                    pw = nextW;
                    ph = nextH;
                    blur = nextBlur;
                    nextStale = false;
                    look = lookDirty;
                    lookDirty = false;
                }

                if (pic != null) {
                    // upload, and the two blur passes: the panel's frost is made here,
                    // on this thread, so the list that is scrolling never waits for it
                    final long t0 = System.nanoTime();
                    try {
                        scene.picture(pic, px, py, blur, pw, ph);
                    } catch (Throwable ignored) {
                        // a driver hiccup costs one frame, not the layer
                    } finally {
                        // borrowed pixels always go back, or the caller's pool dries up
                        GlassStats.uploadMs = (System.nanoTime() - t0) / 1000000f;
                        if (rel != null) rel.run();
                    }
                }

                try {
                    render(look);
                } catch (Throwable ignored) {
                    // same here: keep waiting for the next picture
                }

                // a settling body is the only thing that animates: pace it to the
                // display so it does not spin, and it stops as soon as it is still
                if (springBusy()) {
                    long spent = (System.nanoTime() - drawnAt) / 1000000L;
                    if (spent < 16L) {
                        try {
                            Thread.sleep(16L - spent);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }
        }

        private long drawnAt;

        private void render(boolean look) {
            final int w = viewW, h = viewH;
            if (w <= 0 || h <= 0) return;
            final long t0 = System.nanoTime();
            GLES20.glViewport(0, 0, w, h);
            if (!enabled || !scene.hasPicture()) {
                // nothing to show: an empty surface, not whatever the buffer held, and
                // no clear before the glass itself — the quad covers every pixel
                GLES20.glClearColor(0f, 0f, 0f, 0f);
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            } else {
                scene.draw(w, h, GlassView.this, look);
            }
            EGL14.eglSwapBuffers(dpy, surf);
            drawnAt = System.nanoTime();
            GlassStats.frameMs = (drawnAt - t0) / 1000000f;
            GlassStats.frames++;
        }

        /** a picture that never reached a texture still belongs to somebody */
        private void releaseQueued() {
            synchronized (lock) {
                if (nextRelease != null) {
                    nextRelease.run();
                    nextRelease = null;
                }
                nextPic = null;
                nextStale = false;
            }
        }

        private void teardown() {
            scene.release();
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT);
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
                // a view can be attached, hidden and attached again many times in one
                // session, and each one used to leave a display behind
                EGL14.eglTerminate(dpy);
            }
            surf = EGL14.EGL_NO_SURFACE;
            ctx = EGL14.EGL_NO_CONTEXT;
            dpy = EGL14.EGL_NO_DISPLAY;
        }
    }
}
