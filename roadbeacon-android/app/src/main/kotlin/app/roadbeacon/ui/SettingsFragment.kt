package app.roadbeacon.ui

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.*
import app.roadbeacon.RoadbeaconApplication
import app.roadbeacon.RoadbeaconService
import app.roadbeacon.mesh.LocalApiTransport
import io.github.jooray.meshcore.localapi.SessionState
import app.roadbeacon.model.EventType
import app.roadbeacon.util.UnitFormatter
import app.roadbeacon.util.UnitSystem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SettingsFragment : PreferenceFragmentCompat() {

    private companion object {
        /** Local API hosts, tried in this order: MeshCore Hub, then the official MeshCore Open. */
        val MESHCORE_APP_PACKAGES = listOf("today.cypherpunk.meshcorehub", "com.meshcore.meshcore_open")
        val REGION_SHAPE = Regex("^[a-z0-9-]{1,30}$")
    }

    private lateinit var app: RoadbeaconApplication

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        app = requireActivity().application as RoadbeaconApplication

        val context = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(context)

        // Display
        val displayCategory = PreferenceCategory(context).apply {
            title = "Display"
        }
        screen.addPreference(displayCategory)

        // Relay management
        val relayCategory = PreferenceCategory(context).apply {
            title = "Relays"
        }
        screen.addPreference(relayCategory)

        val relayListPref = Preference(context).apply {
            title = "Manage Relays"
            summary = "${app.settings.relays.size} relay(s) configured"
            setOnPreferenceClickListener {
                showRelayDialog()
                true
            }
        }
        relayCategory.addPreference(relayListPref)

        // Alert preferences
        val alertCategory = PreferenceCategory(context).apply {
            title = "Alerts"
        }
        screen.addPreference(alertCategory)

        val alertEnabled = SwitchPreferenceCompat(context).apply {
            title = "Enable Alerts"
            isChecked = app.settings.alertEnabled
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.alertEnabled = newValue as Boolean
                true
            }
        }
        alertCategory.addPreference(alertEnabled)

        val alertDistance = SeekBarPreference(context).apply {
            title = "Alert Distance"
            min = 100
            max = 2000
            value = app.settings.alertDistance
            summary = UnitFormatter.formatDistanceMeters(app.settings.alertDistance.toDouble(), app.settings.unitSystem)
            setOnPreferenceChangeListener { pref, newValue ->
                val dist = newValue as Int
                app.settings.alertDistance = dist
                pref.summary = UnitFormatter.formatDistanceMeters(dist.toDouble(), app.settings.unitSystem)
                true
            }
        }
        alertCategory.addPreference(alertDistance)

        val alertSound = SwitchPreferenceCompat(context).apply {
            title = "Alert Sound"
            isChecked = app.settings.alertSound
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.alertSound = newValue as Boolean
                true
            }
        }
        alertCategory.addPreference(alertSound)

        val alertVibration = SwitchPreferenceCompat(context).apply {
            title = "Alert Vibration"
            isChecked = app.settings.alertVibration
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.alertVibration = newValue as Boolean
                true
            }
        }
        alertCategory.addPreference(alertVibration)

        // Speed threshold
        val speedCategory = PreferenceCategory(context).apply {
            title = "Query Settings"
        }
        screen.addPreference(speedCategory)

        val speedThreshold = SeekBarPreference(context).apply {
            title = "Speed Threshold"
            summary = speedThresholdSummary(app.settings.querySpeedThreshold)
            min = 40
            max = 150
            value = app.settings.querySpeedThreshold
            setOnPreferenceChangeListener { pref, newValue ->
                val kmh = newValue as Int
                app.settings.querySpeedThreshold = kmh
                pref.summary = speedThresholdSummary(kmh)
                true
            }
        }
        speedCategory.addPreference(speedThreshold)

        // Units selector (added to the Display category at the top of the screen).
        // References the seek bars above so their summaries refresh immediately on change.
        val unitsPref = ListPreference(context).apply {
            key = "unit_system"
            title = "Units"
            entries = arrayOf("Metric (m, km/h)", "Imperial (ft/mi, mph)")
            entryValues = arrayOf("metric", "imperial")
            value = app.settings.unitSystem.name.lowercase()
            summary = "%s"
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.unitSystem = UnitSystem.fromStored(newValue as String)
                alertDistance.summary = UnitFormatter.formatDistanceMeters(
                    app.settings.alertDistance.toDouble(), app.settings.unitSystem
                )
                speedThreshold.summary = speedThresholdSummary(app.settings.querySpeedThreshold)
                true
            }
        }
        displayCategory.addPreference(unitsPref)

        // Event type visibility
        val typesCategory = PreferenceCategory(context).apply {
            title = "Visible Event Types"
        }
        screen.addPreference(typesCategory)

        for (type in EventType.entries) {
            val typePref = SwitchPreferenceCompat(context).apply {
                title = type.displayName
                isChecked = app.settings.visibleTypes.contains(type.value)
                setOnPreferenceChangeListener { _, newValue ->
                    val types = app.settings.visibleTypes.toMutableSet()
                    if (newValue as Boolean) {
                        types.add(type.value)
                    } else {
                        types.remove(type.value)
                    }
                    app.settings.visibleTypes = types
                    true
                }
            }
            typesCategory.addPreference(typePref)
        }

        // OsmAnd package
        val osmandCategory = PreferenceCategory(context).apply {
            title = "OsmAnd"
        }
        screen.addPreference(osmandCategory)

        val osmandPkg = ListPreference(context).apply {
            key = "osmand_package"
            title = "OsmAnd Package"
            entries = arrayOf("OsmAnd+", "OsmAnd Free", "OsmAnd Nightly")
            entryValues = arrayOf("net.osmand.plus", "net.osmand", "net.osmand.dev")
            value = app.settings.osmandPackage
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.osmandPackage = newValue as String
                true
            }
        }
        osmandCategory.addPreference(osmandPkg)

        // MeshCore (local API of MeshCore Open, same device)
        val meshCategory = PreferenceCategory(context).apply {
            title = "MeshCore (experimental)"
        }
        screen.addPreference(meshCategory)

        val meshStatus = Preference(context).apply {
            title = "Status"
            summary = meshStatusText(app.meshClient?.state?.value)
        }
        meshCategory.addPreference(meshStatus)
        // The client changes state on its own (radio gone, a prompt answered in MeshCore Open)
        // and is replaced when the switch or URL changes, so follow whichever one is current.
        viewLifecycleOwnerLiveData.observe(this) { owner ->
            owner?.lifecycleScope?.launch {
                owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        meshStatus.summary = meshStatusText(app.meshClient?.state?.value)
                        delay(1_000)
                    }
                }
            }
        }

        val openMeshCore = Preference(context).apply {
            title = "Open MeshCore Hub or MeshCore Open"
            summary = "Pair this app, connect the radio or add #roadstr there"
            setOnPreferenceClickListener {
                val packageManager = requireContext().packageManager
                val launch = MESHCORE_APP_PACKAGES.firstNotNullOfOrNull {
                    packageManager.getLaunchIntentForPackage(it)
                }
                if (launch == null) {
                    android.widget.Toast.makeText(
                        requireContext(),
                        "Neither MeshCore Hub nor MeshCore Open is installed",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    startActivity(launch)
                }
                true
            }
        }
        meshCategory.addPreference(openMeshCore)

        val meshEnabled = SwitchPreferenceCompat(context).apply {
            title = "Use MeshCore radio"
            summary = "Applies immediately while the service is running"
            isChecked = app.settings.meshEnabled
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.meshEnabled = newValue as Boolean
                if (app.nostrClient != null) {
                    requireContext().startService(
                        Intent(requireContext(), RoadbeaconService::class.java)
                            .setAction(RoadbeaconService.ACTION_APPLY_MESH)
                    )
                }
                true
            }
        }
        meshCategory.addPreference(meshEnabled)

        // What MeshCore Open's "Allow Roadbeacon?" dialog must show; the app name there is
        // self-declared, the fingerprint is not.
        val meshFingerprint = Preference(context).apply {
            title = "Pairing fingerprint"
            summary = "…"
        }
        meshCategory.addPreference(meshFingerprint)
        viewLifecycleOwnerLiveData.observe(this) { owner ->
            owner?.lifecycleScope?.launch {
                val fingerprint = app.meshClient?.fingerprint ?: LocalApiTransport.fingerprint(app.settings)
                meshFingerprint.summary = "$fingerprint — compare with MeshCore Open's dialog"
            }
        }

        val meshUrl = EditTextPreference(context).apply {
            title = "MeshCore Open API"
            summary = app.settings.meshUrl
            text = app.settings.meshUrl
            dialogTitle = "ws://127.0.0.1:8787/api/v1"
            setOnPreferenceChangeListener { pref, newValue ->
                val url = (newValue as String).trim()
                // The API is loopback-only; anything else would send the pairing proof elsewhere.
                val host = runCatching { java.net.URI(url) }.getOrNull()
                    ?.takeIf { it.scheme == "ws" }?.host
                if (host != "127.0.0.1" && host != "localhost") {
                    android.widget.Toast.makeText(
                        requireContext(),
                        "Only ws://127.0.0.1:<port>/… is allowed",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return@setOnPreferenceChangeListener false
                }
                app.settings.meshUrl = url
                (pref as EditTextPreference).summary = url
                if (app.nostrClient != null) {
                    requireContext().startService(
                        Intent(requireContext(), RoadbeaconService::class.java)
                            .setAction(RoadbeaconService.ACTION_APPLY_MESH)
                    )
                }
                true
            }
        }
        meshCategory.addPreference(meshUrl)

        val meshRegion = EditTextPreference(context).apply {
            title = "Flood region"
            summary = regionSummary(app.settings.meshRegion)
            text = app.settings.meshRegion
            dialogTitle = "Flood region (empty: the radio's own)"
            setOnPreferenceChangeListener { pref, newValue ->
                val region = (newValue as String).trim()
                // MeshCore Open's region names; anything else it refuses with bad_request.
                if (region.isNotEmpty() && !REGION_SHAPE.matches(region)) {
                    android.widget.Toast.makeText(
                        requireContext(),
                        "Lowercase letters, digits and -, up to 30 characters",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return@setOnPreferenceChangeListener false
                }
                app.settings.meshRegion = region
                (pref as EditTextPreference).summary = regionSummary(region)
                true
            }
        }
        meshCategory.addPreference(meshRegion)

        val meshSend = SwitchPreferenceCompat(context).apply {
            title = "Send my reports by radio"
            isChecked = app.settings.meshSendOwn
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.meshSendOwn = newValue as Boolean
                true
            }
        }
        meshCategory.addPreference(meshSend)

        val meshReceive = SwitchPreferenceCompat(context).apply {
            title = "Show reports heard on the radio"
            isChecked = app.settings.meshReceive
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.meshReceive = newValue as Boolean
                true
            }
        }
        meshCategory.addPreference(meshReceive)

        val meshToNostr = SwitchPreferenceCompat(context).apply {
            title = "Bridge: radio → Nostr"
            summary = "Republish what is heard, with the original author"
            isChecked = app.settings.meshBridgeToNostr
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.meshBridgeToNostr = newValue as Boolean
                true
            }
        }
        meshCategory.addPreference(meshToNostr)

        val nostrToMesh = SwitchPreferenceCompat(context).apply {
            title = "Bridge: Nostr → radio (summaries)"
            summary = "When someone nearby uses the radio, send a short unsigned summary of up to 5 relay reports: at most every 30 min per area, region-scoped, 0.1 % airtime"
            isChecked = app.settings.meshBridgeToRadio
            setOnPreferenceChangeListener { _, newValue ->
                app.settings.meshBridgeToRadio = newValue as Boolean
                true
            }
        }
        meshCategory.addPreference(nostrToMesh)

        preferenceScreen = screen
    }

    private fun meshStatusText(state: SessionState?): String = when (state) {
        null, SessionState.Disconnected -> "Off"
        SessionState.Connecting -> "Connecting…"
        SessionState.WaitingForApproval -> "Waiting for approval in MeshCore Open"
        SessionState.NotApproved ->
            "Not approved in MeshCore Open (allow Roadbeacon there; retrying every 2 min)"
        is SessionState.Connected -> {
            val connected = "Connected to ${state.deviceName ?: "radio"}"
            if (state.unknownRegion == null) connected
            else "$connected; MeshCore Open does not know flood region \"${state.unknownRegion}\", nothing is sent"
        }
        SessionState.NoRadio -> "MeshCore Open is not connected to the radio"
        SessionState.WaitingForChannel -> "Waiting for you to allow in MeshCore Open"
        SessionState.ChannelDenied -> "Add #roadstr in MeshCore Open"
        is SessionState.ChannelMissing ->
            "The radio has no #roadstr channel; add it in MeshCore Open" +
                (state.code?.let { " ($it)" } ?: "")
        is SessionState.Refused ->
            "MeshCore Open refused the subscription (${state.code ?: "no answer"})"
        is SessionState.Failed -> state.message
    }

    private fun regionSummary(region: String): String =
        region.ifEmpty { "Empty: the radio's own flood scope" }

    private fun speedThresholdSummary(kmh: Int): String =
        "${UnitFormatter.formatSpeedKmh(kmh, app.settings.unitSystem)} · switch to wider geohash above this speed"

    private fun showRelayDialog() {
        val relays = app.settings.relays.toMutableList()
        val items = relays.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("Relays")
            .setItems(items) { _, which ->
                relays.removeAt(which)
                app.settings.relays = relays
            }
            .setPositiveButton("Add") { _, _ ->
                showAddRelayDialog()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showAddRelayDialog() {
        val input = EditText(requireContext()).apply {
            hint = "wss://relay.example.com"
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Add Relay")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("wss://") && url.length > 8 && !url.contains(" ")) {
                    val relays = app.settings.relays.toMutableList()
                    relays.add(url)
                    app.settings.relays = relays
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
