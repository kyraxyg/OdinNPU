package dev.odinnpu.setup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupTest {
    private val assets = File("src/main/assets/odinnpu")

    private fun rooted(vararg extra: Pair<String, String>) = Status(
        mapOf(
            "uid" to "0", "model" to "Odin3 Max", "soc" to "CQ8725S", "kernel" to Payload.KERNEL,
            "dt_node" to "yes", "cdsp" to "offline", "ko_loaded" to "no", "fastrpc" to "missing",
            "cdsprpcd" to "stopped", "old_script" to "no", "old_skel_mod" to "no",
        ) + extra,
    )

    private operator fun Status.plus(key: String) = Status(v + (key to "vendor_qdsp_device"))

    private fun List<StepView>.state(id: StepId) = first { it.id == id }.state

    private val gpu = Session(rootAsked = true, gpu = "Adreno (TM) 830 · OpenGL ES 3.2")

    @Test fun `module checksum and kernel agree in the app, the helper and the boot module`() {
        val ko = File(assets, "module/enable_cdsp_own.ko").readBytes()
        assertEquals(Payload.KO_SHA256, sha256(ko))
        for (script in listOf("odinnpu.sh", "module/npu-on.sh")) {
            val text = File(assets, script).readText()
            assertTrue(script, text.contains("KO_SHA=${Payload.KO_SHA256}"))
            assertTrue(script, text.contains("KERNEL=${Payload.KERNEL}"))
        }
        assertTrue(File(assets, "module/customize.sh").readText().contains("KERNEL=${Payload.KERNEL}"))
        assertTrue(File(assets, "module/module.prop").readText().contains("version=${Payload.MODULE_VERSION}\n"))
    }

    @Test fun `parses key value lines and ignores the rest`() {
        val v = parseValues("Magisk noise\nfastrpc=666 root:system\nmod_log=2026-12-09 NPU ON (x=1)\n=bad\nload=ok\n")
        assertEquals("666 root:system", v["fastrpc"])
        assertEquals("2026-12-09 NPU ON (x=1)", v["mod_log"])
        assertEquals("ok", v["load"])
        assertEquals(3, v.size)
    }

    @Test fun `zip holds the module files and only the chosen options`() {
        val files = mapOf("module.prop" to "id=odinnpu".toByteArray(), "META-INF/com/google/android/update-binary" to ByteArray(1))
        fun names(skel: Boolean, spoof: Boolean): Set<String> {
            val out = ByteArrayOutputStream()
            ModuleZip.build(files, skel, spoof, out)
            val zip = ZipInputStream(ByteArrayInputStream(out.toByteArray()))
            return generateSequence { zip.nextEntry?.name }.toSet()
        }
        assertEquals(files.keys + ModuleZip.OPT_SKEL, names(skel = true, spoof = false))
        assertEquals(files.keys + ModuleZip.OPT_SPOOF, names(skel = false, spoof = true))
    }

    @Test fun `wrong kernel blocks everything after it`() {
        val steps = evaluate(rooted("kernel" to "6.6.99-android15"), gpu)
        assertEquals(StepState.BLOCKED, steps.state(StepId.DEVICE))
        assertEquals(StepState.WAITING, steps.state(StepId.LOAD))
        assertEquals(StepState.WAITING, steps.state(StepId.INSTALL))
    }

    @Test fun `unknown chip is blocked even with the right kernel`() {
        assertEquals(StepState.BLOCKED, evaluate(rooted("soc" to "SM8650"), gpu).state(StepId.DEVICE))
    }

    @Test fun `on a fresh rooted device the NPU is turned on before anything is installed`() {
        val steps = evaluate(rooted(), gpu)
        assertEquals(StepState.DONE, steps.state(StepId.DEVICE))
        assertEquals(StepState.ACTION, steps.state(StepId.LOAD))
        assertEquals(StepState.WAITING, steps.state(StepId.ACCESS))
        assertEquals(StepState.WAITING, steps.state(StepId.INSTALL))
    }

    @Test fun `earlier manual installs are cleaned up before loading`() {
        val steps = evaluate(rooted("old_script" to "yes"), gpu)
        assertEquals(StepState.ACTION, steps.state(StepId.CLEANUP))
        assertEquals(StepState.WAITING, steps.state(StepId.LOAD))
    }

    @Test fun `module already loaded but NPU off asks for a restart instead of loading again`() {
        val steps = evaluate(rooted("ko_loaded" to "yes"), gpu)
        assertEquals(StepState.FAILED, steps.state(StepId.LOAD))
        assertTrue(steps.first { it.id == StepId.LOAD }.runnable)
    }

    @Test fun `install waits for a passing NPU test`() {
        val on = rooted("cdsp" to "running", "ko_loaded" to "yes", "fastrpc" to "666 root:system", "cdsprpcd" to "running")
        assertEquals(StepState.WAITING, evaluate(on, gpu).state(StepId.INSTALL))
        val tested = evaluate(on, gpu.copy(ping = true))
        assertEquals(StepState.ACTION, tested.state(StepId.INSTALL))
        assertEquals(StepState.WAITING, tested.state(StepId.REBOOT))
    }

    @Test fun `installed module waits for a restart, then shows done`() {
        val on = rooted("cdsp" to "running", "ko_loaded" to "yes", "fastrpc" to "666 root:system", "cdsprpcd" to "running")
        val pending = Status(on.v + ("mod_pending" to "yes"))
        assertEquals(StepState.ACTION, evaluate(pending, gpu.copy(ping = true)).state(StepId.REBOOT))
        val booted = Status(on.v + mapOf("mod_ver" to Payload.MODULE_VERSION, "mod_log" to "2026-12-10 NPU ON (fastrpc-cdsp crw-rw-rw-)"))
        val steps = evaluate(booted, gpu)
        assertEquals(StepState.DONE, steps.state(StepId.INSTALL))
        assertEquals(StepState.DONE, steps.state(StepId.REBOOT))
    }

    @Test fun `older odinnpu module is offered for replacement`() {
        val on = rooted("cdsp" to "running", "fastrpc" to "666 root:system", "cdsprpcd" to "running", "mod_ver" to "v1.0.0")
        assertEquals(StepState.ACTION, evaluate(on, gpu.copy(ping = true)).state(StepId.INSTALL))
    }

    @Test fun `crash guard shows as a failure, not as installed`() {
        val s = rooted("mod_ver" to Payload.MODULE_VERSION, "mod_disabled" to "yes", "mod_log" to "x last attempt did not finish -> module switched off")
        val steps = evaluate(s, gpu)
        assertTrue(s.crashGuardTripped)
        assertEquals(StepState.FAILED, steps.state(StepId.INSTALL))
        assertFalse(s.moduleCurrent)
    }

    @Test fun `a GPU other than Adreno 830 only warns`() {
        val steps = evaluate(rooted(), gpu.copy(gpu = "Mali-G720"))
        assertEquals(StepState.WARN, steps.state(StepId.GPU))
        assertEquals(StepState.ACTION, steps.state(StepId.LOAD))
    }

    @Test fun `without root only root is asked and nothing else runs`() {
        val steps = evaluate(Status(mapOf("soc" to "CQ8725S", "kernel" to Payload.KERNEL, "model" to "Odin3")), Session())
        assertEquals(StepState.ACTION, steps.state(StepId.ROOT))
        assertEquals(StepState.WAITING, steps.state(StepId.DEVICE))
        assertEquals(StepState.WAITING, steps.state(StepId.LOAD))
    }

    @Test fun `the NPU test runs from data local tmp, where the linker allows vendor libraries`() {
        val helper = File(assets, "odinnpu.sh").readText()
        val ping = helper.substringAfter("ping)").substringBefore(";;")
        assertTrue(ping.contains("cp \"\$2\" \$TMP/npu_ping"))
        assertTrue(ping.contains("\$TMP/npu_ping > \$TMP/ping.out"))
        assertTrue(helper.contains("TMP=/data/local/tmp/"))
    }

    @Test fun `QNN package checksum agrees in the app and the helper`() {
        assertTrue(File(assets, "odinnpu.sh").readText().contains("QNN_SHA=${Payload.QNN_SHA256}"))
    }

    @Test fun `the QNN package is optional and never blocks the boot module`() {
        val on = rooted("cdsp" to "running", "fastrpc" to "666 root:system", "cdsprpcd" to "running")
        val steps = evaluate(on, gpu.copy(ping = true))
        assertEquals(StepState.OPTIONAL, steps.state(StepId.QNN))
        assertTrue(steps.first { it.id == StepId.QNN }.runnable)
        assertEquals(StepState.ACTION, steps.state(StepId.INSTALL))
    }

    @Test fun `an installed QNN package shows as done and supplies the skel`() {
        val s = rooted("qnn_mod" to "yes", "mod_ver" to Payload.MODULE_VERSION, "skel_dst" to "yes")
        val steps = evaluate(s, gpu)
        assertEquals(StepState.DONE, steps.state(StepId.QNN))
        assertEquals(Msg(R.string.install_ok, listOf(Msg(R.string.skel_qnn))), steps.first { it.id == StepId.INSTALL }.msg)
    }

    @Test fun `the test reports whether apps can open the NPU`() {
        val on = rooted("cdsp" to "running", "fastrpc" to "666 root:system", "cdsprpcd" to "running", "pub_cdsprpc" to "yes")
        fun appMsg(open: Boolean) = evaluate(on, gpu.copy(ping = true, appOpen = open)).first { it.id == StepId.TEST }.msg.args.first()
        assertEquals(Msg(R.string.app_open_ok), appMsg(true))
        val denied = evaluate(on + "fastrpc_label", gpu.copy(ping = true, appOpen = false)).first { it.id == StepId.TEST }
        assertEquals(StepState.FAILED, denied.state)
        assertEquals(Msg(R.string.test_app_denied, listOf("vendor_qdsp_device")), denied.msg)
        // the boot module waits until apps can reach the NPU too
        assertEquals(StepState.WAITING, evaluate(on, gpu.copy(ping = true, appOpen = false)).first { it.id == StepId.INSTALL }.state)
    }

    @Test fun `the NPU test is never killed and a hang is reported`() {
        val ping = File(assets, "odinnpu.sh").readText().substringAfter("ping)").substringBefore(";;")
        assertFalse(Regex("""(^|[\s;(])kill\s""").containsMatchIn(ping))
        assertTrue(ping.contains("ping=hung"))
        val on = rooted("cdsp" to "running", "fastrpc" to "666 root:system", "cdsprpcd" to "running")
        val hung = pingHint("ping=hung", mapOf("ping" to "hung"), on)
        assertEquals(R.string.hint_hung, hung)
        val test = evaluate(on, gpu.copy(ping = false, pingHint = hung)).first { it.id == StepId.TEST }
        assertEquals(Msg(R.string.test_fail, listOf(Msg(R.string.hint_hung))), test.msg)
        val left = evaluate(Status(on.v + ("ping_running" to "yes")), gpu).first { it.id == StepId.TEST }
        assertEquals(StepState.FAILED, left.state)
    }

    @Test fun `known test failures get one sentence`() {
        val on = rooted("cdsp" to "running", "fastrpc" to "666 root:system", "cdsprpcd" to "running")
        assertEquals(R.string.hint_skel, pingHint("open failed 0x80000406", mapOf("ping_rc" to "1", "ping_err" to "0x80000406"), on))
        assertEquals(R.string.hint_namespace, pingHint("is not accessible for the namespace", mapOf("ping_rc" to "2"), on))
        assertEquals(R.string.hint_gate, pingHint("", mapOf("ping_rc" to "1"), rooted("cdsp" to "running", "gate" to "closed")))
        assertEquals(R.string.hint_cdsp_down, pingHint("", mapOf("ping_rc" to "1"), rooted("cdsp" to "crashed")))
        assertEquals(R.string.empty, pingHint("something new", mapOf("ping_rc" to "1"), on))
    }

    @Test fun `a crashed or stopped CDSP with the module loaded offers the experimental restart`() {
        for (state in listOf("crashed", "offline")) {
            val s = rooted("ko_loaded" to "yes", "cdsp" to state)
            assertTrue(s.canRestart)
            assertEquals(Msg(R.string.load_restart, listOf(state)), evaluate(s, gpu).first { it.id == StepId.LOAD }.msg)
        }
        assertFalse(rooted("ko_loaded" to "no", "cdsp" to "offline").canRestart)
        assertFalse(rooted("ko_loaded" to "yes", "cdsp" to "running").canRestart)
        val restart = File(assets, "odinnpu.sh").readText().substringAfter("restart)").substringBefore("\n  ;;")
        assertTrue(restart.contains("recover"))
    }

    @Test fun `diagnostics are read from the status output`() {
        val s = rooted("gate" to "open", "dmesg_up" to "yes", "dmesg_rpmsg" to "no", "rp_recovery" to "disabled", "mem_avail_mb" to "5120")
        assertEquals("open", s.gate)
        assertTrue(s.dmesgUp)
        assertFalse(s.dmesgRpmsg)
        assertEquals("disabled", s.recovery)
        assertEquals(5120, s.memAvailMb)
        assertEquals("unknown", rooted().gate)
        val status = File(assets, "odinnpu.sh").readText().substringAfter("status)").substringBefore(";;")
        for (key in listOf("gate", "dmesg_up", "dmesg_rpmsg", "dmesg_crash", "rp_recovery", "rp_firmware", "mem_avail_mb", "ping_running")) {
            assertTrue(key, status.contains("echo \"$key="))
        }
    }

    @Test fun `SELinux rules cover every app domain and the Odin 3 label`() {
        val rule = File(assets, "module/sepolicy.rule").readText()
        assertTrue(rule.contains("allow untrusted_app_all vendor_qdsp_device chr_file"))
        assertTrue(rule.contains("allowxperm untrusted_app_all vendor_qdsp_device chr_file ioctl"))
        assertFalse(Regex("""allow untrusted_app """).containsMatchIn(rule))
        for (script in listOf("odinnpu.sh", "module/npu-on.sh")) {
            val text = File(assets, script).readText()
            assertTrue(script, text.contains("stat -c %C"))
            assertTrue(script, text.contains("allow untrusted_app_all \$t chr_file"))
            assertTrue(script, text.contains("allowxperm untrusted_app_all \$t chr_file ioctl 0x0000-0xffff"))
        }
        assertTrue(File(assets, "odinnpu.sh").readText().contains("policy) policy ;;"))
    }
}
