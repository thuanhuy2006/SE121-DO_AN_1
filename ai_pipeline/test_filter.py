"""
test_filter.py
--------------
Unit test cho module tiền xử lý tín hiệu ECG (ai_pipeline/preprocess.py) và kiểm tra
đồng bộ hệ số lọc / cửa sổ cắt nhịp giữa Python và Wear OS (EcgSignalProcessor.kt).

Chạy từ thư mục gốc repo:
    python -m unittest ai_pipeline/test_filter.py -v
"""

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

from preprocess import filter_ecg, filter_ecg_causal, normalize_signal, resample_to_length  # noqa: E402

FS = 360
KOTLIN_PROCESSOR = os.path.join(
    THIS_DIR, "..", "wear_os", "src", "main", "java", "com", "example", "doan1", "sensor", "EcgSignalProcessor.kt"
)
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


if __name__ == "__main__":
    unittest.main(verbosity=2)
