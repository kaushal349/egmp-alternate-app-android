package com.bluewink.android.api

import com.bluewink.android.model.AppConfig
import com.bluewink.android.storage.BluewinkStorage

object BluelinkFactory {
    suspend fun createAndInit(
        config: AppConfig,
        storage: BluewinkStorage,
        refreshAuth: Boolean = true,
    ): BluelinkClient {
        if (config.isDemo) {
            return BluelinkDemoClient(config).also { it.init(refreshAuth = false) }
        }

        val client = BluelinkUsaClient(initialConfig = config, storage = storage)
        client.init(refreshAuth = refreshAuth)
        return client
    }
}
