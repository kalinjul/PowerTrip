package org.julakali.powertrip.shared.domain.usecases

import org.julakali.powertrip.shared.domain.CommittedTrip
import org.julakali.powertrip.shared.domain.Interactor
import org.julakali.powertrip.shared.domain.TripRepository

/** Takes an ended trip back up as it was: the driver ended it by mistake. */
class RestoreTripInteractor(
    private val trips: TripRepository,
) : Interactor<CommittedTrip, Unit>() {

    override suspend fun doWork(params: CommittedTrip) {
        trips.update { it.replanned(params) }
    }
}
