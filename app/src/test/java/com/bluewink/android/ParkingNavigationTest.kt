package com.bluewink.android

import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.model.ParkingSettings
import com.bluewink.android.model.ParkingTriggerSource
import com.bluewink.android.parking.ParkingNavigationMath
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingNavigationTest {
    @Test
    fun calculatesAccurateHaversineDistanceAndCardinalBearings() {
        // ~111.19 meters north along meridian (0.001 deg latitude)
        val distNorth = ParkingNavigationMath.distanceMeters(37.3688, -122.0363, 37.3698, -122.0363)
        assertEquals(111.2, distNorth, 1.5)

        val bearingNorth = ParkingNavigationMath.initialBearingDegrees(37.3688, -122.0363, 37.3698, -122.0363)
        assertEquals(0.0, bearingNorth, 0.5)
        assertEquals("N", ParkingNavigationMath.cardinalDirection(bearingNorth))

        val bearingEast = ParkingNavigationMath.initialBearingDegrees(37.3688, -122.0363, 37.3688, -122.0353)
        assertEquals(90.0, bearingEast, 0.5)
        assertEquals("E", ParkingNavigationMath.cardinalDirection(bearingEast))

        val bearingSouth = ParkingNavigationMath.initialBearingDegrees(37.3698, -122.0363, 37.3688, -122.0363)
        assertEquals(180.0, bearingSouth, 0.5)
        assertEquals("S", ParkingNavigationMath.cardinalDirection(bearingSouth))

        val bearingWest = ParkingNavigationMath.initialBearingDegrees(37.3688, -122.0353, 37.3688, -122.0363)
        assertEquals(270.0, bearingWest, 0.5)
        assertEquals("W", ParkingNavigationMath.cardinalDirection(bearingWest))
    }

    @Test
    fun computesShortestRelativeAngleAndSmoothWraparound() {
        assertEquals(10f, ParkingNavigationMath.relativeBearingDegrees(5.0, 355.0), 0.01f)
        assertEquals(-10f, ParkingNavigationMath.relativeBearingDegrees(355.0, 5.0), 0.01f)
        assertEquals(90f, ParkingNavigationMath.relativeBearingDegrees(90.0, 0.0), 0.01f)
        assertEquals(-90f, ParkingNavigationMath.relativeBearingDegrees(270.0, 0.0), 0.01f)
        // Unbounded unwrapped headings (e.g. after 2+ full rotations) must never whip -350 degrees
        assertEquals(10f, ParkingNavigationMath.relativeBearingDegrees(10.0, 720.0), 0.01f)
        assertEquals(-10f, ParkingNavigationMath.relativeBearingDegrees(350.0, -720.0), 0.01f)

        // Smoothing across 358 -> 4 should move clockwise to ~359.2, not counter-clockwise
        val smoothed = ParkingNavigationMath.smoothAngleDegrees(358f, 4f, alpha = 0.2f)
        assertEquals(359.2f, smoothed, 0.05f)
    }

    @Test
    fun formatsDistancesWalkingEtaAndGarageFloorDelta() {
        assertEquals("328 ft", ParkingNavigationMath.formatDistance(100.0, DistanceUnit.MI))
        assertEquals("0.50 mi", ParkingNavigationMath.formatDistance(804.672, DistanceUnit.MI))
        assertEquals("250 m", ParkingNavigationMath.formatDistance(250.0, DistanceUnit.KM))
        assertEquals("1.50 km", ParkingNavigationMath.formatDistance(1500.0, DistanceUnit.KM))

        assertEquals("You're right by your car", ParkingNavigationMath.formatWalkingEta(10.0))
        assertEquals("< 1 min walk", ParkingNavigationMath.formatWalkingEta(45.0))
        assertEquals("4 min walk", ParkingNavigationMath.formatWalkingEta(300.0))

        assertNull(ParkingNavigationMath.estimateFloorDelta(10.0, 11.5))
        assertEquals("~1 floor above you", ParkingNavigationMath.estimateFloorDelta(10.0, 13.5))
        assertEquals("~2 floors below you", ParkingNavigationMath.estimateFloorDelta(20.0, 13.4))
    }

    @Test
    fun projectsRelativeRadarOffsets() {
        val (east, north) = ParkingNavigationMath.projectRelativeMeters(37.3688, -122.0363, 37.3698, -122.0363)
        assertEquals(0.0, east, 0.5)
        assertEquals(111.2, north, 1.5)
    }

    @Test
    fun matchesCarBluetoothDevicesAndIgnoresHeadphones() {
        val autoSettings = ParkingSettings(autoParkEnabled = true, autoMatchVehicleName = true)
        assertTrue(ParkingNavigationMath.matchesCarBluetoothDevice("IONIQ 5", "AA:BB:CC:DD:EE:01", autoSettings))
        assertTrue(ParkingNavigationMath.matchesCarBluetoothDevice("HYUNDAI BT", "AA:BB:CC:DD:EE:02", autoSettings))
        assertFalse(ParkingNavigationMath.matchesCarBluetoothDevice("AirPods Pro", "AA:BB:CC:DD:EE:03", autoSettings))
        assertFalse(ParkingNavigationMath.matchesCarBluetoothDevice("Pixel Buds Pro", "AA:BB:CC:DD:EE:04", autoSettings))
        assertFalse(ParkingNavigationMath.matchesCarBluetoothDevice("Galaxy Watch 7", "AA:BB:CC:DD:EE:05", autoSettings))

        // Explicit MAC address overrides auto-matching
        val pinnedSettings = ParkingSettings(
            autoParkEnabled = true,
            carBluetoothAddress = "11:22:33:44:55:66",
            carBluetoothName = "My EV",
        )
        assertTrue(ParkingNavigationMath.matchesCarBluetoothDevice("Anything", "11:22:33:44:55:66", pinnedSettings))
        assertFalse(ParkingNavigationMath.matchesCarBluetoothDevice("IONIQ 5", "99:88:77:66:55:44", pinnedSettings))

        // Disabled auto-park does not match when requireAutoParkEnabled=true,
        // but still matches car BT for watchdogs/trips when requireAutoParkEnabled=false
        assertFalse(
            ParkingNavigationMath.matchesCarBluetoothDevice(
                "IONIQ 5",
                "11:22:33:44:55:66",
                pinnedSettings.copy(autoParkEnabled = false),
            ),
        )
        assertTrue(
            ParkingNavigationMath.matchesCarBluetoothDevice(
                "IONIQ 5",
                "11:22:33:44:55:66",
                pinnedSettings.copy(autoParkEnabled = false),
                requireAutoParkEnabled = false,
            ),
        )

        // Wireless Android Auto USB dongles auto-match
        assertTrue(ParkingNavigationMath.matchesCarBluetoothDevice("AAWireless-1234", "AA:BB:CC:DD:EE:09", autoSettings))
        assertTrue(ParkingNavigationMath.matchesCarBluetoothDevice("Carlinkit 5.0", "AA:BB:CC:DD:EE:10", autoSettings))

        // Antipodal coordinates never yield NaN
        val antipodalDist = ParkingNavigationMath.distanceMeters(0.0, 0.0, 0.0, 180.0)
        assertFalse(antipodalDist.isNaN())
        assertTrue(antipodalDist > 20_000_000.0)
    }

    @Test
    fun generatesTurnGuidanceAndAlignmentState() {
        assertEquals("Straight ahead", ParkingNavigationMath.turnGuidanceText(0f))
        assertEquals("Straight ahead", ParkingNavigationMath.turnGuidanceText(-14f))
        assertEquals("Slightly to your right", ParkingNavigationMath.turnGuidanceText(30f))
        assertEquals("Slightly to your left", ParkingNavigationMath.turnGuidanceText(-30f))
        assertEquals("Turn right", ParkingNavigationMath.turnGuidanceText(90f))
        assertEquals("Turn left", ParkingNavigationMath.turnGuidanceText(-90f))
        assertEquals("Behind you — turn around", ParkingNavigationMath.turnGuidanceText(170f))

        assertTrue(ParkingNavigationMath.isAlignedWithCar(10f))
        assertTrue(ParkingNavigationMath.isAlignedWithCar(-15f))
        assertFalse(ParkingNavigationMath.isAlignedWithCar(25f))
        assertFalse(ParkingNavigationMath.isAlignedWithCar(null))
    }

    @Test
    fun storagePersistsActiveSpotHistoryAndParkingSettings() {
        val storage = BluewinkStorage(InMemoryKeyValueStore())
        val spot = ParkedSpot(
            id = "spot-1",
            latitude = 37.3688,
            longitude = -122.0363,
            altitudeMeters = 42.0,
            accuracyMeters = 5.5f,
            parkedAtMs = 1_700_000_000_000L,
            source = ParkingTriggerSource.BLUETOOTH_AUTO,
            deviceName = "IONIQ 5",
            floorLevel = "P2",
            note = "Near north elevator",
        )
        storage.saveActiveParkedSpot(spot)
        val loaded = storage.loadActiveParkedSpot()
        assertNotNull(loaded)
        assertEquals(spot, loaded)

        val history = storage.appendParkingHistory(spot, maxEntries = 5)
        assertEquals(1, history.size)
        assertEquals("spot-1", storage.loadParkingHistory().first().id)

        val customSettings = ParkingSettings(
            autoParkEnabled = true,
            autoClearOnReconnect = false,
            carBluetoothAddress = "AA:BB:CC:DD:EE:FF",
            carBluetoothName = "IONIQ 5",
        )
        storage.saveParkingSettings(customSettings)
        assertEquals(customSettings, storage.loadParkingSettings())

        storage.clearAll()
        assertNull(storage.loadActiveParkedSpot())
        assertTrue(storage.loadParkingHistory().isEmpty())
    }
}
