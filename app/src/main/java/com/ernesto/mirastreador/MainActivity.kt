package com.ernesto.mirastreador

import android.Manifest
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Point
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.infowindow.InfoWindow
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.roundToInt

class MainActivity : SecureActivity(), MapEventsReceiver {

    private lateinit var map: MapView
    private lateinit var tvName: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLabel: TextView
    private lateinit var tvCoords: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var chipFence: TextView
    private lateinit var chipAuto: TextView
    private lateinit var chipDistance: TextView
    private lateinit var chipWait: TextView
    private lateinit var chipVigil: TextView
    private lateinit var chipBalance: TextView
    private lateinit var chipLive: TextView
    private lateinit var ivVehicle: ImageView
    private var offlineApplied = false

    private var meOverlay: MyLocationNewOverlay? = null
    private var vehicleMarker: Marker? = null
    private val dynamic = mutableListOf<Overlay>()
    private var mapSignature = ""
    private var vehicleAnimator: ValueAnimator? = null
    private var vehicleTarget: GeoPoint? = null

    private lateinit var cardRoute: View
    private lateinit var tvRouteSummary: TextView
    private lateinit var tvRouteDetail: TextView
    private lateinit var cardEmpty: View
    private lateinit var sheetDetails: View
    private lateinit var ivSheetChevron: ImageView
    private var sheetExpanded = true

    private val routeOverlays = mutableListOf<Overlay>()
    private var routeTrackerId: String? = null
    private var routeLoading = false
    private var pendingRoute = false
    private var smsRequestFromMenu = false

