package com.trackferry.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester

/** 播放页里的五段音效切换：直接铺在舞台上。 */
@Composable
internal fun SoundPanel(short: Boolean, first: FocusRequester, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val chosen by SoundSettings.preset.collectAsState()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("音效", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            Text("和网页里的预设一样，只作用于这台电视", color = Muted, fontSize = 14.sp)
        }
        EqPresets(chosen, focus = first) { SoundSettings.choose(context, it) }
        if (!short) Text("小爱音箱自己解码播放，收不到这里的音效。", color = Muted, fontSize = 13.sp)
    }
}

/** 八个预设，四列两行。当前生效的亮字加光条；[onLook] 报告焦点停在哪个上，离开时是 null。 */
@Composable
internal fun EqPresets(chosen: String, modifier: Modifier = Modifier, focus: FocusRequester? = null,
                       onLook: (String?) -> Unit = {}, onChoose: (String) -> Unit) {
    var looking by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EQ_PRESETS.chunked(if (LocalCarFrame.current?.slim == true) 2 else 4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { p ->
                    TvButton(
                        p.label,
                        (if (focus != null && p.name == chosen) Modifier.focusRequester(focus) else Modifier).weight(1f),
                        selected = p.name == chosen,
                        look = ButtonLook.Large,
                        onFocus = { on ->
                            if (on) looking = p.name else if (looking == p.name) looking = null
                            onLook(looking)
                        },
                    ) { onChoose(p.name) }
                }
            }
        }
    }
}
