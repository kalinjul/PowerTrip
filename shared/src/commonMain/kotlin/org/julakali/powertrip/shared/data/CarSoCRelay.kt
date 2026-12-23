package org.julakali.powertrip.shared.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import org.julakali.powertrip.shared.domain.EnergyState
import org.julakali.powertrip.shared.domain.SoCSource
import org.julakali.powertrip.shared.domain.SoCSourceKind

/** Hands the charge level a car session measures to the phone's feature, for as long as that session runs. */
class CarSoCRelay : SoCSource {

    private val reported = MutableStateFlow<EnergyState?>(null)

    override val kind: SoCSourceKind = SoCSourceKind.CAR_HARDWARE

    override val energy: Flow<EnergyState?> = reported

    /** [source], also handing each level it reports to the phone. */
    fun relaying(source: SoCSource): SoCSource = object : SoCSource {
        override val kind = source.kind
        override val energy = source.energy.onEach { reported.value = it }
    }

    /** The car session ended. */
    fun disconnected() {
        reported.value = null
    }
}
