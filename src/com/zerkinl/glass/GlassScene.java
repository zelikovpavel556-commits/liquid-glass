package com.zerkinl.glass;

import android.graphics.Bitmap;
import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;

/**
 * Everything the GPU holds: three programs, four textures, three framebuffers.
 *
 * <p>Split from {@link GlassView} so the view can come and go with its window while
 * this is created once per surface, and so nothing in the view has to know a line of
 * GLSL. All calls happen on the thread that owns the EGL context — the view makes it
 * current before calling in.
 */
final class GlassScene {

    private static final float[] QUAD = {0, 0, 1, 0, 0, 1, 1, 1};

    private final FloatBuffer quad;
    private ByteBuffer pixels;

    private int pGlass, pBlur, pDown;
    private int texPic, texLow, texA, texB;
    private int fboLow, fboA, fboB;
    private int picW, picH, lowW, lowH, tgtW = -1, tgtH = -1;

    private final int[] wLoc = new int[GlassShaders.PAIRS];
    private final float[] wVal = new float[GlassShaders.PAIRS];
    private int wLocC;
    private boolean wLocReady;

    private final HashMap<String, Integer> uCache = new HashMap<>();

    private boolean ok;
    /** false when the driver would not give a renderable target: then no blur */
    private boolean blurOk;
    private int padX, padY;
    private boolean havePicture;

    GlassScene() {
        quad = ByteBuffer.allocateDirect(QUAD.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(QUAD).position(0);
    }

    boolean ready() {
        return ok;
    }

    void setup() {
        pBlur = build(GlassShaders.BLUR, GlassShaders.VERTEX);
        pDown = build(GlassShaders.DOWN, GlassShaders.VERTEX);
        pGlass = build(GlassShaders.GLASS, GlassShaders.VERTEX);

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0); texPic = t[0]; params(texPic);
        GLES20.glGenTextures(1, t, 0); texLow = t[0]; params(texLow);
        GLES20.glGenTextures(1, t, 0); texA = t[0]; params(texA);
        GLES20.glGenTextures(1, t, 0); texB = t[0]; params(texB);

        int[] f = new int[1];
        GLES20.glGenFramebuffers(1, f, 0); fboLow = f[0];
        GLES20.glGenFramebuffers(1, f, 0); fboA = f[0];
        GLES20.glGenFramebuffers(1, f, 0); fboB = f[0];

        tgtW = tgtH = -1;
        havePicture = false;
        ok = true;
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
        if (!ok) return;
        picW = picture.getWidth();
        picH = picture.getHeight();
        this.padX = padX;
        this.padY = padY;

        if (tgtW != picW || tgtH != picH) targets();
        upload(picture);
        blur(blurPx, viewW, viewH);
        havePicture = true;
    }

