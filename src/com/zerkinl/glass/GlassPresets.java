package com.zerkinl.glass;

import android.content.Context;
import android.util.DisplayMetrics;

/**
 * Готовые, вылизанные на живом браузере настройки: строка адреса, панель
 * кнопок и карточка меню.
 *
 * <p>Это те значения, при которых стекло читается как стекло: кромка узкая и
 * резкая, преломление видно, но страница под морозом остаётся страницей.
 * Дальше их можно крутить как угодно — все единицы в dp.
 */
public final class GlassPresets {

    private GlassPresets() {
    }

    /** Строка адреса: пилюля, мягкий мороз. Края у неё сверху всего 8–12 dp, поэтому и изгиб меньше. */
    public static GlassView bar(Context c) {
        GlassView g = new GlassView(c);
        float d = dp(c);
        g.setRadius(27 * d);
        g.setBlur(10 * d);
        g.setLip(9 * d);
        g.setBevel(18 * d);
        g.setRefract(8 * d);
        g.setLens(0.030f);
        g.setLiquid(0.035f);
        g.setHalo(0.9f);
        g.setClarity(0.34f);
        g.setChroma(0.012f);
        g.setShadow(0.40f);
        return g;
    }

    /** Панель кнопок: скругление больше, плита чуть плотнее. */
    public static GlassView panel(Context c) {
        GlassView g = new GlassView(c);
        float d = dp(c);
        g.setRadius(32 * d);
        g.setBlur(11 * d);
        g.setLip(9 * d);
        g.setBevel(18 * d);
        g.setRefract(11 * d);
        g.setLens(0.025f);
        g.setLiquid(0.030f);
        g.setHalo(0.8f);
        g.setClarity(0.32f);
        g.setChroma(0.012f);
        g.setShadow(0.40f);
        return g;
    }

    /** Карточка меню: больше текста, поэтому мороз плотнее, а изгиб мягче. */
    public static GlassView sheet(Context c) {
        GlassView g = new GlassView(c);
        float d = dp(c);
        g.setRadius(28 * d);
        g.setBlur(11 * d);
        g.setLip(9 * d);
        g.setBevel(18 * d);
        g.setRefract(10 * d);
        g.setLens(0.020f);
        g.setLiquid(0.025f);
        g.setHalo(0.7f);
        g.setClarity(0.28f);
        g.setChroma(0.010f);
        g.setShadow(0.50f);
        return g;
    }

    private static float dp(Context c) {
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        return m != null ? m.density : 1f;
    }
}
