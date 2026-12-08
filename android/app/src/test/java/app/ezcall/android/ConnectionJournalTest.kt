package app.ezcall.android

import app.ezcall.android.ConnectionJournal.Code
import app.ezcall.android.ConnectionJournal.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionJournalTest {
    @Test fun encodesAndDecodesEntries() {
        val entry = Entry(1_700_000_000_000, Code.BLE_DROPPED, "Gatt closed by stack, status=8")
        assertEquals(entry, ConnectionJournal.decode(ConnectionJournal.encode(entry)))
        assertNull(ConnectionJournal.decode("not a line"))
        assertNull(ConnectionJournal.decode("12\tNO_SUCH_CODE\tx"))
    }

    @Test fun cleanKeepsShortPlainDetails() {
        assertEquals("route=normal, downlink=40ms", ConnectionJournal.clean("route=normal, downlink=40ms"))
        assertEquals("tabnewline", ConnectionJournal.clean("tab\tnew\nline"))
        assertEquals(96, ConnectionJournal.clean("x".repeat(200)).length)
    }

    @Test fun summarizesDropsAgainstConnectedTime() {
        val hour = 3_600_000L
        val summary = ConnectionJournal.summarize(listOf(
            Entry(0, Code.RELAY_START),
            Entry(0, Code.BLE_AUTHENTICATED),
            Entry(hour, Code.BLE_DROPPED, "Gatt closed by stack, status=8"),
            Entry(hour + 1_000, Code.BLE_HANDSHAKE_TIMEOUT),
            Entry(hour + 2_000, Code.BLE_AUTHENTICATED),
            Entry(2 * hour + 2_000, Code.BLE_DROPPED, "Gatt closed by stack, status=19"),
            Entry(2 * hour + 3_000, Code.RELAY_UNCLEAN_RESTART, "process ended"),
            Entry(2 * hour + 4_000, Code.RELAY_UNCLEAN_RESTART, "after reboot")
        ))
        assertEquals(2, summary.drops)
        assertEquals(2 * hour, summary.connectedMs)
        assertEquals(1.0, summary.dropsPerHour!!, 0.001)
        assertEquals(1, summary.handshakeTimeouts)
        assertEquals(1, summary.uncleanRestarts)
        assertEquals(1, summary.reboots)
        assertEquals(listOf("Gatt closed by stack" to 2), summary.dropReasons)
    }

    @Test fun keepsConnectedTimeWhileAnyReceiverStaysLinked() {
        val summary = ConnectionJournal.summarize(listOf(
            Entry(0, Code.BLE_AUTHENTICATED),
            Entry(1_000, Code.BLE_AUTHENTICATED),
            Entry(2_000, Code.BLE_DROPPED, "Bluetooth link lost"),
            Entry(120_000, Code.BLE_SERVER_RESTART, "Reconnecting Bluetooth.")
        ))
        assertEquals(120_000, summary.connectedMs)
        assertEquals(1, summary.serverRestarts)
    }

    @Test fun countsAudioOutcomes() {
        val summary = ConnectionJournal.summarize(listOf(
            Entry(0, Code.AUDIO_OFFERED), Entry(1, Code.AUDIO_FAILED, "Android route failed, routeFailed=true"),
            Entry(2, Code.AUDIO_ROUTE_SWITCH, "to=normal"), Entry(3, Code.AUDIO_OFFERED), Entry(4, Code.AUDIO_ACTIVE)
        ))
        assertEquals(2, summary.audioOffered)
        assertEquals(1, summary.audioActive)
        assertEquals(1, summary.routeSwitches)
        assertEquals(listOf("Android route failed" to 1), summary.audioFailures)
        assertNull(summary.dropsPerHour)
    }

    @Test fun exportsOnlyStructuredEvidenceForDropsAndAudio() {
        val entries = listOf(
            Entry(5_000, Code.BLE_DROPPED, "Gatt closed by stack, status=8, screen_on=false, relay_running=true"),
            Entry(5_080, Code.BLE_LINK_ENDED, "Incoming frame failed: local-only details"),
            Entry(5_120, Code.AUDIO_TRANSPORT, "route=normal, path=bluetooth, direction=downlink_sent, " +
                "media=coc, stage=coc_write_completed, fallback=true"),
            Entry(5_100, Code.AUDIO_GUIDED_RESULT, "route=REDIRECT, guided=true, result=RECEIVER_ONLY")
        )
        val transportEntry = entries[2]
        assertEquals(transportEntry, ConnectionJournal.decode(ConnectionJournal.encode(transportEntry)))
        val events = ConnectionJournal.reportEvents(entries, since = 5_000)
        assertEquals(listOf(
            mapOf("code" to "BLE_DROPPED", "elapsed_ms" to 0L, "reason" to "stack_disconnected",
                "source" to "stack", "status" to 8, "screen_on" to false, "relay_running" to true),
            mapOf("code" to "BLE_LINK_ENDED", "elapsed_ms" to 80L, "reason" to "frame_failed", "source" to "sender"),
            mapOf("code" to "AUDIO_TRANSPORT", "elapsed_ms" to 120L, "route" to "normal", "path" to "bluetooth",
                "direction" to "downlink_sent", "fallback" to true),
            mapOf("code" to "AUDIO_GUIDED_RESULT", "elapsed_ms" to 120L, "route" to "redirect", "guided" to true,
                "result" to "receiver_only")
        ), events)
        assertEquals(1, ConnectionJournal.summarize(entries).drops)
    }

    @Test fun retainsBoundedAudioSummariesWithoutRawDetails() {
        val detail = AudioDiagnostics.encode("attempt" to 4, "trial" to 2, "stage" to "inject",
            "route" to "normal", "active_route" to "normal", "duration_ms" to 5_000,
            "received_ms" to 800, "voiced_ms" to 500, "written_receiver_bytes" to 76_800L,
            "write_error" to -6, "microphone_muted" to true)
        val entries = (1..9).map { Entry(5_000 + it.toLong(), Code.AUDIO_EVIDENCE, detail) } +
            Entry(5_010, Code.AUDIO_EVIDENCE, "$detail audio=private")
        val persisted = entries.mapNotNull { ConnectionJournal.decode(ConnectionJournal.encode(it)) }
        val reports = ConnectionJournal.reportAudioAttempts(persisted, 5_000)
        assertEquals(8, reports.size)
        assertEquals(2L, reports.first()["elapsed_ms"])
        assertEquals(4, reports.last()["attempt"])
        assertEquals(500, reports.last()["voiced_ms"])
        assertEquals(76_800L, reports.last()["written_receiver_bytes"])
        assertEquals(-6, reports.last()["write_error"])
        assertEquals(true, reports.last()["microphone_muted"])
        assertNull(AudioDiagnostics.attempt("$detail attempt=5"))
        assertNull(AudioDiagnostics.attempt(detail.replace("voiced_ms=500", "voiced_ms=900")))
    }

    @Test fun exportsOnlyKnownComponentFields() {
        val prefix = AudioDiagnostics.COMPONENT_PREFIX
        val detail = "identity=shell bridge=44 telephony_tx=true call_audio_interception=false"
        assertEquals(mapOf("identity" to "shell", "bridge" to 44, "telephony_tx" to true,
            "call_audio_interception" to false), AudioDiagnostics.component("header\n$prefix$detail\nraw log"))
        assertNull(AudioDiagnostics.component("$prefix$detail uid=2000"))
        assertNull(AudioDiagnostics.component("older helper diagnostic"))
    }
}
