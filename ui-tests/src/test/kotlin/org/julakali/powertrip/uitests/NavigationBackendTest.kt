package org.julakali.powertrip.uitests

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.julakali.powertrip.android.phone.navigationHttpClient
import org.julakali.powertrip.android.phone.navigationRouteUrl
import org.julakali.powertrip.shared.BackendConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationBackendTest {

    @Test
    fun routesComeFromTheBackendWhateverSlashItsUrlEndsOn() {
        assertEquals("https://backend.invalid/v1/navigation/route", navigationRouteUrl(BackendConfig("https://backend.invalid", "t")))
        assertEquals("https://backend.invalid/v1/navigation/route", navigationRouteUrl(BackendConfig("https://backend.invalid/", "t")))
    }

    @Test
    fun theRouteRequestCarriesTheBackendToken() {
        val backend = BackendConfig("https://backend.invalid", "test-token")
        var sent: Request? = null
        val client = navigationHttpClient(backend).newBuilder()
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(204).message("")
                    .body("".toResponseBody()).build()
            }
            .build()

        client.newCall(Request.Builder().url(navigationRouteUrl(backend)).build()).execute().close()

        assertEquals("Bearer test-token", sent?.header("Authorization"))
    }
}
