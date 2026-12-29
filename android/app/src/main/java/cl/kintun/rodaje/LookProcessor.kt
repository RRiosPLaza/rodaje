package cl.kintun.rodaje

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.random.Random

/**
 * Takes the camera stream, applies the look on the GPU (3D LUT, halation, vignette, grain, letterbox)
 * and draws the result into every output CameraX gives it: the viewfinder and the video encoder.
 */
class LookProcessor : SurfaceProcessor, SurfaceTexture.OnFrameAvailableListener {
    class Params(val look: Look, val mix: Float, val grain: Float, val hal: Float, val vig: Float, val aspect: Float, val wb: FloatArray = floatArrayOf(1f, 1f, 1f))

    /** Degrees the picture in the buffer must turn to stand upright on screen (0, 90, 180 or 270). */
    @Volatile var relRot = 0

    @Volatile var params = Params(Looks.byId("kodak"), 1f, 0.22f, 0.28f, 0.3f, 2.39f)

    private val thread = HandlerThread("RodajeGL").apply { start() }
    private val handler = Handler(thread.looper)
    val executor = Executor { handler.post(it) }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var prog = 0
    private var hprog = 0
    private var bprog = 0
    private var oes = 0
    private var lut = 0
    private var lutId = ""
    private var frame = 0
    private var wx = 0f
    private var wy = 0f
    private var input: SurfaceTexture? = null
    private val outputs = LinkedHashMap<SurfaceOutput, EGLSurface>()
    private val halTargets = HashMap<Long, IntArray>()
    private val texM = FloatArray(16)
    private val outM = FloatArray(16)
    private val uni = HashMap<String, Int>()
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
        position(0)
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (!ensureGl()) { request.willNotProvideSurface(); return }
        current(pbuf)
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
        params(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        oes = tex[0]
        val st = SurfaceTexture(tex[0])
        st.setDefaultBufferSize(request.resolution.width, request.resolution.height)
        val surface = Surface(st)
        st.setOnFrameAvailableListener(this, handler)
        input = st
        request.provideSurface(surface, executor) {
            st.setOnFrameAvailableListener(null)
            st.release()
            surface.release()
            if (input === st) input = null
            if (display != EGL14.EGL_NO_DISPLAY) { current(pbuf); GLES30.glDeleteTextures(1, tex, 0) }
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        if (!ensureGl()) { surfaceOutput.close(); return }
        val surface = surfaceOutput.getSurface(executor) {
            outputs.remove(surfaceOutput)?.let { es ->
                current(pbuf)
                EGL14.eglDestroySurface(display, es)
            }
            surfaceOutput.close()
        }
        val es = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (es == null || es == EGL14.EGL_NO_SURFACE) { Log.e(TAG, "No window surface for targets ${surfaceOutput.targets}"); return }
        Log.i(TAG, "Output ${surfaceOutput.size} targets ${surfaceOutput.targets}")
        outputs[surfaceOutput] = es
    }

    override fun onFrameAvailable(st: SurfaceTexture) {
        if (display == EGL14.EGL_NO_DISPLAY || st !== input) return
        current(pbuf)
        try { st.updateTexImage() } catch (e: Exception) { return }
        st.getTransformMatrix(texM)
        val p = params
        ensureLut(p.look)
        frame++
        if (p.look.weave) {
            wx += ((Random.nextFloat() - 0.5f) * 0.003f - wx) * 0.3f
            wy += ((Random.nextFloat() - 0.5f) * 0.0045f - wy) * 0.3f
        } else { wx = 0f; wy = 0f }
        val ts = st.timestamp
        for ((out, es) in outputs) {
            if (!EGL14.eglMakeCurrent(display, es, es, context)) continue
            out.updateTransformMatrix(outM, texM)
            val size = out.size
            draw(size.width, size.height, p)
            EGLExt.eglPresentationTimeANDROID(display, es, ts)
            EGL14.eglSwapBuffers(display, es)
        }
    }

    fun release() {
        handler.post {
            for ((o, es) in outputs) { EGL14.eglDestroySurface(display, es); o.close() }
            outputs.clear()
            input?.release(); input = null
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (pbuf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuf)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
            display = EGL14.EGL_NO_DISPLAY
            thread.quitSafely()
        }
    }

    // ---------- GL ----------

    private fun current(s: EGLSurface) {
        if (s == EGL14.EGL_NO_SURFACE) EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, context)
        else EGL14.eglMakeCurrent(display, s, s, context)
    }

