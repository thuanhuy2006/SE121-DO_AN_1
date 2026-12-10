"""
Kiểm thử bản Python của bộ phát hiện đỉnh R trên đồng hồ (watch_rpeak.py).
- Các hằng số ngưỡng phải còn khớp với EcgSignalProcessor.kt (đổi bên Kotlin thì test này báo).
- Trên ECG giả lập có vị trí nhịp biết trước, phải tìm đúng nhịp và đúng khoảng RR.
"""

import json
import os
import re
import sys
import unittest

import numpy as np

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, THIS_DIR)

from watch_rpeak import WATCH_FS, detect_session  # noqa: E402

KOTLIN_PROCESSOR = os.path.join(
    THIS_DIR, "..", "wear_os", "src", "main", "java", "com", "example", "doan1", "sensor", "EcgSignalProcessor.kt"
)


def synthetic_ecg(beat_times_s, duration_s=30.0, fs=WATCH_FS, amp_mv=1.0, seed=0):
    """ECG giả lập: QRS hẹp + sóng T + nhiễu nhỏ, đơn vị mV."""
    rng = np.random.default_rng(seed)
    t = np.arange(int(duration_s * fs)) / fs
    x = 0.02 * rng.standard_normal(len(t))
    for bt in beat_times_s:
        x += amp_mv * np.exp(-((t - bt) ** 2) / (2 * 0.010 ** 2))
        x -= 0.15 * amp_mv * np.exp(-((t - bt - 0.03) ** 2) / (2 * 0.012 ** 2))
        x += 0.25 * amp_mv * np.exp(-((t - bt - 0.30) ** 2) / (2 * 0.050 ** 2))
    return x


@unittest.skipUnless(os.path.exists(KOTLIN_PROCESSOR), "Không tìm thấy EcgSignalProcessor.kt")
class TestKotlinConstantsSync(unittest.TestCase):
    """Nếu sửa ngưỡng trong Kotlin, phải sửa watch_rpeak.py rồi cập nhật test này."""

    EXPECTED_SNIPPETS = [
        "runningNoiseEnergy + 0.40f * (runningPeakEnergy - runningNoiseEnergy)",
        "runningNoiseEnergy + 0.80f * (runningPeakEnergy - runningNoiseEnergy)",
        "samplesSinceLast < 80L",
        "samplesSinceLast in 80L..165L",
        "max(0.22f, lastPeakDeviation * 0.75f)",
        "max(0.18f, lastPeakDeviation * 0.50f)",
        "historySize - 36",
        "interval in 330..2000",
        "(runningPeakEnergy * 0.85f + clampedMwi * 0.15f).coerceIn(0.008f, 0.06f)",
        "(lastPeakDeviation * 0.80f + maxDeviation * 0.20f).coerceIn(0.08f, 0.60f)",
        "mwi.coerceIn(0.0f, 0.06f)",
        "startupSamples >= 120",
        "sampleBasedTimeSinceLastMs > 2200L",
        "val deriv = filteredMv - prevFiltered4",
        "FloatArray(16)",
    ]

    def test_detector_constants_unchanged(self):
        with open(KOTLIN_PROCESSOR, encoding="utf-8") as f:
            kt = f.read()
        missing = [s for s in self.EXPECTED_SNIPPETS if s not in kt]
        self.assertEqual(missing, [], f"EcgSignalProcessor.kt đã đổi, cần cập nhật watch_rpeak.py: {missing}")


class TestWatchRpeakDetector(unittest.TestCase):

    def _check(self, beat_times, tol_samples=10):
        x = synthetic_ecg(beat_times)
        peaks, rr = detect_session(x)
        ref = np.round(np.asarray(beat_times) * WATCH_FS).astype(int)
        ref = ref[ref > 130]  # đồng hồ bỏ qua ~0.33 s đầu để bộ lọc ổn định
        hits = sum(1 for r in ref if len(peaks) and np.min(np.abs(peaks - r)) <= tol_samples)
        return peaks, rr, ref, hits

    def test_regular_rhythm_75bpm(self):
        beats = np.arange(0.5, 29.6, 0.8)
        peaks, rr, ref, hits = self._check(beats)
        self.assertGreaterEqual(hits, len(ref) - 1)
        self.assertLessEqual(len(peaks), len(ref) + 1)
        self.assertGreater(len(rr), 25)
        self.assertTrue(np.all(np.abs(rr - 800) <= 15), rr)

    def test_irregular_afib_like_rhythm(self):
        rng = np.random.default_rng(1)
        intervals = rng.uniform(0.45, 1.1, 60)
        beats = 0.5 + np.concatenate([[0], np.cumsum(intervals)])
        beats = beats[beats < 29.6]
        peaks, rr, ref, hits = self._check(beats)
        self.assertGreaterEqual(hits / len(ref), 0.9)
        self.assertTrue(np.all((rr >= 330) & (rr <= 2000)))

    def test_flat_signal_has_no_peaks(self):
        peaks, rr = detect_session(0.01 * np.random.default_rng(2).standard_normal(30 * WATCH_FS))
        self.assertEqual(len(peaks), 0)
        self.assertEqual(len(rr), 0)


AFIB_KT = os.path.join(THIS_DIR, "..", "wear_os", "src", "main", "java", "com", "example", "doan1", "ml",
                       "AfibRhythmClassifier.kt")
AFIB_META = os.path.join(THIS_DIR, "afib_rr_meta.json")


@unittest.skipUnless(os.path.exists(AFIB_KT) and os.path.exists(AFIB_META), "Thiếu AfibRhythmClassifier.kt hoặc meta")
class TestAfibThresholdSync(unittest.TestCase):
    """Ngưỡng AFib trên đồng hồ phải bằng ngưỡng train_afib.py đã chọn (train_afib.py tự ghi khi train lại)."""

    def test_threshold_matches_meta(self):
        with open(AFIB_META, encoding="utf-8") as f:
            meta_thr = float(json.load(f)["threshold"])
        with open(AFIB_KT, encoding="utf-8") as f:
            m = re.search(r"const val DEFAULT_THRESHOLD = ([0-9.]+)f", f.read())
        self.assertIsNotNone(m)
        self.assertAlmostEqual(float(m.group(1)), meta_thr, places=3)


if __name__ == "__main__":
    unittest.main(verbosity=2)
