package com.stradaos.launcher

/** Aussehen der 3D-Navigation: Sonnenuntergang und Neon, auf Wunsch als Nacht. OpenGL ES 2.0. */
internal object DriveShaders {
    /** Farben (r, g, b) in dieser Reihenfolge: Himmel oben, Mitte, Horizont, Sonne, Boden, Asphalt, Neon groß, Neon klein, Fahrweg, Wasser, Wald. */
    val NAMES = arrayOf("cTop", "cMid", "cLow", "cSun", "cGround", "cRoad", "cNeonA", "cNeonB", "cPath", "cWater", "cPark")
    val DUSK = floatArrayOf(.20f, .13f, .42f, .84f, .27f, .56f, 1f, .60f, .40f, 1f, .90f, .62f, .235f, .125f, .30f, .115f, .085f, .185f,
        1f, .36f, .66f, .60f, .36f, .86f, .36f, .95f, 1f, .20f, .40f, .62f, .13f, .20f, .32f)
    val NIGHT = floatArrayOf(.025f, .02f, .10f, .17f, .06f, .33f, .62f, .16f, .50f, .98f, .48f, .62f, .065f, .040f, .125f, .055f, .045f, .105f,
        1f, .24f, .62f, .40f, .26f, .82f, .30f, .92f, 1f, .06f, .16f, .34f, .04f, .09f, .15f)

    private const val HEAD = "precision mediump float;\n#ifdef GL_FRAGMENT_PRECISION_HIGH\n#define HP highp\n#else\n#define HP mediump\n#endif\n" +
        "uniform vec3 cTop, cMid, cLow, cSun, cGround, cRoad, cNeonA, cNeonB, cPath, cWater, cPark;\nuniform HP float uTime; uniform float uFar, uTop;\n"

    /** Himmel: ein Viereck über das ganze Bild; sHor = Höhe des Horizonts, sYaw = Fahrtrichtung. */
    const val SKY_V = "attribute vec4 aPos; varying vec2 p; uniform vec2 uAsp; void main(){ p = aPos.xy * uAsp; gl_Position = vec4(aPos.xy, 0.999, 1.0); }"
    val SKY_F = HEAD + """
varying vec2 p; uniform float uHor, uYaw, uNight;
float hs(float n){ return fract(sin(n * 12.9898) * 43758.5453); }
void main(){
  float h = p.y - uHor;
  vec3 c = mix(cLow, cMid, smoothstep(0.0, 0.34, h));
  c = mix(c, cTop, smoothstep(0.22, 0.95, h));
  vec2 s = p - vec2(uYaw, uHor + 0.115);
  float d = length(s);
  float r = 0.21;
  float cut = s.y < 0.02 ? step(0.30 + s.y * 1.2, fract(s.y * 22.0 + 0.1)) : 1.0;   // Streifen in der unteren Hälfte
  c += cSun * 0.42 * exp(-d * 3.2);
  c = mix(c, mix(cNeonA, cSun, smoothstep(-0.18, 0.16, s.y)), smoothstep(r, r - 0.006, d) * cut);
  // Wolkenbänder
  float b = sin(p.x * 2.3 + h * 21.0) * 0.5 + sin(p.x * 5.1 - h * 33.0 + 1.7) * 0.5;
  c = mix(c, mix(cLow, cSun, 0.35), 0.20 * smoothstep(0.35, 0.95, b) * smoothstep(0.05, 0.2, h) * smoothstep(0.75, 0.3, h));
  // Sterne
  vec2 g = floor(p * 70.0); float st = hs(g.x + g.y * 57.0);
  c += uNight * step(0.992, st) * smoothstep(0.25, 0.8, h) * (0.5 + 0.5 * hs(g.x * 3.1));
  // ferne Hügelkette
  float a = p.x * 0.9 + uYaw * 2.0;
  float hill = 0.030 + 0.020 * sin(a * 3.1) + 0.012 * sin(a * 7.7 + 1.0) + 0.006 * sin(a * 17.0);
  c = mix(c, mix(cMid, cTop, 0.55) * 0.8, smoothstep(hill, hill - 0.004, h));
  c = mix(c, cLow, 0.35 * smoothstep(0.03, 0.0, abs(h)));
  gl_FragColor = vec4(c, 1.0);
}"""

