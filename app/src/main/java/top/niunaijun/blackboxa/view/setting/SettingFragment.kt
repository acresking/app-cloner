package top.niunaijun.blackboxa.view.setting

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.list.listItemsSingleChoice
import androidx.preference.PreferenceFragmentCompat
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.app.AppManager
import top.niunaijun.blackboxa.util.DiagnosticsDialog
import top.niunaijun.blackboxa.util.rounded
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.gms.GmsManagerActivity

class SettingFragment : PreferenceFragmentCompat() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.setting, rootKey)

        initGms()

        invalidHideState {
            val rootHidePreference: Preference = (findPreference("root_hide")!!)
            val hideRoot = AppManager.mBlackBoxLoader.hideRoot()
            rootHidePreference.setDefaultValue(hideRoot)
            rootHidePreference
        }

        invalidHideState {
            val daemonPreference: Preference = (findPreference("daemon_enable")!!)
            val mDaemonEnable = AppManager.mBlackBoxLoader.daemonEnable()
            daemonPreference.setDefaultValue(mDaemonEnable)
            daemonPreference
        }

        invalidHideState {
            val vpnPreference: Preference = (findPreference("use_vpn_network")!!)
            val mUseVpnNetwork = AppManager.mBlackBoxLoader.useVpnNetwork()
            vpnPreference.setDefaultValue(mUseVpnNetwork)
            vpnPreference
        }

        invalidHideState {
            val disableFlagSecurePreference: Preference = (findPreference("disable_flag_secure")!!)
            val mDisableFlagSecure = AppManager.mBlackBoxLoader.disableFlagSecure()
            disableFlagSecurePreference.setDefaultValue(mDisableFlagSecure)
            disableFlagSecurePreference
        }

        initDiagnostics()
    }

    private fun initGms() {
        findPreference<Preference>("gms_manager")?.setOnPreferenceClickListener {
            GmsManagerActivity.start(requireContext())
            true
        }

        val modePref = findPreference<Preference>("gms_set") ?: return
        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val values = listOf("microg", "minimal", "full", "nostore")
        fun label(value: String?) = getString(when (value) {
            "full" -> R.string.gms_mode_full
            "minimal" -> R.string.gms_mode_minimal
            "nostore" -> R.string.gms_mode_nostore
            else -> R.string.gms_mode_microg
        })
        fun render() { modePref.summary = getString(R.string.gms_mode_current, label(prefs.getString("gms_set", "microg"))) }
        render()
        modePref.setOnPreferenceClickListener {
            val options = values.map { label(it) }
            val current = values.indexOf(prefs.getString("gms_set", "microg")).coerceAtLeast(0)
            MaterialDialog(requireContext()).rounded().show {
                title(R.string.gms_mode_title)
                listItemsSingleChoice(items = options, initialSelection = current) { _, index, _ ->
                    prefs.edit().putString("gms_set", values[index]).apply()
                    render()
                }
                positiveButton(R.string.done)
                negativeButton(R.string.cancel)
            }
            true
        }
    }

    private fun initDiagnostics() {
        findPreference<Preference>("diagnostics")?.setOnPreferenceClickListener {
            DiagnosticsDialog.show(requireActivity() as androidx.appcompat.app.AppCompatActivity)
            true
        }
    }

    private fun invalidHideState(block: () -> Preference) {
        val pref = block()
        pref.setOnPreferenceChangeListener { preference, newValue ->
            val tmpHide = (newValue == true)
            when (preference.key) {
                "root_hide" -> {

                    AppManager.mBlackBoxLoader.invalidHideRoot(tmpHide)
                }
                "daemon_enable" -> {
                    AppManager.mBlackBoxLoader.invalidDaemonEnable(tmpHide)
                }
                "use_vpn_network" -> {
                    AppManager.mBlackBoxLoader.invalidUseVpnNetwork(tmpHide)
                }
                "disable_flag_secure" -> {
                    AppManager.mBlackBoxLoader.invalidDisableFlagSecure(tmpHide)
                }
            }

            toast(R.string.restart_module)
            return@setOnPreferenceChangeListener true
        }
    }
}
