package com.luaforge.studio.ui.mcp

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.luaforge.studio.R
import com.luaforge.studio.mcp.McpManager
import com.luaforge.studio.ui.settings.SettingsCardGroup
import com.luaforge.studio.ui.settings.SettingsData
import com.luaforge.studio.ui.settings.SettingsListItem
import com.luaforge.studio.ui.settings.SettingsManager
import com.luaforge.studio.utils.BatteryOptimization
import com.luaforge.studio.utils.NonBlockingToastState

/**
 * MCP 服务管理页(侧边栏「MCP」)。
 *
 * ## 与设置页的一致性
 *
 * 本页刻意**不带自己的 Scaffold / TopAppBar**:标题栏由 `MainActivity` 统一提供
 * (`MainScreen` 的 `LargeTopAppBar` 根据不同 `MainContentType` 显示标题),
 * 与「设置」「关于」两页完全同一套外壳。早期版本这里叠了一层 Scaffold,
 * 表现是顶部出现两条标题栏、且返回按钮与系统返回行为不一致。
 *
 * 根布局同样与设置页对齐:`Box` + `LazyColumn`,
 * `contentPadding` 16dp、卡片间距 16dp。
 *
 * ## 内容
 *
 * 与原先挤在「设置 → MCP 服务」里的那张卡片完全等价(同一批
 * `SettingsCardGroup` / `SettingsListItem` 组件)。卡片传 `collapsible = false`:
 * 独立成页后内容本身就是全部信息,折叠控件只会多一次点击与一个假箭头。
 */
