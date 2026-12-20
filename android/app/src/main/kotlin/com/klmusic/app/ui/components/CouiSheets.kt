package com.klmusic.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import com.itos.coui.theme.CouiTheme
import androidx.compose.runtime.LaunchedEffect

/**
 * 新建歌单（COUI）：官方 Dialog + 官方 Group/Item 行内的 BasicTextField，
 * 不再使用自绘底部面板与自绘输入框。
 */
@Composable
fun CouiNewPlaylistDialog(
    song: com.klmusic.app.data.Song?,
    onCreate: (String) -> Unit,
    onCancel: () -> Unit
) {
    val colors = CouiTheme.colorScheme
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    Dialog(
        onDismissRequest = onCancel,
        title = if (song != null) "新建歌单并加入" else "新建歌单",
        confirmAction = CouiDialogAction(
            text = "创建",
            enabled = text.isNotBlank(),
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(colors.accent),
            onClick = { onCreate(text.trim()) }
        ),
        dismissAction = CouiDialogAction(text = "返回", onClick = onCancel)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Group(modifier = Modifier.couiBleed()) {
                Item(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        CouiText(
                            text = "歌单名称",
                            kind = CouiTextKind.ItemSummary,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        if (text.isEmpty()) {
                            CouiText(
                                text = "给歌单起个名字",
                                kind = CouiTextKind.ItemSummary,
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            singleLine = true,
                            textStyle = TextStyle(color = colors.onSurface, fontSize = 16.sp),
                            cursorBrush = SolidColor(colors.accent)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
}
