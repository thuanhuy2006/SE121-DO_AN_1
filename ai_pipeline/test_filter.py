"""
test_filter.py
--------------
Unit test cho module tiền xử lý tín hiệu ECG (ai_pipeline/preprocess.py) và kiểm tra
đồng bộ hệ số lọc / cửa sổ cắt nhịp giữa Python và Wear OS (EcgSignalProcessor.kt).

Chạy từ thư mục gốc repo:
    python -m unittest ai_pipeline/test_filter.py -v
"""

import hashlib
import os
import re
import sys
import unittest

import numpy as np
from scipy.signal import butter, iirnotch

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

THIS_DIR = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, THIS_DIR)

from afib_features import extract_rr_features  # noqa: E402
from beat_context_features import extract_context_features, normalize_session_polarity  # noqa: E402
from preprocess import (  # noqa: E402
    PEAK_SEARCH_RADIUS, PEAK_SWITCH_RATIO, align_r_peaks, clean_session_waveform, filter_ecg, filter_ecg_causal, normalize_signal,
    resample_to_length,
)
from train_beat_context import OUTPUT_PATH, WATCH_ASSET, WATCH_GOLDEN, BeatContextModel  # noqa: E402

REPO_ROOT = os.path.abspath(os.path.join(THIS_DIR, ".."))
WEAR_ASSETS_DIR = os.path.join(REPO_ROOT, "wear_os", "src", "main", "assets")
MOBILE_ASSETS_DIR = os.path.join(REPO_ROOT, "mobile_app", "src", "main", "assets", "models")

FS = 360
KOTLIN_PROCESSOR = os.path.join(
    THIS_DIR, "..", "wear_os", "src", "main", "java", "com", "example", "doan1", "sensor", "EcgSignalProcessor.kt"
)
KOTLIN_CLEANER = os.path.join(os.path.dirname(KOTLIN_PROCESSOR), "SessionWaveformCleaner.kt")
KOTLIN_RHYTHM = os.path.join(os.path.dirname(KOTLIN_PROCESSOR), "SessionRhythm.kt")
DATASET_BUILDER = os.path.join(THIS_DIR, "build_aami_interpatient_dataset.py")


def _tone_amplitude(signal: np.ndarray, freq: float, fs: int = FS) -> float:
    """Biên độ thành phần tần số `freq` (bỏ 1 giây đầu/cuối để tránh hiệu ứng biên)."""
    seg = signal[fs:-fs]
    t = np.arange(len(seg)) / fs
    return 2.0 * abs(np.mean(seg * np.exp(-2j * np.pi * freq * t)))


class TestFilterEcg(unittest.TestCase):
    def setUp(self):
        self.t = np.arange(0, 10.0, 1.0 / FS)

    def test_output_length_preserved(self):
        x = np.random.default_rng(0).normal(size=len(self.t))
        self.assertEqual(len(filter_ecg(x, fs=FS)), len(x))

    def test_short_signal_does_not_crash(self):
        x = np.array([1.2, 2.5, 3.1, 1.8, 0.5, -0.4, 0.8, 2.2, 1.9, 0.3])
        y = filter_ecg(x, fs=FS)
        self.assertEqual(len(y), len(x))
        self.assertTrue(np.all(np.isfinite(y)))

    def test_powerline_50hz_attenuated(self):
        x = np.sin(2 * np.pi * 50.0 * self.t)
        y = filter_ecg(x, fs=FS)
        self.assertLess(_tone_amplitude(y, 50.0), 0.05)

    def test_baseline_wander_removed(self):
        x = 2.0 + np.sin(2 * np.pi * 0.1 * self.t)  # DC + trôi đường nền 0.1 Hz
        y = filter_ecg(x, fs=FS)
        self.assertLess(np.abs(np.mean(y[FS:-FS])), 0.05)
        self.assertLess(_tone_amplitude(y, 0.1), 0.3)

    def test_qrs_band_preserved(self):
        x = np.sin(2 * np.pi * 10.0 * self.t)  # 10 Hz nằm trong dải QRS
        y = filter_ecg(x, fs=FS)
        self.assertGreater(_tone_amplitude(y, 10.0), 0.9)

    def test_causal_filter_attenuates_50hz_and_baseline(self):
        x = 1.5 + np.sin(2 * np.pi * 0.1 * self.t) + np.sin(2 * np.pi * 50.0 * self.t) + np.sin(2 * np.pi * 10.0 * self.t)
        y = filter_ecg_causal(x, fs=FS)
        self.assertEqual(len(y), len(x))
        self.assertTrue(np.all(np.isfinite(y)))
        self.assertLess(_tone_amplitude(y, 50.0), 0.05)
        self.assertLess(_tone_amplitude(y, 0.1), 0.35)
        self.assertGreater(_tone_amplitude(y, 10.0), 0.9)


