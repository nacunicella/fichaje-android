package com.cunicella.fichaje.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Algo que vence y hay que renovar: matafuegos, seguro, VTV, habilitación… */
@Serializable
data class Deadline(
    val id: String,
    val name: String,
    val notes: String? = null,
    @SerialName("due_date") val dueDate: LocalDate,
    /** Cada cuántos meses se renueva; 0 = una sola vez. */
    @SerialName("renew_months") val renewMonths: Int = 12,
    /** Cuántos días antes avisa y aparece la tarea. */
    @SerialName("lead_days") val leadDays: Int = 15,
    @SerialName("assignee_id") val assigneeId: String? = null,
    @SerialName("last_done") val lastDone: LocalDate? = null,
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("deleted_at") val deletedAt: Instant? = null,
) {
    fun daysLeft(today: LocalDate = Dates.today()): Int = today.daysUntil(dueDate)
    /** Ya está dentro del aviso (o vencido). */
    fun near(today: LocalDate = Dates.today()): Boolean = daysLeft(today) <= leadDays
}

/** Cada cuánto se renueva. */
enum class Renew(val months: Int, val label: String) {
    Once(0, "No se renueva"), Half(6, "Cada 6 meses"), Year(12, "Anual"), Two(24, "Cada 2 años"), Five(60, "Cada 5 años");
    companion object {
        fun label(months: Int) = entries.firstOrNull { it.months == months }?.label ?: "Cada $months meses"
    }
}

/** Cuántos días antes avisa. */
val LeadOptions = listOf(7, 15, 30, 60)

object DeadlineText {
    /** "Vence hoy", "Vence en 12 días · 3 ene", "Vencido hace 3 días". */
    fun due(d: Deadline): String {
        val n = d.daysLeft()
        return when {
            n == 0 -> "Vence hoy"
            n == 1 -> "Vence mañana"
            n > 1 -> "Vence en $n días · ${Dates.shortDay(d.dueDate)}"
            n == -1 -> "Venció ayer"
            else -> "Venció hace ${-n} días"
        }
    }
}

data class DeadlineDraft(
    val name: String = "",
    val notes: String = "",
    val dueDate: LocalDate = Dates.today().plus(1, DateTimeUnit.YEAR),
    val renewMonths: Int = 12,
    val leadDays: Int = 15,
    val assigneeId: String? = null,
) {
    companion object {
        fun of(d: Deadline) = DeadlineDraft(d.name, d.notes ?: "", d.dueDate, d.renewMonths, d.leadDays, d.assigneeId)
    }
}

@Serializable
private data class NewDeadline(
    val name: String,
    val notes: String?,
    @SerialName("due_date") val dueDate: LocalDate,
    @SerialName("renew_months") val renewMonths: Int,
    @SerialName("lead_days") val leadDays: Int,
    @SerialName("assignee_id") val assigneeId: String?,
    @SerialName("created_by") val createdBy: String,
)

object DeadlineRepo {
    private val db get() = Supa.client

    suspend fun all(): List<Deadline> =
        db.from("deadlines").select { filter { exact("deleted_at", null) }; order("due_date", Order.ASCENDING) }.decodeList()

    /** Crea las tareas "Renovar" de lo que está por vencer. Falla en silencio sin el SQL. */
    suspend fun ensureTasks() { runCatching { db.postgrest.rpc("ensure_deadline_tasks") } }

    suspend fun create(d: DeadlineDraft, me: Member) {
        db.from("deadlines").insert(NewDeadline(d.name.trim(), d.notes.trim().ifBlank { null }, d.dueDate, d.renewMonths, d.leadDays, d.assigneeId, me.id))
        ensureTasks()
    }

    suspend fun update(x: Deadline, d: DeadlineDraft) {
        db.from("deadlines").update({
            set("name", d.name.trim())
            set("notes", d.notes.trim().ifBlank { null })
            set("due_date", d.dueDate.toString())
            set("renew_months", d.renewMonths)
            set("lead_days", d.leadDays)
            set("assignee_id", d.assigneeId)
        }) { filter { eq("id", x.id) } }
        // si la tarea abierta quedó con otra fecha o persona, se acomoda
        db.from("tasks").update({
            set("title", "Renovar: ${d.name.trim()}")
            set("due_at", Dates.startOf(d.dueDate).toString())
            set("assignee_id", d.assigneeId)
        }) { filter { eq("deadline_id", x.id); neq("status", TaskStatus.DONE); exact("deleted_at", null) } }
        ensureTasks()
    }

    /** Renovado hoy sin pasar por la tarea: la tarea abierta queda hecha y la base corre la fecha. */
    suspend fun renewedToday(x: Deadline, me: Member, store: Store) {
        val open = store.tasks.firstOrNull { it.deadlineId == x.id && !it.isDone }
        if (open != null) {
            TaskRepo.finish(open, me, store, null) // la base anota y corre la fecha
        } else {
            val today = Dates.today()
            db.from("deadlines").update({
                set("last_done", today.toString())
                if (x.renewMonths > 0) {
                    val base = if (x.dueDate > today) x.dueDate else today
                    set("due_date", base.plus(x.renewMonths, DateTimeUnit.MONTH).toString())
                } else {
                    set("deleted_at", Clock.System.now().toString())
                }
            }) { filter { eq("id", x.id) } }
        }
    }

    suspend fun trash(x: Deadline) {
        db.from("deadlines").update({ set("deleted_at", Clock.System.now().toString()) }) { filter { eq("id", x.id) } }
        // la tarea "Renovar" abierta ya no tiene sentido
        db.from("tasks").update({ set("deleted_at", Clock.System.now().toString()) }) {
            filter { eq("deadline_id", x.id); neq("status", TaskStatus.DONE); exact("deleted_at", null) }
        }
    }
}
