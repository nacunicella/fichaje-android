package com.cunicella.fichaje.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.cunicella.fichaje.data.Calc
import com.cunicella.fichaje.data.Dates
import com.cunicella.fichaje.data.Priority
import com.cunicella.fichaje.data.Repeat
import com.cunicella.fichaje.data.StepDraft
import com.cunicella.fichaje.data.Store
import com.cunicella.fichaje.data.Task
import com.cunicella.fichaje.data.TaskDraft
import com.cunicella.fichaje.data.TaskRepo
import com.cunicella.fichaje.data.TaskStatus
import com.cunicella.fichaje.data.dayAt
import com.cunicella.fichaje.data.tomorrowFor
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Duration.Companion.minutes

private enum class TaskFilter(val label: String) { Mine("Mías"), Free("Libres"), All("Todas"), Done("Hechas") }

private val es = Locale.forLanguageTag("es-AR")
private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", es)
private val weekdayFmt = DateTimeFormatter.ofPattern("EEE d", es)

/** "Hoy 18:00", "Mañana", "Mié 9 · 18:00", "20 oct". */
internal fun dueLabel(t: Task): String {
    val d = t.dueAt ?: return "Sin fecha"
    val day = Dates.dateOf(d)
    val today = Dates.today()
    val dayTxt = when (day) {
        today -> "Hoy"
        today.plus(1, DateTimeUnit.DAY) -> "Mañana"
        today.minus(1, DateTimeUnit.DAY) -> "Ayer"
        else -> if (day > today && day < today.plus(7, DateTimeUnit.DAY))
            day.toJavaLocalDate().format(weekdayFmt).replace(".", "").replaceFirstChar { it.uppercase() }
        else Dates.shortDay(day)
    }
    return if (t.allDay) dayTxt else "$dayTxt · ${Calc.hm(d)}"
}

@Composable
private fun statusColors(t: Task, now: Instant): Pair<Color, Color> {
    val sc = LocalStateColors.current
    return when {
        t.isDone -> sc.on to sc.onBg
        t.running -> sc.on to sc.onBg
        t.status == TaskStatus.PAUSED -> sc.warn to sc.warnBg
        t.overdue(now) -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
        else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
}

@Composable
fun TareasScreen(vm: DataViewModel) = WithStore(vm) { ui, store ->
    val sc = LocalStateColors.current
    val now = rememberNow(1000)
    val me = store.me
    var filter by rememberSaveable { mutableStateOf(TaskFilter.Mine) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // "" = nueva
    var equipos by rememberSaveable { mutableStateOf(false) }
    var vencimientos by rememberSaveable { mutableStateOf(false) }
    // vino de un link compartido: se abre esa tarea apenas está cargada
    val linked by DeepLink.task.collectAsState()
    androidx.compose.runtime.LaunchedEffect(linked, store.tasks) {
        val id = linked ?: return@LaunchedEffect
        if (store.task(id) != null) { open = id; DeepLink.consume() }
        else if (store.tasksReady) { DeepLink.consume(); vm.toast("Esa tarea no existe o está en la papelera.") }
    }

    val pending = store.tasks.filter { !it.isDone }
    val shown = when (filter) {
        TaskFilter.Mine -> pending.filter { it.isFor(me?.id) }
        TaskFilter.Free -> pending.filter { it.isFree }
        TaskFilter.All -> pending
        TaskFilter.Done -> store.tasks.filter { it.isDone }.sortedByDescending { it.doneAt }.take(100)
    }
    val toggle: (Task) -> Unit = { t ->
        if (me != null) {
            if (t.isDone) vm.run("Tarea reabierta") { TaskRepo.reopen(t) }
            else vm.run("Tarea hecha") { s -> TaskRepo.finish(t, me, s, null) }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TaskFilter.entries.forEach { f ->
                    val n = when (f) {
                        TaskFilter.Mine -> pending.count { it.isFor(me?.id) }
                        TaskFilter.Free -> pending.count { it.isFree }
                        else -> null
                    }
                    Chip(if (n != null && n > 0) "${f.label} $n" else f.label, filter == f) { filter = f }
                }
            }
            IconButton(onClick = { calendar = !calendar }, modifier = Modifier.size(38.dp)) {
                if (calendar) Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Ver lista")
                else Icon(Icons.Filled.DateRange, contentDescription = "Ver calendario")
            }
            if (me != null && store.tasksReady) AddButton("Nueva tarea") { editing = "" }
        }
        StatusLine(ui.error, null)
        if (!store.tasksReady) {
            EmptyCard("Las tareas todavía no están activadas en la base. Falta correr el SQL de Tareas en Supabase.")
        } else if (me == null) {
            EmptyCard("Tu email todavía no está en el equipo.")
        } else if (calendar) {
            TaskCalendar(shown.filter { it.dueAt != null }, store, now) { open = it }
            val undated = shown.filter { it.dueAt == null }
            if (undated.isNotEmpty()) {
                GroupTitle("Por hacer · sin fecha", sc.muted)
                undated.forEach { t -> TaskCard(t, store, now, onToggle = { toggle(t) }) { open = t.id } }
            }
        } else if (filter == TaskFilter.Done) {
            if (shown.isEmpty()) EmptyCard("Todavía no hay tareas hechas.")
            shown.forEach { t -> TaskCard(t, store, now, onToggle = { toggle(t) }) { open = t.id } }
        } else {
            val running = shown.filter { it.running }
            val rest = shown - running.toSet()
            val overdue = rest.filter { it.overdue(now) }.sortedBy { it.deadline }
            val today = Dates.today()
            val todayL = rest.filter { !it.overdue(now) && it.dueAt != null && Dates.dateOf(it.dueAt) <= today }.sortedBy { it.position }
            val later = rest.filter { !it.overdue(now) && it.dueAt != null && Dates.dateOf(it.dueAt) > today }.sortedBy { it.dueAt }
            val noDate = rest.filter { it.dueAt == null }.sortedBy { it.position }
            if (shown.isEmpty()) {
                EmptyCard(
                    when (filter) {
                        TaskFilter.Mine -> "No tenés tareas pendientes. Mirá en Libres o creá una con +."
                        TaskFilter.Free -> "No hay tareas libres."
                        else -> "No hay tareas pendientes."
                    },
                )
            }
            running.forEach { t -> TaskCard(t, store, now, onToggle = { toggle(t) }) { open = t.id } }
            if (overdue.isNotEmpty()) {
                GroupTitle("Vencidas", MaterialTheme.colorScheme.error)
                overdue.forEach { t -> TaskCard(t, store, now, onToggle = { toggle(t) }) { open = t.id } }
            }
            if (todayL.isNotEmpty()) {
                GroupTitle("Hoy", sc.muted, if (todayL.size > 1) "Mantené apretado y arrastrá para ordenar" else null)
                ReorderList(todayL, store, now, vm, onToggle = toggle) { open = it }
            }
            if (noDate.isNotEmpty()) {
                GroupTitle("Por hacer · sin fecha", sc.muted, if (noDate.size > 1 && todayL.size <= 1) "Mantené apretado y arrastrá para ordenar" else null)
                ReorderList(noDate, store, now, vm, onToggle = toggle) { open = it }
            }
            if (later.isNotEmpty()) {
                GroupTitle("Próximas", sc.muted)
                later.forEach { t -> TaskCard(t, store, now, onToggle = { toggle(t) }) { open = t.id } }
            }
        }
        if (store.tasksReady && me != null) EquipmentCard(store) { equipos = true }
        if (store.tasksReady && me != null) DeadlinesCard(store) { vencimientos = true }
    }

    if (equipos) EquiposSheet(store, vm) { equipos = false }
    if (vencimientos) VencimientosSheet(store, vm) { vencimientos = false }

    open?.let { id ->
        store.task(id)?.let { t -> TaskSheet(t, store, vm, onEdit = { open = null; editing = id }, onDismiss = { open = null }) }
    }
    editing?.let { id ->
        TaskEditorSheet(store.task(id), store, vm, defaultMine = filter != TaskFilter.Free) { editing = null }
    }
}

@Composable
private fun GroupTitle(text: String, color: Color, hint: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, start = 2.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, modifier = Modifier.weight(1f))
        hint?.let { Text(it, color = LocalStateColors.current.muted, fontSize = 11.5.sp, maxLines = 1) }
    }
}

