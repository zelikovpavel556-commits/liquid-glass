package com.zerkinl.glass;

/**
 * The two GLSL ES programs the glass is made of.
 *
 * <p>Nothing here is version-gated: OpenGL ES 2.0 is on every device this module
 * supports, and the platform compiles these strings on the phone itself.
 */
final class GlassShaders {

    /**
     * Pairs of taps in the blur, one on each side. The distance between taps is not
     * fixed: it follows the radius (see {@code GlassScene.blur}), so five pairs cover
     * the same Gaussian that used to take eight with half of them in the dead tail.
     */
    static final int PAIRS = 5;

    /**
     * highp in a fragment shader is optional in ES 2.0: a driver without it refuses to
     * compile the program. Everything here works in mediump too — coordinates are in
     * device pixels and a screen is far inside what mediump holds — so the fallback
     * costs a little precision in the SDF and nothing visible.
     */
    private static final String PRECISION =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n";

    /** one full-screen triangle strip, positions and texture coordinates in one */
    static final String VERTEX =
            "attribute vec2 aPos;\n" +
            "varying vec2 vUV;\n" +
            "void main(){ vUV = aPos; gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }\n";

    /**
     * One pass of a Gaussian, horizontal or vertical.
     *
     * <p>It reads the full-size picture straight: the taps stand a little under one
     * sigma apart, so each read is a bilinear pair anyway, and a separate pass to make
     * a half-size copy first would only add a full-surface write and read for the same
     * picture. Half of the old cost, one texture less.
     *
     * <p>Spacing the taps further apart (the textbook five-tap puts its outer taps at
     * 2.3 and 5.4 sigma) does not read as frost at the radii a panel wants: it reads as
     * offset copies of the page, a ghost grid.
     */
    static final String BLUR = blur();

    private static String blur() {
        StringBuilder b = new StringBuilder(PRECISION);
        b.append("varying vec2 vUV;\n")
                .append("uniform sampler2D uSrc;\n")
                .append("uniform vec2 uStep;\n")
                .append("uniform float uWc;\n");
        for (int i = 0; i < PAIRS; i++) b.append("uniform float uW").append(i).append(";\n");
        b.append("void main(){\n")
                // every tap, the centre included, carries weight*1/sum: leave the
                // centre out and the whole picture comes out brighter than it went in
                .append("  vec3 c = texture2D(uSrc, vUV).rgb * uWc;\n");
        for (int i = 1; i <= PAIRS; i++) {
            b.append("  c += (texture2D(uSrc, vUV + uStep * ").append(i).append(".0).rgb\n")
                    .append("      + texture2D(uSrc, vUV - uStep * ").append(i).append(".0).rgb) * uW")
                    .append(i - 1).append(";\n");
        }
        b.append("  gl_FragColor = vec4(c, 1.0);\n}\n");
        return b.toString();
    }

