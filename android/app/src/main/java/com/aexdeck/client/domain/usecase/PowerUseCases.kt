package com.aexdeck.client.domain.usecase

import com.aexdeck.client.domain.model.FanMode
import com.aexdeck.client.domain.model.MacroResult
import com.aexdeck.client.domain.model.PowerProfile
import com.aexdeck.client.domain.model.SystemPowerAction
import com.aexdeck.client.domain.repository.PowerRepository
import javax.inject.Inject

class GetPowerStateUseCase @Inject constructor(
  private val powerRepository: PowerRepository,
) {
  suspend operator fun invoke(): MacroResult = powerRepository.getPower()
}

class RefreshPowerStateUseCase @Inject constructor(
  private val powerRepository: PowerRepository,
) {
  suspend operator fun invoke(): MacroResult = powerRepository.refreshPower()
}

class SetPowerProfileUseCase @Inject constructor(
  private val powerRepository: PowerRepository,
) {
  suspend operator fun invoke(profile: PowerProfile): MacroResult = powerRepository.setPowerProfile(profile)
}

class SetFanModeUseCase @Inject constructor(
  private val powerRepository: PowerRepository,
) {
  suspend operator fun invoke(mode: FanMode): MacroResult = powerRepository.setFanMode(mode)
}

class ExecutePowerActionUseCase @Inject constructor(
  private val powerRepository: PowerRepository,
) {
  suspend operator fun invoke(action: SystemPowerAction): MacroResult = powerRepository.executePowerAction(action)
}
