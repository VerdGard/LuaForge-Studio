package com.luaforge.studio.ui.about

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.core.net.toUri
import com.luaforge.studio.BuildConfig
import com.luaforge.studio.R
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.luaforge.studio.utils.ClipboardUtil
import com.luaforge.studio.utils.AppInfoUtil
import com.luaforge.studio.utils.JsonUtil
import com.luaforge.studio.utils.LogCatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一位开发者(「关于」页独立卡片里的每一行)。
 *
 * 字段刻意只保留列表要展示的三件事,且都是**外显的**:
 *
 * @param name      GitHub 用户名(第一行)
 * @param repoUrl   项目地址(第二行,点击用浏览器打开)
 * @param avatarUrl 头像地址。GitHub 头像约定 `https://github.com/<user>.png`,
 *                  加 `?size=` 直接取指定边长的方形图,省一次重定向。
 *                  用远程 URL 而不是打包 PNG:换头像不必改代码重发版。
 */
data class Developer(
    val name: String,
    val repoUrl: String,
    val avatarUrl: String,
    /** 角色说明(仅用于无障碍描述,界面上不占行)。 */
    val role: String = ""
)

data class LibraryLicense(
    val name: String,
    val artifactVersion: String? = null,
    val developers: List<LibraryDeveloper>,
    val licenses: List<LicenseInfo>,
    val website: String?
)

data class LibraryDeveloper(
    val name: String,
    val organization: String? = null
)

