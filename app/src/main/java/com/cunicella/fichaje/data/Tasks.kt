package com.cunicella.fichaje.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ------------------------------------------------------------ modelos

@Serializable
data class TaskStep(
    val id: String,
    @SerialName("task_id") val taskId: String,
    val text: String,
    val done: Boolean = false,
    val position: Int = 0,
    /** Responsable del paso; null = cualquiera de la tarea. */
    @SerialName("assignee_id") val assigneeId: String? = null,
)

@Serializable
data class TaskComment(
    val id: String,
    @SerialName("task_id") val taskId: String,
    @SerialName("member_id") val memberId: String? = null,
    val text: String? = null,
    @SerialName("photo_path") val photoPath: String? = null,
    @SerialName("created_at") val createdAt: Instant,
)

@Serializable
data class TaskSession(
    val id: String,
    @SerialName("task_id") val taskId: String,
    @SerialName("member_id") val memberId: String,
    @SerialName("shift_id") val shiftId: String? = null,
    @SerialName("start_at") val startAt: Instant,
    @SerialName("end_at") val endAt: Instant? = null,
    val outcome: String? = null,
)

@Serializable
data class Task(
    val id: String,
    val title: String,
    val notes: String? = null,
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("assignee_id") val assigneeId: String? = null,
    /** Otras personas a las que también está asignada. */
    @SerialName("co_assignees") val coAssignees: List<String> = emptyList(),
    /** Quién la tiene en curso ahora. */
    @SerialName("running_by") val runningBy: String? = null,
    /** Si es la revisión de una máquina. */
    @SerialName("equipment_id") val equipmentId: String? = null,
    /** Si es la renovación de un vencimiento. */
    @SerialName("deadline_id") val deadlineId: String? = null,
    val status: String = TaskStatus.TODO,
    val priority: String = "media",
    @SerialName("due_at") val dueAt: Instant? = null,
    @SerialName("all_day") val allDay: Boolean = false,
    @SerialName("remind_minutes") val remindMinutes: Int? = null,
    val repeat: String = "none",
    val position: Double = 0.0,
    @SerialName("worked_seconds") val workedSeconds: Long = 0,
    @SerialName("started_at") val startedAt: Instant? = null,
    @SerialName("session_shift") val sessionShift: String? = null,
    @SerialName("auto_shift") val autoShift: Boolean = false,
    @SerialName("done_at") val doneAt: Instant? = null,
    @SerialName("done_by") val doneBy: String? = null,
    @SerialName("created_at") val createdAt: Instant? = null,
    @SerialName("deleted_at") val deletedAt: Instant? = null,
    @SerialName("task_steps") val steps: List<TaskStep> = emptyList(),
    @SerialName("task_comments") val comments: List<TaskComment> = emptyList(),
) {
    val isDone get() = status == TaskStatus.DONE
    val running get() = status == TaskStatus.RUNNING
    val isFree get() = assigneeId == null && coAssignees.isEmpty()
    /** Todas las personas a las que está asignada (vacía = libre). */
    val people: List<String> get() = (listOfNotNull(assigneeId) + coAssignees).distinct()
    /** Quién la está haciendo ahora. */
    val runner: String? get() = if (running) runningBy ?: assigneeId else null
    /** Es de esta persona: asignada, entre varias, o con un paso a su nombre. */
    fun isFor(memberId: String?) = memberId != null && (memberId in people || steps.any { it.assigneeId == memberId })
    val sortedSteps get() = steps.sortedBy { it.position }
    val stepsDone get() = steps.count { it.done }

    /** Tiempo total trabajado, contando la sesión en curso. */
    fun workedMs(now: Instant): Long = workedSeconds * 1000 + (startedAt?.let { (now - it).inWholeMilliseconds.coerceAtLeast(0) } ?: 0)

    /** Vence a fin del día si es "todo el día". */
    val deadline: Instant? get() = dueAt?.let { d ->
        if (allDay) Dates.startOf(Dates.dateOf(d).plus(1, DateTimeUnit.DAY)) else d
    }

    fun overdue(now: Instant) = !isDone && deadline?.let { it < now } == true
}

object TaskStatus {
    const val TODO = "por_hacer"; const val RUNNING = "en_curso"; const val PAUSED = "pausada"; const val DONE = "hecha"
    fun label(s: String) = when (s) { RUNNING -> "En curso"; PAUSED -> "Pausada"; DONE -> "Hecha"; else -> "Por hacer" }
}

enum class Priority(val key: String, val label: String) {
    Baja("baja", "Baja"), Media("media", "Media"), Alta("alta", "Alta");
    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } ?: Media }
}

