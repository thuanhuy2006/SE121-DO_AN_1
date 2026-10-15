package com.example.mobile_app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ConnectionState
import com.example.mobile_app.data.LiveEcgPacket
import com.example.mobile_app.ui.theme.AlertRed
import com.example.mobile_app.ui.theme.AlertRedLight
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.HealthyGreen
import com.example.mobile_app.ui.theme.MedicalWhiteBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.TextPrimary
import com.example.mobile_app.ui.theme.VitalCyan
import com.example.mobile_app.ui.theme.VitalCyanLight

@Composable
fun ReportsAndSettingsScreen(
    packet: LiveEcgPacket,
    connectionState: ConnectionState,
    isBluetoothOn: Boolean,
    onOpenBluetoothConfig: () -> Unit,
    onOpenModelManagement: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedicalWhiteBg)
            .verticalScroll(scrollState)
            .padding(16.dp)
    ) {
        // Tiêu đề trang Cài đặt
        Text(
            text = "CÀI ĐẶT & THIẾT BỊ",
            color = TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black
        )
        Text(
            text = "Quản lý kết nối Bluetooth, Mô hình AI và tùy chọn ứng dụng",
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 1. MỤC KẾT NỐI BLUETOOTH (Chạm vào để mở cấu hình kết nối Bluetooth)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .clickable { onOpenBluetoothConfig() }
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(VitalCyanLight),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "📶", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Kết nối Bluetooth",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val statusDesc = when {
                            connectionState == ConnectionState.CONNECTED ->
                                "🟢 Đã kết nối: ${packet.connectedDeviceName ?: "Galaxy Watch"}"
                            connectionState == ConnectionState.CONNECTING ->
                                "🟡 Đang kết nối..."
                            connectionState == ConnectionState.SCANNING ->
                                "🔍 Đang tìm kiếm đồng hồ..."
                            !isBluetoothOn ->
                                "🔴 Bluetooth điện thoại đang tắt"
                            else ->
                                "⚪ Chưa kết nối (Chạm để cấu hình)"
                        }
                        Text(
                            text = statusDesc,
                            color = if (connectionState == ConnectionState.CONNECTED) HealthyGreen else TextMuted,
                            fontSize = 12.sp,
                            fontWeight = if (connectionState == ConnectionState.CONNECTED) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Cấu hình ❯",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. MỤC QUẢN LÝ MÔ HÌNH AI (Đổi mô hình: ECG vs Đo nhịp tim vs Tiết kiệm pin)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(CardSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                .clickable { onOpenModelManagement() }
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(VitalCyanLight),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "🧠", fontSize = 22.sp)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Mô hình AI trên Watch",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = packet.activeModelName,
                            color = VitalCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Chạm để đổi sang mô hình đo nhịp tim hoặc tối ưu pin",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(VitalCyanLight)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Đổi Model ❯",
                        color = VitalCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. Khước từ trách nhiệm y tế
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
                    text = "⚠️ LƯU Ý AN TOÀN Y TẾ",
                    color = AlertRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Ứng dụng hỗ trợ theo dõi nhịp tim cá nhân. Kết quả chẩn đoán mang tính chất tham khảo kỹ thuật, không thể thay thế cho thiết bị điện tim chuyên dụng 12 đạo trình tại bệnh viện hoặc chỉ định chuyên môn từ bác sĩ tim mạch.",
                    color = Color(0xFF7F1D1D),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.Justify
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}
