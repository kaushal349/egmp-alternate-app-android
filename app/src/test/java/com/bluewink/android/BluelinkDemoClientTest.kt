package com.bluewink.android

import com.bluewink.android.api.BluelinkDemoClient
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.ChargeLimit
import com.bluewink.android.model.ClimateRequest
import com.bluewink.android.model.DistanceUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluelinkDemoClientTest {
    @Test
    fun demoCommandsMutateStateAndConvertUnits() = runTest {
        val client = BluelinkDemoClient(
            initialConfig = AppConfig(distanceUnit = DistanceUnit.MI, isDemo = true),
            simulatedDelayMs = 0L,
        )
        client.init()

        assertTrue(client.isDemo)
        assertTrue(client.getCachedSnapshot().status.locked)

        client.sendUnlock()
        assertFalse(client.getCachedSnapshot().status.locked)

        client.sendLock()
        assertTrue(client.getCachedSnapshot().status.locked)

        client.sendStartCharge()
        assertTrue(client.getCachedSnapshot().status.isCharging)
        assertTrue(client.getCachedSnapshot().status.chargingPowerKw > 0.0)

        client.sendStopCharge()
        assertFalse(client.getCachedSnapshot().status.isCharging)

        client.sendClimateOn(ClimateRequest(temp = 70.0))
        assertTrue(client.getCachedSnapshot().status.climateOn)

        client.sendClimateOff()
        assertFalse(client.getCachedSnapshot().status.climateOn)

        client.sendSetChargeLimit(ChargeLimit(acPercent = 70, dcPercent = 80))
        assertEquals(ChargeLimit(70, 80), client.getCachedSnapshot().status.chargeLimit)

        assertTrue(client.sendFlashLights().isSuccess)
        assertTrue(client.sendHornAndLights().isSuccess)

        val milesRange = client.getCachedSnapshot().status.range
        client.updateConfig(client.config.copy(distanceUnit = DistanceUnit.KM))
        val kmRange = client.getCachedSnapshot().status.range
        assertTrue(kmRange > milesRange)
    }
}
