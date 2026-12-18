package dev.vmw.service
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.content.ContextCompat
import dev.vmw.data.VmStatus
import dev.vmw.data.VmStore
import dev.vmw.qemu.QemuEngine
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

class VmService : Service() {
    companion object {
        val engines = ConcurrentHashMap<String, QemuEngine>()
        const val CH = "vm"
        fun start(c: Context, id: String) = ContextCompat.startForegroundService(c, Intent(c, VmService::class.java).setAction("START").putExtra("id", id))
        fun cmd(c: Context, id: String, a: String) = c.startService(Intent(c, VmService::class.java).setAction(a).putExtra("id", id))
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        val id = i?.getStringExtra("id") ?: return START_NOT_STICKY
        val store = VmStore(this)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Виртуальные машины", NotificationManager.IMPORTANCE_LOW))
        when (i.action) {
            "START" -> {
                val vm = store.get(id) ?: return START_NOT_STICKY
                if (engines.containsKey(id)) return START_NOT_STICKY
                startForeground(1, notif(vm.name, id), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                val e = QemuEngine(this, vm); engines[id] = e
                scope.launch {
                    store.setStatus(id, VmStatus.Running)
                    runCatching { e.start(this) }.onFailure { e.log.tryEmit("ERR: ${it.message}") }
                    e.waitExit()
                    store.setStatus(id, VmStatus.Stopped); engines.remove(id)
                    if (engines.isEmpty()) stopSelf()
                }
            }
            "PAUSE" -> scope.launch { engines[id]?.qmp?.let { q ->
                if (store.get(id)?.status == VmStatus.Paused) { q.resume(); store.setStatus(id, VmStatus.Running) }
                else { q.pause(); store.setStatus(id, VmStatus.Paused) } } }
            "RESET" -> scope.launch { runCatching { engines[id]?.qmp?.reset() } }
            "OFF" -> scope.launch { runCatching { engines[id]?.qmp?.powerdown() } }
            "KILL" -> scope.launch { engines[id]?.forceOff() }
        }
        return START_NOT_STICKY
    }
    private fun pi(a: String, id: String) = PendingIntent.getService(this, (a + id).hashCode(),
        Intent(this, VmService::class.java).setAction(a).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun act(t: String, p: PendingIntent) = Notification.Action.Builder(null, t, p).build()
    private fun notif(name: String, id: String) = Notification.Builder(this, CH)
        .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("ВМ работает: $name").setOngoing(true)
        .addAction(act("Пауза", pi("PAUSE", id))).addAction(act("Сброс", pi("RESET", id))).addAction(act("Выключить", pi("OFF", id))).build()
    override fun onDestroy() { runBlocking { engines.values.forEach { it.forceOff() } }; scope.cancel(); super.onDestroy() }
}
