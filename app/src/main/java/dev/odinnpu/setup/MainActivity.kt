package dev.odinnpu.setup

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri

private val Accent = Color(0xFF7AB8FF)
private val Ok = Color(0xFF6FD38A)
private val Warn = Color(0xFFF2C14E)
private val Bad = Color(0xFFFF6B6B)
private val Muted = Color(0xFF8A93A3)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Color(0xFF0F1216), surface = Color(0xFF171B21))) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val ui by vm.ui.collectAsState()
                    Screen(ui, vm)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refresh()
    }
}

@Composable
private fun Screen(ui: UiState, vm: MainViewModel) {
    val first = remember { FocusRequester() }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vm.installQnn(it) }
    LaunchedEffect(ui.pickQnn) {
        if (ui.pickQnn) {
            vm.qnnPickerShown()
            runCatching { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
        }
    }
    Row(Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(
            Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Summary(ui.status)
            FocusButton(stringResource(R.string.run_all), primary = true, enabled = !ui.busy, modifier = Modifier.focusRequester(first)) { vm.runAll() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusButton(stringResource(R.string.refresh), enabled = !ui.busy, modifier = Modifier.weight(1f)) { vm.refresh() }
                FocusButton(stringResource(R.string.reboot), enabled = !ui.busy && ui.status.rooted, modifier = Modifier.weight(1f)) { vm.askReboot() }
            }
            Option(stringResource(R.string.opt_skel), stringResource(R.string.opt_skel_hint), ui.skel, !ui.busy, vm::setSkel)
            Option(stringResource(R.string.opt_spoof), stringResource(R.string.opt_spoof_hint), ui.spoof, !ui.busy, vm::setSpoof)
            if (ui.status.modVersion.isNotEmpty() && !ui.status.modRemove) {
                FocusButton(stringResource(R.string.uninstall), enabled = !ui.busy) { vm.askUninstall() }
            }
            if (ui.status.rooted) Diagnostics(ui.status)
            if (ui.log.isNotBlank()) {
                Text(
                    ui.log,
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Muted,
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF0A0C0F), RoundedCornerShape(8.dp)).padding(10.dp),
                )
            }
        }
        LazyColumn(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ui.steps, key = { it.id }) { step ->
                StepCard(
                    step, enabled = !ui.busy,
                    onOpenLink = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Payload.QNN_URL.toUri())) } },
                ) { vm.runStep(step.id) }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    ui.ask?.let { ask ->
        val (title, body, confirm) = when (ask) {
            Ask.LOAD -> Triple(R.string.ask_load_title, R.string.ask_load_body, R.string.ask_load_confirm)
            Ask.REBOOT -> Triple(R.string.ask_reboot_title, R.string.ask_reboot_body, R.string.reboot)
            Ask.UNINSTALL -> Triple(R.string.ask_uninstall_title, R.string.ask_uninstall_body, R.string.uninstall)
            Ask.REENABLE -> Triple(R.string.ask_reenable_title, R.string.ask_reenable_body, R.string.ask_reenable_confirm)
            Ask.QNN -> Triple(R.string.ask_qnn_title, R.string.ask_qnn_body, R.string.qnn_pick)
            Ask.RESTART -> Triple(R.string.ask_restart_title, R.string.ask_restart_body, R.string.ask_restart_confirm)
        }
        val confirmFocus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = vm::dismissAsk,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = { TextButton(onClick = vm::confirmAsk, modifier = Modifier.focusRequester(confirmFocus)) { Text(stringResource(confirm)) } },
            dismissButton = { TextButton(onClick = vm::dismissAsk) { Text(stringResource(R.string.cancel)) } },
        )
        LaunchedEffect(ask) { runCatching { confirmFocus.requestFocus() } }
    }
}

@Composable
private fun Summary(s: Status) {
    val (text, color) = when {
        s.npuOn -> stringResource(R.string.npu_on) to Ok
        s.rooted -> stringResource(R.string.npu_off, s.cdsp) to Warn
        else -> stringResource(R.string.npu_unknown) to Muted
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 18.sp, color = color, fontWeight = FontWeight.SemiBold)
    }
}

