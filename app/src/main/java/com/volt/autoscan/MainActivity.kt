package com.volt.autoscan

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import com.volt.autoscan.obd.*
import com.volt.autoscan.fuel.FuelCalculator
import kotlinx.coroutines.*
import java.util.Locale

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var elm: Elm327? = null
    private var running = false
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var economy: TextView
    private lateinit var fuelLabel: TextView
    private lateinit var rpm: TextView
    private lateinit var speed: TextView
    private lateinit var coolant: TextView
    private lateinit var voltage: TextView
    private lateinit var sensors: TextView
    private val navy = Color.rgb(8, 12, 18)
    private val panel = Color.rgb(19, 26, 36)
    private val blue = Color.rgb(66, 165, 245)
    private val white = Color.rgb(222, 231, 242)
    private val muted = Color.rgb(139, 154, 173)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = navy; window.navigationBarColor = navy
        buildUi()
        status.text = "DISCONNECTED · Pair your ELM327 adapter first"
    }

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(navy); setPadding(18, 12, 18, 12) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brand = TextView(this).apply { text = "VOLT"; textSize = 26f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(white) }
        val sub = TextView(this).apply { text = "  AUTOSCAN  /  OBD-II"; textSize = 11f; setTextColor(blue) }
        header.addView(brand); header.addView(sub); root.addView(header)
        status = TextView(this).apply { textSize = 12f; setTextColor(muted); setPadding(0, 8, 0, 12) }; root.addView(status)

        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(16, 20, 16, 20); background = rounded(panel, 22f) }
        hero.addView(TextView(this).apply { text = "INSTANT ECONOMY"; textSize = 12f; letterSpacing = 0.14f; setTextColor(muted) })
        economy = TextView(this).apply { text = "--"; textSize = 64f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(white); gravity = Gravity.CENTER }
        fuelLabel = TextView(this).apply { text = "km/L  ·  AWAITING ECU DATA"; textSize = 13f; setTextColor(blue) }
        hero.addView(economy); hero.addView(fuelLabel); root.addView(hero, LinearLayout.LayoutParams(-1, 0, 1.4f).apply { bottomMargin = 12 })

        val grid = GridLayout(this).apply { columnCount = 2; rowCount = 2 }
        rpm = metricCard(grid, "ENGINE RPM", "--", "rpm")
        speed = metricCard(grid, "VEHICLE SPEED", "--", "km/h")
        coolant = metricCard(grid, "COOLANT", "--", "°C")
        voltage = metricCard(grid, "CONTROL MODULE", "--", "V · not exposed")
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        sensors = TextView(this).apply { text = "SENSOR DISCOVERY  ·  NOT TESTED"; textSize = 11f; setTextColor(muted); setPadding(2, 10, 2, 8) }; root.addView(sensors)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val connect = Button(this).apply { text = "CONNECT ADAPTER"; setOnClickListener { requestAndConnect() } }
        val disconnect = Button(this).apply { text = "DISCONNECT"; setOnClickListener { stopMonitoring(); status.text = "DISCONNECTED" } }
        val scan = Button(this).apply { text = "SCAN DTC"; setOnClickListener { scanDtcs() } }
        buttons.addView(connect, LinearLayout.LayoutParams(0, 54, 1f)); buttons.addView(disconnect); buttons.addView(scan); root.addView(buttons)
        setContentView(root)
    }

    private fun metricCard(grid: GridLayout, title: String, initial: String, unit: String): TextView {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(14, 10, 10, 10); background = rounded(panel, 16f) }
        box.addView(TextView(this).apply { text = title; textSize = 10f; setTextColor(muted) })
        val value = TextView(this).apply { text = initial; textSize = 27f; typeface = Typeface.create("sans-serif", Typeface.BOLD); setTextColor(white) }
        box.addView(value)
        box.addView(TextView(this).apply { text = unit; textSize = 10f; setTextColor(blue) })
        val p = GridLayout.LayoutParams().apply { width = 0; height = ViewGroup.LayoutParams.WRAP_CONTENT; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(0, 4, 8, 4) }
        grid.addView(box, p)
        return value
    }

    private fun rounded(color: Int, radius: Float): android.graphics.drawable.GradientDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = radius }

    private fun requestAndConnect() {
        val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT) else emptyArray()
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), 42); return }
        showPairedDevices()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) showPairedDevices()
        else status.text = "Bluetooth permission required to connect"
    }

    private fun showPairedDevices() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) { status.text = "Bluetooth is not available on this device"; return }
        if (!adapter.isEnabled) { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); status.text = "Enable Bluetooth and pair your ELM327"; return }
        val devices = try { adapter.bondedDevices?.toList().orEmpty() } catch (_: SecurityException) { emptyList() }
        if (devices.isEmpty()) { status.text = "No paired devices. Pair your ELM327 in Android Bluetooth settings."; startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return }
        val labels = devices.map { "${it.name ?: "Unknown device"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Select OBD-II adapter").setItems(labels) { _, which -> connect(devices[which]) }.setNegativeButton("Cancel", null).show()
    }

    private fun connect(device: BluetoothDevice) {
        stopMonitoring()
        status.text = "CONNECTING · ${device.name ?: device.address}"
        val client = Elm327(device); elm = client
        scope.launch {
            val result = withContext(Dispatchers.IO) { client.connect() }
            result.onSuccess { status.text = it; startMonitoring() }
                .onFailure { status.text = "CONNECTION FAILED · ${it.message ?: "Unknown error"}" }
        }
    }

    private fun startMonitoring() {
        if (running) return
        running = true
        scope.launch {
            val supported = mutableSetOf<Int>()
            try {
                val bitmap = elm?.command("0100", 3500).orEmpty()
                supported += PidDecoder.supportedPids(bitmap, 0x00)
                sensors.text = "DISCOVERED · ${supported.size} PID(S) ADVERTISED · LIVE VALIDATION IN PROGRESS"
                val queue = listOf(0x0C, 0x0D, 0x05, 0x0B, 0x0F, 0x10, 0x04, 0x11, 0x5E)
                while (running && elm?.connected == true) {
                    val values = mutableMapOf<Int, Double>()
                    for (pid in queue) {
                        if (pid !in supported) continue
                        val response = runCatching { elm?.command("01%02X".format(Locale.US, pid), 1800).orEmpty() }.getOrDefault("")
                        PidDecoder.decode(response, pid)?.let { values[pid] = it }
                    }
                    render(values)
                    delay(700)
                }
            } catch (e: Exception) { status.text = "MONITORING INTERRUPTED · ${e.message ?: "Communication error"}" }
        }
    }

    private fun render(v: Map<Int, Double>) {
        rpm.text = v[0x0C]?.let { "%.0f".format(Locale.US, it) } ?: "--"
        speed.text = v[0x0D]?.let { "%.0f".format(Locale.US, it) } ?: "--"
        coolant.text = v[0x05]?.let { "%.0f".format(Locale.US, it) } ?: "--"
        val rate = v[0x5E]
        val mafEstimate = FuelCalculator.fromMaf(v[0x10], 14.1)
        val fuelLph = rate ?: mafEstimate.litresPerHour
        val economyValue = FuelCalculator.economyKmPerL(v[0x0D], fuelLph)
        runOnUiThread {
            economy.text = if (v[0x0D] == 0.0 && fuelLph != null) "IDLE" else economyValue?.let { "%.1f".format(Locale.US, it) } ?: "--"
            fuelLabel.text = when {
                rate != null -> "km/L  ·  ECU FUEL RATE"
                mafEstimate.litresPerHour != null -> "km/L  ·  MAF CALCULATED · MEDIUM CONFIDENCE"
                else -> "km/L  ·  FUEL DATA UNAVAILABLE"
            }
        }
    }

    private fun scanDtcs() {
        val client = elm
        if (client?.connected != true) { status.text = "Connect to an ECU before scanning"; return }
        scope.launch {
            val response = withContext(Dispatchers.IO) { runCatching { client.command("03", 7000) }.getOrElse { "SCAN ERROR: ${it.message}" } }
            AlertDialog.Builder(this@MainActivity).setTitle("Stored diagnostic trouble codes").setMessage(if (response.isBlank() || response.contains("NO DATA")) "No stored codes returned by ECU." else response + "\n\nRaw ECU response. Descriptions are not inferred when no verified code database is available.").setPositiveButton("OK", null).show()
        }
    }

    private fun stopMonitoring() { running = false; elm?.close(); elm = null }
    override fun onDestroy() { stopMonitoring(); scope.cancel(); super.onDestroy() }
}
