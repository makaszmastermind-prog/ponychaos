package org.example.ponywallpaper

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal data class OpenGlRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

internal data class OpenGlColorRect(
    val rect: OpenGlRect,
    val color: Int
)

internal data class OpenGlGradient(
    val rect: OpenGlRect,
    val topColor: Int,
    val bottomColor: Int
)

internal data class OpenGlTextureQuad(
    val bitmap: Bitmap,
    val sourceLeft: Float,
    val sourceTop: Float,
    val sourceRight: Float,
    val sourceBottom: Float,
    val rect: OpenGlRect,
    val nearest: Boolean,
    val mirrorX: Boolean = false,
    val alpha: Float = 1f
)

internal data class OpenGlSnowLayer(
    val baseOffset: Float,
    val amplitude: Float,
    val period: Float,
    val travel: Float,
    val phase: Float,
    val fillColor: Int,
    val highlightColor: Int
)

internal data class OpenGlParticle(
    val x: Float,
    val y: Float,
    val radius: Float,
    val color: Int,
    val alpha: Float
)

internal data class OpenGlFrame(
    val width: Int,
    val height: Int,
    val backgroundRects: List<OpenGlColorRect>,
    val skyGradient: OpenGlGradient?,
    val backgroundQuads: List<OpenGlTextureQuad>,
    val snowBaseRect: OpenGlRect,
    val snowBaseColor: Int,
    val snowStepPx: Float,
    val snowLayers: List<OpenGlSnowLayer>,
    val ponyQuads: List<OpenGlTextureQuad>,
    val particles: List<OpenGlParticle>
)

internal data class OpenGlFrameMetrics(
    val drawMs: Float,
    val swapMs: Float
)

/**
 * EGL renderer for WallpaperService surfaces.
 *
 * The wallpaper engine supplies immutable per-frame geometry. All EGL and GLES
 * operations stay on this dedicated thread; the WallpaperService main thread
 * never waits for eglSwapBuffers().
 */
