package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 逐帧画廊的通用双端点操作行：`[起点] [终点] [清除]`。
 *
 * A-B 循环、片头、片尾三组共用同一套布局与视觉，差异只有文案、强调色与是否允许清除。
 * 文案与时间格式化由调用方负责，这里只做布局，不含任何区间语义。
 */
@Composable
internal fun GalleryRangeActionRow(
    startText: String,
    startActive: Boolean,
    onSetStart: () -> Unit,
    endText: String,
    endActive: Boolean,
    onSetEnd: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    leadingLabel: String? = null,
    clearLabel: String? = null,
    onClear: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingLabel != null) {
            Text(
                text = leadingLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        GalleryRangeChip(
            label = startText,
            active = startActive,
            accent = accent,
            onClick = onSetStart,
        )
        Spacer(modifier = Modifier.width(8.dp))
        GalleryRangeChip(
            label = endText,
            active = endActive,
            accent = accent,
            onClick = onSetEnd,
        )
        if (clearLabel != null && onClear != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = clearLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.65f),
                modifier = Modifier
                    .clickable(onClick = onClear)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 单个端点胶囊：未设置时显示「设 A」这类引导文案，设置后显示时间并高亮。
 */
@Composable
private fun GalleryRangeChip(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.5.dp,
            color = if (active) accent else Color.White.copy(alpha = 0.18f),
        ),
        modifier = Modifier.height(30.dp),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = if (active) accent else Color.White,
                maxLines = 1,
            )
        }
    }
}