    private void upload(Bitmap picture) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        pixels = ensure(picture.getByteCount());
        picture.copyPixelsToBuffer(pixels);
        pixels.position(0);
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, picW, picH,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
    }

    private ByteBuffer ensure(int n) {
        if (pixels == null || pixels.capacity() < n) pixels = ByteBuffer.allocateDirect(n);
        return pixels;
    }

    private void blur(float blurPx, int viewW, int viewH) {
        if (!blurOk) return;
        // how large a view pixel is in texels of the picture
        float scale = (viewW > 0 && picW > 2 * padX) ? picW / (float) viewW : 1f;
        // sigma in texels of the half-size copy, one tap every TAP texels
        float sigma = Math.max(1f, blurPx * 0.5f * scale);
        float s2 = 2f * sigma * sigma;
        float tot = 1f;
        for (int i = 1; i <= GlassShaders.PAIRS; i++) {
            float w = (float) Math.exp(-(GlassShaders.TAP * i * GlassShaders.TAP * i) / s2);
            wVal[i - 1] = w;
            tot += 2f * w;
        }

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);

        // half size first: the picture loses the detail the blur would only smear
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboLow);
        GLES20.glViewport(0, 0, lowW, lowH);
        GLES20.glUseProgram(pDown);
        bindQuad(pDown);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(pDown, "uSrc"), 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        GLES20.glUseProgram(pBlur);
        bindQuad(pBlur);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(pBlur, "uSrc"), 0);
        if (!wLocReady) {
            for (int i = 0; i < GlassShaders.PAIRS; i++)
                wLoc[i] = GLES20.glGetUniformLocation(pBlur, "uW" + i);
            wLocC = GLES20.glGetUniformLocation(pBlur, "uWc");
            wLocReady = true;
        }
        GLES20.glUniform1f(wLocC, 1f / tot);
        for (int i = 0; i < GlassShaders.PAIRS; i++) GLES20.glUniform1f(wLoc[i], wVal[i] / tot);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA);
        GLES20.glViewport(0, 0, lowW, lowH);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texLow);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(pBlur, "uStep"),
                GlassShaders.TAP / (float) lowW, 0f);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboB);
        GLES20.glViewport(0, 0, lowW, lowH);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(pBlur, "uStep"),
                0f, GlassShaders.TAP / (float) lowH);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    /** the glass, with whatever picture it last had */
    void draw(int w, int h, GlassView look) {
        if (!ok || !havePicture || w <= 0 || h <= 0) return;

        GLES20.glViewport(0, 0, w, h);
        GLES20.glUseProgram(pGlass);
        bindQuad(pGlass);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blurOk ? texB : texPic);
        GLES20.glUniform1i(loc("uBlur"), 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPic);
        GLES20.glUniform1i(loc("uSharp"), 1);

        // the panel: the view itself, pulled in by `inset` so a shadow has somewhere
        // to fall. Everything below works in view pixels.
        float in = Math.min(look.inset, Math.min(w, h) * 0.45f);
        float pw = w - 2 * in, ph = h - 2 * in;
        float radius = Math.min(look.radiusPx, Math.min(pw, ph) * 0.5f);
        GLES20.glUniform2f(loc("uPanel"), w, h);
        GLES20.glUniform4f(loc("uShape"), in, in, pw, ph);
        GLES20.glUniform1f(loc("uRadius"), radius);
        GLES20.glUniform1f(loc("uLip"), Math.max(1f, look.lipPx));
        GLES20.glUniform1f(loc("uBevel"), Math.max(1f, look.bevelPx));
        GLES20.glUniform1f(loc("uRefract"), look.refractPx);
        GLES20.glUniform1f(loc("uLens"), look.lensK);
        GLES20.glUniform1f(loc("uChroma"), look.chromaK);
        GLES20.glUniform3f(loc("uTint"), look.tintR, look.tintG, look.tintB);
        GLES20.glUniform1f(loc("uTintA"), look.tintA);
        GLES20.glUniform1f(loc("uSat"), look.satK);
        GLES20.glUniform1f(loc("uGrad"), look.gradK);
        GLES20.glUniform1f(loc("uRim"), look.rimK);
        GLES20.glUniform2f(loc("uLight"), look.lightX, look.lightY);
        GLES20.glUniform1f(loc("uClarity"), look.clarityK);
        GLES20.glUniform1f(loc("uShadow"), look.shadowK);

        // where the picture lands in the view: the panel plus the spare pixels it
        // carries. Both axes can differ, so both are computed.
        float kx = (picW > 2 * padX) ? w / (float) (picW - 2 * padX) : 1f;
        float ky = (picH > 2 * padY) ? h / (float) (picH - 2 * padY) : 1f;
        float coverW = picW * kx;
        float coverH = picH * ky;
        GLES20.glUniform2f(loc("uTexScale"), 1f / coverW, 1f / coverH);
        GLES20.glUniform2f(loc("uTexOff"), padX / (float) picW, padY / (float) picH);

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private int loc(String name) {
        Integer v = uCache.get(name);
        if (v == null) {
            v = GLES20.glGetUniformLocation(pGlass, name);
            uCache.put(name, v);
        }
        return v;
    }

    private void bindQuad(int prog) {
        int a = GLES20.glGetAttribLocation(prog, "aPos");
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
        for (int tex : new int[]{texLow, texA, texB}) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, lowW, lowH, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboLow);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texLow, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texA, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboB);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, texB, 0);

        // A target the driver will not render into is sampled as whatever happens to
        // be in that memory, which on some phones is a flat green.
        blurOk = true;
        for (int fb : new int[]{fboLow, fboA, fboB}) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb);
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                    != GLES20.GL_FRAMEBUFFER_COMPLETE) blurOk = false;
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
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
        uCache.clear();
        wLocReady = false;
        pixels = null;
        // the context is being destroyed with the surface, so the names die with it;
        // keeping the ids would only make the next surface try to draw with dead ones
        pGlass = pBlur = pDown = 0;
        texPic = texLow = texA = texB = 0;
        fboLow = fboA = fboB = 0;
    }
}