@Composable
fun McpScreen(
    onBack: () -> Unit,
    currentSettings: SettingsData,
    onSettingsChanged: (SettingsData) -> Unit,
    toast: NonBlockingToastState
) {
    val context = LocalContext.current
    val currentSettingsState = SettingsManager.currentSettings

    var mcpPortText by remember { mutableStateOf(currentSettingsState.mcpPort.toString()) }
    var mcpTokenText by remember { mutableStateOf(currentSettingsState.mcpToken) }

    fun saveSettings(newSettings: SettingsData) {
        SettingsManager.updateSettings(newSettings)
        SettingsManager.saveSettings(context)
        onSettingsChanged(newSettings)
    }

    // 通知权限(Android 13+ 运行时权限):常驻通知显示的前提
    fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    var notificationPermissionGranted by remember { mutableStateOf(hasNotificationPermission()) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionGranted = granted
        if (!granted) {
            toast.showToast(context.getString(R.string.settings_mcp_notification_permission_toast))
        } else if (currentSettingsState.mcpForegroundKeepAlive &&
            currentSettingsState.mcpPersistentNotification
        ) {
            // 授权后立即刷新保活通知,无需等待下次设置变更
            McpManager.refreshKeepAliveNotification(context, true, null)
        }
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationPermissionGranted = true
        }
    }

    // 卡片按功能分区:总开关/端口/令牌(服务)、保活与通知、状态与地址。
    // 拆成多张卡而不是一张长卡的理由:
    //  1. 一眼能看出"这一屏有哪些方面可配",不必滚动着一张巨卡找某一行;
    //  2. 关闭态下整组控件会调暗,单卡过大时"暗色一屏"更压抑;
    //  3. 每张卡都能独立折叠,找某一项时不用从头翻。
    //
    // 关于滚动:调暗 + 禁点只作用在**控件容器**上,不能作用到 LazyColumn ——
    // 否则关闭状态就滑不动了。用户明确要求关闭时仍可上下滑动查看。
    // 服务状态的唯一读取点。
    //
    // 原来是在「运行状态」那张卡的 item 内部 `val mcpStatus = McpManager.status`,
    // 客户端配置卡也要用同一份状态,再读一次会出现"两张卡显示不同端口"的
    // 竞态(两次读之间服务可能重启)。提到外面只读一次。
    val mcpStatus = McpManager.status
    val mcpStatusForConfig = remember(mcpStatus) { buildClientConfigJson(mcpStatus) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)
        ) {
            // ========== 卡片一:服务开关 ==========
            // 总开关放在调暗容器之外 —— 它是关闭态下唯一可操作的控件,
            // 必须保持原色、可点。
            item {
                SettingsCardGroup(
                    title = stringResource(R.string.settings_mcp_service),
                    icon = Icons.Filled.Hub,
                    collapsible = false
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SettingsListItem(
                            title = stringResource(R.string.settings_mcp_enable),
                            subtitle = stringResource(R.string.settings_mcp_enable_desc),
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.Hub,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingContent = {
                                Switch(
                                    checked = currentSettingsState.mcpEnabled,
                                    onCheckedChange = { enabled ->
                                        saveSettings(
                                            currentSettingsState.copy(mcpEnabled = enabled)
                                        )
                                    }
                                )
                            },
                            onClick = {
                                saveSettings(
                                    currentSettingsState.copy(mcpEnabled = !currentSettingsState.mcpEnabled)
                                )
                            }
                        )
                    }
                }
            }

            // ========== 卡片二:连接参数(端口 / 令牌) ==========
            item {
                McpDisabledBlock(enabled = currentSettingsState.mcpEnabled) {
                    SettingsCardGroup(
                        title = stringResource(R.string.settings_mcp_connection),
                        icon = Icons.Filled.Settings,
                        collapsible = false
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedTextField(
                                value = mcpPortText,
                                onValueChange = { input ->
                                    mcpPortText = input.filter { it.isDigit() }.take(5)
                                    val parsed = mcpPortText.toIntOrNull()
                                    if (parsed != null && parsed in 1024..65535) {
                                        saveSettings(
                                            currentSettingsState.copy(mcpPort = parsed)
                                        )
                                    }
                                },
                                label = { Text(stringResource(R.string.settings_mcp_port)) },
                                supportingText = { Text(stringResource(R.string.settings_mcp_port_desc)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )

                            SettingsListItem(
                                title = stringResource(R.string.settings_mcp_require_token),
                                subtitle = stringResource(R.string.settings_mcp_require_token_desc),
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = currentSettingsState.mcpRequireToken,
                                        onCheckedChange = { require ->
                                            var newToken = currentSettingsState.mcpToken
                                            if (require && newToken.isBlank()) {
                                                newToken = SettingsManager.generateMcpToken()
                                                mcpTokenText = newToken
                                            }
                                            saveSettings(
                                                currentSettingsState.copy(
                                                    mcpRequireToken = require,
                                                    mcpToken = newToken
                                                )
                                            )
                                        }
                                    )
                                },
                                onClick = {
                                    var newToken = currentSettingsState.mcpToken
                                    val require = !currentSettingsState.mcpRequireToken
                                    if (require && newToken.isBlank()) {
                                        newToken = SettingsManager.generateMcpToken()
                                        mcpTokenText = newToken
                                    }
                                    saveSettings(
                                        currentSettingsState.copy(
                                            mcpRequireToken = require,
                                            mcpToken = newToken
                                        )
                                    )
                                }
                            )

                            if (currentSettingsState.mcpRequireToken) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = mcpTokenText,
                                        onValueChange = { input ->
                                            mcpTokenText = input
                                            saveSettings(
                                                currentSettingsState.copy(mcpToken = input)
                                            )
                                        },
                                        label = { Text(stringResource(R.string.settings_mcp_token)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val newToken = SettingsManager.generateMcpToken()
                                            mcpTokenText = newToken
                                            saveSettings(
                                                currentSettingsState.copy(mcpToken = newToken)
                                            )
                                        }
                                    ) {
                                        Icon(
                                            Icons.Filled.RestartAlt,
                                            contentDescription = stringResource(R.string.settings_mcp_generate_token)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            copyToClipboard(
                                                context,
                                                "MCP Token",
                                                currentSettingsState.mcpToken
                                            )
                                            toast.showToast(
                                                context.getString(R.string.settings_mcp_token_copied)
                                            )
                                        }
                                    ) {
                                        Icon(
                                            Icons.Filled.ContentCopy,
                                            contentDescription = stringResource(R.string.settings_mcp_copy_token)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ========== 卡片三:后台保活(前台服务 / 通知 / 电池) ==========
            item {
                McpDisabledBlock(enabled = currentSettingsState.mcpEnabled) {
                    SettingsCardGroup(
                        title = stringResource(R.string.settings_mcp_keepalive),
                        icon = Icons.Filled.Security,
                        collapsible = false
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // 前台保活:以前台服务常驻,降低退后台被回收的概率
                            SettingsListItem(
                                title = stringResource(R.string.settings_mcp_foreground_keepalive),
                                subtitle = stringResource(R.string.settings_mcp_foreground_keepalive_desc),
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Security,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = currentSettingsState.mcpForegroundKeepAlive,
                                        onCheckedChange = { enabled ->
                                            saveSettings(
                                                currentSettingsState.copy(mcpForegroundKeepAlive = enabled)
                                            )
                                            if (enabled) requestNotificationPermission()
                                        }
                                    )
                                },
                                onClick = {
                                    val enabled = !currentSettingsState.mcpForegroundKeepAlive
                                    saveSettings(
                                        currentSettingsState.copy(
                                            mcpForegroundKeepAlive = enabled
                                        )
                                    )
                                    if (enabled) requestNotificationPermission()
                                }
                            )

                            // 通知权限(Android 13+ 运行时权限;未授予时保活通知不显示)
                            SettingsListItem(
                                title = stringResource(R.string.settings_mcp_notification_permission),
                                subtitle = stringResource(
                                    if (notificationPermissionGranted)
                                        R.string.settings_mcp_notification_permission_granted
                                    else
                                        R.string.settings_mcp_notification_permission_denied
                                ),
                                leadingIcon = {
                                    Icon(
                                        if (notificationPermissionGranted) Icons.Filled.CheckCircle
                                        else Icons.Filled.Info,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                onClick = { requestNotificationPermission() }
                            )
                        }
                    }
                }
            }

            // ========== 卡片四:常驻通知 ==========
            // 只在保活开启时有意义 —— 保活没开时这张卡没有可配项,直接不渲染,
            // 避免出现一张只有解释文字的空卡。
            if (currentSettingsState.mcpForegroundKeepAlive) {
                item {
                    McpDisabledBlock(enabled = currentSettingsState.mcpEnabled) {
                        SettingsCardGroup(
                            title = stringResource(R.string.settings_mcp_notification_card),
                            icon = Icons.Filled.Info,
                            collapsible = false
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                SettingsListItem(
                                    title = stringResource(R.string.settings_mcp_persistent_notification),
                                    subtitle = stringResource(R.string.settings_mcp_persistent_notification_desc),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = currentSettingsState.mcpPersistentNotification,
                                            onCheckedChange = { enabled ->
                                                saveSettings(
                                                    currentSettingsState.copy(mcpPersistentNotification = enabled)
                                                )
                                                if (enabled) requestNotificationPermission()
                                            }
                                        )
                                    },
                                    onClick = {
                                        val enabled = !currentSettingsState.mcpPersistentNotification
                                        saveSettings(
                                            currentSettingsState.copy(
                                                mcpPersistentNotification = enabled
                                            )
                                        )
                                        if (enabled) requestNotificationPermission()
                                    }
                                )

                                // 电池优化豁免:进一步保障后台存活
                                SettingsListItem(
                                    title = stringResource(R.string.settings_mcp_battery_exempt),
                                    subtitle = stringResource(R.string.settings_mcp_battery_exempt_desc),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Security,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    trailingContent = {
                                        val exempt = BatteryOptimization
                                            .isIgnoringBatteryOptimizations(context)
                                        Icon(
                                            if (exempt) Icons.Filled.CheckCircle else Icons.Filled.Security,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    onClick = {
                                        val ran = BatteryOptimization.requestExemption(context)
                                        if (!ran) {
                                            toast.showToast(
                                                context.getString(R.string.settings_mcp_battery_exempt_unavailable)
                                            )
                                        } else {
                                            saveSettings(
                                                currentSettingsState.copy(mcpBatteryExempt = true)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // ========== 卡片五:运行状态与地址 ==========
            // 状态属于"只读信息",关闭态下调暗但不清空 —— 用户仍能看到上次监听
            // 的端口与地址,便于排查"为什么客户端连不上"。
            item {
                McpDisabledBlock(enabled = currentSettingsState.mcpEnabled) {
                    SettingsCardGroup(
                        title = stringResource(R.string.settings_mcp_status_card),
                        icon = Icons.Filled.Info,
                        collapsible = false
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (mcpStatus.running) {
                                    stringResource(R.string.settings_mcp_status_running, mcpStatus.port)
                                } else {
                                    stringResource(R.string.settings_mcp_status_stopped)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (mcpStatus.running) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (mcpStatus.running && mcpStatus.addresses.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.settings_mcp_endpoints),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    mcpStatus.addresses.forEach { address ->
                                        EndpointRow(
                                            address = address,
                                            onCopy = {
                                                copyToClipboard(context, "MCP Endpoint", address)
                                                toast.showToast(
                                                    context.getString(
                                                        R.string.settings_mcp_address_copied
                                                    )
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            if (!mcpStatus.error.isNullOrBlank()) {
                                Text(
                                    text = mcpStatus.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            Text(
                                text = stringResource(R.string.settings_mcp_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // ========== 卡片六:客户端配置(可直接复制的 JSON) ==========
            // 用户配 MCP 客户端时要的是一段能整段粘进配置文件的 JSON,
            // 逐个手动拼地址+端口+令牌很容易抄错(尤其是 32 位令牌)。
            // 这里按当前服务状态生成,并给一个右上角的复制按钮。
            //
            // **只显示本机回环地址**:这段配置是给"跑在同一台设备上的客户端"
            // 用的。写局域网 IP 的话,客户端换了网络环境就连不上,
            // 而回环地址永远有效。局域网地址仍在上一张卡里单独列着。
            if (mcpStatusForConfig != null) {
                item {
                    McpDisabledBlock(enabled = currentSettingsState.mcpEnabled) {
                        SettingsCardGroup(
                            title = stringResource(R.string.settings_mcp_client_config),
                            icon = Icons.Filled.Code,
                            collapsible = false
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                McpClientConfigBlock(
                                    configText = mcpStatusForConfig,
                                    enabled = currentSettingsState.mcpEnabled,
                                    onCopy = {
                                        copyToClipboard(
                                            context,
                                            "MCP Config",
                                            mcpStatusForConfig
                                        )
                                        toast.showToast(
                                            context.getString(R.string.settings_mcp_config_copied)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 把 MCP 服务当前状态渲染成一段可直接粘贴的客户端配置 JSON。
 *
 * 形状与主流 MCP 客户端的 `mcpServers` 配置一致:
 *
 * ```json
 * {
 *   "mcpServers": {
 *     "luaforge-studio": {
 *       "type": "streamable-http",
 *       "url": "http://127.0.0.1:9123/mcp",
 *       "headers": { "Authorization": "Bearer <token>" }
 *     }
 *   }
 * }
 * ```
 *
 * ## 几个刻意的选择
 *
 * - **只用回环地址**:见调用处的注释。局域网地址对"同一台设备上的客户端"
 *   是错的(换网络就失效),而回环始终有效。
 * - **未启用令牌时省略 `headers`**:带一个空的 `Bearer ` 反而会让部分客户端
 *   判定鉴权失败。
 * - **手写 JSON 而不是引 org.json**:这几行结构固定,手写更好读、也不会
 *   因序列化器的键顺序变化导致复制出来的文本每次都不同。
 *
 * @return 未运行时返回 null(调用方据此不渲染该卡片)
 */
private fun buildClientConfigJson(status: com.luaforge.studio.mcp.McpStatus): String? {
    if (!status.running) return null
    val port = status.port
    val loopbackUrl = "http://127.0.0.1:$port/mcp"

    return buildString {
        appendLine("{")
        appendLine("  \"mcpServers\": {")
        appendLine("    \"luaforge-studio\": {")
        appendLine("      \"type\": \"streamable-http\",")
        if (status.token.isBlank()) {
            appendLine("      \"url\": \"$loopbackUrl\"")
        } else {
            appendLine("      \"url\": \"$loopbackUrl\",")
            appendLine("      \"headers\": { \"Authorization\": \"Bearer ${status.token}\" }")
        }
        appendLine("    }")
        appendLine("  }")
        append("}")
    }
}

/**
 * 配置 JSON 的展示框:等宽字体 + 横向滚动 + **右上角**复制按钮。
 *
 * ## 为什么不用普通 Text 直接展示
 *
 * 令牌有 32 位,拼上 URL 后单行很容易超出屏宽。直接 `Text` 会折行,
 * 折行后的 JSON 复制出去仍是合法的(换行不影响解析),但**看起来**像被截断,
 * 用户会怀疑复制漏了内容。所以给横向滚动,保持 JSON 的原始缩进形状。
 *
 * ## 为什么复制按钮悬浮在右上角而不是放底部一行
 *
 * 这块区域的唯一操作就是"复制",放在内容右上角与用户视线起点一致 ——
 * 大段 JSON 会把底部按钮推到屏幕外。
 */
@Composable
private fun McpClientConfigBlock(
    configText: String,
    enabled: Boolean,
    onCopy: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 横向滚动:JSON 的缩进与长 URL 都不折行,复制出去与屏上一致
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 右侧留出复制按钮的宽度,避免文字被按钮压住
                    .padding(start = 12.dp, top = 34.dp, end = 12.dp, bottom = 12.dp)
                    .horizontalScroll(rememberScrollState())
            ) {
                Text(
                    text = configText,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // 右上角复制按钮
            IconButton(
                onClick = onCopy,
                enabled = enabled,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 2.dp)
                    .size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.settings_mcp_client_config),
                    tint = if (enabled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * MCP 未启用时把内容**调暗并禁止交互**,启用时原样呈现。
 *
 * ## 为什么不是"隐藏"
 *
 * 整块内容直接消失会让开关切换时页面高度剧变(列表跳到顶部),也看不出
 * 服务开启后有哪些能力可配。调暗 + 禁点既表达了"当前不可用",又保留可发现性。
 *
 * ## 为什么不是逐个换色
 *
 * `graphicsLayer(alpha)` 一次性覆盖所有子控件(含 Switch、TextField、Divider),
 * 不必维护第二套配色,也不会漏掉某个自定义控件。
 *
 * ## 为什么只包内容、不包 LazyColumn
 *
 * 禁点用一层透明遮罩 + `detectTapGestures`:它只认点击,不消费滑动,
 * 因此遮罩之下的 `LazyColumn` 仍能正常上下滚动。
 * (早先用 `awaitPointerEvent().consume()` 吞全部事件,把滚动一起吞掉了。)
 */
@Composable
private fun McpDisabledBlock(
    enabled: Boolean,
    content: @Composable () -> Unit
) {
    // 变量名避开 graphicsLayer 的 alpha 属性,否则 lambda 里 `alpha` 会解析到
    // receiver 的属性上,造成 0 幅度的自引用赋值
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.38f,
        animationSpec = tween(durationMillis = 180),
        label = "mcp_content_alpha"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha }
        ) {
            content()
        }

        // 关闭态盖一层"只挡点击、不挡滑动"的遮罩。
        //
        // 为什么不用 pointerInput 消费事件:那样会把竖向拖动一起吃掉,
        // LazyColumn 收不到拖拽,整页就滑不动了(用户反馈的正是这个)。
        // 遮罩只监听"点击手势"(detectTapGestures),滑动事件完全不碰,
        // 由下层 LazyColumn 正常接管。
        if (!enabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        detectTapGestures { /* 吞掉点击,不影响滚动 */ }
                    }
            )
        }
    }
}

/**
 * MCP 服务地址行:等宽字体展示地址,尾部提供一键复制按钮。
 *
 * 回环地址(127.0.0.1 / ::1)与局域网地址用不同标签区分 —— 前者只能在本机
 * 访问(MCP 客户端跑同一台设备时用它),后者给同一网络下的其他设备用。
 * 不分清楚的话用户常拿局域网地址去配本机客户端,结果连不上。
 */
@Composable
fun EndpointRow(
    address: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val isLoopback = address.contains("127.0.0.1") || address.contains("[::1]")
            Text(
                text = address,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp)
            )
            Text(
                text = stringResource(
                    if (isLoopback) R.string.settings_mcp_endpoint_local
                    else R.string.settings_mcp_endpoint_lan
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (isLoopback) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.settings_mcp_copy_address),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** 复制到剪贴板;失败静默(与设置页同一行为)。 */
private fun copyToClipboard(context: Context, label: String, text: String) {
    try {
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    } catch (_: Exception) {
        // 剪贴板不可用时不阻塞界面
    }
}
