package com.meshcentral.agent

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.root).avoidBars()
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.setTitle(R.string.settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        if (savedInstanceState == null) supportFragmentManager.beginTransaction().replace(R.id.settings, Options()).commit()
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    override fun onStop() {
        super.onStop()
        AgentSettings.load(this)
    }

    class Options : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.root_preferences, rootKey)
            findPreference<SwitchPreferenceCompat>(Faults.SETTING)?.apply {
                isVisible = BuildConfig.ERRORS_URL.isNotEmpty()
                setOnPreferenceChangeListener { _, on -> Faults.enable(on as Boolean); true }
            }
        }
    }
}
