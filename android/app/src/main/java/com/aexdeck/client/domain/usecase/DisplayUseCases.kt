package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.DisplayRepository
import com.aexdeck.client.domain.repository.PreferencesRepository
import javax.inject.Inject

class GetDisplayStateUseCase @Inject constructor(
  private val displayRepository: DisplayRepository,
) {
  suspend operator fun invoke(): MacroResult = displayRepository.getDisplay()
}

class RefreshDisplayStateUseCase @Inject constructor(
  private val displayRepository: DisplayRepository,
) {
  suspend operator fun invoke(): MacroResult = displayRepository.refreshDisplay()
}

class SetDisplayBrightnessUseCase @Inject constructor(
  private val displayRepository: DisplayRepository,
) {
  suspend operator fun invoke(displayId: String, brightness: Int): MacroResult =
    displayRepository.setDisplayBrightness(displayId = displayId, brightness = brightness)
}

class SetAllDisplaysBrightnessUseCase @Inject constructor(
  private val displayRepository: DisplayRepository,
) {
  suspend operator fun invoke(brightness: Int): MacroResult =
    displayRepository.setAllBrightness(brightness = brightness)
}

class SetNightLightUseCase @Inject constructor(
  private val displayRepository: DisplayRepository,
) {
  suspend operator fun invoke(
    enabled: Boolean? = null,
    temperature: Int? = null,
  ): MacroResult = displayRepository.setNightLight(enabled = enabled, temperature = temperature)
}

class SetLinkDisplaysUseCase @Inject constructor(
  private val preferencesRepository: PreferencesRepository,
) {
  suspend operator fun invoke(enabled: Boolean) = preferencesRepository.setLinkDisplays(enabled)
}
