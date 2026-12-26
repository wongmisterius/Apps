package app.filtrosar.render

import android.graphics.Bitmap
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import app.filtrosar.filters.ArFilter
import app.filtrosar.tracking.Frame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class FilterRenderer : GLSurfaceView.Renderer {

    @Volatile var filter = ArFilter.MEEP

    private val incoming = AtomicReference<Frame?>()
    private val photoRequest = AtomicReference<((Bitmap?) -> Unit)?>()

    private val mesh = WarpMesh()
    private val positions = floatBuffer(mesh.positions.size).apply { put(mesh.positions).position(0) }
    private val texCoords = floatBuffer(mesh.texCoords.size)
    private val indices = ByteBuffer.allocateDirect(mesh.indices.size * 2).order(ByteOrder.nativeOrder())
        .asShortBuffer().apply { put(mesh.indices).position(0) }

    private var program = 0
    private var texture = 0
    private var uScale = 0
    private var aPosition = 0
    private var aTexCoord = 0
    private var viewWidth = 1
    private var viewHeight = 1
    private var current: Frame? = null
    private var needsUpload = false

    fun submit(frame: Frame) = incoming.set(frame)

    /** La foto se entrega en el hilo de dibujo, o null si aún no hay imagen. */
    fun requestPhoto(callback: (Bitmap?) -> Unit) = photoRequest.set(callback)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = buildProgram()
        uScale = glGetUniformLocation(program, "uScale")
        aPosition = glGetAttribLocation(program, "aPosition")
        aTexCoord = glGetAttribLocation(program, "aTexCoord")
        texture = IntArray(1).also { glGenTextures(1, it, 0) }[0]
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        needsUpload = current != null
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width
        viewHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        incoming.getAndSet(null)?.let {
            current = it
            needsUpload = true
        }
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        val frame = current
        if (frame == null) {
            photoRequest.getAndSet(null)?.invoke(null)
            return
        }
        glBindTexture(GL_TEXTURE_2D, texture)
        if (needsUpload) {
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, frame.image, 0)
            needsUpload = false
        }
        mesh.update(filter, frame.faces, frame.image.width, frame.image.height)
        texCoords.position(0)
        texCoords.put(mesh.texCoords).position(0)

        // Llena la pantalla recortando lo que sobra.
        val view = viewWidth / viewHeight.toFloat()
        val image = frame.image.width / frame.image.height.toFloat()
        draw(frame, maxOf(1f, image / view), maxOf(1f, view / image), viewWidth, viewHeight)

        photoRequest.getAndSet(null)?.invoke(capture(frame))
    }

    private fun draw(frame: Frame, scaleX: Float, scaleY: Float, width: Int, height: Int) {
        glViewport(0, 0, width, height)
        glUseProgram(program)
        glUniform2f(uScale, if (frame.mirrored) -scaleX else scaleX, scaleY)
        glEnableVertexAttribArray(aPosition)
        glVertexAttribPointer(aPosition, 2, GL_FLOAT, false, 0, positions)
        glEnableVertexAttribArray(aTexCoord)
        glVertexAttribPointer(aTexCoord, 2, GL_FLOAT, false, 0, texCoords)
        glDrawElements(GL_TRIANGLES, mesh.indices.size, GL_UNSIGNED_SHORT, indices)
    }

    /** Vuelve a dibujar el cuadro completo, a su resolución original, fuera de pantalla. */
    private fun capture(frame: Frame): Bitmap? {
        val w = frame.image.width
        val h = frame.image.height
        val fbo = IntArray(1)
        val color = IntArray(1)
        glGenTextures(1, color, 0)
        glBindTexture(GL_TEXTURE_2D, color[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glGenFramebuffers(1, fbo, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color[0], 0)
        try {
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return null
            glBindTexture(GL_TEXTURE_2D, texture)
            // glReadPixels entrega las filas de abajo hacia arriba: se dibuja invertido y sale derecho.
            draw(frame, 1f, -1f, w, h)
            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            pixels.position(0)
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glDeleteFramebuffers(1, fbo, 0)
            glDeleteTextures(1, color, 0)
        }
    }

    private fun buildProgram(): Int {
        fun compile(type: Int, source: String) = glCreateShader(type).also {
            glShaderSource(it, source)
            glCompileShader(it)
            val ok = IntArray(1)
            glGetShaderiv(it, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] == GL_TRUE) { glGetShaderInfoLog(it) }
        }
        return glCreateProgram().also {
            glAttachShader(it, compile(GL_VERTEX_SHADER, VERTEX))
            glAttachShader(it, compile(GL_FRAGMENT_SHADER, FRAGMENT))
            glLinkProgram(it)
            val ok = IntArray(1)
            glGetProgramiv(it, GL_LINK_STATUS, ok, 0)
            check(ok[0] == GL_TRUE) { glGetProgramInfoLog(it) }
        }
    }

    private companion object {
        fun floatBuffer(size: Int): FloatBuffer =
            ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        const val VERTEX = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform vec2 uScale;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4((aPosition.x * 2.0 - 1.0) * uScale.x, (1.0 - aPosition.y * 2.0) * uScale.y, 0.0, 1.0);
                vTexCoord = aTexCoord;
            }"""

        const val FRAGMENT = """
            precision mediump float;
            varying highp vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() { gl_FragColor = texture2D(uTexture, vTexCoord); }"""
    }
}
