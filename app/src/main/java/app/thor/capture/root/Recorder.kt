package app.thor.capture.root

import android.app.Application
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplayConfig
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.view.Surface
import androidx.annotation.RequiresApi
import app.thor.capture.core.Box
import app.thor.capture.core.CaptureTag
import app.thor.capture.core.shrink
import app.thor.capture.core.stack
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/** The rotation (0 or 1) at which a screen of this size, at [rotation], is wider than tall. */
internal fun landscapeRotation(rotation: Int, width: Int, height: Int) = if ((rotation % 2 == 0) == (width < height)) 1 else 0

/** The quarter turns a screen at [rotation] is away from its [landscape] rotation. */
internal fun quarterTurns(rotation: Int, landscape: Int) = (rotation - landscape + 4) % 4

/** The loudest of the first [count] samples and [before]. */
internal fun loudest(samples: ShortArray, count: Int, before: Int): Int {
    var most = before
    for (i in 0 until count) most = maxOf(most, abs(samples[i].toInt()))
    return most
}

/** Whether a screen of this size at [rotation] is wide but held the other way round from its landscape rotation. */
internal fun upsideDown(rotation: Int, width: Int, height: Int) =
    quarterTurns(rotation, landscapeRotation(rotation, width, height)) == 2

/** Whether two sizes are the same screen, held either way. */
internal fun sameShape(aWidth: Int, aHeight: Int, bWidth: Int, bHeight: Int) =
    maxOf(aWidth, aHeight) == maxOf(bWidth, bHeight) && minOf(aWidth, aHeight) == minOf(bWidth, bHeight)

/** Times the drawing by the pictures the [screens] send, at most one per [frame] on average. */
internal class Pace(private val frame: Long, screens: Int) {
    // two screens send theirs one after the other: wait a little, to draw them together, unless drawing itself takes long
    private val together = if (screens > 1) frame / 4 else 0
    private var gather = together
    private var next = 0L
    private var since = 0L
    private var free = 0L

    /** Nanoseconds to wait at [now], [ready] when a screen has a new picture; draw when none are left. */
    fun wait(now: Long, ready: Boolean): Long {
        if (!ready) return frame
        if (since == 0L) since = now
        return maxOf(next - frame / 8, since + gather) - now
    }

    /** Whether the last drawing took too long to draw a picture that [came] when it was due. */
    fun late(came: Long) = free > maxOf(next, came + gather)

    /** A picture was drawn from [now] until [free]. */
    fun drawn(now: Long, free: Long) {
        next = maxOf(next + frame, now)
        since = 0
        this.free = free
        gather = if (free - now > frame / 2) 0 else together
    }
}

/**
 * Counts the pictures one screen showed while the recorder was still busy with an earlier one. Nothing tells it of them, so it goes
 * by the time it was late, and by how far apart the pictures come. A screen that is slow or still by itself misses nothing.
 */
internal class Missed(private val frame: Long) {
    // from pictures drawn so soon after they came that none can be missing before the next
    private val apart = ArrayDeque<Long>()
    private var came = 0L
    private var drawn = 0L
    private var busy = 0L
    // for each late picture, how long before it came the last one was drawn
    private val before = ArrayList<Long>()
    private var saved = 0

    fun drawn(now: Long, came: Long, late: Boolean) {
        if (drawn - this.came < frame / 2 && drawn > 0) {
            apart += came - this.came
            if (apart.size > 31) apart.removeFirst()
        }
        if (late) {
            busy += now - came
            before += came - drawn
        }
        this.came = came
        drawn = now
        saved++
    }

    /** The pictures saved and missed since the last call. */
    fun take(): Pair<Int, Int> {
        val usual = maxOf(apart.sorted().getOrElse(apart.size / 2) { frame }, frame)
        // a screen that was still until then missed nothing
        val missed = ((busy + before.sumOf { minOf(it, usual) }) / usual).toInt() - before.size
        return (saved to missed.coerceAtLeast(0)).also {
            busy = 0
            before.clear()
            saved = 0
        }
    }
}

