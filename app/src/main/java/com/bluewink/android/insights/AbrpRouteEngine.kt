package com.bluewink.android.insights

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class PlaceSuggestion(
    val displayName: String,
    val subtitle: String,
    val latitude: Double,
    val longitude: Double,
)

data class RouteGeoPoint(
    val latitude: Double,
    val longitude: Double,
    val cumulativeMiles: Double = 0.0,
)

enum class ChargerNetworkFilter(val label: String, val keywords: List<String>) {
    ANY_FAST("Any DC Fast", emptyList()),
    ELECTRIFY_AMERICA("Electrify America", listOf("electrify america", "electrify")),
    TESLA("Tesla Supercharger", listOf("tesla")),
    EVGO("EVgo", listOf("evgo")),
    CHARGEPOINT("ChargePoint", listOf("chargepoint")),
}

data class ChargerCandidate(
    val name: String,
    val network: String,
    val addressHint: String,
    val latitude: Double,
    val longitude: Double,
    val powerKw: Int,
    val stallCount: Int?,
    val isDcFast: Boolean,
    val isTesla400v: Boolean,
)

data class RealChargingStop(
    val stopNumber: Int,
    val stationName: String,
    val network: String,
    val addressHint: String,
    val latitude: Double,
    val longitude: Double,
    val powerKw: Int,
    val stallCount: Int?,
    val detourMiles: Double,
    val atRouteMile: Int,
    val legDistanceMiles: Int,
    val legDriveMinutes: Int,
    val arriveSocPercent: Int,
    val departSocPercent: Int,
    val energyAddedKwh: Double,
    val chargeMinutes: Int,
    val isEstimatedZone: Boolean = false,
)

data class AbrpRoutePlan(
    val origin: PlaceSuggestion,
    val destination: PlaceSuggestion,
    val totalDistanceMiles: Double,
    val driveMinutes: Int,
    val chargeMinutes: Int,
    val totalMinutes: Int,
    val startSocPercent: Int,
    val arrivalSocPercent: Int,
    val effectiveMiPerKwh: Double,
    val routePolyline: List<RouteGeoPoint>,
    val stops: List<RealChargingStop>,
    val finalLegMiles: Int,
    val finalLegMinutes: Int,
    val warningMessage: String? = null,
    val googleMapsMultiStopUrl: String,
)

data class RoadRouteResult(
    val distanceMiles: Double,
    val durationMinutes: Int,
    val points: List<RouteGeoPoint>,
)

private data class SimpleHttpResponse(
    val code: Int,
    val body: String?,
)

/**
 * 100% Free, Zero-API-Key ABRP-style EV Route Planner powered by:
 * - Photon / Nominatim (OpenStreetMap geocoding)
 * - OSRM (real highway driving routes & geometry)
 * - OpenStreetMap Overpass API (real DC Fast Charging stations along the route)
 * - IONIQ 5 / E-GMP real-world consumption & 800V / 400V charging curves
 */
object AbrpRouteEngine {
    private const val USER_AGENT = "Bluewink-EV-Android/1.0 (OpenStreetMap EV Route Planner)"
    private const val METERS_PER_MILE = 1609.344
    private const val EARTH_RADIUS_MILES = 3958.7613

    private val json = Json { ignoreUnknownKeys = true }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun searchPlaces(
        query: String,
        biasLat: Double? = null,
        biasLon: Double? = null,
    ): List<PlaceSuggestion> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()

