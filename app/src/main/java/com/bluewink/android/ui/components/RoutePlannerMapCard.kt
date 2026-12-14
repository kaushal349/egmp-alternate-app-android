package com.bluewink.android.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Typeface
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
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Navigation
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
import com.bluewink.android.insights.AbrpRoutePlan
import com.bluewink.android.model.DarkModePreference
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import org.osmdroid.views.overlay.infowindow.InfoWindow
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Embedded interactive OpenStreetMap EV Route Map showing the full highway polyline,
 * Start pin, numbered DC Fast Charger stops, and Destination pin.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun RoutePlannerMapCard(
    plan: AbrpRoutePlan,
    darkMode: DarkModePreference,
    onOpenInGoogleMaps: () -> Unit,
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
    var fitTrigger by remember { mutableIntStateOf(0) }

    val mapView = remember(context) {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "${appContext.packageName}/1.0"
        val osmRoot = File(appContext.noBackupFilesDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = osmRoot
        cfg.osmdroidTileCache = File(osmRoot, "tiles").apply { mkdirs() }

        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 4.0
            maxZoomLevel = 18.0
            controller.setZoom(9.0)
            controller.setCenter(GeoPoint(plan.origin.latitude, plan.origin.longitude))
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
    }

    // Lifecycle resume/pause tied to lifecycleOwner (no manual duplicate onResume)
    DisposableEffect(lifecycleOwner, mapView) {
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
            mapView.onPause()
        }
    }

    // Separate detach effect keyed ONLY on mapView so lifecycleOwner churn never detaches an active MapView
    DisposableEffect(mapView) {
        onDispose {
            runCatching { InfoWindow.closeAllInfoWindowsOn(mapView) }
            mapView.overlays.toList().forEach { runCatching { it.onDetach(mapView) } }
            mapView.overlays.clear()
            mapView.onDetach()
        }
    }

    LaunchedEffect(isDark) {
        mapView.overlayManager.tilesOverlay.setColorFilter(
            if (isDark) TilesOverlay.INVERT_COLORS else null,
        )
        mapView.invalidate()
    }

    val routeBoundingBox = remember(plan) {
        val allPts = buildList {
            plan.routePolyline.forEach { add(GeoPoint(it.latitude, it.longitude)) }
            add(GeoPoint(plan.origin.latitude, plan.origin.longitude))
            add(GeoPoint(plan.destination.latitude, plan.destination.longitude))
            plan.stops.forEach { add(GeoPoint(it.latitude, it.longitude)) }
        }
        if (allPts.isEmpty()) {
            null
        } else {
            var north = -90.0
            var south = 90.0
            var east = -180.0
            var west = 180.0
            allPts.forEach { pt ->
                north = max(north, pt.latitude)
                south = min(south, pt.latitude)
                east = max(east, pt.longitude)
                west = min(west, pt.longitude)
            }
            val latPad = max((north - south) * 0.16, 0.03)
            val lonPad = max((east - west) * 0.16, 0.03)
            BoundingBox(
                (north + latPad).coerceAtMost(85.0),
                (east + lonPad).coerceAtMost(180.0),
                (south - latPad).coerceAtLeast(-85.0),
                (west - lonPad).coerceAtLeast(-180.0),
            )
        }
    }

    // Rebuild overlays ONLY when plan or theme primary color changes (NOT on Fit Route taps)
    LaunchedEffect(plan, primaryArgb) {
        runCatching { InfoWindow.closeAllInfoWindowsOn(mapView) }
        mapView.overlays.toList().forEach { runCatching { it.onDetach(mapView) } }
        mapView.overlays.clear()

        val geoPoints = plan.routePolyline.map { GeoPoint(it.latitude, it.longitude) }
        if (geoPoints.size >= 2) {
            val haloLine = Polyline(mapView).apply {
                setPoints(geoPoints)
                outlinePaint.color = AndroidColor.WHITE
                outlinePaint.strokeWidth = 14f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
            }
            val routeLine = Polyline(mapView).apply {
                setPoints(geoPoints)
                outlinePaint.color = primaryArgb
                outlinePaint.strokeWidth = 8.5f
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
            }
            mapView.overlays.add(haloLine)
            mapView.overlays.add(routeLine)
        }

        // Start marker (green)
        val startMarker = Marker(mapView).apply {
            position = GeoPoint(plan.origin.latitude, plan.origin.longitude)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "Start: ${plan.origin.displayName}"
            snippet = "Depart with ${plan.startSocPercent}% battery"
            icon = createRouteBadgeDrawable(appContext, "A", AndroidColor.parseColor("#00B87C"))
        }
        mapView.overlays.add(startMarker)

        // Numbered charging stop markers (amber badges)
        plan.stops.forEach { stop ->
            val stopMarker = Marker(mapView).apply {
                position = GeoPoint(stop.latitude, stop.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = "Stop ${stop.stopNumber}: ${stop.stationName}"
                snippet = "${stop.powerKw} kW • ${stop.arriveSocPercent}% → ${stop.departSocPercent}% (~${stop.chargeMinutes}m)"
                icon = createRouteBadgeDrawable(appContext, "${stop.stopNumber}", AndroidColor.parseColor("#FF8F00"))
            }
            mapView.overlays.add(stopMarker)
        }

        // Destination marker (primary accent)
        val destMarker = Marker(mapView).apply {
            position = GeoPoint(plan.destination.latitude, plan.destination.longitude)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "Destination: ${plan.destination.displayName}"
            snippet = "Arrive with ~${plan.arrivalSocPercent}% battery"
            icon = createRouteBadgeDrawable(appContext, "B", primaryArgb)
        }
        mapView.overlays.add(destMarker)
        mapView.invalidate()
    }

    // Fit camera safely AFTER first layout using DisposableEffect (never mutate mOnFirstLayoutListeners inside callback)
    DisposableEffect(mapView, routeBoundingBox, fitTrigger) {
        val box = routeBoundingBox
        if (box == null) {
            return@DisposableEffect onDispose {}
        }
        val density = appContext.resources.displayMetrics.density
        val padPx = (36 * density).toInt()
        val applyFit = {
            if (mapView.width > padPx * 2 && mapView.height > padPx * 2) {
                runCatching { mapView.zoomToBoundingBox(box, fitTrigger > 0, padPx) }
            }
        }
        var listener: MapView.OnFirstLayoutListener? = null
        if (mapView.isLayoutOccurred) {
            mapView.post { applyFit() }
        } else {
            listener = MapView.OnFirstLayoutListener { _, _, _, _, _ ->
                // Do NOT call removeOnFirstLayoutListener inside callback (osmdroid iterates LinkedList and clears automatically)
                mapView.post { applyFit() }
            }
            mapView.addOnFirstLayoutListener(listener)
        }
        onDispose {
            listener?.let { runCatching { mapView.removeOnFirstLayoutListener(it) } }
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 2.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { mapView },
                modifier = Modifier.fillMaxSize(),
            )

            // Fit Route button (top-right)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .clickable { fitTrigger++ },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 4.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.FitScreen,
                        contentDescription = "Fit full route",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Send full multi-stop route to Google Maps / Android Auto pill (bottom-right)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .clickable(onClick = onOpenInGoogleMaps),
                shape = RoundedCornerShape(100.dp),
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Navigation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Open in Maps",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}

private fun createRouteBadgeDrawable(context: Context, text: String, fillColor: Int): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val sizePx = (30 * density).toInt().coerceAtLeast(36)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val r = sizePx * 0.44f

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = sizePx * 0.44f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    canvas.drawCircle(cx, cy, r, borderPaint)
    canvas.drawCircle(cx, cy, r - 2.4f * density, fillPaint)
    val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(text, cx, textY, textPaint)
    return BitmapDrawable(context.resources, bitmap)
}
