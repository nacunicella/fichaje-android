package com.cunicella.fichaje.data

import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Una máquina o equipo con revisión cada tantos días. */
@Serializable
data class Equipment(
    val id: String,
    val name: String,
    val notes: String? = null,
    @SerialName("every_days") val everyDays: Int = 30,
    @SerialName("last_done") val lastDone: LocalDate? = null,
    @SerialName("next_due") val nextDue: LocalDate,
    @SerialName("assignee_id") val assigneeId: String? = null,
    @SerialName("lead_days") val leadDays: Int = 3,
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("deleted_at") val deletedAt: Instant? = null,
)

/** Cada cuánto: los de siempre, en días. */
enum class Every(val days: Int, val label: String) {
    Week(7, "Semanal"), Month(30, "Mensual"), Quarter(90, "Cada 3 meses"), Half(180, "Cada 6 meses"), Year(365, "Anual");
    companion object {
        fun label(days: Int) = entries.firstOrNull { it.days == days }?.label ?: "Cada $days días"
    }
}

data class EquipmentDraft(
    val name: String = "",
    val notes: String = "",
    val everyDays: Int = 30,
    val nextDue: LocalDate = Dates.today().plus(30, DateTimeUnit.DAY),
    val assigneeId: String? = null,
) {
    companion object {
        fun of(e: Equipment) = EquipmentDraft(e.name, e.notes ?: "", e.everyDays, e.nextDue, e.assigneeId)
    }
}

@Serializable
private data class NewEquipment(
    val name: String,
    val notes: String?,
    @SerialName("every_days") val everyDays: Int,
    @SerialName("next_due") val nextDue: LocalDate,
    @SerialName("assignee_id") val assigneeId: String?,
    @SerialName("created_by") val createdBy: String,
)

object EquipmentRepo {
    private val db get() = Supa.client

    suspend fun all(): List<Equipment> =
        db.from("equipment").select { filter { exact("deleted_at", null) }; order("next_due", Order.ASCENDING) }.decodeList()

    /** Crea las tareas de las máquinas a las que les toca revisión. Falla en silencio sin el SQL. */
    suspend fun ensureTasks() { runCatching { db.postgrest.rpc("ensure_equipment_tasks") } }

    suspend fun create(d: EquipmentDraft, me: Member) {
        db.from("equipment").insert(NewEquipment(d.name.trim(), d.notes.trim().ifBlank { null }, d.everyDays, d.nextDue, d.assigneeId, me.id))
        ensureTasks()
    }

    suspend fun update(e: Equipment, d: EquipmentDraft) {
        db.from("equipment").update({
            set("name", d.name.trim())
            set("notes", d.notes.trim().ifBlank { null })
            set("every_days", d.everyDays)
            set("next_due", d.nextDue.toString())
            set("assignee_id", d.assigneeId)
        }) { filter { eq("id", e.id) } }
        ensureTasks()
    }

    /** Revisada hoy sin pasar por la tarea: anota y corre la próxima; la tarea abierta queda hecha. */
    suspend fun doneToday(e: Equipment, me: Member, store: Store) {
        val open = store.tasks.firstOrNull { it.equipmentId == e.id && !it.isDone }
        if (open != null) {
            TaskRepo.finish(open, me, store, null) // la base anota la revisión
        } else {
            val today = Dates.today()
            db.from("equipment").update({
                set("last_done", today.toString())
                set("next_due", today.plus(e.everyDays, DateTimeUnit.DAY).toString())
            }) { filter { eq("id", e.id) } }
        }
    }

    suspend fun trash(e: Equipment) {
        db.from("equipment").update({ set("deleted_at", Clock.System.now().toString()) }) { filter { eq("id", e.id) } }
    }
}