        val photonResults = try {
            queryPhoton(trimmed, biasLat, biasLon)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (photonResults.isNotEmpty()) return@withContext photonResults

        try {
            queryNominatim(trimmed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchAmbientTempCelsius(lat: Double, lon: Double): Double? = withContext(Dispatchers.IO) {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m",
            lat,
            lon,
        )
        val resp = try {
            executeGet(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext null
        }
        if (resp.code !in 200..299 || resp.body.isNullOrBlank()) return@withContext null
        val root = runCatching { json.parseToJsonElement(resp.body) as? JsonObject }.getOrNull() ?: return@withContext null
        val current = root["current"] as? JsonObject ?: return@withContext null
        current["temperature_2m"]?.asDoubleOrNull()
    }

    suspend fun fetchDrivingDistanceMiles(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
    ): Double? = withContext(Dispatchers.IO) {
        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.5f,%.5f;%.5f,%.5f?overview=false&steps=false",
            startLon,
            startLat,
            endLon,
            endLat,
        )
        val resp = try {
            executeGet(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext null
        }
        if (resp.code !in 200..299 || resp.body.isNullOrBlank()) return@withContext null
        val root = runCatching { json.parseToJsonElement(resp.body) as? JsonObject }.getOrNull() ?: return@withContext null
        val first = (root["routes"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@withContext null
        val meters = first["distance"]?.asDoubleOrNull() ?: return@withContext null
        if (meters > 0.0) meters / METERS_PER_MILE else null
    }

    suspend fun planEvRoute(
        origin: PlaceSuggestion,
        destination: PlaceSuggestion,
        startSocPercent: Double,
        arrivalBufferPercent: Int,
        chargeToPercent: Int,
        batteryCapacityKwh: Double,
        speed: CruisingSpeed,
        weather: WeatherCondition,
        preferredChargerTier: ChargerSpeedTier,
        networkFilter: ChargerNetworkFilter,
    ): AbrpRoutePlan = withContext(Dispatchers.IO) {
        val roadRoute = fetchOsrmRoute(origin, destination)
        simulateRouteWithChargers(
            origin = origin,
            destination = destination,
            roadRoute = roadRoute,
            startSocPercent = startSocPercent,
            arrivalBufferPercent = arrivalBufferPercent,
            chargeToPercent = chargeToPercent,
            batteryCapacityKwh = batteryCapacityKwh,
            speed = speed,
            weather = weather,
            preferredChargerTier = preferredChargerTier,
            networkFilter = networkFilter,
            chargerResolver = { lat, lon, filter, tier ->
                findRealFastChargerNear(lat, lon, filter, tier)
            },
        )
    }

    internal suspend fun simulateRouteWithChargers(
        origin: PlaceSuggestion,
        destination: PlaceSuggestion,
        roadRoute: RoadRouteResult,
        startSocPercent: Double,
        arrivalBufferPercent: Int,
        chargeToPercent: Int,
        batteryCapacityKwh: Double,
        speed: CruisingSpeed,
        weather: WeatherCondition,
        preferredChargerTier: ChargerSpeedTier,
        networkFilter: ChargerNetworkFilter,
        chargerResolver: suspend (Double, Double, ChargerNetworkFilter, ChargerSpeedTier) -> ChargerCandidate?,
    ): AbrpRoutePlan {
        val baseRoadDistance = roadRoute.distanceMiles.coerceAtLeast(0.5)
        val baseRoadDriveMins = roadRoute.durationMinutes.coerceAtLeast(1)
        val buffer = arrivalBufferPercent.coerceIn(5, 35).toDouble()
        val maxChargeTarget = chargeToPercent.coerceIn((buffer + 15.0).toInt(), 95).toDouble()
        val effectiveMiPerKwh = speed.baseMiPerKwh * weather.multiplier
        val milesPerSocPercent = (batteryCapacityKwh * effectiveMiPerKwh) / 100.0

        val stops = mutableListOf<RealChargingStop>()
        var warning: String? = null
        var soc = startSocPercent.coerceIn(0.0, 100.0)
        var milesCovered = 0.0
        var totalDetourMiles = 0.0
        var pendingReturnDetourMiles = 0.0

        if (milesPerSocPercent <= 0.05) {
            return AbrpRoutePlan(
                origin = origin,
                destination = destination,
                totalDistanceMiles = baseRoadDistance,
                driveMinutes = baseRoadDriveMins,
                chargeMinutes = 0,
                totalMinutes = baseRoadDriveMins,
                startSocPercent = startSocPercent.roundToInt(),
                arrivalSocPercent = 0,
                effectiveMiPerKwh = effectiveMiPerKwh,
                routePolyline = decimatePolyline(roadRoute.points, 320),
                stops = emptyList(),
                finalLegMiles = baseRoadDistance.roundToInt(),
                finalLegMinutes = baseRoadDriveMins,
                warningMessage = "Battery efficiency or capacity is too low to compute a route.",
                googleMapsMultiStopUrl = buildGoogleMapsRouteUrl(origin, destination, emptyList()),
            )
        }

        // Immediate charging stop near origin if starting at/below buffer or within 1 mi of buffer on a highway trip
        val initialSafeMiles = (soc - buffer) * milesPerSocPercent
        if (soc <= buffer || (initialSafeMiles <= 1.0 && baseRoadDistance > 6.0)) {
            val neededForAll = buffer + (baseRoadDistance / milesPerSocPercent) + 3.0
            val targetSoc = min(maxChargeTarget, max(soc + 15.0, neededForAll)).coerceAtMost(95.0)
            val station = try {
                chargerResolver(origin.latitude, origin.longitude, networkFilter, preferredChargerTier)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val tierForStop = chargerTierForCandidate(station, preferredChargerTier)
            val energyAdded = ((targetSoc - soc).coerceAtLeast(0.0) / 100.0) * batteryCapacityKwh
            val chargeMins = EvJourneyPlanner.estimateChargeMinutes(soc, targetSoc, batteryCapacityKwh, tierForStop)
            val detour = station?.let { haversineMiles(origin.latitude, origin.longitude, it.latitude, it.longitude) } ?: 0.0
            stops.add(
                RealChargingStop(
                    stopNumber = 1,
                    stationName = station?.name ?: "DC Fast Charger near Start",
                    network = station?.network ?: networkFilter.label,
                    addressHint = station?.addressHint?.ifBlank { origin.displayName } ?: origin.displayName,
                    latitude = station?.latitude ?: origin.latitude,
                    longitude = station?.longitude ?: origin.longitude,
                    powerKw = station?.powerKw ?: defaultKwForTier(preferredChargerTier),
                    stallCount = station?.stallCount,
                    detourMiles = detour,
                    atRouteMile = 0,
                    legDistanceMiles = 0,
                    legDriveMinutes = 0,
                    arriveSocPercent = soc.roundToInt(),
                    departSocPercent = targetSoc.roundToInt(),
                    energyAddedKwh = energyAdded,
                    chargeMinutes = chargeMins,
                    isEstimatedZone = station == null,
                ),
            )
            soc = targetSoc
            warning = "Starting at or below ${buffer.toInt()}% — top up before hitting the highway."
        }

        val maxStopsGuard = 10
        var lastStopMile = 0.0
        while (milesCovered < baseRoadDistance - 0.5 && stops.size < maxStopsGuard) {
            val remainingRoadMiles = baseRoadDistance - milesCovered
            val remainingWithReturn = remainingRoadMiles + pendingReturnDetourMiles
            val safeRangeMiles = (soc - buffer).coerceAtLeast(0.0) * milesPerSocPercent

            if (safeRangeMiles >= remainingWithReturn) {
                soc -= (remainingWithReturn / milesPerSocPercent)
                milesCovered = baseRoadDistance
                break
            }

            // If the remaining stretch is very short (< 6 mi) and reachable before hitting 0%,
            // complete it directly with a low-arrival-buffer warning instead of failing.
            if (remainingRoadMiles <= 6.0) {
                val rawArrival = soc - (remainingWithReturn / milesPerSocPercent)
                soc = rawArrival.coerceAtLeast(0.0)
                milesCovered = baseRoadDistance
                if (rawArrival < buffer) {
                    warning = "Short final stretch arrives below your ${buffer.toInt()}% buffer — consider a brief top-up."
                }
                break
            }

            // Target a 3% SoC cushion above buffer for highway exit detours, strictly <= safeRangeMiles
            val cushionRangeMiles = ((soc - (buffer + 3.0)) * milesPerSocPercent).coerceAtLeast(0.0)
            val usableHighwayMiles = (min(safeRangeMiles, if (cushionRangeMiles > 5.0) cushionRangeMiles else safeRangeMiles) - pendingReturnDetourMiles)
                .coerceAtLeast(0.0)
            val targetLegMiles = min(usableHighwayMiles, remainingRoadMiles - 2.0)

            val stopMile = (milesCovered + targetLegMiles).coerceAtMost(baseRoadDistance - 2.0)
            if (stopMile <= milesCovered + 1.0) {
                warning = "Battery range per leg is too short for this route. Lower your arrival buffer or raise charge target."
                break
            }

            val routeCoord = interpolatePointAtMile(roadRoute.points, stopMile)
            val station = try {
                chargerResolver(routeCoord.latitude, routeCoord.longitude, networkFilter, preferredChargerTier)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            val detourMiles = station?.let {
                haversineMiles(routeCoord.latitude, routeCoord.longitude, it.latitude, it.longitude)
            } ?: 0.0
            val actualLegMiles = (stopMile - lastStopMile) + pendingReturnDetourMiles + detourMiles
            val rawArriveSoc = soc - (actualLegMiles / milesPerSocPercent)
            if (rawArriveSoc < 3.0 && warning == null) {
                warning = "Stop ${stops.size + 1} is off-route (${String.format(Locale.US, "%.1f", detourMiles)} mi detour) and arrives very low — reduce speed or add an earlier stop."
            }
            val arriveSoc = rawArriveSoc.coerceIn(0.0, 99.0)

            val remainingAfterStop = (baseRoadDistance - stopMile).coerceAtLeast(0.0)
            val socNeededForRest = buffer + ((remainingAfterStop + detourMiles) / milesPerSocPercent) + 4.0
            val minDepart = min(arriveSoc + 10.0, maxChargeTarget)
            val departSoc = if (socNeededForRest <= maxChargeTarget) {
                socNeededForRest.coerceIn(minDepart, maxChargeTarget)
            } else {
                maxChargeTarget
            }

            val tierForStop = chargerTierForCandidate(station, preferredChargerTier)
            val energyAdded = ((departSoc - arriveSoc).coerceAtLeast(0.0) / 100.0) * batteryCapacityKwh
            val chargeMins = EvJourneyPlanner.estimateChargeMinutes(arriveSoc, departSoc, batteryCapacityKwh, tierForStop)
            val legDriveMins = ceil((actualLegMiles / baseRoadDistance) * baseRoadDriveMins).toInt().coerceAtLeast(5)

            stops.add(
                RealChargingStop(
                    stopNumber = stops.size + 1,
                    stationName = station?.name ?: "Highway DC Fast Zone",
                    network = station?.network ?: "Tap Maps to pick station",
                    addressHint = station?.addressHint?.ifBlank {
                        String.format(Locale.US, "%.3f, %.3f", routeCoord.latitude, routeCoord.longitude)
                    } ?: String.format(Locale.US, "%.3f, %.3f", routeCoord.latitude, routeCoord.longitude),
                    latitude = station?.latitude ?: routeCoord.latitude,
                    longitude = station?.longitude ?: routeCoord.longitude,
                    powerKw = station?.powerKw ?: defaultKwForTier(preferredChargerTier),
                    stallCount = station?.stallCount,
                    detourMiles = detourMiles,
                    atRouteMile = stopMile.roundToInt(),
                    legDistanceMiles = actualLegMiles.roundToInt(),
                    legDriveMinutes = legDriveMins,
                    arriveSocPercent = arriveSoc.roundToInt(),
                    departSocPercent = departSoc.roundToInt(),
                    energyAddedKwh = energyAdded,
                    chargeMinutes = chargeMins,
                    isEstimatedZone = station == null,
                ),
            )

            totalDetourMiles += detourMiles * 2.0
            pendingReturnDetourMiles = detourMiles
            milesCovered = stopMile
            lastStopMile = stopMile
            soc = departSoc
        }

        // If loop terminated early (e.g. > maxStopsGuard), deduct remaining stretch accurately and warn
        if (milesCovered < baseRoadDistance - 0.5) {
            val uncovered = (baseRoadDistance - milesCovered) + pendingReturnDetourMiles
            soc = (soc - (uncovered / milesPerSocPercent)).coerceAtLeast(0.0)
            if (warning == null) {
                warning = "Route exceeds the $maxStopsGuard-stop limit — split into shorter legs for full stop details."
            }
        }

        val totalDistanceWithDetours = baseRoadDistance + totalDetourMiles
        val detourDriveMins = if (totalDetourMiles > 0.1) {
            ceil((totalDetourMiles / 35.0) * 60.0).toInt()
        } else {
            0
        }
        val totalDriveMins = baseRoadDriveMins + detourDriveMins
        val finalLegMiles = (baseRoadDistance - lastStopMile).coerceAtLeast(0.0) + pendingReturnDetourMiles
        val finalLegMinutes = if (stops.isEmpty()) {
            totalDriveMins
        } else {
            ceil((finalLegMiles / totalDistanceWithDetours) * totalDriveMins).toInt().coerceAtLeast(1)
        }
        val totalChargeMinutes = stops.sumOf { it.chargeMinutes }

        return AbrpRoutePlan(
            origin = origin,
            destination = destination,
            totalDistanceMiles = totalDistanceWithDetours,
            driveMinutes = totalDriveMins,
            chargeMinutes = totalChargeMinutes,
            totalMinutes = totalDriveMins + totalChargeMinutes,
            startSocPercent = startSocPercent.roundToInt(),
            arrivalSocPercent = soc.roundToInt().coerceIn(0, 100),
            effectiveMiPerKwh = effectiveMiPerKwh,
            routePolyline = decimatePolyline(roadRoute.points, 320),
            stops = stops,
            finalLegMiles = finalLegMiles.roundToInt(),
            finalLegMinutes = finalLegMinutes,
            warningMessage = warning,
            googleMapsMultiStopUrl = buildGoogleMapsRouteUrl(origin, destination, stops),
        )
    }

    fun buildGoogleMapsRouteUrl(
        origin: PlaceSuggestion,
        destination: PlaceSuggestion,
        stops: List<RealChargingStop>,
    ): String {
        val originParam = String.format(Locale.US, "%.5f,%.5f", origin.latitude, origin.longitude)
        val destParam = String.format(Locale.US, "%.5f,%.5f", destination.latitude, destination.longitude)
        val base = "https://www.google.com/maps/dir/?api=1&origin=$originParam&destination=$destParam&travelmode=driving"
        val validStops = stops.take(9)
        if (validStops.isEmpty()) return base
        val waypoints = validStops.joinToString("|") {
            String.format(Locale.US, "%.5f,%.5f", it.latitude, it.longitude)
        }
        return "$base&waypoints=${URLEncoder.encode(waypoints, StandardCharsets.UTF_8.name())}"
    }

    internal fun rankChargerCandidates(
        candidates: List<ChargerCandidate>,
        targetLat: Double,
        targetLon: Double,
        networkFilter: ChargerNetworkFilter,
        preferredTier: ChargerSpeedTier,
        requireExactNetwork: Boolean = false,
    ): ChargerCandidate? {
        val dcCandidates = candidates.filter { it.isDcFast }
        if (dcCandidates.isEmpty()) return null

        val pool = if (networkFilter == ChargerNetworkFilter.ANY_FAST) {
            dcCandidates
        } else {
            val matched = dcCandidates.filter { cand ->
                val hay = "${cand.network} ${cand.name}".lowercase(Locale.US)
                networkFilter.keywords.any { kw -> hay.contains(kw) }
            }
            if (requireExactNetwork) matched else matched.ifEmpty { dcCandidates }
        }
        if (pool.isEmpty()) return null

        return pool.maxByOrNull { cand ->
            val detour = haversineMiles(targetLat, targetLon, cand.latitude, cand.longitude)
            var score = 0.0
            // Strong preference for minimal highway detour
            score -= detour * 8.0
            // Power bonus tailored to IONIQ 5 800V architecture
            score += when {
                cand.powerKw >= 250 && !cand.isTesla400v -> 45.0
                cand.powerKw >= 150 && !cand.isTesla400v -> 32.0
                cand.isTesla400v && preferredTier == ChargerSpeedTier.TESLA_400V -> 40.0
                cand.isTesla400v -> 18.0
                else -> (cand.powerKw / 10.0).coerceAtMost(20.0)
            }
            // Reliability bonus for multi-stall plazas
            score += ((cand.stallCount ?: 2).coerceAtMost(12)) * 1.5
            score
        }
    }

    internal fun interpolatePointAtMile(points: List<RouteGeoPoint>, targetMile: Double): RouteGeoPoint {
        if (points.isEmpty()) return RouteGeoPoint(0.0, 0.0, 0.0)
        if (targetMile <= 0.0 || points.size == 1) return points.first()
        if (targetMile >= points.last().cumulativeMiles) return points.last()

        var low = 0
        var high = points.lastIndex
        while (low + 1 < high) {
            val mid = (low + high) ushr 1
            if (points[mid].cumulativeMiles < targetMile) low = mid else high = mid
        }
        val a = points[low]
        val b = points[high]
        val span = (b.cumulativeMiles - a.cumulativeMiles).coerceAtLeast(1e-6)
        val frac = ((targetMile - a.cumulativeMiles) / span).coerceIn(0.0, 1.0)
        return RouteGeoPoint(
            latitude = a.latitude + (b.latitude - a.latitude) * frac,
            longitude = a.longitude + (b.longitude - a.longitude) * frac,
            cumulativeMiles = targetMile,
        )
    }

    internal fun decimatePolyline(points: List<RouteGeoPoint>, maxPoints: Int): List<RouteGeoPoint> {
        if (points.size <= maxPoints || maxPoints < 2) return points
        val result = ArrayList<RouteGeoPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints - 1) {
            result.add(points[(i * step).roundToInt().coerceIn(0, points.lastIndex)])
        }
        result.add(points.last())
        return result
    }

    internal fun haversineMiles(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2.0 * EARTH_RADIUS_MILES * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private fun chargerTierForCandidate(
        candidate: ChargerCandidate?,
        fallback: ChargerSpeedTier,
    ): ChargerSpeedTier {
        if (candidate == null) return fallback
        return when {
            candidate.isTesla400v -> ChargerSpeedTier.TESLA_400V
            candidate.powerKw >= 200 -> ChargerSpeedTier.FAST_800V
            else -> ChargerSpeedTier.DC_150KW
        }
    }

    private fun defaultKwForTier(tier: ChargerSpeedTier): Int = when (tier) {
        ChargerSpeedTier.FAST_800V -> 350
        ChargerSpeedTier.DC_150KW -> 150
        ChargerSpeedTier.TESLA_400V -> 97
    }

    private suspend fun queryPhoton(query: String, biasLat: Double?, biasLon: Double?): List<PlaceSuggestion> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val bias = if (biasLat != null && biasLon != null) {
            String.format(Locale.US, "&lat=%.4f&lon=%.4f", biasLat, biasLon)
        } else {
            ""
        }
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=6&lang=en$bias"
        val resp = executeGet(url)
        if (resp.code !in 200..299 || resp.body.isNullOrBlank()) return emptyList()
        val root = json.parseToJsonElement(resp.body) as? JsonObject ?: return emptyList()
        val features = root["features"] as? JsonArray ?: return emptyList()

        return features.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val coords = (obj["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray ?: return@mapNotNull null
            if (coords.size < 2) return@mapNotNull null
            val lon = coords[0].asDoubleOrNull() ?: return@mapNotNull null
            val lat = coords[1].asDoubleOrNull() ?: return@mapNotNull null
            val props = obj["properties"] as? JsonObject ?: return@mapNotNull null
            val name = props.str("name")
                ?: props.str("street")
                ?: props.str("city")
                ?: return@mapNotNull null
            val parts = listOfNotNull(
                props.str("city")?.takeIf { !it.equals(name, ignoreCase = true) },
                props.str("state"),
                props.str("country"),
            )
            PlaceSuggestion(
                displayName = name,
                subtitle = parts.joinToString(", "),
                latitude = lat,
                longitude = lon,
            )
        }.distinctBy { "${it.displayName}|${it.subtitle}" }
    }

    private suspend fun queryNominatim(query: String): List<PlaceSuggestion> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://nominatim.openstreetmap.org/search?format=json&limit=6&addressdetails=1&q=$encoded"
        val resp = executeGet(url)
        if (resp.code !in 200..299 || resp.body.isNullOrBlank()) return emptyList()
        val arr = json.parseToJsonElement(resp.body) as? JsonArray ?: return emptyList()

        return arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val lat = obj.str("lat")?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = obj.str("lon")?.toDoubleOrNull() ?: return@mapNotNull null
            val full = obj.str("display_name").orEmpty()
            val segments = full.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            val title = segments.firstOrNull() ?: return@mapNotNull null
            val subtitle = segments.drop(1).take(3).joinToString(", ")
            PlaceSuggestion(
                displayName = title,
                subtitle = subtitle,
                latitude = lat,
                longitude = lon,
            )
        }
    }

    private suspend fun fetchOsrmRoute(origin: PlaceSuggestion, destination: PlaceSuggestion): RoadRouteResult {
        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.5f,%.5f;%.5f,%.5f?overview=full&geometries=geojson&steps=false",
            origin.longitude,
            origin.latitude,
            destination.longitude,
            destination.latitude,
        )
        val resp = try {
            executeGet(url)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw IllegalStateException("Could not reach the free road routing server. Check internet connection or use Offline Mode.")
        }

        val root = resp.body?.let { body ->
            runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        }
        val osrmCode = root?.str("code")
        if (resp.code == 400 || osrmCode == "NoRoute" || osrmCode == "NoSegment") {
            throw IllegalStateException("No driving route found between these two locations.")
        }
        if (resp.code !in 200..299 || root == null) {
            throw IllegalStateException("Free road routing server is temporarily busy (HTTP ${resp.code}). Try again or use Offline Mode.")
        }

        val routes = root["routes"] as? JsonArray
        val first = routes?.firstOrNull() as? JsonObject
            ?: throw IllegalStateException("No driving route found between these two locations.")

        val distanceMiles = (first["distance"]?.asDoubleOrNull() ?: 0.0) / METERS_PER_MILE
        val durationMinutes = ceil((first["duration"]?.asDoubleOrNull() ?: 0.0) / 60.0).toInt().coerceAtLeast(1)
        val coords = (first["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray
            ?: throw IllegalStateException("Route geometry missing.")

        val rawPoints = ArrayList<RouteGeoPoint>(coords.size)
        var rawCumulative = 0.0
        var prevLat: Double? = null
        var prevLon: Double? = null
        for (coordElem in coords) {
            val pair = coordElem as? JsonArray ?: continue
            if (pair.size < 2) continue
            val lon = pair[0].asDoubleOrNull() ?: continue
            val lat = pair[1].asDoubleOrNull() ?: continue
            if (prevLat != null && prevLon != null) {
                rawCumulative += haversineMiles(prevLat, prevLon, lat, lon)
            }
            rawPoints.add(RouteGeoPoint(lat, lon, rawCumulative))
            prevLat = lat
            prevLon = lon
        }

        if (rawPoints.size < 2) {
            throw IllegalStateException("Route has too few points to map.")
        }

        val scale = if (rawCumulative > 0.01) distanceMiles / rawCumulative else 1.0
        val scaledPoints = rawPoints.map { it.copy(cumulativeMiles = it.cumulativeMiles * scale) }

        return RoadRouteResult(
            distanceMiles = distanceMiles,
            durationMinutes = durationMinutes,
            points = scaledPoints,
        )
    }

    private suspend fun findRealFastChargerNear(
        lat: Double,
        lon: Double,
        networkFilter: ChargerNetworkFilter,
        preferredTier: ChargerSpeedTier,
    ): ChargerCandidate? {
        var fallbackCandidate: ChargerCandidate? = null
        for (radiusMeters in listOf(16_000, 32_000)) {
            val candidates = queryOverpassChargers(lat, lon, radiusMeters)
            if (networkFilter != ChargerNetworkFilter.ANY_FAST) {
                val exactMatch = rankChargerCandidates(
                    candidates = candidates,
                    targetLat = lat,
                    targetLon = lon,
                    networkFilter = networkFilter,
                    preferredTier = preferredTier,
                    requireExactNetwork = true,
                )
                if (exactMatch != null) return exactMatch
                if (fallbackCandidate == null) {
                    fallbackCandidate = rankChargerCandidates(
                        candidates = candidates,
                        targetLat = lat,
                        targetLon = lon,
                        networkFilter = ChargerNetworkFilter.ANY_FAST,
                        preferredTier = preferredTier,
                    )
                }
            } else {
                val best = rankChargerCandidates(
                    candidates = candidates,
                    targetLat = lat,
                    targetLon = lon,
                    networkFilter = ChargerNetworkFilter.ANY_FAST,
                    preferredTier = preferredTier,
                )
                if (best != null) return best
            }
        }
        return fallbackCandidate
    }

    private suspend fun queryOverpassChargers(lat: Double, lon: Double, radiusMeters: Int): List<ChargerCandidate> {
        // Filter directly for DC fast sockets or known DC fast networks so urban L2 AC stations never crowd out results
        val loc = String.format(Locale.US, "around:%d,%.5f,%.5f", radiusMeters, lat, lon)
        val overpassQuery = buildString {
            append("[out:json][timeout:12];(")
            append("""nwr["amenity"="charging_station"]["socket:type1_combo"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:ccs"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:type2_combo"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:tesla_supercharger"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:tesla_supercharger_ccs"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:nacs"]($loc);""")
            append("""nwr["amenity"="charging_station"]["socket:chademo"]($loc);""")
            append("""nwr["amenity"="charging_station"]["brand"~"Electrify America|EVgo|Tesla|IONNA|Rivian|Francis",i]($loc);""")
            append("""nwr["amenity"="charging_station"]["network"~"Electrify America|EVgo|Tesla|IONNA|Rivian|Francis",i]($loc);""")
            append(");out center tags 150;")
        }
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
        )
        var responseBody: String? = null
        val encodedForm = "data=" + URLEncoder.encode(overpassQuery, StandardCharsets.UTF_8.name())
        for (endpoint in endpoints) {
            val resp = try {
                executePostForm(endpoint, encodedForm)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (resp != null && resp.code in 200..299 && !resp.body.isNullOrBlank()) {
                responseBody = resp.body
                break
            }
        }
        if (responseBody == null) return emptyList()

        val root = runCatching { json.parseToJsonElement(responseBody) as? JsonObject }.getOrNull() ?: return emptyList()
        val elements = root["elements"] as? JsonArray ?: return emptyList()

        return elements.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val center = obj["center"] as? JsonObject
            val cLat = obj["lat"]?.asDoubleOrNull() ?: center?.get("lat")?.asDoubleOrNull() ?: return@mapNotNull null
            val cLon = obj["lon"]?.asDoubleOrNull() ?: center?.get("lon")?.asDoubleOrNull() ?: return@mapNotNull null
            val tags = obj["tags"] as? JsonObject ?: return@mapNotNull null
            parseOsmChargerCandidate(cLat, cLon, tags)
        }
    }

    internal fun parseOsmChargerCandidate(lat: Double, lon: Double, tags: JsonObject): ChargerCandidate? {
        val brandTag = tags.str("brand").orEmpty()
        val networkTag = tags.str("network").orEmpty()
        val operatorTag = tags.str("operator").orEmpty()
        val displayBrand = networkTag.ifBlank { brandTag.ifBlank { operatorTag } }
        val name = tags.str("name") ?: displayBrand.ifBlank { "DC Fast Charger" }
        val combined = "$name $brandTag $networkTag $operatorTag".lowercase(Locale.US)

        val hasCcs = tags.hasActiveTag("socket:type1_combo") || tags.hasActiveTag("socket:ccs") ||
            tags.hasActiveTag("socket:type2_combo")
        val hasSuperchargerSocket = tags.hasActiveTag("socket:tesla_supercharger") ||
            tags.hasActiveTag("socket:tesla_supercharger_ccs")
        val hasChademo = tags.hasActiveTag("socket:chademo")

        val parsedKw = listOfNotNull(
            parsePowerKw(tags.str("socket:type1_combo:output")),
            parsePowerKw(tags.str("socket:ccs:output")),
            parsePowerKw(tags.str("socket:type2_combo:output")),
            parsePowerKw(tags.str("socket:nacs:output")),
            parsePowerKw(tags.str("socket:tesla_supercharger:output")),
            parsePowerKw(tags.str("socket:tesla_supercharger_ccs:output")),
            parsePowerKw(tags.str("maxpower")),
            parsePowerKw(tags.str("output")),
        ).maxOrNull()

        // Explicit slow AC power (< 40 kW) is NEVER a DC fast charger (rejects Tesla Destination L2 / J1772 / slow NACS)
        if (parsedKw != null && parsedKw < 40) return null
        if (combined.contains("destination") && !combined.contains("supercharger") && (parsedKw ?: 0) < 50) return null

        val isTeslaSupercharger = combined.contains("tesla") && (
            combined.contains("supercharger") || hasSuperchargerSocket || (parsedKw ?: 0) >= 50
            )
        val isKnownFastNetwork = combined.contains("electrify america") ||
            combined.contains("evgo") ||
            combined.contains("ionna") ||
            combined.contains("rivian adventure") ||
            combined.contains("francis energy") ||
            isTeslaSupercharger

        val inferredKw = parsedKw ?: when {
            combined.contains("electrify america") || combined.contains("ionna") -> 350
            isTeslaSupercharger -> 250
            combined.contains("evgo") || combined.contains("rivian adventure") -> 200
            hasCcs || hasSuperchargerSocket -> 150
            hasChademo -> 50
            else -> 0
        }

        val isDcFast = inferredKw >= 45 || hasCcs || hasSuperchargerSocket || isKnownFastNetwork
        if (!isDcFast) return null

        val stalls = tags.str("capacity")?.toIntOrNull()
            ?: tags.str("socket:type1_combo")?.toIntOrNull()
            ?: tags.str("socket:tesla_supercharger")?.toIntOrNull()
            ?: tags.str("socket:nacs")?.toIntOrNull()

        val addrParts = listOfNotNull(
            tags.str("addr:street"),
            tags.str("addr:city"),
            tags.str("addr:state"),
        )

        return ChargerCandidate(
            name = name,
            network = displayBrand.ifBlank { if (isTeslaSupercharger) "Tesla Supercharger" else "DC Fast Charging" },
            addressHint = addrParts.joinToString(", "),
            latitude = lat,
            longitude = lon,
            powerKw = if (isTeslaSupercharger) 97 else inferredKw.coerceAtLeast(50),
            stallCount = stalls,
            isDcFast = true,
            isTesla400v = isTeslaSupercharger,
        )
    }

    internal fun parsePowerKw(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val segments = raw.split(Regex("[;,/]"))
        val values = segments.mapNotNull { seg ->
            val trimmed = seg.trim()
            val lower = trimmed.lowercase(Locale.US)
            val match = Regex("(\\d+(?:\\.\\d+)?)").find(lower) ?: return@mapNotNull null
            val num = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            when {
                lower.contains("kw") -> num.roundToInt()
                lower.contains("w") -> (num / 1000.0).roundToInt()
                Regex("^\\d+(?:\\.\\d+)?$").matches(trimmed) && num >= 1 -> num.roundToInt()
                else -> null
            }
        }
        return values.maxOrNull()
    }

    private suspend fun executeGet(url: String): SimpleHttpResponse {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        return awaitCall(req)
    }

    private suspend fun executePostForm(url: String, formBody: String): SimpleHttpResponse {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(formBody.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
            .build()
        return awaitCall(req)
    }

    private suspend fun awaitCall(req: Request): SimpleHttpResponse =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val body = runCatching { resp.body?.string() }.getOrNull()
                        if (cont.isActive) {
                            cont.resume(SimpleHttpResponse(resp.code, body))
                        }
                    }
                }
            })
        }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

    private fun JsonObject.hasActiveTag(key: String): Boolean {
        val value = str(key)?.lowercase(Locale.US) ?: return false
        return value !in setOf("no", "0", "false", "none")
    }

    private fun JsonElement.asDoubleOrNull(): Double? =
        (this as? JsonPrimitive)?.content?.toDoubleOrNull()
}
