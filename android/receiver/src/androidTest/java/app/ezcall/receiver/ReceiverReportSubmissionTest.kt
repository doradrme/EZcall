package app.ezcall.receiver

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.ezcall.android.ConnectionCheck
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverReportSubmissionTest {
    @Test fun resultSurvivesRecreationAndOnlyOneUploadRuns() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uploadStarted = CountDownLatch(1)
        val allowCompletion = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val uploads = AtomicInteger()
        val upload: (ByteArray) -> Boolean = {
            uploads.incrementAndGet()
            uploadStarted.countDown()
            allowCompletion.await(15, TimeUnit.SECONDS)
        }
        val generation = ConnectionCheck.reportGeneration
        val report = byteArrayOf(1)
        ActivityScenario.launch<ReceiverActivity>(Intent(context, ReceiverActivity::class.java)).use { screen ->
            lateinit var original: ReceiverReportSubmission
            screen.onActivity {
                original = ViewModelProvider(it)[ReceiverReportSubmission::class.java]
                original.send(report, generation, upload)
            }
            try {
                assertTrue(uploadStarted.await(5, TimeUnit.SECONDS))
                screen.recreate()
                screen.onActivity {
                    val submission = ViewModelProvider(it)[ReceiverReportSubmission::class.java]
                    assertSame(original, submission)
                    assertTrue(submission.sending)
                    submission.send(report, generation, upload)
                    submission.status.observe(it) { status ->
                        if (status?.message == R.string.ez_link_check_sent) finished.countDown()
                    }
                }
            } finally {
                allowCompletion.countDown()
            }
            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertEquals(1, uploads.get())
        }
    }
}
