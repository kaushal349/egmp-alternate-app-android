package com.bluewink.android.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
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
import com.bluewink.android.parking.LiveNavigationTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/**
 * 100% free OpenStreetMap embedded walking map (osmdroid) with automatic offline tile caching.
 * Shows real streets, buildings, your live blue-dot, walking route polyline, and parked car pin.
 */
@Composable
fun OfflineStreetMapCard(
    spot: ParkedSpot,
    telemetry: LiveNavigationTelemetry,
    darkMode: DarkModePreference,
    isAlignedOrArrived: Boolean,
    onOpenExternalMaps: () -> Unit,
) {
    val context = LocalContext.current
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

    // Configure osmdroid tile cache directory cleanly in app cacheDir
    val mapView = remember(context) {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "${context.packageName}/1.0"
        cfg.osmdroidBasePath = File(context.cacheDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles").apply { mkdirs() }

        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 13.0
            maxZoomLevel = 20.0
            controller.setZoom(17.5)
            controller.setCenter(GeoPoint(spot.latitude, spot.longitude))
        }
    }

    // Lifecycle binding for MapView
    DisposableEffect(lifecycleOwner, mapView) {
        mapView.onResume()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { mapView.onPause() }
            runCatching { mapView.onDetach() }
        }
    }

    // Pre-cache ~500m of street tiles around parked spot (zoom 15..18) for 100% offline walking later
    LaunchedEffect(spot.id) {
        withContext(Dispatchers.IO) {
            runCatching {
                val delta = 0.0045 // ~500m radius
                val box = BoundingBox(
                    spot.latitude + delta,
                    spot.longitude + delta,
                    spot.latitude - delta,
                    spot.longitude - delta,
                )
                CacheManager(mapView).downloadAreaAsyncNoUI(context, box, 15, 18, null)
            }
        }
    }

    // Center camera when spot changes or user taps Recenter
    LaunchedEffect(spot.id, recenterTrigger) {
        val carPoint = GeoPoint(spot.latitude, spot.longitude)
        val uLat = telemetry.latitude
        val uLon = telemetry.longitude
        if (uLat != null && uLon != null) {
            val midLat = (spot.latitude + uLat) / 2.0
            val midLon = (spot.longitude + uLon) / 2.0
            mapView.controller.animateTo(GeoPoint(midLat, midLon))
        } else {
            mapView.controller.animateTo(carPoint)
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
                factory = { mapView },
                update = { view ->
                    // Match dark mode cleanly on OLED
                    view.overlayManager.tilesOverlay.setColorFilter(
                        if (isDark) TilesOverlay.INVERT_COLORS else null,
                    )

                    view.overlays.clear()
                    val carGeo = GeoPoint(spot.latitude, spot.longitude)
                    val uLat = telemetry.latitude
                    val uLon = telemetry.longitude

                    // Walking route line from live user location to parked car
                    if (uLat != null && uLon != null) {
                        val userGeo = GeoPoint(uLat, uLon)
                        val routeLine = Polyline(view).apply {
                            setPoints(listOf(userGeo, carGeo))
                            outlinePaint.color = routeColor
                            outlinePaint.strokeWidth = 9f
                            outlinePaint.strokeCap = Paint.Cap.ROUND
                        }
                        view.overlays.add(routeLine)

                        // Live user blue-dot marker
                        val userMarker = Marker(view).apply {
                            position = userGeo
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            icon = createBlueDotDrawable(context)
                            setInfoWindow(null)
                        }
                        view.overlays.add(userMarker)
                    }

                    // Parked car pin marker
                    val carMarker = Marker(view).apply {
                        position = carGeo
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = spot.deviceName?.ifBlank { "Parked Car" } ?: "Parked Car"
                        icon = createCarPinDrawable(context, pinColor)
                    }
                    view.overlays.add(carMarker)

                    view.invalidate()
                },
            )

            // Top-left floating chip: Offline Map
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

            // Top-right floating button: Full Maps walking directions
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

            // Bottom-right floating Recenter button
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
