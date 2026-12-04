"""Kiểm thử ngưỡng từ chối của đồng hồ (chỉ cần numpy)."""

import os
import sys
import unittest

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from device_rules import apply_device_rules


class TestDeviceRules(unittest.TestCase):

    def test_confident_pvc_is_kept(self):
        probs = np.array([[0.10, 0.05, 0.80, 0.03, 0.02]])
        self.assertEqual(apply_device_rules(probs).tolist(), [2])

    def test_low_confidence_pvc_falls_back_to_normal(self):
        probs = np.array([[0.25, 0.10, 0.55, 0.05, 0.05]])
        self.assertEqual(apply_device_rules(probs).tolist(), [0])

    def test_pvc_with_high_normal_prob_falls_back(self):
        probs = np.array([[0.31, 0.00, 0.65, 0.02, 0.02]])
        self.assertEqual(apply_device_rules(probs).tolist(), [0])

    def test_unknown_needs_080(self):
        self.assertEqual(apply_device_rules(np.array([[0.05, 0.0, 0.0, 0.0, 0.75]])).tolist(), [0])
        self.assertEqual(apply_device_rules(np.array([[0.05, 0.0, 0.0, 0.0, 0.85]])).tolist(), [4])
        self.assertEqual(apply_device_rules(np.array([[0.16, 0.0, 0.0, 0.0, 0.82]])).tolist(), [0])

    def test_normal_unchanged_and_batch_shape(self):
        probs = np.array([
            [0.90, 0.02, 0.03, 0.03, 0.02],
            [0.05, 0.85, 0.05, 0.03, 0.02],
        ])
        self.assertEqual(apply_device_rules(probs).tolist(), [0, 1])

    def test_rejects_bad_shape(self):
        with self.assertRaises(ValueError):
            apply_device_rules(np.array([0.5, 0.5]))


if __name__ == "__main__":
    unittest.main()
