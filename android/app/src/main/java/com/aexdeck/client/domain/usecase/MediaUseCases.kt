package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.MediaArtwork
import com.aexdeck.client.domain.repository.MediaRepository
import javax.inject.Inject

class RefreshMediaUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(): MacroResult = mediaRepository.refreshMedia()
}

class ToggleMediaPlayPauseUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(): MacroResult = mediaRepository.playPause()
}

class MediaNextUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(): MacroResult = mediaRepository.next()
}

class MediaPreviousUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(): MacroResult = mediaRepository.previous()
}

class MediaSeekRelativeUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(offsetUs: Long): MacroResult = mediaRepository.seekRelative(offsetUs)
}

class SelectMediaPlayerUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(playerId: String): MacroResult = mediaRepository.selectPlayer(playerId)
}

class GetMediaArtworkUseCase @Inject constructor(
  private val mediaRepository: MediaRepository,
) {
  suspend operator fun invoke(artworkId: String): MediaArtwork? = mediaRepository.getArtwork(artworkId)
}