    /**
     * The glass itself.
     *
     * <p>The panel is a rounded rectangle signed distance field. Its gradient is the
     * surface normal, and the normal is what bends the picture: the sharper the bend,
     * the further the sample is pulled along it. This is the whole of the refraction —
     * a scale about the centre, which is all a Canvas can do, only moves the picture,
     * it does not bend it at the rim.
     *
     * <p>Three details are load-bearing, and each was learned by looking at a broken
     * picture:
     * <ul>
     *   <li>the lip band has to stay narrow and the sharp share inside it high, or the
     *       rim turns into a copy of the page sitting on the edge, i.e. a frame;</li>
     *   <li>the colour split is two extra samples of the sharp picture, not a filter:
     *       anything applied to the whole panel shows up as a coloured outline;</li>
     *   <li>the output is premultiplied exactly once, at the very end. Both a missing
     *       and a doubled multiply are visible along the entire edge.</li>
     * </ul>
     */
    static final String GLASS =
            PRECISION +
            "uniform vec2  uPanel;\n" +
            "uniform vec4  uShape;\n" +
            "uniform float uRadius;\n" +
            "uniform float uLip;\n" +
            "uniform float uBevel;\n" +
            "uniform float uRefract;\n" +
            "uniform float uLens;\n" +
            "uniform vec2  uSquash;\n" +
            "uniform float uChroma;\n" +
            "uniform float uHalo;\n" +
            "uniform vec3  uTint;\n" +
            "uniform float uTintA;\n" +
            "uniform float uSat;\n" +
            "uniform float uGrad;\n" +
            "uniform float uRim;\n" +
            "uniform vec2  uLight;\n" +
            "uniform vec2  uTexScale;\n" +
            "uniform vec2  uTexOff;\n" +
            "uniform float uClarity;\n" +
            "uniform float uShadow;\n" +
            "uniform sampler2D uBlur;\n" +
            "uniform sampler2D uSharp;\n" +
            "\n" +
            "float sdRound(vec2 p, vec4 r, float rad){\n" +
            "  vec2 c = r.xy + r.zw * 0.5;\n" +
            "  vec2 b = r.zw * 0.5;\n" +
            "  vec2 q = abs(p - c) - (b - rad);\n" +
            "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;\n" +
            "}\n" +
            "\n" +
            // the body of the glass squashes and stretches about its centre. The
            // silhouette, the bend and the page under it all go through this scale:
            // stretch the shape alone and the picture inside stays put, which reads as
            // a moving frame rather than as a moving piece of glass
            "float sdBody(vec2 p, vec4 shape, float rad, vec2 sc){\n" +
            "  vec2 c = shape.xy + shape.zw * 0.5;\n" +
            "  return sdRound(c + (p - c) / sc, shape, rad) * min(sc.x, sc.y);\n" +
            "}\n" +
            "\n" +
            // the same normal, but read out of the field instead of measured with two
            // more distance calls one pixel apart: outside the inner core the gradient
            // runs along the offset, inside it runs to the nearest edge. Those two
            // evaluations per pixel were the most expensive thing this shader did
            "vec2 bodyNormal(vec2 p, vec4 shape, float rad, vec2 sc){\n" +
            "  vec2 c = shape.xy + shape.zw * 0.5;\n" +
            "  vec2 v = c + (p - c) / sc;\n" +
            "  vec2 q = abs(v - c) - (shape.zw * 0.5 - rad);\n" +
            "  vec2 g = max(q, 0.0);\n" +
            "  float l = length(g);\n" +
            "  g = l > 1e-5 ? g / l : (q.x > q.y ? vec2(1.0, 0.0) : vec2(0.0, 1.0));\n" +
            "  g *= sign(v - c);\n" +
            "  g = vec2(g.x / sc.x, g.y / sc.y);\n" +
            "  float lg = length(g);\n" +
            // y downward, so this is the inward normal, the way the refraction expects it
            "  return lg > 1e-5 ? -g / lg : vec2(0.0, -1.0);\n" +
            "}\n" +
            "\n" +
            "void main(){\n" +
            // p is in view pixels, y downwards, the same way the picture is stored
            "  vec2 p = vec2(gl_FragCoord.x, uPanel.y - gl_FragCoord.y);\n" +
            "  vec2 ctr = uShape.xy + uShape.zw * 0.5;\n" +
            "  vec2 sc = clamp(uSquash, vec2(0.82, 0.82), vec2(1.22, 1.22));\n" +
            "  float d = sdBody(p, uShape, uRadius, sc);\n" +
            // the silhouette that decides coverage never squashes: a panel is glued to
            // its place in the layout, and a body that shrinks would leave the bottom
            // of the panel bare for a moment — which reads as the glass vanishing
            "  float dcov = sdBody(p, uShape, uRadius, vec2(1.0, 1.0));\n" +
            "  vec2 n = bodyNormal(p, uShape, uRadius, sc);\n" +
            "\n" +
            // how far inside the panel a pixel is, 0 at the edge, 1 past the lip
            "  float t = clamp(-d / uLip, 0.0, 1.0);\n" +
            "  float band = pow(1.0 - t, 2.6);\n" +
            "  float tb = clamp(-d / uBevel, 0.0, 1.0);\n" +
            "  float u = 1.0 - tb;\n" +
            // the bevel ramp: 0 at the outer edge, 1 where the slab becomes flat
            "  float k = clamp(u / max(sqrt(max(1.0 - u * u, 0.0)), 0.25), 0.0, 1.2) / 1.2;\n" +
            "\n" +
            "  vec2 q = ctr + (p - ctr) / (sc * (1.0 + uLens));\n" +
            "  vec2 uv = q * uTexScale + uTexOff;\n" +
            "  vec2 disp = n * uRefract * k * uTexScale;\n" +
            "\n" +
            "  vec3 frosted = texture2D(uBlur, uv + disp).rgb;\n" +
            "  vec3 clear   = texture2D(uSharp, uv + disp).rgb;\n" +
            // the page stays visible through the slab, just softened; max() keeps the
            // lip fully sharp on top of that share
            "  vec3 col = mix(frosted, clear, max(uClarity, band));\n" +
            "\n" +
            "  if (uChroma > 0.0 || uHalo > 0.0) {\n" +
            "    float contrast = clamp(length(clear - texture2D(uSharp,\n" +
            "        uv + disp + vec2(1.5, 0.0) * uTexScale).rgb), 0.0, 1.0);\n" +
            "    float share = max(uClarity, band);\n" +
            "    vec2 dir = normalize((p - ctr) + vec2(1e-4));\n" +
            "    float spl = (uHalo * 0.9 * (0.30 + 0.70 * band)\n" +
            "               + uChroma * 30.0 * band) * (0.30 + contrast * 1.70);\n" +
            "    vec2 split = dir * spl * uTexScale;\n" +
            "    float hr = texture2D(uSharp, uv + disp + split).r;\n" +
            "    float hb = texture2D(uSharp, uv + disp - split).b;\n" +
            "    float hw = clamp(contrast * 1.4 * share * (uHalo + uChroma * 12.0), 0.0, 0.85);\n" +
            "    col.r = mix(col.r, hr, hw);\n" +
            "    col.b = mix(col.b, hb, hw);\n" +
            "  }\n" +
            "\n" +
            // colour kept alive: saturation instead of a white film, but only under the
            // frost; pushing it at the lip turns the page's colour into an outline
            "  float grey = dot(col, vec3(0.299, 0.587, 0.114));\n" +
            "  col = mix(vec3(grey), col, mix(uSat, 1.0, band));\n" +
            "  col = col * (1.0 - uTintA) + uTint * uTintA;\n" +
            "  col += uGrad * (1.0 - clamp((p.y - uShape.y) / uShape.z, 0.0, 1.0));\n" +
            "\n" +
            // the slab has thickness: light catches the top lip, the bottom goes dark
            "  float inr = clamp(1.0 + d / 7.0, 0.0, 1.0);\n" +
            "  float inner = inr * inr;\n" +
            "  col += inner * clamp(-n.y, 0.0, 1.0) * 0.15;\n" +
            "  col -= inner * clamp(n.y, 0.0, 1.0) * 0.11;\n" +
            "\n" +
            "  vec2 L = uLight;\n" +
            "  float l2 = dot(L, L);\n" +
            "  L = l2 > 1e-4 ? L * inversesqrt(l2) : vec2(0.0, -1.0);\n" +
            "  float sp = max(dot(n, L), 0.0);\n" +
            "  float sp3 = sp * sp * sp;\n" +
            "  float edge = clamp(1.0 + d / 2.5, 0.0, 1.0);\n" +
            // mixed towards white, not added: a scalar added to a saturated pixel only
            // makes a brighter version of its own colour, and on a green page that is a
            // green line round the panel
            "  float spec = clamp(edge * (0.10 + uRim * sp3), 0.0, 0.34);\n" +
            "  col = mix(col, vec3(1.0), spec);\n" +
            "\n" +
            // the shadow is a third distance call, and it is only ever visible where the
            // panel is not fully opaque: one branch there saves it across the whole
            // middle of the panel, which is most of its area
            "  float inside = smoothstep(0.7, -0.7, dcov);\n" +
            "  float shadow = 0.0;\n" +
            "  if (uShadow > 0.0 && dcov > -2.0) {\n" +
            "    float sd = sdBody(p + vec2(0.0, 6.0), uShape, uRadius, vec2(1.0, 1.0));\n" +
            "    shadow = exp(-max(sd, 0.0) / 16.0) * uShadow;\n" +
            "  }\n" +
            "\n" +
            "  float a = clamp(inside + shadow * (1.0 - inside), 0.0, 1.0);\n" +
            // premultiplied once: rgb already carries `inside`, and a second multiply
            // would draw a dark hairline along the whole edge
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0) * inside, a);\n" +
            "}\n";

    private GlassShaders() { }
}