    private val es = Locale("es")
    private val fmtFull = SimpleDateFormat("dd/MM/yyyy HH:mm", es)
    private val fmtShort = SimpleDateFormat("dd/MM HH:mm", es)
    private val fmtHour = SimpleDateFormat("HH:mm", es)

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refreshText()
            handler.postDelayed(this, 5_000)
        }
    }

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // Las actualizaciones automáticas no roban el zoom/pan del usuario.
            refreshMap(center = false)
            refreshText()
        }
    }

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            val smsAsked = res.keys.any {
                it == Manifest.permission.SEND_SMS || it == Manifest.permission.RECEIVE_SMS
            }
            val smsDenied = smsAsked && res.values.any { !it }
            if (smsDenied) {
                if (smsRequestFromMenu || !TrackerStore.webOn(this)) {
                    // Android ya no muestra el diálogo tras varias negativas o en
                    // APK instalados fuera de Play: se explica cómo activarlo.
                    SmsPermission.help(this)
                } else {
                    toast("Seguimiento web activo: funciona sin SMS. Los comandos por SMS quedan desactivados.")
                }
            }
            smsRequestFromMenu = false
            if (hasLocation()) {
                setupMyLocation()
                if (pendingRoute) {
                    pendingRoute = false
                    openDirections()
                }
            } else {
                pendingRoute = false
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        setContentView(R.layout.activity_main)

        map = findViewById(R.id.map)
        tvName = findViewById(R.id.tvName)
        tvStatus = findViewById(R.id.tvStatus)
        tvLabel = findViewById(R.id.tvLabel)
        tvCoords = findViewById(R.id.tvCoords)
        tvSpeed = findViewById(R.id.tvSpeed)
        chipFence = findViewById(R.id.chipFence)
        chipAuto = findViewById(R.id.chipAuto)
        chipDistance = findViewById(R.id.chipDistance)
        chipWait = findViewById(R.id.chipWait)
        chipVigil = findViewById(R.id.chipVigil)
        chipBalance = findViewById(R.id.chipBalance)
        chipLive = findViewById(R.id.chipLive)
        ivVehicle = findViewById(R.id.ivVehicle)
        cardRoute = findViewById(R.id.cardRoute)
        tvRouteSummary = findViewById(R.id.tvRouteSummary)
        tvRouteDetail = findViewById(R.id.tvRouteDetail)
        cardEmpty = findViewById(R.id.cardEmpty)
        sheetDetails = findViewById(R.id.sheetDetails)
        ivSheetChevron = findViewById(R.id.ivSheetChevron)
        ivSheetChevron.rotation = 180f
        findViewById<View>(R.id.btnRouteClose).setOnClickListener { clearRoute() }
        findViewById<View>(R.id.btnEmptyLocate).setOnClickListener { requestLocation() }
        findViewById<View>(R.id.sheetHeader).setOnClickListener { toggleSheet() }

        offlineApplied = MapSetup.apply(this, map)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.controller.setZoom(15.0)
        map.controller.setCenter(GeoPoint(22.4067, -79.9531)) // Santa Clara, si aún no hay datos
        map.overlays.add(MapEventsOverlay(this))

        findViewById<MaterialButton>(R.id.btnLocate).setOnClickListener { requestLocation() }
        findViewById<View>(R.id.tileCommands).setOnClickListener {
            startActivity(Intent(this, CommandsActivity::class.java))
        }
        findViewById<View>(R.id.tileHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<View>(R.id.tileFence).setOnClickListener { showFenceMenu() }
        findViewById<View>(R.id.tileRoute).setOnClickListener { openDirections() }
        findViewById<ImageButton>(R.id.btnStatus).setOnClickListener { showStatus() }
        findViewById<ImageButton>(R.id.fabVehicle).setOnClickListener { centerVehicle() }
        findViewById<ImageButton>(R.id.fabMe).setOnClickListener { centerMe() }
        val btnMenu = findViewById<ImageButton>(R.id.btnMenu)
        btnMenu.setOnClickListener { showMenu(btnMenu) }
        findViewById<View>(R.id.nameArea).setOnClickListener { showTrackerPicker() }
        chipVigil.setOnClickListener { confirmStopVigil() }
        applyVehicleIcon()

        AutoTrackWorker.migrateLegacy(this)
        WebTrackWorker.scheduleAll(this)
        // Si el usuario dejó el modo en vivo activo, lo restauramos al abrir la app.
        if (TrackerStore.webLiveOn(this) && Alerts.allowed(this)) {
            try { LiveTrackService.start(this) } catch (_: Exception) {}
        }
        handleTrackerIntent(intent)

        requestNeededPermissions()
        if (hasLocation()) setupMyLocation()
        if (TrackerStore.phone(this).isBlank()) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        refreshMap(center = true)
        refreshText()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTrackerIntent(intent)
        refreshMap(center = true)
        refreshText()
    }

    /** Al tocar una notificación, se muestra el rastreador que la generó. */
    private fun handleTrackerIntent(i: Intent?) {
        val id = i?.getStringExtra(Alerts.EXTRA_TRACKER) ?: return
        TrackerStore.setCurrent(this, id)
        if (::ivVehicle.isInitialized) applyVehicleIcon()
    }

    override fun onResume() {
        super.onResume()
        if (MapSetup.wantsOffline(this) != offlineApplied) { recreate(); return }
        map.onResume()
        meOverlay?.enableMyLocation()
        ContextCompat.registerReceiver(
            this, updateReceiver, IntentFilter(TrackerStore.ACTION_UPDATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshMap(center = false)
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        vehicleAnimator?.cancel()
        vehicleTarget?.let { vehicleMarker?.position = it }
        chipLive.clearAnimation()
        meOverlay?.disableMyLocation()
        handler.removeCallbacks(ticker)
        try { unregisterReceiver(updateReceiver) } catch (_: Exception) {}
    }

    // ---------- Menú ----------

    /** Pliega o despliega el panel inferior para dejar más mapa a la vista. */
    private fun toggleSheet() {
        sheetExpanded = !sheetExpanded
        sheetDetails.animate().cancel()
        if (sheetExpanded) {
            sheetDetails.visibility = View.VISIBLE
            sheetDetails.alpha = 0f
            sheetDetails.animate().alpha(1f).setDuration(170).start()
        } else {
            sheetDetails.animate().alpha(0f).setDuration(120).withEndAction {
                sheetDetails.visibility = View.GONE
                sheetDetails.alpha = 1f
            }.start()
        }
        ivSheetChevron.animate()
            .rotation(if (sheetExpanded) 180f else 0f)
            .setDuration(170)
            .start()
    }

    private fun showMenu(anchor: View) {
        val pm = PopupMenu(this, anchor)
        pm.menuInflater.inflate(R.menu.main, pm.menu)
        pm.menu.findItem(R.id.menu_live)?.title =
            if (TrackerStore.webLiveOn(this)) "Detener seguimiento en vivo" else "Seguir en vivo (web)"
        pm.menu.findItem(R.id.menu_sms)?.title =
            if (hasSms()) "Comandos SMS activos" else "Activar comandos SMS"
        pm.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_live -> toggleLive()
                R.id.menu_icon -> chooseVehicleIcon()
                R.id.menu_raw -> showRawPanel()
                R.id.menu_sms -> {
                    if (hasSms()) {
                        toast("Los comandos por SMS ya están activos")
                    } else {
                        smsRequestFromMenu = true
                        askPermissions.launch(
                            arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
                        )
                    }
                }
                R.id.menu_fence -> showFenceMenu()
                R.id.menu_settings -> startActivity(Intent(this, SettingsActivity::class.java))
                R.id.menu_last_reply -> showLastReply()
                R.id.menu_alarms -> showAlarmLog()
                R.id.menu_device -> showDeviceInfo()
            }
            true
        }
        pm.show()
    }

    private fun smallVehicleIcon(icon: String) = when (icon) {
        "moto" -> R.drawable.ic_moto_outline
        "bike" -> R.drawable.ic_bike_outline
        else -> R.drawable.ic_car_outline
    }

    private fun pinVehicleIcon(icon: String) = when (icon) {
        "moto" -> R.drawable.pin_moto
        "bike" -> R.drawable.pin_bike
        else -> R.drawable.pin_vehicle
    }

    private fun applyVehicleIcon() {
        val icon = smallVehicleIcon(TrackerStore.vehicleIcon(this, TrackerStore.currentId(this)))
        ivVehicle.setImageResource(icon)
        findViewById<ImageButton>(R.id.fabVehicle).setImageResource(icon)
    }

    private fun chooseVehicleIcon() {
        val id = TrackerStore.currentId(this)
        val labels = arrayOf("Coche", "Motocicleta", "Bicicleta")
        val values = arrayOf("car", "moto", "bike")
        val current = values.indexOf(TrackerStore.vehicleIcon(this, id)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Icono del vehículo")
            .setSingleChoiceItems(labels, current) { d, which ->
                TrackerStore.setVehicleIcon(this, values[which], id)
                applyVehicleIcon()
                refreshMap(center = false)
                d.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showRawPanel() {
        val raw = TrackerStore.webRaw(this, TrackerStore.currentId(this))
        val tv = TextView(this).apply {
            text = if (raw.isNullOrBlank())
                "Todavía no hay respuesta del panel. Activa el seguimiento web y espera un sondeo."
            else raw
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(24, 12, 24, 12)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle("Última respuesta del panel")
            .setView(scroll)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    /** Activa o detiene el sondeo del panel con la pantalla apagada. Sin SMS. */
    private fun toggleLive() {
        val id = TrackerStore.currentId(this)
        if (TrackerStore.webLiveOn(this, id)) {
            TrackerStore.setWebLive(this, false, id)
            LiveTrackService.stop(this)
            WebTrackWorker.scheduleAll(this)
            toast("Seguimiento en vivo detenido")
        } else {
            if (!TrackerStore.webOn(this, id) || TrackerStore.webUserId(this, id).isBlank()) {
                toast("Configura primero el seguimiento web en Ajustes y pulsa «Probar conexión»")
                startActivity(Intent(this, SettingsActivity::class.java))
                return
            }
            if (!Alerts.allowed(this)) {
                toast("Permite las notificaciones para mantener el seguimiento en vivo")
                askPermissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                return
            }
            TrackerStore.setWebLive(this, true, id)
            WebTrackWorker.scheduleAll(this) // el vivo sustituye al sondeo de 15 min
            try {
                LiveTrackService.start(this)
                toast("En vivo: consultando el panel cada ${LiveTrackService.INTERVAL_MS / 1000} s")
            } catch (e: Exception) {
                TrackerStore.setWebLive(this, false, id)
                WebTrackWorker.scheduleAll(this)
                toast("Android no permitió iniciar el servicio: ${e.message}")
            }
        }
        refreshText()
    }

    /** El icono ⓘ abre el globo encima del vehículo; si no hay posición, abre el diálogo. */
    private fun showStatus() {
        val marker = vehicleMarker
        if (marker != null) {
            map.controller.animateTo(marker.position)
            marker.showInfoWindow()
        } else {
            showStatusDialog()
        }
    }

    /** Rellena el globo o el diálogo con los datos que realmente envió el dispositivo. */
    @Suppress("DEPRECATION")
    private fun bindStatus(view: View, id: String) {
        val ctx = this
        val st = TrackerStore.status(this, id)
        val last = TrackerStore.history(this, id).lastOrNull()
        fun field(rid: Int): TextView = view.findViewById(rid)

        field(R.id.tvStateBattery).text = st?.battery ?: "Sin dato"
        field(R.id.tvStateSignal).text = st?.signal ?: "Sin dato"
        field(R.id.tvStateAcc).text = st?.acc ?: "Sin dato"
        field(R.id.tvStateVoltage).text = st?.voltage ?: "Sin dato"
        field(R.id.tvStateMileage).text = st?.mileage ?: "Sin dato"
        field(R.id.tvStateAccuracy).text = st?.accuracy ?: "Sin dato"
        field(R.id.tvStatePositioning).text = st?.positioning?.let { "Modo: $it" } ?: ""
        field(R.id.tvStateAddress).text = st?.address ?: "Sin dato"
        field(R.id.tvStateMeta).text = when {
            st == null && last == null ->
                "Todavía no hay datos. Pide la ubicación o espera al sondeo del panel."
            st == null ->
                "El panel no envió estos campos. Usa «Ver datos del panel» en el menú."
            else -> "Fuente: ${st.source} · ${fmtFull.format(Date(st.at))}"
        }

        // Si ni el panel ni el SMS dieron la dirección, se intenta geocodificar
        // con la última posición conocida (puede fallar sin datos móviles).
        if (st != null && st.address.isNullOrBlank() && last != null) {
            val cached = TrackerStore.cachedAddress(last.lat, last.lon)
            if (cached != null) {
                field(R.id.tvStateAddress).text = cached
            } else {
                field(R.id.tvStateAddress).text = "Buscando…"
                Thread {
                    val future = java.util.concurrent.FutureTask {
                        @Suppress("DEPRECATION")
                        android.location.Geocoder(ctx, Locale("es"))
                            .getFromLocation(last.lat, last.lon, 1)
                            ?.firstOrNull()?.getAddressLine(0)
                    }
                    Thread(future, "geocode").start()
                    val found = try {
                        future.get(4, TimeUnit.SECONDS)
                    } catch (_: Exception) {
                        null
                    }
                    if (found != null) TrackerStore.cacheAddress(last.lat, last.lon, found)
                    runOnUiThread {
                        if (view.isAttachedToWindow) field(R.id.tvStateAddress).text =
                            found ?: "No disponible (el panel no envió la dirección)"
                    }
                }.start()
            }
        }
    }

    private fun showStatusDialog() {
        val id = TrackerStore.currentId(this)
        val view = layoutInflater.inflate(R.layout.dialog_tracker_status, null)
        bindStatus(view, id)
        AlertDialog.Builder(this)
            .setTitle("Estado · ${TrackerStore.name(this, id)}")
            .setView(view)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    // ---------- Mapa ----------

    private fun refreshMap(center: Boolean) {
        val id = TrackerStore.currentId(this)
        if (routeTrackerId != null && routeTrackerId != id) clearRoute()
        val history = TrackerStore.history(this, id)
        val last = history.lastOrNull()
        vehicleTarget = last?.let { GeoPoint(it.lat, it.lon) }
        val fences = TrackerStore.fences(this, id)
        val signature = listOf(
            id, last?.deviceTime?.toString(), last?.lat?.toString(), last?.lon?.toString(),
            TrackerStore.vehicleIcon(this, id),
            fences.joinToString(";") { "${it.lat},${it.lon},${it.radius}" }
        ).joinToString("|")
        if (signature == mapSignature && !center) return
        mapSignature = signature

        // El marcador se reemplaza en cada actualización: si su burbuja estaba
        // abierta hay que cerrarla antes de quitarlo, o quedaría flotando con
        // datos viejos y sin forma de cerrarla. Se vuelve a abrir ya refrescada.
        val bubbleOpen = vehicleMarker?.isInfoWindowShown == true
        val previous = vehicleMarker?.position?.let { GeoPoint(it.latitude, it.longitude) }
        InfoWindow.closeAllInfoWindowsOn(map)
        map.overlays.removeAll(dynamic)
        dynamic.clear()
        vehicleMarker = null

        fences.forEach { dynamic.add(fenceOverlay(it)) }

        var animateFrom: GeoPoint? = null
        var animateTo: GeoPoint? = null
        if (last != null) {
            // Recorrido de las últimas 24 horas, con marcadores decimados.
            val recent = history.filter { it.deviceTime >= last.deviceTime - DAY_MS }.takeLast(100)
            if (recent.size > 1) {
                val line = Polyline()
                line.setPoints(recent.map { GeoPoint(it.lat, it.lon) })
                line.outlinePaint.color = ACCENT
                line.outlinePaint.strokeWidth = 10f
                line.outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                dynamic.add(line)
                val dots = recent.dropLast(1)
                val step = maxOf(1, (dots.size + 149) / 150)
                dots.filterIndexed { i, _ -> i % step == 0 }.forEach { p ->
                    dynamic.add(dotMarker(p, R.drawable.dot_blue))
                }
            }
            val m = Marker(map)
            val target = GeoPoint(last.lat, last.lon)
            animateTo = target
            // Con datos cada 45 s el marcador saltaría de golpe: se interpola
            // desde la posición anterior salvo que el salto sea enorme o que
            // el usuario haya pedido centrar.
            val from = previous?.takeIf {
                !center &&
                    !(it.latitude == last.lat && it.longitude == last.lon) &&
                    GeoUtils.distance(it.latitude, it.longitude, last.lat, last.lon) < 3_000f
            }
            animateFrom = from
            m.position = from ?: target
            m.setIcon(ContextCompat.getDrawable(this, pinVehicleIcon(TrackerStore.vehicleIcon(this, id))))
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            m.title = TrackerStore.name(this, id)
            m.snippet = speedText(last)
            m.infoWindow = object : InfoWindow(R.layout.view_status_bubble, map) {
                override fun onOpen(item: Any?) {
                    mView.findViewById<TextView>(R.id.tvStateTitle).text =
                        "${TrackerStore.name(this@MainActivity, id)} · ${fmtFull.format(Date(last.deviceTime))}"
                    mView.findViewById<View>(R.id.btnCloseBubble).setOnClickListener { close() }
                    mView.findViewById<View>(R.id.btnBubbleRoute).setOnClickListener {
                        close()
                        openDirections()
                    }
                    bindStatus(mView, id)
                }

                override fun onClose() {}
            }
            vehicleMarker = m
            dynamic.add(m)
            if (center) map.controller.animateTo(m.position)
        }

        // Debajo de la capa de eventos y de "mi ubicación"
        map.overlays.addAll(0, dynamic)
        map.invalidate()
        if (bubbleOpen) vehicleMarker?.showInfoWindow()

        val marker = vehicleMarker
        val fromPos = animateFrom
        val toPos = animateTo
        if (fromPos != null && toPos != null && marker != null) {
            vehicleAnimator?.cancel()
            vehicleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 650
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    marker.position = GeoPoint(
                        fromPos.latitude + (toPos.latitude - fromPos.latitude) * f,
                        fromPos.longitude + (toPos.longitude - fromPos.longitude) * f
                    )
                    map.invalidate()
                }
                start()
            }
        }
    }

    private fun dotMarker(p: Position, icon: Int): Marker {
        val m = Marker(map)
        m.position = GeoPoint(p.lat, p.lon)
        m.setIcon(ContextCompat.getDrawable(this, icon))
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        m.title = fmtShort.format(Date(p.deviceTime))
        m.snippet = speedText(p)
        return m
    }

    private fun fenceOverlay(f: Fence): Polygon {
        val poly = Polygon()
        poly.setPoints(Polygon.pointsAsCircle(GeoPoint(f.lat, f.lon), f.radius.toDouble()))
        poly.fillPaint.color = Color.argb(26, 46, 160, 67)
        poly.outlinePaint.color = Color.rgb(46, 160, 67)
        poly.outlinePaint.strokeWidth = 4f
        poly.outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 18f), 0f)
        return poly
    }

    private fun setupMyLocation() {
        if (meOverlay != null) return
        val o = MyLocationNewOverlay(GpsMyLocationProvider(this), map)
        ContextCompat.getDrawable(this, R.drawable.dot_me)?.toBitmap()?.let { bmp ->
            o.setPersonIcon(bmp)
            o.setPersonHotspot(bmp.width / 2f, bmp.height / 2f)
            o.setDirectionArrow(bmp, bmp)
        }
        o.enableMyLocation()
        o.runOnFirstFix { runOnUiThread { refreshText() } }
        map.overlays.add(o)
        meOverlay = o
    }

    // Mantener pulsado sobre el mapa → fijar zona segura
    override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
        // Tocar fuera del vehículo cierra su burbuja de estado. Si el toque cae
        // sobre el propio marcador se deja que él la abra o la cierre.
        val marker = vehicleMarker
        if (p != null && marker != null) {
            val anchor = map.projection.toPixels(marker.position, Point())
            val tap = map.projection.toPixels(p, Point())
            val dist = hypot((anchor.x - tap.x).toDouble(), (anchor.y - tap.y).toDouble())
            // Radio en píxeles para cubrir el pin completo, que se ancla abajo.
            if (dist < 56f * resources.displayMetrics.density) return false
        }
        InfoWindow.closeAllInfoWindowsOn(map)
        return false
    }

    override fun longPressHelper(p: GeoPoint?): Boolean {
        if (p == null) return false
        askFenceRadius(p.latitude, p.longitude)
        return true
    }

    // ---------- Textos y chips ----------

    private fun refreshText() {
        tvName.text = TrackerStore.name(this)
        val last = TrackerStore.history(this).lastOrNull()

        if (last == null) {
            tvStatus.text = "Sin posiciones todavía"
            tvLabel.text = "Sin datos"
            tvCoords.text = "Pide la ubicación"
            tvSpeed.text = "–"
        } else {
            tvStatus.text = (if (last.speedKmh < 3) "Detenido" else "En movimiento") + " · " + ago(last.deviceTime)
            val time = if (DateUtils.isToday(last.deviceTime)) fmtHour.format(Date(last.deviceTime))
            else fmtShort.format(Date(last.deviceTime))
            tvLabel.text = "Última posición · $time"
            tvCoords.text = String.format(Locale.US, "%.5f, %.5f", last.lat, last.lon).replace("-", "−")
            tvSpeed.text = String.format(Locale.US, "%.1f", last.speedKmh)
        }
        cardEmpty.visibility = if (last == null) View.VISIBLE else View.GONE

        // Zona segura
        val f = TrackerStore.fence(this)
        if (f == null || last == null) {
            chipFence.visibility = View.GONE
        } else {
            val outside = GeoUtils.distance(last.lat, last.lon, f.lat, f.lon) > f.radius
            if (outside) chip(chipFence, "Fuera de la zona segura", R.color.chip_danger_bg, R.color.chip_danger_fg, R.drawable.ic_shield)
            else chip(chipFence, "Dentro de la zona segura", R.color.chip_success_bg, R.color.chip_success_fg, R.drawable.ic_shield)
        }

        // Modo vigilancia
        val id = TrackerStore.currentId(this)
        if (VigilanceWorker.active(this, id)) {
            chip(chipVigil, "Vigilancia activa · hasta ${fmtHour.format(Date(TrackerStore.vigilUntil(this, id)))}",
                R.color.chip_danger_bg, R.color.chip_danger_fg, R.drawable.ic_shield)
        } else chipVigil.visibility = View.GONE

        // Seguimiento en vivo del panel web
        if (TrackerStore.webLiveOn(this, id) && TrackerStore.webOn(this, id)) {
            val err = TrackerStore.webLastError(this, id)
            if (err.isBlank()) {
                chip(chipLive, "En vivo · cada ${LiveTrackService.INTERVAL_MS / 1000} s",
                    R.color.chip_info_bg, R.color.chip_info_fg, null)
                // Pulso suave para transmitir que el seguimiento está activo.
                if (chipLive.animation == null) {
                    chipLive.startAnimation(AnimationUtils.loadAnimation(this, R.anim.pulse))
                }
            } else {
                chipLive.clearAnimation()
                chip(chipLive, "Reintentando: ${err.take(40)}", R.color.chip_warn_bg, R.color.chip_warn_fg, null)
            }
        } else {
            chipLive.clearAnimation()
            chipLive.visibility = View.GONE
        }

        // Seguimiento automático
        val auto = TrackerStore.autoMinutes(this)
        when {
            auto <= 0 -> chipAuto.visibility = View.GONE
            TrackerStore.autoPaused(this) -> chip(chipAuto, "Auto pausado: sin respuesta", R.color.chip_warn_bg, R.color.chip_warn_fg, null)
            !AutoTrackWorker.inWindow(this, id) -> chip(chipAuto, "Auto · fuera de horario", R.color.chip_neutral_bg, R.color.chip_neutral_fg, null)
            else -> chip(chipAuto, "Auto · cada ${autoLabel(auto)}", R.color.chip_info_bg, R.color.chip_info_fg, null)
        }

        // Saldo de la SIM del rastreador
        val bal = TrackerStore.balance(this)
        if (bal != null) {
            val low = TrackerStore.balanceMin(this) > 0 && bal < TrackerStore.balanceMin(this)
            chip(chipBalance, String.format(Locale.US, "Saldo SIM: %.2f", bal),
                if (low) R.color.chip_danger_bg else R.color.chip_neutral_bg,
                if (low) R.color.chip_danger_fg else R.color.chip_neutral_fg, null)
        } else chipBalance.visibility = View.GONE

        // Distancia hasta mí
        val me = meOverlay?.myLocation
        if (me != null && last != null) {
            val d = GeoUtils.distance(me.latitude, me.longitude, last.lat, last.lon)
            chip(chipDistance, "A ${GeoUtils.fmtDist(d)} de ti", R.color.chip_violet_bg, R.color.chip_violet_fg, null)
        } else chipDistance.visibility = View.GONE

        // Esperando respuesta
        val req = TrackerStore.lastRequestAt(this)
        val rep = TrackerStore.lastReply(this)?.second ?: 0L
        val smsErr = TrackerStore.smsError(this)
        if (smsErr.isNotBlank()) {
            chip(chipWait, smsErr, R.color.chip_danger_bg, R.color.chip_danger_fg, null)
        } else if (req > rep) {
            val s = (System.currentTimeMillis() - req) / 1000
            if (s < 300) chip(chipWait, "Esperando respuesta… $s s", R.color.chip_warn_bg, R.color.chip_warn_fg, null)
            else chip(chipWait, "Sin respuesta desde las ${fmtHour.format(Date(req))}", R.color.chip_danger_bg, R.color.chip_danger_fg, null)
        } else chipWait.visibility = View.GONE
    }

    private fun chip(v: TextView, text: String, @ColorRes bg: Int, @ColorRes fg: Int, icon: Int?) {
        if (v.visibility == View.VISIBLE && v.text.toString() == text) return
        val fgColor = ContextCompat.getColor(this, fg)
        v.text = text
        v.setTextColor(fgColor)
        ViewCompat.setBackgroundTintList(
            v, ColorStateList.valueOf(ContextCompat.getColor(this, bg))
        )
        if (icon != null) {
            val d = ContextCompat.getDrawable(this, icon)
            val size = (14 * resources.displayMetrics.density).toInt()
            d?.setBounds(0, 0, size, size)
            v.setCompoundDrawablesRelative(d, null, null, null)
            TextViewCompat.setCompoundDrawableTintList(v, ColorStateList.valueOf(fgColor))
        } else {
            v.setCompoundDrawablesRelative(null, null, null, null)
        }
        v.visibility = View.VISIBLE
    }

    private fun speedText(p: Position): String = String.format(Locale.US, "%.1f km/h", p.speedKmh)

    private fun ago(t: Long): String {
        val min = (System.currentTimeMillis() - t) / 60000
        return when {
            min < 1 -> "ahora mismo"
            min < 60 -> "hace $min min"
            min < 1440 -> "hace ${min / 60} h"
            else -> "hace ${min / 1440} días"
        }
    }

    private fun autoLabel(m: Int): String = if (m < 60) "$m min" else if (m == 60) "1 hora" else "${m / 60} horas"

    // ---------- Acciones ----------

    private fun requestLocation() {
        val err = SmsSender.send(this, Commands.text(this, "locate"))
        when {
            err == null -> toast("Solicitud enviada. La posición aparecerá sola al llegar la respuesta.")
            TrackerStore.phone(this).isBlank() -> startActivity(Intent(this, SettingsActivity::class.java))
            !SmsPermission.canSend(this) -> {
                toast(err)
                smsRequestFromMenu = true
                askPermissions.launch(
                    arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS)
                )
            }
            else -> { toast(err); requestNeededPermissions() }
        }
        refreshText()
    }

    /**
     * Calcula la ruta desde el teléfono hasta el rastreador y la dibuja en este
     * mapa. Si OSRM no responde, se muestra una línea directa como referencia.
     */
    private fun openDirections() {
        val id = TrackerStore.currentId(this)
        val last = TrackerStore.history(this, id).lastOrNull()
            ?: return toast("Aún no hay ninguna posición del rastreador")
        if (!hasLocation()) {
            pendingRoute = true
            requestNeededPermissions()
            toast("Activa la ubicación del teléfono para calcular la ruta")
            return
        }
        val me = myLocation()
        if (me == null) {
            setupMyLocation()
            if (!locationEnabled()) {
                AlertDialog.Builder(this)
                    .setTitle("Activa la ubicación")
                    .setMessage(
                        "Para calcular la ruta necesito la posición del teléfono. " +
                            "Activa el GPS en los ajustes del sistema y vuelve a pulsar «Cómo llegar»."
                    )
                    .setPositiveButton("Abrir Ajustes") { _, _ ->
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        } catch (_: Exception) {
                            toast("Abre Ajustes → Ubicación y actívala")
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            } else {
                toast("Esperando tu ubicación… vuelve a pulsar «Cómo llegar» en unos segundos")
            }
            return
        }
        if (routeLoading) return
        routeLoading = true
        toast("Calculando ruta…")
        Thread {
            val route = RouteProvider.fetch(me.first, me.second, last.lat, last.lon)
            runOnUiThread {
                routeLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (route != null) {
                    drawRoute(id, me.first, me.second, last, route.points,
                        route.distanceM, route.durationS, direct = false)
                } else {
                    val straight = listOf(
                        GeoPoint(me.first, me.second),
                        GeoPoint(last.lat, last.lon)
                    )
                    drawRoute(id, me.first, me.second, last, straight,
                        GeoUtils.distance(me.first, me.second, last.lat, last.lon).toDouble(),
                        0.0, direct = true)
                }
            }
        }.start()
    }

    /** ¿Hay algún proveedor de ubicación activo en el teléfono? */
    private fun locationEnabled(): Boolean = try {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
            lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
    } catch (_: Exception) {
        false
    }

    /** Última posición del teléfono, del overlay o del GPS del sistema. */
    private fun myLocation(): Pair<Double, Double>? {
        meOverlay?.myLocation?.let { return it.latitude to it.longitude }
        if (!hasLocation()) return null
        return try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            var best: Location? = null
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).forEach { provider ->
                val loc = try {
                    lm.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                }
                if (loc != null && (best == null || loc.time > (best?.time ?: 0L))) best = loc
            }
            best?.let { it.latitude to it.longitude }
        } catch (_: Exception) {
            null
        }
    }

    private fun drawRoute(
        id: String,
        fromLat: Double,
        fromLon: Double,
        to: Position,
        points: List<GeoPoint>,
        distanceM: Double,
        durationS: Double,
        direct: Boolean
    ) {
        // La burbuja de estado taparía la ruta recién calculada.
        InfoWindow.closeAllInfoWindowsOn(map)
        clearRoute()
        val casing = Polyline().apply {
            setPoints(points)
            outlinePaint.color = Color.WHITE
            outlinePaint.strokeWidth = 22f
            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
        }
        val line = Polyline().apply {
            setPoints(points)
            outlinePaint.color = Color.parseColor("#1F4FB0")
            outlinePaint.strokeWidth = 12f
            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
        }
        val start = Marker(map).apply {
            position = GeoPoint(fromLat, fromLon)
            setIcon(ContextCompat.getDrawable(this@MainActivity, R.drawable.dot_me))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "Tu posición"
        }
        val end = Marker(map).apply {
            position = GeoPoint(to.lat, to.lon)
            val icon = TrackerStore.vehicleIcon(this@MainActivity, id)
            setIcon(ContextCompat.getDrawable(this@MainActivity, pinVehicleIcon(icon)))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = TrackerStore.name(this@MainActivity, id)
        }
        routeOverlays += casing
        routeOverlays += line
        routeOverlays += start
        routeOverlays += end
        map.overlays.addAll(routeOverlays)
        routeTrackerId = id
        map.invalidate()
        map.post {
            if (points.size > 1) {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points), true, 90)
            }
        }
        val km = distanceM / 1000.0
        if (direct) {
            tvRouteSummary.text = String.format(Locale.US, "%.1f km en línea recta", km)
            tvRouteDetail.text = "No se pudo calcular la ruta por carretera (sin conexión con el servicio de rutas)"
        } else {
            val minutes = (durationS / 60.0).roundToInt().coerceAtLeast(1)
            tvRouteSummary.text = String.format(Locale.US, "%.1f km · %d min", km, minutes)
            tvRouteDetail.text = "Ruta por carretera · OpenStreetMap"
        }
        cardRoute.visibility = View.VISIBLE
        cardRoute.alpha = 0f
        cardRoute.animate().alpha(1f).setDuration(160).start()
    }

    private fun clearRoute() {
        if (routeOverlays.isNotEmpty()) {
            map.overlays.removeAll(routeOverlays)
            routeOverlays.clear()
            map.invalidate()
        }
        routeTrackerId = null
        cardRoute.visibility = View.GONE
    }

    private fun centerVehicle() {
        val last = TrackerStore.history(this).lastOrNull() ?: return toast("Aún no hay ninguna posición")
        map.controller.setZoom(17.0)
        map.controller.animateTo(GeoPoint(last.lat, last.lon))
    }

    private fun centerMe() {
        if (!hasLocation()) { requestNeededPermissions(); return }
        setupMyLocation()
        val me = meOverlay?.myLocation ?: return toast("Buscando tu ubicación… activa el GPS del teléfono")
        map.controller.setZoom(17.0)
        map.controller.animateTo(me)
    }

    // ---------- Varios rastreadores ----------

    private fun showTrackerPicker() {
        val list = TrackerStore.all(this)
        val current = TrackerStore.currentId(this)
        val labels = list.map { t ->
            val phone = if (t.phone.isBlank()) "sin número" else t.phone
            (if (t.id == current) "✓  " else "     ") + t.name + "  ·  " + phone
        } + "＋  Añadir rastreador"
        AlertDialog.Builder(this)
            .setTitle("Rastreadores")
            .setItems(labels.toTypedArray()) { _, i ->
                if (i == list.size) {
                    TrackerStore.addTracker(this)
                    startActivity(Intent(this, SettingsActivity::class.java))
                } else {
                    TrackerStore.setCurrent(this, list[i].id)
                    TrackerWidget.updateAll(this)
                }
                refreshMap(center = true)
                refreshText()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun confirmStopVigil() {
        val id = TrackerStore.currentId(this)
        if (!VigilanceWorker.active(this, id)) return
        AlertDialog.Builder(this)
            .setTitle("Modo vigilancia")
            .setMessage("Se están pidiendo ubicaciones cada ${TrackerStore.vigilInterval(this, id)} min " +
                "hasta las ${fmtHour.format(Date(TrackerStore.vigilUntil(this, id)))}. ¿Detenerlo ahora?")
            .setPositiveButton("Detener") { _, _ -> VigilanceWorker.stop(this, id); refreshText() }
            .setNegativeButton("Seguir vigilando", null)
            .show()
    }

    // ---------- Zona segura ----------

    private fun showFenceMenu() {
        val fences = TrackerStore.fences(this)
        val state = if (fences.isEmpty()) "No hay ninguna zona segura definida.\n\n"
        else fences.joinToString("\n") {
            "• ${it.name.ifBlank { "Zona" }} · radio ${GeoUtils.fmtDist(it.radius.toFloat())}"
        } + "\n\n"
        val b = AlertDialog.Builder(this)
            .setTitle("Zonas seguras")
            .setMessage(state + "Las alarmas funcionan también con el panel web, sin enviar SMS.")
            .setPositiveButton("Añadir en el vehículo") { _, _ ->
                val last = TrackerStore.history(this).lastOrNull()
                if (last == null) toast("Aún no hay ninguna posición") else askFenceRadius(last.lat, last.lon, add = true)
            }
            .setNegativeButton("Cerrar", null)
        if (fences.isNotEmpty()) {
            b.setNeutralButton("Borrar todas") { _, _ ->
                TrackerStore.setFences(this, emptyList())
                refreshMap(false); refreshText()
                toast("Zonas seguras borradas")
            }
        } else {
            b.setNeutralButton("Ver entradas/salidas") { _, _ -> showFenceEvents() }
        }
        b.show()
    }

    private fun showFenceEvents() {
        val rows = TrackerStore.fenceEvents(this)
        val text = if (rows.isEmpty()) "Todavía no hay entradas ni salidas registradas."
        else rows.reversed().joinToString("\n") { "${fmtFull.format(Date(it.second))}  ·  ${it.first}" }
        val tv = TextView(this).apply { this.text = text; textSize = 13f; setPadding(24, 12, 24, 12) }
        AlertDialog.Builder(this)
            .setTitle("Historial de zonas seguras")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun askFenceRadius(lat: Double, lon: Double, add: Boolean = false) {
        val labels = arrayOf("100 m", "250 m", "500 m", "1 km", "2 km", "5 km")
        val values = intArrayOf(100, 250, 500, 1000, 2000, 5000)
        AlertDialog.Builder(this)
            .setTitle("Radio de la zona segura")
            .setItems(labels) { _, i ->
                val f = Fence(lat, lon, values[i], "Zona ${TrackerStore.fences(this).size + 1}")
                TrackerStore.setFences(
                    this,
                    if (add) TrackerStore.fences(this) + f else listOf(f)
                )
                val last = TrackerStore.history(this).lastOrNull()
                TrackerStore.setFenceOutside(this,
                    last != null && GeoUtils.distance(last.lat, last.lon, lat, lon) > values[i])
                refreshMap(false); refreshText()
                toast("Zona segura activada (${labels[i]})")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showLastReply() {
        val r = TrackerStore.lastReply(this)
        AlertDialog.Builder(this)
            .setTitle("Último SMS del rastreador")
            .setMessage(if (r == null) "Todavía no ha llegado ninguno." else "${fmtFull.format(Date(r.second))}\n\n${r.first}")
            .setPositiveButton("Cerrar", null)
            .show()
    }

    /** Alarmas recientes, tanto por SMS como por el panel web. */
    private fun showAlarmLog() {
        val id = TrackerStore.currentId(this)
        val rows = TrackerStore.alarms(this, id)
        val text = if (rows.isEmpty()) "Todavía no se ha registrado ninguna alarma."
        else rows.reversed().joinToString("\n") { "${fmtFull.format(Date(it.second))}  ·  ${it.first}" }
        val tv = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(24, 12, 24, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("Registro de alarmas · ${TrackerStore.name(this, id)}")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Borrar") { _, _ ->
                TrackerStore.clearAlarms(this, id)
                toast("Registro borrado")
            }
            .show()
    }

    /** Campos del equipo que el panel envió en la última consulta. */
    private fun showDeviceInfo() {
        val id = TrackerStore.currentId(this)
        val info = TrackerStore.deviceInfo(this, id)
        val text = info?.lines()?.joinToString("\n") { "${it.first}: ${it.second}" }
            ?: "Todavía no hay ficha del equipo. Activa el seguimiento web y espera un sondeo."
        val tv = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(24, 12, 24, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("Ficha del dispositivo")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Cerrar", null)
            .show()
    }

    // ---------- Permisos ----------

    private fun hasSms(): Boolean = SmsPermission.granted(this)

    private fun hasLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestNeededPermissions() {
        // Con seguimiento web activo la app funciona sin SMS: no lo pedimos al abrir.
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (!TrackerStore.webOn(this)) {
            needed.add(Manifest.permission.SEND_SMS)
            needed.add(Manifest.permission.RECEIVE_SMS)
        }
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) askPermissions.launch(missing.toTypedArray())
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private val ACCENT = Color.parseColor("#2E6BE6")
    }
}
