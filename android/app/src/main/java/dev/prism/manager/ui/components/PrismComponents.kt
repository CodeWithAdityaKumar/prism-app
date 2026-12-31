package dev.prism.manager.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prism.manager.ui.theme.LocalPrismPalette
import dev.prism.manager.ui.theme.PrismSpectrum

/**
 * Custom faceted Prism logo mark drawn in Canvas with subtle refractive spectrum glow.
 */
@Composable
fun PrismLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 26.dp,
) {
    val p = LocalPrismPalette.current
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val top = Offset(w * 0.50f, h * 0.10f)
        val left = Offset(w * 0.10f, h * 0.86f)
        val right = Offset(w * 0.90f, h * 0.86f)

        drawLine(
            color = PrismSpectrum.Violet.copy(alpha = 0.72f),
            start = Offset(w * 0.62f, h * 0.44f),
            end = Offset(w * 0.96f, h * 0.36f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = PrismSpectrum.Cyan.copy(alpha = 0.78f),
            start = Offset(w * 0.68f, h * 0.55f),
            end = Offset(w * 0.98f, h * 0.55f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = PrismSpectrum.Amber.copy(alpha = 0.72f),
            start = Offset(w * 0.74f, h * 0.66f),
            end = Offset(w * 0.96f, h * 0.74f),
            strokeWidth = w * 0.06f,
            cap = StrokeCap.Round,
        )

        val triangle = Path().apply {
            moveTo(top.x, top.y)
            lineTo(right.x, right.y)
            lineTo(left.x, left.y)
            close()
        }
        drawPath(
            path = triangle,
            brush = Brush.linearGradient(
                colors = listOf(
                    p.accent.copy(alpha = 0.25f),
                    PrismSpectrum.Cyan.copy(alpha = 0.15f),
                ),
                start = top,
                end = right,
            ),
        )
        drawPath(
            path = triangle,
            brush = Brush.linearGradient(
                colors = listOf(
                    PrismSpectrum.Violet,
                    PrismSpectrum.Blue,
                    PrismSpectrum.Cyan,
                ),
                start = top,
                end = right,
            ),
            style = Stroke(width = w * 0.085f, join = StrokeJoin.Round, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun PrismSpectrumHairline(
    modifier: Modifier = Modifier,
    height: Dp = 1.5.dp,
    alpha: Float = 0.45f,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        PrismSpectrum.Violet.copy(alpha = alpha),
                        PrismSpectrum.Blue.copy(alpha = alpha),
                        PrismSpectrum.Cyan.copy(alpha = alpha),
                        PrismSpectrum.Teal.copy(alpha = alpha),
                        PrismSpectrum.Amber.copy(alpha = alpha * 0.85f),
                    )
                )
            )
    )
}

/**
 * Clean soft Bento card inspired by minimalist pastel editorial UI.
 */
@Composable
fun PrismCard(
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    borderColor: Color? = null,
    cornerRadius: Dp = 24.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPrismPalette.current
    val resolvedBorder = borderColor?.let { BorderStroke(1.dp, it) }
        ?: if (p.isDark) BorderStroke(1.dp, p.borderSubtle) else null

    val cardModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Surface(
        color = containerColor ?: p.raised,
        shape = RoundedCornerShape(cornerRadius),
        border = resolvedBorder,
        modifier = cardModifier,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * Circular soft icon container used inside Bento cards and top action bars.
 */
@Composable
fun BentoIconCircle(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    tint: Color? = null,
    size: Dp = 38.dp,
    iconSize: Dp = 19.dp,
    onClick: (() -> Unit)? = null,
) {
    val p = LocalPrismPalette.current
    val bg = containerColor ?: if (p.isDark) p.overlay else Color.White
    val fg = tint ?: p.textPrimary
    val mod = if (onClick != null) {
        modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    } else {
        modifier.size(size)
    }
    Surface(
        color = bg,
        shape = CircleShape,
        modifier = mod,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(iconSize))
        }
    }
}

/**
 * Minimalist editorial header with tiny top brand/status row + large clean headline.
 */
@Composable
fun PrismScreenHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    badgeText: String? = null,
    badgeColor: Color? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val p = LocalPrismPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.canvas)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = p.raised,
                shape = CircleShape,
                modifier = Modifier.size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (icon != null) {
                        Icon(icon, null, tint = p.textPrimary, modifier = Modifier.size(18.dp))
                    } else {
                        PrismLogoMark(size = 20.dp)
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!badgeText.isNullOrBlank()) {
                PrismBadge(text = badgeText, color = badgeColor ?: p.accent)
                Spacer(Modifier.width(6.dp))
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = title,
            color = p.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 27.sp,
            letterSpacing = (-0.6).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Single-line Bento pill chip (never wraps text onto multiple lines).
 */
@Composable
fun BentoPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    leadingDotColor: Color? = null,
) {
    val p = LocalPrismPalette.current
    Surface(
        color = if (selected) p.inkPill else p.sunken,
        shape = RoundedCornerShape(999.dp),
        border = if (selected) null else BorderStroke(1.dp, p.borderSubtle),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
            } else if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) p.onInkPill else p.textSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                color = if (selected) p.onInkPill else p.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun bentoFieldColors() = LocalPrismPalette.current.let { p ->
    OutlinedTextFieldDefaults.colors(
        focusedContainerColor = p.sunken,
        unfocusedContainerColor = p.sunken,
        focusedBorderColor = p.accent.copy(alpha = 0.6f),
        unfocusedBorderColor = Color.Transparent,
        focusedTextColor = p.textPrimary,
        unfocusedTextColor = p.textPrimary,
    )
}

@Composable
fun PrismBadge(
    text: String,
    color: Color,
    icon: ImageVector? = null,
) {
    val p = LocalPrismPalette.current
    Surface(
        color = color.copy(alpha = if (p.isDark) 0.18f else 0.14f),
        shape = RoundedCornerShape(999.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, null, tint = color, modifier = Modifier.size(11.dp))
            }
            Text(
                text = text,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun PrismSectionTitle(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accentColor: Color? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val p = LocalPrismPalette.current
    val tint = accentColor ?: p.textPrimary
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            BentoIconCircle(
                icon = icon,
                tint = tint,
                size = 34.dp,
                iconSize = 17.dp,
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun PrismEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    val p = LocalPrismPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Surface(
                color = p.bentoSky,
                shape = CircleShape,
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = p.textPrimary, modifier = Modifier.size(30.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                color = p.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
            )
            actions()
        }
    }
}
