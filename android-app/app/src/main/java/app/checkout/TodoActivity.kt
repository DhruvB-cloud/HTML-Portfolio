package app.checkout

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The To-Do app's own home-screen icon. Shares its lists with Checkout. */
class TodoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CheckoutTheme {
                Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
                    Text("To-Do", Modifier.padding(16.dp), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    TodoScreen()
                }
            }
        }
    }
}
