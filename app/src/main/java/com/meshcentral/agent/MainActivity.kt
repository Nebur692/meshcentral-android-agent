package com.meshcentral.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Pairs the device and shows how it is connected and who is using it. / Empareja el aparato y enseña cómo está y quién lo usa. */
class MainActivity : AppCompatActivity() {
    private var dialog: AlertDialog? = null
    // What is being asked, to ask it again if the screen turns. / Lo que se está preguntando, para repetirlo si gira la pantalla.
    private var asking: String? = null
    private var typed: String? = null
    private var preparing = false
    private var shownFault: String? = null

    private val scan = registerForActivityResult(ScannerActivity.Scan()) { link -> if (link != null) confirmPairing(link) }

    // Android 17 asks for local network access to reach a server at home. Without it, a public server still works.
    // Android 17 pide acceso a la red local para llegar a un servidor de casa. Sin él, uno público funciona igual.
    private val askLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { MeshAgentService.connect(this); prepare() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AgentSettings.load(this)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).avoidBars()
        setSupportActionBar(findViewById(R.id.toolbar))
        // The one from the manifest comes in the system's language, not in the app's. / El del manifiesto viene en el idioma del sistema, no en el de la app.
        supportActionBar?.setTitle(R.string.app_name)
        findViewById<Button>(R.id.connectButton).setOnClickListener { if (AgentSettings.wantsConnection) MeshAgentService.disconnect(this) else connect() }
        findViewById<Button>(R.id.scanButton).setOnClickListener { scan.launch(Unit) }
        findViewById<Button>(R.id.linkButton).setOnClickListener { askForLink() }
        findViewById<Button>(R.id.setupButton).setOnClickListener { startActivity(Intent(this, SetupActivity::class.java)) }
        findViewById<Button>(R.id.endButton).setOnClickListener { MeshAgentService.endSessions(this) }
        if (savedInstanceState == null) openedWith(intent)
        preparing = savedInstanceState?.getBoolean("preparing") ?: false
        savedInstanceState?.getString("asking")?.let { confirmPairing(it) }
        savedInstanceState?.getString("typed")?.let { askForLink(it) }
        MeshAgentService.start(this)
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("asking", asking)
        state.putString("typed", typed)
        state.putBoolean("preparing", preparing)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openedWith(intent)
    }

    private fun openedWith(intent: Intent) {
        val link = intent.dataString ?: return
        if (isMeshServerLinkValid(link)) confirmPairing(link) else say(invalidLink())
    }

    override fun onStart() { super.onStart(); MeshAgentService.onChange = { show() }; show() }
    override fun onStop() { MeshAgentService.onChange = null; super.onStop() }
    override fun onDestroy() { dialog?.dismiss(); super.onDestroy() }

    private fun show() {
        val agent = meshAgent
        val paired = AgentSettings.server != null
        val people = agent?.people() ?: emptyList()
        fun view(id: Int, visible: Boolean) { findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE }
        view(R.id.pairCard, !paired)
        view(R.id.scanButton, packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        view(R.id.serverCard, paired)
        view(R.id.peopleCard, people.isNotEmpty())
        findViewById<TextView>(R.id.peopleText).text = if (people.isEmpty()) "" else MeshAgentService.peopleText(this, people)
        val missing = if (paired) SetupActivity.missing(this) else 0
        view(R.id.setupCard, missing > 0)
        findViewById<TextView>(R.id.setupText).text = resources.getQuantityString(R.plurals.setup_missing, missing, missing)
        if (paired) {
            val host = getServerHostFromLink(AgentSettings.server)
            findViewById<TextView>(R.id.serverName).text = agent?.serverTitle?.takeIf { it.isNotBlank() } ?: host
            findViewById<TextView>(R.id.serverHost).apply { text = host; visibility = if (agent?.serverTitle.isNullOrBlank()) View.GONE else View.VISIBLE }
            findViewById<ImageView>(R.id.serverImage).apply { if (agent?.serverImage != null) setImageBitmap(agent.serverImage) else setImageResource(R.drawable.ic_logo) }
            val connected = agent?.state == 3
            findViewById<TextView>(R.id.stateText).apply {
                setText(when { !AgentSettings.wantsConnection -> R.string.disconnected; connected -> R.string.connected; agent?.state == 2 -> R.string.authenticating; else -> R.string.connecting })
                val color = MaterialColors.getColor(this, if (connected) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant)
                setTextColor(color)
                compoundDrawablesRelative[0]?.mutate()?.setTint(color)
            }
            findViewById<TextView>(R.id.reportsText).visibility = if (Faults.on) View.VISIBLE else View.GONE
            showFault(connectionFault.takeIf { AgentSettings.wantsConnection && !connected })
            findViewById<Button>(R.id.connectButton).setText(if (AgentSettings.wantsConnection) R.string.disconnect else R.string.connect)
        }
        invalidateOptionsMenu()
    }

    // Why it does not connect, while it does not. The text stays the same while the reason does. / Por qué no conecta, mientras no conecte.
    private fun showFault(key: String?) {
        if (key == shownFault) return
        shownFault = key
        findViewById<TextView>(R.id.faultText).apply {
            text = key?.let { Faults.text(this@MainActivity, it, getString(connectionFaultText(it))) }
            visibility = if (key == null) View.GONE else View.VISIBLE
        }
    }

    private fun connect() {
        if (Build.VERSION.SDK_INT >= 37 && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED)
            askLocalNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        else { MeshAgentService.connect(this); prepare() }
    }

    // What is missing, after connecting: Android asks one thing at a time. / Lo que falta, tras conectar: Android pregunta de una en una.
    private fun prepare() {
        if (preparing && (SetupActivity.missing(this) > 0)) startActivity(Intent(this, SetupActivity::class.java))
        preparing = false
    }

    private fun confirmPairing(link: String) {
        val box = open(MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.setup_message, getServerHostFromLink(link)))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.connect) { _, _ ->
                AgentSettings.pair(this, link)
                preparing = true
                connect()
                show()
            })
        asking = link
        box.setOnDismissListener { if (!isChangingConfigurations) asking = null }
    }

    private fun askForLink(before: String = "") {
        val field = TextInputEditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; imeOptions = EditorInfo.IME_ACTION_DONE; setSingleLine(); setText(before) }
        val box = TextInputLayout(this).apply { hint = "mc://…"; addView(field); val side = (24 * resources.displayMetrics.density).toInt(); setPadding(side, side / 3, side, 0) }
        val asked = open(MaterialAlertDialogBuilder(this).setTitle(R.string.server_pairing_link).setView(box)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null))
        typed = before
        field.doAfterTextChanged { typed = it.toString() }
        asked.setOnDismissListener { if (!isChangingConfigurations) typed = null }
        // Stays open on a mistake, with what was typed. / Con un error sigue abierto, con lo escrito.
        asked.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val link = field.text.toString().trim()
            if (isMeshServerLinkValid(link)) confirmPairing(link) else box.error = invalidLink()
        }
    }

    private fun invalidLink(): String {
        val key = "emparejar/darse-de-alta/dato-invalido"
        Faults.report(key)
        return Faults.text(this, key, getString(R.string.invalid_server_pairing_link))
    }

    private fun say(text: String) { open(MaterialAlertDialogBuilder(this).setMessage(text).setPositiveButton(android.R.string.ok, null)) }

    private fun open(builder: MaterialAlertDialogBuilder): AlertDialog { dialog?.dismiss(); return builder.show().also { dialog = it } }

    override fun onCreateOptionsMenu(menu: Menu): Boolean { menuInflater.inflate(R.menu.menu_main, menu); return true }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.action_clear_server).isVisible = AgentSettings.server != null
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_settings -> startActivity(Intent(this, SettingsActivity::class.java))
            R.id.action_clear_server -> open(MaterialAlertDialogBuilder(this).setMessage(R.string.clear_server_setup)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_server) { _, _ ->
                    AgentSettings.pair(this, null)
                    MeshAgentService.disconnect(this)
                    show()
                })
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }
}
