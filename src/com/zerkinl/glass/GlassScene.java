package com.zerkinl.glass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Everything the GPU holds: two programs, three textures, two framebuffers.
 *
 * <p>Split from {@link GlassView} so the view can come and go with its window while
 * this is created once per surface, and so nothing in the view has to know a line of
 * GLSL. All calls happen on the thread that owns the EGL context — the view makes it
 * current before calling in.
 *
 * <h3>What is cached, and why</h3>
 * Uniform and attribute locations are looked up once, when a program is built, and
 * then read out of an {@code int[]}. A {@code glGetUniformLocation} is a driver call
 * with a String lookup inside; the glass program has twenty-two of them, and asking
 * for them per frame is the kind of cost that never shows up in a profile but is
 * there in every frame.
 *
 * <p>The uniform values themselves are only sent when the look changed
 * ({@link #draw} takes a {@code dirty} flag). When a panel sits still over moving
 * content — the usual case for a sheet over a video — a frame then costs two texture
 * binds and one draw call.
 *
 * <p>Nothing here allocates after {@link #setup()}: the pixel buffer is reused, the
 * scratch arrays are fields, and the upload path takes the caller's Bitmap as it is.
 */
final class GlassScene {

    private static final float[] QUAD = {0, 0, 1, 0, 0, 1, 1, 1};

    /**
     * Uniform slots of the glass program, in the order of {@link #UNAMES}.
     */
    private static final int U_PANEL = 0, U_SHAPE = 1, U_RADIUS = 2, U_LIP = 3,
            U_BEVEL = 4, U_REFRACT = 5, U_LENS = 6, U_SQUASH = 7, U_CHROMA = 8,
            U_HALO = 9, U_TINT = 10, U_TINT_A = 11, U_SAT = 12, U_GRAD = 13,
            U_RIM = 14, U_LIGHT = 15, U_TEX_SCALE = 16, U_TEX_OFF = 17,
            U_CLARITY = 18, U_SHADOW = 19, U_BLUR = 20, U_SHARP = 21;

    private static final String[] UNAMES = {
            "uPanel", "uShape", "uRadius", "uLip", "uBevel", "uRefract", "uLens",
            "uSquash", "uChroma", "uHalo", "uTint", "uTintA", "uSat", "uGrad",
            "uRim", "uLight", "uTexScale", "uTexOff", "uClarity", "uShadow",
            "uBlur", "uSharp"};

    private final FloatBuffer quad;
    private ByteBuffer pixels;

    private int pGlass, pBlur;
    private int aGlass, aBlur;
    private final int[] u = new int[UNAMES.length];

    /** the blur program never changes its uniforms, only their values */
    private int bSrc, bStep, bWc;
    private final int[] bW = new int[GlassShaders.PAIRS];
    private final float[] wVal = new float[GlassShaders.PAIRS];
    private float wSigma = -1f;
    /** distance between taps of the Gaussian, in texels of the picture */
    private float wStep = 1f;
    /** cached 1/sum of the Gaussian; recomputed only when sigma changes */
    private float wSum = 1f;

    private int texPic, texA, texB;
    private int fboA, fboB;
    private int picW, picH, lowW, lowH, tgtW = -1, tgtH = -1;

    private final int[] one = new int[1];

    private boolean ok;
    /** false when the driver would not give a renderable target: then no blur */
    private boolean blurOk;
    /** false when the radius is 0: nothing to blur, so the two passes are skipped */
    private boolean blurOn = true;
    private int padX, padY;
    private boolean havePicture;

    /** size the uniforms were last sent for; -1 forces a resend */
    private int lastW = -1, lastH = -1;
    /** radius the frost in texB was made with, so a change can be honoured */
    private float lastBlur = -1f;
    /** a new picture landed: the uniforms that describe where it sits are stale */
    private boolean uniformsStale = true;

    /** a software copy of the caller's bitmap, for formats GL cannot read */
    private Bitmap soft;
    private Canvas softCanvas;

    GlassScene() {
        quad = ByteBuffer.allocateDirect(QUAD.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(QUAD).position(0);
    }

    boolean ready() {
        return ok;
    }

    /** true once a picture is in the texture, so a frame has something to show */
    boolean hasPicture() {
        return ok && havePicture;
    }

    void setup() {
        // optimistic, and then any program that will not compile or link clears it:
        // setting it at the end instead would quietly erase a failure and leave the
        // view drawing with a program the driver refused
        ok = true;
        pBlur = build(GlassShaders.BLUR, GlassShaders.VERTEX);
        pGlass = build(GlassShaders.GLASS, GlassShaders.VERTEX);

        for (int i = 0; i < UNAMES.length; i++) u[i] = GLES20.glGetUniformLocation(pGlass, UNAMES[i]);
        aGlass = GLES20.glGetAttribLocation(pGlass, "aPos");
        aBlur = GLES20.glGetAttribLocation(pBlur, "aPos");

        bSrc = GLES20.glGetUniformLocation(pBlur, "uSrc");
        bStep = GLES20.glGetUniformLocation(pBlur, "uStep");
        bWc = GLES20.glGetUniformLocation(pBlur, "uWc");
        for (int i = 0; i < GlassShaders.PAIRS; i++)
            bW[i] = GLES20.glGetUniformLocation(pBlur, "uW" + i);

        GLES20.glGenTextures(1, one, 0); texPic = one[0]; params(texPic);
        GLES20.glGenTextures(1, one, 0); texA = one[0]; params(texA);
        GLES20.glGenTextures(1, one, 0); texB = one[0]; params(texB);

        GLES20.glGenFramebuffers(1, one, 0); fboA = one[0];
        GLES20.glGenFramebuffers(1, one, 0); fboB = one[0];

        // nothing here is dithered or blended: the shader writes premultiplied colour
        // and the whole surface, so the default state is all it needs
        GLES20.glDisable(GLES20.GL_DITHER);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST);

        tgtW = tgtH = -1;
        wSigma = -1f;
        lastW = lastH = -1;
        lastBlur = -1f;
        uniformsStale = true;
        havePicture = false;
    }

    /**
     * A new picture of what lies behind the panel: upload it, blur it, remember how it
     * maps onto the view.
     *
     * @param picture the crop, already made — the caller owns it after this returns
     * @param padX    spare picture pixels on the panel's left and right
     * @param padY    the same, above and below
     */
    void picture(Bitmap picture, int padX, int padY, float blurPx, int viewW, int viewH) {
        if (!ok || picture == null || picture.isRecycled()) return;
        picW = picture.getWidth();
        picH = picture.getHeight();
        this.padX = padX;
        this.padY = padY;

        if (tgtW != picW || tgtH != picH) targets();
        upload(picture);
        blur(blurPx, viewW, viewH);
        lastBlur = blurPx;
        // the size is known here, so the first draw after this does not blur the same
        // picture a second time just because it has not sent uniforms for this size yet
        lastW = viewW;
        lastH = viewH;
        havePicture = true;
        uniformsStale = true;
    }

    private void upload(Bitmap picture) {
        Bitmap src = readable(picture);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        // copyPixelsToBuffer needs a software ARGB_8888 buffer; reuse it, because a
        // fresh direct ByteBuffer per frame is megabytes of garbage per second
        int need = src.getByteCount();
        if (pixels == null || pixels.capacity() < need) pixels = ByteBuffer.allocateDirect(need);
        pixels.position(0);
        src.copyPixelsToBuffer(pixels);
        pixels.position(0);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, picW, picH,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
    }

    /**
     * A bitmap GL can read. {@code copyPixelsToBuffer} refuses hardware bitmaps, and
     * a 565 one would come out with the wrong channel order; both are turned into one
     * software 8888 copy that is kept, so this is paid once and not per frame.
     */
    private Bitmap readable(Bitmap picture) {
        Bitmap.Config cfg = picture.getConfig();
        if (cfg == Bitmap.Config.ARGB_8888) return picture;
        if (soft == null || soft.getWidth() != picture.getWidth()
                || soft.getHeight() != picture.getHeight()) {
            if (soft != null) soft.recycle();
            soft = Bitmap.createBitmap(picture.getWidth(), picture.getHeight(),
                    Bitmap.Config.ARGB_8888);
            softCanvas = new Canvas(soft);
        }
        softCanvas.drawBitmap(picture, 0f, 0f, null);
        return soft;
    }

    private void blur(float blurPx, int viewW, int viewH) {
        if (!blurOk) return;
        // a panel with the frost turned off needs no passes at all: the shader reads
        // the sharp picture for both, and this is the difference between a still frame
        // and two full-surface passes for a picture nobody asked to have softened
        blurOn = blurPx > 0.01f;
        if (!blurOn) return;
        // how large a view pixel is in texels of the picture: the panel itself is
        // picW - 2*padX texels wide, because the spare page is not part of it
        float scale = (viewW > 0 && picW > 2 * padX)
                ? (picW - 2 * padX) / (float) viewW : 1f;
        // sigma in texels of the picture
        float sigma = Math.max(1f, blurPx * scale);
        if (sigma != wSigma) {
            wSigma = sigma;
            // taps a bit under one sigma apart: dense enough that what comes out is
            // the Gaussian and not a row of copies, and with five pairs that is three
            // and a half sigma covered — everything past it is under a thousandth of
            // the weight, which is why the tail is simply not sampled
            // the cap keeps a very large radius from putting taps outside the picture;
            // 12 is where the Gaussian still comes out at its own width (the pitch of
            // the taps only decides how smoothly it is sampled, not how wide it is)
            wStep = Math.min(12f, Math.max(0.5f, 0.7f * sigma));
            float s2 = 2f * sigma * sigma;
            float tot = 1f;
            for (int i = 1; i <= GlassShaders.PAIRS; i++) {
                float wv = (float) Math.exp(-(wStep * i * wStep * i) / s2);
                wVal[i - 1] = wv;
                tot += 2f * wv;
            }
            for (int i = 0; i < GlassShaders.PAIRS; i++) wVal[i] /= tot;
            wSum = 1f / tot;
        }
        // the blur runs at half the picture: under frost the detail would only smear,
        // and this is four times less to shade
        final int wOut = lowW, hOut = lowH;
        final float stepX = wStep / picW;
        final float stepY = wStep / picH;

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glUseProgram(pBlur);
        bindQuad(aBlur);
        GLES20.glUniform1i(bSrc, 0);
        GLES20.glUniform1f(bWc, wSum);
        for (int i = 0; i < GlassShaders.PAIRS; i++) GLES20.glUniform1f(bW[i], wVal[i]);

        // horizontal, straight from the picture
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA);
        GLES20.glViewport(0, 0, wOut, hOut);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        GLES20.glUniform2f(bStep, stepX, 0f);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        // vertical
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboB);
        GLES20.glViewport(0, 0, wOut, hOut);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA);
        GLES20.glUniform2f(bStep, 0f, stepY);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    /**
     * The glass, with whatever picture it last had.
     *
     * @param dirty false when nothing about the look changed since the last frame: the
     *              uniforms still hold these values in the program, and sending them
     *              again is twenty-odd driver calls for nothing
     */
    void draw(int w, int h, GlassView look, boolean dirty) {
        if (!ok || !havePicture || w <= 0 || h <= 0) return;

        // the frost depends on the radius and on how big a view pixel is: when either
        // moved, the picture is already in the texture and only the two passes are redone
        if (look.blurPx != lastBlur || w != lastW || h != lastH) {
            blur(look.blurPx, w, h);
            lastBlur = look.blurPx;
        }

        GLES20.glViewport(0, 0, w, h);
        GLES20.glUseProgram(pGlass);
        bindQuad(aGlass);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurOk && blurOn ? texB : texPic);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);

        if (dirty || uniformsStale || w != lastW || h != lastH) {
            uniformsStale = false;
            lastW = w;
            lastH = h;
            GLES20.glUniform1i(u[U_BLUR], 0);
            GLES20.glUniform1i(u[U_SHARP], 1);

            // the panel: the view itself, pulled in by `inset` so a shadow has
            // somewhere to fall. Everything below works in view pixels.
            float in = Math.min(look.inset, Math.min(w, h) * 0.45f);
            float pw = w - 2 * in, ph = h - 2 * in;
            float radius = Math.min(look.radiusPx, Math.min(pw, ph) * 0.5f);
            GLES20.glUniform2f(u[U_PANEL], w, h);
            GLES20.glUniform4f(u[U_SHAPE], in, in, pw, ph);
            GLES20.glUniform1f(u[U_RADIUS], radius);
            GLES20.glUniform1f(u[U_LIP], Math.max(1f, look.lipPx));
            GLES20.glUniform1f(u[U_BEVEL], Math.max(1f, look.bevelPx));
            GLES20.glUniform1f(u[U_REFRACT], look.refractPx);
            GLES20.glUniform1f(u[U_LENS], look.lensK);
            // volume is roughly kept: what the body gives on one axis it takes on the other
            GLES20.glUniform2f(u[U_SQUASH],
                    1f + look.sqX - 0.45f * look.sqY,
                    1f + look.sqY - 0.45f * look.sqX);
            GLES20.glUniform1f(u[U_CHROMA], look.chromaK);
            GLES20.glUniform1f(u[U_HALO], look.haloPx);
            GLES20.glUniform3f(u[U_TINT], look.tintR, look.tintG, look.tintB);
            GLES20.glUniform1f(u[U_TINT_A], look.tintA);
            GLES20.glUniform1f(u[U_SAT], look.satK);
            GLES20.glUniform1f(u[U_GRAD], look.gradK);
            GLES20.glUniform1f(u[U_RIM], look.rimK);
            GLES20.glUniform2f(u[U_LIGHT], look.lightX, look.lightY);
            GLES20.glUniform1f(u[U_CLARITY], look.clarityK);
            GLES20.glUniform1f(u[U_SHADOW], look.shadowK);

            // where the picture lands in the view: the panel plus the spare pixels it
            // carries. Both axes can differ, so both are computed.
            float kx = (picW > 2 * padX) ? w / (float) (picW - 2 * padX) : 1f;
            float ky = (picH > 2 * padY) ? h / (float) (picH - 2 * padY) : 1f;
            float coverW = picW * kx;
            float coverH = picH * ky;
            GLES20.glUniform2f(u[U_TEX_SCALE], 1f / coverW, 1f / coverH);
            GLES20.glUniform2f(u[U_TEX_OFF], padX / (float) picW, padY / (float) picH);
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void bindQuad(int a) {
        if (a < 0) return;
        GLES20.glEnableVertexAttribArray(a);
        quad.position(0);
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad);
    }

    // --- sizes -------------------------------------------------------------------

    private void params(int tex) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    private void targets() {
        tgtW = picW;
        tgtH = picH;
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, picW, picH, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        lowW = Math.max(2, picW / 2);
        lowH = Math.max(2, picH / 2);
        bindAndAlloc(texA);
        bindAndAlloc(texB);
        attach(fboA, texA);
        attach(fboB, texB);

        // A target the driver will not render into is sampled as whatever happens to
        // be in that memory, which on some phones is a flat green.
        blurOk = complete(fboA) && complete(fboB);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    private void bindAndAlloc(int tex) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, lowW, lowH, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
    }

    private boolean complete(int fbo) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        return GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                == GLES20.GL_FRAMEBUFFER_COMPLETE;
    }

    private void attach(int fbo, int tex) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, tex, 0);
    }

    // --- programs ----------------------------------------------------------------

    private int build(String fs, String vs) {
        int v = compile(GLES20.GL_VERTEX_SHADER, vs);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        int[] okp = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, okp, 0);
        if (okp[0] == 0) {
            // a program that would not link draws nothing on some drivers and
            // garbage on others: better to say so than to show it
            ok = false;
        }
        return p;
    }

    private int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] oks = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, oks, 0);
        if (oks[0] == 0) ok = false;
        return s;
    }

    void release() {
        ok = false;
        havePicture = false;
        tgtW = tgtH = -1;
        wSigma = -1f;
        lastW = lastH = -1;
        lastBlur = -1f;
        uniformsStale = true;
        pixels = null;
        // the software copy only exists for the picture that is going away with the
        // context, and it can be megabytes: an empty pane costs nothing to restore
        if (soft != null) {
            soft.recycle();
            soft = null;
            softCanvas = null;
        }
        // the context is being destroyed with the surface, so the names die with it;
        // keeping the ids would only make the next surface try to draw with dead ones
        pGlass = pBlur = 0;
        texPic = texA = texB = 0;
        fboA = fboB = 0;
    }
}
