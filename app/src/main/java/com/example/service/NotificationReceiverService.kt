package com.example.service

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.KeyguardManager
import android.os.PowerManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.example.MainActivity
import androidx.core.app.NotificationCompat
import android.graphics.PixelFormat
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.style.TextAlign
import coil.compose.AsyncImage
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import com.example.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.data.AppDatabase
import com.example.data.NotificationLog
import com.example.data.NotificationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    init {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    fun destroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

class NotificationReceiverService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var repository: NotificationRepository
    private var currentMediaPlayer: MediaPlayer? = null
    
    // Prevent duplicate processing of the same notification key or content within 2 seconds
    private val recentlyProcessed = mutableMapOf<String, Long>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        val database = AppDatabase.getDatabase(applicationContext)
        repository = NotificationRepository(database.notificationLogDao())
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return

        // Never intercept our own styled push notifications (this prevents duplicates and infinite loops)
        if (sbn.id == 9999) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sbn.notification?.channelId == "denden_push_channel") {
            return
        }

        val prefs = getSharedPreferences("denden_prefs", Context.MODE_PRIVATE)
        val isServiceEnabled = prefs.getBoolean("service_enabled", true)
        if (!isServiceEnabled) return

        val packageName = sbn.packageName
        val extras = sbn.notification.extras
        val title = extras.getString("android.title") ?: extras.getCharSequence("android.title")?.toString() ?: "Sem Título"
        val text = extras.getCharSequence("android.text")?.toString() ?: "Sem Conteúdo"

        // Ignore standard silent system notifications to avoid visual clutter
        if (packageName == "android" || packageName.contains("systemui")) {
            return
        }

        // Avoid infinite feedback loops for our own persistent notifications,
        // but DO allow our test notifications to trigger!
        val isTestNotif = sbn.notification.category == "test_category" || 
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sbn.notification.channelId == "notipop_test_channel")
        if (packageName == applicationContext.packageName && !isTestNotif) {
            return
        }

        // Deduplication Logic: Ignore if we have already processed this same notification in the last 2 seconds
        val signature = "$packageName|$title|$text"
        val now = System.currentTimeMillis()
        val lastProcessedTime = recentlyProcessed[signature]
        if (lastProcessedTime != null && (now - lastProcessedTime) < 2000L) {
            return
        }
        recentlyProcessed[signature] = now

        // Clean up stale entries older than 10 seconds to avoid memory leak
        val iterator = recentlyProcessed.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value > 10000L) {
                iterator.remove()
            }
        }

        // We cancel the original notification to avoid duplicate notifications (não mandar notificação duplicada)
        try {
            cancelNotification(sbn.key)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        serviceScope.launch {
            val logId = repository.insert(
                NotificationLog(
                    packageName = packageName,
                    title = title,
                    text = text,
                    status = "INTERCEPTED"
                )
            )

            // Play the looping "denden" alert sound
            playAlertSound(this@NotificationReceiverService)

            // Check if device is locked or screen is off (Locked Screen)
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val isLocked = keyguardManager.isKeyguardLocked
            val isScreenOn = powerManager.isInteractive

            if (isLocked || !isScreenOn) {
                // SCREEN IS LOCKED or OFF: Turn the screen on (wake lock), then show push notification
                try {
                    val wakeLock = powerManager.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "DenDenPush:WakeLock"
                    )
                    wakeLock.acquire(5000L) // Keep screen on for 5 seconds
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                showStyledPushNotification(logId, title, text)
            } else {
                // SCREEN IS UNLOCKED: Show overlay popup
                if (Settings.canDrawOverlays(this@NotificationReceiverService)) {
                    showOverlay(sbn, logId, packageName, title, text)
                } else {
                    // Fallback to push if overlay permission is not granted
                    showStyledPushNotification(logId, title, text)
                }
            }
        }
    }

    private fun adjustBitmapForNotification(src: Bitmap): Bitmap {
        val srcWidth = src.width
        val srcHeight = src.height
        
        // Target canvas of 2:1 ratio (width: 2 * height) for standard system notification area
        val targetHeight = srcHeight
        val targetWidth = srcHeight * 2
        
        val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        
        val left = (targetWidth - srcWidth) / 2f
        val top = 0f
        
        canvas.drawBitmap(src, left, top, null)
        return output
    }

    private fun showStyledPushNotification(logId: Long, title: String, text: String) {
        val context = this
        
        // seenPendingIntent
        val seenIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = "com.example.ACTION_SEEN"
            putExtra("log_id", logId)
            putExtra("notif_id", 9999)
        }
        val seenPendingIntent = PendingIntent.getBroadcast(
            context,
            1,
            seenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // ignorePendingIntent
        val ignoreIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = "com.example.ACTION_IGNORE"
            putExtra("log_id", logId)
            putExtra("notif_id", 9999)
        }
        val ignorePendingIntent = PendingIntent.getBroadcast(
            context,
            2,
            ignoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // deletePendingIntent (when notification is swiped away)
        val deleteIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = "com.example.ACTION_IGNORE"
            putExtra("log_id", logId)
            putExtra("notif_id", 9999)
        }
        val deletePendingIntent = PendingIntent.getBroadcast(
            context,
            3,
            deleteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // contentIntent (when notification is clicked itself)
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Decode PNG image
        val rawBitmap = try {
            BitmapFactory.decodeResource(context.resources, com.example.R.drawable.denden_mushi)
        } catch (e: Exception) {
            null
        }

        val bitmap = rawBitmap?.let { adjustBitmapForNotification(it) }

        // Build notification style
        val bigPictureStyle = NotificationCompat.BigPictureStyle()
        if (bitmap != null) {
            bigPictureStyle.bigPicture(bitmap)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                bigPictureStyle.bigLargeIcon(null as Bitmap?)
            }
        }
        bigPictureStyle.setBigContentTitle(title)
        bigPictureStyle.setSummaryText(text)

        // Create Channel if not exists (channel: "denden_push_channel")
        val channelId = "denden_push_channel"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "DenDen Push Alertas"
            val desc = "Canal de notificações estilizadas do DenDen Push"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(channelId, name, importance).apply {
                description = desc
                // We handle our own sound in MediaPlayer to allow continuous looping, 
                // so we can set notification sound to null or silent
                setSound(null, null)
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }

        // Intent that will trigger when the notification pops up / wakes lockscreen
        val fullScreenIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            4,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Build notification
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL) // Category CALL or ALARM helps keep it expanded and prominent
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // Make visible on lock screen
            .setStyle(bigPictureStyle)
            .setContentIntent(contentIntent)
            .setDeleteIntent(deletePendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .addAction(0, "Visualizado", seenPendingIntent)
            .addAction(0, "Ignorar", ignorePendingIntent)
            .setAutoCancel(true)

        if (rawBitmap != null) {
            builder.setLargeIcon(rawBitmap)
        }

        try {
            notificationManager.notify(9999, builder.build())
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun playAlertSound(context: Context) {
        try {
            stopAlertSound() // Stop any previous sound first

            val resourceId = context.resources.getIdentifier("denden", "raw", context.packageName)
            val mediaPlayer = if (resourceId != 0) {
                MediaPlayer.create(context, resourceId)
            } else {
                val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                MediaPlayer.create(context, defaultUri)
            }
            
            mediaPlayer?.let { player ->
                player.isLooping = true // Continuously loop sound until dismissed/marked read
                player.start()
                currentMediaPlayer = player
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun stopAlertSound() {
        try {
            currentMediaPlayer?.let { player ->
                if (player.isPlaying) {
                    player.stop()
                }
                player.release()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            currentMediaPlayer = null
        }
    }

    private fun showOverlay(
        sbn: StatusBarNotification,
        logId: Long,
        packageName: String,
        title: String,
        text: String
    ) {
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        // Clear all active overlays first to avoid overlapping / stacking multiple windows
        val keys = activeOverlays.keys.toList()
        for (key in keys) {
            removeOverlay(key)
        }

        val lifecycleOwner = OverlayLifecycleOwner()
        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            
            setContent {
                OverlayPopupUi(
                    packageName = packageName,
                    title = title,
                    text = text,
                    onDismiss = {
                        removeOverlay(sbn.key)
                        serviceScope.launch {
                            repository.updateStatus(logId, "IGNORED")
                        }
                    },
                    onMarkRead = {
                        try {
                            cancelNotification(sbn.key)
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                        removeOverlay(sbn.key)
                        serviceScope.launch {
                            repository.updateStatus(logId, "SEEN")
                        }
                    }
                )
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            windowManager.addView(composeView, params)
            activeOverlays[sbn.key] = Pair(composeView, lifecycleOwner)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun removeOverlay(key: String) {
        val pair = activeOverlays[key] ?: return
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            windowManager.removeView(pair.first)
            pair.second.destroy()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            activeOverlays.remove(key)
            stopAlertSound() // Stop sound loop immediately when overlay is removed
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
        serviceScope.cancel()
        val keys = activeOverlays.keys.toList()
        for (key in keys) {
            removeOverlay(key)
        }
        stopAlertSound() // Safety stop
    }

    companion object {
        var isOverlayEnabled = true
        val activeOverlays = mutableMapOf<String, Pair<View, OverlayLifecycleOwner>>()

        @Volatile
        var instance: NotificationReceiverService? = null

        fun stopAlertSoundStatic(context: Context) {
            instance?.stopAlertSound()
        }
    }
}

@Composable
fun OverlayPopupUi(
    packageName: String,
    title: String,
    text: String,
    onDismiss: () -> Unit,
    onMarkRead: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        visible = true
    }

    // High performance continuous infinite shaking/vibrating animation ("tremendo")
    val infiniteTransition = rememberInfiniteTransition(label = "shake_animation")
    
    val shakeX by infiniteTransition.animateFloat(
        initialValue = -7f,
        targetValue = 7f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 40, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shake_x"
    )

    val shakeY by infiniteTransition.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 35, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shake_y"
    )

    val shakeRotation by infiniteTransition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 45, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shake_rot"
    )

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            initialOffsetY = { -it },
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 350f)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.90f), // Exactly 90% of screen width
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top header with close button (entirely transparent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(28.dp)
                            .background(Color.Black.copy(alpha = 0.4f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Image(
                    painter = painterResource(id = R.drawable.denden_mushi),
                    contentDescription = "Alerta Pop",
                    modifier = Modifier
                        .fillMaxWidth() // Takes 100% of the 80%-width Column (which makes the image exactly 80% of the screen width!)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            translationX = shakeX
                            translationY = shakeY
                            rotationZ = shakeRotation
                        },
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Robust drop shadows so button text stands out perfectly on ANY screen background
                val textShadow = Shadow(
                    color = Color.Black.copy(alpha = 0.9f),
                    offset = Offset(2f, 2f),
                    blurRadius = 6f
                )

                // Translucent glassmorphism buttons below the image ("sem fundo também", "tipo overlay", "tipo vidro embaçado")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Left primary action: Visualizado
                    OutlinedButton(
                        onClick = onMarkRead,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.85f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.45f),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(
                            text = "Visualizado",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            style = LocalTextStyle.current.copy(shadow = textShadow)
                        )
                    }

                    // Right secondary action: Ignorar
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.45f),
                            contentColor = Color.White.copy(alpha = 0.9f)
                        ),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Text(
                            text = "Ignorar",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            style = LocalTextStyle.current.copy(shadow = textShadow)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CustomCleanGlowBell(modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier
    ) {
        val width = size.width
        val height = size.height
        
        // Concentric background halo
        drawCircle(
            color = Color(0x1F21005D),
            radius = width * 0.4f,
            center = Offset(width / 2f, height / 2f)
        )

        // Hand-drawing a minimalist vector style bell
        val bellPath = Path().apply {
            moveTo(width * 0.5f, height * 0.22f)
            cubicTo(
                width * 0.38f, height * 0.22f,
                width * 0.34f, height * 0.46f,
                width * 0.28f, height * 0.58f
            )
            lineTo(width * 0.24f, height * 0.64f)
            lineTo(width * 0.76f, height * 0.64f)
            lineTo(width * 0.72f, height * 0.58f)
            cubicTo(
                width * 0.66f, height * 0.46f,
                width * 0.62f, height * 0.22f,
                width * 0.5f, height * 0.22f
            )
            close()
        }

        // Bell Body Solid Fill (Deep gorgeous primary violet)
        drawPath(
            path = bellPath,
            color = Color(0xFF6750A4)
        )

        // Highlight stroke
        drawPath(
            path = bellPath,
            color = Color(0x33FFFFFF),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Golden bell clapper
        drawArc(
            color = Color(0xFFFFD740),
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(width * 0.44f, height * 0.64f),
            size = Size(width * 0.12f, height * 0.10f)
        )

        // Top loop
        drawCircle(
            color = Color(0xFF6750A4),
            radius = width * 0.05f,
            center = Offset(width * 0.5f, height * 0.18f),
            style = Stroke(width = 2.dp.toPx())
        )
    }
}
