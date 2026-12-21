package com.fuoconerow.shadowmusic.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.service.media.MediaBrowserService
import com.fuoconerow.shadowmusic.MainActivity
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.Settings
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.YtMusic

/**
 * Tiene viva la riproduzione in background e mostra la notifica con i controlli.
 * La MediaSession porta gli stessi controlli su schermata di blocco, cuffie Bluetooth e auto.
 *
 * È anche il "media browser" per Android Auto (classe del sistema, nessuna libreria):
 * in auto si sfogliano Preferiti, Fast Picks, Recently played e le playlist, si cerca con
 * la voce e si vede la coda.
 */
class PlayerService : MediaBrowserService() {

    private lateinit var session: MediaSession
    private lateinit var manager: NotificationManager
    private var cover: Bitmap? = null
    private var coverFor: String? = null
    private var foreground = false
    private val listener: () -> Unit = { update() }

    override fun onCreate() {
        super.onCreate()
        // Android può ricreare il servizio in un processo nuovo, senza che l'app sia aperta
        // (es. per avvisarlo che l'app è stata chiusa dalle recenti): il motore audio va
        // preparato anche qui, altrimenti il primo comando lo trova vuoto e l'app va in crash.
        Playback.init(this)
        Settings.init(this)
        Library.init(this) // in auto il servizio può partire senza che l'app sia aperta
        manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_playback), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        session = MediaSession(this, "ShadowMusic").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Playback.resume()
                override fun onPause() = Playback.pause()
                override fun onSkipToNext() = Playback.next()
                override fun onSkipToPrevious() = Playback.previous()
                override fun onSeekTo(pos: Long) = Playback.seekTo(pos.toInt())
                override fun onStop() = Playback.stop()
                override fun onPlayFromMediaId(mediaId: String?, extras: android.os.Bundle?) = playFromId(mediaId)
                override fun onPlayFromSearch(query: String?, extras: android.os.Bundle?) = playFromSearch(query)
                override fun onSkipToQueueItem(id: Long) = Playback.playAt(id.toInt())
            })
            setSessionActivity(openApp())
            isActive = true
        }
        sessionToken = session.sessionToken
        Playback.addListener(listener)
    }

    // ---- Android Auto: cosa si può sfogliare ----

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: android.os.Bundle?): BrowserRoot? =
        // solo Android Auto, l'assistente e il sistema: le altre app non vedono la libreria
        if (clientPackageName in ALLOWED || clientPackageName == packageName) BrowserRoot(ROOT, null) else null

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        if (parentId == ROOT) {
            result.sendResult(autoLists().mapTo(ArrayList()) { p ->
                browsable(p.id, p.name, getString(R.string.songs_count, p.songs.size))
            })
            return
        }
        val list = Library.get(parentId)
        result.sendResult(list?.songs?.take(MAX_ITEMS)?.mapIndexedTo(ArrayList()) { i, s ->
            MediaBrowser.MediaItem(description("${list.id}/$i", s.title, s.artists), MediaBrowser.MediaItem.FLAG_PLAYABLE)
        } ?: ArrayList())
    }

    /** Le liste mostrate in auto: le predefinite non vuote e quelle dell'utente. */
    private fun autoLists() = (listOf(Library.favorites, Library.fast, Library.recent) + Library.custom)
        .filter { it.songs.isNotEmpty() }

    private fun browsable(id: String, title: String, subtitle: String) =
        MediaBrowser.MediaItem(description(id, title, subtitle), MediaBrowser.MediaItem.FLAG_BROWSABLE)

    private fun description(id: String, title: String, subtitle: String?) =
        MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle).build()

    /** "listaId/indice": la lista parte da quel brano e prosegue con quelli sotto. */
    private fun playFromId(mediaId: String?) {
        val (listId, index) = mediaId?.split('/', limit = 2)?.takeIf { it.size == 2 } ?: return
        val list = Library.get(listId) ?: return
        Playback.playList(list.songs, index.toIntOrNull() ?: 0, source = list.name)
    }

    /** Ricerca vocale ("metti … su Shadow Music"); senza parole: i Preferiti in ordine casuale. */
    private fun playFromSearch(query: String?) {
        if (query.isNullOrBlank()) {
            Playback.playList(Library.favorites.songs, 0, shuffled = true, source = Library.favorites.name)
            return
        }
        Net.io.execute {
            val song = runCatching { YtMusic.searchSongs(query).items.firstOrNull() }.getOrNull()
            Net.main.post { song?.let { Playback.play(it) } }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Playback.toggle()
            ACTION_NEXT -> Playback.next()
            ACTION_PREV -> Playback.previous()
            ACTION_STOP -> {
                Playback.stop()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        update()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // app chiusa dalle recenti: se suona e l'impostazione lo consente, continua in sottofondo
        val keep = Settings.keepPlayingOnClose && Playback.state == Playback.State.PLAYING
        if (keep) return
        Playback.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        manager.cancel(NOTIFICATION_ID) // anche la notifica "in pausa", che non è legata al servizio
        stopSelf()
        // l'utente ha scelto di chiudere tutto: l'app termina davvero
        if (!Settings.keepPlayingOnClose) android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun onDestroy() {
        Playback.removeListener(listener)
        session.release()
        super.onDestroy()
    }

    private fun update() {
        val song = Playback.current ?: return
        val state = Playback.state
        if (state == Playback.State.IDLE) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
            return
        }

        // radio: il brano in onda come titolo e la stazione sotto
        val onAir = Playback.nowPlaying.takeIf { song.isRadio }

        // copertina grande, scaricata una volta per brano
        val coverUrl = song.bigThumb
        if (coverUrl != coverFor) {
            coverFor = coverUrl
            cover = null
            Images.fetch(coverUrl) { bmp ->
                if (coverFor == coverUrl) {
                    cover = bmp
                    update()
                }
            }
        }

        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, onAir ?: song.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, if (onAir != null) song.title else song.artists)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, Playback.duration.toLong())
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
                .build(),
        )
        val playing = state == Playback.State.PLAYING
        updateQueue()
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or
                        PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH or
                        PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM,
                )
                .setActiveQueueItemId(Playback.index.toLong())
                .setState(
                    when (state) {
                        Playback.State.PLAYING -> PlaybackState.STATE_PLAYING
                        Playback.State.LOADING -> PlaybackState.STATE_BUFFERING
                        else -> PlaybackState.STATE_PAUSED
                    },
                    Playback.position.toLong(),
                    if (playing) 1f else 0f,
                )
                .build(),
        )

        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(onAir ?: song.title)
            .setContentText(if (onAir != null) song.title else song.artists)
            .setLargeIcon(cover)
            .setContentIntent(openApp())
            .setDeleteIntent(action(ACTION_STOP))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .addAction(Notification.Action.Builder(icon(R.drawable.ic_prev), getString(R.string.previous), action(ACTION_PREV)).build())
            .addAction(
                Notification.Action.Builder(
                    icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                    getString(if (playing) R.string.pause else R.string.play),
                    action(ACTION_TOGGLE),
                ).build(),
            )
            .addAction(Notification.Action.Builder(icon(R.drawable.ic_next), getString(R.string.next), action(ACTION_NEXT)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()

        // anche durante un salto automatico: perso il primo piano, da background non si riprende
        if (playing || state == Playback.State.LOADING || Playback.autoAdvancing) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                foreground = true
            } catch (_: Exception) {
                // Android può negarlo se avviato dal background: la notifica resta comunque
                manager.notify(NOTIFICATION_ID, notification)
            }
        } else {
            // in pausa: la notifica resta ma si può scorrere via (e chiude il servizio)
            if (foreground) stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    /** La coda, visibile in auto (al massimo 100 brani); aggiornata solo quando cambia. */
    private var queueSignature = 0
    private fun updateQueue() {
        val q = Playback.queue
        val sig = q.size * 31 + (q.firstOrNull()?.videoId?.hashCode() ?: 0) + (q.lastOrNull()?.videoId?.hashCode() ?: 0) * 17
        if (sig == queueSignature) return
        queueSignature = sig
        session.setQueue(q.take(MAX_ITEMS).mapIndexed { i, s ->
            MediaSession.QueueItem(description(s.videoId, s.title, s.artists), i.toLong())
        })
        session.setQueueTitle(Playback.source)
    }

    private fun icon(res: Int) = Icon.createWithResource(this, res)

    private fun action(name: String): PendingIntent = PendingIntent.getService(
        this, name.hashCode(), Intent(this, PlayerService::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val CHANNEL = "playback"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_TOGGLE = "toggle"
        private const val ACTION_NEXT = "next"
        private const val ACTION_PREV = "prev"
        private const val ACTION_STOP = "stop"
        private const val ROOT = "root"
        private const val MAX_ITEMS = 100
        /** Chi può sfogliare la libreria: Android Auto, l'assistente Google, il sistema. */
        private val ALLOWED = setOf(
            "com.google.android.projection.gearhead",
            "com.google.android.googlequicksearchbox",
            "com.google.android.carassistant",
            "com.android.systemui",
            "com.google.android.autosimulator",
        )

        fun start(context: Context) {
            // può essere rifiutato se l'app è in background senza servizio attivo: in quel caso
            // la riproduzione continua comunque finché Android non chiude l'app
            runCatching { context.startForegroundService(Intent(context, PlayerService::class.java)) }
        }
    }
}