/** Read-only: what the kernel log and sysfs say about the CDSP. Nothing here changes the device. */
@Composable
private fun Diagnostics(s: Status) {
    fun yesNo(b: Boolean) = if (b) R.string.diag_yes else R.string.diag_no
    val gate = when (s.gate) {
        "open" -> R.string.gate_open
        "closed" -> R.string.gate_closed
        else -> R.string.gate_unknown
    }
    val lines = buildList {
        add(stringResource(R.string.diag_gate, stringResource(gate)) to (if (s.gate == "closed") Bad else Muted))
        add(stringResource(R.string.diag_up, stringResource(yesNo(s.dmesgUp)), stringResource(yesNo(s.dmesgRpmsg))) to Muted)
        if (s.dmesgCrash) add(stringResource(R.string.diag_crash) to Warn)
        if (s.recovery.isNotEmpty()) add(stringResource(R.string.diag_recovery, s.recovery) to Muted)
        if (s.firmware.isNotEmpty()) add(stringResource(R.string.diag_firmware, s.firmware) to (if (s.firmware.startsWith("cdsp")) Muted else Warn))
        s.memAvailMb?.let { add(stringResource(R.string.diag_mem, it) to (if (it < 2048) Warn else Muted)) }
    }
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(R.string.diag_title), fontWeight = FontWeight.SemiBold)
        for ((text, color) in lines) Text(text, fontSize = 12.sp, color = color)
    }
}

@Composable
private fun msgText(m: Msg): String {
    val args = m.args.map { if (it is Msg) msgText(it) else it }.toTypedArray()
    return stringResource(m.res, *args)
}

@Composable
private fun StepCard(step: StepView, enabled: Boolean, onOpenLink: () -> Unit = {}, onRun: () -> Unit) {
    val (mark, color) = when (step.state) {
        StepState.DONE -> "✓" to Ok
        StepState.ACTION -> "›" to Accent
        StepState.OPTIONAL -> "○" to Muted
        StepState.WAITING -> "·" to Muted
        StepState.RUNNING -> "…" to Accent
        StepState.WARN -> "!" to Warn
        StepState.FAILED -> "✗" to Bad
        StepState.BLOCKED -> "✗" to Bad
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            if (step.state == StepState.RUNNING) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(mark, color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(step.id.title), fontWeight = FontWeight.SemiBold)
            val detail = msgText(step.msg)
            if (detail.isNotBlank()) Text(detail, fontSize = 13.sp, color = if (step.state == StepState.FAILED || step.state == StepState.BLOCKED) Bad else Muted)
        }
        if (step.id == StepId.QNN && step.state == StepState.OPTIONAL) {
            Spacer(Modifier.width(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FocusButton(stringResource(R.string.qnn_download), enabled = enabled, onClick = onOpenLink)
                FocusButton(stringResource(R.string.qnn_pick), enabled = enabled, onClick = onRun)
            }
        } else if (step.runnable) {
            Spacer(Modifier.width(8.dp))
            val label = if (step.state == StepState.ACTION) R.string.do_step else R.string.retry
            FocusButton(stringResource(label), enabled = enabled, onClick = onRun)
        }
    }
}

@Composable
private fun FocusButton(text: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border = if (focused) BorderStroke(3.dp, Color.White) else null
    if (primary) {
        Button(onClick, modifier.fillMaxWidth().height(52.dp), enabled = enabled, interactionSource = source, border = border) { Text(text, fontSize = 17.sp) }
    } else {
        OutlinedButton(
            onClick, modifier, enabled = enabled, interactionSource = source,
            border = border ?: ButtonDefaults.outlinedButtonBorder(enabled),
        ) { Text(text) }
    }
}

@Composable
private fun Option(title: String, hint: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth()
            .border(if (focused) 3.dp else 0.dp, if (focused) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .toggleable(checked, source, null, enabled, Role.Switch, onChange)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(hint, fontSize = 12.sp, color = Muted)
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}
