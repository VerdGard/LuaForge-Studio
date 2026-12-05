package com.luaforge.studio.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.luaforge.studio.build.BuildType
import com.luaforge.studio.build.PackageMode
import com.luaforge.studio.ui.components.CapsuleSegmentedWithDescription
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.luaforge.studio.R

@Composable
fun InstallApkDialog(
    showInstallDialog: Boolean,
    apkFilePath: String?,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (showInstallDialog) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.code_editor_build_success)) },
            text = {
                Column {
                    Text(stringResource(R.string.code_editor_apk_built), style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = apkFilePath ?: stringResource(R.string.editor_unknown_path),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.code_editor_install_prompt),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onInstall) {
                    Text(stringResource(R.string.code_editor_install), color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/**
 * 构建类型选择对话框。
 *
 * "未加密版"决定是否加密 Lua 源码,"Debug / Release 版"决定打包内的
 * `debugmode`(运行时调试模式的来源)。二者相互独立,因此这里一次性选择。
 *
 * 1.7.1 起「构建方式」(普通加密 / 封装进 dex / 封装进 so)不在本弹窗选择,
 * 而是作为长期偏好移到设置页「构建」卡片里 —— 它决定的是这个项目**持续**
 * 以什么形态发布,不该每次构建都重选一遍。
 */
@Composable
fun BuildTypeDialog(
    showBuildTypeDialog: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (BuildType) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 上次为该项目选择的构建类型;为空(首次构建)时用 [BuildType.PROJECT_DEFAULT]。
     *
     * 传入而不是在对话框内部读设置:对话框是纯展示组件,读写外部状态的职责
     * 留给调用方,也让 Preview / 测试可以不依赖 SettingsManager。
     */
    initialType: BuildType? = null
) {
    if (!showBuildTypeDialog) return

    // 每次都按 initialType 重新初始化:对话框关闭后再打开应回到"上次确认的那个",
    // 而不是停留在上一次未确认的临时选择
    var selected by remember(showBuildTypeDialog, initialType) {
        mutableStateOf(initialType ?: BuildType.PROJECT_DEFAULT)
    }

    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.code_editor_build_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.code_editor_build_type),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 三选一用胶囊分段:比三张单选卡片紧凑,一眼看全所有选项,
                // 也不用滚动。说明文字只显示当前选中项,避免三行说明堆在一起。
                CapsuleSegmentedWithDescription(
                    labels = BuildType.selectable.map { buildTypeLabel(it) },
                    descriptions = BuildType.selectable.map { buildTypeDescription(it) },
                    selectedIndex = BuildType.selectable.indexOf(selected),
                    onSelect = { idx -> selected = BuildType.selectable[idx] }
                )

                Text(
                    text = stringResource(R.string.code_editor_package_mode_hint_in_settings),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(stringResource(R.string.code_editor_build_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/** 打包方式标题(设置页与构建弹窗共用)。 */
@Composable
fun packageModeLabel(mode: PackageMode): String = when (mode) {
    PackageMode.PLAIN_ENC -> stringResource(R.string.code_editor_package_mode_enc)
    PackageMode.DEX -> stringResource(R.string.code_editor_package_mode_dex)
    PackageMode.SO -> stringResource(R.string.code_editor_package_mode_so)
}

/** 打包方式说明(设置页与构建弹窗共用)。 */
@Composable
fun packageModeDescription(mode: PackageMode): String = when (mode) {
    PackageMode.PLAIN_ENC -> stringResource(R.string.code_editor_package_mode_enc_desc)
    PackageMode.DEX -> stringResource(R.string.code_editor_package_mode_dex_desc)
    PackageMode.SO -> stringResource(R.string.code_editor_package_mode_so_desc)
}

/**
 * 构建类型标签(胶囊分段里的一格)。
 *
 * 必须是**短标签**:胶囊每格宽度固定,像「按项目属性中的加密与调试设置构建」
 * 这种完整说明放进去会被省略号截断。说明文字单独用 [buildTypeDescription] 展示。
 */
@Composable
fun buildTypeLabel(type: BuildType): String = when (type) {
    BuildType.DEBUG -> stringResource(R.string.code_editor_build_type_debug)
    BuildType.RELEASE -> stringResource(R.string.code_editor_build_type_release)
    BuildType.PROJECT_DEFAULT -> stringResource(R.string.code_editor_build_type_follow)
}

/** 构建类型说明(当前选中项的详细解释)。 */
@Composable
fun buildTypeDescription(type: BuildType): String = when (type) {
    BuildType.DEBUG -> stringResource(R.string.code_editor_build_type_debug_desc)
    BuildType.RELEASE -> stringResource(R.string.code_editor_build_type_release_desc)
    BuildType.PROJECT_DEFAULT -> stringResource(R.string.code_editor_build_type_default_desc)
}

