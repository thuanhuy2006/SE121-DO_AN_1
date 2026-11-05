import os
import re
import subprocess
import sys

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

# Các pattern dữ liệu ECG thô hoặc thông tin định danh y tế bị HARDCODE.
# Lưu ý: tên cột/biến `patient_id` (vd. df['patient_id'], groups=patient_ids) là hợp lệ —
# chỉ chặn khi gán trực tiếp một giá trị chuỗi/số cụ thể (vd. patient_id = "BN-0123").
FORBIDDEN_PATTERNS = [
    r"raw_ecg_stream\s*=\s*\[.*\]",
    r"[\"']?\bpatient_id\b[\"']?\s*[:=]\s*[\"'][^\"']+[\"']",
    r"[\"']?\bpatient_id\b[\"']?\s*[:=]\s*\d+",
    r"[\"']?\bvolunteer_name\b[\"']?\s*[:=]\s*[\"'][^\"']+[\"']",
]

SCANNED_EXTENSIONS = (".kt", ".py", ".json", ".xml")
SKIP_DIRS = (".git", ".gemini", "node_modules", "venv", "build", ".gradle")


def _staged_files():
    """Danh sách file đang staged; trả về None nếu không chạy trong git."""
    try:
        out = subprocess.run(
            ["git", "diff", "--cached", "--name-only", "--diff-filter=ACM"],
            capture_output=True, text=True, check=True,
        ).stdout
        return [f for f in out.splitlines() if f]
    except (subprocess.CalledProcessError, FileNotFoundError):
        return None


def _all_files():
    for root, dirs, files in os.walk("."):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        for file in files:
            yield os.path.join(root, file)


def scan_files(paths):
    has_violation = False
    for filepath in paths:
        norm = filepath.replace("\\", "/")
        if not norm.endswith(SCANNED_EXTENSIONS) or any(f"{d}/" in norm for d in SKIP_DIRS):
            continue
        if not os.path.isfile(filepath):
            continue
        with open(filepath, "r", encoding="utf-8", errors="ignore") as f:
            for line_no, line in enumerate(f, start=1):
                for pattern in FORBIDDEN_PATTERNS:
                    if re.search(pattern, line, re.IGNORECASE):
                        print(f"[Hook Violation] Phát hiện dữ liệu nhạy cảm/hardcoded ECG tại: {filepath}:{line_no}")
                        has_violation = True
    return has_violation


if __name__ == "__main__":
    # --all: quét toàn bộ repo; mặc định chỉ quét file đang staged (pre-commit)
    staged = None if "--all" in sys.argv else _staged_files()
    targets = staged if staged is not None else list(_all_files())
    if scan_files(targets):
        print("[Hook Blocked] Vui lòng loại bỏ dữ liệu sinh trắc học nhạy cảm trước khi thực hiện commit.")
        sys.exit(1)
    sys.exit(0)