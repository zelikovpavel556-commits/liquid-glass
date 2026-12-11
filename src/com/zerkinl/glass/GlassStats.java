package com.zerkinl.glass;

/**
 * How long the glass takes, in milliseconds, for whoever wants to show it.
 *
 * <p>Two numbers matter when a page is moving: {@link #frameMs} — the work the glass
 * does in one frame, GPU included, measured around the draw — and
 * {@link #captureMs} — how long the picture took to come back. The second one is a
 * wait, not work, but it is the number that decides whether the panel can keep up with
 * the content behind it.
 *
 * <p>Plain volatile fields on purpose: reading them from a layout pass or a debug
 * overlay costs nothing and nothing here has to be allocated. They are written on the
 * UI thread and are worth reading only as an average — one frame is noise.
 */
public final class GlassStats {

    /** last draw, milliseconds */
    public static volatile float frameMs;
    /**
     * last upload plus the blur passes, milliseconds. This is the part of the frame
     * that is paid for pixels rather than for the panel, so it is the number to watch
     * when the panel is large or the picture is big.
     */
    public static volatile float uploadMs;
    /** last picture: request to arrival, milliseconds */
    public static volatile float captureMs;
    /** draws since the view was built, reset by {@link #reset()} */
    public static volatile int frames;
    /** pictures taken since the view was built */
    public static volatile int captures;

    private GlassStats() { }

    public static void reset() {
        frameMs = 0f;
        uploadMs = 0f;
        captureMs = 0f;
        frames = 0;
        captures = 0;
    }
}
