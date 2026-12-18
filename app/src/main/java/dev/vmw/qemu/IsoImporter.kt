package dev.vmw.qemu
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

/** Копирует выбранный через SAF файл во внутреннее хранилище. Эмитит прогресс 0..100. Целевой файл: [target]. */
object FileImporter {
    fun destFor(ctx: Context, uri: Uri, sub: String, vmId: String): File {
        val n = (DocumentFile.fromSingleUri(ctx, uri)?.name ?: "file.bin").replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(ctx.filesDir, "$sub/$vmId/$n").also { it.parentFile!!.mkdirs() }
    }
    fun copy(ctx: Context, uri: Uri, dst: File): Flow<Int> = flow {
        val total = DocumentFile.fromSingleUri(ctx, uri)?.length() ?: -1L
        ctx.contentResolver.openInputStream(uri)!!.use { i -> dst.outputStream().use { o ->
            val buf = ByteArray(1 shl 20); var done = 0L; var last = -1
            while (true) {
                val n = i.read(buf); if (n < 0) break
                o.write(buf, 0, n); done += n
                val p = if (total > 0) (done * 100 / total).toInt() else 0
                if (p != last) { last = p; emit(p) }
            }
        } }
        emit(100)
    }.flowOn(Dispatchers.IO)
}
