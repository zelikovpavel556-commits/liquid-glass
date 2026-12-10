package com.zerkinl.glass;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

/**
 * Отдаёт {@link GlassView} картинку того, что лежит за панелью.
 *
 * <p>Само стекло окно не видит: страница, видео, чужая поверхность живут в
 * SurfaceView, мимо обычной отрисовки. Читать их можно только через
 * {@link PixelCopy}, поэтому снимок делает этот класс, а не движок.
 *
 * <pre>
 *   GlassBackdrop backdrop = new GlassBackdrop(panelView, glassView);
 *   backdrop.pad(dp(12)).fallback(Palette.get(context).cHigh);
 *   backdrop.refresh();               // один снимок
 * </pre>
 *
 * <p>Снимок асинхронный. Пока предыдущий не вернулся, {@link #refresh()}
 * ничего не делает: новый кадр всё равно перекрыл бы старый. Так вызывать его
 * можно хоть каждый кадр прокрутки — лишние вызовы сами отсеются.
 *
 * <p>Если поверхности под панелью нет (главный экран, спрятанный движок,
 * пустая вкладка), панель получает ровную заливку {@link #fallback(int)}.
 * Спрятанный SurfaceView не считается страницей: у него остаётся последний
 * кадр, и стекло показывало бы старую страницу вместо пустоты.
 */
public final class GlassBackdrop {

    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** Сколько ждём ответ на снимок, прежде чем считать запрос потерянным. */
    private static final long PATIENCE = 150;
    /** Ниже этого размера картинку не уменьшаем: смысла нет. */
    private static final int MIN_DOWN = 320;

    private final View panel;
    private final GlassView glass;
    private int padPx;
    private int fallbackColor;
    private int downscale = 2;
    private long busyAt;
    private boolean busy;

    public GlassBackdrop(View panel, GlassView glass) {
        this.panel = panel;
        this.glass = glass;
        this.padPx = Math.round(12 * dp());
    }

    /** Запас вокруг панели: преломлению нужно, что тянуть за кромкой. */
    public GlassBackdrop pad(int px) {
        padPx = Math.max(0, px);
        return this;
    }

    /** Цвет, когда снимать нечего (ARGB). */
    public GlassBackdrop fallback(int argb) {
        fallbackColor = argb;
        return this;
    }

    /** 1 — снимать как есть, 2 — вполовину (по умолчанию, вчетверо меньше данных). */
    public GlassBackdrop downscale(int k) {
        downscale = k < 1 ? 1 : k;
        return this;
    }

    /** Есть ли под панелью живая поверхность. */
    public boolean overSurface() {
        return findSurface(panel.getRootView(), panel) != null;
    }

