package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.repository.BatteryRepository
import javax.inject.Inject

class GetBatteryStateUseCase @Inject constructor(
  private val batteryRepository: BatteryRepository,
) {
  suspend operator fun invoke(): MacroResult = batteryRepository.getBattery()
}

class RefreshBatteryStateUseCase @Inject constructor(
  private val batteryRepository: BatteryRepository,
) {
  suspend operator fun invoke(): MacroResult = batteryRepository.refreshBattery()
}