/** The time to give a picture copied at [copied] and drawn at [now]: always later than the [last], and [now] if the copy has no usable time. */
internal fun pictureTime(copied: Long, now: Long, last: Long) =
    maxOf(if (abs(now - copied) < 1_000_000_000L) copied else now, last + 1_000_000L)

/** The screen whose copy gives the picture its time: of the [new] ones the first that was new [before] too, so a screen in motion stays even. */
internal fun <T> leading(new: List<T>, before: List<T>) = new.firstOrNull { it in before } ?: new.first()

/**
 * Screen recorder, run as root or as the adb shell: mirrors one or both screens, stacks them, and writes an MP4.
 *
 * `<appUid> <displays> <audio> <fps> <size>`: on the connection to the app, the app passes the output file descriptor with a
 * `GO` line, says `HZ` when it has changed the refresh rate, and ends the recording with `STOP` (or by going away);
 * replies are `STARTED <fps> <box>...` (the rate the
 * encoder took, then where each screen sits in the file as `left,top,right,bottom`), `KEPT <saved> <missed>` every five
 * seconds and at the end (the pictures since the last one, of the screen that showed most), `SAVED [reason]`,
 * `ERR cause` (`ERR reason: cause` when a failure had already ended the recording), and before any of them `LOG text` for the
 * app's journal. A failure while recording still finishes
 * the file: `SAVED` with the failure as its reason.
 * The app then adds the capture record; if it is gone by then, the recorder adds where the screens sit.
 */
object Recorder {
    private val stop = AtomicBoolean(false)
    @Volatile private var reason = ""
    private var socket: LocalSocket? = null