    /** Alles in der Welt: uMvp aus Metern um das Auto, uOff = Verschiebung des Feldes. */
    const val V = "attribute vec3 aPos; attribute vec3 aUvk; uniform mat4 uMvp; uniform vec3 uOff; uniform vec3 uEye; uniform float uRot; uniform vec2 uBound;\n" +
        "varying highp vec3 q; varying float dist; varying vec2 w;\n" +
        "void main(){ float c = cos(uRot), s = sin(uRot); vec3 a = vec3(aPos.x * c - aPos.z * s, aPos.y, aPos.x * s + aPos.z * c) + uOff;\n" +
        "  q = aUvk; w = a.xz; dist = length(a - uEye); gl_Position = uMvp * vec4(a, 1.0); gl_Position.z -= uBound.x * gl_Position.w; }"

    private const val FRAG = "varying HP vec3 q; varying float dist; varying vec2 w;\n" +
        "float fogAt(float d){ return smoothstep(uFar * 0.30, uFar * 0.98, d); }\nfloat fog(){ return fogAt(dist); }\n"

    /** Boden, Wasser, Wald: uKind 0/1/2. */
    val FLAT_F = HEAD + FRAG + """uniform float uKind; uniform vec2 uEyeXz;
void main(){
  float dist = length((w - uEyeXz) / 64.0) * 64.0;   // das Bodenviereck ist riesig: Abstand je Bildpunkt
  vec3 c = cGround;
  if (uKind > 1.5) c = cPark;
  else if (uKind > 0.5) { float r = sin(w.y * 0.9 + sin(w.x * 0.13) * 2.0 + uTime * 1.3); c = mix(cWater, cLow, 0.22 + 0.16 * smoothstep(0.6, 1.0, r)); }
  float f = fogAt(dist);
  c = mix(c, mix(c, cLow, 0.30), smoothstep(0.0, uFar * 0.5, dist) * (1.0 - uTop));
  gl_FragColor = vec4(mix(c, cLow, f), 1.0);
}"""

