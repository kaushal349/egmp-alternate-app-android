package com.bluewink.android

import com.bluewink.android.api.ApiUtils
import com.bluewink.android.insights.AbrpRouteEngine
import com.bluewink.android.insights.ChargerCandidate
import com.bluewink.android.insights.ChargerNetworkFilter
import com.bluewink.android.insights.ChargerSpeedTier
import com.bluewink.android.insights.CruisingSpeed
import com.bluewink.android.insights.EvInsightsCalculator
import com.bluewink.android.insights.EvPhysicsEnergyModel
import com.bluewink.android.insights.PlaceSuggestion
import com.bluewink.android.insights.RoadRouteResult
import com.bluewink.android.insights.RouteGeoPoint
import com.bluewink.android.insights.TripPathFilter
import com.bluewink.android.insights.WeatherCondition
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.model.HvacClimateMode
import com.bluewink.android.model.TempUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun roundedDistanceConversionDoesNotDriftOnToggles() {
        val km = ApiUtils.convertDistanceRounded(220.0, DistanceUnit.MI, DistanceUnit.KM)
        val backToMi = ApiUtils.convertDistanceRounded(km.toDouble(), DistanceUnit.KM, DistanceUnit.MI)
        assertEquals(354, km)
        assertEquals(220, backToMi)
    }

    @Test
    fun parsesSingleAndSemicolonPowerKwFormats() {
        assertEquals(350, AbrpRouteEngine.parsePowerKw("350 kW"))
        assertEquals(150, AbrpRouteEngine.parsePowerKw("150000 W"))
        assertEquals(350, AbrpRouteEngine.parsePowerKw("50 kW; 150 kW; 350 kW"))
        assertEquals(350, AbrpRouteEngine.parsePowerKw("150;350"))
        assertEquals(11, AbrpRouteEngine.parsePowerKw("11 kW"))
        assertEquals(1, AbrpRouteEngine.parsePowerKw("500 W"))
        assertNull(AbrpRouteEngine.parsePowerKw("240 V / 32 A"))
        assertNull(AbrpRouteEngine.parsePowerKw("48 A"))
        assertEquals(null, AbrpRouteEngine.parsePowerKw(""))
    }

    @Test
    fun rejectsSlowAcRivianWaypointAndNegativeSocketTags() {
        val rivianWaypoint = JsonObject(
            mapOf(
                "brand" to JsonPrimitive("Rivian"),
                "name" to JsonPrimitive("Rivian Waypoint"),
                "socket:type1" to JsonPrimitive("4"),
            ),
        )
        assertNull(AbrpRouteEngine.parseOsmChargerCandidate(37.0, -122.0, rivianWaypoint))

        val negativeSocket = JsonObject(
            mapOf(
                "name" to JsonPrimitive("Hotel L2"),
                "socket:type1_combo" to JsonPrimitive("no"),
                "socket:ccs" to JsonPrimitive("0"),
            ),
        )
        assertNull(AbrpRouteEngine.parseOsmChargerCandidate(37.0, -122.0, negativeSocket))
    }

    @Test
    fun handlesMarginalStartSocJustAboveBufferOnHighwayTrip() = runBlocking {
        val a = PlaceSuggestion("Start", "", 37.77, -122.41)
        val b = PlaceSuggestion("End", "", 36.77, -121.41)
        val pts = listOf(RouteGeoPoint(37.77, -122.41, 0.0), RouteGeoPoint(36.77, -121.41, 120.0))
        val plan = AbrpRouteEngine.simulateRouteWithChargers(
            origin = a,
            destination = b,
            roadRoute = RoadRouteResult(distanceMiles = 120.0, durationMinutes = 110, points = pts),
            startSocPercent = 15.3,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            preferredChargerTier = ChargerSpeedTier.FAST_800V,
            networkFilter = ChargerNetworkFilter.ANY_FAST,
            chargerResolver = { _, _, _, _ -> null },
        )
        assertTrue("Starting at 15.3% with 15% buffer must insert near-origin charge stop", plan.stops.isNotEmpty())
        assertEquals(0, plan.stops.first().atRouteMile)
        assertTrue("Arrival SoC should respect buffer after charging", plan.arrivalSocPercent >= 15)
    }

    @Test
    fun rejectsSlowTeslaDestinationAcChargerButAcceptsSupercharger() {
        val destAcTags = JsonObject(
            mapOf(
                "brand" to JsonPrimitive("Tesla"),
                "name" to JsonPrimitive("Tesla Destination Charger - Hotel"),
                "socket:nacs" to JsonPrimitive("4"),
                "socket:nacs:output" to JsonPrimitive("11 kW"),
            ),
        )
        assertNull(AbrpRouteEngine.parseOsmChargerCandidate(37.0, -122.0, destAcTags))

        val superchargerTags = JsonObject(
            mapOf(
                "brand" to JsonPrimitive("Tesla"),
                "name" to JsonPrimitive("Tesla Supercharger"),
                "socket:tesla_supercharger" to JsonPrimitive("16"),
                "socket:tesla_supercharger:output" to JsonPrimitive("250 kW"),
            ),
        )
        val sc = AbrpRouteEngine.parseOsmChargerCandidate(37.0, -122.0, superchargerTags)
        assertNotNull(sc)
        assertTrue(sc!!.isTesla400v)
        assertEquals(97, sc.powerKw)
    }

    @Test
    fun ranks800vChargersHigherForIoniq5AndHonorsExactNetworkFilter() {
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
        assertEquals("Electrify America", anyBest?.network)

        // With requireExactNetwork = true, EVgo absent must return null so caller expands radius
        val evgoMissing = AbrpRouteEngine.rankChargerCandidates(
            candidates = listOf(tesla, ea),
            targetLat = 36.004,
            targetLon = -119.960,
            networkFilter = ChargerNetworkFilter.EVGO,
            preferredTier = ChargerSpeedTier.FAST_800V,
            requireExactNetwork = true,
        )
        assertNull(evgoMissing)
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

    @Test
    fun handlesUltraLongRouteOverMaxStopsWithWarningAndHonestArrivalSoc() = runBlocking {
        val ny = PlaceSuggestion("New York", "NY", 40.7128, -74.0060)
        val la = PlaceSuggestion("Los Angeles", "CA", 34.0522, -118.2437)
        val pts = listOf(
            RouteGeoPoint(40.7128, -74.0060, 0.0),
            RouteGeoPoint(34.0522, -118.2437, 2800.0),
        )
        val plan = AbrpRouteEngine.simulateRouteWithChargers(
            origin = ny,
            destination = la,
            roadRoute = RoadRouteResult(distanceMiles = 2800.0, durationMinutes = 2400, points = pts),
            startSocPercent = 80.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_75,
            weather = WeatherCondition.COLD,
            preferredChargerTier = ChargerSpeedTier.FAST_800V,
            networkFilter = ChargerNetworkFilter.ANY_FAST,
            chargerResolver = { _, _, _, _ -> null },
        )
        assertEquals(10, plan.stops.size)
        assertNotNull("Exceeding max stops must warn user", plan.warningMessage)
        assertEquals("Uncovered miles must not falsely report 80% arrival", 0, plan.arrivalSocPercent)
    }

    @Test
    fun handlesShortTripBelowBufferGracefullyWithoutNegativeStopMile() = runBlocking {
        val a = PlaceSuggestion("Start", "", 37.77, -122.41)
        val b = PlaceSuggestion("End", "", 37.80, -122.41)
        val pts = listOf(RouteGeoPoint(37.77, -122.41, 0.0), RouteGeoPoint(37.80, -122.41, 4.0))
        val plan = AbrpRouteEngine.simulateRouteWithChargers(
            origin = a,
            destination = b,
            roadRoute = RoadRouteResult(distanceMiles = 4.0, durationMinutes = 8, points = pts),
            startSocPercent = 16.0,
            arrivalBufferPercent = 15,
            chargeToPercent = 80,
            batteryCapacityKwh = 77.4,
            speed = CruisingSpeed.HIGHWAY_70,
            weather = WeatherCondition.MILD,
            preferredChargerTier = ChargerSpeedTier.FAST_800V,
            networkFilter = ChargerNetworkFilter.ANY_FAST,
            chargerResolver = { _, _, _, _ -> null },
        )
        assertTrue(plan.stops.isEmpty())
        assertTrue(plan.arrivalSocPercent in 10..15)
        assertNotNull(plan.warningMessage)
    }

    @Test
    fun tripPathFilterRejectsJitterAndTeleportsAndAcceptsRealDriving() {
        // Stationary jitter (3m) rejected
        assertNull(
            TripPathFilter.acceptStepMeters(
                prevLat = 37.77490,
                prevLon = -122.41940,
                prevTimeMs = 1_000L,
                newLat = 37.77492,
                newLon = -122.41940,
                newTimeMs = 4_000L,
                accuracyMeters = 10f,
                reportedSpeedMps = 0.2f,
            ),
        )
        // Normal highway step (~90m in 3s = 30 m/s ≈ 67 mph) accepted
        val step = TripPathFilter.acceptStepMeters(
            prevLat = 37.77490,
            prevLon = -122.41940,
            prevTimeMs = 1_000L,
            newLat = 37.77571,
            newLon = -122.41940,
            newTimeMs = 4_000L,
            accuracyMeters = 8f,
            reportedSpeedMps = 28f,
        )
        assertNotNull(step)
        assertTrue(step!! in 80.0..100.0)
        // Impossible GPS teleport (~11 km in 2s) rejected
        assertNull(
            TripPathFilter.acceptStepMeters(
                prevLat = 37.77490,
                prevLon = -122.41940,
                prevTimeMs = 1_000L,
                newLat = 37.87490,
                newLon = -122.41940,
                newTimeMs = 3_000L,
                accuracyMeters = 10f,
                reportedSpeedMps = 20f,
            ),
        )
    }

    @Test
    fun resolvesTripDistancePriorityGpsPathThenOdometerThenOsrm() {
        val (d1, s1) = EvInsightsCalculator.resolveBestTripDistanceMiles(
            gpsPathMiles = 14.3,
            gpsPointsCount = 120,
            straightLineMiles = 8.1,
            odoDeltaMiles = 14.0,
            osrmRoadMiles = 14.1,
        )
        assertEquals(14.3, d1, 0.01)
        assertEquals("GPS Path", s1)

        // Tunnel GPS blackout where odometer is dramatically higher -> prefers Car Odometer
        val (d2, s2) = EvInsightsCalculator.resolveBestTripDistanceMiles(
            gpsPathMiles = 3.0,
            gpsPointsCount = 20,
            straightLineMiles = 11.0,
            odoDeltaMiles = 12.0,
            osrmRoadMiles = 12.1,
        )
        assertEquals(12.0, d2, 0.01)
        assertEquals("Car Odometer", s2)

        // No GPS path & no odometer -> uses OSRM road route instead of straight line
        val (d3, s3) = EvInsightsCalculator.resolveBestTripDistanceMiles(
            gpsPathMiles = 0.0,
            gpsPointsCount = 0,
            straightLineMiles = 5.4,
            odoDeltaMiles = null,
            osrmRoadMiles = 8.7,
        )
        assertEquals(8.7, d3, 0.01)
        assertEquals("Road Route", s3)
    }

    @Test
    fun physicsModelProducesRealisticSuburbanVsHighwayEfficiencyAndHvacFanScaling() {
        // 10 mi suburban drive @ 38 mph (17.0 m/s), 1.5s steps (~25.5m/step)
        val suburbanSteps = 630
        var suburbanKwh = 0.0
        repeat(suburbanSteps) {
            suburbanKwh += EvPhysicsEnergyModel.segmentEnergyKwh(25.5, 1.5, 17.0, 17.0, 0.0)
        }
        val suburbanMiles = (suburbanSteps * 25.5) / 1609.344
        val suburbanEff = suburbanMiles / suburbanKwh
        assertTrue("Suburban ~38 mph IONIQ 5 should be ~4.3-5.8 mi/kWh (got $suburbanEff)", suburbanEff in 4.2..6.2)

        // 10 mi highway drive @ 70 mph (31.3 m/s), 1.5s steps (~47.0m/step)
        val hwySteps = 342
        var hwyKwh = 0.0
        repeat(hwySteps) {
            hwyKwh += EvPhysicsEnergyModel.segmentEnergyKwh(47.0, 1.5, 31.3, 31.3, 0.0)
        }
        val hwyMiles = (hwySteps * 47.0) / 1609.344
        val hwyEff = hwyMiles / hwyKwh
        assertTrue("Highway 70 mph IONIQ 5 should be ~3.0-3.7 mi/kWh (got $hwyEff)", hwyEff in 2.9..3.8)
        assertTrue("Suburban efficiency must exceed highway efficiency", suburbanEff > hwyEff)

        // Fan speed scaling: Fan 7 heating draws significantly more watts than Fan 2 heating
        val lowFanW = EvPhysicsEnergyModel.estimateHvacExtraWatts(HvacClimateMode.HEAT, 2, 5.0, true)
        val highFanW = EvPhysicsEnergyModel.estimateHvacExtraWatts(HvacClimateMode.HEAT, 7, 5.0, true)
        assertTrue("Higher fan speed must draw more HVAC watts ($highFanW > $lowFanW)", highFanW > lowFanW * 1.5)

        // Climate OFF via Bluelink on AUTO draws 0 extra watts
        val offW = EvPhysicsEnergyModel.estimateHvacExtraWatts(HvacClimateMode.AUTO, 5, 5.0, false)
        assertEquals(0.0, offW, 0.01)
    }
}
