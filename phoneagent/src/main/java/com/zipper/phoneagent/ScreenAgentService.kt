package com.zipper.phoneagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong

class ScreenAgentService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var runJob: Job? = null
    private val lastFrameAt = AtomicLong(0L)
    private var displayWidth = 0
    private var displayHeight = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = intent ?: return START_NOT_STICKY
        when (command.action) {
            ACTION_STOP -> stopSession()
            ACTION_RUN_TASK -> startTask(command.getStringExtra(EXTRA_TASK).orEmpty())
            ACTION_START_CAPTURE -> startCapture(command)
            ACTION_APPROVE -> { ApprovalGate.resolve(true); cancelApprovalNotification() }
            ACTION_DECLINE -> { ApprovalGate.resolve(false); cancelApprovalNotification() }
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent) {
        if (AgentSession.isCapturing.value) return
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("Screen share is active. Tap Stop to end."))
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (data == null) {
            AgentSession.status("Screen capture permission was not received.")
            stopSelf()
            return
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    runJob?.cancel()
                    stopCaptureResources()
                    stopForeground(true)
                    AgentSession.status("Screen sharing stopped by Android or the user.")
                    stopSelf()
                }
            }, Handler(Looper.getMainLooper()))
            startFrameReader()
            AgentSession.capture(true)
            AgentSession.status("Screen is being shared. Add a task and run the agent.")
        } catch (error: Exception) {
            AgentSession.status("Could not start screen capture: ${error.message ?: "unknown error"}")
            stopSession()
        }
    }

    private fun startFrameReader() {
        val metrics = realDisplayMetrics()
        displayWidth = metrics.widthPixels.coerceAtLeast(1)
        displayHeight = metrics.heightPixels.coerceAtLeast(1)
        val captureSize = scaledCaptureSize(displayWidth, displayHeight)
        imageReader = createReader(captureSize.first, captureSize.second)
        virtualDisplay = projection?.createVirtualDisplay(
            "ZipperPhoneAgent",
            captureSize.first,
            captureSize.second,
            metrics.densityDpi.coerceAtLeast(1),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
        val manager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != android.view.Display.DEFAULT_DISPLAY) return
                val updated = realDisplayMetrics()
                val width = updated.widthPixels.coerceAtLeast(1)
                val height = updated.heightPixels.coerceAtLeast(1)
                if (width == displayWidth && height == displayHeight) return
                val oldReader = imageReader
                val captureSize = scaledCaptureSize(width, height)
                val newReader = createReader(captureSize.first, captureSize.second)
                imageReader = newReader
                displayWidth = width
                displayHeight = height
                virtualDisplay?.resize(captureSize.first, captureSize.second, updated.densityDpi.coerceAtLeast(1))
                virtualDisplay?.setSurface(newReader.surface)
                oldReader?.setOnImageAvailableListener(null, null)
                runCatching { oldReader?.close() }
            }
        }
        displayListener?.let { manager.registerDisplayListener(it, Handler(Looper.getMainLooper())) }
    }

    private fun scaledCaptureSize(width: Int, height: Int): Pair<Int, Int> {
        val scaledWidth = minOf(MAX_FRAME_WIDTH, width)
        val scaledHeight = (height * (scaledWidth.toFloat() / width)).toInt().coerceAtLeast(1)
        return scaledWidth to scaledHeight
    }

    @Suppress("DEPRECATION")
    private fun realDisplayMetrics(): DisplayMetrics = DisplayMetrics().also { metrics ->
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
    }

    private fun createReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).also { reader ->
            reader.setOnImageAvailableListener({ source ->
                val now = System.currentTimeMillis()
                if (now - lastFrameAt.get() < FRAME_INTERVAL_MS) {
                    source.acquireLatestImage()?.close()
                    return@setOnImageAvailableListener
                }
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                lastFrameAt.set(now)
                serviceScope.launch(Dispatchers.Default) {
                    try { encodeFrame(image) } catch (error: Exception) {
                        AgentSession.status("Frame processing failed: ${error.message ?: "unknown error"}")
                    } finally { image.close() }
                }
            }, Handler(Looper.getMainLooper()))
        }

    private fun encodeFrame(image: Image) {
        val plane = image.planes.firstOrNull() ?: return
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val paddedWidth = (rowStride / pixelStride).coerceAtLeast(image.width)
        val buffer = plane.buffer
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = if (paddedWidth != image.width) {
            Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
        } else padded
        val outputWidth = minOf(MAX_FRAME_WIDTH, cropped.width)
        val outputHeight = (cropped.height * (outputWidth.toFloat() / cropped.width)).toInt().coerceAtLeast(1)
        val scaled = if (outputWidth != cropped.width) Bitmap.createScaledBitmap(cropped, outputWidth, outputHeight, true) else cropped
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        val bytes = out.toByteArray()
        AgentSession.frame(ScreenFrame(bytes, outputWidth, outputHeight))
        if (scaled !== cropped) scaled.recycle()
        cropped.recycle()
    }

    private fun startTask(task: String) {
        if (task.isBlank()) {
            AgentSession.status("Type a task before starting.")
            return
        }
        if (!AgentSession.isCapturing.value) {
            AgentSession.status("Start screen sharing before running a task.")
            return
        }
        if (!AgentAccessibilityService.isEnabled()) {
            AgentSession.status("Enable Phone Agent Screen Control in Android Accessibility settings first.")
            return
        }
        if (!AgentPreferences.hasApiKey(this)) {
            AgentSession.status("Add your BYOK API key in Settings first.")
            return
        }
        if (runJob?.isActive == true) return
        AgentSession.updateInstruction(task)
        runJob = serviceScope.launch {
            AgentSession.running(true)
            var previous = "Beginning task."
            var previousFrame: ScreenFrame? = null
            var lastActionKey: String? = null
            var lastActionTree: String? = null
            var repeatedNoProgress = 0
            try {
                for (step in 1..MAX_STEPS) {
                    AgentSession.status("Observing screen · step $step of $MAX_STEPS")
                    val frame = AgentSession.latestFrame.first { it != null && it !== previousFrame }!!
                    previousFrame = frame
                    val tree = AgentAccessibilityService.tree()
                    if (lastActionKey != null && lastActionTree == tree &&
                        (lastActionKey.startsWith("tap:") || lastActionKey.startsWith("scroll:"))) {
                        repeatedNoProgress++
                        if (repeatedNoProgress >= 2) {
                            AgentSession.status("Paused: repeated actions did not change the accessible screen. Take over or retry manually.")
                            break
                        }
                    } else repeatedNoProgress = 0
                    val currentTask = AgentSession.instruction.value.ifBlank { task }
                    val action = AgentModel.nextAction(this@ScreenAgentService, currentTask, step, previous, frame, tree)
                    if (action.action == "done") {
                        AgentSession.status("Finished: ${action.reason.ifBlank { "task complete" }}")
                        break
                    }
                    if (action.needsApproval()) {
                        AgentSession.status("Approval needed: ${action.description()}")
                        postApprovalNotification(action)
                        val approved = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { ApprovalGate.request(action) } == true
                        cancelApprovalNotification()
                        if (!approved) {
                            AgentSession.status("Paused. You declined the action; no further actions were taken.")
                            break
                        }
                    }
                    AgentSession.status("${action.description()}${action.reason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}")
                    val controller = AgentAccessibilityService.current()
                        ?: error("Accessibility service disconnected.")
                    val ok = when (action.action.lowercase()) {
                        "tap" -> {
                            if (action.x != null && action.y != null &&
                                (action.x !in 0..frame.width || action.y !in 0..frame.height)) {
                                AgentSession.status("Stopped: model returned off-screen coordinates.")
                                break
                            }
                            val x = action.x?.let { it * displayWidth / frame.width }
                            val y = action.y?.let { it * displayHeight / frame.height }
                            controller.tap(action.target, x, y)
                        }
                        "type" -> {
                            val secretPattern = Regex("(?i)password|passcode|one.?time|verification code|OTP")
                            if (secretPattern.containsMatchIn(action.target) || secretPattern.containsMatchIn(action.text)) {
                                AgentSession.status("Stopped: the requested text appears to be a credential or verification code.")
                                break
                            }
                            controller.type(action.target, action.text)
                        }
                        "scroll" -> controller.scroll(action.direction, action.target)
                        "back" -> controller.back()
                        "wait" -> { delay(900); true }
                        else -> {
                            AgentSession.status("Stopped: model returned an unsupported action.")
                            break
                        }
                    }
                    if (!ok) {
                        previous = "The action was not applied. Re-observe the screen and choose a safer next action."
                        AgentSession.status("Action did not apply; re-checking the screen.")
                    } else {
                        previous = "Action completed. Verify the new screen before proceeding."
                    }
                    lastActionKey = "${action.action}:${action.target}:${action.x}:${action.y}"
                    lastActionTree = tree
                    delay(AFTER_ACTION_DELAY_MS)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AgentSession.status("Agent stopped: ${error.message ?: error.javaClass.simpleName}")
            } finally {
                AgentSession.running(false)
                runJob = null
            }
        }
    }

    private fun stopSession() {
        runJob?.cancel()
        stopCaptureResources()
        stopForeground(true)
        stopSelf()
        AgentSession.status("Session stopped.")
    }

    private fun stopCaptureResources() {
        AgentSession.capture(false)
        AgentSession.frame(null)
        displayListener?.let { listener ->
            runCatching { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(listener) }
        }
        displayListener = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() }
        imageReader = null
        val oldProjection = projection
        projection = null
        runCatching { oldProjection?.stop() }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Phone Agent session", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(APPROVAL_CHANNEL_ID, "Phone Agent approvals", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                description = "One-time approval prompts for actions requested by the phone agent"
            })
        }
    }

    private fun postApprovalNotification(action: AgentAction) {
        val allow = PendingIntent.getService(
            this, 2, Intent(this, ScreenAgentService::class.java).setAction(ACTION_APPROVE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val decline = PendingIntent.getService(
            this, 3, Intent(this, ScreenAgentService::class.java).setAction(ACTION_DECLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, APPROVAL_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Phone Agent needs your approval")
            .setContentText(action.description() + action.reason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText("${action.description()}\n${action.reason}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_view, "Allow once", allow)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Reject", decline)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(APPROVAL_NOTIFICATION_ID, notification)
    }

    private fun cancelApprovalNotification() {
        getSystemService(NotificationManager::class.java).cancel(APPROVAL_NOTIFICATION_ID)
    }

    private fun stopPendingIntent(): PendingIntent = PendingIntent.getService(
        this, 1, Intent(this, ScreenAgentService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun notification(text: String): Notification {
        val stopIntent = Intent(this, ScreenAgentService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Zipper Phone Agent")
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        runJob?.cancel()
        stopCaptureResources()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_CAPTURE = "com.zipper.phoneagent.START_CAPTURE"
        const val ACTION_RUN_TASK = "com.zipper.phoneagent.RUN_TASK"
        const val ACTION_STOP = "com.zipper.phoneagent.STOP"
        const val ACTION_APPROVE = "com.zipper.phoneagent.APPROVE"
        const val ACTION_DECLINE = "com.zipper.phoneagent.DECLINE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_TASK = "task"
        private const val CHANNEL_ID = "phone_agent_session"
        private const val APPROVAL_CHANNEL_ID = "phone_agent_approval"
        private const val NOTIFICATION_ID = 2809
        private const val APPROVAL_NOTIFICATION_ID = 2810
        private const val APPROVAL_TIMEOUT_MS = 60_000L
        private const val MAX_STEPS = 15
        private const val MAX_FRAME_WIDTH = 768
        private const val JPEG_QUALITY = 62
        private const val FRAME_INTERVAL_MS = 800L
        private const val AFTER_ACTION_DELAY_MS = 650L

        fun startCapture(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenAgentService::class.java)
                .setAction(ACTION_START_CAPTURE)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun runTask(context: Context, task: String) {
            context.startService(Intent(context, ScreenAgentService::class.java)
                .setAction(ACTION_RUN_TASK).putExtra(EXTRA_TASK, task))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenAgentService::class.java).setAction(ACTION_STOP))
        }
    }
}
