package com.zerkinl.glass;

/**
 * The three GLSL ES programs the glass is made of.
 *
 * <p>Nothing here is version-gated: OpenGL ES 2.0 is on every device this module
 * supports, and the platform compiles these strings on the phone itself.
 */
final class GlassShaders {

    /** pairs of taps in the blur, standing {@link #TAP} texels apart */
    static final int PAIRS = 8;
    static final int TAP = 2;

    static final String VERTEX =
            "attribute vec2 aPos;\n" +
            "varying vec2 vUV;\n" +
            "void main(){ vUV = aPos; gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }\n";

    /** the copy at half size: a small, soft picture is the start of a big blur */
    static final String DOWN =
            "precision highp float;\n" +
            "varying vec2 vUV;\n" +
            "uniform sampler2D uSrc;\n" +
            "void main(){ gl_FragColor = vec4(texture2D(uSrc, vUV).rgb, 1.0); }\n";

    /**
     * One pass of a Gaussian, horizontal or vertical, at half the size of the copy.
     *
     * <p>The taps stand two texels apart, so the kernel is sampled densely enough to
     * read as frost. The textbook five-tap kernel puts its outer taps at 2.3 and 5.4
     * sigma with far too much weight out there, and at the radii a panel wants that
     * does not read as frost: it reads as five offset copies of the page, a ghost
     * grid. Half size is what makes a dense kernel cheap.
     */
    static final String BLUR = blur();

    private static String blur() {
        StringBuilder b = new StringBuilder();
        b.append("precision highp float;\n")
                .append("varying vec2 vUV;\n")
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
            "precision highp float;\n" +
            "uniform vec2  uPanel;\n" +
            "uniform vec4  uShape;\n" +
            "uniform float uRadius;\n" +
            "uniform float uLip;\n" +
            "uniform float uBevel;\n" +
            "uniform float uRefract;\n" +
            "uniform float uLens;\n" +
            "uniform float uChroma;\n" +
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
            "void main(){\n" +
            // p is in view pixels, y downwards, the same way the picture is stored
            "  vec2 p = vec2(gl_FragCoord.x, uPanel.y - gl_FragCoord.y);\n" +
            "  float d = sdRound(p, uShape, uRadius);\n" +
            "\n" +
            "  vec2 grad = vec2(\n" +
            "      d - sdRound(p + vec2(1.0, 0.0), uShape, uRadius),\n" +
            "      d - sdRound(p + vec2(0.0, 1.0), uShape, uRadius));\n" +
            "  vec2 n = normalize(grad + vec2(1e-5, 1e-5));\n" +
            "\n" +
            // how far inside the panel a pixel is, 0 at the edge, 1 past the lip
            "  float t = clamp(-d / uLip, 0.0, 1.0);\n" +
            "  float band = pow(1.0 - t, 2.6);\n" +
            "  float tb = clamp(-d / uBevel, 0.0, 1.0);\n" +
            "  float u = 1.0 - tb;\n" +
            // the bevel ramp: 0 at the outer edge, 1 where the slab becomes flat
            "  float k = clamp(u / max(sqrt(max(1.0 - u * u, 0.0)), 0.25), 0.0, 1.2) / 1.2;\n" +
            "\n" +
            "  vec2 ctr = uShape.xy + uShape.zw * 0.5;\n" +
            "  vec2 q = ctr + (p - ctr) / (1.0 + uLens);\n" +
            "  vec2 uv = q * uTexScale + uTexOff;\n" +
            "  vec2 disp = n * uRefract * k * uTexScale;\n" +
            "\n" +
            "  vec3 frosted = texture2D(uBlur, uv + disp).rgb;\n" +
            "  vec3 clear   = texture2D(uSharp, uv + disp).rgb;\n" +
            // the page stays visible through the slab, just softened; max() keeps the
            // lip fully sharp on top of that share
            "  vec3 col = mix(frosted, clear, max(uClarity, band));\n" +
            "\n" +
            "  if (uChroma > 0.0) {\n" +
            "    float cr = texture2D(uSharp, uv + disp * (1.0 + uChroma)).r;\n" +
            "    float cb = texture2D(uSharp, uv + disp * (1.0 - uChroma)).b;\n" +
            "    float cw = max(uClarity, band) * 0.6;\n" +
            "    col.r = mix(col.r, cr, cw);\n" +
            "    col.b = mix(col.b, cb, cw);\n" +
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
            "  float inner = pow(clamp(1.0 + d / 7.0, 0.0, 1.0), 2.0);\n" +
            "  col += inner * clamp(-n.y, 0.0, 1.0) * 0.15;\n" +
            "  col -= inner * clamp(n.y, 0.0, 1.0) * 0.11;\n" +
            "\n" +
            "  vec2 L = uLight;\n" +
            "  float l2 = dot(L, L);\n" +
            "  L = l2 > 1e-4 ? L * inversesqrt(l2) : vec2(0.0, -1.0);\n" +
            "  float sp = max(dot(n, L), 0.0);\n" +
            "  float edge = clamp(1.0 + d / 2.5, 0.0, 1.0);\n" +
            // mixed towards white, not added: a scalar added to a saturated pixel only
            // makes a brighter version of its own colour, and on a green page that is a
            // green line round the panel
            "  float spec = clamp(edge * (0.10 + uRim * pow(sp, 3.0)), 0.0, 0.34);\n" +
            "  col = mix(col, vec3(1.0), spec);\n" +
            "\n" +
            "  float inside = smoothstep(0.7, -0.7, d);\n" +
            "  float sd = sdRound(p + vec2(0.0, 6.0), uShape, uRadius);\n" +
            "  float shadow = exp(-max(sd, 0.0) / 16.0) * uShadow;\n" +
            "\n" +
            "  float a = clamp(inside + shadow * (1.0 - inside), 0.0, 1.0);\n" +
            // premultiplied once: rgb already carries `inside`, and a second multiply
            // would draw a dark hairline along the whole edge
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0) * inside, a);\n" +
            "}\n";

    private GlassShaders() { }
}
