import sys
import os

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8')

MAX_ALLOWED_KB = 2048  # 2MB Budget cho Wear OS Assets

def main():
    if len(sys.argv) < 2:
        print("[Hook Error] Thiếu đường dẫn file đích.")
        sys.exit(1)

    target_file = sys.argv[1]
    if not os.path.exists(target_file):
        # File đang trong quá trình tạo mới
        sys.exit(0)

    file_size_kb = os.path.getsize(target_file) / 1024
    if file_size_kb > MAX_ALLOWED_KB:
        print(f"[Hook Rejection] Kích thước file {target_file} ({file_size_kb:.2f} KB) vượt quá giới hạn tối đa {MAX_ALLOWED_KB} KB cho Galaxy Watch 7.")
        sys.exit(1)

    print(f"[Hook Passed] Model size {file_size_kb:.2f} KB nằm trong ngân sách cho phép.")
    sys.exit(0)

if __name__ == "__main__":
    main()