class TestNormalizeAndResample(unittest.TestCase):
    def test_normalize_range(self):
        y = normalize_signal(np.array([-3.0, 0.0, 5.0]))
        self.assertAlmostEqual(float(y.min()), 0.0)
        self.assertAlmostEqual(float(y.max()), 1.0)

    def test_normalize_constant_signal(self):
        x = np.ones(10)
        np.testing.assert_array_equal(normalize_signal(x), x)

    def test_resample_187_to_200(self):
        self.assertEqual(resample_to_length(np.linspace(0, 1, 187), 200).shape, (200,))
        self.assertEqual(resample_to_length(np.zeros((4, 187)), 200).shape, (4, 200))


def _kotlin_float(src: str, name: str) -> float:
    m = re.search(rf"val\s+{name}\s*=\s*(-?[0-9.]+)f", src)
    if m is None:
        raise AssertionError(f"Không tìm thấy hằng số {name} trong EcgSignalProcessor.kt")
    return float(m.group(1))


@unittest.skipUnless(os.path.exists(KOTLIN_PROCESSOR), "Không tìm thấy EcgSignalProcessor.kt")
class TestKotlinSync(unittest.TestCase):
    """Đảm bảo DSP trên đồng hồ khớp với pipeline huấn luyện."""

    @classmethod
    def setUpClass(cls):
        with open(KOTLIN_PROCESSOR, encoding="utf-8") as f:
            cls.kt = f.read()

    def test_notch_coefficients_match_scipy(self):
        b, a = iirnotch(w0=50.0, Q=8.0, fs=FS)
        kt_b = [_kotlin_float(self.kt, n) for n in ("b0_notch", "b1_notch", "b2_notch")]
        kt_a = [_kotlin_float(self.kt, n) for n in ("a1_notch", "a2_notch")]
        np.testing.assert_allclose(kt_b, b, atol=1e-5)
        np.testing.assert_allclose(kt_a, a[1:], atol=1e-5)

    def test_bandpass_sos_matches_scipy(self):
        sos = butter(2, [0.5, 45.0], btype="band", fs=FS, output="sos")
        for sec in range(2):
            kt_b = [_kotlin_float(self.kt, f"b{i}_{sec}") for i in range(3)]
            kt_a = [_kotlin_float(self.kt, f"a{i}_{sec}") for i in (1, 2)]
            np.testing.assert_allclose(kt_b, sos[sec, :3], atol=1e-5, err_msg=f"SOS section {sec} (b)")
            np.testing.assert_allclose(kt_a, sos[sec, 4:], atol=1e-5, err_msg=f"SOS section {sec} (a)")

    def test_segmentation_window_matches_dataset(self):
        with open(DATASET_BUILDER, encoding="utf-8") as f:
            py = f.read()
        py_pre = int(re.search(r"half_pre\s*=\s*(\d+)", py).group(1))
        py_post = int(re.search(r"half_post\s*=\s*(\d+)", py).group(1))
        kt_pre = int(re.search(r"PRE_R_SAMPLES\s*=\s*(\d+)", self.kt).group(1))
        kt_post = int(re.search(r"POST_R_SAMPLES\s*=\s*(\d+)", self.kt).group(1))
        self.assertEqual((kt_pre, kt_post), (py_pre, py_post))
        self.assertEqual(kt_pre + kt_post, 200)

    def test_peak_alignment_matches_watch(self):
        kt_radius = int(re.search(r"PEAK_SEARCH_RADIUS\s*=\s*(\d+)", self.kt).group(1))
        kt_ratio = float(re.search(r"PEAK_SWITCH_RATIO\s*=\s*([0-9.]+)f", self.kt).group(1))
        self.assertEqual((kt_radius, kt_ratio), (PEAK_SEARCH_RADIUS, PEAK_SWITCH_RATIO))


