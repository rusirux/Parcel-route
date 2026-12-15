package com.rusiru.parcelroute

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Parcel Route — native Android version of the web app.
 *
 * Single activity, programmatic UI, no AndroidX/Compose and no third-party
 * libraries: plain Kotlin + framework APIs only, for build reliability.
 * Stops live in SQLite on the phone, so adding/grouping/routing/pins all
 * work offline. Internet is used only to geocode a new address once
 * (coordinates are then cached) and for the Google Maps handoff.
 */
class MainActivity : Activity() {

    private companion object {
        const val REQ_LOCATION = 101
        const val REQ_CAMERA = 102
        const val BG = "#10151d"
        const val CARD = "#182130"
        const val CARD_BORDER = "#2b3648"
        const val BLUE = "#1f6feb"
        const val SECONDARY_BUTTON = "#24314a"
        const val TEXT = "#eef2f7"
        const val MUTED = "#9fb0c3"
        const val INPUT_BG = "#0c1119"
        const val ROUTE_CHUNK_SIZE = 10
    }

    private lateinit var db: DbHelper
    private lateinit var summaryView: TextView
    private lateinit var content: FrameLayout
    private val navButtons = mutableMapOf<String, Button>()

    private var stops: MutableList<Stop> = mutableListOf()
    private var currentTab = "add"
    private var draftAddress = ""
    private var pendingPhoto: Bitmap? = null
    private var mapView: MapView? = null
    private var locateHintView: TextView? = null

    private var myLat: Double? = null
    private var myLng: Double? = null

    /** Stop ids in nearest-neighbour order, once a route has been built. */
    private var routeIds: List<Long> = emptyList()