/** Lista que se ordena manteniendo apretado y arrastrando. */
@Composable
private fun ReorderList(items: List<Task>, store: Store, now: Instant, vm: DataViewModel, onToggle: (Task) -> Unit, onOpen: (String) -> Unit) {
    val ids = items.map { it.id }
    val order = remember(ids) { mutableStateListOf<String>().apply { addAll(ids) } }
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    val readOnly = LocalReadOnly.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        order.forEach { id ->
            val t = items.firstOrNull { it.id == id } ?: return@forEach
            key(id) {
                val isDragging = dragging == id
                Box(
                    Modifier
                        .onSizeChanged { heights[id] = it.height }
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) offset else 0f
                            scaleX = if (isDragging) 1.02f else 1f
                            scaleY = if (isDragging) 1.02f else 1f
                        }
                        .then(
                            if (readOnly || items.size < 2) Modifier
                            else Modifier.pointerInput(id, ids) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragging = id; offset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        offset += amount.y
                                        val i = order.indexOf(id)
                                        if (offset > 0 && i < order.size - 1) {
                                            val h = (heights[order[i + 1]] ?: 0) + gap
                                            if (offset > h / 2) { order.add(i + 1, order.removeAt(i)); offset -= h }
                                        } else if (offset < 0 && i > 0) {
                                            val h = (heights[order[i - 1]] ?: 0) + gap
                                            if (-offset > h / 2) { order.add(i - 1, order.removeAt(i)); offset += h }
                                        }
                                    },
                                    onDragEnd = {
                                        dragging = null; offset = 0f
                                        val final = order.toList()
                                        if (final != ids) vm.run { TaskRepo.reorder(final, 0.0) }
                                    },
                                    onDragCancel = { dragging = null; offset = 0f },
                                )
                            },
                        ),
                ) { TaskCard(t, store, now, dragging = isDragging, onToggle = { onToggle(t) }) { onOpen(id) } }
            }
        }
    }
}

