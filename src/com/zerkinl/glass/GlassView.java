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
import android.view.Choreographer;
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
 * <h3>What it costs</h3>
 * Nothing between backdrops. A frame is drawn when a picture arrives and when the
 * look changes; there is no animation loop and no per-frame copy. Each picture costs
 * one texture upload and three small passes: half-size down, then a horizontal and a
 * vertical Gaussian on the half-size copy.
 *
 * <h3>Turning it on and off</h3>
 * Everything hangs off {@link #enabled}. Off: the surface stays transparent, nothing
 * is drawn, and the view under it shows through.
 *
 * <h3>Removing it</h3>
 * Delete these three files and the branch that creates the view.
 */
public class GlassView extends TextureView implements TextureView.SurfaceTextureListener {

    /**
     * The one switch. Off by default: the view draws nothing and stays transparent, so
     * a call site that has not been touched keeps its own background.
     */
    public static boolean enabled = false;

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
    float chromaK = 0.05f;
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

    // --- the picture --------------------------------------------------------------

    private final GlassScene scene = new GlassScene();
    private Bitmap pending;
    private Canvas pendingCanvas;
    private final Paint pendingPaint = new Paint();
    private int padX, padY;
    private boolean pendingNew;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private boolean glReady;
    private boolean framePosted;

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            framePosted = false;
            drawNow();
        }
    };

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

    /** an ARGB tint; only its alpha matters much, and small is right */
    public void setTint(int argb) {
        tintR = Color.red(argb) / 255f;
        tintG = Color.green(argb) / 255f;
        tintB = Color.blue(argb) / 255f;
        tintA = Color.alpha(argb) / 255f;
        refresh();
    }

    /** how strong the drop shadow is, 0..1 */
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

    // --- the picture --------------------------------------------------------------

    /** The area behind the panel, cropped to the panel's own bounds. */
    public void setBackdrop(Bitmap picture) {
        setBackdrop(picture, null, 0f);
    }

    /** The same, from a larger picture: {@code from} is the part under the panel. */
    public void setBackdrop(Bitmap picture, Rect from) {
        setBackdrop(picture, from, 0f);
    }

    /**
     * The same, with spare page around the panel: {@code margin} view pixels of it on
     * every side, so the lip has real neighbouring page to bend instead of stretching
     * the crop's own edge.
     *
     * <p>The picture is copied here and now, so the caller may recycle it as soon as
     * this returns.
     */
    public void setBackdrop(Bitmap picture, Rect from, float margin) {
        if (picture == null || picture.isRecycled()) {
            pendingNew = false;
            drawSoon();
            return;
        }
        int w = getWidth(), h = getHeight();
        int pw = picture.getWidth(), ph = picture.getHeight();
        Rect panel = from != null ? new Rect(from) : new Rect(0, 0, pw, ph);
        if (!panel.intersect(0, 0, pw, ph) || panel.isEmpty()) return;

        // margin is given in view pixels; the picture may be smaller than the view
        float sx = w > 0 ? panel.width() / (float) w : 1f;
        float sy = h > 0 ? panel.height() / (float) h : 1f;
        int mx = Math.round(Math.max(0f, margin) * sx);
        int my = Math.round(Math.max(0f, margin) * sy);

        Rect crop = new Rect(panel);
        crop.inset(-mx, -my);
        if (!crop.intersect(0, 0, pw, ph)) return;
        padX = panel.left - crop.left;
        padY = panel.top - crop.top;

        Bitmap dst = own(crop.width(), crop.height());
        pendingCanvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
        pendingCanvas.drawBitmap(picture, crop, new Rect(0, 0, crop.width(), crop.height()),
                pendingPaint);
        pendingNew = true;
        drawSoon();
    }

    /** No picture yet: a flat colour, blurred to the same softness. */
    public void setBackdrop(int color) {
        Bitmap b = own(4, 4);
        pendingCanvas.drawColor(color | 0xFF000000);
        padX = padY = 0;
        pendingNew = true;
        drawSoon();
    }

    private Bitmap own(int w, int h) {
        if (pending == null || pending.getWidth() != w || pending.getHeight() != h) {
            if (pending != null) pending.recycle();
            pending = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            pendingCanvas = new Canvas(pending);
        }
        return pending;
    }

    /** something about the panel changed: redraw with the picture it already has */
    public void refresh() {
        drawSoon();
    }

    // --- surface and loop ---------------------------------------------------------

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        initGL(st);
        drawSoon();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        drawSoon();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        releaseGL();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }

    private void drawSoon() {
        if (framePosted || !isAttachedToWindow()) return;
        framePosted = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void drawNow() {
        if (!isAttachedToWindow() || getWidth() <= 0 || getHeight() <= 0) return;
        // a hidden surface is released on purpose; coming back, the context has to be
        // built again, and the last picture has to be handed over once more
        if (!glReady) {
            SurfaceTexture st = getSurfaceTexture();
            if (st == null) return;
            initGL(st);
            if (!glReady) return;
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return;

        if (!enabled) {
            // off: a transparent frame, so the surface never keeps a stale picture
            GLES20.glViewport(0, 0, getWidth(), getHeight());
            GLES20.glClearColor(0f, 0f, 0f, 0f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
            return;
        }

        if (pendingNew && pending != null && !pending.isRecycled()) {
            scene.picture(pending, padX, padY, blurPx, getWidth(), getHeight());
            pendingNew = false;
        }

        GLES20.glViewport(0, 0, getWidth(), getHeight());
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        scene.draw(getWidth(), getHeight(), this);
        EGL14.eglSwapBuffers(eglDisplay, eglSurface);
    }

    // --- lifecycle ----------------------------------------------------------------

    @Override protected void onDetachedFromWindow() {
        releaseGL();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == VISIBLE) drawSoon();
        else releaseGL();
    }

    /** Nothing here takes a touch: the layer sits under the controls, not over them. */
    @Override public boolean onTouchEvent(MotionEvent e) {
        return false;
    }

    // --- gl -----------------------------------------------------------------------

    private void initGL(SurfaceTexture st) {
        if (glReady) releaseGL();
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return;
        int[] ver = new int[2];
        if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) {
            eglDisplay = EGL14.EGL_NO_DISPLAY;
            return;
        }

        int[] attribs = {
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE};
        EGLConfig[] cfg = new EGLConfig[1];
        int[] num = new int[1];
        if (!EGL14.eglChooseConfig(eglDisplay, attribs, 0, cfg, 0, 1, num, 0) || num[0] == 0) {
            releaseGL();
            return;
        }

        int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
        eglContext = EGL14.eglCreateContext(eglDisplay, cfg[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            releaseGL();
            return;
        }

        int[] surfAttribs = {EGL14.EGL_NONE};
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg[0], st, surfAttribs, 0);
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            releaseGL();
            return;
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            releaseGL();
            return;
        }
        EGL14.eglSwapInterval(eglDisplay, 0);

        scene.setup();
        glReady = scene.ready();
        if (!glReady) releaseGL();
        // the context is new, so any picture it had is gone with it: hand over the last
        // crop once more instead of showing an empty pane
        else if (pending != null && !pending.isRecycled()) pendingNew = true;
    }

    private void releaseGL() {
        glReady = false;
        scene.release();
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
        }
        eglSurface = EGL14.EGL_NO_SURFACE;
        eglContext = EGL14.EGL_NO_CONTEXT;
        eglDisplay = EGL14.EGL_NO_DISPLAY;
    }
}
