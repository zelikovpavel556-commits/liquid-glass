package com.zerkinl.weather;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * Небо под стеклом: градиент, солнце или луна, медленно плывущие облака и
 * силуэт города у нижнего края.
 *
 * <p>Это тот самый вид, который снимает {@link com.zerkinl.glass.GlassBackdrop}:
 * над ним нет ничего, кроме панели, поэтому в битмап попадает ровно небо, без
 * текста и без самого стекла.
 *
 * <p>Город специально нарисован под шторкой: гладкий градиент преломлять нечего,
 * а на силуэте домов кромка стекла видна — она гнёт крыши и окна. Так же и
 * облака: они проплывают и над шторкой, и за ней.
 *
 * <p>Двигается оно медленно и перерисовывается не чаще 18 раз в секунду: под
 * морозом важна не плавность, а то, что картинка живая. Один кадр здесь — два
 * прямоугольника с градиентом, десяток кругов и два готовых контура.
 */
final class SkyView extends View {

    private static final int DAY_TOP = 0xFF16386B;
    private static final int DAY_BOT = 0xFF63A0D8;
    private static final int NIGHT_TOP = 0xFF05080F;
    private static final int NIGHT_BOT = 0xFF1B2A48;

    private final Paint bg = new Paint();
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cloud = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wash = new Paint();

    private Shader skyShader, glowShader, duskShader;
    private int shW = -1, shH = -1;
    private boolean day = true;
    /** время анимации, секунды */
    private float t;

    // облака: положение по x в долях ширины, по y в долях высоты, радиус,
    // скорость (ширин экрана в секунду) и прозрачность
    private final float[] cx = {-0.20f, 0.46f, 0.94f, 0.08f, 0.72f, 0.30f, 1.12f};
    private final float[] cy = {0.13f, 0.22f, 0.09f, 0.31f, 0.27f, 0.52f, 0.41f};
    private final float[] cr = {0.24f, 0.17f, 0.28f, 0.15f, 0.20f, 0.26f, 0.18f};
    private final float[] sp = {0.010f, 0.016f, 0.007f, 0.013f, 0.009f, 0.012f, 0.011f};
    private final float[] al = {0.11f, 0.14f, 0.09f, 0.12f, 0.10f, 0.08f, 0.10f};

    private float[] starX, starY, starR;

    /** силуэт города: дальний и ближний ряд домов */
    private final Path farHill = new Path(), nearHill = new Path();
    private int hillW = -1, hillH = -1;

