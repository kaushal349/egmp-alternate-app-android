package com.bluewink.android

import com.bluewink.android.insights.AbrpRouteEngine
import com.bluewink.android.insights.ChargerCandidate
import com.bluewink.android.insights.ChargerNetworkFilter
import com.bluewink.android.insights.ChargerSpeedTier
import com.bluewink.android.insights.CruisingSpeed
import com.bluewink.android.insights.PlaceSuggestion
import com.bluewink.android.insights.RoadRouteResult
import com.bluewink.android.insights.RouteGeoPoint
import com.bluewink.android.insights.WeatherCondition
import com.bluewink.android.model.TempUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbrpRouteEngineTest {

    @Test
    fun weatherConditionDetailMatchesSelectedTempUnit() {
        assertEquals("15–24°C", WeatherCondition.MILD.detailFor(TempUnit.C))
        assertEquals("60–75°F", WeatherCondition.MILD.detailFor(TempUnit.F))
        assertEquals("< 0°C", WeatherCondition.FREEZING.detailFor(TempUnit.C))
        assertEquals("< 32°F", WeatherCondition.FREEZING.detailFor(TempUnit.F))
    }

    @Test
    fun parsesPowerKwFormats() {
        assertEquals(350, AbrpRouteEngine.parsePowerKw("350 kW"))
        assertEquals(150, AbrpRouteEngine.parsePowerKw("150000 W"))
        assertEquals(250, AbrpRouteEngine.parsePowerKw("250"))
        assertEquals(null, AbrpRouteEngine.parsePowerKw(""))
    }

    @Test
    fun ranks800vChargersHigherForIoniq5AndHonorsNetworkFilter() {
        val ea = ChargerCandidate(
            name = "Electrify America - Kettleman City",
            network = "Electrify America",
            addressHint = "Kettleman City, CA",
            latitude = 36.005,
            longitude = -119.961,
            powerKw = 350,
            stallCount = 10,
            isDcFast = true,
            isTesla400v = false,
        )
        val tesla = ChargerCandidate(
            name = "Tesla Supercharger - Kettleman City",
            network = "Tesla Supercharger",
            addressHint = "Kettleman City, CA",
            latitude = 36.004,
            longitude = -119.960,
            powerKw = 97,
            stallCount = 40,
            isDcFast = true,
            isTesla400v = true,
        )

        val anyBest = AbrpRouteEngine.rankChargerCandidates(
            candidates = listOf(tesla, ea),
            targetLat = 36.004,
            targetLon = -119.960,
            networkFilter = ChargerNetworkFilter.ANY_FAST,
            preferredTier = ChargerSpeedTier.FAST_800V,
        )
        assertNotNull(anyBest)
        assertEquals("Electrify America", anyBest?.network)

        val teslaBest = AbrpRouteEngine.rankChargerCandidates(
            candidates = listOf(tesla, ea),
            targetLat = 36.004,
            targetLon = -119.960,
            networkFilter = ChargerNetworkFilter.TESLA,
            preferredTier = ChargerSpeedTier.TESLA_400V,
        )
        assertEquals("Tesla Supercharger", teslaBest?.network)
    }

    @Test
    fun interpolatesPolylineAndPlansMultiStopRouteWithGoogleMapsUrl() = runBlocking {
        val sf = PlaceSuggestion("San Francisco", "CA, USA", 37.7749, -122.4194)
        val la = PlaceSuggestion("Los Angeles", "CA, USA", 34.0522, -118.2437)
        val roadPoints = listOf(
            RouteGeoPoint(37.7749, -122.4194, 0.0),
            RouteGeoPoint(36.0050, -119.9610, 190.0),
            RouteGeoPoint(34.0522, -118.2437, 380.0),
        )
        val mid = AbrpRouteEngine.interpolatePointAtMile(roadPoints, 190.0)
        assertEquals(36.0050, mid.latitude, 0.01)

        val plan = AbrpRouteEngine.simulateRouteWithChargers(
            origin = sf,
            destination = la,
            roadRoute = RoadRouteResult(distanceMiles = 380.0, durationMinutes = 330, points = roadPoints),
            startSocPercent = 80.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            preferredChargerTier = ChargerSpeedTier.FAST_800V,
            networkFilter = ChargerNetworkFilter.ELECTRIFY_AMERICA,
            chargerResolver = { lat, lon, _, _ ->
                ChargerCandidate(
                    name = "Electrify America Plaza",
                    network = "Electrify America",
                    addressHint = "I-5 Corridor",
                    latitude = lat,
                    longitude = lon,
                    powerKw = 350,
                    stallCount = 8,
                    isDcFast = true,
                    isTesla400v = false,
                )
            },
        )

        assertTrue("380 mi road trip at 80% should require at least 1 DC stop", plan.stops.isNotEmpty())
        assertTrue("Arrival SoC should respect buffer", plan.arrivalSocPercent >= 12)
        assertEquals("Electrify America Plaza", plan.stops.first().stationName)
        assertTrue(plan.googleMapsMultiStopUrl.startsWith("https://www.google.com/maps/dir/?api=1"))
        assertTrue(plan.googleMapsMultiStopUrl.contains("waypoints="))
    }
}