    /** As root: the name of the app's socket comes before the other arguments. */
    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION")
        Looper.prepareMainLooper()
        run(args.drop(1)) { LocalSocket().apply { connect(LocalSocketAddress(args[0])) } }
    }

    /** In a process Shizuku started, on a connection the app already made. */
    fun serve(link: ParcelFileDescriptor, args: String) {
        // the parcel closes its own descriptor when it is collected
        val own = Os.dup(link.fileDescriptor)
        val recording = thread(name = "record") {
            run(args.split(' ')) { LocalSocket::class.java.getConstructor(FileDescriptor::class.java).newInstance(own) }
        }
        // Shizuku ends this process when it stops: the file is finished first
        Runtime.getRuntime().addShutdownHook(thread(start = false) {
            fail("shizuku")
            recording.join()
        })
    }

    /** Ends the process when the recording is saved or has failed. */
    private fun run(args: List<String>, connect: () -> LocalSocket) {
        var code = 0
        try {
            val link = connect().also { socket = it }
            require(link.peerCredentials.uid == args[0].toInt()) { "peer" }
            require(readLine(link) == "GO") { "handshake" }
            val output = link.ancillaryFileDescriptors!!.first()
            thread(isDaemon = true) {
                runCatching { while (readLine(link) == "HZ") refresh() }
                stop.set(true)
            }
            val (displays, audio, fps, size) = args.takeLast(4)
            val places = record(output, displays.split(',').map { it.toInt() }, audio, fps.toInt(), size.toInt())
            if (!report("SAVED $reason".trim())) addPlaces(output, places)
        } catch (t: Throwable) {
            note(t.stackTraceToString())
            val last = (t.cause ?: t).toString().replace('\n', ' ')
            report("ERR ${if (reason.isEmpty()) last else "$reason: $last"}")
            code = 1
        }
        Runtime.getRuntime().halt(code)
        exitProcess(code)
    }

    private fun readLine(link: LocalSocket): String {
        val text = StringBuilder()
        while (true) {
            val c = link.inputStream.read()
            if (c < 0 || c == '\n'.code) return text.toString()
            text.append(c.toChar())
        }
    }

    /** A new refresh rate waits for the next input: this counts as one, and no app sees it. Does nothing where it is refused. */
    private fun refresh() = runCatching {
        val power = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
        val manager = Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, power)
        val int = Int::class.javaPrimitiveType
        Class.forName("android.os.IPowerManager").getMethod("setPowerBoost", int, int).invoke(manager, 0, 0)
    }

    private fun note(text: String) = text.trim().lines().forEach { report("LOG $it") }

    /** False when the app is no longer there to read it. */
    @Synchronized
    private fun report(line: String) = runCatching { socket!!.outputStream.write("$line\n".toByteArray()) }.isSuccess

    private fun addPlaces(output: FileDescriptor, places: List<Box>) {
        val json = CaptureTag.placesOnly(places) ?: return
        Os.lseek(output, 0, OsConstants.SEEK_END)
        FileOutputStream(output).write(CaptureTag.mp4Box(json))
    }

    private class Screen(val id: Int) {
        private val info = Class.forName("android.hardware.display.DisplayManagerGlobal").let { dm ->
            dm.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                .invoke(dm.getMethod("getInstance").invoke(null), id)!!
        }

        private fun int(name: String) = info.javaClass.getField(name).getInt(info)
        val width = int("logicalWidth")
        val height = int("logicalHeight")
        val layerStack = int("layerStack")
        val rotation = int("rotation")
        val on = int("state") != 1
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)

        /** The rotation (0 or 1) at which this screen is wider than tall; the picture is laid out in that frame. */
        val landscape = landscapeRotation(rotation, width, height)

        override fun toString() = "display $id: ${width}x$height, rotation $rotation"
    }

    private fun record(output: FileDescriptor, ids: List<Int>, audio: String, fps: Int, size: Int): List<Box> {
        val screens = ids.map(::Screen)
        note(screens.joinToString())
        // needs the main looper, and a failure here must end the run before anything is written
        val context = systemContext()
        val sound = audio != "none"
        val device = context.takeIf { sound && audio != "mic" }?.let(::playbackRecord)
        val mic = context.takeIf { sound && audio != "device" }?.let(::microphone)
        val scale = shrink(size, screens.map { it.shortSide })
        fun scaled(v: Int) = (v * scale).roundToInt() / 8 * 8
        val places = stack(screens.map { scaled(it.longSide) to scaled(it.shortSide) })
        val width = places.maxOf { it.width }
        val height = places.last().bottom

        val (video, input, rate) = videoEncoder(width, height, fps)
        val muxer = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val sink = Sink(muxer, if (sound) 2 else 1)
        val gl = Gl(input)

        val thread = HandlerThread("frames").apply { start() }
        val arrived = Semaphore(0)
        // GL counts rows from the bottom
        val sources = screens.zip(places) { screen, at ->
            Source(screen, gl.texture(), Rect(at.left, height - at.bottom, at.right, height - at.top), Handler(thread.looper), arrived)
        }
        val mirrors = sources.map { if (Build.VERSION.SDK_INT >= 34) DisplayMirror(it, context, scale) else LayerMirror(it) }

        // a turned screen keeps its place in the picture and shows turned
        // asked for rather than listened to: the first Android 14 never tells this process that a display changed
        fun follow() = sources.zip(mirrors).forEach { (source, mirror) ->
            guard {
                val now = Screen(source.screen.id)
                if (now.rotation != source.rotation) {
                    mirror.turn(now)
                    source.rotation = now.rotation
                    note("$now")
                }
            }
        }

        val videoDrain = thread(name = "video") { guard { drain(video, sink) } }
        val audioJob = if (!sound) null else thread(name = "audio") { guard { recordAudio(device, mic, sink) } }
        report("STARTED $rate ${places.joinToString(" ") { it.text() }}")

        val frame = 1_000_000_000L / rate
        val pace = Pace(frame, sources.size)
        val missed = sources.associateWith { Missed(frame) }
        var told = System.nanoTime()
        fun tell() {
            val (saved, lost) = missed.values.map { it.take() }.maxBy { it.first + it.second }
            report("KEPT $saved $lost")
        }
        var shown = 0L
        fun draw(copied: Long) {
            shown = pictureTime(copied, System.nanoTime(), shown)
            gl.draw(sources, shown)
        }
        var checked = System.nanoTime()
        var before = emptyList<Source>()
        guard {
            while (!stop.get()) {
                arrived.drainPermits()
                val now = System.nanoTime()
                if (now - checked > 1_000_000_000L) {
                    checked = now
                    check(screens, output)
                }
                if (now - told > 5_000_000_000L) {
                    told = now
                    tell()
                }
                val ready = sources.any { it.fresh.get() > 0 }
                val wait = pace.wait(now, ready)
                if (wait > 0) {
                    if (!arrived.tryAcquire(wait, TimeUnit.NANOSECONDS) && !ready) follow()
                    continue
                }
                follow()
                // each call takes one picture, and the last one of a still screen would wait in the queue for good
                val new = sources.filter { source ->
                    val came = source.came
                    val count = source.fresh.getAndSet(0)
                    if (count > 0) missed.getValue(source).drawn(now, came, pace.late(came))
                    repeat(count) { source.texture.updateTexImage() }
                    source.drawn += count
                    count > 0
                }
                draw(leading(new, before).texture.timestamp)
                before = new
                pace.drawn(now, System.nanoTime())
            }
            tell()
            // a still picture sends no new frames: draw at the end so the video lasts as long as the sound, and twice,
            // because the file gives the last frame the length of the gap before it
            repeat(2) {
                draw(System.nanoTime())
                Thread.sleep(frame / 1_000_000)
            }
        }

        note(sources.joinToString { "display ${it.screen.id}: ${it.drawn} pictures" })
        mirrors.forEach { guard { it.close() } }
        guard { video.signalEndOfInputStream() }
        videoDrain.join(8000)
        audioJob?.join(8000)
        sink.finish()
        muxer.stop()
        muxer.release()
        return places
    }

    /** A failure ends the recording, keeping what was recorded so far. */
    private fun guard(block: () -> Unit) {
        runCatching(block).onFailure {
            note(it.stackTraceToString())
            fail((it.cause ?: it).toString().replace('\n', ' '))
        }
    }

    /** Several threads can fail at once: the first cause is the one reported. */
    @Synchronized
    private fun fail(cause: String) {
        if (reason.isEmpty()) reason = cause
        stop.set(true)
    }

    private fun check(screens: List<Screen>, output: FileDescriptor) {
        val now = screens.map { Screen(it.id) }
        val free = Os.fstatvfs(output).let { it.f_bavail * it.f_bsize }
        fail(when {
            now.any { !it.on } -> "screen_off"
            now.zip(screens).any { (a, b) -> !sameShape(a.width, a.height, b.width, b.height) } -> "resized"
            free < 64L shl 20 -> "storage"
            else -> return
        })
    }

    /**
     * A started encoder, the surface to draw on and the rate: the fastest up to [fps] that the device takes. It can refuse a rate as
     * late as at the start.
     */
    private fun videoEncoder(width: Int, height: Int, fps: Int): Triple<MediaCodec, Surface, Int> {
        var error: Exception? = null
        for (rate in listOf(fps, 60, 45, 30).filter { it <= fps }.distinct()) {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, width * height / 8 * rate)
                setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val input = codec.createInputSurface()
                codec.start()
                note("${codec.name}: ${width}x$height at $rate fps")
                return Triple(codec, input, rate)
            } catch (e: Exception) {
                note("no ${width}x$height at $rate fps: $e")
                codec.release()
                error = e
            }
        }
        throw error!!
    }

    private class Sink(private val muxer: MediaMuxer, private val expected: Int) {
        private var added = 0
        private var started = false
        private val pending = ArrayList<Triple<Int, ByteBuffer, MediaCodec.BufferInfo>>()

        @Synchronized
        fun add(format: MediaFormat): Int {
            val track = muxer.addTrack(format)
            if (++added == expected) start()
            return track
        }

        /** Starts with the tracks that arrived, when one never did (its source failed before its first output). */
        @Synchronized
        fun finish() {
            if (!started && added > 0) start()
        }

        private fun start() {
            muxer.start()
            started = true
            pending.forEach { muxer.writeSampleData(it.first, it.second, it.third) }
            pending.clear()
        }

        @Synchronized
        fun write(track: Int, data: ByteBuffer, info: MediaCodec.BufferInfo) {
            if (started) return muxer.writeSampleData(track, data, info)
            val copy = ByteBuffer.allocate(info.size)
            data.position(info.offset).limit(info.offset + info.size)
            copy.put(data).flip()
            val moved = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            pending.add(Triple(track, copy, moved))
        }
    }

    private fun drain(codec: MediaCodec, sink: Sink) {
        val info = MediaCodec.BufferInfo()
        var track = -1
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 10_000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = sink.add(codec.outputFormat)
            if (index < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                sink.write(track, codec.getOutputBuffer(index)!!, info)
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Copies one screen into the texture of its [Source]. */
    private interface Mirror {
        /** Follows the screen to the rotation it has [now]. */
        fun turn(now: Screen)
        fun close()
    }

    /** Android 13: a SurfaceFlinger display on the screen's layers, turned by its projection. */
    private class LayerMirror(private val source: Source) : Mirror {
        private val control = Class.forName("android.view.SurfaceControl")
        private val token = control.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, "thor-capture-record", false) as IBinder

        init {
            transaction {
                control.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(null, token, Surface(source.texture))
                project(source.screen)
                control.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType).invoke(null, token, source.screen.layerStack)
            }
        }

        override fun turn(now: Screen) = transaction { project(now) }

        override fun close() {
            control.getMethod("destroyDisplay", IBinder::class.java).invoke(null, token)
        }

        private fun transaction(block: () -> Unit) {
            control.getMethod("openTransaction").invoke(null)
            try {
                block()
            } finally {
                control.getMethod("closeTransaction").invoke(null)
            }
        }

        private fun project(now: Screen) {
            val turns = quarterTurns(now.rotation, source.screen.landscape)
            val sideways = turns % 2 == 1
            val area = Rect(0, 0, if (sideways) source.area.height() else source.area.width(), if (sideways) source.area.width() else source.area.height())
            control.getMethod("setDisplayProjection", IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java)
                .invoke(null, token, turns, Rect(0, 0, now.width, now.height), area)
        }
    }

    /**
     * Android 14 and later: a virtual display that mirrors the screen. It always shows the screen upright and adds bars when the
     * shape differs, so it takes the screen's own shape and the drawing turns it. No refresh rate is requested: the mirror would then
     * copy only at fixed refreshes and miss the pictures of a game that draws at the others.
     */
    @RequiresApi(34)
    private class DisplayMirror(private val source: Source, context: Context, private val scale: Float) : Mirror {
        private fun scaled(v: Int) = (v * scale).roundToInt()

        private val display = source.screen.let { screen ->
            source.show(screen, scaled(screen.width), scaled(screen.height))
            val config = VirtualDisplayConfig.Builder("thor-capture-record", scaled(screen.width), scaled(screen.height), DENSITY)
                .setFlags(DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR)
                .setSurface(Surface(source.texture))
            config.javaClass.getMethod("setDisplayIdToMirror", Int::class.javaPrimitiveType).invoke(config, screen.id)
            context.getSystemService(DisplayManager::class.java).createVirtualDisplay(config.build()) ?: error("virtual display")
        }

        init {
            // a still screen sometimes sends no first picture, and attaching the surface again, once seen gone, asks for it
            var tries = 0
            while (!pictured() && tries++ < 5) {
                val surface = display.surface
                display.surface = null
                Thread.sleep(50)
                display.surface = surface
            }
        }

        private fun pictured(): Boolean {
            val until = System.nanoTime() + 200_000_000L
            while (source.fresh.get() == 0 && System.nanoTime() < until) Thread.sleep(5)
            return source.fresh.get() > 0
        }

        override fun turn(now: Screen) {
            source.show(now, scaled(now.width), scaled(now.height))
            display.resize(scaled(now.width), scaled(now.height), DENSITY)
        }

        override fun close() = display.release()
    }

    private class Source(val screen: Screen, val id: Int, val area: Rect, handler: Handler, arrived: Semaphore) {
        var rotation = screen.rotation
        var drawn = 0
        val fresh = AtomicInteger()

        /** When the first of the [fresh] pictures came. */
        @Volatile var came = 0L
            private set
        val texture = SurfaceTexture(id).apply {
            setDefaultBufferSize(area.width(), area.height())
            setOnFrameAvailableListener({
                if (fresh.get() == 0) came = System.nanoTime()
                fresh.incrementAndGet()
                arrived.release()
            }, handler)
        }
        val matrix = FloatArray(16)

        /** The clockwise quarter turns still to be made when drawing. */
        var turns = 0
            private set

        /** Takes upright pictures of this size from the screen as it is [now]. */
        fun show(now: Screen, width: Int, height: Int) {
            texture.setDefaultBufferSize(width, height)
            turns = quarterTurns(now.rotation, screen.landscape)
        }
    }

    private class Gl(surface: Surface) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val window: android.opengl.EGLSurface
        private val matrixAt: Int

        init {
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val wanted = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* recordable */, 1, EGL14.EGL_NONE,
            )
            EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0)
            val context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "egl" }

            val program = GLES20.glCreateProgram()
            fun shader(type: Int, code: String) = GLES20.glCreateShader(type).also {
                GLES20.glShaderSource(it, code)
                GLES20.glCompileShader(it)
                GLES20.glAttachShader(program, it)
            }
            shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 p; attribute vec4 t; uniform mat4 m; varying vec2 v; void main() { gl_Position = p; v = (m * t).xy; }")
            shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES s; varying vec2 v; void main() { gl_FragColor = texture2D(s, v); }")
            GLES20.glLinkProgram(program)
            GLES20.glUseProgram(program)
            attribute(program, "p", floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            attribute(program, "t", floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
            matrixAt = GLES20.glGetUniformLocation(program, "m")
        }

        private fun attribute(program: Int, name: String, values: FloatArray) {
            val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(values).position(0)
            val at = GLES20.glGetAttribLocation(program, name)
            GLES20.glEnableVertexAttribArray(at)
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, buffer)
        }

        fun texture(): Int {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            return ids[0]
        }

        fun draw(sources: List<Source>, time: Long) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            for (source in sources) {
                source.texture.getTransformMatrix(source.matrix)
                Matrix.translateM(source.matrix, 0, 0.5f, 0.5f, 0f)
                Matrix.rotateM(source.matrix, 0, 90f * source.turns, 0f, 0f, 1f)
                Matrix.translateM(source.matrix, 0, -0.5f, -0.5f, 0f)
                GLES20.glViewport(source.area.left, source.area.top, source.area.width(), source.area.height())
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source.id)
                GLES20.glUniformMatrix4fv(matrixAt, 1, false, source.matrix, 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
            EGLExt.eglPresentationTimeANDROID(display, window, time)
            EGL14.eglSwapBuffers(display, window)
        }
    }

    /** Any will do: a mirror lays nothing out. */
    private const val DENSITY = 160
    private const val SHELL = "com.android.shell"
    private const val SAMPLES = 48_000
    private const val FRAMES = 1024

    private fun systemContext(): Context = Class.forName("android.app.ActivityThread").let { type ->
        val main = type.getMethod("currentActivityThread").invoke(null) ?: type.getMethod("systemMain").invoke(null)
        val system = type.getMethod("getSystemContext").invoke(main) as Context
        if (Process.myUid() != Process.SHELL_UID) return system
        val shell = ShellContext(system)
        // the playback record asks the process, not a context, who it is
        val attach = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
        val application = Application().also { attach.invoke(it, shell) }
        type.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(main, application)
        shell
    }

    /** The adb shell may only speak for its own package, never for the system. */
    private class ShellContext(system: Context) : ContextWrapper(system.createPackageContext(SHELL, 0)) {
        override fun getOpPackageName() = SHELL
        override fun getAttributionSource() = AttributionSource.Builder(Process.SHELL_UID).setPackageName(SHELL).build()
    }

    private fun recordAudio(device: AudioRecord?, mic: AudioRecord?, sink: Sink) {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLES, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES * 4)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val drain = thread { guard { drain(codec, sink) } }
        device?.startRecording()
        mic?.startRecording()

        val stereo = ShortArray(FRAMES * 2)
        val mono = ShortArray(FRAMES)
        val start = System.nanoTime() / 1000
        var frames = 0L
        var played = 0
        var heard = 0
        while (true) {
            val end = stop.get()
            val got = device?.read(stereo, 0, stereo.size) ?: mic!!.read(mono, 0, FRAMES)
            if (got < 0) error("audio read $got")
            val read = if (device != null) got / 2 else got
            if (device != null) played = loudest(stereo, got, played)
            if (mic != null) {
                val spoken = if (device == null) read else mic.read(mono, 0, read, AudioRecord.READ_NON_BLOCKING)
                heard = loudest(mono, spoken, heard)
                if (device == null) stereo.fill(0)
                for (i in 0 until maxOf(spoken, 0)) for (ch in 0..1) {
                    stereo[i * 2 + ch] = (stereo[i * 2 + ch] + mono[i]).coerceIn(-32768, 32767).toShort()
                }
            }
            val index = codec.dequeueInputBuffer(-1)
            val buffer = codec.getInputBuffer(index)!!.order(ByteOrder.nativeOrder())
            buffer.clear()
            buffer.asShortBuffer().put(stereo, 0, read * 2)
            codec.queueInputBuffer(index, 0, read * 4, start + frames * 1_000_000 / SAMPLES, if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
            frames += read
            if (end) break
        }
        device?.stop()
        mic?.stop()
        drain.join(4000)
        note("loudest of 32768: " + listOfNotNull(device?.let { "apps $played" }, mic?.let { "microphone $heard" }).joinToString())
    }

    private fun microphone(context: Context): AudioRecord = AudioRecord.Builder()
        .setContext(context)
        .setAudioSource(MediaRecorder.AudioSource.MIC)
        .setAudioFormat(audioFormat(AudioFormat.CHANNEL_IN_MONO))
        .setBufferSizeInBytes(SAMPLES)
        .build()

    private fun audioFormat(channels: Int) = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(SAMPLES)
        .setChannelMask(channels)
        .build()

    /** Captures what apps play while it keeps coming out of the speaker (hidden `AudioPolicy` loopback-render). */
    private fun playbackRecord(context: Context): AudioRecord {
        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilder = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilder = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilder = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val int = Int::class.javaPrimitiveType

        val rules = ruleBuilder.getConstructor().newInstance()
        for (usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
            val attributes = AudioAttributes.Builder().setUsage(usage).build()
            ruleBuilder.getMethod("addRule", AudioAttributes::class.java, int).invoke(rules, attributes, 1)
        }
        val mixes = mixBuilder.getConstructor(ruleClass).newInstance(ruleBuilder.getMethod("build").invoke(rules))
        mixBuilder.getMethod("setFormat", AudioFormat::class.java).invoke(mixes, audioFormat(AudioFormat.CHANNEL_IN_STEREO))
        mixBuilder.getMethod("setRouteFlags", int).invoke(mixes, 3)
        val mix = mixBuilder.getMethod("build").invoke(mixes)
        val policies = policyBuilder.getConstructor(Context::class.java).newInstance(context)
        policyBuilder.getMethod("addMix", mixClass).invoke(policies, mix)
        val policy = policyBuilder.getMethod("build").invoke(policies)
        val status = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", policyClass)
            .apply { isAccessible = true }.invoke(null, policy) as Int
        check(status == 0) { "audio policy $status" }
        return policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix) as AudioRecord
    }
}
