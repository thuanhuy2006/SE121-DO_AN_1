package com.example.mobile_app.ui.screens

import com.example.mobile_app.ui.theme.OneUiTheme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.AiModelItem
import com.example.mobile_app.data.DEFAULT_AI_MODELS
import com.example.mobile_app.data.ModelTransferState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelManagementSheet(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    activeModelId: String,
    activeModelName: String,
    transferState: ModelTransferState,
    isConnected: Boolean,
    onDeployModel: (AiModelItem) -> Unit,
    onResetDefault: () -> Unit,
    onClearTransferState: () -> Unit
) {
    if (!isOpen) return

    val colors = OneUiTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmingModel by remember { mutableStateOf<AiModelItem?>(null) }
    val activeModelObj = DEFAULT_AI_MODELS.find { it.id == activeModelId }

    ModalBottomSheet(
        onDismissRequest = {
            if (transferState is ModelTransferState.Success || transferState is ModelTransferState.Error) {
                onClearTransferState()
            }
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = colors.cardBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .size(width = 42.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.cardBorder)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            // Header tiêu đề
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(colors.vitalCyanBg),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "🧠", fontSize = 22.sp)
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = "QUẢN LÝ MÔ HÌNH AI",
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 1. THẺ MÔ HÌNH ĐANG HOẠT ĐỘNG TRÊN GALAXY WATCH
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.successBg)
                    .border(1.2.dp, colors.success.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "MÔ HÌNH TRÊN GALAXY WATCH",
                            color = colors.success,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.success)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "ĐANG CHẠY",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = activeModelObj?.name ?: activeModelName,
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "Chức năng: ${activeModelObj?.function ?: "Đo ECG, sàng lọc 5 lớp nhịp tim AAMI"}",
                        color = colors.textSecondary,
                        fontSize = 13.sp
                    )

                    if (activeModelId != "ecg_1d_cnn") {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { onResetDefault() },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.vitalCyan),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Text("↺ Khôi phục mô hình mặc định", fontSize = 11.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 2. KHU VỰC HIỂN THỊ TIẾN TRÌNH CHUYỂN ĐỔI MÔ HÌNH
            AnimatedVisibility(visible = transferState !is ModelTransferState.Idle) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            when (transferState) {
                                is ModelTransferState.Success -> colors.successBg
                                is ModelTransferState.Error -> colors.alertBg
                                else -> colors.vitalCyanBg
                            }
                        )
                        .border(
                            1.dp,
                            when (transferState) {
                                is ModelTransferState.Success -> colors.success
                                is ModelTransferState.Error -> colors.alert
                                else -> colors.vitalCyan
                            },
                            RoundedCornerShape(16.dp)
                        )
                        .padding(16.dp)
                ) {
                    Column {
                        when (transferState) {
                            is ModelTransferState.Preparing -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.vitalCyan
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "Đang chuẩn bị mô hình...",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "Gửi tín hiệu tháo model cũ trên Galaxy Watch...",
                                            fontSize = 11.sp,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }
                            is ModelTransferState.Transferring -> {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Đang truyền tải sang Watch: ${transferState.modelName}",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "${transferState.progressPercent}%",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.sp,
                                            color = colors.vitalCyan
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LinearProgressIndicator(
                                        progress = { transferState.progressPercent / 100f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp)),
                                        color = colors.vitalCyan,
                                        trackColor = colors.cardBorder
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Khối ${transferState.currentChunk}/${transferState.totalChunks} • Đã gửi ${(transferState.bytesSent / 1024)} KB / ${(transferState.totalBytes / 1024)} KB",
                                        fontSize = 11.sp,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                            is ModelTransferState.Installing -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.vitalCyan
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "Đang kích hoạt mô hình...",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = colors.textPrimary
                                            )
                                            Text(
                                                text = "Khởi tạo TensorFlow Lite trên Exynos W1000...",
                                                fontSize = 11.sp,
                                                color = colors.textSecondary
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = onClearTransferState,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "Hủy",
                                            color = colors.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            is ModelTransferState.Success -> {
                                Column {
                                    Text(
                                        text = "🎉 CÀI ĐẶT THÀNH CÔNG!",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = colors.success
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = transferState.message,
                                        fontSize = 12.sp,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Button(
                                        onClick = onClearTransferState,
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.success),
                                        modifier = Modifier
                                            .align(Alignment.End)
                                            .height(34.dp)
                                    ) {
                                        Text("Hoàn tất", fontSize = 11.sp)
                                    }
                                }
                            }
                            is ModelTransferState.Error -> {
                                Column {
                                    Text(
                                        text = "⚠️ LỖI CÀI ĐẶT MÔ HÌNH",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = colors.alert
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = transferState.error,
                                        fontSize = 12.sp,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Button(
                                        onClick = onClearTransferState,
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.alert),
                                        modifier = Modifier
                                            .align(Alignment.End)
                                            .height(34.dp)
                                    ) {
                                        Text("Đóng", fontSize = 11.sp)
                                    }
                                }
                            }
                            is ModelTransferState.Idle -> {}
                        }
                    }
                }
            }

            // 3. DANH SÁCH MÔ HÌNH KHẢ DỤNG TRONG KHO (Không lặp lại mô hình đang chạy trên Watch)
            val availableModels = DEFAULT_AI_MODELS.filter { it.id != activeModelId }
            val isTransferBusy = transferState is ModelTransferState.Preparing ||
                transferState is ModelTransferState.Transferring ||
                transferState is ModelTransferState.Installing

            if (availableModels.isNotEmpty()) {
                Text(
                    text = "KHO MÔ HÌNH AI",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )

                Spacer(modifier = Modifier.height(10.dp))

                availableModels.forEach { model ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.cardSubtle)
                            .border(1.dp, colors.cardBorder, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Column {
                            Text(
                                text = model.name,
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            Text(
                                text = "Chức năng: ${model.function}",
                                color = colors.textSecondary,
                                fontSize = 13.sp
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Button(
                                onClick = { confirmingModel = model },
                                enabled = isConnected && !isTransferBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.vitalCyan),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(38.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = if (!isConnected) "Cần kết nối đồng hồ để đổi" else "Chọn mô hình này",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    // HỘP THOẠI XÁC NHẬN CHUYỂN ĐỔI MÔ HÌNH
    confirmingModel?.let { targetModel ->
        AlertDialog(
            onDismissRequest = { confirmingModel = null },
            title = {
                Text(
                    text = "Đổi mô hình AI",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column {
                    Text(
                        text = "Chuyển sang mô hình: ${targetModel.name}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Chức năng: ${targetModel.function}",
                        fontSize = 13.sp,
                        color = colors.textSecondary
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val m = targetModel
                        confirmingModel = null
                        onDeployModel(m)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.vitalCyan)
                ) {
                    Text("Đồng ý", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingModel = null }) {
                    Text("Hủy", color = colors.textMuted)
                }
            }
        )
    }
}