@Composable
private fun TaskCheck(t: Task, enabled: Boolean, onToggle: () -> Unit) {
    val sc = LocalStateColors.current
    val running = t.running
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
            .background(if (t.isDone || running) sc.on else Color.Transparent)
            .then(if (t.isDone || running) Modifier else Modifier.border(2.dp, sc.muted.copy(alpha = 0.7f), RoundedCornerShape(8.dp)))
            .clickable(enabled = enabled && !running, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        when {
            t.isDone -> Icon(Icons.Filled.Check, contentDescription = "Reabrir", tint = MaterialTheme.colorScheme.background, modifier = Modifier.size(18.dp))
            running -> Icon(Icons.Filled.PlayArrow, contentDescription = "En curso", tint = MaterialTheme.colorScheme.background, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun TaskCard(t: Task, store: Store, now: Instant, dragging: Boolean = false, onToggle: () -> Unit, onOpen: () -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val canToggle = !LocalReadOnly.current && (t.isFree || t.isFor(store.me?.id) || store.isAdmin)
    val stuck = stuckDays(t, store, now)
    val border = when {
        t.running -> sc.on
        stuck != null -> sc.warn
        dragging -> cs.primary
        else -> cs.outline
    }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (t.running) sc.onBg else cs.surface),
        modifier = Modifier.fillMaxWidth().border(1.dp, border, RoundedCornerShape(14.dp)).clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            TaskCheck(t, canToggle, onToggle)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    t.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (t.isDone) TextDecoration.LineThrough else null,
                    color = if (t.isDone) sc.muted else cs.onSurface,
                )
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        t.running -> Tag("En curso · ${Calc.clock(t.workedMs(now))}", sc.on, sc.onBg)
                        stuck != null -> Tag("Trabada · hace $stuck días", sc.warn, sc.warnBg)
                        t.status == TaskStatus.PAUSED -> Tag("Pausada · ${Calc.dur(t.workedMs(now))}", sc.warn, sc.warnBg)
                        t.isDone -> Text("Hecha ${t.doneAt?.let { Dates.dateTime(it) } ?: ""}", color = sc.muted, fontSize = 12.sp)
                    }
                    if (!t.isDone && t.dueAt != null) {
                        Text(dueLabel(t), color = if (t.overdue(now)) cs.error else sc.muted, fontSize = 12.sp, fontWeight = if (t.overdue(now)) FontWeight.SemiBold else null, maxLines = 1)
                    }
                    if (!t.isDone && t.priority == Priority.Alta.key) Tag("Alta", cs.error, cs.error.copy(alpha = 0.15f))
                    if (!t.isDone && t.priority == Priority.Baja.key) Tag("Baja", sc.muted, cs.surfaceVariant)
                    if (t.steps.isNotEmpty()) Text("${t.stepsDone}/${t.steps.size} pasos", color = sc.muted, fontSize = 12.sp, maxLines = 1)
                    if (t.repeat != Repeat.None.key && !t.isDone) Text(Repeat.of(t.repeat).short, color = sc.muted, fontSize = 12.sp, maxLines = 1)
                    if (t.isFree && !t.isDone) Text("Libre", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.width(8.dp))
            val people = t.people.mapNotNull { store.member(it) }
            if (people.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                people.take(3).forEach { Box(Modifier.border(1.5.dp, cs.surface, CircleShape)) { MemberAvatar(it, on = true, size = 26) } }
            }
            else Box(Modifier.size(26.dp).clip(CircleShape).background(cs.surfaceVariant), contentAlignment = Alignment.Center) {
                Text("+", color = sc.muted, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Calendario del mes con un puntito por tarea según su estado; abajo, las del día elegido. */
@Composable
private fun TaskCalendar(tasks: List<Task>, store: Store, now: Instant, onOpen: (String) -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val today = Dates.today()
    var monthKey by rememberSaveable { mutableStateOf(LocalDate(today.year, today.month, 1).toString()) }
    var selectedKey by rememberSaveable { mutableStateOf(today.toString()) }
    val first = LocalDate.parse(monthKey)
    val next = first.plus(1, DateTimeUnit.MONTH)
    val days = next.minus(1, DateTimeUnit.DAY).dayOfMonth
    val selected = LocalDate.parse(selectedKey)
    val byDay = tasks.groupBy { Dates.dateOf(it.dueAt!!) }

    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = cs.surface)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { monthKey = first.minus(1, DateTimeUnit.MONTH).toString() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mes anterior")
                }
                Text(
                    first.toJavaLocalDate().format(monthFmt).replaceFirstChar { it.uppercase() },
                    Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                IconButton(onClick = { monthKey = next.toString() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Mes siguiente")
                }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("L", "M", "M", "J", "V", "S", "D").forEach {
                    Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, color = sc.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            val lead = first.dayOfWeek.isoDayNumber - 1
            val rows = (lead + days + 6) / 7
            for (r in 0 until rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in 0 until 7) {
                        val n = r * 7 + c - lead + 1
                        if (n < 1 || n > days) { Box(Modifier.weight(1f).aspectRatio(1.1f)); continue }
                        val day = LocalDate(first.year, first.month, n)
                        val items = byDay[day] ?: emptyList()
                        val isSel = day == selected
                        Column(
                            Modifier.weight(1f).aspectRatio(1.1f).clip(RoundedCornerShape(8.dp))
                                .background(if (isSel) cs.primary else Color.Transparent)
                                .clickable { selectedKey = day.toString() },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                n.toString(), fontSize = 13.sp,
                                color = if (isSel) cs.onPrimary else cs.onSurface,
                                fontWeight = if (day == today) FontWeight.ExtraBold else FontWeight.Medium,
                            )
                            Row(Modifier.height(6.dp).padding(top = 1.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                items.take(4).forEach { t ->
                                    val (fg, _) = statusColors(t, now)
                                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (isSel) cs.onPrimary else fg))
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Legend(cs.primary, "Por hacer"); Legend(sc.warn, "Pausada"); Legend(sc.on, "Hecha"); Legend(cs.error, "Vencida")
            }
        }
    }
    val items = (byDay[selected] ?: emptyList()).sortedBy { it.dueAt }
    GroupTitle(Dates.dayLabel(selected), sc.muted)
    if (items.isEmpty()) EmptyCard("Sin tareas ese día.")
    items.forEach { t -> TaskCard(t, store, now, onToggle = {}) { onOpen(t.id) } }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, color = LocalStateColors.current.muted, fontSize = 11.sp)
    }
}

// ------------------------------------------------------------ detalle

private enum class TaskMode { Detail, Pause, Finish }

@Composable
private fun TaskSheet(t: Task, store: Store, vm: DataViewModel, onEdit: () -> Unit, onDismiss: () -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val now = rememberNow(1000)
    val me = store.me ?: return
    var mode by remember { mutableStateOf(TaskMode.Detail) }
    var confirmTrash by remember { mutableStateOf(false) }
    val readOnly = LocalReadOnly.current
    val mine = t.isFor(me.id)
    val canWork = mine || t.isFree
    val canEdit = store.isAdmin || t.createdBy == me.id || mine || t.isFree
    val inShift = store.openOf(me.id) != null

    when (mode) {
        TaskMode.Pause -> { PauseSheet(t, store, vm, onBack = { mode = TaskMode.Detail }, onDone = onDismiss); return }
        TaskMode.Finish -> { FinishSheet(t, store, vm, onBack = { mode = TaskMode.Detail }, onDone = onDismiss); return }
        else -> {}
    }

    Sheet(t.title, onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val (fg, bg) = statusColors(t, now)
            Pill(if (t.overdue(now) && t.status == TaskStatus.TODO) "Vencida" else TaskStatus.label(t.status), fg, bg)
            when (Priority.of(t.priority)) {
                Priority.Alta -> Tag("Prioridad alta", cs.error, cs.error.copy(alpha = 0.15f))
                Priority.Baja -> Tag("Prioridad baja", sc.muted, cs.surfaceVariant)
                else -> Tag("Prioridad media", sc.warn, sc.warnBg)
            }
            Spacer(Modifier.weight(1f))
            if (canEdit && !readOnly) {
                IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.Edit, contentDescription = "Editar", tint = sc.muted) }
                IconButton(onClick = { confirmTrash = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.Delete, contentDescription = "Mandar a la papelera", tint = sc.muted) }
            }
        }
        t.notes?.let { Text(it, color = sc.muted, fontSize = 14.sp) }
        stuckDays(t, store, now)?.let { n ->
            Text(
                "Lleva $n días pausada sin que nadie la toque. Retomala, soltala o editala para cambiarle la fecha.",
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(sc.warnBg).padding(horizontal = 12.dp, vertical = 10.dp),
                color = sc.warn, fontSize = 13.sp,
            )
        }

        Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceVariant.copy(alpha = 0.5f))) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                InfoRow("Para", if (t.isFree) "Libre · la toma quien la empiece" else peopleLabel(t.people, store), if (t.isFree) cs.primary else null)
                HorizontalDivider(color = cs.outline)
                InfoRow("Vence", if (t.dueAt == null) "Sin fecha" else dueLabel(t), if (t.overdue(now)) cs.error else null)
                if (t.remindMinutes != null) { HorizontalDivider(color = cs.outline); InfoRow("Aviso", remindLabel(t.remindMinutes)) }
                if (t.repeat != Repeat.None.key) { HorizontalDivider(color = cs.outline); InfoRow("Repite", Repeat.of(t.repeat).label) }
                if (t.workedSeconds > 0 || t.running) { HorizontalDivider(color = cs.outline); InfoRow("Tiempo", Calc.dur(t.workedMs(now))) }
                HorizontalDivider(color = cs.outline)
                InfoRow("Creó", "${store.member(t.createdBy)?.shortName ?: "—"}${t.createdAt?.let { " · ${Dates.dateTime(it)}" } ?: ""}")
                if (t.isDone) { HorizontalDivider(color = cs.outline); InfoRow("Hecha", "${store.member(t.doneBy)?.shortName ?: ""} · ${t.doneAt?.let { Dates.dateTime(it) } ?: ""}", sc.on) }
            }
        }

        if (t.steps.isNotEmpty()) {
            FieldLabel("Pasos · ${t.stepsDone}/${t.steps.size}")
            t.sortedSteps.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = (canEdit || s.assigneeId == me.id) && !readOnly && !t.isDone) { vm.run { TaskRepo.toggleStep(s.id, !s.done) } }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (s.done) sc.on else Color.Transparent)
                            .then(if (s.done) Modifier else Modifier.border(2.dp, sc.muted.copy(alpha = 0.7f), RoundedCornerShape(6.dp))),
                        contentAlignment = Alignment.Center,
                    ) { if (s.done) Icon(Icons.Filled.Check, contentDescription = null, tint = cs.background, modifier = Modifier.size(15.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Text(s.text, Modifier.weight(1f), fontSize = 15.sp, color = if (s.done) sc.muted else cs.onSurface, textDecoration = if (s.done) TextDecoration.LineThrough else null)
                    s.assigneeId?.let { a ->
                        Spacer(Modifier.width(8.dp))
                        Tag(if (a == me.id) "Vos" else store.member(a)?.shortName ?: "—", if (a == me.id) cs.primary else sc.muted, cs.surfaceVariant)
                    }
                }
            }
        }

        // acciones
        when {
            t.isDone -> {
                if (canEdit) OutlinedButton(
                    onClick = { vm.run("Tarea reabierta") { TaskRepo.reopen(t) }; onDismiss() }, enabled = !readOnly,
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp),
                ) { Text("Reabrir", maxLines = 1) }
            }
            t.running && t.runner == me.id -> {
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = sc.onBg)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(Calc.clock(t.workedMs(now)), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 40.sp, color = sc.on)
                        Text(
                            if (t.autoShift) "Tu jornada la prendió esta tarea · se apaga al pausar o terminar" else "Dentro de tu jornada",
                            color = sc.on.copy(alpha = 0.8f), fontSize = 12.5.sp, textAlign = TextAlign.Center,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { mode = TaskMode.Pause }, enabled = !readOnly,
                        modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(12.dp),
                    ) { Text("Pausar", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = sc.warn) }
                    SlideToConfirm("Terminar ››", Modifier.weight(1.4f), enabled = !readOnly) { mode = TaskMode.Finish }
                }
            }
            t.running -> Text("En curso por ${store.nameOf(t.runner)}.", color = sc.muted, fontSize = 13.sp)
            canWork -> {
                if (!inShift) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(sc.warnBg).padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("No estás en turno. Al empezar se prende tu jornada y se apaga cuando termines o pauses la tarea.", color = sc.warn, fontSize = 13.sp)
                    }
                }
                BigButton(
                    when { t.isFree -> "Tomar y empezar"; t.status == TaskStatus.PAUSED -> "Retomar"; else -> "Empezar" },
                ) {
                    vm.run(if (inShift) "Tarea en curso" else "Tarea en curso · jornada iniciada") { s -> TaskRepo.start(t, me, s) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { mode = TaskMode.Finish }, enabled = !readOnly,
                        modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp),
                    ) { Text("Marcar hecha", maxLines = 1) }
                    if (me.id in t.people) OutlinedButton(
                        onClick = {
                            vm.run(if (t.people.size > 1) "Te bajaste: sigue de los demás" else "La soltaste: quedó libre") { TaskRepo.release(t, me) }
                            onDismiss()
                        }, enabled = !readOnly,
                        modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(12.dp),
                    ) { Text("Soltar", maxLines = 1) }
                }
            }
            else -> Text("Esta tarea es de ${peopleLabel(t.people, store)}.", color = sc.muted, fontSize = 13.sp)
        }

        val ctx = androidx.compose.ui.platform.LocalContext.current
        OutlinedButton(
            onClick = { shareTask(ctx, t, store) },
            modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp),
        ) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Compartir por WhatsApp", maxLines = 1)
        }

        Comments(t, store, vm)
    }

    if (confirmTrash) {
        Confirm(
            "Mandar a la papelera", "La tarea “${t.title}” va a la papelera (en Historial) y se borra en 30 días. Desde ahí se puede restaurar.", "Sí, mandar",
            onConfirm = { confirmTrash = false; vm.run("Tarea en la papelera") { TaskRepo.trash(t.id) }; onDismiss() },
            onDismiss = { confirmTrash = false },
        )
    }
}

