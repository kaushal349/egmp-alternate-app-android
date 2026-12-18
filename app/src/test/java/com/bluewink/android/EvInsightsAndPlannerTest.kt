package com.bluewink.android

import com.bluewink.android.insights.ChargerSpeedTier
import com.bluewink.android.insights.CruisingSpeed
import com.bluewink.android.insights.EvInsightsCalculator
import com.bluewink.android.insights.EvJourneyPlanner
import com.bluewink.android.insights.MaintenanceUrgency
import com.bluewink.android.insights.TwelveVoltHealthStatus
import com.bluewink.android.insights.WeatherCondition
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.AuthConfig
import com.bluewink.android.model.BluelinkStatus
import com.bluewink.android.model.ChargeAlertState
import com.bluewink.android.model.MaintenanceItem
import com.bluewink.android.model.TripRecord
import com.bluewink.android.model.TwelveVoltSample
import com.bluewink.android.model.WatchdogSettings
import com.bluewink.android.security.BluewinkBackupPayload
import com.bluewink.android.security.CredentialBackupCrypto
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EvInsightsAndPlannerTest {
    private fun baseStatus(
        soc: Double = 75.0,
        twelveSoc: Int = 85,
        locked: Boolean = true,
        isCharging: Boolean = false,
        isPluggedIn: Boolean = false,
        trunkOpen: Boolean = false,
        hoodOpen: Boolean = false,
        anyDoorOpen: Boolean = false,
    ) = BluelinkStatus(
        lastStatusCheckMs = 1_700_000_000_000L,
        lastRemoteStatusCheckMs = 1_700_000_000_000L,
        isCharging = isCharging,
        isPluggedIn = isPluggedIn,
        chargingPowerKw = if (isCharging) 7.2 else 0.0,
        remainingChargeTimeMins = if (isCharging) 60 else 0,
        range = 200,
        locked = locked,
        climateOn = false,
        soc = soc,
        twelveSoc = twelveSoc,
        odometer = 12_000,
        trunkOpen = trunkOpen,
        hoodOpen = hoodOpen,
        anyDoorOpen = anyDoorOpen,
    )

    @Test
    fun estimatesRealWorldRangeAcrossSpeedAndWeather() {
        val mild70 = EvJourneyPlanner.estimateRealWorldRange(
            currentSocPercent = 80.0,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            arrivalBufferPercent = 15,
        )
        val freezing75 = EvJourneyPlanner.estimateRealWorldRange(
            currentSocPercent = 80.0,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_75,
            weather = WeatherCondition.FREEZING,
            arrivalBufferPercent = 15,
        )

        assertTrue(mild70.fullRangeMiles in 230..250)
        assertTrue(mild70.safeRangeToBufferMiles < mild70.currentRangeToZeroMiles)
        assertTrue(freezing75.safeRangeToBufferMiles < mild70.safeRangeToBufferMiles)
    }

    @Test
    fun plansZeroStopsForShortTripAndOptimalStopsForRoadTrip() {
        val shortTrip = EvJourneyPlanner.planJourney(
            tripDistanceMiles = 100.0,
            currentSocPercent = 85.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
        )
        assertTrue(shortTrip.isFeasible)
        assertTrue(shortTrip.stops.isEmpty())
        assertTrue(shortTrip.arrivalSocPercent >= 30)

        val roadTrip800v = EvJourneyPlanner.planJourney(
            tripDistanceMiles = 450.0,
            currentSocPercent = 90.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            chargerTier = ChargerSpeedTier.FAST_800V,
        )
        val roadTrip400v = EvJourneyPlanner.planJourney(
            tripDistanceMiles = 450.0,
            currentSocPercent = 90.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            chargerTier = ChargerSpeedTier.TESLA_400V,
        )
        assertTrue(roadTrip800v.isFeasible)
        assertTrue(roadTrip800v.stops.size in 2..3)
        assertTrue(roadTrip800v.arrivalSocPercent >= 15)
        // 800V 350kW charging must be noticeably faster than 400V Tesla V3
        assertTrue(roadTrip800v.estimatedChargeMinutes < roadTrip400v.estimatedChargeMinutes)
    }

    @Test
    fun evaluatesForgotToLockAndOpenDoorWatchdog() {
        val settings = WatchdogSettings(lockWatchdogEnabled = true)
        assertTrue(EvInsightsCalculator.evaluatePostParkAlerts(baseStatus(locked = true), settings).isEmpty())

        val alerts = EvInsightsCalculator.evaluatePostParkAlerts(
            baseStatus(locked = false, trunkOpen = true, hoodOpen = true),
            settings,
        )
        assertEquals(3, alerts.size)
        assertTrue(alerts.any { it.contains("unlocked", ignoreCase = true) })
        assertTrue(alerts.any { it.contains("Trunk", ignoreCase = true) })
        assertTrue(alerts.any { it.contains("Frunk", ignoreCase = true) })

        assertTrue(
            EvInsightsCalculator.evaluatePostParkAlerts(
                baseStatus(locked = false),
                settings.copy(lockWatchdogEnabled = false),
            ).isEmpty(),
        )

        // Car engine/power ON (driving or Utility Mode) never triggers false unlocked alert
        assertTrue(
            EvInsightsCalculator.evaluatePostParkAlerts(
                baseStatus(locked = false).copy(engineOn = true),
                settings,
            ).isEmpty(),
        )
    }

    @Test
    fun evaluatesChargeTargetIdleFeeGuardAndEarlyStopFault() {
        val settings = WatchdogSettings(
            chargeTargetAlertEnabled = true,
            chargeTargetPercent = 80,
            chargeFaultAlertEnabled = true,
        )

        // Charging at 60% -> keep monitoring, no alerts
        val step1 = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 60.0, isCharging = true, isPluggedIn = true),
            prev = ChargeAlertState(),
            settings = settings,
        )
        assertNull(step1.targetReachedAlert)
        assertNull(step1.chargeFaultAlert)
        assertTrue(step1.shouldKeepMonitoring)

        // Charger faults / stops at 62% while still plugged in -> fault alert
        val stepFault = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 62.0, isCharging = false, isPluggedIn = true),
            prev = step1.nextState,
            settings = settings,
        )
        assertNotNull(stepFault.chargeFaultAlert)
        assertNull(stepFault.targetReachedAlert)

        // Reaches 80% -> target idle-fee alert fires once and stops monitoring
        val stepTarget = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 80.0, isCharging = true, isPluggedIn = true),
            prev = step1.nextState,
            settings = settings,
        )
        assertNotNull(stepTarget.targetReachedAlert)
        assertFalse(stepTarget.shouldKeepMonitoring)

        // Subsequent check at 81% does not duplicate target alert
        val stepDuplicate = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 81.0, isCharging = true, isPluggedIn = true),
            prev = stepTarget.nextState,
            settings = settings,
        )
        assertNull(stepDuplicate.targetReachedAlert)

        // New charging session starting at 50% resets sticky session flag even if unplugged check was missed
        val newSession = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 50.0, isCharging = true, isPluggedIn = true),
            prev = stepTarget.nextState,
            settings = settings,
        )
        assertFalse(newSession.nextState.targetAlertSentForSession)
        assertTrue(newSession.shouldKeepMonitoring)

        // Unplugged -> resets state
        val stepUnplugged = EvInsightsCalculator.evaluateChargeMonitor(
            status = baseStatus(soc = 81.0, isCharging = false, isPluggedIn = false),
            prev = stepTarget.nextState,
            settings = settings,
        )
        assertFalse(stepUnplugged.nextState.targetAlertSentForSession)
        assertFalse(stepUnplugged.shouldKeepMonitoring)
    }

    @Test
    fun analyzesTwelveVoltHealthAndSharpParkedDrop() {
        val healthy = EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = listOf(TwelveVoltSample(1000L, 88), TwelveVoltSample(2000L, 86)),
            currentPercent = 86,
            lowThreshold = 70,
        )
        assertEquals(TwelveVoltHealthStatus.HEALTHY, healthy.status)
        assertFalse(healthy.shouldAlert)

        val lowAlert = EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = listOf(TwelveVoltSample(1000L, 74), TwelveVoltSample(2000L, 68)),
            currentPercent = 68,
            lowThreshold = 70,
        )
        assertEquals(TwelveVoltHealthStatus.ALERT, lowAlert.status)
        assertTrue(lowAlert.shouldAlert)

        val sharpDrop = EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = listOf(TwelveVoltSample(1000L, 88, isParked = true), TwelveVoltSample(2000L, 76, isParked = true)),
            currentPercent = 76,
            lowThreshold = 70,
            currentlyParked = true,
        )
        assertEquals(TwelveVoltHealthStatus.ALERT, sharpDrop.status)
        assertTrue(sharpDrop.shouldAlert)
        assertEquals(12, sharpDrop.parkedDropDelta)

        // Missing/zero 12V reading (0%) must NOT trigger a false-alarm critical alert
        val missingReading = EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = listOf(TwelveVoltSample(1000L, 86, isParked = true)),
            currentPercent = 0,
            lowThreshold = 70,
        )
        assertEquals(TwelveVoltHealthStatus.HEALTHY, missingReading.status)
        assertFalse(missingReading.shouldAlert)
        assertEquals(86, missingReading.latestPercent)

        // Non-adjacent parked drop separated by a driving sample does not trigger false parked drop alert
        val acrossDrive = EvInsightsCalculator.analyzeTwelveVoltHealth(
            samples = listOf(
                TwelveVoltSample(1000L, 90, isParked = true),
                TwelveVoltSample(2000L, 82, isParked = false),
                TwelveVoltSample(3000L, 78, isParked = true),
            ),
            currentPercent = 78,
            lowThreshold = 70,
            currentlyParked = true,
        )
        assertEquals(TwelveVoltHealthStatus.WATCH, acrossDrive.status)
        assertFalse(acrossDrive.shouldAlert)
    }

    @Test
    fun calculatesTripEfficiencyGasSavingsAndMaintenanceDue() {
        val settings = WatchdogSettings(electricityRatePerKwh = 0.20, gasPricePerGallon = 4.50, batteryCapacityKwh = 77.4)
        val trip = EvInsightsCalculator.buildTripRecord(
            id = "t1",
            startedAtMs = 1_000L,
            endedAtMs = 2_000L,
            distanceMiles = 30.0,
            startSoc = 80.0,
            endSoc = 68.0, // 12% of ~73.92 usable kWh = 8.87 kWh -> ~3.38 mi/kWh
            settings = settings,
            deviceName = "IONIQ 5",
            pendingBluelinkSync = false,
        )
        assertNotNull(trip.efficiencyMiPerKwh)
        assertEquals(3.38, trip.efficiencyMiPerKwh!!, 0.05)
        assertTrue((trip.gasSavingsUsd ?: 0.0) > 2.5)

        val summary = EvInsightsCalculator.summarizeTrips(listOf(trip))
        assertEquals(1, summary.tripCount)
        assertEquals(30.0, summary.totalMiles, 0.01)

        val tireRotation = MaintenanceItem("tire", "Tire Rotation", intervalMiles = 7_500, lastCompletedOdometer = 7_500)
        val okEval = EvInsightsCalculator.evaluateMaintenanceItem(tireRotation, currentOdometerMiles = 10_000)
        assertEquals(MaintenanceUrgency.OK, okEval.urgency)
        assertEquals(5_000, okEval.milesRemaining)

        val dueSoon = EvInsightsCalculator.evaluateMaintenanceItem(tireRotation, currentOdometerMiles = 14_500)
        assertEquals(MaintenanceUrgency.DUE_SOON, dueSoon.urgency)

        val overdue = EvInsightsCalculator.evaluateMaintenanceItem(tireRotation, currentOdometerMiles = 15_200)
        assertEquals(MaintenanceUrgency.OVERDUE, overdue.urgency)

        // Unlogged item past interval stays OVERDUE (never silently auto-resets at interval + 1)
        val unlogged = MaintenanceItem("tire2", "Tire Rotation", intervalMiles = 7_500, lastCompletedOdometer = 0)
        val unloggedOverdue = EvInsightsCalculator.evaluateMaintenanceItem(unlogged, currentOdometerMiles = 15_001)
        assertEquals(MaintenanceUrgency.OVERDUE, unloggedOverdue.urgency)
    }

    @Test
    fun storagePersistsWatchdogsTwelveVoltTripsAndMaintenance() {
        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val updated12v = storage.appendTwelveVoltSample(TwelveVoltSample(10_000L, 84))
        assertEquals(1, updated12v.size)
        // Duplicate within 10 minutes is skipped
        val deduped = storage.appendTwelveVoltSample(TwelveVoltSample(15_000L, 84))
        assertEquals(1, deduped.size)

        val defaults = storage.loadMaintenanceItems()
        assertTrue(defaults.any { it.id == "tire_rotation" })
        assertTrue(defaults.any { it.id == "ev_coolant" })

        val ws = WatchdogSettings(chargeTargetPercent = 90, twelveVoltLowThreshold = 72)
        storage.saveWatchdogSettings(ws)
        assertEquals(ws, storage.loadWatchdogSettings())
    }

    @Test
    fun encryptsAndDecryptsFullDatabaseBackupWithTripsAnd12vStats() {
        val sampleTrip = TripRecord(
            id = "trip-1",
            startedAtMs = 10_000L,
            endedAtMs = 910_000L,
            distanceMiles = 12.4,
            startSoc = 80.0,
            endSoc = 76.0,
            efficiencyMiPerKwh = 4.5,
            distanceSource = "GPS Path",
            efficiencySource = "Drive Physics",
        )
        val payload = BluewinkBackupPayload(
            config = AppConfig(
                auth = AuthConfig(username = "driver@example.com", password = "secret", pin = "1234"),
                licensePlate = "ABC1234",
                theme = AppTheme.DIGITAL_TEAL,
            ),
            tripHistory = listOf(sampleTrip),
            twelveVoltHistory = listOf(TwelveVoltSample(10_000L, 84)),
        )
        val encrypted = CredentialBackupCrypto.encrypt(payload, "my-pass-2026")
        assertFalse(encrypted.contains("driver@example.com"))
        assertFalse(encrypted.contains("secret"))

        val decrypted = CredentialBackupCrypto.decrypt(encrypted, "my-pass-2026")
        assertEquals("driver@example.com", decrypted.config.auth.username)
        assertEquals("1234", decrypted.config.auth.pin)
        assertEquals("ABC1234", decrypted.config.licensePlate)
        assertEquals(AppTheme.DIGITAL_TEAL, decrypted.config.theme)
        assertEquals(1, decrypted.tripHistory.size)
        assertEquals(4.5, decrypted.tripHistory.first().efficiencyMiPerKwh!!, 0.01)
        assertEquals(1, decrypted.twelveVoltHistory.size)
        assertEquals(84, decrypted.twelveVoltHistory.first().percent)

        val wrongPass = runCatching { CredentialBackupCrypto.decrypt(encrypted, "wrong-pass") }
        assertTrue(wrongPass.isFailure)
    }
}
