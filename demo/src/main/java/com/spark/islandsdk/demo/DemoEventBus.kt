package com.spark.islandsdk.demo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DemoLogEntry(
    val time: String,
    val tag: String,
    val message: String,
    val ok: Boolean = true,
)

object DemoEventBus {
    private val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val _logs = MutableStateFlow<List<DemoLogEntry>>(emptyList())
    val logs: StateFlow<List<DemoLogEntry>> = _logs.asStateFlow()

    fun append(tag: String, message: String, ok: Boolean = true) {
        val entry = DemoLogEntry(
            time = formatter.format(Date()),
            tag = tag,
            message = message,
            ok = ok,
        )
        _logs.value = (listOf(entry) + _logs.value).take(50)
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
