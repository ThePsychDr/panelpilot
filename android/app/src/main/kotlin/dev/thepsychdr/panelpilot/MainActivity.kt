package dev.thepsychdr.panelpilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import dev.thepsychdr.panelpilot.ui.PanelPilotApp

private val OledColorScheme = darkColorScheme(
  background = Color.Black,
  surface = Color.Black,
  surfaceVariant = Color(0xFF0A0A0C),
  surfaceContainerLowest = Color.Black,
  surfaceContainerLow = Color(0xFF060608),
  surfaceContainer = Color(0xFF09090B),
  surfaceContainerHigh = Color(0xFF0B0B0E),
  surfaceContainerHighest = Color(0xFF101014),
  surfaceTint = Color.Transparent,
  onBackground = Color.White,
  onSurface = Color.White,
)

class MainActivity : ComponentActivity() {
  private val vm: PanelPilotViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
    )
    setContent {
      MaterialTheme(colorScheme = OledColorScheme) {
        PanelPilotApp(vm)
      }
    }
  }
}
