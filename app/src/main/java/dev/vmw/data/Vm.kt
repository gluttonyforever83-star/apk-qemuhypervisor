package dev.vmw.data
import kotlinx.serialization.Serializable

@Serializable enum class VmStatus { Stopped, Running, Paused, Suspended }
@Serializable data class DiskCfg(val path: String, val format: String = "qcow2", val iface: String = "ide")
@Serializable data class PortFwd(val host: Int, val guest: Int, val proto: String = "tcp")
@Serializable data class Vm(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "New VM", val arch: String = "x86_64", val chipset: String = "pc",
    val uefi: Boolean = false, val cpus: Int = 2, val ramMb: Int = 2048,
    val disks: List<DiskCfg> = emptyList(), val isoPath: String? = null, val bootCdFirst: Boolean = true,
    val video: String = "std", val nic: String = "e1000", val fwd: List<PortFwd> = emptyList(),
    val sound: Boolean = false, val sharedDir: String? = null, val extra: String = "",
    val vncDisplay: Int = 1, val status: VmStatus = VmStatus.Stopped
) { val wsPort get() = 5700 + vncDisplay }