internal fun remindLabel(m: Int?): String = when (m) {
    null -> "Sin aviso"
    15 -> "15 min antes"
    60 -> "1 h antes"
    1440 -> "1 día antes"
    else -> if (m % 60 == 0) "${m / 60} h antes" else "$m min antes"
}

@Composable
private fun InfoRow(label: String, value: String, color: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(80.dp), color = LocalStateColors.current.muted, fontSize = 13.5.sp)
        Text(value, color = color ?: MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = if (color != null) FontWeight.SemiBold else null)
    }
}

@Composable
private fun Comments(t: Task, store: Store, vm: DataViewModel) {
    val sc = LocalStateColors.current
    val me = store.me ?: return
    var text by remember { mutableStateOf("") }
    FieldLabel(if (t.comments.isEmpty()) "Comentarios" else "Comentarios · ${t.comments.size}")
    t.comments.sortedBy { it.createdAt }.forEach { c ->
        Row(verticalAlignment = Alignment.Top) {
            MemberAvatar(store.member(c.memberId), on = true, size = 28)
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier.clip(RoundedCornerShape(topStart = 4.dp, topEnd = 12.dp, bottomEnd = 12.dp, bottomStart = 12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                c.text?.let { Text(it, fontSize = 14.sp) }
                Text("${store.member(c.memberId)?.shortName ?: ""} · ${Dates.dateTime(c.createdAt)}", color = sc.muted, fontSize = 11.5.sp)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.take(500) }, Modifier.weight(1f),
            placeholder = { Text("Escribí un comentario") }, maxLines = 4, enabled = !LocalReadOnly.current,
            shape = RoundedCornerShape(24.dp),
        )
        IconButton(
            onClick = { val v = text; text = ""; vm.run("Comentario agregado") { TaskRepo.comment(t.id, me, v) } },
            enabled = text.isNotBlank() && !LocalReadOnly.current,
        ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Mandar comentario", tint = MaterialTheme.colorScheme.primary) }
    }
}

// ------------------------------------------------------------ pausar y terminar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PauseSheet(t: Task, store: Store, vm: DataViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val me = store.me ?: return
    val now = rememberNow(1000)
    var pickDate by remember { mutableStateOf(false) }
    fun pause(due: Instant?, keep: Boolean, release: Boolean, msg: String) {
        vm.run(msg) { s -> TaskRepo.pause(t, me, s, due, keep, release) }
        onDone()
    }
    Sheet("¿Para cuándo la pasás?", onBack) {
        Text(
            "Queda pausada con ${Calc.dur(t.workedMs(now))}" + (if (t.steps.isNotEmpty()) " y ${t.stepsDone}/${t.steps.size} pasos hechos" else "") +
                (if (t.autoShift) ". Tu jornada se apaga porque la prendió esta tarea." else "."),
            color = sc.muted, fontSize = 13.5.sp,
        )
        val tomorrow = tomorrowFor(t)
        OptionRow("Mañana", "${Dates.short(tomorrow)}${if (t.allDay || t.dueAt == null) "" else " · ${Calc.hm(tomorrow)}"}", highlight = true) {
            pause(tomorrow, keep = false, release = false, msg = "Pausada · la pasaste a mañana")
        }
        OptionRow("Elegir fecha", "›") { pickDate = true }
        OptionRow("Dejar la fecha igual", if (t.dueAt == null) "Sin fecha" else dueLabel(t)) {
            pause(null, keep = true, release = false, msg = "Tarea pausada")
        }
        HorizontalDivider(color = cs.outline)
        TextButton(onClick = { pause(null, keep = true, release = true, msg = "Pausada y libre para otro") }, modifier = Modifier.fillMaxWidth()) {
            Text("Soltarla para que la termine otro", color = sc.warn, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Seguir trabajando", color = sc.muted) }
    }
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = Dates.startOf(Dates.today().plus(1, DateTimeUnit.DAY)).toEpochMilliseconds() + 12 * 3_600_000L)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val day = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date
                        val time = if (t.dueAt != null && !t.allDay) t.dueAt.toLocalDateTime(Dates.tz).time else LocalTime(18, 0)
                        pause(dayAt(day, time), keep = false, release = false, msg = "Pausada · la pasaste al ${Dates.shortDay(day)}")
                    }
                    pickDate = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancelar") } },
        ) { DatePicker(state = state, showModeToggle = false) }
    }
}

