package com.trackferry.tv

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text

internal enum class StageGroup(val title: String, val choices: List<StageChoice>, val current: (StageStyle) -> StageChoice) {
    Scene("背景", StageScene.entries, { it.scene }),
    Cover("封面", StageCover.entries, { it.cover }),
    Lyrics("歌词", StageLyrics.entries, { it.lyrics }),
    Wave("音波", StageWave.entries, { it.wave }),
}

internal fun StageStyle.choose(choice: StageChoice): StageStyle = when (choice) {
    is StageScene -> copy(scene = choice)
    is StageCover -> copy(cover = choice)
    is StageLyrics -> copy(lyrics = choice)
    is StageWave -> copy(wave = choice)
}

internal class StagePreferences(context: Context) {
    private val disk: SharedPreferences = context.getSharedPreferences("tv_stage", Context.MODE_PRIVATE)
    fun load(): StageStyle {
        var style = StageStyle()
        for (group in StageGroup.entries) {
            val id = disk.getString(group.name, null)
            val choice = group.choices.firstOrNull { it.id == id } ?: continue
            style = style.choose(choice)
        }
        return style
    }

    fun save(style: StageStyle) {
        disk.edit {
            for (group in StageGroup.entries) putString(group.name, group.current(style).id)
        }
    }
}

/** 选舞台样式时几乎不压暗页面，让背后的背景、封面、歌词和音波实时看清。 */
internal const val STAGE_SCRIM = .06f

@Composable
internal fun StageDialog(style: StageStyle, select: (StageChoice) -> Unit, close: () -> Unit) {
    val end = if (LocalCarFrame.current == null) 36.dp else 12.dp
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CarScaled {
            GlassScrim(close, dim = STAGE_SCRIM, shoot = false) {
                StagePanel(style, select, close, Modifier.align(Alignment.TopEnd).padding(top = 12.dp, start = 12.dp, end = end))
            }
        }
    }
}

/** 只展开一排选项，舞台留在背后。上下在分类和已选项之间走，经过其他分类不改它们的选择。 */
@Composable
internal fun StagePanel(style: StageStyle, select: (StageChoice) -> Unit, close: () -> Unit, modifier: Modifier = Modifier) {
    var group by remember { mutableStateOf(StageGroup.Scene) }
    val tabs = remember { StageGroup.entries.associateWith { FocusRequester() } }
    val options = remember { StageGroup.entries.flatMap { it.choices }.associateWith { FocusRequester() } }
    val touching = carTouching()
    val calm = !LocalGlassEffects.current
    val active = group
    val selected = active.current(style)
    LaunchedEffect(Unit) {
        options.getValue(selected).take()
    }
    Column(modifier.widthIn(max = 460.dp).fillMaxWidth().glass(RoundedCornerShape(22.dp), bright = false).carPanel()
        .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                for ((i, tab) in StageGroup.entries.withIndex()) {
                    TvButton(tab.title, Modifier.focusRequester(tabs.getValue(tab)).focusProperties {
                        if (i > 0) left = tabs.getValue(StageGroup.entries[i - 1])
                        if (i < StageGroup.entries.lastIndex) right = tabs.getValue(StageGroup.entries[i + 1])
                        down = if (group == active) options.getValue(selected) else FocusRequester.Cancel
                    }, selected = group == tab, tone = if (group == tab) Accent else null,
                        onFocus = { if (it && !touching) group = tab }) { group = tab }
                }
            }
            GlyphButton("关闭舞台", TvGlyph.Close, Modifier.focusProperties { down = options.getValue(selected) }, size = 34.dp, onClick = close)
        }
        key(active) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                for ((i, choice) in active.choices.withIndex()) {
                    val choose = { select(choice) }
                    TvButton(choice.label, Modifier.focusRequester(options.getValue(choice)).focusProperties {
                        left = if (i > 0) options.getValue(active.choices[i - 1]) else FocusRequester.Cancel
                        right = if (i < active.choices.lastIndex) options.getValue(active.choices[i + 1]) else FocusRequester.Cancel
                        up = tabs.getValue(active)
                    }, selected = choice == selected, tone = if (choice == selected) Accent else null,
                        onFocus = { if (it && !touching) choose() }, onClick = choose)
                }
            }
        }
        if (calm) Text(
            "已简化动效，可在「设置 → 屏保 → 画面动效」调整",
            Modifier.padding(horizontal = 4.dp), color = Muted, fontSize = 11.sp, lineHeight = 11.sp)
    }
}
