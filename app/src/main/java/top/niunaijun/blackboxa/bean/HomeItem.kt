package top.niunaijun.blackboxa.bean

import android.graphics.drawable.Drawable

/** One tile on the home screen: either a folder or a single clone. */
sealed class HomeItem {
    data class Folder(val name: String, val count: Int, val previews: List<Drawable?>) : HomeItem()
    data class Clone(val info: CloneInfo) : HomeItem()
}
