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
import androidx.compose.material.icons.filled.Build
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
import com.cunicella.fichaje.data.Equipment
import com.cunicella.fichaje.data.EquipmentDraft
import com.cunicella.fichaje.data.EquipmentRepo
import com.cunicella.fichaje.data.Every
import com.cunicella.fichaje.data.Store
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** "Vence hoy", "En 12 días", "Vencida hace 3 días". */
private fun dueText(e: Equipment): String {
    val n = Dates.today().daysUntil(e.nextDue)
    return when {
        n == 0 -> "Toca hoy"
        n == 1 -> "Toca mañana"
        n > 1 -> "En $n días · ${Dates.shortDay(e.nextDue)}"
        n == -1 -> "Vencida desde ayer"
        else -> "Vencida hace ${-n} días"
    }
}

@Composable
private fun dueColor(e: Equipment): Color {
    val n = Dates.today().daysUntil(e.nextDue)
    return when {
        n < 0 -> MaterialTheme.colorScheme.error
        n <= e.leadDays -> LocalStateColors.current.warn
        else -> LocalStateColors.current.muted
    }
}

/** Tarjeta al pie de Tareas que lleva a las máquinas. */
@Composable
internal fun EquipmentCard(store: Store, onOpen: () -> Unit) {
    val list = store.equipment ?: return
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val next = list.minByOrNull { it.nextDue }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).border(1.dp, cs.outline, RoundedCornerShape(14.dp)).clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Build, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Mantenimiento de equipos", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(
                    if (next == null) "Cargá las máquinas y cada cuánto se revisan"
                    else "${list.size} ${if (list.size == 1) "máquina" else "máquinas"} · próxima: ${next.name}, ${dueText(next).replaceFirstChar { it.lowercase() }}",
                    color = sc.muted, fontSize = 12.5.sp, maxLines = 2,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = sc.muted)
        }
    }
}

