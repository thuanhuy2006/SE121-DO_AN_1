package com.example.mobile_app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mobile_app.data.ArrhythmiaEvent
import com.example.mobile_app.service.WearableDataReceiver
import com.example.mobile_app.ui.screens.BeatInspectorScreen
import com.example.mobile_app.ui.screens.HistoryAnalyticsScreen
import com.example.mobile_app.ui.screens.LiveMonitorScreen
import com.example.mobile_app.ui.screens.ReportsAndSettingsScreen
import com.example.mobile_app.ui.theme.CardBorder
import com.example.mobile_app.ui.theme.CardSurface
import com.example.mobile_app.ui.theme.DoAn1Theme
import com.example.mobile_app.ui.theme.MedicalDarkBg
import com.example.mobile_app.ui.theme.TextMuted
import com.example.mobile_app.ui.theme.VitalCyan

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DoAn1Theme {
                MainAppContainer()
            }
        }
    }
}

@Composable
fun MainAppContainer() {
    val context = LocalContext.current
    val receiver = remember { WearableDataReceiver(context) }

    val livePacket by receiver.livePacket.collectAsState()
    val arrhythmiaEvents by receiver.arrhythmiaEvents.collectAsState()
    val dailySummary by receiver.dailySummary.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedEventForInspection by remember { mutableStateOf<ArrhythmiaEvent?>(null) }
    var isSimulating by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        receiver.start()
        onDispose {
            receiver.stop()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MedicalDarkBg,
        bottomBar = {
            ModernBottomNavBar(
                selectedTab = selectedTab,
                onTabSelected = { tabIndex ->
                    selectedTab = tabIndex
                    // Nếu người dùng chọn lại tab khác thì đóng màn hình inspect
                    if (tabIndex != 2) {
                        selectedEventForInspection = null
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> LiveMonitorScreen(
                    packet = livePacket,
                    isSimulating = isSimulating,
                    onToggleSimulation = { enable ->
                        isSimulating = enable
                        receiver.toggleSimulation(enable)
                    }
                )

                1 -> HistoryAnalyticsScreen(
                    summary = dailySummary,
                    events = arrhythmiaEvents,
                    onSelectEvent = { event ->
                        selectedEventForInspection = event
                        selectedTab = 2 // Chuyển sang tab Beat Inspector
                    }
                )

                2 -> {
                    val eventToInspect = selectedEventForInspection ?: arrhythmiaEvents.firstOrNull() ?: ArrhythmiaEvent()
                    BeatInspectorScreen(
                        event = eventToInspect,
                        onBack = {
                            selectedTab = 1 // Quay lại tab Lịch sử
                        }
                    )
                }

                3 -> ReportsAndSettingsScreen(summary = dailySummary)
            }
        }
    }
}

@Composable
fun ModernBottomNavBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val tabs = listOf(
        Pair("Trực tiếp", "❤️"),
        Pair("Lịch sử", "📊"),
        Pair("Soi sóng", "🔬"),
        Pair("Báo cáo", "📑")
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
            .padding(vertical = 8.dp, horizontal = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, pair ->
                val isSelected = selectedTab == index
                val itemColor = if (isSelected) VitalCyan else TextMuted

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onTabSelected(index) }
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = pair.second,
                        fontSize = if (isSelected) 18.sp else 16.sp
                    )
                    Text(
                        text = pair.first,
                        color = itemColor,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}