enum class Repeat(val key: String, val label: String, val short: String) {
    None("none", "No se repite", "No"), Daily("daily", "Todos los días", "Diaria"),
    Weekly("weekly", "Todas las semanas", "Semanal"), Monthly("monthly", "Todos los meses", "Mensual");
    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } ?: None }
}

@Serializable
data class NewTask(
    val title: String,
    val notes: String? = null,
    @SerialName("created_by") val createdBy: String?,
    @SerialName("assignee_id") val assigneeId: String?,
    @SerialName("co_assignees") val coAssignees: List<String> = emptyList(),
    val priority: String = "media",
    @SerialName("due_at") val dueAt: Instant? = null,
    @SerialName("all_day") val allDay: Boolean = false,
    @SerialName("remind_minutes") val remindMinutes: Int? = null,
    val repeat: String = "none",
    val position: Double = 0.0,
)

@Serializable
private data class NewStep(
    @SerialName("task_id") val taskId: String,
    val text: String,
    val done: Boolean = false,
    val position: Int,
    @SerialName("assignee_id") val assigneeId: String? = null,
)

@Serializable
private data class NewSession(
    @SerialName("task_id") val taskId: String,
    @SerialName("member_id") val memberId: String,
    @SerialName("shift_id") val shiftId: String?,
    @SerialName("start_at") val startAt: Instant,
    @SerialName("end_at") val endAt: Instant? = null,
    val outcome: String? = null,
)

@Serializable
private data class NewComment(
    @SerialName("task_id") val taskId: String,
    @SerialName("member_id") val memberId: String,
    val text: String?,
    @SerialName("photo_path") val photoPath: String? = null,
)

/** Lo que se edita en la hoja de nueva tarea / editar. */
/** Un paso en la hoja de edición: texto y, opcional, quién lo hace. */
data class StepDraft(val text: String, val assigneeId: String? = null)

data class TaskDraft(
    val title: String = "",
    val notes: String = "",
    /** Para quién: vacía = libre; la primera queda como asignada principal. */
    val people: List<String> = emptyList(),
    val priority: Priority = Priority.Media,
    val dueAt: Instant? = null,
    val allDay: Boolean = false,
    val remindMinutes: Int? = null,
    val repeat: Repeat = Repeat.None,
    val steps: List<StepDraft> = emptyList(),
) {
    val assigneeId get() = people.firstOrNull()
    val coAssignees get() = people.drop(1)

    companion object {
        fun of(t: Task) = TaskDraft(
            t.title, t.notes ?: "", t.people, Priority.of(t.priority), t.dueAt, t.allDay, t.remindMinutes, Repeat.of(t.repeat),
            t.sortedSteps.map { StepDraft(it.text, it.assigneeId) },
        )
    }
}

// ------------------------------------------------------------ servidor

/** Tareas en Supabase. Si la base todavía no tiene las tablas, la app sigue andando sin ellas. */
object TaskRepo {
    private val db get() = Supa.client
    private val full = Columns.raw("*, task_steps(*), task_comments(*)")

    /** true si la base ya tiene "varias personas" y "pasos con responsable" (SQL del 2026-12-05). */
    @Volatile var peopleReady = false
        private set

    suspend fun all(): List<Task> {
        peopleReady = runCatching { db.from("task_steps").select(Columns.raw("assignee_id")) { limit(1) } }.isSuccess
        return db.from("tasks").select(full) {
            filter { exact("deleted_at", null) }
            order("position", Order.ASCENDING)
        }.decodeList()
    }

    suspend fun sessions(): List<TaskSession> =
        db.from("task_sessions").select { order("start_at", Order.DESCENDING); limit(3000) }.decodeList()

    suspend fun calendarToken(): String = db.postgrest.rpc("my_calendar_token").decodeAs<String>()

    suspend fun create(d: TaskDraft, me: Member, position: Double) {
        val t: Task = db.from("tasks").insert(
            NewTask(
                d.title.trim(), d.notes.trim().ifBlank { null }, me.id, d.assigneeId,
                if (peopleReady) d.coAssignees else emptyList(), d.priority.key,
                d.dueAt, d.allDay, d.remindMinutes, d.repeat.key, position,
            ),
        ) { select() }.decodeSingle()
        insertSteps(t.id, d.steps)
    }

