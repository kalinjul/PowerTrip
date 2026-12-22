package org.julakali.powertrip.shared

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import org.julakali.powertrip.shared.data.CarSoCRelay
import org.julakali.powertrip.shared.domain.EnergyState
import org.julakali.powertrip.shared.domain.SoCSource
import org.julakali.powertrip.shared.domain.SoCSourceKind
import org.julakali.powertrip.shared.domain.VehicleRepository
import org.julakali.powertrip.shared.domain.reportedByCar
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.julakali.powertrip.shared.db.DatabaseFactory
import org.julakali.powertrip.shared.domain.Destination
import org.julakali.powertrip.shared.domain.Fix
import org.julakali.powertrip.shared.domain.LatLon
import org.julakali.powertrip.shared.domain.LocationSource
import org.julakali.powertrip.shared.domain.ReverseGeocoder
import org.julakali.powertrip.shared.domain.Network
import org.julakali.powertrip.shared.domain.NetworkRepository
import org.julakali.powertrip.shared.domain.TripRepository
import org.julakali.powertrip.shared.domain.TripState
import org.julakali.powertrip.shared.domain.TripStorage
import org.julakali.powertrip.shared.domain.VehicleCatalogRepository
import org.julakali.powertrip.shared.domain.VehiclePreset
import org.julakali.powertrip.shared.domain.usecases.StartAppInteractor
import org.julakali.powertrip.shared.domain.invoke
import org.julakali.powertrip.shared.settings.InMemoryPreferencesDataStore
import org.julakali.powertrip.shared.settings.settingsModule
import org.julakali.powertrip.shared.ui.HomeViewModel
import org.julakali.powertrip.shared.ui.PhoneSession
import org.julakali.powertrip.shared.ui.car.CarChargeNowViewModel
import org.julakali.powertrip.shared.ui.car.carSession
import org.julakali.powertrip.shared.ui.car.carUiModule
import org.julakali.powertrip.shared.ui.phoneSession
import org.julakali.powertrip.shared.ui.sharedUiModule
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/** App start is one use case, and a session (car or iOS caller) gets its own feature through a scope. */
class AppStartAndSessionsTest {

    private val location = object : LocationSource {
        override suspend fun currentFix(): Fix? = null
        override val updates: Flow<Fix> = emptyFlow()
    }

    private class CountingNetworks : NetworkRepository {
        var refreshes = 0
        override val networks: Flow<List<Network>> = MutableStateFlow(emptyList())
        override suspend fun refresh() {
            refreshes++
        }
    }

    private class CountingCatalog : VehicleCatalogRepository {
        var refreshes = 0
        override val presets: Flow<List<VehiclePreset>> = MutableStateFlow(emptyList())
        override suspend fun refresh() {
            refreshes++
        }
    }

    private class MemoryTripStorage(var state: TripState?) : TripStorage {
        override suspend fun read(): TripState? = state
        override suspend fun write(state: TripState) {
            this.state = state
        }
    }

    private fun <T> withGraph(
        networks: NetworkRepository,
        storage: TripStorage,
        catalog: VehicleCatalogRepository = CountingCatalog(),
        block: (Koin) -> T,
    ): T {
        val app = koinApplication {
            allowOverride(true)
            modules(
                settingsModule { InMemoryPreferencesDataStore() },
                module {
                    single<LocationSource> { location }
                    single<ReverseGeocoder> { ReverseGeocoder { null } }
                    single { DatabaseFactory() }
                    single<TripStorage> { storage }
                    single { BackendConfig("https://backend.invalid", "token") }
                },
                chargeStopsModule(),
                sharedUiModule(),
                carUiModule(),
                module {
                    single<NetworkRepository> { networks }
                    single<VehicleCatalogRepository> { catalog }
                },
            )
        }
        return try {
            block(app.koin)
        } finally {
            app.close()
        }
    }

    @Test
    fun `starting the app brings the stored trip back and refreshes the networks and the vehicle catalog`() {
        val networks = CountingNetworks()
        val catalog = CountingCatalog()
        val stored = TripState(destination = Destination("München", LatLon(48.137, 11.575)))

        withGraph(networks, MemoryTripStorage(stored), catalog) { koin ->
            runBlocking { koin.get<StartAppInteractor>()().getOrThrow() }

            assertEquals(stored, koin.get<TripRepository>().state.value)
            assertEquals(1, networks.refreshes)
            assertEquals(1, catalog.refreshes)
        }
    }

    @Test
    fun `a car session's view models see the session's feature, not the phone's`() {
        withGraph(CountingNetworks(), MemoryTripStorage(null)) { koin ->
            val sessionFeature = koin.get<ChargeStopsFeature>(SessionFeature) { parametersOf(location, null) }
            val session = koin.carSession(sessionFeature)

            assertNotSame(koin.get<ChargeStopsFeature>(), sessionFeature)
            assertSame(sessionFeature, session.get<ChargeStopsFeature>())
            assertSame(sessionFeature, session.get<CarChargeNowViewModel>().feature)
            session.close()
            sessionFeature.close()
        }
    }

    @Test
    fun `an ios caller's phone view models are built from one place too`() {
        withGraph(CountingNetworks(), MemoryTripStorage(null)) { koin ->
            val callerFeature = koin.get<ChargeStopsFeature>(SessionFeature) { parametersOf(location, null) }
            val session = koin.phoneSession(callerFeature)

            assertSame(callerFeature, session.get<HomeViewModel>().feature)
            assertEquals(PhoneSession, session.scopeQualifier)
            session.close()
            callerFeature.close()
        }
    }

    @Test
    fun `the phone sees the level a car session measures, and its own again once the session ends`() {
        withGraph(CountingNetworks(), MemoryTripStorage(null)) { koin ->
            runBlocking {
                koin.get<VehicleRepository>().setManualSocPercent(80.0)
                val car = MutableStateFlow<EnergyState?>(EnergyState(54.0, SoCSourceKind.CAR_HARDWARE, 0L))
                val measured = koin.get<CarSoCRelay>().relaying(object : SoCSource {
                    override val kind = SoCSourceKind.CAR_HARDWARE
                    override val energy: Flow<EnergyState?> = car
                })
                val sessionFeature = koin.get<ChargeStopsFeature>(SessionFeature) { parametersOf(location, measured) }.also { it.start() }
                val phone = koin.get<ChargeStopsFeature>().also { it.start() }

                assertEquals(54.0, phone.currentEnergy.first { it?.socPercent == 54.0 }?.socPercent)
                assertTrue(phone.currentEnergy.value.reportedByCar)

                sessionFeature.close()
                koin.get<CarSoCRelay>().disconnected()

                assertEquals(80.0, phone.currentEnergy.first { it?.socPercent == 80.0 }?.socPercent)
                assertFalse(phone.currentEnergy.value.reportedByCar)
            }
        }
    }
}
