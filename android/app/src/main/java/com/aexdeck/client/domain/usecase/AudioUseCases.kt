package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.AudioRepository
import javax.inject.Inject

class GetAudioStateUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(): MacroResult = audioRepository.getAudio()
}

class RefreshAudioStateUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(): MacroResult = audioRepository.refreshAudio()
}

class SetDefaultSinkUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(sinkName: String, moveStreams: Boolean = true): MacroResult =
    audioRepository.setDefaultSink(sinkName = sinkName, moveStreams = moveStreams)
}

class SetDefaultSourceUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(sourceName: String, moveStreams: Boolean = true): MacroResult =
    audioRepository.setDefaultSource(sourceName = sourceName, moveStreams = moveStreams)
}

class SetMicVolumeUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(volume: Int): MacroResult =
    audioRepository.setMicVolume(volume)
}

class ToggleMicMuteUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(): MacroResult = audioRepository.toggleMicMute()
}

class SetAppVolumeUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(streamId: Int, volume: Int): MacroResult =
    audioRepository.setAppVolume(streamId = streamId, volume = volume)
}

class SetAppMuteUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(streamId: Int, muted: Boolean): MacroResult =
    audioRepository.setAppMute(streamId = streamId, muted = muted)
}

class MoveAppSinkUseCase @Inject constructor(
  private val audioRepository: AudioRepository,
) {
  suspend operator fun invoke(streamId: Int, sinkName: String): MacroResult =
    audioRepository.moveAppSink(streamId = streamId, sinkName = sinkName)
}
