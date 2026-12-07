package app.ezcall.receiver

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import app.ezcall.android.ConnectionCheck
import app.ezcall.android.uploadDiagnosticReport
import kotlin.concurrent.thread

internal class ReceiverReportSubmission : ViewModel() {
    data class Status(val generation: Int, val message: Int)

    private val currentStatus = MutableLiveData<Status?>()
    val status: LiveData<Status?> = currentStatus
    val sending get() = currentStatus.value?.message == R.string.r_sending_connection_report

    fun clearResult() {
        if (!sending) currentStatus.value = null
    }

    fun send(report: ByteArray, generation: Int, upload: (ByteArray) -> Boolean = ::uploadDiagnosticReport) {
        if (sending || generation != ConnectionCheck.reportGeneration) return
        currentStatus.value = Status(generation, R.string.r_sending_connection_report)
        thread {
            val sent = generation == ConnectionCheck.reportGeneration && runCatching { upload(report) }.getOrDefault(false)
            val message = if (sent) R.string.ez_link_check_sent else R.string.ez_link_check_failed
            currentStatus.postValue(Status(generation, message))
        }
    }
}