class TestSessionWaveformCleaner(unittest.TestCase):
    """Bước làm sạch sóng cả phiên trước khi cắt nhịp cuối phiên (SessionWaveformCleaner.kt)."""

    def test_coefficients_match_watch(self):
        with open(KOTLIN_CLEANER, encoding="utf-8") as f:
            kt = f.read()
        b, a = iirnotch(50.0, 4.0, FS)
        np.testing.assert_allclose([_kotlin_float(kt, n) for n in ("NOTCH_B0", "NOTCH_B1", "NOTCH_A2")], [b[0], b[1], a[2]], atol=1e-6)
        b, a = butter(2, 40.0, btype="low", fs=FS)
        np.testing.assert_allclose([_kotlin_float(kt, n) for n in ("LOWPASS_B0", "LOWPASS_B1", "LOWPASS_A1", "LOWPASS_A2")],
                                   [b[0], b[1], a[1], a[2]], atol=1e-6)

    def test_mains_and_drift_removed_heartbeat_kept(self):
        t = np.arange(20 * FS) / FS
        heart = sum(0.5 * _gaussian(len(t), 180 + 288 * i, 4) for i in range(24))
        noisy = heart + 0.3 * np.sin(2 * np.pi * 50.2 * t) + 0.3 * np.sin(2 * np.pi * 0.25 * t)
        cleaned = clean_session_waveform(noisy)
        self.assertLess(np.abs(cleaned - heart)[FS:-FS].max(), 0.12)
        self.assertLess(_tone_amplitude(cleaned, 50.2), 0.01)
        self.assertEqual(int(np.argmax(cleaned[1500:1788])), int(np.argmax(heart[1500:1788])))


class TestSessionRhythm(unittest.TestCase):
    """Bộ lọc dò lại nhịp để xét rung nhĩ (SessionRhythm.kt)."""

    def test_band_coefficients_match_scipy(self):
        with open(KOTLIN_RHYTHM, encoding="utf-8") as f:
            kt = f.read()

        def sections(name: str) -> np.ndarray:
            block = re.search(name + r"\s*=\s*arrayOf\((.*?)\n    \)", kt, re.S).group(1)
            return np.array([[float(v) for v in row.split(",")] for row in re.findall(r"doubleArrayOf\(([^)]*)\)", block)])

        sos = butter(2, [6.0, 20.0], btype="band", fs=FS, output="sos")
        np.testing.assert_allclose(sections("BAND_B"), sos[:, :3], atol=1e-9)
        np.testing.assert_allclose(sections("BAND_A"), sos[:, 4:], atol=1e-9)


def _gaussian(n: int, center: float, width: float) -> np.ndarray:
    return np.exp(-((np.arange(n) - center) ** 2) / (2 * width ** 2))


class TestPeakAlignment(unittest.TestCase):
    """Nhãn MIT-BIH đánh dấu đầu phức bộ chứ không phải đỉnh R; nhịp huấn luyện phải căn như đồng hồ căn."""

    def _signal(self, amplitudes):
        x = np.zeros(400 * (len(amplitudes) + 1))
        for i, a in enumerate(amplitudes):
            x += a * _gaussian(len(x), 400 * (i + 1), 4)
        return x

    def test_annotation_before_peak_is_moved_to_the_peak(self):
        x = self._signal([1.0] * 5)
        marks = [400 * (i + 1) - 12 for i in range(5)]
        np.testing.assert_allclose(align_r_peaks(x, marks), [400 * (i + 1) for i in range(5)], atol=1)

    def test_one_negative_beat_is_aligned_on_its_own_peak(self):
        x = self._signal([1.0, 1.0, 1.0, -1.5, 1.0])
        marks = [400 * (i + 1) - 5 for i in range(5)]
        np.testing.assert_allclose(align_r_peaks(x, marks), [400 * (i + 1) for i in range(5)], atol=1)