    private fun ensureGl(): Boolean {
        if (display != EGL14.EGL_NO_DISPLAY) return true
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            EGL14.eglInitialize(display, ver, 0, ver, 1)
            fun choose(pb: Boolean): EGLConfig? {
                val a = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL_RECORDABLE_ANDROID, 1,
                    EGL14.EGL_SURFACE_TYPE, if (pb) EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT else EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_NONE,
                )
                val c = arrayOfNulls<EGLConfig>(1)
                val n = IntArray(1)
                return if (EGL14.eglChooseConfig(display, a, 0, c, 0, 1, n, 0) && n[0] > 0) c[0] else null
            }
            config = choose(true) ?: choose(false)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            pbuf = try {
                EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0) ?: EGL14.EGL_NO_SURFACE
            } catch (e: Exception) { EGL14.EGL_NO_SURFACE }
            current(pbuf)
            prog = link(VS, FS)
            hprog = link(VS, FSH)
            bprog = link(VS, FSB)
            true
        } catch (e: Exception) {
            Log.e(TAG, "GL init failed", e)
            display = EGL14.EGL_NO_DISPLAY
            false
        }
    }

    private fun params(target: Int) {
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        if (target == GLES30.GL_TEXTURE_3D) GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun shader(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Shader: " + GLES30.glGetShaderInfoLog(s))
        return s
    }

    private fun link(vs: String, fs: String): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Link: " + GLES30.glGetProgramInfoLog(p))
        return p
    }

    private fun u(p: Int, n: String): Int = uni.getOrPut("$p:$n") { GLES30.glGetUniformLocation(p, n) }

    private fun ensureLut(l: Look) {
        if (l.id == lutId) return
        val n = 33
        val d = Looks.bake(l, n)
        val fb = ByteBuffer.allocateDirect(d.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(d).position(0)
        if (lut == 0) { val t = IntArray(1); GLES30.glGenTextures(1, t, 0); lut = t[0] }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lut)
        params(GLES30.GL_TEXTURE_3D)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA16F, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, fb)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        lutId = l.id
    }

    private fun halTarget(w: Int, h: Int, slot: Int = 0): IntArray = halTargets.getOrPut(w.toLong() * 100000L + h + slot * 10_000_000_000L) {
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0])
        params(GLES30.GL_TEXTURE_2D)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        val f = IntArray(1)
        GLES30.glGenFramebuffers(1, f, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, t[0], 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        intArrayOf(f[0], t[0])
    }

    private fun quadDraw() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        quad.position(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(0)
        quad.position(2)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quad)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Visible part of the frame for the chosen aspect, as half-extents in 0..1, in buffer axes. */
    private fun box(w: Int, h: Int, a: Float): FloatArray {
        val swap = relRot % 180 == 90 && w >= h
        val r = if (swap) h.toFloat() / w else w.toFloat() / h
        val ux: Float
        val uy: Float
        if (a >= r) { ux = 1f; uy = r / a } else { ux = a / r; uy = 1f }
        return if (swap) floatArrayOf(uy, ux) else floatArrayOf(ux, uy)
    }

    private fun draw(w: Int, h: Int, p: Params) {
        val glow = p.look.glow * p.mix
        if (p.hal > 0.001f || glow > 0.001f) {
            val hw = max(8, w / 4)
            val hh = max(8, h / 4)
            val t = halTarget(hw, hh)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, t[0])
            GLES30.glViewport(0, 0, hw, hh)
            GLES30.glUseProgram(hprog)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes)
            GLES30.glUniform1i(u(hprog, "uSrc"), 0)
            GLES30.glUniformMatrix4fv(u(hprog, "uTexM"), 1, false, outM, 0)
            GLES30.glUniform2f(u(hprog, "uRes"), w.toFloat(), h.toFloat())
            GLES30.glUniform3f(u(hprog, "uWb"), p.wb[0], p.wb[1], p.wb[2])
            GLES30.glUniform1f(u(hprog, "uKnee"), p.look.knee)
            GLES30.glUniform1f(u(hprog, "uRad"), if (glow > 0.001f) 1.6f else 1f)
            quadDraw()
            if (glow > 0.001f) {
                // Second pass: spread the bright areas into a wide, soft glow.
                val g = halTarget(hw, hh, 1)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, g[0])
                GLES30.glUseProgram(bprog)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[1])
                GLES30.glUniform1i(u(bprog, "uA"), 2)
                GLES30.glUniform1f(u(bprog, "uAsp"), h.toFloat() / w)
                GLES30.glUniform1f(u(bprog, "uR"), 0.06f)
                quadDraw()
                GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, g[1])
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[1])
        }
        val b = box(w, h, p.aspect)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(prog)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oes)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lut)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform1i(u(prog, "uSrc"), 0)
        GLES30.glUniform1i(u(prog, "uLut"), 1)
        GLES30.glUniform1i(u(prog, "uHalT"), 2)
        GLES30.glUniform1i(u(prog, "uGlowT"), 3)
        GLES30.glUniform1f(u(prog, "uGlow"), glow)
        GLES30.glUniformMatrix4fv(u(prog, "uTexM"), 1, false, outM, 0)
        GLES30.glUniform1f(u(prog, "uN"), 33f)
        GLES30.glUniform3f(u(prog, "uWb"), p.wb[0], p.wb[1], p.wb[2])
        GLES30.glUniform1f(u(prog, "uMix"), p.mix)
        GLES30.glUniform1f(u(prog, "uGrain"), p.grain)
        GLES30.glUniform1f(u(prog, "uHal"), p.hal)
        GLES30.glUniform1f(u(prog, "uVig"), p.vig)
        GLES30.glUniform2f(u(prog, "uBox"), b[0], b[1])
        GLES30.glUniform2f(u(prog, "uWeave"), wx, wy)
        GLES30.glUniform1ui(u(prog, "uFrame"), frame)
        quadDraw()
    }

    companion object {
        private const val TAG = "Rodaje"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val VS = """#version 300 es
layout(location=0) in vec4 aPos;
layout(location=1) in vec4 aTex;
uniform mat4 uTexM;
out vec2 vTex;
out vec2 vUv;
void main(){ gl_Position=aPos; vTex=(uTexM*vec4(aTex.xy,0.,1.)).xy; vUv=aTex.xy; }
"""

        private const val FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
precision highp sampler3D;
in vec2 vTex;
in vec2 vUv;
out vec4 o;
uniform samplerExternalOES uSrc;
uniform sampler3D uLut;
uniform sampler2D uHalT;
uniform sampler2D uGlowT;
uniform float uN, uMix, uGrain, uHal, uVig, uGlow;
uniform vec2 uBox, uWeave;
uniform vec3 uWb;
uniform uint uFrame;
float hf(uvec3 v){ v=v*1664525u+1013904223u; v.x+=v.y*v.z; v.y+=v.z*v.x; v.z+=v.x*v.y; v^=v>>16u; v.x+=v.y*v.z; v.y+=v.z*v.x; v.z+=v.x*v.y; return float(v.x)*(1./4294967295.); }
void main(){
  vec2 d=abs(vUv-.5)*2.;
  if(d.x>uBox.x||d.y>uBox.y){ o=vec4(0.,0.,0.,1.); return; }
  vec3 c=min(texture(uSrc,vTex+uWeave).rgb*uWb,vec3(1.));
  c=mix(c,texture(uLut,c*((uN-1.)/uN)+.5/uN).rgb,uMix);
  if(uHal>.001) c+=texture(uHalT,vUv).rgb*vec3(1.,.42,.22)*uHal*1.8;
  if(uGlow>.001){ vec3 g=clamp(texture(uGlowT,vUv).rgb*vec3(1.,.93,.82)*uGlow*2.,0.,1.); c=1.-(1.-clamp(c,0.,1.))*(1.-g); }
  float dv=length((vUv-.5)/uBox*1.4142);
  c*=mix(1.,1.-smoothstep(.3,1.3,dv),uVig);
  if(uGrain>.001){
    uvec2 q=uvec2(gl_FragCoord.xy);
    float n=(hf(uvec3(q,uFrame))-.5)*.6+(hf(uvec3(q/2u,uFrame+7u))-.5)*.8;
    float l=clamp(dot(c,vec3(.2126,.7152,.0722)),0.,1.);
    c+=n*uGrain*.16*(.25+3.*l*(1.-l));
  }
  o=vec4(clamp(c,0.,1.),1.);
}
"""

        private const val FSH = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vTex;
in vec2 vUv;
out vec4 o;
uniform samplerExternalOES uSrc;
uniform mat4 uTexM;
uniform vec2 uRes;
uniform vec3 uWb;
uniform float uKnee, uRad;
void main(){
  vec3 h=vec3(0.);
  for(int i=0;i<12;i++){
    float a=float(i)*1.0472+(i>5?.5236:0.);
    float r=(i>5?.03:.013)*uRad;
    vec2 p=vUv+vec2(cos(a)*uRes.y/uRes.x,sin(a))*r;
    vec2 t=(uTexM*vec4(p,0.,1.)).xy;
    vec3 s=min(texture(uSrc,t).rgb*uWb,vec3(1.));
    h+=s*smoothstep(uKnee,1.,dot(s,vec3(.2126,.7152,.0722)));
  }
  o=vec4(h*(1./12.),1.);
}
"""

        /** Wide soft blur of the bright areas (quarter size), for the diffusion glow. */
        private const val FSB = """#version 300 es
precision highp float;
in vec2 vUv;
out vec4 o;
uniform sampler2D uA;
uniform float uAsp, uR;
void main(){
  vec3 s=vec3(0.);
  float ws=0.;
  for(int i=0;i<24;i++){
    float f=(float(i)+.5)/24.;
    float r=sqrt(f)*uR;
    float a=float(i)*2.39996;
    float w=1.-f*.75;
    s+=texture(uA,vUv+vec2(cos(a)*uAsp,sin(a))*r).rgb*w;
    ws+=w;
  }
  o=vec4(s/ws,1.);
}
"""
    }
}
