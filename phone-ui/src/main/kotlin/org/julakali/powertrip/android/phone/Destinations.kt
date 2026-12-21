package org.julakali.powertrip.android.phone

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The phone's destinations. */
sealed interface PhoneDestination : NavKey

@Serializable
data object Home : PhoneDestination

@Serializable
data object Garage : PhoneDestination

@Serializable
data object AddCar : PhoneDestination

@Serializable
data object VehicleEdit : PhoneDestination

@Serializable
data object Networks : PhoneDestination

@Serializable
data object CarData : PhoneDestination

@Serializable
data object Legal : PhoneDestination

@Serializable
data object Licenses : PhoneDestination

@Serializable
data object ActiveRoute : PhoneDestination

/** Turn-by-turn along the committed trip. */
@Serializable
data object Navigation : PhoneDestination

val DrawerTarget.destination: PhoneDestination
    get() = when (this) {
        DrawerTarget.VEHICLE -> Garage
        DrawerTarget.NETWORKS -> Networks
        DrawerTarget.LEGAL -> Legal
        DrawerTarget.LICENSES -> Licenses
        DrawerTarget.CAR_DATA -> CarData
    }
