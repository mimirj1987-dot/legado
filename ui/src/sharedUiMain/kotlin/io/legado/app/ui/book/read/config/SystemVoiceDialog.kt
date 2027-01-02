package io.legado.app.ui.book.read.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.help.tts.SystemTtsVoice
import io.legado.app.ui.compose.component.AppDialogScaffold
import io.legado.app.ui.compose.component.AppDialogSizes
import io.legado.app.ui.compose.component.AppRadioButton
import io.legado.app.ui.compose.component.FastScrollLazyColumn
import io.legado.app.ui.compose.theme.AppTheme
import io.legado.app.ui.compose.theme.AppTheme.DesignTokens
import legado.ui.generated.resources.Res
import legado.ui.generated.resources.system_default
import legado.ui.generated.resources.system_voice
import legado.ui.generated.resources.system_voice_empty
import org.jetbrains.compose.resources.stringResource

/**
 * 系统语音选择对话框：列出平台枚举出的全部已安装语音，由用户指定一个具体语音。
 *
 * [voices] 由调用方在打开对话框时通过 [io.legado.app.help.tts.SystemTtsEngine.availableVoices]
 * 实时枚举（iOS 即 AVSpeechSynthesisVoice.speechVoices()），不在 UI 层缓存。
 * 第一行恒为"系统默认"，选中后回写空标识，清除手动指定的语音。
 *
 * @param voices 已安装的系统语音（id 为平台标识，name/language 仅展示）
 * @param selectedVoiceId 当前选中的语音标识；null/空 = 跟随系统默认
 * @param onSelectVoice 用户选中某行后回调：具体语音 id，或 null（系统默认）
 * @param onDismiss 关闭回调
 */
@Composable
fun SystemVoiceDialog(
    voices: List<SystemTtsVoice>,
    selectedVoiceId: String?,
    onSelectVoice: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(selectedVoiceId) {
        mutableStateOf(selectedVoiceId?.takeIf { it.isNotBlank() })
    }
    val colors = AppTheme.colors

    AppDialogScaffold(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.system_voice),
        contentPadding = PaddingValues(0.dp),
        properties = AppDialogSizes.properties(),
    ) {
        FastScrollLazyColumn(
            modifier = Modifier.fillMaxWidth(),
            wrapContentHeight = true,
        ) {
            item(key = "systemDefault") {
                VoiceRow(
                    title = stringResource(Res.string.system_default),
                    summary = null,
                    checked = selected == null,
                    onSelect = {
                        selected = null
                        onSelectVoice(null)
                    },
                )
            }
            if (voices.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = stringResource(Res.string.system_voice_empty),
                        color = colors.secondaryText,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DesignTokens.spacingLg, vertical = DesignTokens.spacingDefault),
                    )
                }
            } else {
                items(voices, key = { it.id }) { voice ->
                    VoiceRow(
                        // 同名同语言的普通/增强音质会共用 name，副标题带上 language 与完整
                        // identifier，保证用户能区分并指定到"具体那一个"语音。
                        title = voice.name,
                        summary = if (voice.language.isBlank()) {
                            voice.id
                        } else {
                            "${voice.language} · ${voice.id}"
                        },
                        checked = voice.id == selected,
                        onSelect = {
                            selected = voice.id
                            onSelectVoice(voice.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceRow(
    title: String,
    summary: String?,
    checked: Boolean,
    onSelect: () -> Unit,
) {
    val colors = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DesignTokens.viewHeightXl)
            .clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppRadioButton(selected = checked, onClick = onSelect)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(top = 6.dp, bottom = 6.dp, end = 16.dp),
        ) {
            Text(
                text = title,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
