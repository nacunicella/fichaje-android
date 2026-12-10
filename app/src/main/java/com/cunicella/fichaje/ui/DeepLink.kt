package com.cunicella.fichaje.ui

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Links a una tarea: https://nacunicella.github.io/fichaje-android/t/?id=<id>
 * (lo que se comparte por WhatsApp) y fichaje://tarea/<id> (al que reenvía esa página).
 */
object DeepLink {
    private const val WEB = "https://nacunicella.github.io/fichaje-android/t/"
    private val _task = MutableStateFlow<String?>(null)
    /** Tarea pendiente de abrir, si la app se abrió desde un link. */
    val task: StateFlow<String?> = _task

    fun webUrl(taskId: String) = "$WEB?id=$taskId"

    fun handle(intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        val id = when (uri.scheme) {
            "fichaje" -> uri.pathSegments.firstOrNull()
            "https" -> uri.getQueryParameter("id")
            else -> null
        }
        if (id != null && Regex("[0-9a-fA-F-]{36}").matches(id)) _task.value = id
    }

    fun consume() { _task.value = null }
}