class TestBeatContextGolden(unittest.TestCase):
    """Cùng phiên mẫu và cùng giá trị với BeatContextFeaturesTest.kt trên Wear OS."""

    PEAKS = [400, 700, 1004, 1302, 1604, 1794, 2204, 2504, 2724, 3104, 4004, 4305, 4604]
    EXPECTED = {
        5: [0.633333, 1.366667, 0.633333, 1.366667, 2.157895, 0.265, 0.972673, 0.998959, 0.004045, 0.007146,
            0.036677, 0.006395, 0.361111, 1.083333, 0.833333, 0.58, 0.3, 0.06, 0.005, 0.015, -0.256, 0.26, -0.002, 0, 0],
        8: [0.733333, 1.266667, 0.732113, 1.264559, 1.727273, 0.265, 0.631921, 0.725916, 0.301896, 0.25317,
            0.046972, 0.010453, 1.055556, 3.166667, 0.833333, 0.2, 0.04, 0.7, 0.005, 0.015, -0.636, 0, 0.638, 0, 0],
        10: [1.0, 1.003333, 0.998336, 1.001664, 1.003333, 0.265, 0.997107, 0.998918, 0.978691, 0.007615,
             0.007543, 0.007457, 0.305556, 0.916667, 0.833333, 0.83, 0.04, 0.07, 0.005, 0.015, -0.006, 0, 0.008, 0, 0],
    }

    @classmethod
    def session(cls):
        j = np.arange(200)
        d = j - 90.0
        beats, probs = [], []
        for k in range(13):
            width = 14.0 if k == 8 else 4.0
            p_wave = 0.0 if k == 5 else 0.12
            beats.append(0.15 + 0.6 * np.exp(-d * d / (2 * width * width)) + p_wave * np.exp(-(d + 45) ** 2 / 72.0)
                         + 0.2 * np.exp(-(d - 62) ** 2 / 392.0) + 0.01 * np.sin(0.1 * j * (k + 1)))
            v = 0.7 if k == 8 else 0.05 + 0.002 * k
            s = 0.3 if k == 5 else 0.04
            probs.append([0.94 - v - s, s, v, 0.005, 0.015])
        return cls.PEAKS, np.array(beats, np.float32), np.array(probs, np.float32)

    def test_golden_features(self):
        features = extract_context_features(*self.session())
        self.assertEqual(features.shape, (13, 25))
        for row, expected in self.EXPECTED.items():
            np.testing.assert_allclose(features[row], expected, atol=1e-4, err_msg=f"nhịp {row}")

    def test_session_too_short(self):
        peaks, beats, probs = self.session()
        self.assertIsNone(extract_context_features(peaks[:7], beats[:7], probs[:7]))

    def test_polarity_is_decided_by_the_whole_session(self):
        _, beats, _ = self.session()
        self.assertFalse(normalize_session_polarity(beats)[1])
        some = beats.copy()
        some[:4] = 1 - some[:4]
        self.assertFalse(normalize_session_polarity(some)[1])
        flipped, inverted = normalize_session_polarity(1 - beats)
        self.assertTrue(inverted)
        np.testing.assert_allclose(flipped, beats, atol=1e-6)


class TestBeatContextModel(unittest.TestCase):
    """beat_context.bin thật: đồng bộ sang đồng hồ và cho đúng kết quả mẫu mà BeatContextClassifierTest.kt cũng kiểm tra."""

    def test_model_matches_watch_asset_and_golden_probabilities(self):
        with open(OUTPUT_PATH, "rb") as ours, open(WATCH_ASSET, "rb") as watch:
            self.assertEqual(ours.read(), watch.read(), "beat_context.bin trên đồng hồ khác bản trong ai_pipeline")
        golden = np.loadtxt(WATCH_GOLDEN, delimiter=",")
        self.assertGreaterEqual(len(golden), 6)
        probs = BeatContextModel().predict(golden[:, :25])
        np.testing.assert_allclose(probs, golden[:, 25:], atol=1e-5)
        self.assertTrue({0, 1, 2} <= set(probs.argmax(axis=1)), "Mẫu phải có đủ nhịp N, S và V")


