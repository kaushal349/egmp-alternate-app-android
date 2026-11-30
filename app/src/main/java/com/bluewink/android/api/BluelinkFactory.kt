package com.bluewink.android.api

import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.Manufacturer
import com.bluewink.android.model.Region
import com.bluewink.android.storage.BluewinkStorage

object BluelinkFactory {
    suspend fun createAndInit(
        config: AppConfig,
        storage: BluewinkStorage,
        refreshAuth: Boolean = true,
    ): BluelinkClient {
        if (config.isDemo || config.auth.refreshToken.equals("DEMO", ignoreCase = true)) {
            return BluelinkDemoClient(config).also { it.init(refreshAuth = false) }
        }

        val client: BluelinkClient = when {
            config.auth.region == Region.USA && config.manufacturer == Manufacturer.HYUNDAI ->
                BluelinkUsaClient(initialConfig = config, storage = storage)
            else ->
                throw UnsupportedOperationException(
                    "${config.manufacturer.label} (${config.auth.region.label}) is not yet enabled in the native Kotlin preview. Use USA Hyundai or Demo Mode.",
                )
        }
        client.init(refreshAuth = refreshAuth)
        return client
    }
}