@Composable
private fun OptionRow(title: String, right: String, highlight: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
            .background(if (highlight) cs.primaryContainer else cs.surfaceVariant)
            .clickable(enabled = !LocalReadOnly.current, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), fontWeight = if (highlight) FontWeight.Bold else FontWeight.Medium, color = if (highlight) cs.onPrimaryContainer else cs.onSurface)
        Text(right, color = LocalStateColors.current.muted, fontSize = 13.sp)
    }
}

@Composable
private fun FinishSheet(t: Task, store: Store, vm: DataViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val me = store.me ?: return
    val now = rememberNow(1000)
    var comment by remember { mutableStateOf("") }
    Sheet("Terminar “${t.title}”", onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (t.workedMs(now) > 0) Fact2("Tiempo", Calc.dur(t.workedMs(now)), sc.on, sc.onBg, Modifier.weight(1f))
            if (t.steps.isNotEmpty()) Fact2("Pasos", "${t.stepsDone}/${t.steps.size}", cs.onSurface, cs.surfaceVariant, Modifier.weight(1f))
        }
        OutlinedTextField(
            comment, { comment = it.take(500) }, Modifier.fillMaxWidth(),
            label = { Text("Comentario (opcional)") }, placeholder = { Text("Cómo quedó, qué faltó…") }, minLines = 2, maxLines = 4,
        )
        if (t.running && t.autoShift) Text("Al marcarla hecha se apaga tu jornada, porque la prendió esta tarea.", color = sc.muted, fontSize = 13.sp)
        if (t.repeat != Repeat.None.key) Text("Se repite: se crea la próxima para el ${TaskRepo.nextRepeat(t, now)?.let { Dates.short(it) } ?: ""}.", color = sc.muted, fontSize = 13.sp)
        BigButton("Marcar hecha") {
            val c = comment
            vm.run("Tarea hecha") { s -> TaskRepo.finish(t, me, s, c) }
            onDone()
        }
    }
}