data class LicenseInfo(
    val name: String,
    val licenseContent: String? = null,
    val url: String? = null
)

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current

    val packageInfo = AppInfoUtil.getPackageInfo()
    val appVersionName = packageInfo?.versionName ?: "1.0.0"
    val copyrightYear = BuildConfig.COPYRIGHT_YEAR

    val buildTime = remember {
        derivedStateOf {
            try {
                val timeMillis = BuildConfig.BUILD_TIME.toLongOrNull() ?: System.currentTimeMillis()
                val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                sdf.format(Date(timeMillis))
            } catch (e: Exception) {
                LogCatcher.e("AboutScreen", "获取构建时间失败", e)
                context.getString(R.string.unknown)
            }
        }
    }

    val prefs = remember {
        context.getSharedPreferences("luaforge_settings", Context.MODE_PRIVATE)
    }

    var showAuthorNote by remember {
        mutableStateOf(prefs.getBoolean("show_author_note", true))
    }

    // 加载licenses.json
    var libraryLicenses by remember { mutableStateOf<List<LibraryLicense>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedLicense by remember { mutableStateOf<LibraryLicense?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                val jsonString = context.resources.openRawResource(R.raw.licenses)
                    .bufferedReader().use { it.readText() }

                val jsonMap = JsonUtil.parseObject(jsonString)
                val librariesArray = JsonUtil.asMapList(jsonMap["libraries"]) ?: emptyList()

                val unknown = context.getString(R.string.unknown)
                val unknownLicense = context.getString(R.string.about_unknown_license)
                val unknownLibrary = context.getString(R.string.about_unknown_library)

                val loadedLicenses = librariesArray.map { libMap ->
                    val developers = JsonUtil.asMapList(libMap["developers"])?.map { devMap ->
                        LibraryDeveloper(
                            name = devMap["name"] as? String ?: unknown,
                            organization = devMap["organization"] as? String
                        )
                    } ?: emptyList()

                    val licenses = JsonUtil.asMapList(libMap["licenses"])?.map { licenseMap ->
                        LicenseInfo(
                            name = licenseMap["name"] as? String ?: unknownLicense,
                            licenseContent = licenseMap["licenseContent"] as? String,
                            url = licenseMap["url"] as? String
                        )
                    } ?: emptyList()

                    LibraryLicense(
                        name = libMap["name"] as? String ?: unknownLibrary,
                        artifactVersion = libMap["artifactVersion"] as? String,
                        developers = developers,
                        licenses = licenses,
                        website = libMap["website"] as? String
                    )
                }

                libraryLicenses = loadedLicenses
                isLoading = false
            } catch (e: Exception) {
                LogCatcher.e("AboutScreen", "加载开源协议失败", e)
                isLoading = false
            }
        }
    }

    // 开发者:GitHub 用户名、项目地址、头像全部取自 GitHub 本身。
    // 顺序固定(先 wisyh 后 VerdGard),不随语言/主题变化。
    val developers = remember {
        listOf(
            Developer(
                name = "wisyh",
                repoUrl = "https://github.com/wisyh/LuaForge-Studio",
                avatarUrl = "https://github.com/wisyh.png?size=160",
                role = "LuaForge-Studio"
            ),
            Developer(
                name = "VerdGard",
                repoUrl = "https://github.com/VerdGard/LuaForge-Studio",
                avatarUrl = "https://github.com/VerdGard.png?size=160",
                role = "LuaForge-Studio"
            )
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 52.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            AppHeaderSection(
                appVersionName = appVersionName
            )
        }

        item {
            SectionTitle(stringResource(R.string.developers_title))

            // 每行一位开发者:圆形头像 + 两列单行文字(名字 / 项目地址)。
            // 与下面的 Licenses 列表同一套「分组 Surface + 分隔线 + 圆角首尾」结构,
            // 视觉上属于同一族,而不是悬浮在页首的一排技术栈标签。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                developers.forEachIndexed { index, dev ->
                    val shape = when {
                        developers.size == 1 -> MaterialTheme.shapes.large
                        index == 0 -> MaterialTheme.shapes.large.copy(
                            bottomEnd = CornerSize(0.dp),
                            bottomStart = CornerSize(0.dp)
                        )
                        index == developers.lastIndex -> MaterialTheme.shapes.large.copy(
                            topStart = CornerSize(0.dp),
                            topEnd = CornerSize(0.dp)
                        )
                        else -> RectangleShape
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = shape
                    ) {
                        Column {
                            DeveloperRow(developer = dev)
                            if (index < developers.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 76.dp, end = 20.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showAuthorNote,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                AuthorNoteCard(
                    buildTime = buildTime.value,
                    onClose = {
                        showAuthorNote = false
                        prefs.edit { putBoolean("show_author_note", false) }
                    }
                )
            }
        }

        item {
            SectionTitle(stringResource(R.string.licenses_title))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(strokeWidth = 3.dp)
                    }
                } else if (libraryLicenses.isEmpty()) {
                    Text(
                        text = stringResource(R.string.about_no_license_info),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    libraryLicenses.forEachIndexed { index, license ->
                        val shape = when {
                            libraryLicenses.size == 1 -> MaterialTheme.shapes.large
                            index == 0 -> MaterialTheme.shapes.large.copy(
                                bottomEnd = CornerSize(0.dp),
                                bottomStart = CornerSize(0.dp)
                            )
                            index == libraryLicenses.lastIndex -> MaterialTheme.shapes.large.copy(
                                topStart = CornerSize(0.dp),
                                topEnd = CornerSize(0.dp)
                            )
                            else -> RectangleShape
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 0.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = shape
                        ) {
                            Column {
                                LicenseListItem(
                                    license = license,
                                    onClick = { selectedLicense = license }
                                )

                                if (index < libraryLicenses.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 20.dp),
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(32.dp))
            Text(
                text = stringResource(R.string.copyright, copyrightYear),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    if (selectedLicense != null) {
        LicenseDetailDialog(license = selectedLicense!!, onDismiss = { selectedLicense = null })
    }
}

@Composable
fun LicenseListItem(license: LibraryLicense, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = license.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val author = license.developers.firstOrNull()?.name
                ?: license.developers.firstOrNull()?.organization
            val licenseName = license.licenses.firstOrNull()?.name

            val subtitle = buildString {
                if (!author.isNullOrBlank()) append(author)
                if (!author.isNullOrBlank() && !licenseName.isNullOrBlank()) append("  •  ")
                if (!licenseName.isNullOrBlank()) append(licenseName)
            }

            if (subtitle.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    fontSize = 10.sp,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!license.artifactVersion.isNullOrEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = MaterialTheme.shapes.large
                ) {
                    Text(
                        text = context.getString(R.string.about_version_prefix) + license.artifactVersion,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun LicenseDetailDialog(license: LibraryLicense, onDismiss: () -> Unit) {
    val context = LocalContext.current

    val licenseText = remember(license) {
        if (license.licenses.isNotEmpty()) {
            license.licenses.joinToString("\n\n") { licenseInfo ->
                licenseInfo.licenseContent ?: licenseInfo.url ?: context.getString(R.string.about_see_website)
            }
        } else {
            context.getString(R.string.about_no_license_info)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.85f)
                .clip(MaterialTheme.shapes.large),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    MaterialTheme.colorScheme.surface
                                )
                            )
                        )
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .offset(y = (-40).dp)
                        .padding(horizontal = 24.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(64.dp),
                        shadowElevation = 4.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = license.name.take(1).uppercase(),
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = license.name,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )

                    val version = license.artifactVersion
                    if (version != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text(
                                text = context.getString(R.string.about_version_prefix) + version,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .offset(y = (-20).dp)
                        .padding(horizontal = 24.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.license_label),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        IconButton(
                            onClick = {
                                ClipboardUtil.copy(context, licenseText)
                                LogCatcher.i("AboutScreen", "复制许可证文本: ${license.name}")
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.copy),
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                        )
                    ) {
                        val scrollState = rememberScrollState()
                        Text(
                            text = licenseText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(12.dp)
                                .verticalScroll(scrollState)
                        )
                    }
                }

                if (!license.website.isNullOrBlank()) {
                    Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                        Button(
                            onClick = {
                                try {
                                    LogCatcher.i(
                                        "AboutScreen",
                                        "访问库网站: ${license.name} - ${license.website}"
                                    )
                                    val intent =
                                        Intent(Intent.ACTION_VIEW, license.website.toUri())
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    LogCatcher.e("AboutScreen", "访问网站失败", e)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.visit_website))
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
fun AuthorNoteCard(
    buildTime: String,
    onClose: () -> Unit
) {
    Column {
        Spacer(modifier = Modifier.height(20.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f),
            shape = MaterialTheme.shapes.large
        ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(20.dp)
                        .padding(top = 2.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.author_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.build_time_label, buildTime),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { onClose() },
                    color = Color.Transparent
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AppHeaderSection(
    appVersionName: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier
                .size(160.dp)
                .clip(MaterialTheme.shapes.extraLarge)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_studio),
                    contentDescription = null,
                    modifier = Modifier.size(120.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.padding(top = 8.dp)
        ) {
            Text(
                text = appVersionName,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp)
    )
}

@Composable
fun DeveloperRow(developer: Developer) {
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { openUrl(context, developer.repoUrl) }
            .padding(vertical = 12.dp, horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 圆形头像:coil 从 GitHub 直接取,失败时退回首字母圆形底。
        SubcomposeAsyncImage(
            model = ImageRequest.Builder(context)
                .data(developer.avatarUrl)
                .crossfade(true)
                .build(),
            contentDescription = stringResource(R.string.developer_avatar_desc, developer.name),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape),
            loading = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = developer.name.take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        )

        Spacer(modifier = Modifier.width(12.dp))

        // 两列文字都强制单行:开发者名与地址都可能很长,换行会把这一行撑高,
        // 与下面 Licenses 的行高参差。
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = developer.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = developer.repoUrl,
                fontSize = 10.sp,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(16.dp)
        )
    }
}

/** 用系统浏览器打开链接;失败只记日志,不打断界面。 */
private fun openUrl(context: Context, url: String) {
    if (url.isBlank()) return
    try {
        LogCatcher.i("AboutScreen", "打开链接: $url")
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: Exception) {
        LogCatcher.e("AboutScreen", "打开链接失败: $url", e)
    }
}