class TestAfibFeaturesGolden(unittest.TestCase):
    """Kiểm tra parity công thức 12 đặc trưng AFib và dải lọc R-R [330, 2000] ms."""

    GOLDEN_RR_MS = [820, 790, 845, 810, 780, 860, 805, 830, 795, 850, 815, 785, 840, 800, 825, 810, 795, 835]
    GOLDEN_EXPECTED = [
        816.11108398,
        22.88592148,
        41.85057449,
        0.02804266,
        0.05128049,
        0.29411766,
        29.58624649,
        13.12192249,
        2.25471902,
        0.0,
        0.8125,
        0.98692572,
    ]

    def test_golden_12_features(self):
        feats = extract_rr_features(self.GOLDEN_RR_MS)
        self.assertIsNotNone(feats)
        self.assertEqual(len(feats), 12)
        np.testing.assert_allclose(feats, self.GOLDEN_EXPECTED, atol=1e-4)

    def test_physiological_rr_filtering_330_2000(self):
        # Chứa nhiễu <330ms và >2000ms bên cạnh đủ 18 nhịp hợp lệ
        dirty_rr = [200, 329] + self.GOLDEN_RR_MS + [2001, 2500]
        feats = extract_rr_features(dirty_rr)
        self.assertIsNotNone(feats)
        np.testing.assert_allclose(feats, self.GOLDEN_EXPECTED, atol=1e-4)

        # Dưới 15 khoảng R-R hợp lệ phải trả về None
        self.assertIsNone(extract_rr_features(self.GOLDEN_RR_MS[:14]))


class TestTfliteAssetsContract(unittest.TestCase):
    """Kiểm tra kích thước <= 2 MB, đồng bộ SHA-256 Watch == Mobile, I/O shape và smoke test .tflite."""

    ACTIVE_MODELS = ("ecg_1d_cnn.tflite", "ecg_tiny_cnn.tflite", "afib_rr.tflite")

    @staticmethod
    def _sha256(path: str) -> str:
        with open(path, "rb") as f:
            return hashlib.sha256(f.read()).hexdigest()

    def test_assets_exist_size_and_sha256_match(self):
        for name in self.ACTIVE_MODELS:
            w_path = os.path.join(WEAR_ASSETS_DIR, name)
            m_path = os.path.join(MOBILE_ASSETS_DIR, name)
            self.assertTrue(os.path.exists(w_path), f"Thiếu {w_path}")
            self.assertTrue(os.path.exists(m_path), f"Thiếu {m_path}")
            self.assertLessEqual(os.path.getsize(w_path), 2048 * 1024, f"{name} vượt quá 2048 KB")
            self.assertEqual(self._sha256(w_path), self._sha256(m_path), f"SHA-256 lệch ở {name}")

    def test_tflite_shapes_and_smoke_inference(self):
        import tensorflow as tf

        idx = np.arange(200, dtype=np.float32)
        diff = idx - 90.0
        beat = (
            0.08 * np.exp(-((diff + 45.0) ** 2) / 180.0)
            + 0.88 * np.exp(-(diff ** 2) / 36.0)
            - 0.14 * np.exp(-((diff + 12.0) ** 2) / 22.0)
            - 0.18 * np.exp(-((diff - 12.0) ** 2) / 32.0)
            + 0.28 * np.exp(-((diff - 62.0) ** 2) / 280.0)
        )
        beat = ((beat - beat.min()) / (beat.max() - beat.min())).astype(np.float32)
        x_cnn = beat.reshape(1, 200, 1)

        for cnn_name in ("ecg_1d_cnn.tflite", "ecg_tiny_cnn.tflite"):
            interp = tf.lite.Interpreter(model_path=os.path.join(WEAR_ASSETS_DIR, cnn_name))
            interp.allocate_tensors()
            in_det = interp.get_input_details()[0]
            out_det = interp.get_output_details()[0]
            self.assertEqual(tuple(in_det["shape"]), (1, 200, 1))
            self.assertEqual(tuple(out_det["shape"]), (1, 5))
            interp.set_tensor(in_det["index"], x_cnn)
            interp.invoke()
            probs = interp.get_tensor(out_det["index"])[0]
            self.assertEqual(int(np.argmax(probs)), 0, f"{cnn_name} không phân loại nhịp xoang giả lập về Class N (probs={probs})")

        afib_interp = tf.lite.Interpreter(model_path=os.path.join(WEAR_ASSETS_DIR, "afib_rr.tflite"))
        afib_interp.allocate_tensors()
        a_in = afib_interp.get_input_details()[0]
        a_out = afib_interp.get_output_details()[0]
        self.assertEqual(tuple(a_in["shape"]), (1, 12))
        self.assertEqual(tuple(a_out["shape"]), (1, 2))