    /** Один снимок. Можно звать каждый кадр: лишние вызовы отсеиваются. */
    public void refresh() {
        if (glass == null || panel == null || !GlassView.enabled) return;
        if (panel.getWidth() <= 0 || panel.getHeight() <= 0) {
            if (!panel.isAttachedToWindow() || panel.getVisibility() != View.VISIBLE) return;
            panel.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refresh();
                }
            }, 120);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (busy && now - busyAt < PATIENCE) return;

        View page = findSurface(panel.getRootView(), panel);
        if (page == null) {
            tint();
            return;
        }
        try {
            capture((SurfaceView) page);
        } catch (Throwable t) {
            tint();
        }
    }

    // --- снимок -------------------------------------------------------------------

    private void capture(final SurfaceView page) {
        final int[] at = new int[2];
        final int[] bt = new int[2];
        page.getLocationInWindow(at);
        panel.getLocationInWindow(bt);

        final int vw = page.getWidth();
        final int vh = page.getHeight();
        final int pw = panel.getWidth();
        final int ph = panel.getHeight();
        if (vw < 16 || vh < 16 || pw <= 0 || ph <= 0) {
            tint();
            return;
        }

        // вид и буфер поверхности не обязаны совпадать один-к-одному
        Rect frame = null;
        try {
            frame = page.getHolder().getSurfaceFrame();
        } catch (Throwable ignored) {
        }
        final int bw = frame != null && frame.width() > 0 ? frame.width() : vw;
        final int bh = frame != null && frame.height() > 0 ? frame.height() : vh;
        final float rx = bw / (float) vw;
        final float ry = bh / (float) vh;

        int w = Math.round(pw * rx);
        int h = Math.round(ph * ry);
        int sx = Math.round((bt[0] - at[0]) * rx);
        int sy = Math.round((bt[1] - at[1]) * ry);

        boolean over = sx < bw && sx + w > 0 && sy < bh && sy + h > 0;
        if (!over) {
            // панель вне страницы: берём ближайшую её полосу
            if (sy + h <= 0) sy = 0;
            else if (sy >= bh) sy = bh - h;
            if (sx + w <= 0 || sx >= bw) sx = 0;
        }
        if (w > bw) w = bw;
        if (h > bh) h = bh;
        if (sx + w > bw) sx = bw - w;
        if (sy + h > bh) sy = bh - h;
        if (sx < 0) sx = 0;
        if (sy < 0) sy = 0;

        int pad = Math.round(padPx * rx);
        final int l = Math.max(0, sx - pad);
        final int t = Math.max(0, sy - pad);
        final int r = Math.min(bw, sx + w + pad);
        final int b = Math.min(bh, sy + h + pad);
        final int width = r - l;
        final int height = b - t;
        if (width < 8 || height < 8) {
            tint();
            return;
        }

        // PixelCopy сам масштабирует снятое под битмап, а под морозом разницы
        // не видно: читаем вполовину и получаем вчетверо меньше данных
        final int sc = downscale > 1 && width >= MIN_DOWN * downscale ? downscale : 1;
        final int dw = Math.max(1, width / sc);
        final int dh = Math.max(1, height / sc);

        final Rect from = new Rect(
                Math.round((sx - l) / (float) sc), Math.round((sy - t) / (float) sc),
                Math.round((sx - l + w) / (float) sc), Math.round((sy - t + h) / (float) sc));
        from.intersect(0, 0, dw, dh);
        if (from.isEmpty()) {
            tint();
            return;
        }
        // запас в пикселях вида: движок сам пересчитает его в пиксели картинки
        final float margin = Math.max(0, Math.min(Math.min(sx - l, sy - t),
                Math.min(r - (sx + w), b - (sy + h)))) / (rx > 0 ? rx : 1f);

        Bitmap shot;
        try {
            shot = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
        } catch (Throwable t2) {
            tint();
            return;
        }

        busy = true;
        busyAt = SystemClock.uptimeMillis();
        try {
            PixelCopy.request(page, new Rect(l, t, r, b), shot,
                    new PixelCopy.OnPixelCopyFinishedListener() {
                        @Override
                        public void onPixelCopyFinished(int result) {
                            busy = false;
                            if (result != PixelCopy.SUCCESS) {
                                tint();
                                return;
                            }
                            // панель успела измениться, пока снимок летел:
                            // такой кадр только растянул бы картинку
                            if (panel.getWidth() != pw || panel.getHeight() != ph
                                    || glass.getWidth() != pw || glass.getHeight() != ph) {
                                UI.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        refresh();
                                    }
                                }, 80);
                                return;
                            }
                            try {
                                glass.setBackdrop(shot, from, margin);
                            } catch (Throwable t3) {
                                tint();
                            }
                        }
                    }, UI);
        } catch (Throwable te) {
            busy = false;
            tint();
        }
    }

    private void tint() {
        try {
            glass.setBackdrop(fallbackColor != 0 ? fallbackColor : 0xFF202020);
        } catch (Throwable ignored) {
        }
    }

    // --- поиск страницы -----------------------------------------------------------

    private static View findSurface(View v, View panel) {
        if (v == null) return null;
        if (v instanceof SurfaceView) {
            if (!shown(v)) return null;
            Rect r = new Rect();
            if (!v.getGlobalVisibleRect(r)) return null;
            int[] pt = new int[2];
            panel.getLocationInWindow(pt);
            int cx = pt[0] + panel.getWidth() / 2;
            int cy = pt[1] + panel.getHeight() / 2;
            return r.contains(cx, cy) ? v : null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findSurface(g.getChildAt(i), panel);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Видна ли вьюха целиком: спрятанный родитель — это не страница. */
    private static boolean shown(View v) {
        if (!v.isAttachedToWindow()) return false;
        ViewParent p = v.getParent();
        while (p instanceof View) {
            View x = (View) p;
            if (x.getVisibility() != View.VISIBLE || x.getAlpha() == 0f) return false;
            p = x.getParent();
        }
        return true;
    }

    private float dp() {
        return panel.getResources().getDisplayMetrics().density;
    }
}