    suspend fun update(t: Task, d: TaskDraft) {
        db.from("tasks").update({
            set("title", d.title.trim())
            set("notes", d.notes.trim().ifBlank { null })
            set("assignee_id", d.assigneeId)
            if (peopleReady) set("co_assignees", d.coAssignees)
            set("priority", d.priority.key)
            set("due_at", d.dueAt?.toString())
            set("all_day", d.allDay)
            set("remind_minutes", d.remindMinutes)
            set("repeat", d.repeat.key)
        }) { filter { eq("id", t.id) } }
        // los pasos que siguen iguales conservan su tilde
        val old = t.sortedSteps
        val used = mutableSetOf<String>()
        val keep = d.steps.map { s -> old.firstOrNull { it.text == s.text.trim() && it.id !in used }?.also { used += it.id } }
        old.filter { o -> o.id !in used }.forEach { db.from("task_steps").delete { filter { eq("id", it.id) } } }
        d.steps.forEachIndexed { i, s ->
            val k = keep[i]
            if (k == null) db.from("task_steps").insert(newStep(t.id, s, i))
            else if (k.position != i || (peopleReady && k.assigneeId != s.assigneeId)) db.from("task_steps").update({
                set("position", i)
                if (peopleReady) set("assignee_id", s.assigneeId)
            }) { filter { eq("id", k.id) } }
        }
    }

    private fun newStep(taskId: String, s: StepDraft, i: Int) =
        NewStep(taskId, s.text.trim(), false, i, if (peopleReady) s.assigneeId else null)

    private suspend fun insertSteps(taskId: String, steps: List<StepDraft>) {
        val rows = steps.filter { it.text.isNotBlank() }.mapIndexed { i, s -> newStep(taskId, s, i) }
        if (rows.isNotEmpty()) db.from("task_steps").insert(rows)
    }

    suspend fun toggleStep(stepId: String, done: Boolean) {
        db.from("task_steps").update({ set("done", done) }) { filter { eq("id", stepId) } }
    }

    suspend fun trash(taskId: String) {
        db.from("tasks").update({ set("deleted_at", Clock.System.now().toString()) }) { filter { eq("id", taskId) } }
    }

    suspend fun restore(taskId: String) {
        db.from("tasks").update({ set<String?>("deleted_at", null) }) { filter { eq("id", taskId) } }
    }

    suspend fun reorder(ids: List<String>, base: Double) {
        ids.forEachIndexed { i, id -> db.from("tasks").update({ set("position", base + i) }) { filter { eq("id", id) } } }
    }

    suspend fun comment(taskId: String, me: Member, text: String) {
        db.from("task_comments").insert(NewComment(taskId, me.id, text.trim()))
    }

    /**
     * Empezar o retomar. Si la tarea está libre, pasa a ser tuya (si otro la tomó antes, avisa).
     * Si no estás en turno, prende tu jornada y queda marcado que la prendió esta tarea.
     * Si tenías otra tarea en curso, esa queda pausada.
     */
    suspend fun start(t: Task, me: Member, store: Store) {
        val now = Clock.System.now()
        if (t.running && t.runner != null && t.runner != me.id) {
            throw IllegalStateException("${store.nameOf(t.runner)} la está haciendo ahora.")
        }
        if (t.isFree) {
            val took: List<Task> = db.from("tasks").update({ set("assignee_id", me.id) }) {
                filter { eq("id", t.id); exact("assignee_id", null) }
                select()
            }.decodeList()
            if (took.isEmpty()) throw IllegalStateException("Otra persona ya tomó esta tarea.")
        } else if (!t.isFor(me.id)) {
            throw IllegalStateException("Esta tarea es de ${t.people.joinToString(" y ") { store.nameOf(it) }}.")
        }
        store.tasks.filter { it.running && it.runner == me.id && it.id != t.id }.forEach { close(it, me, now, TaskStatus.PAUSED) }
        val open = Repo.openShifts().firstOrNull { it.memberId == me.id }
        val shift = open ?: Repo.start(me.id, holiday = false, at = now)
        db.from("task_sessions").insert(NewSession(t.id, me.id, shift.id, now))
        db.from("tasks").update({
            set("status", TaskStatus.RUNNING)
            set("started_at", now.toString())
            set("session_shift", shift.id)
            set("auto_shift", open == null)
            if (peopleReady) set("running_by", me.id)
        }) { filter { eq("id", t.id) } }
    }

    /** Pausar ("no llego"): guarda el tiempo, opcionalmente cambia la fecha o la suelta para otro. */
    suspend fun pause(t: Task, me: Member, store: Store, newDue: Instant?, keepDue: Boolean, release: Boolean) {
        val now = Clock.System.now()
        close(t, me, now, TaskStatus.PAUSED)
        if (!keepDue) db.from("tasks").update({ set("due_at", newDue?.toString()); set("all_day", false) }) { filter { eq("id", t.id) } }
        if (release) release(t, me)
        stopAutoShift(t, me, store, now)
    }