    /** Neonkante mit Schein (GLOW) */
    val GLOW_F = HEAD + FRAG + """
void main(){
  float a = 1.0 - abs(q.y); a = a * a;
  vec3 c = q.z < 1.5 ? cNeonA : q.z < 2.5 ? mix(cNeonA, cLow, 0.55) : cNeonB;
  float k = q.z < 2.5 ? 0.62 : 0.34;
  gl_FragColor = vec4(c, a * k * (1.0 - fog()));
}"""
    val EDGE_F = HEAD + FRAG + """
void main(){
  vec3 c = q.z < 1.5 ? cNeonA : q.z < 2.5 ? mix(cNeonA, cLow, 0.55) : mix(cNeonB, cRoad, q.z > 3.5 ? 0.55 : 0.18);
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    /** Asphalt wie nach dem Regen: je flacher der Blick, desto mehr Himmel spiegelt sich. */
    val FILL_F = HEAD + FRAG + """
void main(){
  float s = smoothstep(12.0, 210.0, dist) * (1.0 - uTop);
  vec3 c = mix(cRoad * (q.z > 2.5 ? 1.25 : 1.0), mix(cMid, cLow, s), 0.05 + 0.44 * s);
  c += cSun * 0.10 * exp(-abs(q.y) * 2.5) * s;
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    val MARK_F = HEAD + FRAG + """
void main(){
  vec3 c = q.z > 0.5 ? vec3(1.0, 0.80, 0.36) : vec3(0.93, 0.90, 1.0);
  gl_FragColor = vec4(c, 0.88 * smoothstep(uFar * 0.42, uFar * 0.10, dist));
}"""
    /** Fahrweg: leuchtendes Band mit laufenden Pfeilen. */
    val PATH_F = HEAD + FRAG + """uniform float uWide;
void main(){
  float e = abs(q.y);
  float ch = fract((q.x + e * 2.6) / 9.0 - uTime * 0.55);
  float arrow = smoothstep(0.0, 0.10, ch) * smoothstep(0.42, 0.30, ch) * smoothstep(150.0, 40.0, dist);
  vec3 c = mix(cPath * 0.80, cPath, smoothstep(0.55, 0.95, e));
  c = mix(c, vec3(1.0), 0.62 * arrow + 0.30 * smoothstep(0.86, 0.97, e));
  float a = 0.80 + 0.2 * smoothstep(0.75, 0.95, e);
  if (uWide > 0.5) { c = cPath; a = 0.42 * (1.0 - e) * (1.0 - e); }
  gl_FragColor = vec4(c, a * (1.0 - fog() * 0.8));
}"""
    val HOUSE_F = HEAD + FRAG + """
float hs(vec2 n){ n = mod(n, 89.0); return fract(sin(mod(dot(n, vec2(12.9898, 4.1414)), 6.2832)) * 437.585); }   // kleine Zahlen: große rechnen viele Grafikchips falsch
float bx(float v, float a, float b, float s){ return smoothstep(a - s, a + s, v) * smoothstep(b + s, b - s, v); }
void main(){
  float t = floor(q.z), l = clamp(fract(q.z) / 0.9, 0.0, 1.0), day = smoothstep(0.02, 0.24, cGround.r);
  vec3 amb = mix(vec3(0.13, 0.11, 0.25), vec3(0.47, 0.37, 0.62), day), sun = mix(vec3(0.30, 0.22, 0.42), vec3(1.12, 0.80, 0.62), day);
  vec3 light = mix(amb, sun, l * l * (1.6 - 0.6 * l));
  float near = smoothstep(190.0, 50.0, dist), s = 0.006 + dist * 0.00035;
  vec3 c;
  if (q.y > 59.0) {
    c = q.y < 60.5 ? vec3(0.86, 0.82, 0.80) : q.y < 61.2 ? vec3(0.27, 0.25, 0.33) : q.y < 61.8 ? vec3(0.90, 0.84, 0.76) : q.y < 62.5 ? vec3(0.42, 0.27, 0.20) : q.y < 63.5 ? vec3(1.0, 0.86, 0.60) : vec3(0.18, 0.56, 0.62);
    if (q.y < 62.9 || q.y > 63.5) c *= light;
  } else if (q.y < -0.5) {
    // Ziegelreihen; Flachdach (t = 3) mit Kies
    c = t < 0.5 ? vec3(0.50, 0.36, 0.34) : t < 1.5 ? vec3(0.36, 0.34, 0.43) : t < 2.5 ? vec3(0.56, 0.44, 0.36) : vec3(0.52, 0.49, 0.56);
    if (t < 2.5) {
      float r = (-q.y - 1.0) / 0.42, row = floor(r);
      float tile = 0.80 + 0.20 * smoothstep(0.0, 0.55, fract(r)) - 0.12 * step(0.90, fract(q.x / 0.34 + mod(row, 2.0) * 0.5)) + 0.10 * (hs(vec2(row, floor(q.x / 0.34))) - 0.5);
      c *= mix(0.92, tile, smoothstep(85.0, 20.0, dist));
    }
    c *= light * 1.08;
  } else {
    c = t < 0.5 ? vec3(0.95, 0.88, 0.76) : t < 1.5 ? vec3(0.93, 0.92, 0.92) : t < 2.5 ? vec3(0.91, 0.75, 0.52) : t < 3.5 ? vec3(0.90, 0.76, 0.74) : t < 4.5 ? vec3(0.68, 0.76, 0.82) : vec3(0.76, 0.69, 0.64);
    float shop = step(8.0, mod(q.x, 16.0)) * step(q.y, 0.999);
    vec2 g = vec2(q.x, q.y), i = floor(g), f = fract(g);
    float nz = hs(floor(g * vec2(9.0, 14.0))) - 0.5;
    c *= (1.0 + 0.035 * nz * near) * light;
    c *= 0.80 + 0.20 * smoothstep(0.0, 0.30, q.y);                                 // dunkler am Boden
    c = mix(c, vec3(0.45, 0.42, 0.48) * light, step(q.y, 0.13));                      // Sockel
    c = mix(c, c * 1.10, step(0.955, f.y) * step(0.9, q.y) * near);                   // Gesims
    // Fenster: Rahmen, Sprosse, Bank, Glas mit Himmel oder Licht dahinter
    float a0 = mix(0.27, 0.06, shop), a1 = mix(0.73, 0.94, shop), b0 = mix(0.30, 0.10, shop), b1 = 0.80;
    float o = bx(f.x, a0, a1, s) * bx(f.y, b0, b1, s);
    float gl = bx(f.x, a0 + 0.035, a1 - 0.035, s) * bx(f.y, b0 + 0.035, b1 - 0.035, s) * (1.0 - bx(f.x, 0.485, 0.515, s) * (1.0 - shop)) * (1.0 - bx(f.y, 0.62, 0.64, s) * (1.0 - shop));
    float sh = step(0.5, hs(vec2(t, floor(q.x / 16.0)))) * (1.0 - shop) * (bx(f.x, 0.12, 0.255, s) + bx(f.x, 0.745, 0.88, s)) * bx(f.y, b0, b1, s);
    vec3 lad = (hs(vec2(floor(q.x / 16.0), 3.0)) > 0.5 ? vec3(0.22, 0.40, 0.46) : vec3(0.42, 0.34, 0.52)) * (0.86 + 0.14 * step(0.4, fract(f.y * 22.0))) * light;
    float h1 = hs(i + t * 7.0), on = step(mix(0.52, 0.80, day), h1) + shop * step(0.25, h1);
    vec3 sky = mix(mix(cTop, cMid, 0.35) * 0.55, mix(cMid, cLow, 0.6) * 0.82, clamp(f.y * 0.9 + 0.25 * f.x - 0.25, 0.0, 1.0) * (0.35 + 0.55 * l));
    vec3 room = mix(vec3(1.0, 0.74, 0.40), vec3(1.0, 0.90, 0.68), f.y) * (0.72 + 0.28 * hs(i * 2.3)) * (1.0 - 0.25 * step(f.y, 0.46) * step(0.5, hs(i + 9.0)));
    vec3 far = c; float w = smoothstep(260.0, 90.0, dist);
    c = mix(c, lad, clamp(sh, 0.0, 1.0) * w);
    c = mix(c, vec3(0.93, 0.91, 0.92) * light, o * w);
    c = mix(c, mix(sky, room, clamp(on, 0.0, 1.0) * 0.92), gl * w);
    c = mix(c, vec3(0.97, 0.94, 0.92) * light * 1.05, bx(f.x, a0 - 0.04, a1 + 0.04, s) * bx(f.y, b0 - 0.045, b0 - 0.005, s) * w * (1.0 - shop));
    c *= 1.0 - 0.20 * bx(f.x, a0, a1, s) * bx(f.y, b1 - 0.07, b1, s) * w;             // Schatten im Sturz
  }
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    /** Schatten unter Häusern und Lichtkreis der Straßenlampen. */
    val SHADE_F = HEAD + FRAG + """
void main(){
  float n = 1.0 - smoothstep(0.02, 0.24, cGround.r);
  float a = q.z < 0.5 ? smoothstep(1.0, 0.62, abs(q.x)) * smoothstep(1.0, 0.62, abs(q.y)) * 0.46 : pow(max(0.0, 1.0 - length(q.xy)), 1.5) * mix(0.30, 0.55, n);
  gl_FragColor = vec4(q.z < 0.5 ? vec3(0.05, 0.02, 0.10) : vec3(1.0, 0.78, 0.48), a * (1.0 - fog()));
}"""
    /** Gehsteig aus Platten. */
    val WALK_F = HEAD + FRAG + """
void main(){
  vec3 c = mix(cGround * 1.55 + 0.05, mix(cMid, cLow, 0.5), 0.14);
  float g = max(step(0.93, fract(q.x / 1.2)), step(0.94, fract(abs(q.y) * 5.2)));
  c *= 1.0 - 0.16 * g * smoothstep(70.0, 15.0, dist);
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    /** Kreisfahrbahn: Pfeile laufen in Fahrtrichtung um die Insel. */
    val RING_F = HEAD + FRAG + """
void main(){
  float s = smoothstep(12.0, 210.0, dist) * (1.0 - uTop);
  vec3 c = mix(cRoad * 1.15, mix(cMid, cLow, s), 0.05 + 0.44 * s);
  float e = abs(q.y), f = fract((q.x + e * 2.2) / 9.0 - uTime * 0.34);
  float ar = smoothstep(0.02, 0.07, f) * smoothstep(0.30, 0.25, f) * step(e, 0.62);
  c = mix(c, vec3(1.0, 0.86, 0.52), ar * 0.85);
  c = mix(c, vec3(0.95, 0.92, 1.0), step(0.90, e) * step(e, 0.95) * 0.8);
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    /** Insel: Bordstein, Leuchtkante, Rasen. */
    val ISLE_F = HEAD + FRAG + """
void main(){
  vec3 c = q.z < 0.5 ? vec3(0.62, 0.56, 0.70) * (0.5 + 0.4 * q.y) : q.z < 1.5 ? mix(vec3(1.0, 0.80, 0.36), vec3(1.0, 0.93, 0.70), 0.5 + 0.5 * sin(uTime * 3.0)) : mix(vec3(0.13, 0.36, 0.34), vec3(0.30, 0.56, 0.42), q.y) * (cGround.r < 0.1 ? 0.55 : 1.0);
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    /** Spurpfeile und Spurflächen. k: 0 falsche Spur, 1 richtige Spur, 2 Pfeil auf dem Fahrweg, 3 Fläche der richtigen Spur. */
    val LIVE_F = HEAD + FRAG + """
void main(){
  float wave = 0.5 + 0.5 * sin(q.x * 0.16 - uTime * 6.0);
  vec4 c = q.z < 0.5 ? vec4(0.80, 0.76, 0.90, 0.62) : q.z < 1.5 ? vec4(mix(cPath, vec3(1.0), 0.45 + 0.55 * wave), 1.0) : q.z < 2.5 ? vec4(mix(vec3(0.07, 0.03, 0.20), vec3(0.16, 0.08, 0.42), wave), 1.0) : vec4(cPath, 0.14 + 0.20 * wave);
  gl_FragColor = vec4(c.rgb, c.a * (1.0 - fog()));
}"""
    /** Leuchttafel mit Richtungspfeilen, die nacheinander aufleuchten. u = Nummer, v: −1 Tafel, sonst 0…1 im Pfeil. */
    val SIGN_F = HEAD + FRAG + """uniform float uShow;
void main(){
  if (q.y < -0.5) {
    vec2 e = vec2(q.x, q.z); float b = max(smoothstep(0.90, 0.96, abs(e.x)), smoothstep(0.84, 0.92, abs(e.y)));
    gl_FragColor = vec4(mix(vec3(0.07, 0.03, 0.17), vec3(1.0, 0.72, 0.28), b), (0.80 + 0.2 * b) * uShow);
  } else {
    float t = fract(uTime * 0.95 - q.x * 0.20), on = smoothstep(0.0, 0.08, t) * smoothstep(0.62, 0.30, t);
    gl_FragColor = vec4(mix(vec3(0.62, 0.38, 0.10), vec3(1.0, 0.90, 0.55), on), uShow);
  }
}"""
    val PLANT_F = HEAD + FRAG + """
void main(){
  float l = fract(q.z);
  vec3 c = q.z < 1.0 ? mix(cTop, cNeonA, 0.25 * l) * 0.7 : q.z < 2.0 ? mix(vec3(0.05, 0.16, 0.24), vec3(0.16, 0.55, 0.52), l * 0.9) : mix(cPark * 0.75, mix(vec3(0.12, 0.42, 0.44), cLow, 0.22), l);
  if (cGround.r < 0.1) c *= 0.55;
  c = mix(c, cLow, 0.10 * q.y);
  gl_FragColor = vec4(mix(c, cLow, fog()), 1.0);
}"""
    val CAR_F = HEAD + FRAG + """uniform float uBrake;
void main(){
  float m = floor(q.x + 0.5), k = q.z;
  vec3 c;
  if (m < 0.5) c = mix(vec3(0.030, 0.028, 0.045), vec3(0.42, 0.35, 0.52) * (0.35 + 1.3 * cGround.b), k * k * 0.62) + 0.03 * cNeonB;
  else if (m < 1.5) c = mix(vec3(0.02, 0.02, 0.05), mix(cTop, vec3(0.62, 0.52, 0.78), 0.6), 0.10 + 0.55 * k);
  else if (m < 2.5) c = mix(vec3(0.85, 0.10, 0.16), vec3(1.0, 0.52, 0.42), uBrake);
  else if (m < 3.5) c = vec3(1.0, 0.97, 0.90);
  else if (m < 4.5) c = vec3(0.025, 0.022, 0.035) + 0.05 * k;
  else c = vec3(0.62, 0.62, 0.70) * (0.5 + 0.5 * k);
  gl_FragColor = vec4(c, 1.0);
}"""
    /** Weicher Fleck: Schatten, Lichtschein unter dem Auto, Lichtsäule am Ziel. uTint.a = Stärke. */
    val SPOT_F = HEAD + FRAG + """uniform vec4 uTint; uniform float uBeam;
void main(){
  float a = uBeam > 0.5 ? pow(1.0 - q.y, 1.6) * (0.75 + 0.25 * sin(q.y * 26.0 - uTime * 4.0)) : smoothstep(1.0, 0.0, length(q.xy));
  gl_FragColor = vec4(uTint.rgb, uTint.a * a);
}"""
}
