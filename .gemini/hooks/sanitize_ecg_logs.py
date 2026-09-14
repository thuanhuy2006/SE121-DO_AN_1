import os
import re
import sys

# Các pattern dữ liệu ECG thô hoặc thông tin định danh y tế
FORBIDDEN_PATTERNS = [
    r"raw_ecg_stream\s*=\s*\[.*\]",
    r"patient_id",
    r"volunteer_name"
]

def scan_files():
    has_violation = False
    for root, _, files in os.walk("."):
        if any(skip in root for skip in [".git", ".gemini", "node_modules", "venv"]):
            continue
        for file in files:
            if file.endswith((".kt", ".py", ".json", ".xml")):
                filepath = os.path.join(root, file)
                with open(filepath, "r", encoding="utf-8", errors="ignore") as f:
                    content = f.read()
                    for pattern in FORBIDDEN_PATTERNS:
                        if re.search(pattern, content, re.IGNORECASE):
                            print(f"[Hook Violation] Phát hiện dữ liệu nhạy cảm/hardcoded ECG tại: {filepath}")
                            has_violation = True
    return has_violation

if __name__ == "__main__":
    if scan_files():
        print("[Hook Blocked] Vui lòng loại bỏ dữ liệu sinh trắc học nhạy cảm trước khi thực hiện commit.")
        sys.exit(1)
    sys.exit(0)