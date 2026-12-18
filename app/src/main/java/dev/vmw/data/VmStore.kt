package dev.vmw.data
import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class VmStore(private val ctx: Context) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val file get() = File(ctx.filesDir, "vms.json")
    @Synchronized fun all(): List<Vm> = runCatching { json.decodeFromString<List<Vm>>(file.readText()) }.getOrDefault(emptyList())
    @Synchronized private fun write(l: List<Vm>) { file.writeText(json.encodeToString(l)) }
    fun get(id: String) = all().firstOrNull { it.id == id }
    @Synchronized fun save(vm: Vm) { write(all().filter { it.id != vm.id } + vm) }
    @Synchronized fun setStatus(id: String, s: VmStatus) { get(id)?.let { save(it.copy(status = s)) } }
    @Synchronized fun delete(id: String) {
        write(all().filter { it.id != id })
        File(ctx.filesDir, "iso/$id").deleteRecursively(); File(ctx.filesDir, "disks/$id").deleteRecursively()
    }
    @Synchronized fun clone(id: String): Vm? {
        val src = get(id) ?: return null
        val n = src.copy(id = java.util.UUID.randomUUID().toString(), name = src.name + " (копия)", status = VmStatus.Stopped,
            vncDisplay = (all().maxOfOrNull { it.vncDisplay } ?: 0) + 1)
        val dd = File(ctx.filesDir, "disks/${n.id}").also { it.mkdirs() }
        val disks = src.disks.map { d -> val f = File(d.path)
            if (f.exists() && f.absolutePath.startsWith(ctx.filesDir.absolutePath)) {
                val t = File(dd, f.name); f.copyTo(t, true); d.copy(path = t.path) } else d }
        val r = n.copy(disks = disks); save(r); return r
    }
    fun exportJson(id: String) = get(id)?.let { json.encodeToString(it) }
    @Synchronized fun importJson(text: String): Vm {
        val v = json.decodeFromString<Vm>(text).copy(id = java.util.UUID.randomUUID().toString(), status = VmStatus.Stopped)
        save(v); return v
    }
    fun nextDisplay() = (all().maxOfOrNull { it.vncDisplay } ?: 0) + 1
}
