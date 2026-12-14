package com.zerkinl.board;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.zerkinl.glass.GlassBackdrop;
import com.zerkinl.glass.GlassView;

/**
 * Плита клавиатуры: фон, стекло поверх него и клавиши сверху.
 *
 * <p>Порядок именно такой: стекло берёт картинку у {@link DecorView}, поэтому
 * мороз и преломление настоящие, а не нарисованные. Снимок берётся один раз —
 * за клавиатурой ничего не движется, и в покое она не стоит процессору ни
 * копейки.
 */
final class Deck extends FrameLayout {

    private static final float RADIUS_DP = 26f;

    private final KeyboardView keys;
    private final GlassView glass;
    private final DecorView decor;
    private final float d;
    /** уменьшенная копия на экране настроек */
    private final boolean preview;
    private GlassBackdrop shot;
    private int lastW, lastH;

    Deck(Context c, boolean preview) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        this.preview = preview;

        decor = new DecorView(c);
        addView(decor, match());

        if (GlassView.supported(c)) {
            glass = new GlassView(c);
            glass.setRadius(RADIUS_DP * d);
            glass.setBlur(22 * d);
            glass.setLip(12 * d);
            glass.setBevel(26 * d);
            glass.setRefract(14 * d);
            glass.setLens(0.020f);
            glass.setLiquid(0.028f);
            glass.setHalo(0.85f);
            glass.setChroma(0.016f);
            glass.setClarity(0.34f);
            glass.setShadow(0.55f);
            glass.setTint(Color.argb(44, 10, 16, 34));
            addView(glass, match());
            decor.setRadius(RADIUS_DP * d - d);
        } else {
            // без GL клавишам нужен тёмный слой, иначе они тонут в градиенте
            glass = null;
            View scrim = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xE6101828);
            g.setCornerRadius(RADIUS_DP * d);
            scrim.setBackground(g);
            addView(scrim, match());
        }

        keys = new KeyboardView(c);
        keys.setPreview(preview);
        addView(keys, match());
    }

    private static ViewGroup.LayoutParams match() {
        return new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    KeyboardView keys() {
        return keys;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = Math.round(KeyboardView.heightDp() * d);
        if (preview) h = Math.round(h * 0.8f);
        // альбомная ориентация: клавиатура не должна закрывать половину экрана
        final int avail = MeasureSpec.getSize(hSpec);
        if (avail > 0) h = Math.min(h, Math.round(avail * (preview ? 0.62f : 0.46f)));
        super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(Math.max(1, h), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (glass == null || shot != null) return;
        post(new Runnable() {
            @Override public void run() {
                if (shot != null) return;
                shot = new GlassBackdrop(Deck.this, glass)
                        .pad(Math.round(10 * d))
                        .downscale(2)
                        .fallback(0xFF101626)
                        .content(decor);
                shot.refresh();
            }
        });
    }

    /**
     * Поворот экрана меняет и размер плиты, и область снимка: старый снимок
     * остался бы от прежней ширины, и преломление поехало бы.
     */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        final int w = r - l, h = b - t;
        if (w == lastW && h == lastH) return;
        lastW = w;
        lastH = h;
        if (shot != null) post(new Runnable() {
            @Override public void run() {
                if (shot != null) shot.refresh();
            }
        });
    }
}
