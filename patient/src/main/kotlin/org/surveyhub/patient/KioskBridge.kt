package org.surveyhub.patient

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import kotlinx.coroutines.runBlocking
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toEntity
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnIdGenerator

/**
 * The native side of the survey renderer (`window.AndroidKiosk` in
 * `assets/web/survey.js`). `saveSurvey` stores each finished survey as a
 * PENDING submission before any radio activity (local-storage-first); the BLE
 * service delivers it to the Hub later. Methods run on the WebView's bridge
 * thread, so the blocking Room write here is safe.
 */
class KioskBridge(
    private val db: SurveyHubDatabase,
    private val deviceId: Int,
    private val session: PatientSession,
    private val txnGen: TxnIdGenerator,
    private val clock: () -> Long,
    /** Invoked on the main thread when the patient taps "Done" on the final screen. */
    private val onGoHome: () -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun sessionJson(): String = session.toJson()

    /** `partial` is reserved for autosave; only final saves are stored. */
    @JavascriptInterface
    fun saveSurvey(surveyCode: String, answersJson: String, partial: Boolean): String {
        if (partial || surveyCode !in session.surveys) return "{}"
        val now = clock()
        val submission = Submission(
            txnId = txnGen.next(now),
            deviceId = deviceId,
            patientId = session.patientId,
            surveyCode = surveyCode,
            answersJson = answersJson,
            completedAt = now,
        )
        runBlocking { db.submissions().upsert(submission.toEntity(DeliveryState.PENDING)) }
        return "{}"
    }

    @JavascriptInterface
    fun goHome() {
        mainHandler.post { onGoHome() }
    }
}
