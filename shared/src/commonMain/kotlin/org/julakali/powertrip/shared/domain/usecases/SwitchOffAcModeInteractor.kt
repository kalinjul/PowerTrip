package org.julakali.powertrip.shared.domain.usecases

import kotlinx.coroutines.flow.first
import org.julakali.powertrip.shared.domain.Interactor
import org.julakali.powertrip.shared.domain.PreferencesRepository

/** AC mode is for looking around nearby; a drive charges fast. Stöbermodus stays as it is. */
class SwitchOffAcModeInteractor(
    private val preferences: PreferencesRepository,
    private val updateChargeFilters: UpdateChargeFiltersInteractor,
) : Interactor<Unit, Unit>() {

    override suspend fun doWork(params: Unit) {
        val filters = preferences.chargeFilters.first()
        if (filters.slowMode) updateChargeFilters(UpdateChargeFiltersInteractor.Params(filters.copy(slowMode = false))).getOrThrow()
    }
}
