package com.example.dpc

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.kiosk.KioskLockoutActivity

object NotificationHelper {

  private const val CHANNEL_NOTICE_ID = "z3x_notice_channel"
  private const val CHANNEL_WATCHDOG_ID = "z3x_watchdog_channel"
  private const val NOTICE_NOTIFICATION_ID = 4001
  private const val KIOSK_NOTIFICATION_ID = 4002

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return

    val noticeChannel =
      NotificationChannel(
          CHANNEL_NOTICE_ID,
          context.getString(R.string.notification_channel_notice_name),
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description = context.getString(R.string.notification_channel_notice_desc)
          setShowBadge(true)
        }

    val watchdogChannel =
      NotificationChannel(
          CHANNEL_WATCHDOG_ID,
          context.getString(R.string.notification_channel_watchdog_name),
          NotificationManager.IMPORTANCE_LOW,
        )
        .apply {
          description = context.getString(R.string.notification_channel_watchdog_desc)
        }

    manager.createNotificationChannel(noticeChannel)
    manager.createNotificationChannel(watchdogChannel)
  }

  fun showOverdueNoticeNotification(
    context: Context,
    noticeText: String,
    customerCarePhone: String,
  ) {
    ensureChannels(context)
    val manager = context.getSystemService(NotificationManager::class.java) ?: return

    val openIntent =
      PendingIntent.getActivity(
        context,
        101,
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(context, CHANNEL_NOTICE_ID)
        .setSmallIcon(android.R.drawable.ic_dialog_alert)
        .setContentTitle("Z3X Finance Payment Notice")
        .setContentText(noticeText.ifBlank { "Payment overdue. Please settle your installment." })
        .setStyle(
          NotificationCompat.BigTextStyle()
            .bigText(noticeText.ifBlank { "Payment overdue. Please settle your installment." })
        )
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setOngoing(true)
        .setAutoCancel(false)
        .setContentIntent(openIntent)

    if (customerCarePhone.isNotBlank()) {
      val callIntent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:${customerCarePhone.trim()}")).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
      val callPendingIntent =
        PendingIntent.getActivity(
          context,
          102,
          callIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      builder.addAction(android.R.drawable.ic_menu_call, "Call Customer Care", callPendingIntent)
    }

    runCatching { manager.notify(NOTICE_NOTIFICATION_ID, builder.build()) }
  }

  fun showKioskLockNotification(
    context: Context,
    contractId: String,
    customerCarePhone: String,
  ) {
    ensureChannels(context)
    val manager = context.getSystemService(NotificationManager::class.java) ?: return

    val kioskIntent =
      Intent(context, KioskLockoutActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val fullScreenPending =
      PendingIntent.getActivity(
        context,
        201,
        kioskIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(context, CHANNEL_NOTICE_ID)
        .setSmallIcon(android.R.drawable.ic_lock_lock)
        .setContentTitle("Device Restricted — Z3X Finance")
        .setContentText("Contract $contractId requires payment verification to restore access.")
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setOngoing(true)
        .setAutoCancel(false)
        .setFullScreenIntent(fullScreenPending, true)
        .setContentIntent(fullScreenPending)

    if (customerCarePhone.isNotBlank()) {
      val callIntent =
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:${customerCarePhone.trim()}")).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
      val callPending =
        PendingIntent.getActivity(
          context,
          202,
          callIntent,
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      builder.addAction(android.R.drawable.ic_menu_call, "Call Support", callPending)
    }

    runCatching { manager.notify(KIOSK_NOTIFICATION_ID, builder.build()) }
  }

  fun cancelAllAlerts(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    runCatching {
      manager.cancel(NOTICE_NOTIFICATION_ID)
      manager.cancel(KIOSK_NOTIFICATION_ID)
    }
  }
}
