package top.niunaijun.blackboxa.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import com.afollestad.materialdialogs.MaterialDialog
import com.afollestad.materialdialogs.input.input
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.bean.CloneInfo
import top.niunaijun.blackboxa.view.main.MainActivity
import top.niunaijun.blackboxa.view.main.ShortcutActivity

/** Home-screen shortcuts that always carry a proper logo. */
object ShortcutHelper {

    private const val SIZE = 192

    /** This app's own launcher logo as a bitmap. */
    fun appLogo(context: Context): Bitmap {
        val raw = BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher)
        return Bitmap.createScaledBitmap(raw, SIZE, SIZE, true)
    }

    /** The cloned app's own icon, falling back to the host phone's icon, then to our logo. */
    private fun appIcon(context: Context, clone: CloneInfo): Bitmap {
        clone.icon?.let { return it.toBitmap(SIZE, SIZE) }
        return try {
            BlackBoxCore.getPackageManager().getApplicationIcon(clone.packageName).toBitmap(SIZE, SIZE)
        } catch (e: Exception) {
            appLogo(context)
        }
    }

    /** App icon with a small badge of our logo so clones can be told apart from the original. */
    private fun badged(context: Context, base: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(Bitmap.createScaledBitmap(base, SIZE, SIZE, true), 0f, 0f, paint)
        val badge = (SIZE * 0.40f).toInt()
        val ring = SIZE * 0.025f
        val left = SIZE - badge - ring
        val top = SIZE - badge - ring
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(left + badge / 2f, top + badge / 2f, badge / 2f + ring, paint)
        val logo = Bitmap.createScaledBitmap(appLogo(context), badge, badge, true)
        canvas.drawBitmap(logo, left, top, paint)
        return out
    }

    fun pinClone(context: Context, clone: CloneInfo) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            toast(R.string.shortcut_unsupported)
            return
        }
        MaterialDialog(context).rounded().show {
            title(R.string.app_shortcut)
            input(hintRes = R.string.shortcut_name, prefill = clone.displayName) { _, text ->
                val label = text.toString().ifBlank { clone.displayName }
                val intent = Intent(context, ShortcutActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .putExtra("pkg", clone.packageName)
                    .putExtra("userId", clone.userId)
                val info = ShortcutInfoCompat.Builder(context, "clone_${clone.packageName}_${clone.userId}")
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIntent(intent)
                    .setIcon(IconCompat.createWithBitmap(badged(context, appIcon(context, clone))))
                    .build()
                ShortcutManagerCompat.requestPinShortcut(context, info, null)
                toast(R.string.folder_shortcut_added)
            }
            positiveButton(R.string.done)
            negativeButton(R.string.cancel)
        }
    }

    fun pinView(context: Context, id: String, label: String, sample: CloneInfo?, extras: Intent.() -> Unit) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            toast(R.string.shortcut_unsupported)
            return
        }
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
        intent.extras()
        val info = ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(label)
            .setLongLabel(label)
            .setIntent(intent)
            .setIcon(IconCompat.createWithBitmap(if (sample != null) badged(context, appIcon(context, sample)) else appLogo(context)))
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, info, null)
        toast(R.string.folder_shortcut_added)
    }
}