@Composable
private fun Fact2(label: String, value: String, fg: Color, bg: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, color = fg.copy(alpha = 0.8f), fontSize = 12.sp)
        Text(value, color = fg, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp)
    }
}

// ------------------------------------------------------------ nueva / editar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskEditorSheet(task: Task?, store: Store, vm: DataViewModel, defaultMine: Boolean, onDismiss: () -> Unit) {
    val sc = LocalStateColors.current
    val me = store.me ?: return
    var d by remember { mutableStateOf(task?.let { TaskDraft.of(it) } ?: TaskDraft(people = if (defaultMine) listOf(me.id) else emptyList())) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var newStep by remember { mutableStateOf("") }
    val today = Dates.today()
    val dueDay = d.dueAt?.let { Dates.dateOf(it) }
    fun setDay(day: LocalDate?) {
        d = if (day == null) d.copy(dueAt = null, allDay = false)
        else {
            val time = if (d.dueAt != null && !d.allDay) d.dueAt!!.toLocalDateTime(Dates.tz).time else null
            d.copy(dueAt = dayAt(day, time ?: LocalTime(12, 0)), allDay = time == null)
        }
    }

    Sheet(if (task == null) "Nueva tarea" else "Editar tarea", onDismiss) {
        OutlinedTextField(d.title, { d = d.copy(title = it.take(120)) }, Modifier.fillMaxWidth(), label = { Text("Qué hay que hacer") }, singleLine = true)
        OutlinedTextField(d.notes, { d = d.copy(notes = it.take(1000)) }, Modifier.fillMaxWidth(), label = { Text("Nota (opcional)") }, maxLines = 4)

        FieldLabel("Para quién")
        ChipRow {
            // sin el SQL de "varias personas" en la base, se elige una sola
            fun toggle(id: String) {
                d = d.copy(people = if (id in d.people) d.people - id else if (TaskRepo.peopleReady) d.people + id else listOf(id))
            }
            Chip("Libre", d.people.isEmpty()) { d = d.copy(people = emptyList()) }
            Chip("Yo", me.id in d.people) { toggle(me.id) }
            store.active.filter { it.id != me.id }.forEach { m -> Chip(m.shortName, m.id in d.people) { toggle(m.id) } }
        }
        when {
            d.people.isEmpty() -> "Libre: la toma quien la empiece."
            d.people.size == 1 && TaskRepo.peopleReady -> "Tocá más nombres para dársela a varios."
            d.people.size == 1 -> null
            else -> "Es de ${d.people.size} personas: cualquiera de ellas la puede empezar."
        }?.let { Text(it, color = sc.muted, fontSize = 12.5.sp) }

        FieldLabel("Fecha (opcional)")
        ChipRow {
            Chip("Sin fecha · por hacer", dueDay == null) { setDay(null) }
            Chip("Hoy", dueDay == today) { setDay(today) }
            Chip("Mañana", dueDay == today.plus(1, DateTimeUnit.DAY)) { setDay(today.plus(1, DateTimeUnit.DAY)) }
            val other = dueDay != null && dueDay != today && dueDay != today.plus(1, DateTimeUnit.DAY)
            Chip(if (other) Dates.shortDay(dueDay!!) else "Elegir…", other) { pickDate = true }
        }
        if (d.dueAt != null) {
            ChipRow {
                Chip("Todo el día", d.allDay) { d = d.copy(allDay = true) }
                Chip(if (d.allDay) "Poner hora" else "A las ${Calc.hm(d.dueAt!!)}", !d.allDay) { pickTime = true }
            }
            FieldLabel("Avisarle")
            ChipRow {
                listOf<Int?>(null, 15, 60, 1440).forEach { m -> Chip(remindLabel(m), d.remindMinutes == m) { d = d.copy(remindMinutes = m) } }
            }
        }

        FieldLabel("Prioridad")
        Segmented(Priority.entries, d.priority, { it.label }) { d = d.copy(priority = it) }
        FieldLabel("Repite")
        Segmented(Repeat.entries, d.repeat, { it.short }) { d = d.copy(repeat = it) }

        FieldLabel("Pasos (opcional)")
        d.steps.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).border(2.dp, sc.muted.copy(alpha = 0.7f), RoundedCornerShape(5.dp)))
                Spacer(Modifier.width(10.dp))
                Text(s.text, Modifier.weight(1f), fontSize = 14.5.sp)
                if (TaskRepo.peopleReady) StepWho(s.assigneeId, store, me.id) { who -> d = d.copy(steps = d.steps.mapIndexed { j, x -> if (j == i) x.copy(assigneeId = who) else x }) }
                IconButton(onClick = { d = d.copy(steps = d.steps.filterIndexed { j, _ -> j != i }) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Quitar paso", tint = sc.muted, modifier = Modifier.size(18.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newStep, { newStep = it.take(120) }, Modifier.weight(1f), placeholder = { Text("Agregar paso") }, singleLine = true)
            IconButton(onClick = { d = d.copy(steps = d.steps + StepDraft(newStep.trim())); newStep = "" }, enabled = newStep.isNotBlank()) {
                Icon(Icons.Filled.Check, contentDescription = "Agregar paso", tint = MaterialTheme.colorScheme.primary)
            }
        }

        BigButton(if (task == null) "Crear tarea" else "Guardar", enabled = d.title.isNotBlank()) {
            val draft = if (newStep.isNotBlank()) d.copy(steps = d.steps + StepDraft(newStep.trim())) else d
            if (task == null) {
                val pos = (store.tasks.maxOfOrNull { it.position } ?: 0.0) + 1
                vm.run("Tarea creada") { TaskRepo.create(draft, me, pos) }
            } else {
                vm.run("Tarea guardada") { TaskRepo.update(task, draft) }
            }
            onDismiss()
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = Dates.startOf(dueDay ?: today).toEpochMilliseconds() + 12 * 3_600_000L)
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> setDay(Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                    pickDate = false
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancelar") } },
        ) { DatePicker(state = state, showModeToggle = false) }
    }
    if (pickTime && d.dueAt != null) {
        val base = if (d.allDay) dayAt(dueDay!!, LocalTime(18, 0)) else d.dueAt!!
        TimeDialog(base, onDismiss = { pickTime = false }) { hh, mi ->
            d = d.copy(dueAt = dayAt(dueDay!!, LocalTime(hh, mi)), allDay = false)
            pickTime = false
        }
    }
}

