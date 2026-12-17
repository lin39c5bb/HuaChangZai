package cn.huachangzai.app

import android.app.*
import android.content.Intent
import android.os.PowerManager
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

// The service and recreated activities must share one microphone and one conversation.
class VoiceApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    var currentCall: ConversationViewModel? = null
}

class VoiceCallService : Service() {
    private val owner get() = application as VoiceApplication
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = owner.currentCall
        if (intent?.action == "hangup" || model == null) {
            model?.hangUp()
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("voice", "语音通话", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, VoiceCallService::class.java)
            .setAction("hangup"), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "voice")
            .setSmallIcon(android.R.drawable.ic_menu_call).setContentTitle("话常在 · 通话中")
            .setContentText("点这里返回通话").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "挂断", stop).build()).build()
        try {
            startForeground(42, notification)
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                "HuaChangZai:call").also { it.acquire(2 * 60 * 60 * 1000L) }
        } catch (_: RuntimeException) {
            model.backgroundUnavailable()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        owner.currentCall?.hangUp()
        stopSelf()
    }

    override fun onDestroy() {
        wake?.takeIf { it.isHeld }?.release()
        owner.currentCall?.backgroundUnavailable()
        super.onDestroy()
    }
}
