package com.hatsyrei.maidnative.ui.markdown

import android.content.ClipData
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.ui.icons.ContentCopyIcon
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownPadding
import com.mikepenz.markdown.compose.elements.MarkdownCodeBackground
import com.mikepenz.markdown.compose.elements.material.MarkdownBasicText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CopyButtonSize = 32.dp
private const val COPIED_FEEDBACK_MS = 1500L

/**
 * A code block matching the library's default look, plus a copy button in the
 * top-right corner that briefly turns into a tick once the code is on the clipboard.
 */
@Composable
internal fun CopyableCode(code: String, language: String?, style: TextStyle) {
    val shape = RoundedCornerShape(LocalMarkdownDimens.current.codeBackgroundCornerSize)
    MarkdownCodeBackground(
        color = LocalMarkdownColors.current.codeBackground,
        shape = shape,
        language = language,
        code = code,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Box {
            MarkdownBasicText(
                text = AnnotatedString(code),
                style = style,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(LocalMarkdownPadding.current.codeBlock)
                    // Lets the end of a long line scroll out from under the button.
                    .padding(end = CopyButtonSize),
            )
            CopyCodeButton(
                code = code,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun CopyCodeButton(code: String, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val latestCode by rememberUpdatedState(code)
    // Bumped per copy so a repeat tap restarts the feedback timer.
    var copies by remember { mutableIntStateOf(0) }
    var showTick by remember { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        showTick = true
        delay(COPIED_FEEDBACK_MS)
        showTick = false
    }
    val tint = LocalMarkdownColors.current.text.copy(alpha = 0.7f)
    val label = stringResource(if (showTick) R.string.code_copied else R.string.code_copy)

    IconButton(
        onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", latestCode)))
                copies++
            }
        },
        modifier = modifier.size(CopyButtonSize),
    ) {
        AnimatedContent(
            targetState = showTick,
            transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.6f)) togetherWith fadeOut() },
            label = "copyCodeIcon",
        ) { tick ->
            Icon(
                imageVector = if (tick) Icons.Filled.Check else ContentCopyIcon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
