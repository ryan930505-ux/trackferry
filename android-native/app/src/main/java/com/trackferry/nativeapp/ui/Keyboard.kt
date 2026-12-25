package com.trackferry.nativeapp.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

/**
 * 键盘收起就结束输入。
 *
 * 系统返回键只收键盘，输入框还占着焦点：光标一直闪，关掉弹窗或从别的应用回来时键盘又会自己弹出来。
 * [place] 是当前所在的地方（标签页、弹窗），换了地方也结束输入，键盘不会留在新页面上。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EndTypingWithKeyboard(vararg place: Any?) {
    val focus = LocalFocusManager.current
    val visible = WindowInsets.isImeVisible
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (seen && !visible) focus.clearFocus()
        seen = visible
    }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(*place) {
        if (started) focus.clearFocus()
        started = true
    }
}

/** 手指一滑列表就收起键盘，把被挡住的内容让出来。输入框自己滚到看得见的位置不算。 */
internal fun Modifier.hideKeyboardOnDrag(): Modifier = composed {
    val keyboard = LocalSoftwareKeyboardController.current
    val connection = remember(keyboard) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) keyboard?.hide()
                return Offset.Zero
            }
        }
    }
    nestedScroll(connection)
}