internal class OpenGlWallpaperRenderer(
    private val callbackHandler: Handler,
    private val onFrameMetrics: (OpenGlFrameMetrics) -> Unit,
    private val onFailure: (Throwable) -> Unit
) {
    private data class TextureEntry(
        val id: Int,
        var lastUsedFrame: Long,
        var nearest: Boolean
    )

    private val thread = HandlerThread("PonyChaos-EGL").apply { start() }
    private val glHandler = Handler(thread.looper)
    private val textures = IdentityHashMap<Bitmap, TextureEntry>()

    @Volatile
    private var latestFrame: OpenGlFrame? = null

    @Volatile
    var isReady: Boolean = false
        private set

    @Volatile
    var maximumTextureSize: Int = 2048
        private set

    @Volatile
    private var closed = false

    @Volatile
    private var failed = false

    private var visible = false
    private var drawScheduled = false
    private var attachedSurface: Surface? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var frameNumber = 0L

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglWindowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null

    private var quadProgram = 0
    private var quadPositionLocation = -1
    private var quadTexCoordLocation = -1
    private var quadModeLocation = -1
    private var quadTextureLocation = -1
    private var quadColorLocation = -1
    private var quadColor2Location = -1
    private var quadGradientEndLocation = -1
    private var quadSurfaceHeightLocation = -1

    private var snowProgram = 0
    private var snowPointLocation = -1
    private var snowSizeLocation = -1
    private var snowGroundLocation = -1
    private var snowBaseOffsetLocation = -1
    private var snowAmplitudeLocation = -1
    private var snowPeriodLocation = -1
    private var snowTravelLocation = -1
    private var snowPhaseLocation = -1
    private var snowColorLocation = -1

    private var particleProgram = 0
    private var particlePositionLocation = -1
    private var particleSizeLocation = -1
    private var particleColorLocation = -1

    private val quadBuffer: FloatBuffer =
        ByteBuffer.allocateDirect(4 * 4 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val particleBuffer: FloatBuffer =
        ByteBuffer.allocateDirect(MAX_PARTICLES * PARTICLE_STRIDE_FLOATS * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()

    private var snowGeometryWidth = 0f
    private var snowGeometryStep = 0f
    private var snowSampleCount = 0
    private var snowFillBuffer: FloatBuffer = allocateFloatBuffer(4)
    private var snowLineBuffer: FloatBuffer = allocateFloatBuffer(2)

    private val drawRunnable = object : Runnable {
        override fun run() {
            drawScheduled = false
            if (closed || failed || !visible || !isReady) return
            val frame = latestFrame ?: return
            try {
                render(frame)
            } catch (error: Throwable) {
                fail(error)
                return
            }
            if (latestFrame !== frame) scheduleDraw()
        }
    }

    fun attachSurface(surface: Surface, width: Int, height: Int) {
        if (closed || failed) return
        glHandler.post {
            if (closed || failed) return@post
            try {
                if (attachedSurface !== surface ||
                    eglWindowSurface == EGL14.EGL_NO_SURFACE
                ) {
                    releaseEgl()
                    if (!surface.isValid) {
                        throw IllegalStateException("Wallpaper Surface is not valid")
                    }
                    attachedSurface = surface
                    surfaceWidth = width.coerceAtLeast(1)
                    surfaceHeight = height.coerceAtLeast(1)
                    initializeEgl(surface)
                } else {
                    surfaceWidth = width.coerceAtLeast(1)
                    surfaceHeight = height.coerceAtLeast(1)
                    GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
                }
                isReady = true
                scheduleDraw()
            } catch (error: Throwable) {
                fail(error)
            }
        }
    }

    fun submitFrame(frame: OpenGlFrame) {
        if (closed || failed) return
        latestFrame = frame
        glHandler.post { scheduleDraw() }
    }

    fun setVisible(value: Boolean) {
        if (closed) return
        glHandler.post {
            visible = value
            if (!visible) {
                glHandler.removeCallbacks(drawRunnable)
                drawScheduled = false
            } else {
                scheduleDraw()
            }
        }
    }

    fun detachSurface() {
        if (closed) return
        glHandler.post {
            glHandler.removeCallbacks(drawRunnable)
            drawScheduled = false
            isReady = false
            releaseEgl()
            attachedSurface = null
            surfaceWidth = 0
            surfaceHeight = 0
        }
    }

    fun close(onClosed: () -> Unit = {}) {
        if (closed) {
            callbackHandler.post { onClosed() }
            return
        }
        closed = true
        glHandler.post {
            glHandler.removeCallbacks(drawRunnable)
            drawScheduled = false
            isReady = false
            releaseEgl()
            attachedSurface = null
            latestFrame = null
            callbackHandler.post { onClosed() }
            thread.quitSafely()
        }
    }

    private fun scheduleDraw() {
        if (drawScheduled || closed || failed || !visible || !isReady || latestFrame == null) return
        drawScheduled = true
        glHandler.post(drawRunnable)
    }

    private fun initializeEgl(surface: Surface) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            throw eglError("eglGetDisplay")
        }

        val versions = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, versions, 0, versions, 1)) {
            throw eglError("eglInitialize")
        }

        val configAttributes = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(
                eglDisplay,
                configAttributes,
                0,
                configs,
                0,
                configs.size,
                count,
                0
            ) || count[0] == 0
        ) {
            throw eglError("eglChooseConfig")
        }
        eglConfig = configs[0] ?: throw IllegalStateException("No EGL config available")

        val contextAttributes = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(
            eglDisplay,
            eglConfig,
            EGL14.EGL_NO_CONTEXT,
            contextAttributes,
            0
        )
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            throw eglError("eglCreateContext")
        }

        eglWindowSurface = EGL14.eglCreateWindowSurface(
            eglDisplay,
            eglConfig,
            surface,
            intArrayOf(EGL14.EGL_NONE),
            0
        )
        if (eglWindowSurface == EGL14.EGL_NO_SURFACE) {
            throw eglError("eglCreateWindowSurface")
        }

        if (!EGL14.eglMakeCurrent(
                eglDisplay,
                eglWindowSurface,
                eglWindowSurface,
                eglContext
            )
        ) {
            throw eglError("eglMakeCurrent")
        }

        val maxTextureSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTextureSize, 0)
        maximumTextureSize = maxTextureSize[0].coerceAtLeast(2048)
        Log.i(TAG, "Maximum GL texture size: $maximumTextureSize")

        // Diagnostic: do not pace the producer at EGL level. The wallpaper
        // frame scheduler already runs at the target refresh interval; an extra
        // EGL vsync wait can add another missed refresh on software renderers.
        val swapInterval = 0
        if (!EGL14.eglSwapInterval(eglDisplay, swapInterval)) {
            Log.w(TAG, "eglSwapInterval($swapInterval) was rejected: " + EGL14.eglGetError())
        }
        Log.i(TAG, "EGL swap interval: $swapInterval")

        surfaceWidth = max(surfaceWidth, 1)
        surfaceHeight = max(surfaceHeight, 1)
        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        createPrograms()
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        Log.i(
            TAG,
            "EGL ready: " + GLES20.glGetString(GLES20.GL_VERSION) +
                ", renderer=" + GLES20.glGetString(GLES20.GL_RENDERER) +
                ", EGL=" + versions[0] + "." + versions[1]
        )
    }

    private fun createPrograms() {
        val quadVertex = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            varying float vScreenY;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = aTexCoord;
                vScreenY = (1.0 - aPosition.y) * 0.5;
            }
        """.trimIndent()
        val quadFragment = """
            precision mediump float;
            uniform int uMode;
            uniform sampler2D uTexture;
            uniform vec4 uColor;
            uniform vec4 uColor2;
            uniform float uGradientEndY;
            uniform float uSurfaceHeight;
            varying vec2 vTexCoord;
            varying float vScreenY;
            void main() {
                if (uMode == 0) {
                    gl_FragColor = texture2D(uTexture, vTexCoord) * uColor;
                } else if (uMode == 1) {
                    gl_FragColor = uColor;
                } else {
                    float y = vScreenY * uSurfaceHeight;
                    float t = clamp(y / max(uGradientEndY, 1.0), 0.0, 1.0);
                    gl_FragColor = mix(uColor, uColor2, t);
                }
            }
        """.trimIndent()
        quadProgram = createProgram(quadVertex, quadFragment)
        quadPositionLocation = GLES20.glGetAttribLocation(quadProgram, "aPosition")
        quadTexCoordLocation = GLES20.glGetAttribLocation(quadProgram, "aTexCoord")
        quadModeLocation = GLES20.glGetUniformLocation(quadProgram, "uMode")
        quadTextureLocation = GLES20.glGetUniformLocation(quadProgram, "uTexture")
        quadColorLocation = GLES20.glGetUniformLocation(quadProgram, "uColor")
        quadColor2Location = GLES20.glGetUniformLocation(quadProgram, "uColor2")
        quadGradientEndLocation = GLES20.glGetUniformLocation(quadProgram, "uGradientEndY")
        quadSurfaceHeightLocation = GLES20.glGetUniformLocation(quadProgram, "uSurfaceHeight")

        val snowVertex = """
            attribute vec2 aPoint;
            uniform vec2 uSize;
            uniform float uGroundY;
            uniform float uBaseOffset;
            uniform float uAmplitude;
            uniform float uPeriod;
            uniform float uTravel;
            uniform float uPhase;
            void main() {
                float x = aPoint.x * uSize.x;
                float angle = 6.28318530718 * (x - uTravel) / max(uPeriod, 1.0) + uPhase;
                float y = uGroundY + uBaseOffset;
                if (aPoint.y < 0.5) {
                    y += uAmplitude * (
                        sin(angle) * 0.78 +
                        sin(angle * 2.17 + uPhase * 0.61) * 0.22
                    );
                } else {
                    y = uSize.y;
                }
                gl_Position = vec4(
                    aPoint.x * 2.0 - 1.0,
                    1.0 - 2.0 * y / max(uSize.y, 1.0),
                    0.0,
                    1.0
                );
            }
        """.trimIndent()
        val snowFragment = """
            precision mediump float;
            uniform vec4 uColor;
            void main() { gl_FragColor = uColor; }
        """.trimIndent()
        snowProgram = createProgram(snowVertex, snowFragment)
        snowPointLocation = GLES20.glGetAttribLocation(snowProgram, "aPoint")
        snowSizeLocation = GLES20.glGetUniformLocation(snowProgram, "uSize")
        snowGroundLocation = GLES20.glGetUniformLocation(snowProgram, "uGroundY")
        snowBaseOffsetLocation = GLES20.glGetUniformLocation(snowProgram, "uBaseOffset")
        snowAmplitudeLocation = GLES20.glGetUniformLocation(snowProgram, "uAmplitude")
        snowPeriodLocation = GLES20.glGetUniformLocation(snowProgram, "uPeriod")
        snowTravelLocation = GLES20.glGetUniformLocation(snowProgram, "uTravel")
        snowPhaseLocation = GLES20.glGetUniformLocation(snowProgram, "uPhase")
        snowColorLocation = GLES20.glGetUniformLocation(snowProgram, "uColor")

        val particleVertex = """
            attribute vec2 aPosition;
            attribute float aSize;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                gl_PointSize = aSize;
                vColor = aColor;
            }
        """.trimIndent()
        val particleFragment = """
            precision mediump float;
            varying vec4 vColor;
            void main() {
                vec2 p = gl_PointCoord - vec2(0.5);
                if (dot(p, p) > 0.25) discard;
                gl_FragColor = vColor;
            }
        """.trimIndent()
        particleProgram = createProgram(particleVertex, particleFragment)
        particlePositionLocation = GLES20.glGetAttribLocation(particleProgram, "aPosition")
        particleSizeLocation = GLES20.glGetAttribLocation(particleProgram, "aSize")
        particleColorLocation = GLES20.glGetAttribLocation(particleProgram, "aColor")
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        if (program == 0) throw IllegalStateException("glCreateProgram returned 0")
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("GL program link failed: " + log)
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) throw IllegalStateException("glCreateShader returned 0")
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("GL shader compile failed: " + log)
        }
        return shader
    }

    private fun render(frame: OpenGlFrame) {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY ||
            eglWindowSurface == EGL14.EGL_NO_SURFACE ||
            eglContext == EGL14.EGL_NO_CONTEXT
        ) return

        if (!EGL14.eglMakeCurrent(
                eglDisplay,
                eglWindowSurface,
                eglWindowSurface,
                eglContext
            )
        ) {
            throw eglError("eglMakeCurrent(frame)")
        }

        if (frame.width != surfaceWidth || frame.height != surfaceHeight) {
            surfaceWidth = frame.width.coerceAtLeast(1)
            surfaceHeight = frame.height.coerceAtLeast(1)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        }

        frameNumber += 1L
        val drawStarted = System.nanoTime()

        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        frame.backgroundRects.forEach { drawColorRect(it.rect, it.color) }
        frame.skyGradient?.let { drawGradient(it) }
        frame.backgroundQuads.forEach { drawTextureQuad(it) }

        drawColorRect(frame.snowBaseRect, frame.snowBaseColor)
        frame.snowLayers.forEach { drawSnowLayer(frame, it) }

        frame.ponyQuads.forEach { drawTextureQuad(it) }
        drawParticles(frame)

        val drawFinished = System.nanoTime()
        val swapStarted = drawFinished
        if (!EGL14.eglSwapBuffers(eglDisplay, eglWindowSurface)) {
            throw eglError("eglSwapBuffers")
        }
        val swapFinished = System.nanoTime()

        callbackHandler.post {
            if (!closed && !failed) {
                onFrameMetrics(
                    OpenGlFrameMetrics(
                        drawMs = (drawFinished - drawStarted) / 1_000_000f,
                        swapMs = (swapFinished - swapStarted) / 1_000_000f
                    )
                )
            }
        }

    }

    private fun drawColorRect(rect: OpenGlRect, color: Int) {
        if (rect.right <= rect.left || rect.bottom <= rect.top) return
        useQuadProgram(mode = 1, color = color)
        fillQuad(rect, 0f, 0f, 1f, 1f, false)
        drawQuad()
    }

    private fun drawGradient(gradient: OpenGlGradient) {
        if (gradient.rect.right <= gradient.rect.left ||
            gradient.rect.bottom <= gradient.rect.top
        ) return
        useQuadProgram(mode = 2, color = gradient.topColor)
        GLES20.glUniform4f(
            quadColor2Location,
            red(gradient.bottomColor),
            green(gradient.bottomColor),
            blue(gradient.bottomColor),
            alpha(gradient.bottomColor)
        )
        GLES20.glUniform1f(quadGradientEndLocation, gradient.rect.bottom)
        fillQuad(gradient.rect, 0f, 0f, 1f, 1f, false)
        drawQuad()
    }

    private fun drawTextureQuad(quad: OpenGlTextureQuad) {
        if (quad.rect.right <= quad.rect.left ||
            quad.rect.bottom <= quad.rect.top
        ) return
        val textureId = textureFor(quad.bitmap, quad.nearest)
        GLES20.glUseProgram(quadProgram)
        GLES20.glUniform1i(quadModeLocation, 0)
        GLES20.glUniform1i(quadTextureLocation, 0)
        GLES20.glUniform4f(quadColorLocation, 1f, 1f, 1f, quad.alpha.coerceIn(0f, 1f))
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)

        val bitmapWidth = quad.bitmap.width.toFloat()
        val bitmapHeight = quad.bitmap.height.toFloat()
        val uLeft = (quad.sourceLeft / bitmapWidth).coerceIn(0f, 1f)
        val uRight = (quad.sourceRight / bitmapWidth).coerceIn(0f, 1f)
        val u0 = if (quad.mirrorX) uRight else uLeft
        val u1 = if (quad.mirrorX) uLeft else uRight
        // Android Bitmap rows are uploaded in top-to-bottom order by GLUtils.
        // Map the top screen edge to the bitmap's top row (V=0); otherwise
        // sprites are vertically inverted and the panorama crop samples the sky.
        val vTop = (quad.sourceTop / bitmapHeight).coerceIn(0f, 1f)
        val vBottom = (quad.sourceBottom / bitmapHeight).coerceIn(0f, 1f)

        fillQuad(quad.rect, u0, vTop, u1, vBottom, true)
        drawQuad()
    }

    private fun useQuadProgram(mode: Int, color: Int) {
        GLES20.glUseProgram(quadProgram)
        GLES20.glUniform1i(quadModeLocation, mode)
        GLES20.glUniform4f(
            quadColorLocation,
            red(color),
            green(color),
            blue(color),
            alpha(color)
        )
        GLES20.glUniform1f(quadSurfaceHeightLocation, surfaceHeight.toFloat())
    }

    private fun fillQuad(
        rect: OpenGlRect,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        textured: Boolean
    ) {
        val x0 = rect.left / surfaceWidth.toFloat() * 2f - 1f
        val x1 = rect.right / surfaceWidth.toFloat() * 2f - 1f
        val y0 = 1f - rect.top / surfaceHeight.toFloat() * 2f
        val y1 = 1f - rect.bottom / surfaceHeight.toFloat() * 2f
        val topV = if (textured) v0 else 1f
        val bottomV = if (textured) v1 else 0f
        quadBuffer.clear()
        quadBuffer.put(floatArrayOf(
            x0, y0, u0, topV,
            x0, y1, u0, bottomV,
            x1, y0, u1, topV,
            x1, y1, u1, bottomV
        ))
        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(quadPositionLocation)
        GLES20.glVertexAttribPointer(
            quadPositionLocation,
            2,
            GLES20.GL_FLOAT,
            false,
            16,
            quadBuffer
        )
        quadBuffer.position(2)
        GLES20.glEnableVertexAttribArray(quadTexCoordLocation)
        GLES20.glVertexAttribPointer(
            quadTexCoordLocation,
            2,
            GLES20.GL_FLOAT,
            false,
            16,
            quadBuffer
        )
        quadBuffer.position(0)
    }

    private fun drawQuad() {
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(quadPositionLocation)
        GLES20.glDisableVertexAttribArray(quadTexCoordLocation)
    }

    private fun textureFor(bitmap: Bitmap, nearest: Boolean): Int {
        if (bitmap.width > maximumTextureSize || bitmap.height > maximumTextureSize) {
            throw IllegalStateException(
                "Bitmap texture ${bitmap.width}x${bitmap.height} exceeds GL_MAX_TEXTURE_SIZE=$maximumTextureSize"
            )
        }
        val cached = textures[bitmap]
        if (cached != null) {
            cached.lastUsedFrame = frameNumber
            if (cached.nearest != nearest) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, cached.id)
                setTextureFiltering(nearest)
                cached.nearest = nearest
            }
            return cached.id
        }
        if (bitmap.isRecycled) {
            throw IllegalStateException("Attempted to upload a recycled bitmap")
        }

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        if (ids[0] == 0) throw IllegalStateException("glGenTextures returned 0")
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        setTextureFiltering(nearest)
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLES20.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE
        )
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        textures[bitmap] = TextureEntry(ids[0], frameNumber, nearest)
        trimTextureCache()
        return ids[0]
    }

    private fun setTextureFiltering(nearest: Boolean) {
        val filter = if (nearest) GLES20.GL_NEAREST else GLES20.GL_LINEAR
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
    }

    private fun trimTextureCache() {
        if (textures.size <= MAX_TEXTURES) return
        val removable = textures.entries
            .sortedBy { it.value.lastUsedFrame }
            .take(textures.size - MAX_TEXTURES)
        removable.forEach { entry ->
            GLES20.glDeleteTextures(1, intArrayOf(entry.value.id), 0)
            textures.remove(entry.key)
        }
    }

    private fun drawSnowLayer(frame: OpenGlFrame, layer: OpenGlSnowLayer) {
        ensureSnowGeometry(frame.width.toFloat(), max(1f, frame.snowStepPx))
        GLES20.glUseProgram(snowProgram)
        GLES20.glUniform2f(
            snowSizeLocation,
            frame.width.toFloat(),
            frame.height.toFloat()
        )
        GLES20.glUniform1f(snowGroundLocation, frame.snowBaseRect.top)
        GLES20.glUniform1f(snowBaseOffsetLocation, layer.baseOffset)
        GLES20.glUniform1f(snowAmplitudeLocation, layer.amplitude)
        GLES20.glUniform1f(snowPeriodLocation, layer.period)
        GLES20.glUniform1f(snowTravelLocation, layer.travel)
        GLES20.glUniform1f(snowPhaseLocation, layer.phase)
        GLES20.glUniform4f(
            snowColorLocation,
            red(layer.fillColor),
            green(layer.fillColor),
            blue(layer.fillColor),
            alpha(layer.fillColor)
        )

        snowFillBuffer.position(0)
        GLES20.glEnableVertexAttribArray(snowPointLocation)
        GLES20.glVertexAttribPointer(
            snowPointLocation,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            snowFillBuffer
        )
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, snowSampleCount * 2)

        GLES20.glUniform4f(
            snowColorLocation,
            red(layer.highlightColor),
            green(layer.highlightColor),
            blue(layer.highlightColor),
            alpha(layer.highlightColor)
        )
        snowLineBuffer.position(0)
        GLES20.glVertexAttribPointer(
            snowPointLocation,
            2,
            GLES20.GL_FLOAT,
            false,
            0,
            snowLineBuffer
        )
        GLES20.glLineWidth(1f)
        GLES20.glDrawArrays(GLES20.GL_LINE_STRIP, 0, snowSampleCount)
        GLES20.glDisableVertexAttribArray(snowPointLocation)
    }

    private fun ensureSnowGeometry(width: Float, step: Float) {
        if (width == snowGeometryWidth && step == snowGeometryStep && snowSampleCount > 1) return
        snowGeometryWidth = width
        snowGeometryStep = step
        snowSampleCount = ceil(width / step).toInt().coerceAtLeast(1) + 1
        val fill = FloatArray(snowSampleCount * 4)
        val line = FloatArray(snowSampleCount * 2)
        for (index in 0 until snowSampleCount) {
            val x = min(index * step, width) / max(width, 1f)
            fill[index * 4] = x
            fill[index * 4 + 1] = 0f
            fill[index * 4 + 2] = x
            fill[index * 4 + 3] = 1f
            line[index * 2] = x
            line[index * 2 + 1] = 0f
        }
        snowFillBuffer = allocateFloatBuffer(fill.size).apply { put(fill); position(0) }
        snowLineBuffer = allocateFloatBuffer(line.size).apply { put(line); position(0) }
    }

    private fun drawParticles(frame: OpenGlFrame) {
        if (frame.particles.isEmpty()) return
        val count = min(frame.particles.size, MAX_PARTICLES)
        particleBuffer.clear()
        for (index in 0 until count) {
            val particle = frame.particles[index]
            val x = particle.x / frame.width.toFloat() * 2f - 1f
            val y = 1f - particle.y / frame.height.toFloat() * 2f
            particleBuffer.put(x)
            particleBuffer.put(y)
            particleBuffer.put((particle.radius * 2f).coerceIn(1f, 48f))
            particleBuffer.put(red(particle.color))
            particleBuffer.put(green(particle.color))
            particleBuffer.put(blue(particle.color))
            particleBuffer.put((alpha(particle.color) * particle.alpha).coerceIn(0f, 1f))
        }
        particleBuffer.position(0)

        GLES20.glUseProgram(particleProgram)
        GLES20.glEnableVertexAttribArray(particlePositionLocation)
        GLES20.glVertexAttribPointer(
            particlePositionLocation,
            2,
            GLES20.GL_FLOAT,
            false,
            PARTICLE_STRIDE_FLOATS * 4,
            particleBuffer
        )
        particleBuffer.position(2)
        GLES20.glEnableVertexAttribArray(particleSizeLocation)
        GLES20.glVertexAttribPointer(
            particleSizeLocation,
            1,
            GLES20.GL_FLOAT,
            false,
            PARTICLE_STRIDE_FLOATS * 4,
            particleBuffer
        )
        particleBuffer.position(3)
        GLES20.glEnableVertexAttribArray(particleColorLocation)
        GLES20.glVertexAttribPointer(
            particleColorLocation,
            4,
            GLES20.GL_FLOAT,
            false,
            PARTICLE_STRIDE_FLOATS * 4,
            particleBuffer
        )
        particleBuffer.position(0)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, count)
        GLES20.glDisableVertexAttribArray(particlePositionLocation)
        GLES20.glDisableVertexAttribArray(particleSizeLocation)
        GLES20.glDisableVertexAttribArray(particleColorLocation)
    }

    private fun releaseEgl() {
        isReady = false
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            val canDeleteGlObjects = eglContext != EGL14.EGL_NO_CONTEXT &&
                eglWindowSurface != EGL14.EGL_NO_SURFACE &&
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    eglWindowSurface,
                    eglWindowSurface,
                    eglContext
                )
            if (canDeleteGlObjects) {
                textures.values.forEach { entry ->
                    GLES20.glDeleteTextures(1, intArrayOf(entry.id), 0)
                }
                deletePrograms()
            } else {
                quadProgram = 0
                snowProgram = 0
                particleProgram = 0
            }
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (eglWindowSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglWindowSurface)
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglTerminate(eglDisplay)
        } else {
            quadProgram = 0
            snowProgram = 0
            particleProgram = 0
        }
        eglWindowSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglConfig = null
        textures.clear()
        snowGeometryWidth = 0f
        snowGeometryStep = 0f
        snowSampleCount = 0
    }

    private fun deletePrograms() {
        if (quadProgram != 0) GLES20.glDeleteProgram(quadProgram)
        if (snowProgram != 0) GLES20.glDeleteProgram(snowProgram)
        if (particleProgram != 0) GLES20.glDeleteProgram(particleProgram)
        quadProgram = 0
        snowProgram = 0
        particleProgram = 0
    }

    private fun fail(error: Throwable) {
        if (failed || closed) return
        failed = true
        isReady = false
        Log.e(TAG, "OpenGL wallpaper renderer failed; Canvas fallback will be used", error)
        releaseEgl()
        callbackHandler.post {
            if (!closed) onFailure(error)
        }
    }

    private fun eglError(operation: String): IllegalStateException {
        return IllegalStateException(
            operation + " failed, EGL error=0x" +
                Integer.toHexString(EGL14.eglGetError())
        )
    }

    private fun red(color: Int): Float = android.graphics.Color.red(color) / 255f
    private fun green(color: Int): Float = android.graphics.Color.green(color) / 255f
    private fun blue(color: Int): Float = android.graphics.Color.blue(color) / 255f
    private fun alpha(color: Int): Float = android.graphics.Color.alpha(color) / 255f

    private fun allocateFloatBuffer(size: Int): FloatBuffer =
        ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private companion object {
        const val TAG = "PonyChaosEGL"
        const val MAX_TEXTURES = 24
        const val MAX_PARTICLES = 192
        const val PARTICLE_STRIDE_FLOATS = 7
    }
}
