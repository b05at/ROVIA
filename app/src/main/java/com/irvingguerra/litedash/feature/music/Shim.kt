package com.irvingguerra.litedash.feature.music

import android.content.Context
import android.content.SharedPreferences

// ROVIA: das Wenige aus LiteDash, das die Radio-Treiber sonst noch brauchen, und die Auswahl des passenden Treibers.

data class BroadcastMeta(val title: String?, val artist: String?, val playing: Boolean?, val pkg: String?, val bluetooth: Boolean)

internal const val FACTORY_ANSWER_MS = 2_000L
internal fun yes(v: Boolean) = if (v) "ja" else "nein"
internal fun Context.hasPackage(pkg: String) = runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess

internal object Recipes {
    const val PROFILE = "profile"
    fun profile(number: Int?): String = if (number == null) PROFILE else "$PROFILE:$number"
    fun number(id: String): Int? = id.removePrefix("$PROFILE:").takeIf { it != id }?.toIntOrNull()?.takeIf { it in 1..0x7F }
}

internal object Radios {
    /** Der Treiber für dieses Gerät (Hengchen, NWD, TopWay) oder null. Nicht im Hauptfaden aufrufen. */
    fun pick(c: Context, store: SharedPreferences, onState: (BroadcastMeta) -> Unit, log: (String) -> Unit): FactoryRadio? = when {
        c.hasPackage(HcnRadio.PACKAGE) -> HcnRadio(c, onState, log)
        c.hasPackage(NwdRadio.PACKAGE) || c.hasPackage("com.nwd.radio.service") -> NwdRadio(c, onState, log)
        TopWayRadio.available -> TopWayRadio.openGuarded(store, onState, log)
        else -> null
    }
}
