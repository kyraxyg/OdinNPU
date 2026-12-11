package dev.odinnpu.setup

import androidx.annotation.StringRes

/** What the device reports. Built from `odinnpu.sh status` (root) on top of what an app can read without root. */
data class Status(val v: Map<String, String>) {
    private fun yes(key: String) = v[key] == "yes"
    val rooted get() = v["uid"] == "0"
    val model get() = v["model"].orEmpty()
    val soc get() = v["soc"].orEmpty()
    val kernel get() = v["kernel"].orEmpty()
    val chipOk get() = soc in Payload.CHIPS
    val kernelOk get() = kernel == Payload.KERNEL
    val dtNodeKnown get() = v.containsKey("dt_node")
    val dtNode get() = yes("dt_node")
    val cdsp get() = v["cdsp"] ?: "?"
    val npuOn get() = cdsp == "running"
    val koLoaded get() = yes("ko_loaded")
    val fastrpc get() = v["fastrpc"].orEmpty()
    val fastrpcOpen get() = fastrpc.startsWith("666")
    /** SELinux type of /dev/fastrpc-cdsp; vendor_qdsp_device on the Odin 3. */
    val fastrpcLabel get() = v["fastrpc_label"].orEmpty()
    val cdsprpcdRunning get() = v["cdsprpcd"] == "running"
    val selinux get() = v["selinux"].orEmpty()
    val rootManager get() = v["root"].orEmpty()
    val modVersion get() = v["mod_ver"].orEmpty()
    val modPending get() = yes("mod_pending")
    val modDisabled get() = yes("mod_disabled")
    val modRemove get() = yes("mod_remove")
    val modLog get() = v["mod_log"].orEmpty()
    val modSkel get() = yes("mod_skel")
    val skelSrc get() = yes("skel_src")
    val skelDst get() = yes("skel_dst")
    val oldScript get() = yes("old_script")
    val oldSkelModule get() = yes("old_skel_mod")
    val cdsprpcPublic get() = yes("pub_cdsprpc")
    val qnnModule get() = yes("qnn_mod")
    val qnnPending get() = yes("qnn_pending")

    // read-only diagnostics
    /** open, closed or unknown: what the FastRPC driver logged about the "part defective" fuse gate. */
    val gate get() = v["gate"] ?: "unknown"
    val gateLine get() = v["gate_line"].orEmpty()
    val dmesgUp get() = yes("dmesg_up")
    val dmesgRpmsg get() = yes("dmesg_rpmsg")
    val dmesgCrash get() = yes("dmesg_crash")
    val recovery get() = v["rp_recovery"].orEmpty()
    val firmware get() = v["rp_firmware"].orEmpty()
    val memAvailMb get() = v["mem_avail_mb"]?.toIntOrNull()
    val pingRunning get() = yes("ping_running")
    /** The CDSP exists but is stopped or crashed: the experimental restart may bring it back. */
    val canRestart get() = koLoaded && (cdsp == "offline" || cdsp == "crashed")

    /** The module's crash guard switched it off after a boot that never finished loading. */
    val crashGuardTripped get() = modDisabled && modLog.contains("did not finish")
    val moduleCurrent get() = modPending || (modVersion == Payload.MODULE_VERSION && !modDisabled && !modRemove)
    val bootedWithModule get() = modVersion == Payload.MODULE_VERSION && !modPending &&
        (modLog.contains("NPU ON") || modLog.contains("NPU already ON"))
}

enum class StepId(@StringRes val title: Int) {
    DEVICE(R.string.step_device),
    GPU(R.string.step_gpu),
    ROOT(R.string.step_root),
    CLEANUP(R.string.step_cleanup),
    PAYLOAD(R.string.step_payload),
    LOAD(R.string.step_load),
    ACCESS(R.string.step_access),
    TEST(R.string.step_test),
    QNN(R.string.step_qnn),
    INSTALL(R.string.step_install),
    REBOOT(R.string.step_reboot),
}

/** OPTIONAL: offered, never required, skipped by "run all". */
enum class StepState { DONE, ACTION, OPTIONAL, WAITING, RUNNING, WARN, FAILED, BLOCKED }

/** A string resource and its arguments; an argument that is itself a [Msg] is resolved too. */
data class Msg(@StringRes val res: Int, val args: List<Any> = emptyList())

data class StepView(val id: StepId, val state: StepState, val msg: Msg) {
    /** The step has something for the app to do now. */
    val runnable get() = state == StepState.ACTION || state == StepState.FAILED || state == StepState.WARN && id == StepId.LOAD ||
        state == StepState.OPTIONAL
}

