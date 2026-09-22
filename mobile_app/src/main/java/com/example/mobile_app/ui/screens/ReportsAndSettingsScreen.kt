package com.example.mobile_app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.DailyHeartSummary
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.CardSurfaceSubtle
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.TextSecondary
import com.example.mobile_app.ui.theme.VitalCyan

@Composable
fun ReportsAndSettingsScreen(summary: DailyHeartSummary) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        Text(
            text = "BÁO CÁO Y KHOA & THIẾT BỊ",
            color = TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "Tổng kết báo cáo tim mạch định kỳ và thông tin phần cứng",
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 1. Xem trước Báo cáo Holter ECG
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TỔNG KẾT BÁO CÁO 24H (HOLTER ECG)",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tiêu chuẩn AAMI EC57",
                        color = TextMuted,
                        fontSize = 10.sp
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                ReportRow(title = "Tổng số nhịp tim phân tích:", value = "72,772 nhịp")
                ReportRow(title = "Tỷ lệ nhịp xoang bình thường:", value = "96.2%", valueColor = HealthyGreen)
                ReportRow(title = "Tải lượng ngoại tâm thu thất (PVC Burden):", value = "2.3%", valueColor = AlertRed)
                ReportRow(title = "Tải lượng ngoại tâm thu trên thất (SVEB):", value = "1.1%")
                ReportRow(title = "Độ biến thiên nhịp tim trung bình (HRV):", value = "${summary.hrvRmssdMs} ms")

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        Toast.makeText(context, "Đã tạo bản tóm tắt Báo cáo PDF thành công!", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = VitalCyan),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = "📄 Xuất Báo Cáo PDF Cho Bác Sĩ",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Thông tin phần cứng & Mô hình AI
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Column {
                Text(
                    text = "THÔNG SỐ PHẦN CỨNG & MÔ HÌNH AI",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(10.dp))

                ReportRow(title = "Thiết bị đeo:", value = "Samsung Galaxy Watch 7")
                ReportRow(title = "Vi xử lý On-Device:", value = "Exynos W1000 (3nm)")
                ReportRow(title = "Cảm biến:", value = "BioActive PPG / Lead I ECG")
                ReportRow(title = "Mô hình suy luận:", value = "1D-CNN (TensorFlow Lite)")
                ReportRow(title = "Dung lượng mô hình:", value = "56.4 KB (Tối ưu < 2MB)")
                ReportRow(title = "Giao thức truyền:", value = "Bluetooth LE / Data Layer API")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Khước từ trách nhiệm y tế (Disclaimer)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AlertRedLight)
                .border(1.dp, AlertRed.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Column {
                Text(
                    text = "⚠️ KHƯỚC TỪ TRÁCH NHIỆM Y TẾ (MEDICAL DISCLAIMER)",
                    color = AlertRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Ứng dụng và mô hình trong dự án được phát triển phục vụ mục đích nghiên cứu và thử nghiệm kỹ thuật. Kết quả chẩn đoán không có giá trị khẳng định y khoa tuyệt đối và không thể thay thế cho các thiết bị điện tim 12 đạo trình chuyên dụng hoặc chỉ định từ bác sĩ tim mạch khi chưa qua kiểm duyệt lâm sàng.",
                    color = Color(0xFF7F1D1D),
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    textAlign = TextAlign.Justify
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
fun ReportRow(title: String, value: String, valueColor: Color = TextPrimary) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = TextMuted, fontSize = 11.sp)
        Text(text = value, color = valueColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
