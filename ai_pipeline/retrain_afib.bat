@echo off
REM Train lai model AFib tren chuoi R-R do bo Pan-Tompkins cua dong ho phat hien.
REM Chay tu thu muc goc cua repo:  ai_pipeline\retrain_afib.bat
setlocal
cd /d "%~dp0.."

echo === 1/4 Cai thu vien can thiet ===
python -m pip install --upgrade wfdb numba scikit-learn || goto :error

echo === 2/4 Kiem tra bo phat hien dinh R ban Python ===
python -m unittest ai_pipeline/test_watch_rpeak.py || goto :error

echo === 3/4 Tao dataset R-R (tai AFDB + MIT-BIH lan dau, co the mat 10-30 phut) ===
python ai_pipeline/build_afib_dataset.py --peaks watch || goto :error

echo === 4/4 Train model AFib va xuat TFLite ===
python ai_pipeline/train_afib.py || goto :error

echo.
echo Xong. Kiem tra lai:
echo   python -m unittest ai_pipeline/test_filter.py ai_pipeline/test_watch_rpeak.py
echo   git -c core.autocrlf=true diff --stat
echo Neu ket qua tot, commit afib_rr.tflite (3 ban sao), afib_rr_meta.json va AfibRhythmClassifier.kt.
exit /b 0

:error
echo Loi o buoc tren, dung lai.
exit /b 1
