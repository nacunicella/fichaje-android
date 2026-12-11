package com.cunicella.fichaje.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cunicella.fichaje.data.Dates
import com.cunicella.fichaje.data.Deadline
import com.cunicella.fichaje.data.DeadlineDraft
import com.cunicella.fichaje.data.DeadlineRepo
import com.cunicella.fichaje.data.DeadlineText
import com.cunicella.fichaje.data.LeadOptions
import com.cunicella.fichaje.data.Renew
import com.cunicella.fichaje.data.Store
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** Ejemplos para cargar rápido. */
private val Suggestions = listOf("Matafuegos", "Seguro", "VTV", "Habilitación", "Fumigación", "Carnet de conducir")

@Composable
private fun dueColor(d: Deadline): Color {
    val n = d.daysLeft()
    return when {
        n < 0 -> MaterialTheme.colorScheme.error
        n <= d.leadDays -> LocalStateColors.current.warn
        else -> LocalStateColors.current.muted
    }
}

/** Tarjeta al pie de Tareas que lleva a los vencimientos. */
@Composable
internal fun DeadlinesCard(store: Store, onOpen: () -> Unit) {
    val list = store.deadlines ?: return
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val next = list.minByOrNull { it.dueDate }
    val near = list.count { it.near() }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).border(1.dp, cs.outline, RoundedCornerShape(14.dp)).clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.DateRange, contentDescription = null, tint = if (near > 0) sc.warn else cs.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Vencimientos", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(
                    if (next == null) "Matafuegos, seguros, VTV: te avisa antes de que venzan"
                    else "${list.size} cargado${if (list.size == 1) "" else "s"} · próximo: ${next.name}, ${DeadlineText.due(next).replaceFirstChar { it.lowercase() }}",
                    color = if (near > 0) sc.warn else sc.muted, fontSize = 12.5.sp, maxLines = 2,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = sc.muted)
        }
    }
}

