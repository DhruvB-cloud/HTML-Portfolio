package app.checkout

import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.checkout.core.Verdict

@Composable
fun SessionScreen(ui: SessionUi, camera: LifecycleCameraController) {
    Column(Modifier.fillMaxSize().background(Bg).systemBarsPadding()) {
        if (ui.cameraOn) {
            Box(Modifier.fillMaxWidth().weight(1.4f).background(Color.Black)) {
                AndroidView(
                    factory = { ctx -> PreviewView(ctx).apply { controller = camera; scaleType = PreviewView.ScaleType.FILL_CENTER } },
                    modifier = Modifier.fillMaxSize(),
                )
                if (ui.countdown > 0) Text("${ui.countdown}", Modifier.align(Alignment.Center), fontSize = 140.sp, fontWeight = FontWeight.Black, color = Color.White)
                if (ui.hint.isNotEmpty()) Text(ui.hint, Modifier.align(Alignment.BottomCenter).padding(16.dp).background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(10.dp), fontSize = 20.sp, color = Color.White)
            }
        }
        val list = rememberLazyListState()
        LaunchedEffect(ui.msgs.size) { if (ui.msgs.isNotEmpty()) list.animateScrollToItem(ui.msgs.lastIndex) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Spacer(Modifier.height(8.dp)) }
            itemsIndexed(ui.msgs) { _, m -> MessageRow(m) }
            item { Spacer(Modifier.height(8.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(14.dp).clip(CircleShape).background(if (ui.listening) Red else Line))
            Spacer(Modifier.size(10.dp))
            Text(
                when { ui.status.isNotEmpty() -> ui.status; ui.listening -> "Listening…  (say “thank you bye” to finish)"; else -> "" },
                color = Dim, fontSize = 15.sp,
            )
        }
    }
}

@Composable
private fun MessageRow(m: Msg) {
    when (m) {
        is Msg.Bot -> Bubble(m.text, Card, Alignment.Start)
        is Msg.Me -> if (m.photo != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Image(m.photo, null, Modifier.size(140.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
            }
        } else Bubble(m.text, MeBubble, Alignment.End)
        is Msg.Sys -> Text(m.text, Modifier.fillMaxWidth(), color = Dim, fontSize = 14.sp, textAlign = TextAlign.Center)
        is Msg.Card -> VerdictCard(m.verdict)
    }
}

@Composable
private fun Bubble(text: String, color: Color, align: Alignment.Horizontal) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (align == Alignment.End) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(text, Modifier.widthIn(max = 320.dp).background(color, RoundedCornerShape(18.dp)).padding(12.dp), fontSize = 18.sp)
    }
}

@Composable
fun VerdictCard(v: Verdict) {
    val ring = when { v.score >= 8 -> Green; v.score <= 5 -> Red; else -> Gold }
    Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).border(1.dp, Line, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(80.dp).border(6.dp, ring, CircleShape), contentAlignment = Alignment.Center) {
                Text("${v.score}", fontSize = 32.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.size(14.dp))
            Column {
                Text(v.decision.uppercase(), color = Dim, fontSize = 12.sp, letterSpacing = 1.sp)
                Text(v.headline, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
        }
        Section("What works", v.whatWorks)
        Section("What to change", v.whatToChange)
        if (v.alternatives.isNotEmpty()) {
            Heading("Alternatives from your wardrobe")
            v.alternatives.forEach { a ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    a.itemIds.mapNotNull { id -> Store.wardrobe.firstOrNull { it.id == id } }.forEach { item ->
                        val bmp = remember(item.id) { Store.itemPhoto(item.id).takeIf { it.exists() }?.readBytes()?.let(Img::bitmap)?.asImageBitmap() }
                        if (bmp != null) Image(bmp, item.name, Modifier.padding(end = 6.dp).size(54.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        else Text(item.name, Modifier.padding(end = 6.dp).background(Line, RoundedCornerShape(8.dp)).padding(6.dp), fontSize = 12.sp)
                    }
                    Text(a.description)
                }
            }
        }
        if (v.weatherNote.isNotBlank()) { Heading("Weather"); Text(v.weatherNote) }
        Heading("Time at each place")
        v.venues.forEach { TimeRow(it.name, it.note, it.stay) }
        TimeRow("Estimated back home", "", v.estimatedReturn)
    }
}

@Composable private fun Heading(t: String) = Text(t.uppercase(), Modifier.padding(top = 14.dp, bottom = 4.dp), color = Dim, fontSize = 12.sp, letterSpacing = 1.sp)

@Composable private fun Section(title: String, items: List<String>) {
    Heading(title)
    if (items.isEmpty()) Text("—", color = Dim) else items.forEach { Text("• $it") }
}

@Composable private fun TimeRow(name: String, note: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name)
            if (note.isNotBlank()) Text(note, color = Dim, fontSize = 13.sp)
        }
        Text(value, color = Gold, fontWeight = FontWeight.Bold)
    }
}
