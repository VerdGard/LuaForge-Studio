package com.luaforge.studio.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 胶囊分段选择器(segmented capsule)。
 *
 * ## 视觉
 *
 * 一个整体胶囊底座,选中项由一块"滑动的白色圆角块"标示,并以 280ms 的缓动
 * 平移过去;文字颜色随滑块位置做插值(选中态 `onPrimaryContainer` ↔ 未选中态
 * `onSurfaceVariant`),因此切换时不会出现"字先变色、块后跟上"的割裂感。
 *
 * 交互与外观参考了项目里既有的纯色滑块式切换控件,但这里:
 *
 * 1. 用 `animateDpAsState` 做位移,**不手写 16ms 定时器** —— 平滑度交给系统插值器,
 *    不会在低端机上因掉帧而追不上进度;
 * 2. 颜色全部取自 `MaterialTheme`,自动适配浅色/深色主题;
 * 3. 段数由 `items.size` 决定,不固定为 2,便于三档架构 / 三种构建方式复用。
 *
 * ## 为什么不用 Material3 的 `SegmentedButton`
 *
 * 本项目锁定的是 `material3 1.4.0-alpha14`,`SegmentedButton` 在该版本里仍是
 * `@ExperimentalMaterial3Api`,且外观无法做出"滑块 + 文字渐变"的效果。
 * 这里用基础原语自绘,行为可控、不引入实验 API。
 *
 * @param items        分段文本
 * @param selectedIndex 当前选中下标(越界时按 0 处理)
 * @param onSelect     点击某段的回调,参数为其下标
 */
@Composable
fun CapsuleSegmented(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /**
     * 控件高度。默认 44dp(设置页的常规行高);浮在编辑区上方这类场景可用 32dp,
     * 以免遮住代码。
     */
    height: Dp = 44.dp,
    /** 文字样式,小尺寸控件可传 labelMedium。 */
    textStyle: TextStyle = MaterialTheme.typography.labelLarge
) {
    if (items.isEmpty()) return

    val index = selectedIndex.coerceIn(0, items.lastIndex)

    // 底座与滑块配色:都从主题取,深色模式下自动反转
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val thumbColor = MaterialTheme.colorScheme.primaryContainer
    val selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer
    val normalTextColor = MaterialTheme.colorScheme.onSurfaceVariant

    val shape = RoundedCornerShape(percent = 50)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(color = trackColor, shape = shape)
            .padding(4.dp)
    ) {
        // 每段的宽度(用等分,避免文本长短不同导致滑块与文字错位)
        val segmentWidth = maxWidth / items.size
        val targetOffset = segmentWidth * index

        val offset by animateDpAsState(
            targetValue = targetOffset,
            animationSpec = tween(durationMillis = 280),
            label = "capsule_offset"
        )

        // 滑块:位于文字下层,先画
        Box(
            modifier = Modifier
                .offset(x = offset)
                .width(segmentWidth)
                .fillMaxHeight()
                .background(
                    color = if (enabled) thumbColor else thumbColor.copy(alpha = 0.4f),
                    shape = shape
                )
        )

        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { i, label ->
                val isSelected = i == index
                val textColor by animateColorAsState(
                    targetValue = when {
                        !enabled -> normalTextColor.copy(alpha = 0.5f)
                        isSelected -> selectedTextColor
                        else -> normalTextColor
                    },
                    animationSpec = tween(durationMillis = 280),
                    label = "capsule_text_color"
                )

                Box(
                    modifier = Modifier
                        .width(segmentWidth)
                        .fillMaxHeight()
                        .clickable(enabled = enabled) { onSelect(i) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = textColor,
                        style = textStyle,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * 带副标题的胶囊选择器。
 *
 * 用于「构建方式」这类需要一句解释才能说清后果的选项:上排是胶囊分段,
 * 下方显示**当前选中项**的说明文字 —— 只为选中的那一项占位,不会把三行
 * 说明同时堆在界面上。
 *
 * @param labels        分段标题
 * @param descriptions  与 [labels] 等长的说明;某段可传空串表示不需要说明
 */
@Composable
fun CapsuleSegmentedWithDescription(
    labels: List<String>,
    descriptions: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val index = if (labels.isEmpty()) 0 else selectedIndex.coerceIn(0, labels.lastIndex)
    val desc = descriptions.getOrNull(index).orEmpty()

    Column(modifier = modifier.fillMaxWidth()) {
        CapsuleSegmented(
            items = labels,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            enabled = enabled
        )
        if (desc.isNotEmpty()) {
            Text(
                text = desc,
                modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
