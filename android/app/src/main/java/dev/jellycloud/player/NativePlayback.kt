package dev.jellycloud.player

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import dev.jellycloud.player.playback.PlayerActivity
import dev.jellycloud.player.playback.PlayerHost
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Wiedergabe ueber den gemeinsamen Player (android/player). Der Player oeffnet sofort mit dem Ladekreis und bittet um den ersten Plan ("start"); den
 * plant diese Huelle im Hintergrund beim Server (PlaybackPlanner, dazu naechste Folge und Abschnitte) und gibt ihn mit load(). Naechste Folge, andere
 * Spur und Rueckfall auf Transcode erbittet der Player ebenso. Zustand nur auf dem Hauptfaden; eine Antwort zaehlt nur fuer die juengste Bitte.
 */
object NativePlayback : PlayerHost {
    private class Run(val context: Context, val planner: PlaybackPlanner, var title: PlaybackTitle, var position: Long) {
        var fallback = false
        var sourceId: String? = null
        /** Naechste Folge und Abschnitte des laufenden Eintrags; gelten auch fuer einen neuen Plan desselben Eintrags (Spur, Transcode). */
        var extras: Extras? = null
        var task: Future<*>? = null
        var revision = 0
    }

    private val workers = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private var active: Run? = null

    /** refresh auf dem Hauptfaden, sobald die Meldungen des Players an Jellyfin raus sind (Fortschritt, Ende). */
    fun afterReports(refresh: () -> Unit) {
        PlayerActivity.afterReports { main.post { refresh() } }
    }

    fun start(activity: Activity, s: Session, item: Title) {
        if (activity.isFinishing || activity.isDestroyed || active != null || PlayerActivity.current() != null) return
        try {
            active = Run(activity.applicationContext, PlaybackPlanner(s),
                PlaybackTitle(item.id, item.name, item.type, item.durationMs), item.positionMs)
            PlayerActivity.setHost(this)
            // Nur Sitzung und Darstellung: ohne "url" oeffnet der Player sofort und fragt nach dem Plan
            val session = Bundle().apply {
                putString("authorization", s.authorization)
                putString("baseUrl", s.base)
                putString("deviceId", s.deviceId)
                putString("lang", Locale.getDefault().language)
                putLong("startMs", item.positionMs)
            }
            activity.startActivity(Intent(activity, PlayerActivity::class.java).putExtras(session))
        } catch (e: Exception) {
            active = null
            showError(activity, e)
        }
    }

    override fun request(kind: String, positionMs: Long, audioIndex: Int, subtitleIndex: Int): Boolean {
        val run = active ?: return false
        val first = kind == "start" || kind == "next"
        if (kind == "next") {
            run.title = run.extras?.next ?: return false
            run.fallback = false
            run.position = 0
            run.sourceId = null
            run.extras = null
        } else if (!first) {
            run.position = positionMs
            if (kind == "transcode") run.fallback = true
        }
        run.task?.cancel(true)
        val revision = ++run.revision
        val title = run.title
        val fallback = run.fallback
        val source = run.sourceId
        val start = run.position
        val known = run.extras
        val audio = audioIndex.takeUnless { first }
        val subtitle = subtitleIndex.takeUnless { first }
        run.task = workers.submit {
            // Naechste Folge und Abschnitte parallel zum Plan; ohne sie spielt der Player trotzdem
            val pending = if (first) workers.submit(Callable { runCatching { run.planner.extras(title) }.getOrNull() }) else null
            val result = runCatching {
                val plan = run.planner.plan(run.context, title, start, audio, subtitle, fallback, kind == "switch", source)
                plan to (pending?.get() ?: known)
            }
            main.post {
                if (run !== active || run.revision != revision) return@post
                val player = PlayerActivity.current() ?: return@post // schon zu: finished() raeumt auf
                result.fold(onSuccess = { (plan, extras) ->
                    run.sourceId = plan.getString("mediaSourceId")
                    run.fallback = !plan.getBoolean("canTranscode")
                    run.extras = extras
                    if (extras != null) {
                        plan.putString("next", extras.card?.toString())
                        plan.putString("segments", extras.segments.toString())
                    }
                    player.load(plan)
                }, onFailure = {
                    showError(player, it)
                    player.closeFromHost()
                })
            }
        }
        return true
    }

    override fun finished(positionMs: Long, durationMs: Long, ended: Boolean, error: String?, errorKind: String?) {
        val run = active ?: return
        active = null
        run.task?.cancel(true)
        if (!error.isNullOrBlank()) Toast.makeText(run.context, error, Toast.LENGTH_LONG).show()
    }

    private fun showError(activity: Activity, e: Throwable) {
        val text = if (e is PlaybackProblem) e.message else "Wiedergabe fehlgeschlagen. Prüfe die Verbindung zum Server."
        Toast.makeText(activity.applicationContext, text, Toast.LENGTH_LONG).show()
    }
}