class TestWatchNoise(unittest.TestCase):
    """Nhiễu đồng hồ dùng để tăng cường huấn luyện phải có đúng mức và đúng phổ như đo trên Galaxy Watch 7."""

    @staticmethod
    def _beats(n=400, seed=0):
        t = np.arange(200)
        rng = np.random.default_rng(seed)
        width = rng.uniform(3, 6, size=(n, 1))
        x = np.exp(-0.5 * ((t[None] - 90) / width) ** 2) + 0.15 * np.exp(-0.5 * ((t[None] - 150) / 12) ** 2)
        return ((x - x.min(1, keepdims=True)) / np.ptp(x, 1, keepdims=True)).astype(np.float32)

    @staticmethod
    def _level(X):
        """Đo như SignalStability.kt: 1.4826 * trung vị |sóng - TB 25 ms| chia biên độ QRS."""
        from watch_noise import qrs_span
        fast = np.abs(X - np.apply_along_axis(lambda r: np.convolve(r, np.ones(9) / 9, "same"), 1, X))[:, 10:-10]
        return 1.4826 * np.median(fast, axis=1) / qrs_span(X)

    def test_added_noise_reaches_the_requested_level(self):
        from watch_noise import add_watch_noise
        X = self._beats()
        for ratio in (0.03, 0.055):
            noisy = add_watch_noise(X, np.full(len(X), ratio), np.random.default_rng(1))
            self.assertAlmostEqual(float(np.median(self._level(noisy))), ratio, delta=0.006)
            self.assertEqual(noisy.shape, X.shape)
            self.assertAlmostEqual(float(noisy.min()), 0.0, places=5)
            self.assertAlmostEqual(float(noisy.max()), 1.0, places=5)

    def test_noise_spectrum_matches_the_watch(self):
        """Sau bộ lọc của đồng hồ, phần sóng nhanh của nhiễu đồng hồ dồn vào 18-45 Hz, phần còn lại là điện lưới."""
        from scipy.signal import welch
        from watch_noise import noise_bank
        bank = noise_bank(1)
        fast = bank - np.convolve(bank, np.ones(9) / 9, "same")
        f, p = welch(fast, FS, nperseg=1024)
        p = p / p.sum()
        self.assertTrue(0.55 < p[(f >= 18) & (f < 45)].sum() < 0.80)
        self.assertTrue(0.15 < p[f >= 45].sum() < 0.40)
        self.assertLess(p[f < 18].sum(), 0.08)

    def test_noisy_session_copy_is_reproducible_with_one_level_per_session(self):
        from watch_noise import MAX_SESSION_RATIO, noisy_session_copy, session_noise_ratios
        X = self._beats(300)
        sessions = np.repeat(np.arange(10), 30)
        ratios = session_noise_ratios(sessions)
        for k in range(10):
            self.assertEqual(len(np.unique(ratios[sessions == k])), 1)
        self.assertTrue(np.all((ratios >= 0) & (ratios <= MAX_SESSION_RATIO)))
        np.testing.assert_array_equal(noisy_session_copy(X, sessions), noisy_session_copy(X, sessions))
        self.assertGreater(len(np.unique(ratios)), 5)

    def test_training_augmentation_adds_watch_noise_to_most_beats(self):
        from train_1d_cnn import augment_beats
        X = self._beats(2000)
        levels = self._level(augment_beats(X, np.random.default_rng(3)))
        noisy_share = float((levels > 0.035).mean())
        self.assertTrue(0.30 < noisy_share < 0.55, f"{noisy_share:.2f} nhịp có nhiễu trên 0,035")


if __name__ == "__main__":
    unittest.main(verbosity=2)