/**
 * Días que lleva pausada sin que nadie la toque, si son 3 o más ("trabada").
 * Cuenta desde la última vez que se trabajó en ella.
 */
internal fun stuckDays(t: Task, store: Store, now: Instant): Int? {
    if (t.status != TaskStatus.PAUSED) return null
    val last = store.taskSessions.filter { it.taskId == t.id }.map { it.endAt ?: it.startAt }.maxOrNull() ?: t.createdAt ?: return null
    val days = (now - last).inWholeDays.toInt()
    return days.takeIf { it >= 3 }
}

/** Texto de la tarea para mandar por WhatsApp (con *negrita* y lista de pasos). */
internal fun taskShareText(t: Task, store: Store): String = buildString {
    appendLine("*${t.title}*")
    t.notes?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
    appendLine()
    appendLine("📅 " + if (t.dueAt == null) "Sin fecha" else dueLabel(t))
    val who = if (t.isFree) "Libre (la toma quien la empiece)"
    else t.people.joinToString(", ") { store.member(it)?.name ?: "—" }
    appendLine("👤 $who")
    if (t.priority == Priority.Alta.key) appendLine("❗ Prioridad alta")
    appendLine("📌 ${TaskStatus.label(t.status)}")
    if (t.steps.isNotEmpty()) {
        appendLine()
        appendLine("Pasos (${t.stepsDone}/${t.steps.size}):")
        t.sortedSteps.forEach { s ->
            val by = s.assigneeId?.let { " · ${store.member(it)?.shortName ?: "—"}" } ?: ""
            appendLine((if (s.done) "✅ " else "⬜ ") + s.text + by)
        }
    }
    appendLine()
    append("Abrila en la app: ${DeepLink.webUrl(t.id)}")
}

