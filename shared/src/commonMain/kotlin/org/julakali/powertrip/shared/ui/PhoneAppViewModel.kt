package org.julakali.powertrip.shared.ui

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PhoneAppUiState(
    /** `null` until the platform has been asked once. */
    val hasLocationPermission: Boolean? = null,
)

/** What the platform has to do next in the location handshake. */
sealed interface PhoneAppEvent {

    data object RequestLocationPermission : PhoneAppEvent

    data object CheckLocationSettings : PhoneAppEvent
}

/** Everything around the map: the location handshake. */
class PhoneAppViewModel : ViewModel() {

    private val state = MutableStateFlow(PhoneAppUiState())
    private val events = MutableStateFlow<PhoneAppEvent?>(null)

    // Set when the location button had to ask for the permission first.
    private var locateAfterPermission = false

    val uiState: StateFlow<PhoneAppUiState> = state.asStateFlow()

    val event: StateFlow<PhoneAppEvent?> = events.asStateFlow()

    /** The grant can change outside the app, so the platform reports it on every resume. */
    fun onLocationPermissionChecked(granted: Boolean) {
        state.update { it.copy(hasLocationPermission = granted) }
    }

    fun onLocationPermissionRequested() {
        events.value = PhoneAppEvent.RequestLocationPermission
    }

    fun onLocationPermissionResult(granted: Boolean) {
        state.update { it.copy(hasLocationPermission = granted) }
        if (granted && locateAfterPermission) events.value = PhoneAppEvent.CheckLocationSettings
        locateAfterPermission = false
    }

    /** The location button: permission first, then the device settings. */
    fun onLocateRequested() {
        if (state.value.hasLocationPermission == true) {
            events.value = PhoneAppEvent.CheckLocationSettings
        } else {
            locateAfterPermission = true
            events.value = PhoneAppEvent.RequestLocationPermission
        }
    }

    fun onEventHandled() {
        events.value = null
    }
}
