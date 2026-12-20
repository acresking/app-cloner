package top.niunaijun.blackboxa.view.main

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.util.Links
import top.niunaijun.blackboxa.util.toast
import top.niunaijun.blackboxa.view.backup.BackupActivity
import top.niunaijun.blackboxa.view.gms.GmsManagerActivity
import top.niunaijun.blackboxa.view.setting.SettingActivity

/** Opens an appcloner:// link (see [Links]). Has no screen of its own. */
class LinkActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (val t = Links.parse(intent?.data)) {
            is Links.Target.Clone -> { launchClone(t); return }
            Links.Target.Settings -> startActivity(Intent(this, SettingActivity::class.java))
            Links.Target.Google -> GmsManagerActivity.start(this)
            Links.Target.Backup -> startActivity(Intent(this, BackupActivity::class.java))
            Links.Target.All -> openMain(null, true)
            is Links.Target.Folder -> openMain(t.name, false)
            else -> openMain(null, false)
        }
        finish()
    }

    private fun openMain(folder: String?, all: Boolean) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_FOLDER, folder ?: "")
                .putExtra(MainActivity.EXTRA_ALL, all)
        )
    }

    private fun launchClone(t: Links.Target.Clone) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val core = BlackBoxCore.get()
                    core.isInstalled(t.pkg, t.userId) && core.launchApk(t.pkg, t.userId)
                } catch (e: Throwable) { false }
            }
            if (!ok) {
                // The clone is gone (deleted, or a link from another phone): show where it was.
                toast(R.string.link_clone_missing)
                openMain(t.folder, false)
            }
            finish()
        }
    }
}
