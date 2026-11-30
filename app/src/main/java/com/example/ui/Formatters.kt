package com.example.ui

import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {

  fun formatCurrencyFromCents(cents: Long): String {
    val amount = cents / 100.0
    val nf = NumberFormat.getNumberInstance(Locale.US).apply {
      minimumFractionDigits = 2
      maximumFractionDigits = 2
    }
    return "KES ${nf.format(amount)}"
  }

  fun formatEpochDateTime(epochMs: Long): String {
    if (epochMs <= 0L) return "Not scheduled"
    val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
    return sdf.format(Date(epochMs))
  }

  fun formatShortTime(epochMs: Long): String {
    if (epochMs <= 0L) return "--:--"
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(epochMs))
  }

  fun formatCountdown(remainingMs: Long): String {
    if (remainingMs == Long.MAX_VALUE) return "No Active Timer"
    if (remainingMs <= 0L) return "00h 00m 00s (Due)"
    val totalSec = remainingMs / 1000L
    val days = totalSec / 86400L
    val hours = (totalSec % 86400L) / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (days > 0) {
      "%dd %02dh %02dm %02ds".format(Locale.US, days, hours, mins, secs)
    } else {
      "%02dh %02dm %02ds".format(Locale.US, hours, mins, secs)
    }
  }
}
