package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.WindowsRepository
import javax.inject.Inject

class GetWindowsUseCase @Inject constructor(
  private val windowsRepository: WindowsRepository,
) {
  suspend operator fun invoke(): MacroResult = windowsRepository.getWindows()
}

class FocusWindowUseCase @Inject constructor(
  private val windowsRepository: WindowsRepository,
) {
  suspend operator fun invoke(windowId: String): MacroResult = windowsRepository.focusWindow(windowId)
}