    SkyView(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    void setDay(boolean d) {
        if (day == d) return;
        day = d;
        shW = -1;
        invalidate();
    }

    /** Сдвинуть облака на {@code dt} секунд и перерисоваться. */
    void advance(float dt) {
        t += dt;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (skyShader == null || w != shW || h != shH) {
            shW = w;
            shH = h;
            skyShader = new LinearGradient(0, 0, 0, h,
                    day ? DAY_TOP : NIGHT_TOP, day ? DAY_BOT : NIGHT_BOT,
                    Shader.TileMode.CLAMP);
            glowShader = new RadialGradient(w * 0.74f, h * 0.16f, w * 0.52f,
                    new int[]{day ? 0x66FFE9B4 : 0x598FB6FF, 0x00000000},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            // ниже горизонта небо темнее: стекло ложится на сумеречную часть, и
            // белый текст на нём читается. Края у заливки нет — она начинается с
            // полной прозрачности, поэтому шва над шторкой не видно
            duskShader = new LinearGradient(0, h * 0.34f, 0, h,
                    new int[]{0x00000000, day ? 0x8A0E1B30 : 0x77030610},
                    null, Shader.TileMode.CLAMP);
        }

        bg.setShader(skyShader);
        c.drawRect(0, 0, w, h, bg);
        glow.setShader(glowShader);
        c.drawRect(0, 0, w, h, glow);

        if (!day) drawStars(c, w, h);
        drawSunOrMoon(c, w, h);

        // облака: белые днём, подсвеченные снизу ночью
        cloud.setColor(0xFFFFFFFF);
        for (int i = 0; i < cx.length; i++) {
            // заворачиваем в коридор -0.3…1.3 ширины: облако уходит и приходит
            float x = cx[i] + t * sp[i];
            x = (x + 0.3f) % 1.6f;
            if (x < 0f) x += 1.6f;
            x -= 0.3f;
            float X = x * w;
            float Y = cy[i] * h;
            float R = cr[i] * w;
            cloud.setAlpha((int) (al[i] * 255f * (day ? 1f : 0.55f)));
            c.drawCircle(X - R * 0.58f, Y + R * 0.18f, R * 0.60f, cloud);
            c.drawCircle(X, Y, R * 0.86f, cloud);
            c.drawCircle(X + R * 0.62f, Y + R * 0.22f, R * 0.68f, cloud);
        }

        wash.setShader(duskShader);
        c.drawRect(0, h * 0.34f, w, h, wash);

        drawCity(c, w, h);
    }

    /** Солнце днём, луна ночью — оба на одном месте, над городом. */
    private void drawSunOrMoon(Canvas c, float w, float h) {
        final float x = w * 0.74f;
        final float y = h * 0.16f;
        if (day) {
            disc.setShader(new RadialGradient(x, y, w * 0.085f,
                    new int[]{0xFFFFF3C9, 0xFFFFD97A, 0x00FFD97A},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, w * 0.085f, disc);
            disc.setShader(null);
        } else {
            disc.setShader(new RadialGradient(x, y, w * 0.075f,
                    new int[]{0xFFEFF4FF, 0xFFDCE6FA, 0x00DCE6FA},
                    new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, w * 0.075f, disc);
            disc.setShader(null);
            // два кратера: без них луна читается как ещё одно облако
            disc.setColor(0x2E7C8FB8);
            c.drawCircle(x - w * 0.016f, y - h * 0.008f, w * 0.017f, disc);
            c.drawCircle(x + w * 0.020f, y + h * 0.006f, w * 0.011f, disc);
        }
    }

    /**
     * Город: два ряда домов у нижнего края. Он почти весь под шторкой — сверху
     * видно только самое высокое, — но именно на нём кромка стекла показывает
     * преломление: крыши и углы домов гнутся.
     */
    private void drawCity(Canvas c, float w, float h) {
        if (hillW != w || hillH != h) {
            hillW = (int) w;
            hillH = (int) h;
            buildLayer(farHill, w, h, 0.70f, 0.11f, 12);
            buildLayer(nearHill, w, h, 0.80f, 0.10f, 22);
        }
        hill.setColor(day ? 0xFF2B5C8F : 0xFF111C30);
        c.drawPath(farHill, hill);
        hill.setColor(day ? 0xFF16335A : 0xFF060A13);
        c.drawPath(nearHill, hill);
    }

    /**
     * Один ряд домов: столбики разной высоты, сомкнутые в один контур. Ширина и
     * высота берутся из постоянного зерна, чтобы силуэт не прыгал между кадрами.
     */
    private static void buildLayer(Path p, float w, float h, float base, float var,
                                   int seed) {
        p.reset();
        p.moveTo(0, h);
        Random rnd = new Random(seed);
        float x = 0f;
        while (x < w) {
            float bw = w * (0.045f + rnd.nextFloat() * 0.055f);
            float topY = h * (base - rnd.nextFloat() * var);
            p.lineTo(x, topY);
            p.lineTo(Math.min(w, x + bw), topY);
            x += bw;
        }
        p.lineTo(w, h);
        p.close();
    }

    private void drawStars(Canvas c, int w, int h) {
        if (starX == null) {
            int n = 44;
            starX = new float[n];
            starY = new float[n];
            starR = new float[n];
            long seed = 1234567L;
            for (int i = 0; i < n; i++) {
                // простой детерминированный генератор: звёзды не должны прыгать
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                starX[i] = ((seed >>> 11) & 0xFFFF) / 65535f;
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                starY[i] = ((seed >>> 11) & 0xFFFF) / 65535f * 0.56f;
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                starR[i] = 0.6f + ((seed >>> 13) & 0xFF) / 255f * 1.2f;
            }
        }
        star.setColor(0xFFFFFFFF);
        for (int i = 0; i < starX.length; i++) {
            float a = 0.35f + 0.35f * (float) Math.sin(t * 0.7f + i * 1.7f);
            star.setAlpha((int) (Math.max(0f, a) * 255f));
            c.drawCircle(starX[i] * w, starY[i] * h, starR[i] * 1.6f, star);
        }
    }
}