/** Lista de máquinas con su próxima revisión. */
@Composable
internal fun EquiposSheet(store: Store, vm: DataViewModel, onDismiss: () -> Unit) {
    val sc = LocalStateColors.current
    val list = store.equipment.orEmpty()
    var editing by remember { mutableStateOf<String?>(null) } // "" = nueva
    val readOnly = LocalReadOnly.current

    editing?.let { id ->
        EquipoEditor(list.firstOrNull { it.id == id }, store, vm, onBack = { editing = null })
        return
    }

    Sheet("Mantenimiento de equipos", onDismiss) {
        Text(
            "Cada máquina con cada cuánto se revisa. Unos días antes aparece sola la tarea \"Revisar\" y, cuando se termina, se anota la revisión y se calcula la próxima.",
            color = sc.muted, fontSize = 13.sp,
        )
        if (list.isEmpty()) EmptyCard("Todavía no hay máquinas cargadas.")
        else ListCard(list.size) { i ->
            val e = list[i]
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !readOnly) { editing = e.id }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(e.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(dueText(e), color = dueColor(e), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        Every.label(e.everyDays) + (e.assigneeId?.let { " · ${store.member(it)?.shortName ?: "—"}" } ?: " · libre") +
                            (e.lastDone?.let { " · última ${Dates.shortDay(it)}" } ?: ""),
                        color = sc.muted, fontSize = 12.sp,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Editar", tint = sc.muted)
            }
        }
        BigButton("Agregar máquina") { editing = "" }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EquipoEditor(e: Equipment?, store: Store, vm: DataViewModel, onBack: () -> Unit) {
    val sc = LocalStateColors.current
    val me = store.me ?: return
    var d by remember { mutableStateOf(e?.let { EquipmentDraft.of(it) } ?: EquipmentDraft()) }
    var pickDate by remember { mutableStateOf(false) }
    var confirmTrash by remember { mutableStateOf(false) }
    val today = Dates.today()

    Sheet(if (e == null) "Nueva máquina" else e.name, onBack) {
        OutlinedTextField(d.name, { d = d.copy(name = it.take(80)) }, Modifier.fillMaxWidth(), label = { Text("Máquina o equipo") }, singleLine = true)
        OutlinedTextField(d.notes, { d = d.copy(notes = it.take(1000)) }, Modifier.fillMaxWidth(), label = { Text("Qué hay que revisar (opcional)") }, maxLines = 4)

        FieldLabel("Cada cuánto")
        ChipRow {
            Every.entries.forEach { ev ->
                Chip(ev.label, d.everyDays == ev.days) {
                    // si la próxima venía calculada con el período anterior, se corre con el nuevo
                    val base = e?.lastDone ?: today
                    d = d.copy(everyDays = ev.days, nextDue = if (e == null || e.lastDone != null) base.plus(ev.days, DateTimeUnit.DAY) else d.nextDue)
                }
            }
        }

        FieldLabel("Próxima revisión")
        ChipRow {
            Chip("Hoy", d.nextDue == today) { d = d.copy(nextDue = today) }
            val inPeriod = today.plus(d.everyDays, DateTimeUnit.DAY)
            Chip("En ${d.everyDays} días", d.nextDue == inPeriod) { d = d.copy(nextDue = inPeriod) }
            val other = d.nextDue != today && d.nextDue != inPeriod
            Chip(if (other) Dates.shortDay(d.nextDue) else "Elegir…", other) { pickDate = true }
        }

        FieldLabel("Quién la revisa")
        ChipRow {
            Chip("Libre", d.assigneeId == null) { d = d.copy(assigneeId = null) }
            Chip("Yo", d.assigneeId == me.id) { d = d.copy(assigneeId = me.id) }
            store.active.filter { it.id != me.id }.forEach { m -> Chip(m.shortName, d.assigneeId == m.id) { d = d.copy(assigneeId = m.id) } }
        }

        // historial: las revisiones hechas por la tarea
        if (e != null) {
            val done = store.tasks.filter { it.equipmentId == e.id && it.isDone }.sortedByDescending { it.doneAt }.take(5)
            if (done.isNotEmpty()) {
                FieldLabel("Últimas revisiones")
                done.forEach { t ->
                    Text(
                        "${t.doneAt?.let { Dates.dateTime(it) } ?: ""} · ${store.member(t.doneBy)?.shortName ?: "—"}",
                        fontSize = 13.5.sp,
                    )
                }
            }
        }

        BigButton(if (e == null) "Agregar" else "Guardar", enabled = d.name.isNotBlank()) {
            if (e == null) vm.run("Máquina agregada") { EquipmentRepo.create(d, me) }
            else vm.run("Máquina guardada") { EquipmentRepo.update(e, d) }
            onBack()
        }
        if (e != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.run("Revisión anotada") { s -> EquipmentRepo.doneToday(e, me, s) }; onBack() },
                    enabled = !LocalReadOnly.current,
                    modifier = Modifier.weight(1.3f).height(46.dp), shape = RoundedCornerShape(12.dp),
                ) { Text("Revisada hoy", maxLines = 1) }
                OutlinedButton(
                    onClick = { confirmTrash = true }, enabled = !LocalReadOnly.current,
                    modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp),
                ) { Text("Borrar", maxLines = 1, color = MaterialTheme.colorScheme.error) }
            }
        }
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Volver", color = sc.muted) }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = Dates.startOf(d.nextDue).toEpochMilliseconds() + 12 * 3_600_000L)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> d = d.copy(nextDue = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                    pickDate = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancelar") } },
        ) { DatePicker(state = state, showModeToggle = false) }
    }
    if (confirmTrash && e != null) {
        Confirm(
            "Borrar máquina", "“${e.name}” va a la papelera y deja de generar tareas de revisión.", "Sí, borrar",
            onConfirm = { confirmTrash = false; vm.run("Máquina en la papelera") { EquipmentRepo.trash(e) }; onBack() },
            onDismiss = { confirmTrash = false },
        )
    }
}

