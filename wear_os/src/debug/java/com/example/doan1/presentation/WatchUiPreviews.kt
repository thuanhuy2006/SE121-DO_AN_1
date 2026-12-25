package com.example.doan1.presentation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.doan1.ml.AfibResult
import com.example.doan1.ml.EcgClassificationResult
import com.example.doan1.presentation.theme.DoAn1Theme
import com.example.doan1.sensor.HeartRateData
import com.example.doan1.sensor.MeasurementSessionRules
import kotlin.math.exp

/**
 * Xem trước từng màn hình với trạng thái dựng sẵn, chỉ có trong bản debug và không nằm trong luồng của app. Mở trên đồng hồ:
 * adb shell am start -n com.example.doan1/androidx.compose.ui.tooling.PreviewActivity
 *   --es composable com.example.doan1.presentation.WatchUiPreviewsKt.ArmedPreview
 */
private const val WATCH = "id:wearos_large_round"

/** Sóng vẽ bằng công thức (hai đỉnh Gauss mỗi nhịp), không phải dữ liệu đo */
private val drawnWave = List(360) { i ->
    val x = (i % 90) / 90f
    fun bump(at: Float, width: Float) = exp(-((x - at) / width) * ((x - at) / width))
    0.38f + 0.5f * bump(0.4f, 0.02f) + 0.1f * bump(0.68f, 0.06f)
}
private val recording = HeartRateData(
    isSessionActive = true, isMeasuring = true, isEcgLeadContact = true, sessionElapsedSeconds = 12, bpm = 72
)
private val finished = HeartRateData(
    bpm = 72, isSessionCompleted = true, afibResult = AfibResult(isValid = true), classCounts = listOf(35, 0, 0, 0, 0)
)

@Composable
private fun Measuring(state: HeartRateData) = DoAn1Theme { SamsungEcgMeasuringScreen(state, drawnWave) }

@Composable
private fun Result(result: EcgClassificationResult, state: HeartRateData = finished) =
    DoAn1Theme { EcgSessionResultScreen(result, state, onDismiss = {}) }

@Preview(device = WATCH) @Composable fun HomePreview() = Measuring(HeartRateData())
@Preview(device = WATCH) @Composable fun ChargingPreview() = Measuring(HeartRateData(isCharging = true))
@Preview(device = WATCH) @Composable fun ArmedPreview() = Measuring(HeartRateData(isArmed = true))
@Preview(device = WATCH) @Composable fun WearReminderPreview() =
    Measuring(MeasurementSessionRules.waitedForContact(HeartRateData(isArmed = true)))
/** Hoạt hình chạm nút Home khi đeo tay phải: dựng sẵn vì không xoay được màn hình trong lúc xem trước */
@Preview(device = WATCH) @Composable fun RightWristGuidePreview() = DoAn1Theme {
    FingerGuideAnimation(progress = rememberFingerGuideProgress(), isFlipped = true, modifier = Modifier.fillMaxWidth().height(128.dp))
}
@Preview(device = WATCH) @Composable fun LeadOffPreview() = Measuring(recording.copy(isEcgLeadContact = false))
@Preview(device = WATCH) @Composable fun SettlingPreview() =
    Measuring(recording.copy(isSettling = true, sessionElapsedSeconds = 0, bpm = 0))
@Preview(device = WATCH) @Composable fun RecordingPreview() = Measuring(recording)
@Preview(device = WATCH) @Composable fun NoisyPreview() = Measuring(recording.copy(signalHint = "Giữ yên ngón tay"))
@Preview(device = WATCH) @Composable fun QuickPreview() = Measuring(recording.copy(activeModelId = "quick_heart_rate", sessionElapsedSeconds = 2))
@Preview(device = WATCH) @Composable fun QuickSearchingPreview() =
    Measuring(recording.copy(activeModelId = "quick_heart_rate", sessionElapsedSeconds = 0, bpm = 0))
@Preview(device = WATCH) @Composable fun AnalysingPreview() = Measuring(HeartRateData(sessionElapsedSeconds = 30))

@Preview(device = WATCH) @Composable fun NormalResultPreview() = Result(EcgClassificationResult())
@Preview(device = WATCH) @Composable fun AfibResultPreview() =
    Result(EcgClassificationResult(aamiClass = "AF", isNormal = false), finished.copy(bpm = 112))
@Preview(device = WATCH) @Composable fun VentricularResultPreview() = Result(
    EcgClassificationResult(aamiClass = "V", isNormal = false),
    finished.copy(classCounts = listOf(30, 0, 4, 0, 0), afibResult = null)
)
@Preview(device = WATCH) @Composable fun PoorResultPreview() = Result(
    EcgClassificationResult(aamiClass = "I", isNormal = false, isPoorSignal = true, shortTip = "Giữ yên ngón tay")
)
@Preview(device = WATCH) @Composable fun UnsavedResultPreview() = Result(
    EcgClassificationResult(aamiClass = "V", isNormal = false),
    finished.copy(classCounts = listOf(30, 0, 4, 0, 0), isSaveFailed = true)
)

@Preview(device = WATCH) @Composable fun LeadOffNoticePreview() =
    DoAn1Theme { FlatlineFitGuideScreen(MeasurementSessionRules.LEAD_OFF_ABORT_MESSAGE, onDismiss = {}) }
@Preview(device = WATCH) @Composable fun WearNoticePreview() =
    DoAn1Theme { FlatlineFitGuideScreen(MeasurementSessionRules.WEAR_WATCH_MESSAGE, onDismiss = {}) }
@Preview(device = WATCH) @Composable fun DevModePreview() = DoAn1Theme { SamsungDevModeGuideScreen(onDismiss = {}) }
