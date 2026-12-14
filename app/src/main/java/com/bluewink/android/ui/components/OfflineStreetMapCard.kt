package com.bluewink.android.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.ParkedSpot
import com.bluewink.android.parking.ParkingNavigationMath
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import java.util.Collections
import kotlin.math.max
import kotlin.math.min

private val precachedSpotIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

/**
 * 100% free OpenStreetMap embedded walking map (osmdroid) with automatic offline tile caching.
 * Takes only userLat/userLon (not compass ticks) and reuses overlays/drawables in-place so
 * compass updates at 20 Hz never trigger bitmap allocations or map redraw thrash.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun OfflineStreetMapCard(
    spot: ParkedSpot,
    userLat: Double?,
    userLon: Double?,
    darkMode: DarkModePreference,
    isAlignedOrArrived: Boolean,
    onOpenExternalMaps: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext }
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (darkMode) {
        DarkModePreference.SYSTEM -> systemDark
        DarkModePreference.LIGHT -> false
        DarkModePreference.DARK -> true
    }

    val primaryArgb = MaterialTheme.colorScheme.primary.toArgb()
    val mintArgb = AndroidColor.parseColor("#00C896")
    val routeColor = if (isAlignedOrArrived) mintArgb else AndroidColor.parseColor("#4285F4")
    val pinColor = if (isAlignedOrArrived) mintArgb else primaryArgb

    var recenterTrigger by remember { mutableIntStateOf(0) }

    val blueDotDrawable = remember(appContext) { createBlueDotDrawable(appContext) }
    val carPinDrawable = remember(appContext, pinColor) { createCarPinDrawable(appContext, pinColor) }

    // Create MapView and persistent overlays ONCE
    val mapHolder = remember(context) {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "${appContext.packageName}/1.0"
        val osmRoot = File(appContext.noBackupFilesDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = osmRoot
        cfg.osmdroidTileCache = File(osmRoot, "tiles").apply { mkdirs() }

        val view = MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 13.0
            maxZoomLevel = 19.5
            controller.setZoom(17.5)
            controller.setCenter(GeoPoint(spot.latitude, spot.longitude))
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }
        val routeLine = Polyline(view).apply {
            outlinePaint.strokeWidth = 9f
            outlinePaint.strokeCap = Paint.Cap.ROUND
            isVisible = false
        }
        val userMarker = Marker(view).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = blueDotDrawable
            setInfoWindow(null)
            isEnabled = false
        }
        val carMarker = Marker(view).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            position = GeoPoint(spot.latitude, spot.longitude)
            title = spot.deviceName?.ifBlank { "Parked Car" } ?: "Parked Car"
            icon = carPinDrawable
        }
        view.overlays.add(routeLine)
        view.overlays.add(userMarker)
        view.overlays.add(carMarker)
        MapOverlayHolder(view, routeLine, userMarker, carMarker)
    }

    // Lifecycle & CacheManager task cancellation (cancel BEFORE onDetach so SQLite stays healthy)
    DisposableEffect(lifecycleOwner, mapHolder, spot.id) {
        var cacheTask: CacheManager.CacheManagerTask? = null
        if (precachedSpotIds.add(spot.id)) {
            runCatching {
                val delta = 0.0040 // ~450m radius around parked spot
                val north = (spot.latitude + delta).coerceIn(-85.05, 85.05)
                val south = (spot.latitude - delta).coerceIn(-85.05, 85.05)
                val east = (spot.longitude + delta).coerceIn(-180.0, 180.0)
                val west = (spot.longitude - delta).coerceIn(-180.0, 180.0)
                if (north > south && east > west) {
                    val box = BoundingBox(north, east, south, west)
                    // Must be invoked on Main thread (osmdroid AsyncTask executes downloads in background)
                    cacheTask = CacheManager(mapHolder.mapView).downloadAreaAsyncNoUI(
                        appContext,
                        box,
                        15,
                        17,
                        null,
                    )
                }
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapHolder.mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapHolder.mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { cacheTask?.cancel(true) }
            runCatching { mapHolder.mapView.onPause() }
            runCatching { mapHolder.mapView.onDetach() }
        }
    }

    // Frame both user & car on spot change or when Recenter is tapped
    LaunchedEffect(spot.id, recenterTrigger) {
        val carPoint = GeoPoint(spot.latitude, spot.longitude)
        if (userLat != null && userLon != null) {
            val distMeters = ParkingNavigationMath.distanceMeters(userLat, userLon, spot.latitude, spot.longitude)
            if (distMeters > 35.0) {
                val padLat = max(kotlin.math.abs(spot.latitude - userLat) * 0.35, 0.0005)
                val padLon = max(kotlin.math.abs(spot.longitude - userLon) * 0.35, 0.0005)
                val north = (max(spot.latitude, userLat) + padLat).coerceIn(-85.05, 85.05)
                val south = (min(spot.latitude, userLat) - padLat).coerceIn(-85.05, 85.05)
                val east = (max(spot.longitude, userLon) + padLon).coerceIn(-180.0, 180.0)
                val west = (min(spot.longitude, userLon) - padLon).coerceIn(-180.0, 180.0)
                if (north > south && east > west) {
                    runCatching {
                        mapHolder.mapView.zoomToBoundingBox(BoundingBox(north, east, south, west), true, 48, 18.5, 350L)
                    }.onFailure {
                        mapHolder.mapView.controller.animateTo(carPoint)
                    }
                }
            } else {
                mapHolder.mapView.controller.setZoom(18.0)
                mapHolder.mapView.controller.animateTo(carPoint)
            }
        } else {
            mapHolder.mapView.controller.setZoom(17.5)
            mapHolder.mapView.controller.animateTo(carPoint)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(216.dp),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 2.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { mapHolder.mapView },
                update = { view ->
                    view.overlayManager.tilesOverlay.setColorFilter(
                        if (isDark) TilesOverlay.INVERT_COLORS else null,
                    )

                    val carGeo = GeoPoint(spot.latitude, spot.longitude)
                    mapHolder.carMarker.position = carGeo
                    mapHolder.carMarker.title = spot.deviceName?.ifBlank { "Parked Car" } ?: "Parked Car"
                    mapHolder.carMarker.icon = carPinDrawable

                    if (userLat != null && userLon != null) {
                        val userGeo = GeoPoint(userLat, userLon)
                        mapHolder.routeLine.setPoints(listOf(userGeo, carGeo))
                        mapHolder.routeLine.outlinePaint.color = routeColor
                        mapHolder.routeLine.isVisible = true

                        mapHolder.userMarker.position = userGeo
                        mapHolder.userMarker.isEnabled = true
                    } else {
                        mapHolder.routeLine.isVisible = false
                        mapHolder.userMarker.isEnabled = false
                    }

                    view.invalidate()
                },
            )

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                shape = RoundedCornerShape(100.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shadowElevation = 2.dp,
            ) {
                Text(
                    text = "Offline Map",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .clickable(onClick = onOpenExternalMaps),
                shape = RoundedCornerShape(100.dp),
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DirectionsWalk,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Maps",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable { recenterTrigger++ },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "Recenter map",
                        modifier = Modifier.size(19.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

private class MapOverlayHolder(
    val mapView: MapView,
    val routeLine: Polyline,
    val userMarker: Marker,
    val carMarker: Marker,
)

private fun createBlueDotDrawable(context: Context): BitmapDrawable {
    val size = (22 * context.resources.displayMetrics.density).toInt().coerceAtLeast(24)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val c = size / 2f
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.argb(65, 66, 133, 244)
    }
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
    }
    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#4285F4")
    }
    canvas.drawCircle(c, c, c, haloPaint)
    canvas.drawCircle(c, c, c * 0.62f, ringPaint)
    canvas.drawCircle(c, c, c * 0.45f, dotPaint)
    return BitmapDrawable(context.resources, bmp)
}

private fun createCarPinDrawable(context: Context, fillColor: Int): BitmapDrawable {
    val size = (30 * context.resources.displayMetrics.density).toInt().coerceAtLeast(32)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val c = size / 2f
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        alpha = 65
    }
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = size * 0.42f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    canvas.drawCircle(c, c, c, haloPaint)
    canvas.drawCircle(c, c, c * 0.68f, ringPaint)
    canvas.drawCircle(c, c, c * 0.56f, fillPaint)
    val textY = c - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText("P", c, textY, textPaint)
    return BitmapDrawable(context.resources, bmp)
}