    /** Marcar Hecha, con comentario opcional. Si se repite, se crea la próxima. */
    suspend fun finish(t: Task, me: Member, store: Store, comment: String?) {
        val now = Clock.System.now()
        if (t.running) {
            close(t, me, now, TaskStatus.DONE)
        } else {
            // tildada sin cronómetro: si estás en turno, igual queda registrada en esa jornada
            store.openOf(me.id)?.let { s -> db.from("task_sessions").insert(NewSession(t.id, me.id, s.id, now, now, TaskStatus.DONE)) }
            db.from("tasks").update({ set("status", TaskStatus.DONE) }) { filter { eq("id", t.id) } }
        }
        db.from("tasks").update({
            set("done_at", now.toString())
            set("done_by", me.id)
            if (t.isFree) set("assignee_id", me.id)
        }) { filter { eq("id", t.id) } }
        if (!comment.isNullOrBlank()) comment(t.id, me, comment)
        nextRepeat(t, now)?.let { due ->
            val n: Task = db.from("tasks").insert(
                NewTask(
                    t.title, t.notes, t.createdBy ?: me.id, t.assigneeId, if (peopleReady) t.coAssignees else emptyList(),
                    t.priority, due, t.allDay, t.remindMinutes, t.repeat, t.position,
                ),
            ) { select() }.decodeSingle()
            insertSteps(n.id, t.sortedSteps.map { StepDraft(it.text, it.assigneeId) })
        }
        if (t.running) stopAutoShift(t, me, store, now)
    }

    suspend fun reopen(t: Task) {
        db.from("tasks").update({
            set("status", TaskStatus.TODO)
            set<String?>("done_at", null)
            set<String?>("done_by", null)
        }) { filter { eq("id", t.id) } }
    }

    /**
     * Te bajás de una tarea. Si eras la única persona, queda libre para que la tome otro;
     * si era de varias, sigue siendo de los demás.
     */
    suspend fun release(t: Task, me: Member) {
        val rest = t.people.filter { it != me.id }
        db.from("tasks").update({
            set("assignee_id", rest.firstOrNull())
            if (peopleReady) set("co_assignees", rest.drop(1))
        }) { filter { eq("id", t.id) } }
    }

    private suspend fun close(t: Task, me: Member, now: Instant, status: String) {
        val add = t.startedAt?.let { ((now - it).inWholeSeconds).coerceAtLeast(0) } ?: 0
        db.from("task_sessions").update({
            set("end_at", now.toString())
            set("outcome", status)
        }) { filter { eq("task_id", t.id); exact("end_at", null) } }
        db.from("tasks").update({
            set("status", status)
            set("worked_seconds", t.workedSeconds + add)
            set<String?>("started_at", null)
            set<String?>("session_shift", null)
            set("auto_shift", false)
            if (peopleReady) set<String?>("running_by", null)
        }) { filter { eq("id", t.id) } }
    }

    /** Si la jornada la prendió esta tarea y no queda otra en curso, se apaga. */
    private suspend fun stopAutoShift(t: Task, me: Member, store: Store, now: Instant) {
        val shiftId = t.sessionShift ?: return
        if (!t.autoShift) return
        if (store.tasks.any { it.id != t.id && it.running && it.sessionShift == shiftId }) return
        Repo.stopById(shiftId, Calc.currentRate(me, store.settings), now)
    }

    /** Fecha de la próxima repetición, a partir del vencimiento (o de hoy si ya pasó). */
    fun nextRepeat(t: Task, now: Instant): Instant? {
        val r = Repeat.of(t.repeat)
        if (r == Repeat.None) return null
        val tz = Dates.tz
        var d = (t.dueAt ?: now).toLocalDateTime(tz)
        fun step(x: LocalDateTime): LocalDateTime {
            val date = when (r) {
                Repeat.Daily -> x.date.plus(1, DateTimeUnit.DAY)
                Repeat.Weekly -> x.date.plus(7, DateTimeUnit.DAY)
                else -> x.date.plus(1, DateTimeUnit.MONTH)
            }
            return LocalDateTime(date, x.time)
        }
        d = step(d)
        while (d.toInstant(tz) < now) d = step(d)
        return d.toInstant(tz)
    }
}

/** Mañana a la misma hora del vencimiento (o a las 18 si no tenía hora). */
fun tomorrowFor(t: Task): Instant {
    val tz = Dates.tz
    val day = Dates.today().plus(1, DateTimeUnit.DAY)
    val time = if (t.dueAt != null && !t.allDay) t.dueAt.toLocalDateTime(tz).time else LocalTime(18, 0)
    return LocalDateTime(day, time).toInstant(tz)
}

fun dayAt(day: LocalDate, time: LocalTime): Instant = LocalDateTime(day, time).toInstant(Dates.tz)
