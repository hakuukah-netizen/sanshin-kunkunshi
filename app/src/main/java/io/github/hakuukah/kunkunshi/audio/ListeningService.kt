package io.github.hakuukah.kunkunshi.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.hakuukah.kunkunshi.MainActivity
import io.github.hakuukah.kunkunshi.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * 聞き取り中だけ動くフォアグラウンドサービス。
 *
 * 動画アプリなど別の画面に切り替えても聞き取りを続けるために使う。音を扱うのは [MicListener] で、
 * このサービスは「聞き取り中」の通知・「止める」ボタンと、スマホの中の音を取り込む許可（MediaProjection）を持つ。
 *
 * 開始・終了の命令はすべて startService で送る。命令は届いた順に処理されるので、
 * 「始める前に止められて、フォアグラウンドにならないまま終わる」ことが起きない。
 */
class ListeningService : Service() {
    private var session: String? = null
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_SESSION)
        when (intent?.action) {
            ACTION_START -> handleStart(intent, id ?: return START_NOT_STICKY)
            ACTION_STOP -> {
                // 通知・小窓の「止める」。聞き取り中でなければ、このサービスを片付ける
                if (ListeningControl.activeSession.value != null) ListeningControl.requestStop()
                else shutdown()
            }
            ACTION_SHUTDOWN -> if (id == null || id == session) shutdown()
            else -> shutdown()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent, id: String) {
        session = id
        ensureChannel(this)
        val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        val media = resultData != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val type = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> 0
            media -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(this), type)
        } catch (e: Exception) {
            // 権限が取り消された、裏からは始められない、など
            ListeningControl.publish(ProjectionState.Failed(id))
            shutdown()
            return
        }
        if (!media) return
        // 画面は使わず、スマホで鳴っている音だけを使う。許可は1回の聞き取りだけ有効
        val p = runCatching {
            getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, 0), resultData!!)
        }.getOrNull()
        if (p == null) {
            ListeningControl.publish(ProjectionState.Failed(id))
            return
        }
        val cb = object : MediaProjection.Callback() {
            // 利用者が共有を止めた・画面をロックしたなど、システム側で止まったとき
            override fun onStop() = ListeningControl.requestStop()
        }
        p.registerCallback(cb, Handler(Looper.getMainLooper()))
        projection = p
        projectionCallback = cb
        ListeningControl.publish(ProjectionState.Ready(id, p))
    }

    private fun shutdown() {
        releaseProjection()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseProjection() {
        val p = projection ?: return
        projectionCallback?.let { p.unregisterCallback(it) }
        p.stop()
        projection = null
        projectionCallback = null
        ListeningControl.clearIfOwned(p)
    }

    override fun onDestroy() {
        releaseProjection()
        super.onDestroy()
    }

    /** スマホの中の音を取り込む許可の状態。どの聞き取りの分かを session で区別する。 */
    sealed interface ProjectionState {
        val session: String

        data class Failed(override val session: String) : ProjectionState
        data class Ready(override val session: String, val projection: MediaProjection) : ProjectionState
    }

    companion object {
        private const val CHANNEL_ID = "listening"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "io.github.hakuukah.kunkunshi.START_LISTENING"
        const val ACTION_STOP = "io.github.hakuukah.kunkunshi.STOP_LISTENING"
        private const val ACTION_SHUTDOWN = "io.github.hakuukah.kunkunshi.SHUTDOWN"
        private const val EXTRA_SESSION = "session"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"

        /**
         * 聞き取りを始める。アプリが前面にあるときに呼ぶ（裏からはマイク用のサービスを始められないため）。
         * スマホの中の音を取り込むときは、画面キャプチャの許可の結果を渡す。
         * @return この聞き取りの id
         */
        fun start(context: Context, resultCode: Int? = null, data: Intent? = null): String {
            val id = UUID.randomUUID().toString()
            ListeningControl.begin(id)
            val intent = Intent(context, ListeningService::class.java).setAction(ACTION_START).putExtra(EXTRA_SESSION, id)
            if (resultCode != null && data != null) {
                intent.putExtra(EXTRA_RESULT_CODE, resultCode).putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
            return id
        }

        /** 聞き取りを終える。開始の命令より後に処理されるので、安全に止められる。 */
        fun stop(context: Context, id: String) {
            ListeningControl.end(id)
            val intent = Intent(context, ListeningService::class.java).setAction(ACTION_SHUTDOWN).putExtra(EXTRA_SESSION, id)
            runCatching { context.startService(intent) }
        }

        /** 通知と小窓の「止める」ボタンから使う。 */
        fun stopIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 1,
            Intent(context, ListeningService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "聞き取り中", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "曲を聞き取っている間だけ表示します"
                    },
                )
            }
        }

        private fun buildNotification(context: Context): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_listening)
                .setContentTitle("聞き取り中")
                .setContentText("曲が終わったら「止めて工工四にする」を押してください。音は保存しません。")
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(0, "止めて工工四にする", stopIntent(context))
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}

/**
 * 聞き取りの状態を、サービス・通知・小窓と ViewModel の間で受け渡す。
 * 前の聞き取りの知らせが次の聞き取りに混ざらないよう、聞き取りごとの id で区別する。
 */
object ListeningControl {
    private val _activeSession = MutableStateFlow<String?>(null)
    val activeSession: StateFlow<String?> = _activeSession

    /** 「止める」が押された聞き取りの id。同じ id への2回目以降は意味を持たない。 */
    private val _stopRequested = MutableStateFlow<String?>(null)
    val stopRequested: StateFlow<String?> = _stopRequested

    private val _projection = MutableStateFlow<ListeningService.ProjectionState?>(null)
    val projection: StateFlow<ListeningService.ProjectionState?> = _projection

    @Synchronized
    fun begin(id: String) {
        _activeSession.value = id
        _stopRequested.value = null
        _projection.value = null
    }

    @Synchronized
    fun end(id: String) {
        if (_activeSession.value == id) _activeSession.value = null
    }

    /** いま聞き取り中のときだけ止める。終わった聞き取りへの遅れた知らせは無視する。 */
    @Synchronized
    fun requestStop() {
        _activeSession.value?.let { _stopRequested.value = it }
    }

    @Synchronized
    fun publish(state: ListeningService.ProjectionState) {
        if (state.session == _activeSession.value) _projection.value = state
    }

    @Synchronized
    fun clearIfOwned(p: MediaProjection) {
        val cur = _projection.value
        if (cur is ListeningService.ProjectionState.Ready && cur.projection === p) _projection.value = null
    }
}
