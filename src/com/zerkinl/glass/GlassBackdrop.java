package com.zerkinl.glass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

/**
 * Отдаёт {@link GlassView} картинку того, что лежит за панелью.
 *
 * <p>Само стекло окно не видит: страница, видео, чужая поверхность живут в
 * SurfaceView, мимо обычной отрисовки. Читать их можно только через
 * {@link PixelCopy}, поэтому снимок делает этот класс, а не движок.
 *
 * <p>Обычные View снимаются иначе, и это важно для универсальности: если под
 * панелью нет SurfaceView, содержимое рисуется прямо в маленький битмап
 * ({@link #content(View)} или ближайший сосед снизу по z-порядку). Так стекло
 * работает над чем угодно — списком, картой, картинкой, своим же экраном, — и
 * это дешевле {@code PixelCopy}: нет чтения видеопамяти, только отрисовка
 * области панели.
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
 * <h3>Почему два битмапа</h3>
 * <p>Пиксели уходят в текстуру на потоке стекла, а не в колбэке {@code PixelCopy}.
 * Пока движок загружает один снимок, следующий уже можно снимать — но только в
 * другой битмап, иначе он перезапишет первый прямо под загрузкой. Поэтому здесь
 * два места: одно у движка, одно свободно. Когда заняты оба, снимок просто не
 * берётся — это и есть естественный тормоз: очередь не растёт, а страница под
 * панелью не ждёт.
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

    /** Самая длинная сторона снимка: больше под морозом не видно, а платить надо. */
    private static final int MAX_SIDE = 720;
    /** Как часто пересматривать, какая поверхность лежит под панелью. */
    private static final long REDISCOVER = 400;

    /**
     * Насколько долгий снимок считается «дорогим»: с этого момента автоматический
     * режим сам начинает брать их реже.
     */
    private static final long SLOW = 12;

    private final View panel;
    private final GlassView glass;
    private int padPx;
    private int fallbackColor;
    private int downscale = 2;
    private long busyAt;
    private boolean busy;

    /** два снимка: один может быть у движка, второй свободен */
    private final Bitmap[] shot = new Bitmap[2];
    private final boolean[] shotBusy = new boolean[2];

    /** Не чаще, чем раз в столько миллисекунд; 0 — каждый вызов. */
    private long minGap;
    /** 0 — частота не задана руками, её выбирает замер времени снимка */
    private boolean autoGap = true;
    private long lastAt;

    // находка поверхности: обход дерева на каждый кадр не нужен, а найденное
    // приходится перепроверять — вкладку могли пересоздать
    private View page;
    private long pageAt;

    /** вид, который лежит за панелью: задан снаружи или найден сам */
    private View content;
    /** найденный автоматически сосед, чтобы не искать его каждый кадр */
    private View autoView;
    private final Rect vis = new Rect();
    private final Rect shotRect = new Rect();
    private final Rect from = new Rect();
    private int cx, cy;
    private final int[] surfaceAt = new int[2];
    private final int[] panelAt = new int[2];

    // панель, сдвинутая translationY, не меняет разметку — но под ней уже другая
    // страница. Следим за её местом на экране и снимаем заново, как только оно
    // сдвинулось: иначе во время перетаскивания стекло показывает то, что было
    // над ним раньше, и «нижняя часть» будто отстаёт от панели
    private ViewTreeObserver.OnPreDrawListener preDraw;
    private int lastWinX, lastWinY;
    private boolean haveWin;
    private long lastMoveAt;
    private float speedX, speedY;

    public GlassBackdrop(View panel, GlassView glass) {
        this.panel = panel;
        this.glass = glass;
        this.padPx = Math.round(12 * dp());
        if (glass != null) {
            // поверхность пересоздали, показывать нечего: пусть движок попросит кадр,
            // иначе панель стоит пустой, пока страница сама не шевельнётся
            glass.onPictureNeeded = new Runnable() {
                @Override
                public void run() {
                    refresh();
                }
            };
        }
        // панель поехала или изменилась — под ней другая страница, и никто, кроме
        // неё самой, об этом не знает: дешевле поймать это здесь, чем требовать
        // от вызывающего не забыть
        panel.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                if (l != ol || t != ot || r != or || b != ob) refresh();
            }
        });
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { watch(); }
            @Override public void onViewDetachedFromWindow(View v) { unwatch(); }
        });
        if (panel.isAttachedToWindow()) watch();
    }

    /** Следить за местом панели на экране, пока она в окне. */
    private void watch() {
        if (preDraw != null) return;
        preDraw = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                follow();
                return true;
            }
        };
        panel.getViewTreeObserver().addOnPreDrawListener(preDraw);
    }

    private void unwatch() {
        if (preDraw == null) return;
        ViewTreeObserver vto = panel.getViewTreeObserver();
        if (vto.isAlive()) vto.removeOnPreDrawListener(preDraw);
        preDraw = null;
        haveWin = false;
        speedX = speedY = 0f;
        lastMoveAt = 0;
    }

    /**
     * Панель поехала — снимок устарел. Заодно запоминаем скорость: по ней видно,
     * сколько места вокруг панели надо захватить, чтобы снимок оставался годным,
     * пока он летит.
     */
    private void follow() {
        if (!GlassView.enabled) return;
        final int[] at = panelAt;
        panel.getLocationInWindow(at);
        if (!haveWin) {
            haveWin = true;
            lastWinX = at[0];
            lastWinY = at[1];
            return;
        }
        final int dx = at[0] - lastWinX;
        final int dy = at[1] - lastWinY;
        if (dx == 0 && dy == 0) return;
        lastWinX = at[0];
        lastWinY = at[1];

        final long now = SystemClock.uptimeMillis();
        if (lastMoveAt > 0) {
            final long dt = Math.max(1, now - lastMoveAt);
            speedX = speedX * 0.55f + dx * 1000f / dt * 0.45f;
            speedY = speedY * 0.55f + dy * 1000f / dt * 0.45f;
        }
        lastMoveAt = now;
        refresh();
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

    /**
     * Сколько раз в секунду обновлять снимок, 0 — сколько вызовов придёт.
     *
     * <p>Для стекла над живым видео это главный рычаг: снимок каждый кадр дороже,
     * чем всё стекло вместе, а мороз от 30 кадров в секунду не отличить от 60.
     *
     * <p>При {@code 0} частота не фиксирована: пока снимок дешёвый, берётся каждый
     * кадр, а как только чтение видеопамяти начинает стоить больше десяти
     * миллисекунд, промежуток растёт сам. Так значение по умолчанию не превращается
     * в «снимать 60 раз в секунду на телефоне, который этого не умеет».
     */
    public GlassBackdrop captureFps(int fps) {
        minGap = fps <= 0 ? 0 : Math.max(16, Math.round(1000f / fps));
        autoGap = fps <= 0;
        return this;
    }

    /**
     * Что снимать, если под панелью нет {@link SurfaceView}: обычный вид, который
     * лежит за панелью (страница, список, карта, картинка на весь экран).
     *
     * <p>Без этого вызова вид ищется сам — ближайший сосед панели снизу по
     * z-порядку, который перекрывает её центр. Этого хватает в обычной
     * разметке, но если содержимое нарисовано родителем (фон, свой {@code onDraw})
     * или лежит в другой ветке, лучше сказать прямо.
     *
     * <p>{@code null} возвращает автоматический выбор. Рисуется только этот вид,
     * поэтому не передавайте сюда контейнер, внутри которого лежит сама панель:
     * стекло снимет само себя.
     */
    public GlassBackdrop content(View v) {
        content = v;
        autoView = null;
        lastAt = 0;
        return this;
    }

    /** Есть ли под панелью живая поверхность. */
    public boolean overSurface() {
        return content == null && findSurface() != null;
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
        if ((minGap > 0 || autoGap) && now - lastAt < minGap) return;
        if (!hasFreeShot()) return;
        lastAt = now;

        // если вид за панелью задан явно, поверхность не ищем: это лишний обход
        if (content == null) {
            View surface = findSurface();
            if (surface != null) {
                try {
                    capture((SurfaceView) surface);
                } catch (Throwable t) {
                    tint();
                }
                return;
            }
        }
        View target = content != null ? content : autoContent();
        if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) {
            tint();
            return;
        }
        try {
            render(target);
        } catch (Throwable t) {
            tint();
        }
    }

    // --- снимок -------------------------------------------------------------------

    private void capture(final SurfaceView surface) {
        final int[] at = surfaceAt;
        final int[] bt = panelAt;
        surface.getLocationInWindow(at);
        panel.getLocationInWindow(bt);

        final int vw = surface.getWidth();
        final int vh = surface.getHeight();
        final int pw = panel.getWidth();
        final int ph = panel.getHeight();
        if (vw < 16 || vh < 16 || pw <= 0 || ph <= 0) {
            tint();
            return;
        }

        // вид и буфер поверхности не обязаны совпадать один-к-одному
        Rect frame = null;
        try {
            frame = surface.getHolder().getSurfaceFrame();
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

        // запас под скорость: за время снимка панель успевает уехать, и без
        // этого края снимка не хватало бы ровно на столько же
        float drift = Math.max(Math.abs(speedX), Math.abs(speedY)) * 0.055f;
        drift = Math.min(padPx * 3f, drift);
        int pad = Math.round((padPx + drift) * rx);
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
        int sc = downscale > 1 && width >= MIN_DOWN * downscale ? downscale : 1;
        // большой панели и втрое меньше хватает: под морозом разницы нет, а читать
        // надо в девять раз меньше. Мелкую не трогаем — там видно кромку
        while (sc < 4 && Math.max(width, height) / sc > MAX_SIDE) sc++;
        final int dw = Math.max(1, width / sc);
        final int dh = Math.max(1, height / sc);

        // копия, а не общее поле: два снимка могут лететь одновременно, и общий
        // прямоугольник второй затёр бы прямо под первым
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

        Bitmap bitmap = takeShot(dw, dh);
        if (bitmap == null) {
            tint();
            return;
        }
        final int slot = shotSlot(bitmap);

        // всё, что нужно, чтобы пересчитать снимок, если панель уедет, пока он летит
        final int shotX = sx, shotY = sy, shotW = dw, shotH = dh;
        final int shotPW = w, shotPH = h;
        final int cropL = l, cropT = t, cropR = r, cropB = b;
        final int scale = sc;
        final float sxRatio = rx;

        busy = true;
        busyAt = SystemClock.uptimeMillis();
        final long asked = busyAt;
        try {
            shotRect.set(l, t, r, b);
            PixelCopy.request(surface, shotRect, bitmap,
                    new PixelCopy.OnPixelCopyFinishedListener() {
                        @Override
                        public void onPixelCopyFinished(int result) {
                            busy = false;
                            final long rt = SystemClock.uptimeMillis() - asked;
                            GlassStats.captureMs = rt;
                            GlassStats.captures++;
                            // снимок оказался дорогим — берём их реже, пока не
                            // подешевеет: страница под панелью не должна ждать
                            autoTune(rt);
                            if (result != PixelCopy.SUCCESS) {
                                freeShot(slot);
                                tint();
                                return;
                            }
                            // панель успела измениться, пока снимок летел:
                            // такой кадр только растянул бы картинку
                            if (panel.getWidth() != pw || panel.getHeight() != ph
                                    || glass.getWidth() != pw || glass.getHeight() != ph) {
                                freeShot(slot);
                                UI.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        refresh();
                                    }
                                }, 80);
                                return;
                            }
                            apply(slot, bitmap, from, margin, shotX, shotY, shotW, shotH,
                                    cropL, cropT, cropR, cropB, scale, sxRatio,
                                    shotPW, shotPH);
                        }
                    }, UI);
        } catch (Throwable te) {
            busy = false;
            freeShot(slot);
            tint();
        }
    }

    /**
     * Отдать снимок движку, поправив выборку, если панель уехала, пока он летел.
     *
     * <p>Сдвинутая панель не требует нового чтения: прежний кусок страницы уже
     * содержит то, что теперь под ней. Пересчитываем только прямоугольник
     * выборки и запас у кромки — и стекло во время перетаскивания показывает
     * настоящее место, а не то, где панель была кадр назад.
     */
    private void apply(int slot, Bitmap bitmap, Rect from, float margin,
                       int shotX, int shotY, int shotW, int shotH,
                       int cropL, int cropT, int cropR, int cropB,
                       int scale, float sxRatio, int w, int h) {
        final int[] now = panelAt;
        panel.getLocationInWindow(now);
        final int mx = Math.round(now[0] * sxRatio) - shotX;
        final int my = Math.round(now[1] * sxRatio) - shotY;

        Rect use = from;
        float useMargin = margin;
        if (mx != 0 || my != 0) {
            final int nx = shotX + mx, ny = shotY + my;
            if (nx < cropL || ny < cropT || nx + w > cropR || ny + h > cropB) {
                // за край снимка ушли: этот кадр не годится, берём новый
                freeShot(slot);
                refresh();
                return;
            }
            use = new Rect(from);
            use.offset(Math.round(mx / (float) scale), Math.round(my / (float) scale));
            use.intersect(0, 0, shotW, shotH);
            if (use.isEmpty()) {
                freeShot(slot);
                refresh();
                return;
            }
            final int freeX = Math.min(nx - cropL, cropR - (nx + w));
            final int freeY = Math.min(ny - cropT, cropB - (ny + h));
            useMargin = Math.max(0, Math.min(freeX, freeY))
                    / (sxRatio > 0 ? sxRatio : 1f);
        }
        try {
            // пиксели уходят в текстуру на потоке стекла, и только после этого
            // битмап снова наш — копии тут нет
            glass.setBackdrop(bitmap, use, useMargin, release(slot));
        } catch (Throwable t) {
            freeShot(slot);
            tint();
        }
    }

    /** Подбор частоты, пока она не задана руками: дешёвый снимок — каждый кадр. */
    private void autoTune(long rt) {
        if (!autoGap) return;
        if (rt <= SLOW) {
            minGap = 0;
            return;
        }
        // полтора времени снимка: между чтениями остаётся промежуток, в котором
        // страница успевает отрисоваться сама
        minGap = Math.min(66, Math.max(16, Math.round(rt * 1.5f)));
    }

    /** Есть ли свободный битмап: пока оба у движка, снимать некуда. */
    private synchronized boolean hasFreeShot() {
        for (int i = 0; i < shot.length; i++) {
            if (!shotBusy[i]) return true;
        }
        return false;
    }

    /** Свободный битмап нужного размера, уже помеченный занятым; null — не нашлось. */
    private Bitmap takeShot(int w, int h) {
        synchronized (this) {
            for (int i = 0; i < shot.length; i++) {
                if (shotBusy[i]) continue;
                Bitmap b = shot[i];
                if (b == null || b.getWidth() != w || b.getHeight() != h) {
                    b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    if (shot[i] != null) shot[i].recycle();
                    shot[i] = b;
                }
                shotBusy[i] = true;
                return b;
            }
        }
        return null;
    }

    private int shotSlot(Bitmap b) {
        for (int i = 0; i < shot.length; i++) {
            if (shot[i] == b) return i;
        }
        return 0;
    }

    private synchronized void freeShot(int slot) {
        shotBusy[slot] = false;
    }

    /** Движок закончил загрузку — битмап снова свободен, и это происходит на его потоке. */
    private Runnable release(final int slot) {
        return new Runnable() {
            @Override
            public void run() {
                synchronized (GlassBackdrop.this) {
                    shotBusy[slot] = false;
                }
            }
        };
    }

    // --- снимок обычного вида ------------------------------------------------------

    /**
     * Область за панелью, нарисованная прямо в битмап. Без {@code PixelCopy}:
     * обычный вид и так рисуется на CPU, а под морозом мелкий битмап неотличим
     * от полноэкранного снимка. Стоит это меньше, чем чтение видеопамяти, но
     * происходит на UI-потоке — поэтому частота тоже подбирается по замеру.
     */
    private void render(View target) {
        final int[] at = panelAt;
        final int[] ct = surfaceAt;
        panel.getLocationInWindow(at);
        target.getLocationInWindow(ct);

        final int pw = panel.getWidth();
        final int ph = panel.getHeight();
        final int tw = target.getWidth();
        final int th = target.getHeight();
        if (pw <= 0 || ph <= 0 || tw <= 0 || th <= 0) {
            tint();
            return;
        }

        // панель с запасом, но только в пределах самого вида: за его краем пусто
        final int pad = padPx;
        int l = Math.max(ct[0], at[0] - pad);
        int t = Math.max(ct[1], at[1] - pad);
        int r = Math.min(ct[0] + tw, at[0] + pw + pad);
        int b = Math.min(ct[1] + th, at[1] + ph + pad);
        if (r - l < 8 || b - t < 8) {
            tint();
            return;
        }

        final Rect from = this.from;
        int sc = downscale > 1 ? downscale : 1;
        while (sc < 4 && Math.max(r - l, b - t) / sc > MAX_SIDE) sc++;
        final int dw = Math.max(1, (r - l) / sc);
        final int dh = Math.max(1, (b - t) / sc);

        from.set((at[0] - l) / sc, (at[1] - t) / sc,
                (at[0] - l + pw) / sc, (at[1] - t + ph) / sc);
        from.intersect(0, 0, dw, dh);
        if (from.isEmpty()) {
            tint();
            return;
        }
        // margin в пикселях вида: движок сам пересчитает его в пиксели картинки
        final float margin = Math.max(0, Math.min(Math.min(at[0] - l, at[1] - t),
                Math.min(r - (at[0] + pw), b - (at[1] + ph))));

        Bitmap bitmap = takeShot(dw, dh);
        if (bitmap == null) {
            tint();
            return;
        }
        final int slot = shotSlot(bitmap);

        final long t0 = System.nanoTime();
        Canvas cv = new Canvas(bitmap);
        // фон обязателен: у вида может не быть своей заливки, и без него
        // прозрачные места стали бы мусором под морозом
        cv.drawColor(fallbackColor != 0 ? fallbackColor : 0xFF202020);
        cv.translate(ct[0] - l, ct[1] - t);
        if (sc > 1) cv.scale(1f / sc, 1f / sc);
        try {
            target.draw(cv);
        } catch (Throwable ignored) {
            // вид может отказаться рисоваться в чужой canvas — покажем фон
        }
        final long rt = System.nanoTime() - t0;
        GlassStats.captureMs = rt / 1000000f;
        GlassStats.captures++;
        contentTune(rt / 1000000f);

        try {
            glass.setBackdrop(bitmap, from, margin, release(slot));
        } catch (Throwable t3) {
            freeShot(slot);
            tint();
        }
    }

    /** Отрисовка вида идёт на UI-потоке, поэтому порог строже, чем у PixelCopy. */
    private void contentTune(float rt) {
        if (!autoGap) return;
        if (rt <= 4f) {
            minGap = 0;
            return;
        }
        minGap = Math.min(66, Math.max(16, Math.round(rt * 2f)));
    }

    /** Какой вид снимать, когда за панелью нет поверхности. */
    private View autoContent() {
        View v = autoView;
        if (v != null && v.isAttachedToWindow() && shown(v) && v.getWidth() > 0) return v;
        autoView = findBehind();
        return autoView;
    }

    /**
     * Ближайший вид, нарисованный под панелью: сосед снизу по z-порядку, чей
     * прямоугольник накрывает её центр. Идём от панели вверх по дереву, пока
     * такой сосед не найдётся.
     */
    private View findBehind() {
        panel.getLocationInWindow(panelAt);
        cx = panelAt[0] + panel.getWidth() / 2;
        cy = panelAt[1] + panel.getHeight() / 2;
        View child = panel;
        ViewParent parent = panel.getParent();
        while (parent instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) parent;
            int idx = g.indexOfChild(child);
            // раньше в списке — ниже по z: панель всегда сверху
            for (int i = idx - 1; i >= 0; i--) {
                View s = g.getChildAt(i);
                if (s.getVisibility() != View.VISIBLE || s.getAlpha() == 0f) continue;
                if (s.getWidth() <= 0 || s.getHeight() <= 0) continue;
                int[] st = surfaceAt;
                s.getLocationInWindow(st);
                if (cx < st[0] || cx >= st[0] + s.getWidth()) continue;
                if (cy < st[1] || cy >= st[1] + s.getHeight()) continue;
                return s;
            }
            child = g;
            parent = g.getParent();
        }
        return null;
    }

    private void tint() {
        try {
            glass.setBackdrop(fallbackColor != 0 ? fallbackColor : 0xFF202020);
        } catch (Throwable ignored) {
        }
    }

    // --- поиск страницы -----------------------------------------------------------

    /** найдена ли поверхность и всё ещё та же; обход дерева — не каждый кадр */
    private View findSurface() {
        long now = SystemClock.uptimeMillis();
        if (page != null && now - pageAt < REDISCOVER && page.isAttachedToWindow() && shown(page)) {
            return page;
        }
        panel.getLocationInWindow(panelAt);
        cx = panelAt[0] + panel.getWidth() / 2;
        cy = panelAt[1] + panel.getHeight() / 2;
        page = findSurface(panel.getRootView());
        pageAt = now;
        return page;
    }

    private View findSurface(View v) {
        if (v == null) return null;
        if (v instanceof SurfaceView) {
            if (!shown(v)) return null;
            if (!v.getGlobalVisibleRect(vis)) return null;
            return vis.contains(cx, cy) ? v : null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findSurface(g.getChildAt(i));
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