/** Abre WhatsApp con el texto; si no está, el menú de compartir de Android. */
internal fun shareTask(ctx: android.content.Context, t: Task, store: Store) {
    val text = taskShareText(t, store)
    val base = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TEXT, text)
    for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
        val ok = runCatching { ctx.startActivity(android.content.Intent(base).setPackage(pkg)) }.isSuccess
        if (ok) return
    }
    runCatching { ctx.startActivity(android.content.Intent.createChooser(base, "Compartir tarea")) }
}

/** "Vos, Lihuel y Martín". */
private fun peopleLabel(ids: List<String>, store: Store): String {
    val names = ids.map { if (it == store.me?.id) "vos" else store.member(it)?.shortName ?: "alguien" }
        .mapIndexed { i, n -> if (i == 0) n.replaceFirstChar { it.uppercase() } else n }
    return if (names.size <= 1) names.firstOrNull() ?: "" else names.dropLast(1).joinToString(", ") + " y " + names.last()
}

/** Quién hace este paso: toca y elegís (o "Cualquiera"). */
@Composable
private fun StepWho(assigneeId: String?, store: Store, meId: String, onPick: (String?) -> Unit) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            when (assigneeId) { null -> "Cualquiera"; meId -> "Yo"; else -> store.member(assigneeId)?.shortName ?: "—" },
            Modifier.clip(RoundedCornerShape(8.dp)).background(cs.surfaceVariant).clickable { open = true }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            color = if (assigneeId == null) sc.muted else cs.primary, fontSize = 12.5.sp, maxLines = 1,
        )
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Cualquiera") }, onClick = { onPick(null); open = false })
            androidx.compose.material3.DropdownMenuItem(text = { Text("Yo") }, onClick = { onPick(meId); open = false })
            store.active.filter { it.id != meId }.forEach { m ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(m.shortName) }, onClick = { onPick(m.id); open = false })
            }
        }
    }
}

/** Chips que bajan de línea si no entran. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ChipRow(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

// ------------------------------------------------------------ en la jornada (Historial)

/** Lo que se hizo en una jornada: tareas trabajadas y las que vencían ese día y no se hicieron. */
@Composable
internal fun ShiftTasks(shiftId: String, memberId: String, day: LocalDate, store: Store) {
    val sc = LocalStateColors.current
    val cs = MaterialTheme.colorScheme
    val worked = store.tasksOf(shiftId)
    val missed = store.tasks.filter { t ->
        t.isFor(memberId) && t.dueAt != null && Dates.dateOf(t.dueAt) == day && worked.none { it.first.id == t.id } &&
            (!t.isDone || (t.doneAt != null && Dates.dateOf(t.doneAt) > day))
    }
    if (worked.isEmpty() && missed.isEmpty()) return
    FieldLabel("Tareas de la jornada · ${worked.count { (_, ss) -> ss.any { it.outcome == TaskStatus.DONE } }} de ${worked.size + missed.size} hechas")
    worked.forEach { (t, ss) ->
        val done = ss.any { it.outcome == TaskStatus.DONE }
        val ms = ss.sumOf { ((it.endAt ?: kotlinx.datetime.Clock.System.now()) - it.startAt).inWholeMilliseconds }
        val lastComment = t.comments.filter { c -> ss.any { c.createdAt >= it.startAt && c.createdAt <= (it.endAt ?: c.createdAt) + 5.minutes } }
            .maxByOrNull { it.createdAt }
        Row(verticalAlignment = Alignment.Top) {
            Box(
                Modifier.padding(top = 2.dp).size(20.dp).clip(RoundedCornerShape(6.dp)).background(if (done) sc.on else sc.warnBg),
                contentAlignment = Alignment.Center,
            ) { if (done) Icon(Icons.Filled.Check, contentDescription = null, tint = cs.background, modifier = Modifier.size(14.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Text(
                    (if (done) "Hecha" else if (ss.any { it.endAt == null }) "En curso" else "Pausada") +
                        (if (ms > 60_000) " · ${Calc.dur(ms)}" else "") +
                        (if (t.steps.isNotEmpty()) " · ${t.stepsDone}/${t.steps.size} pasos" else ""),
                    color = if (done) sc.on else sc.warn, fontSize = 12.5.sp,
                )
                lastComment?.text?.let { Text("“$it”", color = sc.muted, fontSize = 12.5.sp) }
            }
        }
    }
    missed.forEach { t ->
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 2.dp).size(20.dp).border(2.dp, cs.error, RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
                Text("No se hizo · vencía ${dueLabel(t).lowercase()}", color = cs.error, fontSize = 12.5.sp)
            }
        }
    }
}
