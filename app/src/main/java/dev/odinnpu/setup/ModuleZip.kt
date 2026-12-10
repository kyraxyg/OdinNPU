package dev.odinnpu.setup

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds the flashable module zip. The options become marker files the module's scripts read. */
object ModuleZip {
    const val OPT_SKEL = "opt_skel"
    const val OPT_SPOOF = "opt_spoof"

    fun build(files: Map<String, ByteArray>, skel: Boolean, spoof: Boolean, out: OutputStream) {
        val all = files.toSortedMap()
        if (skel) all[OPT_SKEL] = ByteArray(0)
        if (spoof) all[OPT_SPOOF] = ByteArray(0)
        ZipOutputStream(out).use { zip ->
            for ((name, data) in all) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }
}
