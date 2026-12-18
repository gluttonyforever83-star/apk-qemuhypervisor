package dev.vmw.qemu
import android.content.Context
import dev.vmw.data.Vm
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.File
import java.util.concurrent.TimeUnit

class QemuEngine(private val ctx: Context, val vm: Vm) {
    private val libDir = ctx.applicationInfo.nativeLibraryDir
    private val bin get() = "$libDir/libqemu_x86_64.so"
    private var proc: Process? = null
    var qmp: QmpClient? = null
    val log = MutableSharedFlow<String>(replay = 800, extraBufferCapacity = 800)
    val sock get() = "${ctx.filesDir}/qmp_${vm.id}.sock"
    private fun copyAssets(path: String, dst: File) {
        val list = ctx.assets.list(path) ?: return
        if (list.isEmpty()) { dst.parentFile?.mkdirs(); ctx.assets.open(path).use { i -> dst.outputStream().use { i.copyTo(it) } } }
        else { dst.mkdirs(); list.forEach { copyAssets("$path/$it", File(dst, it)) } }
    }
    /** Распаковывает BIOS/ROM-ы QEMU и OVMF из assets в filesDir (один раз). */
    private fun prepareShare(): File {
        val share = File(ctx.filesDir, "qemu-share"); val ok = File(share, ".done")
        if (!ok.exists()) { copyAssets("qemu-share", share); ok.writeText("1") }
        val fw = File(ctx.filesDir, "fw").also { it.mkdirs() }
        val code = File(fw, "OVMF_CODE.fd"); val vars = File(fw, "OVMF_VARS.fd")
        if (!code.exists()) File(share, "edk2-x86_64-code.fd").takeIf { it.exists() }?.copyTo(code)
        if (!vars.exists()) File(share, "edk2-i386-vars.fd").takeIf { it.exists() }?.copyTo(vars)
        return share
    }
    private fun args() = QemuArgs.build(vm, sock, File(ctx.filesDir, "fw"), prepareShare())
    fun commandLine() = QemuArgs.cliString(bin, args())

    suspend fun start(scope: CoroutineScope) {
        File(sock).delete()
        log.tryEmit("$ " + commandLine())
        val pb = ProcessBuilder(listOf(bin) + args()).directory(ctx.filesDir).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = libDir
        proc = pb.start()
        scope.launch(Dispatchers.IO) { proc!!.inputStream.bufferedReader().forEachLine { log.tryEmit(it) } }
        qmp = QmpClient(sock).also { it.connect() }
    }
    fun isAlive() = proc?.isAlive == true
    suspend fun waitExit(): Int = withContext(Dispatchers.IO) { proc?.waitFor() ?: -1 }

    suspend fun forceOff() {
        runCatching { withTimeout(3000) { qmp?.quit() } }
        val p = proc ?: return
        withContext(Dispatchers.IO) { if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly() }
        qmp?.close()
    }
    companion object {
        fun createQcow2(ctx: Context, path: String, sizeGb: Int): Pair<Int, String> {
            File(path).parentFile?.mkdirs()
            val p = ProcessBuilder("${ctx.applicationInfo.nativeLibraryDir}/libqemu_img.so", "create", "-f", "qcow2", path, "${sizeGb}G")
                .redirectErrorStream(true).start()
            val txt = p.inputStream.bufferedReader().readText(); return p.waitFor() to txt
        }
    }
}
