package com.aexdeck.client.presentation.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class BannerSeverity {
  INFO,
  SUCCESS,
  ERROR,
}

data class InAppBanner(
  val id: Long,
  val message: String,
  val severity: BannerSeverity,
)

class InAppBannerController(
  private val scope: CoroutineScope,
  private val infoDurationMs: Long = DEFAULT_INFO_DURATION_MS,
  private val errorDurationMs: Long = DEFAULT_ERROR_DURATION_MS,
  private val onUpdate: (InAppBanner?) -> Unit,
) {
  private var nextId: Long = 0L
  private var currentBanner: InAppBanner? = null
  private var dismissJob: Job? = null

  fun show(
    message: String,
    severity: BannerSeverity = BannerSeverity.INFO,
  ) {
    val trimmed = message.trim()
    if (trimmed.isEmpty()) return

    dismissJob?.cancel()
    val bannerId = ++nextId
    val banner = InAppBanner(
      id = bannerId,
      message = trimmed,
      severity = severity,
    )
    currentBanner = banner
    onUpdate(banner)

    val durationMs = when (severity) {
      BannerSeverity.ERROR -> errorDurationMs
      BannerSeverity.INFO, BannerSeverity.SUCCESS -> infoDurationMs
    }
    dismissJob = scope.launch {
      delay(durationMs)
      if (currentBanner?.id == bannerId) {
        currentBanner = null
        dismissJob = null
        onUpdate(null)
      }
    }
  }

  fun dismiss() {
    dismissJob?.cancel()
    dismissJob = null
    if (currentBanner != null) {
      currentBanner = null
      onUpdate(null)
    }
  }

  companion object {
    const val DEFAULT_INFO_DURATION_MS = 3_000L
    const val DEFAULT_ERROR_DURATION_MS = 5_000L
  }
}
