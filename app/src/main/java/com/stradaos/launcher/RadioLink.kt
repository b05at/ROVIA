package com.stradaos.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.irvingguerra.litedash.feature.music.FactoryRadio
import com.irvingguerra.litedash.feature.music.Radios
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Verbindet die Oberfläche mit dem Tuner des Autoradios (Treiber aus LiteDash). Ein Tuner, also genau eine Verbindung. */
object RadioLink {
    interface Listener { fun onRadio() }

    private val ui = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<Listener>()
    private var radio: FactoryRadio? = null
    private var looking = false
    @JvmField var searched = false
    private val log = ArrayList<String>()

    @JvmStatic fun note(s: String) = synchronized(log) { if (log.size > 200) log.removeAt(0); log += SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + " " + s; Unit }
    @JvmStatic fun log(): String = synchronized(log) { log.joinToString("\n") }

    @JvmStatic fun start(c: Context, l: Listener) {
        if (l !in listeners) listeners += l
        val r = radio
        if (r != null) { if (!r.open) r.open(); r.refresh(); l.onRadio(); return }
        if (looking) return
        looking = true
        val app = c.applicationContext
        Thread({
            val r2 = try { Radios.pick(app, app.getSharedPreferences("radio", 0), { ui.post(::tell) }, ::note) } catch (e: Throwable) { note("Treiber: $e"); null }
            ui.post {
                looking = false
                searched = true
                if (r2 != null && try { r2.open() } catch (e: Throwable) { note("öffnen: $e"); false }) radio = r2
                app.getSharedPreferences("radio", 0).edit().putBoolean("works", radio != null).apply()
                note("Treiber: " + (radio?.tag ?: "keiner"))
                tell()
            }
        }, "Radio").start()
    }

    /** Nur zuhören, ohne den Tuner anzusprechen. */
    @JvmStatic fun listen(l: Listener) { if (l !in listeners) listeners += l }

    /** Verlässt die Seite: Der Ton läuft weiter, nur diese Ansicht hört nicht mehr zu. */
    @JvmStatic fun stop(l: Listener) { listeners -= l }

    private fun tell() { for (l in ArrayList(listeners)) l.onRadio() }

    @JvmStatic fun available() = radio?.open == true
    @JvmStatic fun driver(): String = radio?.tag.orEmpty()
    @JvmStatic fun station(): String? = radio?.station
    @JvmStatic fun name(): String = radio?.name.orEmpty()
    @JvmStatic fun on(): Boolean = radio?.on == true
    @JvmStatic fun next() { radio?.next() }
    @JvmStatic fun previous() { radio?.previous() }
    @JvmStatic fun play() { PlayerService.get()?.pause(true); radio?.takeAudio() }
    @JvmStatic fun pause() { radio?.releaseAudio(); tell() }
}
