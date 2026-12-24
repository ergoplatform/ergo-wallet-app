package org.ergoplatform.compose.settings

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.ButtonDefaults.buttonColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.ergoplatform.mosaik.MosaikStyleConfig

val defaultPadding = 16.dp
val defaultMaxWidth = 600.dp
val bigIconSize = 58.dp
val mediumIconSize = 36.dp
val smallIconSize = 24.dp
val minIconSize = 18.dp

@Composable
fun primaryButtonColors() = buttonColors(
    MosaikStyleConfig.primaryLabelColor,
    MosaikStyleConfig.primaryButtonTextColor
)

@Composable
fun secondaryButtonColors() = buttonColors(
    MosaikStyleConfig.secondaryButtonColor,
    MosaikStyleConfig.secondaryButtonTextColor
)

@Composable
fun appTextFieldColors() = TextFieldDefaults.outlinedTextFieldColors(
    focusedBorderColor = MaterialTheme.colors.onSurface,
    focusedLabelColor = MaterialTheme.colors.onSurface,
    errorLabelColor = MaterialTheme.colors.error,
    errorBorderColor = MaterialTheme.colors.error,
    errorTrailingIconColor = MaterialTheme.colors.error,
    errorCursorColor = MaterialTheme.colors.error,
    errorLeadingIconColor = MaterialTheme.colors.error,
)

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = primaryButtonColors(),
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick,
        modifier,
        enabled,
        shape = RoundedCornerShape(MosaikStyleConfig.buttonShapeRadius),
        contentPadding = MosaikStyleConfig.buttonPadding,
        colors = colors,
    ) {
        content()
    }
}

@Composable
fun AppCard(modifier: Modifier, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(MosaikStyleConfig.cardShapeRadius),
        modifier = modifier,
        backgroundColor = MaterialTheme.colors.surface,
        elevation = 0.dp,
    ) {
        content()
    }
}

@Composable
fun BoxScope.AppProgressIndicator() {
    AppProgressIndicator(Modifier.align(Alignment.Center))
}

@Composable
fun AppProgressIndicator(modifier: Modifier = Modifier, size: Dp = smallIconSize * 2f) {
    CircularProgressIndicator(
        modifier.size(size),
        color = MosaikStyleConfig.primaryLabelColor,
    )
}