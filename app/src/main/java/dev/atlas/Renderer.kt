package dev.atlas

import android.content.res.AssetManager
import android.graphics.SurfaceTexture
import android.opengl.*
import android.opengl.EGL14.*
import android.opengl.GLES20.*
import android.os.*
import android.util.Log

data class Pose(val yaw: Float=0f, val pitch: Float=0f, val zoom: Float=1f)
data class Frame(val matrix: FloatArray, val anchors: List<Anchor>)

class Target(val surface: SurfaceTexture, val file: String, val report: (Frame?)->Unit) {
    var window: EGLSurface? = null
    var model: Model? = null
    @Volatile var pose = Pose()
    @Volatile var closed = false
    val pending = java.util.concurrent.atomic.AtomicBoolean()
}

// All GL calls and resource lifetimes are serialized on one thread.
class Renderer(private val assets: AssetManager) {
    private val thread = HandlerThread("Atlas GL").apply { start() }
    private val queue = Handler(thread.looper)
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var display: EGLDisplay
    private lateinit var config: EGLConfig
    private lateinit var context: EGLContext
    private val active = mutableSetOf<Target>()
    private var program = 0
    private var mvp = 0
    private var normals = 0
    private var tint = 0
    private var textured = 0
    private val tmp = FloatArray(16)

    private fun initEgl() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display,null,0,null,0))
        val options = intArrayOf(EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
            EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_DEPTH_SIZE,16,EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        check(eglChooseConfig(display,options,0,configs,0,1,IntArray(1),0))
        config = configs[0]!!
        context = eglCreateContext(display,config,EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE),0)
        check(context != EGL_NO_CONTEXT)
    }

    private fun shaders() {
        program = glCreateProgram()
        fun attach(type: Int, code: String) {
            val id = glCreateShader(type)
            glShaderSource(id,code)
            glCompileShader(id)
            val ok = IntArray(1)
            glGetShaderiv(id,GL_COMPILE_STATUS,ok,0)
            check(ok[0]!=0) { glGetShaderInfoLog(id) }
            glAttachShader(program,id)
            glDeleteShader(id)
        }
        attach(GL_VERTEX_SHADER,"""
            attribute vec3 position, normal;
            attribute vec2 uv;
            uniform mat4 mvp, normalMatrix;
            varying mediump vec2 st;
            varying mediump float light;
            void main(){
                gl_Position=mvp*vec4(position,1.);
                vec3 n=normalize(mat3(normalMatrix)*normal);
                light=.52+.58*max(0.,dot(n,normalize(vec3(-.4,.65,.8))));
                st=uv;
            }
        """)
        attach(GL_FRAGMENT_SHADER,"""
            precision mediump float;
            varying vec2 st;
            varying float light;
            uniform sampler2D tex;
            uniform bool textured;
            uniform vec4 tint;
            void main(){
                vec4 c=tint;
                if(textured) c*=texture2D(tex,st);
                gl_FragColor=vec4(c.rgb*light,c.a);
            }
        """)
        listOf("position","normal","uv").forEachIndexed { i,s -> glBindAttribLocation(program,i,s) }
        glLinkProgram(program)
        val ok = IntArray(1)
        glGetProgramiv(program,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0) { glGetProgramInfoLog(program) }
        glUseProgram(program)
        mvp = glGetUniformLocation(program,"mvp")
        normals = glGetUniformLocation(program,"normalMatrix")
        tint = glGetUniformLocation(program,"tint")
        textured = glGetUniformLocation(program,"textured")
        for (i in 0..2) glEnableVertexAttribArray(i)
        glEnable(GL_DEPTH_TEST)
        glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA)
        glClearColor(.941f,.953f,.969f,1f)
    }

    fun open(t: Target) {
        queue.post {
            if (t.closed) return@post
            try {
                if (!::display.isInitialized) initEgl()
                active.add(t)
                t.window = eglCreateWindowSurface(display,config,t.surface,intArrayOf(EGL_NONE),0)
                check(eglMakeCurrent(display,t.window,t.window,context))
                if (program==0) shaders()
                val model = Model()
                t.model = model
                model.load(assets,t.file)
                check(glGetError()==GL_NO_ERROR)
                request(t)
            } catch (e: Exception) {
                Log.e("Atlas","Load failed: "+t.file,e)
                dispose(t)
                ui.post { if (!t.closed) t.report(null) }
            }
        }
    }

    fun request(t: Target) {
        if (t.closed || !t.pending.compareAndSet(false,true)) return
        queue.post {
            t.pending.set(false)
            val model = t.model ?: return@post
            if (t.closed || !eglMakeCurrent(display,t.window,t.window,context)) return@post
            val dim = IntArray(1)
            eglQuerySurface(display,t.window,EGL_WIDTH,dim,0)
            val width = dim[0]
            eglQuerySurface(display,t.window,EGL_HEIGHT,dim,0)
            glViewport(0,0,width,dim[0])
            val pose = t.pose
            val rotation = identity()
            Matrix.rotateM(rotation,0,pose.pitch,1f,0f,0f)
            Matrix.rotateM(rotation,0,pose.yaw,0f,1f,0f)
            val camera = identity()
            Matrix.scaleM(camera,0,pose.zoom,pose.zoom,-.2f)
            val projection = product(product(camera,rotation),model.fit)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            glBindBuffer(GL_ARRAY_BUFFER,model.buffer[0])
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,model.buffer[0])
            var blending = false
            for (p in model.pieces) {
                if (p.blend && !blending) {
                    blending = true
                    glEnable(GL_BLEND)
                    glDepthMask(false)
                }
                Matrix.multiplyMM(tmp,0,projection,0,p.world,0)
                glUniformMatrix4fv(mvp,1,false,tmp,0)
                Matrix.multiplyMM(tmp,0,rotation,0,p.normal,0)
                glUniformMatrix4fv(normals,1,false,tmp,0)
                glUniform4fv(tint,1,p.tint,0)
                glBindTexture(GL_TEXTURE_2D,p.texture)
                glUniform1i(textured,if (p.texture==0) 0 else 1)
                glVertexAttribPointer(0,3,GL_FLOAT,false,0,p.position)
                glVertexAttribPointer(1,3,GL_FLOAT,false,0,p.normals)
                glVertexAttribPointer(2,2,GL_FLOAT,false,0,p.uv)
                glDrawElements(GL_TRIANGLES,p.count,GL_UNSIGNED_SHORT,p.indices)
            }
            glDisable(GL_BLEND)
            glDepthMask(true)
            if (eglSwapBuffers(display,t.window)) {
                val frame = Frame(projection,model.anchors)
                ui.post { if (!t.closed) t.report(frame) }
            }
        }
    }

    private fun dispose(t: Target) {
        if (!active.remove(t)) return
        t.model?.release()
        t.model = null
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
        t.window?.let { eglDestroySurface(display,it) }
    }

    fun close(t: Target) {
        t.closed = true
        queue.post { dispose(t); t.surface.release() }
    }

    fun shutdown() {
        queue.post {
            active.toList().forEach { dispose(it) }
            if (::context.isInitialized) {
                eglDestroyContext(display,context)
                eglTerminate(display)
                eglReleaseThread()
            }
            thread.quitSafely()
        }
    }
}
