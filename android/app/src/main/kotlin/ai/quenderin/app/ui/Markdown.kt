package ai.quenderin.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.delay
import ai.quenderin.core.MarkdownLinkPolicy
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A minimal, dependency-free Markdown renderer for chat replies. Models emit Markdown (headings,
 * **bold**, lists, `code`, fenced blocks), and rendering it raw litters the bubble with `*`, `#`, and
 * backtick markers. This turns the common LLM subset into real formatting — ATX headings, bold/italic,
 * inline + fenced code, bullet/numbered lists, blockquotes, links, and rules. NOT a full CommonMark
 * engine (no tables/nested lists), but it covers assistant output and degrades gracefully (an
 * unmatched marker just renders literally). Twin of iOS `MarkdownText`.
 */
@Composable
fun MarkdownText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    baseStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    wrapCode: Boolean = false,
    codeFontSize: TextUnit = 13.sp,
    showsCodeCopyButton: Boolean = false,
) {
    val codeBg = color.copy(alpha = 0.10f)
    val linkColor = MaterialTheme.colorScheme.primary
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdHeading -> Text(
                    inline(block.text, codeBg, linkColor),
                    color = color,
                    style = headingStyle(block.level),
                    modifier = Modifier.padding(top = 4.dp),
                )
                is MdParagraph -> Text(inline(block.text, codeBg, linkColor), color = color, style = baseStyle)
                is MdCodeBlock -> CodeBlock(block.code, block.language, color, wrapCode, codeFontSize, showsCodeCopyButton)
                is MdList -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    block.items.forEachIndexed { i, item ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                if (block.ordered) "${block.start + i}. " else "•  ",
                                color = color.copy(alpha = 0.75f),
                                style = baseStyle,
                            )
                            Text(inline(item, codeBg, linkColor), color = color, style = baseStyle, modifier = Modifier.weight(1f))
                        }
                    }
                }
                is MdQuote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        inline(block.text, codeBg, linkColor),
                        color = color.copy(alpha = 0.82f),
                        style = baseStyle.copy(fontStyle = FontStyle.Italic),
                        modifier = Modifier.weight(1f),
                    )
                }
                MdRule -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun CodeBlock(
    code: String,
    language: String,
    color: Color,
    wrap: Boolean,
    fontSize: TextUnit,
    showsCopy: Boolean,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (showsCopy || language.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = language.ifEmpty { "code" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (showsCopy) {
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(code.trimEnd('\n')))
                                copied = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (copied) "Copied" else "Copy code",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
            SelectionContainer {
                Text(
                    code.trimEnd('\n'),
                    color = color,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = fontSize,
                        lineHeight = (fontSize.value * 1.45f).sp,
                    ),
                    modifier = Modifier
                        .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    else -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
}

// ── Inline parsing → AnnotatedString ────────────────────────────────────────
/** Parse inline Markdown (**bold**, *italic*, `code`, [text](url)) into a styled string. */
private fun inline(s: String, codeBg: Color, linkColor: Color): AnnotatedString {
    if (!markdownInlineFormattingAllowed(s)) return AnnotatedString(s)
    return buildAnnotatedString { appendInline(s, codeBg, linkColor) }
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInline(s: String, codeBg: Color, linkColor: Color, depth: Int = 0) {
    if (depth >= 16) { append(s); return }
    var i = 0
    fun isWordChar(c: Char) = c.isLetterOrDigit()
    while (i < s.length) {
        val c = s[i]
        when {
            // inline code: `code`
            c == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end == -1) { append(c); i++ }
                else {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                    append(s.substring(i + 1, end))
                    pop()
                    i = end + 1
                }
            }
            // bold: **text** or __text__
            (s.startsWith("**", i) || s.startsWith("__", i)) -> {
                val marker = s.substring(i, i + 2)
                val end = s.indexOf(marker, i + 2)
                if (end == -1) { append(c); i++ }
                else {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    appendInline(s.substring(i + 2, end), codeBg, linkColor, depth + 1)
                    pop()
                    i = end + 2
                }
            }
            // italic: *text* (or _text_ only when not mid-word, to spare snake_case)
            (c == '*' || (c == '_' && (i == 0 || !isWordChar(s[i - 1])))) -> {
                val end = s.indexOf(c, i + 1)
                if (end == -1 || end == i + 1) { append(c); i++ }
                else {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInline(s.substring(i + 1, end), codeBg, linkColor, depth + 1)
                    pop()
                    i = end + 1
                }
            }
            // link: [text](url)
            c == '[' -> {
                val close = s.indexOf(']', i + 1)
                if (close != -1 && close + 1 < s.length && s[close + 1] == '(') {
                    val urlEnd = s.indexOf(')', close + 2)
                    if (urlEnd != -1) {
                        val label = s.substring(i + 1, close)
                        val url = s.substring(close + 2, urlEnd)
                        if (MarkdownLinkPolicy.allows(url)) withLink(
                            LinkAnnotation.Url(
                                url,
                                styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                            ),
                        ) { appendInline(label, codeBg, linkColor, depth + 1) }
                        else append(s.substring(i, urlEnd + 1))
                        i = urlEnd + 1
                    } else { append(c); i++ }
                } else { append(c); i++ }
            }
            else -> { append(c); i++ }
        }
    }
}
