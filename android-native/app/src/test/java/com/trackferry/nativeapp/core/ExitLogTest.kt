package com.trackferry.nativeapp.core

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExitLogTest {
    @Test fun abnormalExitIsExportedOnceWithoutOtherThreadsOrSecrets() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(ActivityManager::class.java)!!)
        val trace = """
            "worker" tid=2
              at workerOnly
            "main" prio=5 tid=1 Native
              at onDraw token=sample
            "other" tid=3
              at privateOther
        """.trimIndent()
        fun add(reason: Int, description: String, time: Long) {
            manager.addApplicationExitInfo(ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(app.packageName).setPid(17).setReason(reason).setDescription(description)
                .setTimestamp(time).setPss(12123).setRss(24321).setStatus(42)
                .setTraceInputStream(trace.byteInputStream()).build())
        }
        add(ApplicationExitInfo.REASON_ANR, "frozen token=sample", 1700000000000)
        add(ApplicationExitInfo.REASON_USER_REQUESTED, "dismissed", 1700000001000)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        try {
            repeat(2) {
                DiagLog.init(app)
                val text = DiagLog.exportText()
                assertEquals(1, Regex("frozen").findAll(text).count())
                for (value in listOf("ANR", "12123", "24321", "42", "onDraw"))
                    assertTrue(value, value in text)
                for (value in listOf("dismissed", "sample", "workerOnly", "privateOther"))
                    assertFalse(value, value in text)
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    private class Proto : java.io.ByteArrayOutputStream() {
        fun number(value: Long) {
            var v = value
            while (v and -128L != 0L) { write(v.toInt() or 128); v = v ushr 7 }
            write(v.toInt())
        }
        fun writeUInt32(field: Int, value: Int) = writeUInt64(field, value.toLong())
        fun writeUInt64(field: Int, value: Long) { number(field * 8L); number(value) }
        fun writeString(field: Int, value: String) = writeByteArray(field, value.toByteArray())
        fun writeByteArray(field: Int, value: ByteArray) {
            number(field * 8L + 2); number(value.size.toLong()); write(value)
        }
    }
    private fun proto(write: Proto.() -> Unit) = Proto().apply(write).toByteArray()

    private fun thread(id: Int, name: String, dump: Int = 0) = proto {
        writeUInt32(1, id)
        writeByteArray(2, proto {
            writeByteArray(4, proto {
                writeUInt64(1, -2L)
                writeString(4, name)
                writeString(6, "/private/libdemo.so")
            })
            writeByteArray(5, ByteArray(dump))
        })
    }

    @Test fun nativeCrashPreservesCrashingThreadAfterLargeEarlierThreads() {
        val trace = proto {
            writeUInt32(6, 99)
            for (id in 1..20) writeByteArray(16, thread(id, "worker", 16384))
            writeByteArray(16, thread(99, "crash"))
        }
        val text = exitTrace(trace.inputStream(), true)
        assertTrue("crash" in text && "worker" !in text && "/private" !in text)
    }

    @Test fun threadTableBeforeTidAndUnsignedAddresses() {
        val trace = proto {
            writeByteArray(16, thread(1, "worker"))
            writeByteArray(16, thread(7, "crash"))
            writeUInt32(6, 7)
            writeByteArray(10, proto {
                writeUInt32(1, 11); writeString(2, "SIGSEGV"); writeString(4, "SEGV_MAPERR")
                writeUInt32(8, 1); writeUInt64(9, Long.MIN_VALUE)
            })
            writeString(14, "abort detail")
        }
        val text = exitTrace(trace.inputStream(), true)
        for (part in listOf("crash", "fffffffffffffffe", "SIGSEGV", "SEGV_MAPERR", "8000000000000000", "abort detail"))
            assertTrue(part, part in text)
        assertFalse("worker" in text)
        fun pipe() = object : java.io.FilterInputStream(trace.inputStream()) {
            override fun markSupported() = false
        }
        assertEquals(text, exitTrace(pipe(), true) { pipe() })
    }

    @Test fun truncatedThreadKeepsCompleteFrames() {
        val trace = proto {
            writeUInt32(6, 7)
            writeByteArray(16, thread(7, "crash", 2048))
        }
        assertTrue("crash" in exitTrace(trace.inputStream(0, trace.size - 100), true))
    }

    @Test @Config(sdk = [30]) fun android11WithoutNativeTraceStillRecordsExit() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(ActivityManager::class.java)!!).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setPid(17)
                .setReason(ApplicationExitInfo.REASON_CRASH_NATIVE).setDescription("no trace available")
                .setTimestamp(1700000003000).build())
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        try {
            DiagLog.init(app)
            assertTrue("no trace available" in DiagLog.exportText())
        } finally { Thread.setDefaultUncaughtExceptionHandler(previous) }
    }

    @Test fun nativeCrashOnlyExportsCrashingFramesAndCapsTheirCount() {
        val app = RuntimeEnvironment.getApplication()
        val trace = proto {
            writeUInt32(6, 7)
            for (id in listOf(1, 7)) writeByteArray(16, proto {
                writeUInt32(1, id)
                writeByteArray(2, proto {
                    writeUInt32(1, id)
                    repeat(100) { frame ->
                        writeByteArray(4, proto {
                            writeUInt64(1, 255)
                            writeString(4, "thread${id}Frame$frame")
                            writeString(6, "libdemo.so")
                        })
                    }
                })
            })
        }
        shadowOf(app.getSystemService(ActivityManager::class.java)!!).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setPid(17)
                .setReason(ApplicationExitInfo.REASON_CRASH_NATIVE).setTimestamp(1700000002000)
                .setTraceInputStream(trace.inputStream()).build())
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        try {
            DiagLog.init(app)
            val text = DiagLog.exportText()
            assertTrue("libdemo.so" in text && "thread7Frame0" in text)
            assertFalse("thread1Frame" in text || "thread7Frame99" in text)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }
}
