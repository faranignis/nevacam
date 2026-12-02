package com.nevaglass.cam.camera

/** Sumber GLSL ES 1.00 untuk efek bokeh. */
object Shaders {
    const val VERTEX = """
attribute vec2 aPos;
attribute vec2 aUv;
uniform mat4 uTexMatrix;
varying vec2 vUv;
void main() {
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
}
"""

    const val VERTEX_PLAIN = """
attribute vec2 aPos;
attribute vec2 aUv;
varying vec2 vUv;
void main() {
  gl_Position = vec4(aPos, 0.0, 1.0);
  vUv = aUv;
}
"""

    const val DOWN = """
#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform samplerExternalOES uTex;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv); }
"""

    const val BLUR = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTex;
uniform vec2 uStep;
varying vec2 vUv;
void main() {
  vec3 c = texture2D(uTex, vUv).rgb * 0.227027;
  c += (texture2D(uTex, vUv + uStep * 1.384615).rgb + texture2D(uTex, vUv - uStep * 1.384615).rgb) * 0.316216;
  c += (texture2D(uTex, vUv + uStep * 3.230769).rgb + texture2D(uTex, vUv - uStep * 3.230769).rgb) * 0.070270;
  gl_FragColor = vec4(c, 1.0);
}
"""

    /** Bagian bersama: seberapa tajam suatu titik (1 = subjek). */
    private const val SHARPNESS = """
uniform sampler2D uMask;
uniform vec2 uCenter;
uniform vec2 uRadius;
uniform float uInvert;
uniform float uUseMask;
float sharpness(vec2 p) {
  float d = length((p - uCenter) / uRadius);
  float ellipse = 1.0 - smoothstep(0.75, 1.35, d);
  float person = smoothstep(0.3, 0.7, texture2D(uMask, p).r);
  float background = (1.0 - person) * (1.0 - smoothstep(1.0, 2.2, d));
  return mix(ellipse, mix(person, background, uInvert), uUseMask);
}
"""

    /** Blur cakram: bulatan cahaya seperti lensa, tanpa warna subjek merembes ke latar. */
    const val DISK = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTex;
uniform vec2 uStep;
varying vec2 vUv;
""" + SHARPNESS + """
void main() {
  vec3 sum = vec3(0.0);
  float total = 0.0;
  for (int i = 0; i < 40; i++) {
    float r = sqrt((float(i) + 0.5) / 40.0);
    float a = float(i) * 2.39996;
    vec2 uv = vUv + vec2(cos(a), sin(a)) * r * uStep;
    vec3 c = texture2D(uTex, uv).rgb;
    float peak = max(c.r, max(c.g, c.b));
    float p2 = peak * peak;
    float k = (1.02 - sharpness(vec2(uv.x, 1.0 - uv.y))) * (1.0 + 5.0 * p2 * p2 * p2);
    sum += c * c * k;
    total += k;
  }
  gl_FragColor = vec4(sqrt(sum / total), 1.0);
}
"""

    const val VERTEX_COMPOSE = """
attribute vec2 aPos;
attribute vec2 aUv;
uniform mat4 uTexMatrix;
uniform mat4 uInverse;
varying vec2 vUv;
varying vec2 vSmall;
void main() {
  gl_Position = vec4(aPos, 0.0, 1.0);
  vec4 t = uTexMatrix * vec4(aUv, 0.0, 1.0);
  vUv = t.xy;
  vSmall = (uInverse * vec4(t.xy, 0.0, 1.0)).xy;
}
"""

    const val COMPOSE = """
#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform samplerExternalOES uTex;
uniform sampler2D uBlur;
uniform float uPower;
uniform float uGain;
varying vec2 vUv;
varying vec2 vSmall;
""" + SHARPNESS + """
void main() {
  float sharp = sharpness(vec2(vSmall.x, 1.0 - vSmall.y));
  float amount = (1.0 - sharp) * smoothstep(0.0, 0.12, uPower);
  vec3 a = texture2D(uTex, vUv).rgb;
  vec3 b = texture2D(uBlur, vSmall).rgb;
  gl_FragColor = vec4(min(mix(a, b, amount) * uGain, vec3(1.0)), 1.0);
}
"""
}