/** Session facts that the device does not keep. */
data class Session(
    val rootAsked: Boolean = false,
    val payloadOk: Boolean = true,
    val gpu: String = "",
    val ping: Boolean? = null,
    /** Why the test failed, in one sentence; [R.string.empty] when nothing is known. */
    @StringRes val pingHint: Int = R.string.empty,
    /** This app could open /dev/fastrpc-cdsp, as AI apps do. */
    val appOpen: Boolean? = null,
    val loadInterrupted: Boolean = false,
    val running: StepId? = null,
)

/** Works out every step's state. A step waits until the ones it depends on are done. */
fun evaluate(s: Status, session: Session): List<StepView> {
    val out = ArrayList<StepView>()
    fun add(id: StepId, state: StepState, msg: Msg) {
        out += StepView(id, if (session.running == id) StepState.RUNNING else state, msg)
    }
    fun done(id: StepId) = out.firstOrNull { it.id == id }?.state.let { it == StepState.DONE || it == StepState.WARN && id == StepId.GPU }

    // 1. device: chip, exact kernel, CDSP node
    when {
        !s.chipOk -> add(StepId.DEVICE, StepState.BLOCKED, Msg(R.string.device_bad_chip, listOf(s.soc.ifEmpty { "?" })))
        !s.kernelOk -> add(StepId.DEVICE, StepState.BLOCKED, Msg(R.string.device_bad_kernel, listOf(s.kernel, Payload.KERNEL)))
        s.dtNodeKnown && !s.dtNode -> add(StepId.DEVICE, StepState.BLOCKED, Msg(R.string.device_no_node))
        !s.dtNodeKnown -> add(StepId.DEVICE, StepState.WAITING, Msg(R.string.device_partial, listOf(s.model, s.soc, s.kernel)))
        else -> add(StepId.DEVICE, StepState.DONE, Msg(R.string.device_ok, listOf(s.model, s.soc, s.kernel)))
    }
    // 2. GPU: informational, only warns
    when {
        session.gpu.isEmpty() -> add(StepId.GPU, StepState.WAITING, Msg(R.string.gpu_reading))
        Gpu.isAdreno830(session.gpu) -> add(StepId.GPU, StepState.DONE, Msg(R.string.plain, listOf(session.gpu)))
        else -> add(StepId.GPU, StepState.WARN, Msg(R.string.gpu_unexpected, listOf(session.gpu)))
    }
    // 3. root
    when {
        s.rooted -> add(StepId.ROOT, StepState.DONE, Msg(R.string.root_ok, listOf(s.rootManager, s.selinux)))
        session.rootAsked -> add(StepId.ROOT, StepState.FAILED, Msg(R.string.root_denied))
        else -> add(StepId.ROOT, StepState.ACTION, Msg(R.string.root_ask))
    }
    val base = done(StepId.DEVICE) && s.rooted
    // 4. leftovers of manual installs
    when {
        !s.rooted -> add(StepId.CLEANUP, StepState.WAITING, Msg(R.string.needs_root))
        s.oldScript || s.oldSkelModule -> add(
            StepId.CLEANUP, StepState.ACTION,
            Msg(R.string.cleanup_found, listOf(listOfNotNull(
                "service.d/enable-cdsp.sh".takeIf { s.oldScript },
                "modules/npu_htp_skel".takeIf { s.oldSkelModule },
            ).joinToString(", "))),
        )
        else -> add(StepId.CLEANUP, StepState.DONE, Msg(R.string.cleanup_none))
    }
    // 5. embedded kernel module intact
    if (session.payloadOk) add(StepId.PAYLOAD, StepState.DONE, Msg(R.string.payload_ok, listOf(Payload.KO_SHA256.take(12))))
    else add(StepId.PAYLOAD, StepState.BLOCKED, Msg(R.string.payload_bad))
    val ready = base && done(StepId.CLEANUP) && session.payloadOk
    // 6. NPU on now (until restart)
    when {
        s.npuOn -> add(StepId.LOAD, StepState.DONE, Msg(R.string.load_on))
        !ready -> add(StepId.LOAD, StepState.WAITING, Msg(R.string.waiting))
        s.canRestart -> add(StepId.LOAD, StepState.FAILED, Msg(R.string.load_restart, listOf(s.cdsp)))
        s.koLoaded -> add(StepId.LOAD, StepState.FAILED, Msg(R.string.load_stuck, listOf(s.cdsp)))
        session.loadInterrupted -> add(StepId.LOAD, StepState.WARN, Msg(R.string.load_interrupted))
        else -> add(StepId.LOAD, StepState.ACTION, Msg(R.string.load_off, listOf(s.cdsp)))
    }
    // 7. open FastRPC to apps
    when {
        !s.npuOn -> add(StepId.ACCESS, StepState.WAITING, Msg(R.string.waiting))
        s.fastrpcOpen && s.cdsprpcdRunning -> add(StepId.ACCESS, StepState.DONE, Msg(R.string.access_ok))
        else -> add(StepId.ACCESS, StepState.ACTION, Msg(R.string.access_closed, listOf(s.fastrpc, s.v["cdsprpcd"].orEmpty())))
    }
    // 8. real test: the NPU loads and runs a stock code module
    val appPing = when {
        session.appOpen == false -> R.string.app_open_fail
        session.appOpen == true && !s.cdsprpcPublic -> R.string.app_lib_private
        session.appOpen == true -> R.string.app_open_ok
        else -> R.string.empty
    }
    when {
        !done(StepId.ACCESS) -> add(StepId.TEST, StepState.WAITING, Msg(R.string.waiting))
        // the NPU works for root, but ordinary apps (games, AI apps) are still refused by SELinux
        session.ping == true && session.appOpen == false ->
            add(StepId.TEST, StepState.FAILED, Msg(R.string.test_app_denied, listOf(s.fastrpcLabel.ifEmpty { "?" })))
        session.ping == true -> add(StepId.TEST, StepState.DONE, Msg(R.string.test_ok, listOf(Msg(appPing))))
        s.pingRunning -> add(StepId.TEST, StepState.FAILED, Msg(R.string.test_fail, listOf(Msg(R.string.hint_hung))))
        session.ping == false -> add(StepId.TEST, StepState.FAILED, Msg(R.string.test_fail, listOf(Msg(session.pingHint))))
        else -> add(StepId.TEST, StepState.ACTION, Msg(R.string.test_ready))
    }
    // 9. optional QNN 2.50 package, downloaded by the user
    when {
        s.qnnPending -> add(StepId.QNN, StepState.DONE, Msg(R.string.qnn_pending))
        s.qnnModule -> add(StepId.QNN, StepState.DONE, Msg(R.string.qnn_ok))
        !s.rooted -> add(StepId.QNN, StepState.WAITING, Msg(R.string.needs_root))
        else -> add(StepId.QNN, StepState.OPTIONAL, Msg(R.string.qnn_offer))
    }
    // 10. install the boot module (only after the NPU came up once without trouble)
    val skel = when {
        s.qnnModule -> R.string.skel_qnn
        s.skelDst -> R.string.skel_present
        else -> R.string.skel_absent
    }
    when {
        s.crashGuardTripped -> add(StepId.INSTALL, StepState.FAILED, Msg(R.string.install_guard))
        s.moduleCurrent -> add(StepId.INSTALL, StepState.DONE, Msg(R.string.install_ok, listOf(Msg(skel))))
        !done(StepId.TEST) -> add(StepId.INSTALL, StepState.WAITING, Msg(R.string.waiting))
        s.modVersion.isNotEmpty() -> add(StepId.INSTALL, StepState.ACTION, Msg(R.string.install_replace, listOf(s.modVersion)))
        else -> add(StepId.INSTALL, StepState.ACTION, Msg(R.string.install_ready))
    }
    // 11. restart, then confirm the module turned the NPU on by itself
    when {
        s.bootedWithModule && s.npuOn -> add(StepId.REBOOT, StepState.DONE, Msg(R.string.reboot_ok))
        !done(StepId.INSTALL) -> add(StepId.REBOOT, StepState.WAITING, Msg(R.string.waiting))
        s.bootedWithModule -> add(StepId.REBOOT, StepState.FAILED, Msg(R.string.reboot_off, listOf(s.cdsp)))
        else -> add(StepId.REBOOT, StepState.ACTION, Msg(R.string.reboot_needed))
    }
    return out
}

/** Turns a failed test's output into one sentence. Only causes we have seen are named. */
@StringRes
fun pingHint(out: String, values: Map<String, String>, s: Status): Int = when {
    values["ping"] == "hung" || values["ping"] == "busy" -> R.string.hint_hung
    s.gate == "closed" -> R.string.hint_gate
    out.contains("not accessible for the namespace") -> R.string.hint_namespace
    values["ping_err"].equals("0x80000406", ignoreCase = true) -> R.string.hint_skel
    out.contains("Permission denied") -> R.string.hint_permission
    !s.npuOn -> R.string.hint_cdsp_down
    else -> R.string.empty
}
