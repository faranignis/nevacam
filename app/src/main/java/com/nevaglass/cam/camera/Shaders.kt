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
precision mediump float;
uniform samplerExternalOES uTex;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv); }
"""

    const val BLUR = """
precision mediump float;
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
precision mediump float;
uniform samplerExternalOES uTex;
uniform sampler2D uBlur;
uniform sampler2D uMask;
uniform vec2 uCenter;
uniform vec2 uRadius;
uniform float uPower;
uniform float uInvert;
uniform float uUseMask;
varying vec2 vUv;
varying vec2 vSmall;
void main() {
  vec2 p = vec2(vSmall.x, 1.0 - vSmall.y);
  float d = length((p - uCenter) / uRadius);
  float ellipse = 1.0 - smoothstep(0.75, 1.35, d);
  float person = smoothstep(0.25, 0.75, texture2D(uMask, p).r);
  float background = (1.0 - person) * (1.0 - smoothstep(1.0, 2.2, d));
  float subject = mix(person, background, uInvert);
  float sharp = mix(ellipse, subject, uUseMask);
  float amount = (1.0 - sharp) * smoothstep(0.0, 0.12, uPower);
  vec3 a = texture2D(uTex, vUv).rgb;
  vec3 b = texture2D(uBlur, vSmall).rgb;
  gl_FragColor = vec4(mix(a, b, amount), 1.0);
}
"""
}
