package com.ucp.client.domain.usecase

import com.ucp.client.domain.model.FanMode
import com.ucp.client.domain.model.MacroResult
import com.ucp.client.domain.model.PowerProfile
import com.ucp.client.domain.model.SystemPowerAction
import com.ucp.client.domain.repository.PowerRepository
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
