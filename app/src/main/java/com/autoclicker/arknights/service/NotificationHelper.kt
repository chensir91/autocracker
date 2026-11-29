package com.autoclicker.arknights.service

import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autoclicker.arknights.R
import com.autoclicker.arknights.data.AppSettings
import com.autoclicker.arknights.data.ClickPoint
import com.autoclicker.arknights.data.ClickScheme
import com.autoclicker.arknights.data.DailyRoutine
import com.autoclicker.arknights.data.DeviceConfig
import com.autoclicker.arknights.data.OperationType
import com.autoclicker.arknights.data.SettingsManager
import com.autoclicker.arknights.ui.AdjustPointMarker
import com.autoclicker.arknights.ui.ClickFeedbackView
import com.autoclicker.arknights.ui.DraggableFrameLayout
import com.autoclicker.arknights.ui.MainActivity
import com.autoclicker.arknights.ui.PointListAdapter
import com.autoclicker.arknights.ui.RecordingOverlayView
import com.autoclicker.arknights.ui.TestClickMarkerView
import com.autoclicker.arknights.util.ClickUtils
import kotlin.random.Random

/**
 * 通知相关：前台服务通知渠道与通知构建、完成通知。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */

/**
 * 创建通知渠道
 */
internal fun FloatingWindowService.createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            FloatingWindowService.CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }
}


/**
 * 创建前台通知
 */
internal fun FloatingWindowService.createNotification(): Notification {
    val pendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
    )
    
    val statusText = when {
        isRunning -> getString(R.string.status_running)
        isPaused -> getString(R.string.status_paused)
        isRecording -> getString(R.string.status_recording)
        else -> getString(R.string.notification_content)
    }
    
    return NotificationCompat.Builder(this, FloatingWindowService.CHANNEL_ID)
        .setContentTitle(getString(R.string.notification_title))
        .setContentText(statusText)
        .setSmallIcon(android.R.drawable.ic_menu_edit)
        .setContentIntent(pendingIntent)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()
}


/**
 * 发送任务完成通知
 */
internal fun FloatingWindowService.sendCompletionNotification(cycleCount: Int) {
    val notificationManager = getSystemService(NotificationManager::class.java)
    
    val intent = Intent(this, MainActivity::class.java)
    val pendingIntent = PendingIntent.getActivity(
        this,
        0,
        intent,
        PendingIntent.FLAG_IMMUTABLE
    )
    
    val notification = NotificationCompat.Builder(this, FloatingWindowService.COMPLETION_CHANNEL_ID)
        .setContentTitle("连点器任务完成")
        .setContentText("共执行 ${cycleCount} 次循环")
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentIntent(pendingIntent)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()
    
    try {
        notificationManager.notify(FloatingWindowService.COMPLETION_NOTIFICATION_ID, notification)
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error sending completion notification", e)
    }
}


/**
 * 创建完成通知渠道
 */
internal fun FloatingWindowService.createCompletionNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            FloatingWindowService.COMPLETION_CHANNEL_ID,
            "任务完成通知",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "连点器任务完成时的通知"
        }
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)
    }
}