    /** Geocoding runs one address at a time on a background thread. */
    private val geocodeExecutor = Executors.newSingleThreadExecutor()
    private val geocodingIds = mutableSetOf<Long>()

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            myLat = location.latitude
            myLng = location.longitude
            mapView?.myLat = myLat
            mapView?.myLng = myLng
            locateHintView?.text =
                "Blue dot on — that is you. It follows you while the app is open. " +
                    "Tap any pin to see its address."
        }

        @Deprecated("Deprecated in Android, still required on older versions")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            // Nothing to do.
        }

        override fun onProviderEnabled(provider: String) {
            // Nothing to do.
        }

        override fun onProviderDisabled(provider: String) {
            locateHintView?.text =
                "Location provider is off. Turn on Location in phone Settings, " +
                    "then tap \"Show my blue dot\" again."
        }
    }

    // ------------------------------------------------------------------ setup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = DbHelper(this)
        reloadStops()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(BG))
        }

        val title = TextView(this).apply {
            text = "Parcel Route"
            textSize = 22f
            setTextColor(Color.parseColor(TEXT))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(16), dp(14), dp(16), 0)
        }
        root.addView(title)

        summaryView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor(MUTED))
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        root.addView(summaryView)

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val tabs = listOf(
            "add" to "Add",
            "parcels" to "Parcels",
            "map" to "Map",
            "route" to "Route"
        )
        for ((id, label) in tabs) {
            val button = Button(this).apply {
                text = label
                textSize = 15f
                isAllCaps = false
                setOnClickListener { showTab(id) }
            }
            navButtons[id] = button
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            params.setMargins(dp(4), 0, dp(4), 0)
            nav.addView(button, params)
        }
        root.addView(nav)

        content = FrameLayout(this)
        root.addView(
            content,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        setContentView(root)
        updateSummary()
        showTab("add")
    }

    override fun onResume() {
        super.onResume()
        if (hasLocationPermission()) startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        stopLocationUpdates()
    }

    override fun onDestroy() {
        geocodeExecutor.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------- small helpers

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun reloadStops() {
        stops = db.allStops()
    }

    private fun openStops(): List<Stop> = stops.filter { !it.done }

    private fun updateSummary() {
        val open = openStops()
        val roads = open.map { it.road }.toSet().size
        val parcels = open.sumOf { it.count }
        summaryView.text = if (open.isEmpty()) {
            "No parcels yet"
        } else {
            "${open.size} stop(s) · $roads road(s) · $parcels parcel(s)"
        }
    }

    private fun roundedBackground(colorHex: String, borderHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor(colorHex))
            if (borderHex != null) setStroke(dp(1), Color.parseColor(borderHex))
        }
    }

    private fun makeButton(label: String, primary: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBackground(if (primary) BLUE else SECONDARY_BUTTON)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { onClick() }
        }
    }

    private fun makeSmallButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBackground(SECONDARY_BUTTON)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun makeLabel(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.parseColor("#c7d3e4"))
            setPadding(0, dp(12), 0, dp(6))
        }
    }

    private fun makeHint(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(Color.parseColor(MUTED))
            setPadding(0, dp(6), 0, dp(6))
        }
    }

    private fun matchWrap(topMarginDp: Int = 0): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dp(topMarginDp)
        return params
    }

    private fun scrollable(inner: LinearLayout): ScrollView {
        return ScrollView(this).apply {
            addView(
                inner,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun tabContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
    }

    // ------------------------------------------------------------------- tabs

    private fun showTab(tab: String) {
        currentTab = tab
        for ((id, button) in navButtons) {
            val active = id == tab
            button.background = roundedBackground(
                if (active) BLUE else CARD,
                if (active) BLUE else CARD_BORDER
            )
            button.setTextColor(Color.parseColor(TEXT))
        }
        refreshContent()
    }

    private fun refreshContent() {
        mapView = null
        locateHintView = null
        content.removeAllViews()
        val view: View = when (currentTab) {
            "parcels" -> buildParcelsTab()
            "map" -> buildMapTab()
            "route" -> buildRouteTab()
            else -> buildAddTab()
        }
        content.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        updateSummary()
    }

    // ---------------------------------------------------------------- add tab

    private fun buildAddTab(): View {
        val container = tabContainer()

        container.addView(makeLabel("Delivery address"))
        val addressInput = EditText(this).apply {
            hint = "e.g. 52 Connaught Street, Blockhouse Bay, Auckland"
            setHintTextColor(Color.parseColor(MUTED))
            setTextColor(Color.WHITE)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            background = roundedBackground(INPUT_BG, CARD_BORDER)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setText(draftAddress)
            setSelection(text.length)
        }
        container.addView(addressInput, matchWrap())

        val roadHint = makeHint("")
        container.addView(roadHint, matchWrap())
        fun updateRoadHint() {
            val value = draftAddress.trim()
            if (value.isEmpty()) {
                roadHint.text = ""
                return
            }
            val road = AddressParser.parse(value).road
            val already = openStops()
                .filter { it.road == road }
                .sumOf { it.count }
            roadHint.text = if (already > 0) {
                "Road category: $road — $already parcel(s) already on this road"
            } else {
                "Road category: $road — first parcel on this road"
            }
        }
        addressInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                draftAddress = s?.toString() ?: ""
                updateRoadHint()
            }
        })
        updateRoadHint()

        container.addView(makeLabel("Parcel photo (optional)"))
        val photo = pendingPhoto
        if (photo != null) {
            val preview = ImageView(this).apply {
                setImageBitmap(photo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = roundedBackground(CARD, CARD_BORDER)
            }
            container.addView(
                preview,
                LinearLayout.LayoutParams(dp(140), dp(140))
            )
            container.addView(makeHint("Photo attached — it will be saved with this parcel."))
        }
        container.addView(
            makeButton(if (photo == null) "Take parcel photo" else "Retake parcel photo", false) {
                takePhoto()
            },
            matchWrap(6)
        )

        container.addView(
            makeButton("Save parcel", true) { saveParcel(showMapAfter = false) },
            matchWrap(14)
        )
        container.addView(
            makeButton("Save + show pin on map", false) { saveParcel(showMapAfter = true) },
            matchWrap(10)
        )
        container.addView(
            makeHint(
                "Saved on this phone and grouped by road name. " +
                    "Works offline; internet is only needed once per address to place its pin."
            ),
            matchWrap(10)
        )

        return scrollable(container)
    }

    private fun takePhoto() {
        try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_CAMERA)
        } catch (e: ActivityNotFoundException) {
            toast("No camera app found on this phone.")
        }
    }

    @Deprecated("Deprecated in Android, still works for the camera thumbnail")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAMERA && resultCode == RESULT_OK) {
            @Suppress("DEPRECATION")
            val bitmap = data?.extras?.get("data") as? Bitmap
            if (bitmap != null) {
                pendingPhoto = bitmap
                if (currentTab == "add") refreshContent()
            } else {
                toast("Photo did not come back from the camera — try again.")
            }
        }
    }

    /** Writes the camera thumbnail into internal storage; returns its path. */
    private fun savePhotoBitmap(bitmap: Bitmap): String? {
        return try {
            val dir = File(filesDir, "photos")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "parcel_${System.currentTimeMillis()}.jpg")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    private fun saveParcel(showMapAfter: Boolean) {
        val address = draftAddress.trim()
        if (address.isEmpty()) {
            toast("Enter an address first")
            return
        }
        val parsed = AddressParser.parse(address)
        val photoPath = pendingPhoto?.let { savePhotoBitmap(it) }

        // Same address again -> same stop, one more parcel (web version behaviour).
        val key = AddressParser.normalize(address)
        val existing = openStops().firstOrNull {
            AddressParser.normalize(it.address) == key
        }
        val savedId: Long
        if (existing != null) {
            db.addParcelToStop(existing, photoPath)
            savedId = existing.id
        } else {
            savedId = db.insertStop(address, parsed.road, parsed.house, photoPath)
        }
        reloadStops()
        val saved = stops.firstOrNull { it.id == savedId }

        draftAddress = ""
        pendingPhoto = null
        updateSummary()
        if (saved != null && saved.count > 1) {
            toast("Saved under ${saved.road} — ${saved.count} parcels at this address")
        } else {
            toast("Saved under ${parsed.road}")
        }

        if (saved != null && !saved.hasPin) geocodeStop(saved)

        if (showMapAfter) showTab("map") else refreshContent()
    }

    // ------------------------------------------------------------ parcels tab

    private fun buildParcelsTab(): View {
        val container = tabContainer()

        if (stops.isEmpty()) {
            container.addView(makeHint("No parcels yet. Add one on the Add tab."))
            return scrollable(container)
        }

        if (stops.any { it.done }) {
            container.addView(
                makeButton("Clear delivered stops", false) {
                    for (stop in stops.filter { it.done }) deletePhotoFiles(stop)
                    db.deleteDelivered()
                    routeIds = routeIds.filter { id -> stops.any { it.id == id && !it.done } }
                    reloadStops()
                    refreshContent()
                },
                matchWrap(4)
            )
        }

        val byRoad = stops.groupBy { it.road }
        for (road in byRoad.keys.sorted()) {
            val roadStops = (byRoad[road] ?: emptyList())
                .sortedWith(compareBy<Stop> { it.houseNumber }.thenBy { it.address })
            val parcelCount = roadStops.filter { !it.done }.sumOf { it.count }
            val header = TextView(this).apply {
                text = "$road ($parcelCount parcel${if (parcelCount == 1) "" else "s"})"
                textSize = 16f
                setTextColor(Color.parseColor(TEXT))
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(16), 0, dp(6))
            }
            container.addView(header, matchWrap())
            for (stop in roadStops) {
                container.addView(makeStopRow(stop), matchWrap(8))
            }
        }

        return scrollable(container)
    }

    private fun makeStopRow(stop: Stop): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(CARD, CARD_BORDER)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            alpha = if (stop.done) 0.45f else 1f
            setOnClickListener { showStopDialog(stop) }
        }

        val firstPhoto = stop.photoPaths.firstOrNull()
        if (firstPhoto != null) {
            val bitmap = BitmapFactory.decodeFile(firstPhoto)
            if (bitmap != null) {
                val thumb = ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                val params = LinearLayout.LayoutParams(dp(52), dp(52))
                params.rightMargin = dp(10)
                row.addView(thumb, params)
            }
        }

        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val addressView = TextView(this).apply {
            text = if (stop.count > 1) "${stop.address} ×${stop.count}" else stop.address
            textSize = 15f
            setTextColor(Color.parseColor(TEXT))
        }
        details.addView(addressView)
        val statusView = TextView(this).apply {
            text = when {
                stop.done -> "Delivered"
                stop.hasPin -> "Pin on map"
                else -> "No pin yet — needs internet once"
            }
            textSize = 12f
            setTextColor(Color.parseColor(MUTED))
        }
        details.addView(statusView)
        row.addView(
            details,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        val deliveredButton = makeSmallButton(if (stop.done) "Undo" else "Delivered") {
            db.setDone(stop.id, !stop.done)
            reloadStops()
            refreshContent()
        }
        val deliveredParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        deliveredParams.leftMargin = dp(8)
        row.addView(deliveredButton, deliveredParams)

        val deleteButton = makeSmallButton("Delete") { confirmDelete(stop) }
        val deleteParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        deleteParams.leftMargin = dp(6)
        row.addView(deleteButton, deleteParams)

        return row
    }

    private fun deletePhotoFiles(stop: Stop) {
        for (path in stop.photoPaths) {
            try {
                File(path).delete()
            } catch (e: Exception) {
                // A leftover photo file is harmless.
            }
        }
    }

    private fun confirmDelete(stop: Stop) {
        AlertDialog.Builder(this)
            .setTitle("Delete this stop?")
            .setMessage("${stop.address}\n${stop.count} parcel(s) on ${stop.road}")
            .setPositiveButton("Delete") { _, _ ->
                deletePhotoFiles(stop)
                db.deleteStop(stop.id)
                routeIds = routeIds.filter { it != stop.id }
                reloadStops()
                refreshContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Tap a stop or a map pin: address, photo, Navigate / Delivered. */
    private fun showStopDialog(stop: Stop) {
        val fresh = stops.firstOrNull { it.id == stop.id } ?: stop
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val info = TextView(this).apply {
            text = buildString {
                append(fresh.address)
                append("\n${fresh.count} parcel(s) · ${fresh.road}")
                if (!fresh.hasPin && !fresh.done) {
                    append("\nNo pin yet — tap Retry pin when you have internet.")
                }
                if (fresh.done) append("\nDelivered")
            }
            textSize = 15f
        }
        body.addView(info)
        for (path in fresh.photoPaths.take(3)) {
            val bitmap = BitmapFactory.decodeFile(path)
            if (bitmap != null) {
                val image = ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    adjustViewBounds = true
                }
                val params = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(220)
                )
                params.topMargin = dp(10)
                body.addView(image, params)
            }
        }
        if (fresh.photoPaths.size > 3) {
            body.addView(makeHint("…and ${fresh.photoPaths.size - 3} more photo(s)"))
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("Stop")
            .setView(scrollable(body))
            .setPositiveButton("Navigate") { _, _ -> navigateTo(fresh) }
            .setNegativeButton("Close", null)
        if (!fresh.hasPin && !fresh.done) {
            builder.setNeutralButton("Retry pin") { _, _ ->
                geocodeStop(fresh)
                toast("Looking up the address — needs internet")
            }
        } else {
            builder.setNeutralButton(if (fresh.done) "Undo delivered" else "Delivered") { _, _ ->
                db.setDone(fresh.id, !fresh.done)
                reloadStops()
                refreshContent()
            }
        }
        builder.show()
    }

    private fun navigateTo(stop: Stop) {
        val destination = if (stop.hasPin) {
            "${stop.lat},${stop.lng}"
        } else {
            stop.address
        }
        val uri = Uri.Builder()
            .scheme("https")
            .authority("www.google.com")
            .appendPath("maps")
            .appendPath("dir")
            .appendPath("")
            .appendQueryParameter("api", "1")
            .appendQueryParameter("destination", destination)
            .build()
        openMaps(uri)
    }

    private fun openMaps(uri: Uri) {
        val mapsIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
        }
        try {
            startActivity(mapsIntent)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e2: ActivityNotFoundException) {
                toast("No maps app or browser found to open directions.")
            }
        }
    }

    // ---------------------------------------------------------------- map tab

    /** Pins in route order once a route is built, otherwise in add order. */
    private fun orderedPins(): List<Stop> {
        val pinned = openStops().filter { it.hasPin }
        if (routeIds.isEmpty()) return pinned
        val byId = pinned.associateBy { it.id }
        val inRouteOrder = routeIds.mapNotNull { byId[it] }
        val rest = pinned.filter { it.id !in routeIds }
        return inRouteOrder + rest
    }

    private fun buildMapTab(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        val map = MapView(this)
        map.pins = orderedPins()
        map.myLat = myLat
        map.myLng = myLng
        map.onPinTap = { stop -> showStopDialog(stop) }
        map.background = roundedBackground(INPUT_BG, CARD_BORDER)
        mapView = map
        container.addView(
            map,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        container.addView(
            makeButton("Show my blue dot", true) { onLocateClicked() },
            matchWrap(12)
        )

        val hint = makeHint(
            if (myLat != null) {
                "Blue dot on — that is you. Tap any numbered pin to see its address."
            } else {
                "Tap the button and allow location to see yourself on the map. " +
                    "Tap any numbered pin to see its address."
            }
        )
        locateHintView = hint
        container.addView(hint, matchWrap())

        val unpinned = openStops().filter { !it.hasPin }
        if (unpinned.isNotEmpty()) {
            val shown = unpinned.take(8).joinToString("\n") { "• ${it.address}" }
            val more = if (unpinned.size > 8) {
                "\n…and ${unpinned.size - 8} more (see Parcels tab)"
            } else {
                ""
            }
            val noPinView = TextView(this).apply {
                text = "No pin yet (${unpinned.size}):\n$shown$more"
                textSize = 13f
                setTextColor(Color.parseColor("#e8b34b"))
                setPadding(0, dp(6), 0, dp(6))
            }
            container.addView(noPinView, matchWrap())
            container.addView(
                makeButton("Retry pin lookup (needs internet)", false) {
                    retryGeocodeAll()
                },
                matchWrap(4)
            )
        }

        container.addView(
            makeHint(
                "Pins are plotted from coordinates saved on the phone, so this map " +
                    "works offline. For street-by-street driving, use Navigate or the Route tab."
            ),
            matchWrap(6)
        )

        return container
    }

    // -------------------------------------------------------------- route tab

    private fun buildRouteTab(): View {
        val container = tabContainer()

        container.addView(
            makeHint(
                "Orders your stops nearest-first from your blue dot " +
                    "(or from the first stop if location is off), then opens " +
                    "the run in Google Maps."
            )
        )
        container.addView(
            makeButton("Build route (nearest first)", true) { buildRoute() },
            matchWrap(10)
        )

        val unpinned = openStops().filter { !it.hasPin }
        if (unpinned.isNotEmpty()) {
            val warning = TextView(this).apply {
                text = "${unpinned.size} stop(s) have no pin yet and cannot be routed. " +
                    "They are still listed on the Parcels tab."
                textSize = 13f
                setTextColor(Color.parseColor("#e8b34b"))
                setPadding(0, dp(8), 0, dp(4))
            }
            container.addView(warning, matchWrap())
            container.addView(
                makeButton("Retry pin lookup (needs internet)", false) {
                    retryGeocodeAll()
                },
                matchWrap(6)
            )
        }

        val routeStops = routeIds.mapNotNull { id ->
            stops.firstOrNull { it.id == id && !it.done && it.hasPin }
        }
        if (routeStops.isEmpty()) {
            container.addView(
                makeHint("No route built yet. Add parcels, then tap Build route."),
                matchWrap(10)
            )
            return scrollable(container)
        }

        routeStops.forEachIndexed { index, stop ->
            container.addView(makeRouteRow(index + 1, stop), matchWrap(8))
        }

        // Google Maps directions links only carry so many stops, so a big
        // run is opened in chunks of ROUTE_CHUNK_SIZE stops at a time.
        val chunks = routeStops.chunked(ROUTE_CHUNK_SIZE)
        chunks.forEachIndexed { chunkIndex, chunk ->
            val firstNumber = chunkIndex * ROUTE_CHUNK_SIZE + 1
            val lastNumber = firstNumber + chunk.size - 1
            val label = if (chunks.size == 1) {
                "Open in Google Maps"
            } else {
                "Open stops $firstNumber–$lastNumber in Google Maps"
            }
            container.addView(
                makeButton(label, chunkIndex == 0) {
                    openRouteChunk(routeStops, chunkIndex)
                },
                matchWrap(12)
            )
        }
        if (chunks.size > 1) {
            container.addView(
                makeHint(
                    "Big run: Google Maps takes ${ROUTE_CHUNK_SIZE} stops per link, " +
                        "so open each chunk as you finish the one before."
                ),
                matchWrap(8)
            )
        }

        return scrollable(container)
    }

    private fun makeRouteRow(number: Int, stop: Stop): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBackground(CARD, CARD_BORDER)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { showStopDialog(stop) }
        }
        val badge = TextView(this).apply {
            text = number.toString()
            textSize = if (number >= 100) 12f else 15f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(BLUE))
                setStroke(dp(2), Color.WHITE)
            }
        }
        val badgeParams = LinearLayout.LayoutParams(dp(36), dp(36))
        badgeParams.rightMargin = dp(10)
        row.addView(badge, badgeParams)

        val addressView = TextView(this).apply {
            text = if (stop.count > 1) {
                "${stop.address} ×${stop.count}"
            } else {
                stop.address
            }
            textSize = 15f
            setTextColor(Color.parseColor(TEXT))
        }
        row.addView(
            addressView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        return row
    }

    /** Nearest-neighbour ordering, same as the web version. */
    private fun buildRoute() {
        val pinned = openStops().filter { it.hasPin }
        if (pinned.isEmpty()) {
            toast(
                "No stops with pins yet — add addresses first " +
                    "(internet needed once to place each pin)."
            )
            return
        }
        val remaining = pinned.toMutableList()
        val ordered = mutableListOf<Stop>()
        var fromLat: Double
        var fromLng: Double
        val startLat = myLat
        val startLng = myLng
        if (startLat != null && startLng != null) {
            fromLat = startLat
            fromLng = startLng
        } else {
            val first = remaining.removeAt(0)
            ordered.add(first)
            fromLat = first.lat ?: 0.0
            fromLng = first.lng ?: 0.0
        }
        while (remaining.isNotEmpty()) {
            var nearestIndex = 0
            var nearestDistance = Double.MAX_VALUE
            for (i in remaining.indices) {
                val candidate = remaining[i]
                val distance = distanceKm(
                    fromLat, fromLng,
                    candidate.lat ?: 0.0, candidate.lng ?: 0.0
                )
                if (distance < nearestDistance) {
                    nearestDistance = distance
                    nearestIndex = i
                }
            }
            val next = remaining.removeAt(nearestIndex)
            ordered.add(next)
            fromLat = next.lat ?: fromLat
            fromLng = next.lng ?: fromLng
        }
        routeIds = ordered.map { it.id }
        refreshContent()
        toast("Route built: ${ordered.size} stop(s), nearest first")
    }

    private fun openRouteChunk(routeStops: List<Stop>, chunkIndex: Int) {
        val chunk = routeStops.chunked(ROUTE_CHUNK_SIZE).getOrNull(chunkIndex) ?: return
        val points = mutableListOf<String>()
        // Start each chunk where the previous one ended (or at the blue dot).
        val previous = if (chunkIndex > 0) {
            routeStops.getOrNull(chunkIndex * ROUTE_CHUNK_SIZE - 1)
        } else {
            null
        }
        when {
            previous != null -> points.add("${previous.lat},${previous.lng}")
            myLat != null && myLng != null -> points.add("$myLat,$myLng")
        }
        for (stop in chunk) {
            points.add("${stop.lat},${stop.lng}")
        }
        val uri = Uri.parse(
            "https://www.google.com/maps/dir/" + points.joinToString("/")
        )
        openMaps(uri)
    }

    private fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2 * earthRadiusKm * asin(sqrt(a))
    }

    // --------------------------------------------------------------- geocoding

    /**
     * Looks up an address with the phone's built-in geocoder (needs
     * internet) and caches the coordinates in SQLite. Fails quietly when
     * offline — the stop stays in "No pin yet" and can be retried later.
     */
    private fun geocodeStop(stop: Stop) {
        synchronized(geocodingIds) {
            if (stop.id in geocodingIds) return
            geocodingIds.add(stop.id)
        }
        geocodeExecutor.execute {
            var foundLat: Double? = null
            var foundLng: Double? = null
            try {
                if (Geocoder.isPresent()) {
                    @Suppress("DEPRECATION")
                    val results = Geocoder(this, Locale.forLanguageTag("en-NZ"))
                        .getFromLocationName(stop.address + ", New Zealand", 1)
                    val first = results?.firstOrNull()
                    if (first != null) {
                        foundLat = first.latitude
                        foundLng = first.longitude
                    }
                }
            } catch (e: Exception) {
                // Offline or no geocoder service: leave the stop unpinned.
                foundLat = null
                foundLng = null
            }
            synchronized(geocodingIds) { geocodingIds.remove(stop.id) }
            val lat = foundLat
            val lng = foundLng
            if (lat != null && lng != null) {
                db.setCoordinates(stop.id, lat, lng)
                runOnUiThread {
                    reloadStops()
                    // Do not rebuild the Add tab under the user's fingers.
                    if (currentTab != "add") refreshContent() else updateSummary()
                }
            }
        }
    }

    private fun retryGeocodeAll() {
        val unpinned = openStops().filter { !it.hasPin }
        if (unpinned.isEmpty()) {
            toast("Every stop already has a pin.")
            return
        }
        toast("Looking up ${unpinned.size} address(es) — needs internet")
        for (stop in unpinned) geocodeStop(stop)
    }

    // ---------------------------------------------------------------- location

    private fun hasLocationPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun onLocateClicked() {
        if (hasLocationPermission()) {
            locateHintView?.text = "Finding you…"
            startLocationUpdates()
        } else {
            locateHintView?.text = "Finding you… tap Allow if asked."
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQ_LOCATION
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) {
            if (hasLocationPermission()) {
                locateHintView?.text = "Finding you…"
                startLocationUpdates()
            } else {
                locateHintView?.text =
                    "Location is blocked. On Android: Settings → Apps → Parcel Route " +
                        "→ Permissions → Location → Allow, then tap the button again."
            }
        }
    }

    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        )
        var newest: Location? = null
        for (provider in providers) {
            try {
                if (!manager.isProviderEnabled(provider)) continue
                val last = manager.getLastKnownLocation(provider)
                if (last != null && (newest == null || last.time > newest.time)) {
                    newest = last
                }
                manager.requestLocationUpdates(
                    provider, 3000L, 5f, locationListener, Looper.getMainLooper()
                )
            } catch (e: SecurityException) {
                // Permission was revoked between check and request.
            } catch (e: IllegalArgumentException) {
                // Provider does not exist on this device.
            }
        }
        val lastKnown = newest
        if (lastKnown != null && myLat == null) {
            locationListener.onLocationChanged(lastKnown)
        }
    }

    private fun stopLocationUpdates() {
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return
        try {
            manager.removeUpdates(locationListener)
        } catch (e: Exception) {
            // Nothing was registered; safe to ignore.
        }
    }
}
