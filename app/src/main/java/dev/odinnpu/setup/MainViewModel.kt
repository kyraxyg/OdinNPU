package dev.odinnpu.setup

import android.app.Application
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Ask { LOAD, REBOOT, UNINSTALL, REENABLE, QNN, RESTART }

data class UiState(
    val status: Status = Status(emptyMap()),
    val session: Session = Session(),
    val steps: List<StepView> = emptyList(),
    val busy: Boolean = false,
    val log: String = "",
    val skel: Boolean = true,
    val spoof: Boolean = true,
    val ask: Ask? = null,
    /** The QNN package file picker should open. */
    val pickQnn: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("odinnpu", 0)
    private val _ui = MutableStateFlow(
        UiState(
            session = Session(rootAsked = prefs.getBoolean(KEY_ROOT_ASKED, false), loadInterrupted = prefs.getBoolean(KEY_LOADING, false)),
            skel = prefs.getBoolean(KEY_SKEL, true),
            spoof = prefs.getBoolean(KEY_SPOOF, true),
        ),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    /** "Run all" was confirmed for the kernel-module load, so it may continue past that step. */
    private var loadConfirmed = false
    private var runAllAfterAsk = false

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Payload.stage(app) }
            val ok = withContext(Dispatchers.IO) { Payload.koIntact(app) }
            val gpu = withContext(Dispatchers.IO) { Gpu.describe() }
            updateSession { it.copy(payloadOk = ok, gpu = gpu) }
            refresh()
        }
    }

    private val ctx get() = getApplication<Application>()
    private val helper get() = "sh ${Payload.helper(ctx).absolutePath}"

    private fun updateSession(f: (Session) -> Session) = _ui.update { s ->
        val session = f(s.session)
        s.copy(session = session, steps = evaluate(s.status, session))
    }

    private fun setStatus(status: Status) = _ui.update { it.copy(status = status, steps = evaluate(status, it.session)) }

    private fun appendLog(text: String) = _ui.update { it.copy(log = (it.log + "\n" + text.trim()).trim().takeLast(4000)) }

    /** What an app sees without root, so the device step shows before root is granted. */
    private fun basicValues() = mapOf(
        "model" to Build.MODEL,
        "soc" to Build.SOC_MODEL,
        "kernel" to System.getProperty("os.version").orEmpty(),
    )

    fun refresh() = viewModelScope.launch { readStatus() }

    private suspend fun readStatus(askRoot: Boolean = false): Status {
        val basic = basicValues()
        if (!askRoot && !_ui.value.session.rootAsked) {
            return Status(basic).also(::setStatus)
        }
        val r = Root.run("$helper status", timeoutSec = 30)
        val status = Status(basic + r.values)
        setStatus(status)
        if (!status.rooted && r.out.isNotBlank()) appendLog(r.tail())
        return status
    }

    fun setSkel(on: Boolean) { prefs.edit { putBoolean(KEY_SKEL, on) }; _ui.update { it.copy(skel = on) } }
    fun setSpoof(on: Boolean) { prefs.edit { putBoolean(KEY_SPOOF, on) }; _ui.update { it.copy(spoof = on) } }

    fun dismissAsk() { runAllAfterAsk = false; _ui.update { it.copy(ask = null) } }

    fun confirmAsk() {
        val ask = _ui.value.ask ?: return
        _ui.update { it.copy(ask = null) }
        val resumeAll = runAllAfterAsk
        runAllAfterAsk = false
        when (ask) {
            Ask.LOAD -> {
                loadConfirmed = true
                if (resumeAll) runAll() else runStep(StepId.LOAD)
            }
            Ask.REBOOT -> launchBusy { Root.run("$helper reboot", timeoutSec = 15) }
            Ask.UNINSTALL -> launchBusy {
                val r = Root.run("$helper uninstall")
                appendLog(r.tail())
                readStatus()
                _ui.update { it.copy(ask = Ask.REBOOT) }
            }
            Ask.QNN -> _ui.update { it.copy(pickQnn = true) }
            Ask.RESTART -> launchBusy {
                updateSession { it.copy(running = StepId.LOAD) }
                try {
                    appendLog(Root.run("$helper restart", timeoutSec = 60).tail(3))
                    readStatus()
                } finally {
                    updateSession { it.copy(running = null) }
                }
            }
            Ask.REENABLE -> launchBusy {
                appendLog(Root.run("$helper enable").tail())
                readStatus()
            }
        }
    }

    fun askReboot() = _ui.update { it.copy(ask = Ask.REBOOT) }
    fun askUninstall() = _ui.update { it.copy(ask = Ask.UNINSTALL) }

    private fun launchBusy(block: suspend () -> Unit) {
        if (_ui.value.busy) return
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try { block() } finally { _ui.update { it.copy(busy = false) } }
        }
    }

    /** One step, from its card. */
    fun runStep(id: StepId) {
        if (id == StepId.LOAD && _ui.value.status.canRestart) { _ui.update { it.copy(ask = Ask.RESTART) }; return }
        if (id == StepId.LOAD && !loadConfirmed) { _ui.update { it.copy(ask = Ask.LOAD) }; return }
        if (id == StepId.REBOOT) { askReboot(); return }
        if (id == StepId.QNN) { _ui.update { it.copy(ask = Ask.QNN) }; return }
        if (id == StepId.INSTALL && _ui.value.status.crashGuardTripped) { _ui.update { it.copy(ask = Ask.REENABLE) }; return }
        launchBusy { perform(id) }
    }

    /** Every step in order: done ones are skipped, the first failure stops the run, the restart is asked. */
    fun runAll() {
        launchBusy {
            var guard = 0
            while (guard++ < 20) {
                val next = _ui.value.steps.firstOrNull {
                    it.state != StepState.DONE && it.state != StepState.OPTIONAL && !(it.id == StepId.GPU && it.state == StepState.WARN)
                }
                    ?: break
                when {
                    next.state == StepState.BLOCKED || next.state == StepState.WAITING && next.id != StepId.DEVICE -> break
                    next.id == StepId.REBOOT -> { askReboot(); break }
                    next.id == StepId.INSTALL && _ui.value.status.crashGuardTripped -> { _ui.update { it.copy(ask = Ask.REENABLE) }; break }
                    next.id == StepId.LOAD && _ui.value.status.canRestart -> { _ui.update { it.copy(ask = Ask.RESTART) }; break }
                    next.id == StepId.LOAD && !loadConfirmed -> {
                        runAllAfterAsk = true
                        _ui.update { it.copy(ask = Ask.LOAD) }
                        break
                    }
                    else -> {
                        val before = next
                        perform(next.id)
                        val after = _ui.value.steps.first { it.id == before.id }
                        if (after.state != StepState.DONE) break
                    }
                }
            }
        }
    }

    private suspend fun perform(id: StepId) {
        updateSession { it.copy(running = id) }
        try {
            when (id) {
                StepId.DEVICE, StepId.ROOT -> {
                    prefs.edit { putBoolean(KEY_ROOT_ASKED, true) }
                    updateSession { it.copy(rootAsked = true) }
                    readStatus(askRoot = true)
                }
                StepId.GPU -> {
                    val gpu = withContext(Dispatchers.IO) { Gpu.describe() }
                    updateSession { it.copy(gpu = gpu) }
                }
                StepId.CLEANUP -> { appendLog(Root.run("$helper cleanup").tail()); readStatus() }
                StepId.PAYLOAD -> {
                    withContext(Dispatchers.IO) { Payload.stage(ctx) }
                    val ok = withContext(Dispatchers.IO) { Payload.koIntact(ctx) }
                    updateSession { it.copy(payloadOk = ok) }
                }
                StepId.LOAD -> {
                    // marker survives a crash: the next start shows the load did not finish
                    prefs.edit(commit = true) { putBoolean(KEY_LOADING, true) }
                    val r = Root.run("$helper load ${Payload.ko(ctx).absolutePath}", timeoutSec = 60)
                    prefs.edit(commit = true) { putBoolean(KEY_LOADING, false) }
                    updateSession { it.copy(loadInterrupted = false) }
                    appendLog(r.tail(4))
                    readStatus()
                }
                StepId.ACCESS -> { appendLog(Root.run("$helper access").tail(3)); readStatus() }
                StepId.TEST -> {
                    val path = Payload.ping(ctx).absolutePath
                    // the helper waits up to 60 s and never kills the test (see odinnpu.sh)
                    val r = Root.run("$helper ping $path", timeoutSec = 90)
                    appendLog(r.tail(4))
                    val rootOk = r.values["ping_rc"] == "0"
                    // (re)apply the app SELinux rules, then check as this ordinary app
                    appendLog(Root.run("$helper policy").tail(2))
                    val appOk = withContext(Dispatchers.IO) { appCanOpenFastrpc() }
                    val status = readStatus()
                    val hint = if (rootOk) R.string.empty else pingHint(r.out, r.values, status)
                    updateSession { it.copy(ping = rootOk, appOpen = appOk, pingHint = hint) }
                }
                StepId.INSTALL -> {
                    val zip = Payload.zip(ctx)
                    withContext(Dispatchers.IO) {
                        zip.outputStream().use { ModuleZip.build(Payload.moduleFiles(ctx), _ui.value.skel, _ui.value.spoof, it) }
                    }
                    val tmp = "/data/local/tmp/odinnpu"
                    val r = Root.run(
                        "mkdir -p $tmp && cp ${zip.absolutePath} $tmp/module.zip && $helper install $tmp/module.zip; rc=\$?; rm -f $tmp/module.zip; exit \$rc",
                        timeoutSec = 180,
                    )
                    appendLog(r.tail(6))
                    readStatus()
                }
                StepId.REBOOT -> askReboot()
                StepId.QNN -> Unit
            }
        } finally {
            updateSession { it.copy(running = null) }
        }
    }

    /** Opens the NPU's device file as this ordinary app, the way AI apps reach it (file mode and SELinux both allow it). */
    private fun appCanOpenFastrpc(): Boolean = try {
        RandomAccessFile("/dev/fastrpc-cdsp", "rw").close()
        appendLog("app: /dev/fastrpc-cdsp open ok")
        true
    } catch (e: Exception) {
        appendLog("app: ${e.message}")
        false
    }

    fun qnnPickerShown() = _ui.update { it.copy(pickQnn = false) }

    /** The user picked the downloaded QNN package: check it is exactly Nexagon's file, then install it. */
    fun installQnn(uri: Uri?) {
        if (uri == null) return
        launchBusy {
            updateSession { it.copy(running = StepId.QNN) }
            try {
                val zip = Payload.qnnZip(ctx)
                val sha = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { i -> zip.outputStream().use { i.copyTo(it) } }
                    sha256(zip.readBytes())
                }
                if (sha != Payload.QNN_SHA256) {
                    appendLog(ctx.getString(R.string.qnn_wrong_file, sha.take(12)))
                    zip.delete()
                    return@launchBusy
                }
                val tmp = "/data/local/tmp/odinnpu"
                val r = Root.run(
                    "mkdir -p $tmp && cp ${zip.absolutePath} $tmp/qnn.zip && $helper qnn $tmp/qnn.zip; rc=\$?; rm -f $tmp/qnn.zip; exit \$rc",
                    timeoutSec = 180,
                )
                zip.delete()
                appendLog(r.tail(4))
                readStatus()
            } finally {
                updateSession { it.copy(running = null) }
            }
        }
    }

    companion object {
        private const val KEY_ROOT_ASKED = "root_asked"
        private const val KEY_LOADING = "loading"
        private const val KEY_SKEL = "opt_skel"
        private const val KEY_SPOOF = "opt_spoof"
    }
}
