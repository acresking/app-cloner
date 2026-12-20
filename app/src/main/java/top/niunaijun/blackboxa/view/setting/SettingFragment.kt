package top.niunaijun.blackboxa.view.setting

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.list.listItemsSingleChoice
import com.afollestad.materialdialogs.list.listItems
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
        findPreference<Preference>("backup")?.setOnPreferenceClickListener {
            startActivity(android.content.Intent(requireContext(), top.niunaijun.blackboxa.view.backup.BackupActivity::class.java))
            true
        }
        findPreference<Preference>("links")?.setOnPreferenceClickListener {
            val act = requireActivity() as androidx.appcompat.app.AppCompatActivity
            val items = listOf(
                getString(R.string.link_open) to top.niunaijun.blackboxa.util.Links.open(),
                getString(R.string.link_settings) to top.niunaijun.blackboxa.util.Links.settings(),
                getString(R.string.link_google) to top.niunaijun.blackboxa.util.Links.google(),
                getString(R.string.link_all) to top.niunaijun.blackboxa.util.Links.all(),
                getString(R.string.link_backup) to top.niunaijun.blackboxa.util.Links.backup()
            )
            MaterialDialog(act).rounded().show {
                title(R.string.links_title)
                listItems(items = items.map { "${it.first}\n${it.second}" }) { _, index, _ ->
                    top.niunaijun.blackboxa.util.Links.showDialog(act, items[index].first, items[index].second)
                }
                negativeButton(R.string.cancel)
            }
            true
        }
        findPreference<Preference>("gms_manager")?.setOnPreferenceClickListener {
            GmsManagerActivity.start(requireContext())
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
