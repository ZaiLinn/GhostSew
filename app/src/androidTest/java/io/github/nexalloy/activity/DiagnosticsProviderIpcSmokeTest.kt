package io.github.nexalloy.activity

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.nexalloy.common.PatchFailureSummary
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.PatchLoadDiagnosticsStore
import io.github.nexalloy.common.RuntimeCrashSummary
import io.github.nexalloy.common.RuntimeHookErrorSummary
import io.github.nexalloy.common.RuntimeHookErrorsPayload
import io.github.nexalloy.configurationsByPackage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Link 3: DiagnosticsProvider IPC rejection, allowed host persistence, and write-only semantics. */
@RunWith(AndroidJUnit4::class)
class DiagnosticsProviderIpcSmokeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs by lazy {
        context.getSharedPreferences(PatchLoadDiagnosticsStore.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private lateinit var snapshot: Map<String, *>
    private val hostPackage = "com.google.android.youtube"
    private val forgedOtherHost = "com.google.android.gm"

    @Before
    fun snapshotDiagnosticsPrefs() {
        snapshot = prefs.all.toMap()
    }

    @After
    fun restoreDiagnosticsPrefs() {
        if (::snapshot.isInitialized && prefs.all != snapshot) restoreSnapshot(snapshot)
    }

    @Test
    fun moduleUidIsRejectedByRealContentResolverCallAndCannotWrite() {
        val sample = sampleLoad(hostPackage)
        // Calling through the real exported provider from module's own process: module package
        // is not a hooked host package, so callingPackage must be rejected without writing.
        val result = context.contentResolver.call(
            PatchLoadDiagnosticsStore.URI,
            PatchLoadDiagnosticsStore.METHOD_RECORD,
            sample.toJson(),
            null,
        )
        assertNull(result)
        assertTrue(prefs.all == snapshot)

        // Direct dispatch checks null and unknown-package callers as well.
        assertNull(handleDiagnosticsCall(context, null, PatchLoadDiagnosticsStore.METHOD_RECORD, sample.toJson()))
        assertNull(
            handleDiagnosticsCall(
                context,
                "com.example.not_a_host",
                PatchLoadDiagnosticsStore.METHOD_RECORD,
                sample.toJson(),
            )
        )
        assertTrue(prefs.all == snapshot)
    }

    @Test
    fun allowedHostPersistsSanitizedRecordAndIgnoresForgedPackageName() {
        // Ensure clean keys for the test host while @After restores the original snapshot.
        val editor = prefs.edit()
        for (pkg in listOf(hostPackage, forgedOtherHost)) {
            editor.remove(pkg).remove("crash:$pkg").remove("hook_errors:$pkg").remove("hook_errors_cleared_at:$pkg")
        }
        assertTrue(editor.commit())

        val incoming = sampleLoad(hostPackage).copy(packageName = forgedOtherHost, appliedCount = 17)
        val result = handleDiagnosticsCall(
            context,
            hostPackage,
            PatchLoadDiagnosticsStore.METHOD_RECORD,
            incoming.toJson(),
        )
        assertNotNull(result)
        val stored = PatchLoadDiagnosticsStore.read(context, hostPackage)
        assertNotNull(stored)
        assertEquals("OS-verified caller must overwrite forged packageName", hostPackage, stored!!.packageName)
        assertEquals(17, stored.appliedCount)
        assertNull("Forged target host must not receive a record", PatchLoadDiagnosticsStore.read(context, forgedOtherHost))

        // Crash record path (lastCrash is stored separately by Store.write).
        val crash = RuntimeCrashSummary(
            packageName = forgedOtherHost,
            hostVersion = "21.45.82",
            moduleVersion = "2.1.0",
            exceptionType = "java.lang.IllegalStateException",
            message = "smoke crash",
            threadName = "main",
            frames = listOf("io.github.nexalloy.Smoke.frame"),
            timestampMs = System.currentTimeMillis(),
        )
        assertNotNull(
            handleDiagnosticsCall(
                context,
                hostPackage,
                PatchLoadDiagnosticsStore.METHOD_RECORD_CRASH,
                crash.toJson(),
            )
        )
        val merged = PatchLoadDiagnosticsStore.read(context, hostPackage)
        assertEquals("java.lang.IllegalStateException", merged?.lastCrash?.exceptionType)
        assertEquals(hostPackage, merged?.lastCrash?.packageName)

        // Hook errors record path.
        val hookPayload = RuntimeHookErrorsPayload(
            packageName = forgedOtherHost,
            hostVersion = "21.45.82",
            moduleVersion = "2.1.0",
            errors = listOf(RuntimeHookErrorSummary("java.lang.RuntimeException", "nonfatal", "io.github.nexalloy.Hook.run")),
        )
        assertNotNull(
            handleDiagnosticsCall(
                context,
                hostPackage,
                PatchLoadDiagnosticsStore.METHOD_RECORD_HOOK_ERRORS,
                hookPayload.toJson(),
            )
        )
        assertEquals(1, PatchLoadDiagnosticsStore.read(context, hostPackage)?.activeRuntimeErrorCount)

        // Malformed input and unknown methods return null without overwriting state.
        assertNull(handleDiagnosticsCall(context, hostPackage, PatchLoadDiagnosticsStore.METHOD_RECORD, "{broken"))
        assertNull(handleDiagnosticsCall(context, hostPackage, "read_diagnostics", null))
        assertEquals(17, PatchLoadDiagnosticsStore.read(context, hostPackage)?.appliedCount)

        // Write-only contract: query is not an export surface.
        assertNull(context.contentResolver.query(PatchLoadDiagnosticsStore.URI, null, null, null, null))
    }

    @Test
    fun isolatedProcessCallerIsRejectedOverCrossProcessBinder() {
        val targetPid = Process.myPid()
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val component = ComponentName(testContext.packageName, SmokeIsolatedService::class.java.name)
        val bindLatch = CountDownLatch(1)
        val replyLatch = CountDownLatch(1)
        val boundService = AtomicReference<IBinder?>()
        val replyBundle = AtomicReference<Bundle?>()

        val clientMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
            replyBundle.set(msg.data)
            replyLatch.countDown()
            true
        })
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                boundService.set(service)
                bindLatch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }

        val serviceIntent = Intent().setComponent(component)
        assertTrue("Isolated smoke service must bind", context.bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue("Timed out binding isolated service", bindLatch.await(15, TimeUnit.SECONDS))
            val payload = sampleLoad(hostPackage).toJson()
            val msg = Message.obtain(null, SmokeIsolatedService.MSG_CALL_PROVIDER).apply {
                data = Bundle().apply {
                    putString(SmokeIsolatedService.KEY_ARG, payload)
                }
                replyTo = clientMessenger
            }
            Messenger(boundService.get()!!).send(msg)
            assertTrue("Timed out waiting for isolated process provider call", replyLatch.await(20, TimeUnit.SECONDS))
            val reply = replyBundle.get() ?: error("Missing reply bundle")
            val errorText = reply.getString(SmokeIsolatedService.KEY_ERROR)
            // Android may deny isolated UIDs at provider acquisition, before Provider.call.
            assertTrue("Unexpected provider error: $errorText", errorText == null || errorText == "SecurityException")
            assertNotEquals(Process.myUid(), reply.getInt(SmokeIsolatedService.KEY_SERVICE_UID))
            assertTrue(reply.containsKey(SmokeIsolatedService.KEY_SERVICE_UID))
            assertTrue(errorText != null || reply.containsKey(SmokeIsolatedService.KEY_RESULT_NON_NULL))
            assertNotEquals(
                "Service must run in a different OS process than instrumentation",
                targetPid,
                reply.getInt(SmokeIsolatedService.KEY_SERVICE_PID),
            )
            assertFalse("Provider must reject an isolated non-host UID", reply.getBoolean(SmokeIsolatedService.KEY_RESULT_NON_NULL))
            assertTrue("Rejected call changed diagnostics", prefs.all == snapshot)
        } finally {
            runCatching { context.unbindService(connection) }
        }
    }

    private fun restoreSnapshot(snap: Map<String, *>) {
        val editor = prefs.edit().clear()
        for ((key, value) in snap) {
            when (value) {
                is String -> editor.putString(key, value)
                is Long -> editor.putLong(key, value)
                is Int -> editor.putInt(key, value)
                is Float -> editor.putFloat(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Set<*> -> {
                    editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
        }
        assertTrue("Failed to restore diagnostics SharedPreferences", editor.commit())
    }

    private fun sampleLoad(pkg: String) = PatchLoadDiagnostics(
        packageName = pkg,
        hostVersion = "21.45.82",
        moduleVersion = "2.1.0",
        coldStart = false,
        totalMs = 42L,
        appliedCount = 12,
        failedPatches = listOf(PatchFailureSummary("Smoke Patch", "smoke error")),
        timestampMs = System.currentTimeMillis(),
        loadStartedAtMs = System.currentTimeMillis() - 1_000L,
    )
}
