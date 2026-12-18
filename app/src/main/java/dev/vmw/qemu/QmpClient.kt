package dev.vmw.qemu
import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream

class QmpClient(private val sockPath: String) : AutoCloseable {
    private var sock: LocalSocket? = null
    private lateinit var out: OutputStream
    private lateinit var inp: BufferedReader
    private val mutex = Mutex()
    val events = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)

    suspend fun connect(retries: Int = 80) = withContext(Dispatchers.IO) {
        repeat(retries) {
            try {
                val s = LocalSocket()
                s.connect(LocalSocketAddress(sockPath, LocalSocketAddress.Namespace.FILESYSTEM))
                sock = s; out = s.outputStream; inp = BufferedReader(InputStreamReader(s.inputStream))
                inp.readLine()
                out.write("{\"execute\":\"qmp_capabilities\"}\n".toByteArray()); out.flush(); inp.readLine()
                return@withContext
            } catch (e: Exception) { delay(250) }
        }
        error("QMP: не удалось подключиться")
    }

    suspend fun exec(cmd: String, args: JSONObject? = null): JSONObject = mutex.withLock {
        withContext(Dispatchers.IO) {
            val req = JSONObject().put("execute", cmd); if (args != null) req.put("arguments", args)
            out.write((req.toString() + "\n").toByteArray()); out.flush()
            var res: JSONObject? = null
            while (res == null) {
                val line = inp.readLine() ?: error("QMP закрыт")
                val j = JSONObject(line)
                if (j.has("event")) { events.tryEmit(j); continue }
                if (j.has("error")) error(j.getJSONObject("error").getString("desc"))
                res = j
            }
            res!!
        }
    }
    suspend fun hmp(cmd: String): String = exec("human-monitor-command", JSONObject().put("command-line", cmd)).optString("return")

    suspend fun powerdown() = exec("system_powerdown")
    suspend fun reset() = exec("system_reset")
    suspend fun pause() = exec("stop")
    suspend fun resume() = exec("cont")
    suspend fun quit() = exec("quit")

    suspend fun saveSnapshot(n: String) = hmp("savevm $n")
    suspend fun loadSnapshot(n: String) = hmp("loadvm $n")
    suspend fun deleteSnapshot(n: String) = hmp("delvm $n")
    suspend fun listSnapshots() = hmp("info snapshots")

    suspend fun changeIso(path: String) {
        runCatching { exec("blockdev-open-tray", JSONObject().put("id", "cdrom0").put("force", true)) }
        exec("blockdev-change-medium", JSONObject().put("id", "cdrom0").put("filename", path).put("format", "raw"))
        runCatching { exec("blockdev-close-tray", JSONObject().put("id", "cdrom0")) }
    }
    suspend fun ejectIso() { exec("eject", JSONObject().put("id", "cdrom0").put("force", true)) }

    suspend fun sendKeys(vararg keys: String) {
        val arr = JSONArray(keys.map { JSONObject().put("type", "qcode").put("data", it) })
        exec("send-key", JSONObject().put("keys", arr).put("hold-time", 100))
    }
    suspend fun ctrlAltDel() = sendKeys("ctrl", "alt", "delete")
    suspend fun altTab() = sendKeys("alt", "tab")
    suspend fun win() = sendKeys("meta_l")
    suspend fun altF4() = sendKeys("alt", "f4")
    suspend fun taskMgr() = sendKeys("ctrl", "shift", "esc")

    private suspend fun input(vararg ev: JSONObject) =
        exec("input-send-event", JSONObject().put("events", JSONArray(ev.toList())))
    suspend fun keyState(qcode: String, down: Boolean) = input(JSONObject().put("type", "key").put("data",
        JSONObject().put("down", down).put("key", JSONObject().put("type", "qcode").put("data", qcode))))
    suspend fun mouseRel(dx: Int, dy: Int) = input(
        JSONObject().put("type", "rel").put("data", JSONObject().put("axis", "x").put("value", dx)),
        JSONObject().put("type", "rel").put("data", JSONObject().put("axis", "y").put("value", dy)))
    suspend fun mouseBtn(button: String, down: Boolean) = input(JSONObject().put("type", "btn").put("data",
        JSONObject().put("down", down).put("button", button))) // left,right,middle,wheel-up,wheel-down
    suspend fun click(button: String) { mouseBtn(button, true); mouseBtn(button, false) }

    override fun close() { runCatching { sock?.close() } }
}