/** Lista de vencimientos, el más cercano primero. */
@Composable
internal fun VencimientosSheet(store: Store, vm: DataViewModel, onDismiss: () -> Unit) {
    val sc = LocalStateColors.current
    val list = store.deadlines.orEmpty()
    var editing by remember { mutableStateOf<String?>(null) } // "" = nuevo
    val readOnly = LocalReadOnly.current

    editing?.let { id ->
        VencimientoEditor(list.firstOrNull { it.id == id }, store, vm, onBack = { editing = null })
        return
    }

    Sheet("Vencimientos", onDismiss) {
        Text(
            "Lo que vence y hay que renovar. Unos días antes te llega un aviso y aparece la tarea \"Renovar\"; al terminarla se corre la fecha al próximo vencimiento.",
            color = sc.muted, fontSize = 13.sp,
        )
        if (list.isEmpty()) EmptyCard("Todavía no hay vencimientos cargados.")
        else ListCard(list.size) { i ->
            val x = list[i]
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !readOnly) { editing = x.id }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(x.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(DeadlineText.due(x), color = dueColor(x), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        Renew.label(x.renewMonths) + (x.assigneeId?.let { " · ${store.member(it)?.shortName ?: "—"}" } ?: " · libre") +
                            (x.lastDone?.let { " · renovado ${Dates.shortDay(it)}" } ?: ""),
                        color = sc.muted, fontSize = 12.sp,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Editar", tint = sc.muted)
            }
        }
        BigButton("Agregar vencimiento") { editing = "" }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VencimientoEditor(x: Deadline?, store: Store, vm: DataViewModel, onBack: () -> Unit) {
    val sc = LocalStateColors.current
    val me = store.me ?: return
    var d by remember { mutableStateOf(x?.let { DeadlineDraft.of(it) } ?: DeadlineDraft()) }
    var pickDate by remember { mutableStateOf(false) }
    var confirmTrash by remember { mutableStateOf(false) }
    val today = Dates.today()

    Sheet(if (x == null) "Nuevo vencimiento" else x.name, onBack) {
        OutlinedTextField(d.name, { d = d.copy(name = it.take(80)) }, Modifier.fillMaxWidth(), label = { Text("Qué vence") }, singleLine = true)
        if (x == null && d.name.isBlank()) {
            ChipRow { Suggestions.forEach { s -> Chip(s, false) { d = d.copy(name = s) } } }
        }
        OutlinedTextField(d.notes, { d = d.copy(notes = it.take(1000)) }, Modifier.fillMaxWidth(), label = { Text("Nota (opcional)") }, placeholder = { Text("Póliza, a quién llamar, dónde se renueva…") }, maxLines = 4)

        FieldLabel("Vence el")
        ChipRow {
            val inYear = today.plus(1, DateTimeUnit.YEAR)
            Chip("En un año", d.dueDate == inYear) { d = d.copy(dueDate = inYear) }
            val other = d.dueDate != inYear
            Chip(if (other) Dates.shortDay(d.dueDate) else "Elegir fecha…", other) { pickDate = true }
        }

        FieldLabel("Se renueva")
        ChipRow { Renew.entries.forEach { r -> Chip(r.label, d.renewMonths == r.months) { d = d.copy(renewMonths = r.months) } } }

        FieldLabel("Avisar")
        ChipRow { LeadOptions.forEach { n -> Chip("$n días antes", d.leadDays == n) { d = d.copy(leadDays = n) } } }

        FieldLabel("Quién lo renueva")
        ChipRow {
            Chip("Libre", d.assigneeId == null) { d = d.copy(assigneeId = null) }
            Chip("Yo", d.assigneeId == me.id) { d = d.copy(assigneeId = me.id) }
            store.active.filter { it.id != me.id }.forEach { m -> Chip(m.shortName, d.assigneeId == m.id) { d = d.copy(assigneeId = m.id) } }
        }

        if (x != null) {
            val done = store.tasks.filter { it.deadlineId == x.id && it.isDone }.sortedByDescending { it.doneAt }.take(5)
            if (done.isNotEmpty()) {
                FieldLabel("Renovaciones")
                done.forEach { t ->
                    Text("${t.doneAt?.let { Dates.dateTime(it) } ?: ""} · ${store.member(t.doneBy)?.shortName ?: "—"}", fontSize = 13.5.sp)
                }
            }
        }

        BigButton(if (x == null) "Agregar" else "Guardar", enabled = d.name.isNotBlank()) {
            if (x == null) vm.run("Vencimiento agregado") { DeadlineRepo.create(d, me) }
            else vm.run("Vencimiento guardado") { DeadlineRepo.update(x, d) }
            onBack()
        }
        if (x != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.run("Renovación anotada") { s -> DeadlineRepo.renewedToday(x, me, s) }; onBack() },
                    enabled = !LocalReadOnly.current,
                    modifier = Modifier.weight(1.3f).height(46.dp), shape = RoundedCornerShape(12.dp),
                ) { Text("Renovado hoy", maxLines = 1) }
                OutlinedButton(
                    onClick = { confirmTrash = true }, enabled = !LocalReadOnly.current,
                    modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp),
                ) { Text("Borrar", maxLines = 1, color = MaterialTheme.colorScheme.error) }
            }
        }
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Volver", color = sc.muted) }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = Dates.startOf(d.dueDate).toEpochMilliseconds() + 12 * 3_600_000L)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> d = d.copy(dueDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                    pickDate = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancelar") } },
        ) { DatePicker(state = state, showModeToggle = false) }
    }
    if (confirmTrash && x != null) {
        Confirm(
            "Borrar vencimiento", "“${x.name}” va a la papelera y deja de avisar.", "Sí, borrar",
            onConfirm = { confirmTrash = false; vm.run("Vencimiento en la papelera") { DeadlineRepo.trash(x) }; onBack() },
            onDismiss = { confirmTrash = false },
        )
    }
}
