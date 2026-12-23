package org.julakali.powertrip.shared.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import org.julakali.powertrip.shared.BackendConfig

/** Where the mocked backend "is"; the engine never connects anywhere. */
val TestBackend = BackendConfig("https://example.invalid/", "test-token")

/** The production client, retrying server errors without the backoff the tests would otherwise sleep through. */
fun createInstantRetryHttpClient(engine: HttpClientEngine, backend: BackendConfig = TestBackend): HttpClient =
    createHttpClient(engine, backend).config { install(HttpRequestRetry) { delayMillis { 0 } } }
