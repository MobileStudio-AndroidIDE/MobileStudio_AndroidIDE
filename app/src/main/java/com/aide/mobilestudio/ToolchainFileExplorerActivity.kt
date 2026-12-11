package com.aide.mobilestudio

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.system.Os
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.aide.mobilestudio.ui.ide.IdeAction
import com.aide.mobilestudio.ui.ide.IdeChip
import com.aide.mobilestudio.ui.ide.IdeColors
import com.aide.mobilestudio.ui.ide.IdeDimens
import com.aide.mobilestudio.ui.ide.IdeDivider
import com.aide.mobilestudio.ui.ide.IdeDot
import com.aide.mobilestudio.ui.ide.IdeDrawerMenu
import com.aide.mobilestudio.ui.ide.IdeEmptyState
import com.aide.mobilestudio.ui.ide.IdeGlyphs
import com.aide.mobilestudio.ui.ide.IdeIconButton
import com.aide.mobilestudio.ui.ide.IdeKeyValueRow
import com.aide.mobilestudio.ui.ide.IdeListRow
import com.aide.mobilestudio.ui.ide.IdeMainLayout
import com.aide.mobilestudio.ui.ide.IdeMenuGroup
import com.aide.mobilestudio.ui.ide.IdeMenuItem
import com.aide.mobilestudio.ui.ide.IdeMono
import com.aide.mobilestudio.ui.ide.IdeStatusStrip
import com.aide.mobilestudio.ui.ide.LocalIdeColors
import com.aide.mobilestudio.ui.ide.LocalShapes
import com.aide.mobilestudio.ZstdInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

class ToolchainFileExplorerActivity : AppCompatActivity(), ContextMenuUtils.FileContextMenuHandler {

    // Upload picker (modern Activity Result API).
    private val uploadPickerLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != RESULT_OK || data == null) return@registerForActivityResult
            data.clipData?.let { clip ->
                var copied = 0
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let { uri ->
                        if (copyUriToCurrentDir(uri)) copied++
                    }
                }
                if (copied > 0) {
                    refreshDirectory()
                    Toast.makeText(this, "${copied}개 파일을 업로드했습니다.", Toast.LENGTH_SHORT).show()
                }
            } ?: run {
                data.data?.let { uri ->
                    if (copyUriToCurrentDir(uri)) {
                        refreshDirectory()
                        Toast.makeText(this, "파일을 업로드했습니다.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    companion object {
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_PATH = "path"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SELECTABLE = "selectable"
        private const val EXTRA_PICK_EXE = "pick_exe"
        const val RESULT_EXE_PATH = "exe_path"

        fun start(context: Context, kind: ToolchainManager.Kind) {
            context.startActivity(Intent(context, ToolchainFileExplorerActivity::class.java).apply {
                putExtra(EXTRA_KIND, kind.name)
                putExtra(EXTRA_SELECTABLE, true)
            })
        }

        fun startExePicker(activity: androidx.appcompat.app.AppCompatActivity, requestCode: Int, startDir: File) {
            activity.startActivityForResult(Intent(activity, ToolchainFileExplorerActivity::class.java).apply {
                putExtra(EXTRA_TITLE, activity.getStringIfKorean(".exe 실행 파일 선택", "Select .exe to run"))
                putExtra(EXTRA_PATH, startDir.absolutePath)
                putExtra(EXTRA_SELECTABLE, true)
                putExtra(EXTRA_PICK_EXE, true)
            }, requestCode)
        }

        fun startAt(context: Context, title: String, path: File) {
            context.startActivity(Intent(context, ToolchainFileExplorerActivity::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_PATH, path.absolutePath)
                putExtra(EXTRA_SELECTABLE, false)
            })
        }
    }

    private lateinit var toolchain: ToolchainManager
    private lateinit var kind: ToolchainManager.Kind
    private var currentDir by mutableStateOf(File("/"))
    private var titleText: String? = null
    private var selectionAllowed: Boolean = true
    private var pickExeMode: Boolean = false
    private var visibleFiles by mutableStateOf<List<File>>(emptyList())
    private var currentPath by mutableStateOf("/")
    private var statusText by mutableStateOf("")
    private var statusOk by mutableStateOf(true)
    private var isBusy by mutableStateOf(false)
    private var clipboardFile: File? = null
    private var clipboardMove: Boolean = false
    private var clipboardText by mutableStateOf<String?>(null)
    private var sortMode by mutableStateOf(0) // 0=name, 1=size, 2=modified
    private var showHidden by mutableStateOf(false)
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        toolchain = ToolchainManager(this)
        titleText = intent.getStringExtra(EXTRA_TITLE)
        selectionAllowed = intent.getBooleanExtra(EXTRA_SELECTABLE, true)
        pickExeMode = intent.getBooleanExtra(EXTRA_PICK_EXE, false)
        kind = runCatching {
            ToolchainManager.Kind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "")
        }.getOrDefault(ToolchainManager.Kind.SDK)
        currentDir = intent.getStringExtra(EXTRA_PATH)?.let { File(it) }
            ?: toolchain.activeDir(kind)
            ?: File(applicationInfo.dataDir)
        refreshDirectory()
        setContent {
            ThemeManager.ProvideTheme {
                FileExplorerScreen()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        MobileStudioCrashGuard.safe(this, "ToolchainFileExplorerActivity.onBackPressed") {
            navigateUp()
        }
    }

    @Composable
    private fun FileExplorerScreen() {
        val ide = LocalIdeColors.current

        IdeMainLayout(
            title = titleText ?: getStringIfKorean("${kind.displayName} 경로 선택", "Select ${kind.displayName} path"),
            subtitle = currentPath,
            subtitleMono = true,
            showBack = true,
            onBack = { navigateUp() },
            drawerContent = {
                val canPaste = clipboardFile != null || clipboardText != null
                IdeDrawerMenu(
                    listOf(
                        IdeMenuGroup(
                            getStringIfKorean("파일", "File"),
                            buildList {
                                if (selectionAllowed && !pickExeMode) {
                                    add(IdeMenuItem(getStringIfKorean("이 폴더 사용", "Use this folder"), onClick = { useCurrentDirectory() }))
                                }
                                add(IdeMenuItem(getStringIfKorean("새 폴더", "New folder"), onClick = { showNewFolderDialog() }))
                                add(IdeMenuItem(getStringIfKorean("파일 업로드", "Upload files"), onClick = { pickFilesToUpload() }))
                                add(
                                    if (canPaste) {
                                        IdeMenuItem(getStringIfKorean("붙여넣기", "Paste"), onClick = { pasteIntoCurrentDirectory() })
                                    } else {
                                        IdeMenuItem(getStringIfKorean("붙여넣기", "Paste"))
                                    },
                                )
                                add(IdeMenuItem(getStringIfKorean("zip으로 압축", "Compress to zip"), onClick = { zipCurrentDirectory() }))
                                add(IdeMenuItem(getStringIfKorean("새로고침", "Refresh"), onClick = { refreshDirectory() }))
                            },
                        ),
                        IdeMenuGroup(
                            getStringIfKorean("보기", "View"),
                            listOf(
                                IdeMenuItem(getStringIfKorean("이름순 정렬", "Sort by name"), checked = sortMode == 0, onClick = { sortMode = 0 }),
                                IdeMenuItem(getStringIfKorean("크기순 정렬", "Sort by size"), checked = sortMode == 1, onClick = { sortMode = 1 }),
                                IdeMenuItem(getStringIfKorean("수정일순 정렬", "Sort by modified"), checked = sortMode == 2, onClick = { sortMode = 2 }),
                                IdeMenuItem(getStringIfKorean("숨김 파일", "Hidden files"), checked = showHidden, onClick = { showHidden = !showHidden }),
                            ),
                        ),
                        IdeMenuGroup(
                            getStringIfKorean("이동", "Navigate"),
                            listOf(
                                IdeMenuItem(getStringIfKorean("상위 폴더로", "Up one level"), onClick = { navigateUp() }),
                                IdeMenuItem(getStringIfKorean("앱 데이터", "App data"), onClick = {
                                    currentDir = File(applicationInfo.dataDir)
                                    refreshDirectory()
                                }),
                                IdeMenuItem("/sdcard", onClick = {
                                    if (requestExternalStorageAccess()) {
                                        currentDir = Environment.getExternalStorageDirectory()
                                        refreshDirectory()
                                    }
                                }),
                                IdeMenuItem(getStringIfKorean("다운로드", "Downloads"), onClick = {
                                    if (requestExternalStorageAccess()) {
                                        currentDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                        refreshDirectory()
                                    }
                                }),
                                IdeMenuItem(getStringIfKorean("도구", "Tools"), onClick = {
                                    currentDir = File(filesDir, "toolchain")
                                    refreshDirectory()
                                }),
                            ),
                        ),
                    ),
                )
            },
            topActions = {
                if (selectionAllowed && !pickExeMode) {
                    IdeAction(text = getStringIfKorean("폴더 사용", "Use folder"), onClick = { useCurrentDirectory() }, primary = true)
                }
                IdeAction(
                    text = getStringIfKorean("붙여넣기", "Paste"),
                    onClick = { pasteIntoCurrentDirectory() },
                    enabled = clipboardFile != null || clipboardText != null,
                )
                IdeAction(text = getStringIfKorean("더보기", "More"), onClick = { showDirectoryMenu() }, iconRes = R.drawable.ic_ide_more, iconSize = 16.dp)
            },
            secondaryActions = {
                IdeIconButton(
                    glyph = IdeGlyphs.refresh,
                    onClick = { refreshDirectory() },
                    iconRes = R.drawable.ic_ide_refresh,
                    contentDescription = "Refresh",
                )
                IdeAction(
                    text = getStringIfKorean("새 폴더", "New Folder"),
                    onClick = { showNewFolderDialog() },
                    primary = false,
                    iconRes = R.drawable.ic_ide_add,
                    iconSize = 16.dp,
                )
                IdeAction(
                    text = getStringIfKorean("업로드", "Upload"),
                    onClick = { pickFilesToUpload() },
                    primary = false,
                    iconRes = R.drawable.ic_ide_upload,
                    iconSize = 16.dp,
                )
            },
            breadcrumb = currentPath,
            statusBar = {
                IdeStatusStrip(
                    left = {
                        IdeDot(if (statusOk) ide.success else ide.warning)
                        Spacer(Modifier.width(IdeDimens.space3))
                        Text(
                            statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = ide.textSoft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    right = {
                        Text(getStringIfKorean("${visibleFiles.size}개 항목", "${visibleFiles.size} items"), style = IdeMono.log, color = ide.muted)
                        if (isBusy) {
                            Spacer(Modifier.width(IdeDimens.space4))
                            Text(getStringIfKorean("작업 중…", "working…"), style = IdeMono.log, color = ide.accent)
                        }
                    },
                )
            },
            // Landscape tool rail: quick toggles that also live in the More menu.
            rail = {
                IdeIconButton(
                    glyph = IdeGlyphs.sort,
                    onClick = { sortMode = (sortMode + 1) % 3 },
                    iconRes = R.drawable.ic_ide_up,
                    selected = true,
                    contentDescription = "Cycle sort",
                )
                IdeIconButton(
                    glyph = if (showHidden) IdeGlyphs.hiddenShown else IdeGlyphs.hiddenOff,
                    onClick = { showHidden = !showHidden },
                    selected = showHidden,
                    iconRes = R.drawable.ic_ide_eye,
                    contentDescription = "Hidden files",
                )
            },
        ) {
            // Quick jump locations.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = IdeDimens.space3),
                horizontalArrangement = Arrangement.spacedBy(IdeDimens.space3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IdeChip(getStringIfKorean("앱", "App")) {
                    currentDir = File(applicationInfo.dataDir)
                    refreshDirectory()
                }
                IdeChip("/sdcard") {
                    if (requestExternalStorageAccess()) {
                        currentDir = Environment.getExternalStorageDirectory()
                        refreshDirectory()
                    }
                }
                IdeChip(getStringIfKorean("도구", "Tools")) {
                    currentDir = File(filesDir, "toolchain")
                    refreshDirectory()
                }
                IdeChip(getStringIfKorean("다운로드", "Downloads")) {
                    if (requestExternalStorageAccess()) {
                        currentDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        refreshDirectory()
                    }
                }
            }

            if (clipboardText != null || clipboardFile != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ide.hover)
                        .border(0.5.dp, ide.divider)
                        .padding(horizontal = IdeDimens.gutter, vertical = IdeDimens.space3),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = clipboardText ?: clipboardFile?.name.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = ide.textSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Spacer(Modifier.width(IdeDimens.space4))
                    IdeAction(text = getStringIfKorean("여기에 붙여넣기", "Paste here"), onClick = { pasteIntoCurrentDirectory() })
                }
            }

            IdeDivider()

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (visibleFiles.isEmpty()) {
                    IdeEmptyState(
                        title = getStringIfKorean("빈 폴더", "Empty folder"),
                        hint = getStringIfKorean("읽을 수 있는 항목이 없거나 접근이 거부된 폴더입니다.", "The folder has no readable entries, or access was denied."),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(visibleFiles, key = { it.absolutePath }) { file ->
                            FileRow(file)
                            IdeDivider()
                        }
                    }
                }
            }
        }
    }

    /** One place for "up one level, or leave the screen at the root". */
    private fun navigateUp() {
        val parent = currentDir.parentFile
        if (parent != null && currentDir.absolutePath != "/") {
            currentDir = parent
            refreshDirectory()
        } else {
            MobileStudioCrashGuard.finishSafely(this)
        }
    }

    /** 새 폴더 만들기. */
    private fun showNewFolderDialog() {
        val input = EditText(this).apply {
            hint = "폴더 이름"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("새 폴더")
            .setView(input)
            .setPositiveButton("만들기") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this@ToolchainFileExplorerActivity, "폴더 이름을 입력하세요.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val newDir = File(currentDir, name)
                if (newDir.exists()) {
                    Toast.makeText(this@ToolchainFileExplorerActivity, "이미 존재하는 폴더입니다.", Toast.LENGTH_SHORT).show()
                } else if (newDir.mkdir()) {
                    refreshDirectory()
                    Toast.makeText(this@ToolchainFileExplorerActivity, "폴더를 만들었습니다: $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@ToolchainFileExplorerActivity, "폴더 생성에 실패했습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 파일 업로드 - 기기에서 파일을 선택해 현재 폴더로 복사. */
    private fun pickFilesToUpload() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        uploadPickerLauncher.launch(Intent.createChooser(intent, "파일 선택"))
    }

    private fun copyUriToCurrentDir(uri: Uri): Boolean {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return false
            val fileName = uri.lastPathSegment?.let { it.substringAfterLast("/") } ?: "uploaded_file"
            val target = File(currentDir, fileName)
            input.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            true
        } catch (e: Exception) {
            Toast.makeText(this, "업로드 실패: ${e.message}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun FileRow(file: File) {
        val ide = LocalIdeColors.current
        val kind = fileKind(file)
        IdeListRow(
            title = file.name.ifBlank { file.absolutePath },
            subtitle = fileSubtitle(file),
            titleEmphasis = file.isDirectory,
            onClick = { openFile(file) },
            onLongClick = { showFileActions(file) },
            leadingContent = {
                Box(
                    modifier = Modifier
                        .size(IdeDimens.badge)
                        .background(ide.hover, LocalShapes.current.field)
                        .border(0.5.dp, kind.tint(ide).copy(alpha = 0.7f), LocalShapes.current.field),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        kind.code,
                        style = IdeMono.path.copy(fontSize = 10.sp),
                        color = kind.tint(ide),
                    )
                }
            },
            trailingContent = {
                IdeIconButton(
                    glyph = IdeGlyphs.overflow,
                    onClick = { showFileActions(file) },
                    iconRes = R.drawable.ic_ide_more,
                    contentDescription = "More actions",
                )
            },
        )
    }

    /** File class drives both the row badge text and its tint. */
    private enum class FileKind(val code: String) {
        DIR("DIR"), ARCHIVE("ZIP"), EXEC("EXE"), TEXT("TXT");

        fun tint(ide: IdeColors): Color = when (this) {
            DIR -> ide.accent
            ARCHIVE -> ide.info
            EXEC -> ide.success
            TEXT -> ide.textSoft
        }
    }

    private fun fileKind(file: File): FileKind = when {
        file.isDirectory -> FileKind.DIR
        isArchive(file) -> FileKind.ARCHIVE
        file.canExecute() -> FileKind.EXEC
        else -> FileKind.TEXT
    }

    private fun refreshDirectory() {
        currentDir = runCatching { currentDir.canonicalFile }.getOrDefault(currentDir)
        currentPath = currentDir.absolutePath
        val validation = if (selectionAllowed) validatePath(kind, currentDir) else null
        statusOk = validation == null
        statusText = when {
            pickExeMode -> getStringIfKorean(".exe 파일을 탭하면 실행됩니다. 길게 눌러 복사, 이동, 이름 바꾸기, 삭제 또는 권한을 사용할 수 있습니다.", "Tap any .exe file to run it. Long-press for copy, move, rename, delete, or permissions.")
            !selectionAllowed -> getStringIfKorean("폴더를 탭하면 열립니다. 길게 누르거나 메뉴 버튼으로 복사, 이동, 삭제, 이름 바꾸기, 권한, 압축 해제, APK 설치, JAR 실행을 할 수 있습니다.", "Tap a folder to open it. Long-press or tap the menu button for copy, move, delete, rename, permissions, extract, APK install, or JAR run.")
            validation == null -> getStringIfKorean("확인: 이 폴더는 ${kind.displayName}로 사용할 수 있습니다.", "OK: This folder can be used as ${kind.displayName}.")
            else -> getStringIfKorean("경고: $validation", "WARN: $validation")
        }
        visibleFiles = currentDir.listFiles()
            ?.filter { showHidden || !it.name.startsWith(".") }
            ?.sortedWith(
                when (sortMode) {
                    1 -> compareBy<File>({ !it.isDirectory }, { -it.length() })
                    2 -> compareBy<File>({ !it.isDirectory }, { -it.lastModified() })
                    else -> compareBy({ !it.isDirectory }, { file -> file.name.lowercase(Locale.US) })
                }
            )
            ?: emptyList()
    }

    private fun requestExternalStorageAccess(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) return true
            AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("저장소 접근 권한 필요", "Storage Access Required"))
                .setMessage(getStringIfKorean("이 기능에는 모든 파일 관리 권한이 필요합니다. 설정에서 권한을 허용해 주세요.", "This feature requires access to manage all files. Grant permission in Settings."))
                .setPositiveButton(getStringIfKorean("설정 열기", "Open Settings")) { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }
                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                .show()
            return false
        }
        return true
    }

    private fun fileSubtitle(file: File): String {
        val size = if (file.isDirectory) {
            getStringIfKorean("${file.listFiles()?.size ?: 0}개 항목", "${file.listFiles()?.size ?: 0} items")
        } else {
            formatSize(file.length())
        }
        return "$size | ${permissions(file)} | ${dateFormat.format(Date(file.lastModified()))}"
    }

    private fun showDirectoryMenu() {
        val sortLabel = when (sortMode) { 0 -> getStringIfKorean("이름", "Name"); 1 -> getStringIfKorean("크기", "Size"); else -> getStringIfKorean("수정일", "Modified") }
        val items = listOf(
            getStringIfKorean("새 파일", "New File"),
            getStringIfKorean("새 폴더", "New Folder"),
            getStringIfKorean("폴더를 .zip으로 압축", "Compress folder to .zip"),
            getStringIfKorean("정렬: $sortLabel", "Sort: $sortLabel"),
            if (showHidden) getStringIfKorean("숨김 파일 숨기기", "Hide hidden files") else getStringIfKorean("숨김 파일 표시", "Show hidden files")
        )
        AlertDialog.Builder(this)
            .setTitle(currentDir.name.ifEmpty { "/" })
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> promptCreateEntry(isFile = true)
                    1 -> promptCreateEntry(isFile = false)
                    2 -> zipCurrentDirectory()
                    3 -> {
                        sortMode = (sortMode + 1) % 3
                        refreshDirectory()
                        toast(getStringIfKorean("정렬: ", "Sort: ") + when (sortMode) { 0 -> getStringIfKorean("이름", "Name"); 1 -> getStringIfKorean("크기", "Size"); else -> getStringIfKorean("수정일", "Modified") })
                    }
                    4 -> {
                        showHidden = !showHidden
                        refreshDirectory()
                    }
                }
            }
            .show()
    }

    private fun promptCreateEntry(isFile: Boolean) {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val input = EditText(this).apply {
            hint = if (isFile) getStringIfKorean("파일 이름 (예: Main.kt)", "file name (e.g. Main.kt)") else getStringIfKorean("폴더 이름", "folder name")
            isSingleLine = true
        }
        val wrapper = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(
                input,
                android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        AlertDialog.Builder(this)
            .setTitle(if (isFile) getStringIfKorean("새 파일", "New File") else getStringIfKorean("새 폴더", "New Folder"))
            .setView(wrapper)
            .setPositiveButton(getStringIfKorean("만들기", "Create")) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.contains('/')) {
                    toast(getStringIfKorean("잘못된 이름입니다", "Invalid name"))
                    return@setPositiveButton
                }
                val target = File(currentDir, name)
                if (target.exists()) {
                    toast(getStringIfKorean("이미 존재합니다: $name", "Already exists: $name"))
                    return@setPositiveButton
                }
                val ok = if (isFile) runCatching { target.createNewFile() }.getOrDefault(false)
                else runCatching { target.mkdirs() }.getOrDefault(false)
                if (ok) {
                    toast(getStringIfKorean("${if (isFile) "만들었습니다: " else "폴더를 만들었습니다: "}$name", "${if (isFile) "Created " else "Created folder "}$name"))
                    refreshDirectory()
                } else {
                    toast(getStringIfKorean("만들지 못했습니다: $name", "Could not create $name"))
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun zipCurrentDirectory() = zipEntry(currentDir)

    private fun zipEntry(target: File) {
        val isDir = target.isDirectory
        val outFile = File(
            target.parentFile ?: target,
            (if (isDir) target.name.ifEmpty { "folder" } else target.nameWithoutExtension.ifEmpty { "file" }) + ".zip"
        )
        if (outFile.absolutePath == target.absolutePath) return
        toast(getStringIfKorean("압축 중: ${outFile.name} ...", "Compressing to ${outFile.name} ..."))
        Thread {
            try {
                java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(outFile.outputStream())).use { zos ->
                    if (isDir) {
                        target.walkTopDown().filter { it.isFile && it != outFile }.forEach { f ->
                            val rel = target.name + "/" + f.relativeTo(target).path.replace('\\', '/')
                            zos.putNextEntry(java.util.zip.ZipEntry(rel))
                            f.inputStream().use { inp -> inp.copyTo(zos) }
                            zos.closeEntry()
                        }
                    } else {
                        zos.putNextEntry(java.util.zip.ZipEntry(target.name))
                        target.inputStream().use { inp -> inp.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
                runOnUiThread {
                    toast(getStringIfKorean("생성됨: ${outFile.name} (${formatSize(outFile.length())})", "Created ${outFile.name} (${formatSize(outFile.length())})"))
                    refreshDirectory()
                }
            } catch (e: Exception) {
                runOnUiThread { toast(getStringIfKorean("압축 실패: ${e.message}", "Zip failed: ${e.message}")) }
            }
        }.start()
    }

    private fun showFileActions(file: File) {
        val actions = buildList {
            add(getStringIfKorean("열기", "Open"))
            if (file.extension.equals("exe", true)) {
                add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "box64로 실행" else "Run with box64")
                val hasSource = listOf("main.c", "main.cpp", "main.cc").any { File(file.parentFile, it).isFile }
                if (hasSource) add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "box64 빌드 & 실행" else "Build & Run (box64)")
            }
            if (isTextLike(file)) add(getStringIfKorean("텍스트로 열기", "Open Text"))
            if (isImage(file)) add(getStringIfKorean("이미지로 열기", "Open Image"))
            if (file.extension.equals("apk", true)) {
                add(getStringIfKorean("APK 설치", "Install APK"))
                add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "디컴파일 (jadx)" else "Decompile (jadx)")
                add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "APK 내용 보기" else "View contents")
                add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "APK 서명 확인" else "Check signature")
            }
            if (file.extension.equals("jar", true)) add(getStringIfKorean("JAR 실행", "Run JAR"))
            if (selectionAllowed && file.isDirectory) add(getStringIfKorean("${kind.displayName}(으)로 사용", "Use as ${kind.displayName}"))
            if (isArchive(file) && !file.extension.equals("apk", true)) {
                add(if (AppLanguage.isKorean(this@ToolchainFileExplorerActivity)) "보기 (압축 해제 없이)" else "View contents")
                add(getStringIfKorean("여기에 압축 풀기", "Extract here"))
            }
            add(getStringIfKorean(".zip으로 압축", "Compress to .zip"))
            add(getStringIfKorean("경로 복사", "Copy Path"))
            add(getStringIfKorean("복사", "Copy"))
            add(getStringIfKorean("이동", "Move"))
            add(getStringIfKorean("이름 바꾸기", "Rename"))
            add(getStringIfKorean("삭제", "Delete"))
            add(getStringIfKorean("권한", "Permissions"))
            add(getStringIfKorean("실행 권한", "Set executable"))
        }
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    getStringIfKorean("열기", "Open") -> openFile(file)
                    getStringIfKorean("텍스트로 열기", "Open Text") -> openTextFile(file)
                    "Run with box64", "box64로 실행" -> runExeWithBox64(file)
                    "Build & Run (box64)", "box64 빌드 & 실행" -> {
                        val src = listOf(File(file.parentFile, "main.c"), File(file.parentFile, "main.cpp"), File(file.parentFile, "main.cc"))
                            .firstOrNull { it.isFile }
                        if (src != null) {
                            toast(getStringIfKorean("빌드 중: ${src.name}...", "Building ${src.name}..."))
                            Thread {
                                try {
                                    val env = WindowsExeEnvironment(this@ToolchainFileExplorerActivity)
                                    if (!env.isInstalled) {
                                        runOnUiThread { toast(getStringIfKorean("Wine/box64가 설치되어 있지 않습니다", "Wine/box64 not installed")) }
                                        return@Thread
                                    }
                                    val built = env.buildWindowsExe(src, onLine = { })
                                    if (built != null) runOnUiThread { runExeWithBox64(built) }
                                    else runOnUiThread { toast(getStringIfKorean("빌드 실패", "Build failed")) }
                                } catch (e: Exception) {
                                    runOnUiThread { toast(getStringIfKorean("빌드 오류: ${e.message}", "Build error: ${e.message}")) }
                                }
                            }.start()
                        } else runExeWithBox64(file)
                    }
                    getStringIfKorean("APK 설치", "Install APK") -> installApk(file)
                    getStringIfKorean("이미지로 열기", "Open Image") -> openImageFile(file)
                    "Decompile (jadx)", "디컴파일 (jadx)" -> decompileApk(file)
                    "APK 서명 확인", "Check signature" -> checkApkSignature(file)
                    getStringIfKorean("JAR 실행", "Run JAR") -> runJar(file)
                    getStringIfKorean("${kind.displayName}(으)로 사용", "Use as ${kind.displayName}") -> {
                        currentDir = file
                        useCurrentDirectory()
                    }
                    getStringIfKorean("여기에 압축 풀기", "Extract here") -> extractArchive(file)
                    // Two labels, one behaviour: an APK and a tar are both
                    // archives, and looking inside is the same question.
                    "View contents", "APK 내용 보기", "보기 (압축 해제 없이)" -> showArchiveContents(file)
                    getStringIfKorean(".zip으로 압축", "Compress to .zip") -> zipEntry(file)
                    getStringIfKorean("경로 복사", "Copy Path") -> {
                        val path = file.absolutePath
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FilePath", path))
                        toast(getStringIfKorean("경로 복사됨: $path", "Path copied: $path"))
                    }
                    getStringIfKorean("복사", "Copy") -> {
                        clipboardFile = file
                        clipboardMove = false
                        clipboardText = getStringIfKorean("복사 준비됨: ${file.name}", "Copy ready: ${file.name}")
                        toast(getStringIfKorean("복사됨: ${file.name}. 폴더를 열고 붙여넣기를 탭하세요.", "Copied: ${file.name}. Open a folder and tap Paste."))
                    }
                    getStringIfKorean("이동", "Move") -> {
                        clipboardFile = file
                        clipboardMove = true
                        clipboardText = getStringIfKorean("이동 준비됨: ${file.name}", "Move ready: ${file.name}")
                        toast(getStringIfKorean("이동 선택됨: ${file.name}. 폴더를 열고 붙여넣기를 탭하세요.", "Move selected: ${file.name}. Open a folder and tap Paste."))
                    }
                    getStringIfKorean("이름 바꾸기", "Rename") -> renameFile(file)
                    getStringIfKorean("삭제", "Delete") -> confirmDelete(file)
                    getStringIfKorean("권한", "Permissions") -> showPermissions(file)
                    getStringIfKorean("실행 권한", "Set executable") -> setExecutable(file)
                }
            }
            .show()
    }

    override fun showFileContextMenu(file: File) {
        showFileActions(file)
    }

    private fun openFile(file: File) {
        if (pickExeMode) {
            if (file.isDirectory) {
                currentDir = file
                refreshDirectory()
            } else if (file.isFile) {
                setResult(RESULT_OK, Intent().putExtra(RESULT_EXE_PATH, file.absolutePath))
                MobileStudioCrashGuard.finishSafely(this)
            }
            return
        }
        when {
            file.isDirectory -> {
                currentDir = file
                refreshDirectory()
            }
            file.extension.equals("apk", true) -> installApk(file)
            file.extension.equals("jar", true) -> runJar(file)
            file.extension.equals("exe", true) -> showFileActions(file)
            isImage(file) -> openImageFile(file)
            isArchive(file) -> showArchiveContents(file)
            isTextLike(file) -> openTextFile(file)
            else -> toast(getStringIfKorean(".${file.extension.ifBlank { "file" }} 파일을 열 수 있는 기본 앱이 없습니다", "No built-in opener for .${file.extension.ifBlank { "file" }}"))
        }
    }

    /**
     * Extensions the in-app viewer can display.
     *
     * Bitmap formats only. A drawable XML is left to the text opener: it is a
     * vector description, and decoding it needs the resource compiler rather
     * than BitmapFactory.
     */
    private fun isImage(file: File): Boolean {
        if (file.isDirectory) return false
        return file.extension.lowercase(Locale.US) in setOf(
            "png", "jpg", "jpeg", "webp", "bmp", "gif", "ico",
        )
    }

    private fun isTextLike(file: File): Boolean {
        if (file.isDirectory) return false
        return file.extension.lowercase(Locale.US) in setOf(
            "kt", "kts", "java", "xml", "gradle", "properties", "txt", "md", "json",
            "h", "hpp", "c", "cc", "cpp", "cmake", "pro", "sh", "log"
        )
    }

    private fun openTextFile(file: File) {
        Thread {
            val result = runCatching {
                val bytes = file.inputStream().use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > 20L * 1024L * 1024L) break
                        output.write(buffer, 0, read)
                    }
                    output.toByteArray()
                }
                String(bytes, Charsets.UTF_8)
            }.getOrElse { getStringIfKorean("열기 실패: ${it.message}", "Failed to open: ${it.message}") }
            runOnUiThread {
                val textView = TextView(this).apply {
                    text = result
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    setTextColor(StudioUi.color(StudioUi.Text))
                    setTextIsSelectable(true)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                }
                AlertDialog.Builder(this)
                    .setTitle(file.name)
                    .setView(ScrollView(this).apply { addView(textView) })
                    .setPositiveButton(getStringIfKorean("닫기", "Close"), null)
                    .show()
            }
        }.start()
    }

    private fun installApk(file: File) {
        val uri = fileProviderUri(file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
            .onFailure { toast(getStringIfKorean("APK 설치 실패: ${it.message}", "APK install failed: ${it.message}")) }
    }

    /**
     * Decomposes an APK with jadx.
     *
     * jadx is not bundled - it is several megabytes and most builds never
     * need it - so it is looked up on the tool paths the app already has.
     * When it is missing the dialog says so and offers the built-in contents
     * listing instead, which answers the smaller half of the same question
     * without any download.
     */
    private fun decompileApk(file: File) {
        val jadx = findJadx()
        if (jadx == null) {
            AlertDialog.Builder(this)
                .setTitle("jadx")
                .setMessage(
                    if (AppLanguage.isKorean(this)) {
                        "jadx를 찾지 못했습니다. 터미널에서 설치한 뒤 다시 시도하세요.\n\n" +
                            "APK 내부 목록은 jadx 없이도 볼 수 있습니다."
                    } else {
                        "jadx was not found. Install it in the terminal and try again.\n\n" +
                            "The APK's contents can still be listed without it."
                    },
                )
                .setPositiveButton(getStringIfKorean("내용 보기", "View contents")) { _, _ -> showArchiveContents(file) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }

        val outDir = File(file.parentFile, file.nameWithoutArchiveExtension() + "-src")
        AlertDialog.Builder(this)
            .setTitle("jadx")
            .setMessage(
                if (AppLanguage.isKorean(this)) {
                    "${file.name}\n\n출력: ${outDir.name}/"
                } else {
                    "${file.name}\n\nOutput: ${outDir.name}/"
                },
            )
            .setPositiveButton(getStringIfKorean("디컴파일", "Decompile")) { _, _ ->
                toast(getStringIfKorean("디컴파일 중: ${file.name}...", "Decompiling ${file.name}..."))
                Thread {
                    val result = runCatching {
                        val process = ProcessBuilder(
                            jadx.absolutePath, "-d", outDir.absolutePath, file.absolutePath,
                        ).redirectErrorStream(true).start()
                        val out = process.inputStream.bufferedReader().readText()
                        val code = process.waitFor()
                        if (code != 0) getStringIfKorean("jadx 종료 코드: $code\n$out", "jadx exited with $code\n$out") else null
                    }.getOrElse { getStringIfKorean("jadx 실패: ${it.message}", "jadx failed: ${it.message}") }

                    runOnUiThread {
                        if (result == null) {
                            toast(getStringIfKorean("디컴파일 완료: ${outDir.name}/", "Decompiled to ${outDir.name}/"))
                            currentDir = outDir
                            refreshDirectory()
                        } else {
                            openTextOutput("jadx", result)
                        }
                    }
                }.start()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Locates a jadx launcher on the paths the app's toolchain uses. */
    private fun findJadx(): File? {
        val names = listOf("jadx", "jadx-cli")
        val roots = listOf(
            File(filesDir, "toolchain/runtime-tools/bin"),
            File(filesDir, "toolchain/usr/bin"),
            File(filesDir, "usr/bin"),
            File("/system/bin"),
        )
        for (root in roots) {
            for (name in names) {
                val candidate = File(root, name)
                if (candidate.isFile && candidate.canExecute()) return candidate
            }
        }
        // Fall back to PATH so a jadx installed in the terminal is found too.
        val path = System.getenv("PATH") ?: return null
        return path.split(':')
            .filter { it.isNotBlank() }
            .mapNotNull { dir -> names.mapNotNull { n ->
                File(dir, n).takeIf { it.isFile && it.canExecute() }
            }.firstOrNull() }
            .firstOrNull()
    }

    /**
     * Shows the certificates an APK is signed with.
     *
     * Worth having next to install: a "release" APK signed with the debug key
     * is a common mistake, and it is invisible until the install is refused on
     * a device that already has the app.
     */
    private fun checkApkSignature(file: File) {
        Thread {
            val info = runCatching {
                packageManager.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.GET_SIGNATURES,
                )
            }.getOrNull()

            runOnUiThread {
                if (info == null) {
                    toast(getStringIfKorean("APK를 읽을 수 없습니다", "Could not read the APK"))
                    return@runOnUiThread
                }
                val body = StringBuilder()
                body.append("${getStringIfKorean("패키지", "package")}: ${info.packageName}\n")
                body.append("${getStringIfKorean("버전", "version")}: ${info.versionName ?: "?"}\n")
                body.append("${getStringIfKorean("서명", "signatures")}: ${info.signatures?.size ?: 0}\n\n")
                info.signatures?.forEach { signature ->
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(signature.toByteArray())
                    body.append(
                        digest.joinToString(":") { String.format("%02X", it) },
                    )
                    body.append('\n')
                }
                openTextOutput(getStringIfKorean("${file.name} — 서명", "${file.name} — signature"), body.toString())
            }
        }.start()
    }

    /** Shows a block of text in a scrollable dialog. */
    private fun openTextOutput(title: String, body: String) {
        val text = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(StudioUi.color(StudioUi.Text))
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            text = body
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(text) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun runExeWithBox64(exeFile: File) {
        val output = StringBuilder("> box64 + wine64: ${exeFile.name}\n")
        val textView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextColor(StudioUi.color(StudioUi.Text))
            setTextIsSelectable(true)
            setHorizontallyScrolling(true)
            text = output.toString()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("box64 콘솔", "box64 Console"))
            .setView(ScrollView(this).apply { addView(textView) })
            .setNegativeButton(getStringIfKorean("닫기", "Close"), null)
            .setCancelable(false)
            .show()
        Thread {
            try {
                val env = WindowsExeEnvironment(this@ToolchainFileExplorerActivity)
                if (!env.isInstalled) {
                    runOnUiThread {
                        output.append("\n> Wine/box64 environment not installed.\n")
                        textView.text = output.toString()
                        toast(getStringIfKorean("Wine/box64가 설치되어 있지 않습니다", "Wine/box64 not installed"))
                    }
                    return@Thread
                }
                if (!env.isPrefixBooted) {
                    runOnUiThread { output.append("\n> Bootstrapping Wine prefix (first run)...\n"); textView.text = output.toString() }
                    env.bootstrapPrefix { msg -> runOnUiThread { output.append("$msg\n"); textView.text = output.toString() } }
                }
                val code = env.runWindowsExe(exeFile) { line -> runOnUiThread { output.append("$line\n"); textView.text = output.toString() } }
                runOnUiThread { output.append("\n> exit=$code\n"); textView.text = output.toString() }
            } catch (e: Exception) {
                runOnUiThread { output.append("\n> Run error: ${e.message}\n"); textView.text = output.toString() }
            }
        }.start()
    }

    private fun runJar(file: File) {
        val javaBin = listOf(
            JreGradleInstaller(this, {}, {}).effectiveJavaBin,
            File(filesDir, "toolchain/jdk/lib/jvm/java-17-openjdk/bin/java"),
            File(filesDir, "toolchain/jdk/jdk-21/bin/java"),
            File(filesDir, "toolchain/jdk/shim/java-17-openjdk/bin/java")
        ).firstOrNull { java -> java.exists() } ?: run {
            toast(getStringIfKorean("JDK를 찾을 수 없습니다", "JDK not found"))
            return
        }
        val output = StringBuilder("> ${javaBin.absolutePath} -jar ${file.absolutePath}\n")
        val dialog = AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("JAR 콘솔", "JAR Console"))
            .setView(ScrollView(this).apply {
                addView(TextView(this@ToolchainFileExplorerActivity).apply {
                    text = output.toString()
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    setTextColor(StudioUi.color(StudioUi.Text))
                    setTextIsSelectable(true)
                    tag = "jar_output"
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
            })
            .setPositiveButton(getStringIfKorean("닫기", "Close"), null)
            .show()
        Thread {
            val env = mapOf(
                "JAVA_HOME" to javaBin.parentFile?.parentFile?.absolutePath.orEmpty(),
                "LD_LIBRARY_PATH" to buildString {
                    val home = javaBin.parentFile?.parentFile
                    if (home != null) {
                        append(File(home, "lib/server").absolutePath)
                        append(":")
                        append(File(home, "lib").absolutePath)
                        append(":")
                        append(File(home, "lib/jli").absolutePath)
                        append(":")
                    }
                    append(applicationInfo.nativeLibraryDir)
                }
            )
            val result = ShellRunner.runSh(
                context = this,
                command = "\"${javaBin.absolutePath}\" -jar \"${file.absolutePath}\"",
                cwd = file.parentFile ?: currentDir,
                env = env
            ) { line ->
                output.append(line).append('\n')
                runOnUiThread {
                    findJarOutputView(dialog)?.text = output.toString().takeLast(80_000)
                }
            }
            output.append("\nexit=").append(result.exitCode)
            runOnUiThread {
                findJarOutputView(dialog)?.text = output.toString().takeLast(80_000)
            }
        }.start()
    }

    private fun findJarOutputView(dialog: AlertDialog): TextView? {
        return dialog.window?.decorView?.findViewWithTag("jar_output")
    }

    private fun fileProviderUri(file: File): Uri {
        return FileProvider.getUriForFile(this, "${packageName}.provider", file)
    }

    private fun pasteIntoCurrentDirectory() {
        val source = clipboardFile ?: run {
            toast(getStringIfKorean("붙여넣을 항목이 없습니다", "Nothing to paste"))
            return
        }
        if (!source.exists()) {
            toast(getStringIfKorean("원본이 더 이상 존재하지 않습니다", "Source no longer exists"))
            clipboardFile = null
            clipboardText = null
            return
        }
        val target = uniqueTarget(File(currentDir, source.name))
        isBusy = true
        Thread {
            val error = runCatching {
                if (clipboardMove) {
                    if (!source.renameTo(target)) {
                        copyPath(source, target)
                        source.deleteRecursively()
                    }
                } else {
                    copyPath(source, target)
                }
            }.exceptionOrNull()
            runOnUiThread {
                isBusy = false
                if (error == null) {
                    if (clipboardMove) {
                        clipboardFile = null
                        clipboardText = null
                    }
                    toast(if (clipboardMove) getStringIfKorean("이동됨: ${target.name}", "Moved to ${target.name}") else getStringIfKorean("복사됨: ${target.name}", "Copied to ${target.name}"))
                    refreshDirectory()
                } else {
                    toast(getStringIfKorean("붙여넣기 실패: ${error.message}", "Paste failed: ${error.message}"))
                }
            }
        }.start()
    }

    private fun renameFile(file: File) {
        val input = EditText(this).apply {
            setText(file.name)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("이름 바꾸기", "Rename"))
            .setView(input)
            .setPositiveButton(getStringIfKorean("이름 바꾸기", "Rename")) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank() || "/" in name) {
                    toast(getStringIfKorean("잘못된 이름입니다", "Invalid name"))
                    return@setPositiveButton
                }
                val target = File(file.parentFile, name)
                if (target.exists()) {
                    toast(getStringIfKorean("이미 존재합니다", "Already exists"))
                } else if (file.renameTo(target)) {
                    toast(getStringIfKorean("이름을 변경했습니다", "Renamed"))
                    refreshDirectory()
                } else {
                    toast(getStringIfKorean("이름 바꾸기 실패", "Rename failed"))
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun confirmDelete(file: File) {
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("${file.name} 삭제할까요?", "Delete ${file.name}?"))
            .setMessage(getStringIfKorean("이 작업은 되돌릴 수 없습니다.", "This cannot be undone."))
            .setPositiveButton(getStringIfKorean("삭제", "Delete")) { _, _ ->
                isBusy = true
                Thread {
                    val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
                    runOnUiThread {
                        isBusy = false
                        toast(if (ok) getStringIfKorean("삭제했습니다", "Deleted") else getStringIfKorean("삭제 실패", "Delete failed"))
                        refreshDirectory()
                    }
                }.start()
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun showPermissions(file: File) {
        val detail = buildString {
            appendLine(file.absolutePath)
            appendLine("${getStringIfKorean("읽기", "Readable")}: ${file.canRead()}")
            appendLine("${getStringIfKorean("쓰기", "Writable")}: ${file.canWrite()}")
            appendLine("${getStringIfKorean("실행", "Executable")}: ${file.canExecute()}")
            appendLine("Unix: ${permissions(file)}")
            appendLine("${getStringIfKorean("크기", "Size")}: ${if (file.isDirectory) getStringIfKorean("${file.listFiles()?.size ?: 0}개 항목", "${file.listFiles()?.size ?: 0} items") else formatSize(file.length())}")
        }
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("권한", "Permissions"))
            .setMessage(detail)
            .setPositiveButton(getStringIfKorean("확인", "OK"), null)
            .show()
    }

    private fun setExecutable(file: File) {
        val ok = runCatching {
            file.setReadable(true, false)
            file.setWritable(true, true)
            file.setExecutable(true, false)
            Os.chmod(file.absolutePath, if (file.isDirectory) 0b111_101_101 else 0b111_101_101)
        }.isSuccess
        toast(if (ok) getStringIfKorean("실행 권한을 부여했습니다", "Executable permission granted") else getStringIfKorean("권한 변경 실패", "Permission change failed"))
        refreshDirectory()
    }

    private fun extractArchive(file: File) {
        val dest = File(file.parentFile, file.nameWithoutArchiveExtension()).also { it.mkdirs() }
        isBusy = true
        Thread {
            val error = runCatching {
                when {
                    file.name.endsWith(".zip", ignoreCase = true) -> extractZip(file, dest)
                    file.name.endsWith(".tar.gz", ignoreCase = true) || file.name.endsWith(".tgz", ignoreCase = true) ->
                        GZIPInputStream(file.inputStream().buffered()).use { input -> extractTarStream(input, dest) }
                    file.name.endsWith(".tar.xz", ignoreCase = true) || file.name.endsWith(".txz", ignoreCase = true) ->
                        XZInputStream(file.inputStream().buffered()).use { input -> extractTarStream(input, dest) }
                    file.name.endsWith(".tar.zst", ignoreCase = true) ->
                        java.io.FileInputStream(file).use { fileIn ->
                            ZstdInputStream(fileIn.buffered()).use { input -> extractTarStream(input, dest) }
                        }
                    file.name.endsWith(".tar", ignoreCase = true) ->
                        file.inputStream().buffered().use { input -> extractTarStream(input, dest) }
                    else -> error("Unsupported archive")
                }
            }.exceptionOrNull()
            runOnUiThread {
                isBusy = false
                if (error == null) {
                    toast(getStringIfKorean("압축 해제됨: ${dest.name}", "Extracted to ${dest.name}"))
                    refreshDirectory()
                } else {
                    toast(getStringIfKorean("압축 해제 실패: ${error.message}", "Extract failed: ${error.message}"))
                }
            }
        }.start()
    }

    private fun extractZip(zipFile: File, dest: File) {
        ZipInputStream(zipFile.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val out = safeExtractTarget(dest, entry.name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                    if (entry.name.substringAfterLast('/').contains('.').not()) out.setExecutable(true, false)
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun extractTarStream(input: InputStream, dest: File) {
        TarArchiveInputStream(input).use { tar ->
            var entry = tar.nextTarEntry
            while (entry != null) {
                val out = safeExtractTarget(dest, entry.name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else if (entry.isSymbolicLink) {
                    // Skip links for safety inside the app explorer.
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it) }
                    if ((entry.mode and 0b001_001_001) != 0) out.setExecutable(true, false)
                }
                entry = tar.nextTarEntry
            }
        }
    }

    private fun safeExtractTarget(root: File, name: String): File {
        val target = File(root, name).canonicalFile
        val canonicalRoot = root.canonicalFile.absolutePath
        check(target.absolutePath.startsWith(canonicalRoot)) { "Unsafe archive entry: $name" }
        return target
    }

    private fun copyPath(source: File, target: File) {
        if (source.isDirectory) {
            target.mkdirs()
            source.listFiles()?.forEach { child -> copyPath(child, File(target, child.name)) }
        } else {
            target.parentFile?.mkdirs()
            source.copyTo(target, overwrite = false)
            target.setReadable(source.canRead(), false)
            target.setWritable(source.canWrite(), true)
            target.setExecutable(source.canExecute(), false)
        }
    }

    private fun uniqueTarget(file: File): File {
        if (!file.exists()) return file
        val parent = file.parentFile ?: currentDir
        val base = file.nameWithoutExtension
        val ext = file.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        var index = 1
        while (true) {
            val candidate = File(parent, "$base copy $index$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private fun useCurrentDirectory() {
        val warning = validatePath(kind, currentDir)
        if (warning != null) {
            AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("그래도 사용할까요?", "Use anyway?"))
                .setMessage(getStringIfKorean("$warning\n\n그래도 이 경로를 사용할까요?", "$warning\n\nUse this path anyway?"))
                .setPositiveButton(getStringIfKorean("사용", "Use")) { _, _ -> savePath() }
                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                .show()
            return
        }
        savePath()
    }

    private fun savePath() {
        if (toolchain.setActivePath(kind, currentDir)) {
            toast(getStringIfKorean("활성 ${kind.displayName}: ${currentDir.absolutePath}", "Active ${kind.displayName}: ${currentDir.absolutePath}"))
            MobileStudioCrashGuard.finishSafely(this)
        } else {
            toast(getStringIfKorean("이 경로를 사용할 수 없습니다", "Cannot use this path"))
        }
    }

    private fun validatePath(kind: ToolchainManager.Kind, dir: File): String? {
        if (!dir.isDirectory) return getStringIfKorean("선택한 경로가 폴더가 아닙니다.", "Selected path is not a directory.")
        return when (kind) {
            ToolchainManager.Kind.JDK -> if (
                File(dir, "bin/java").exists() &&
                (File(dir, "lib/libjli.so").exists() || File(dir, "lib/jli/libjli.so").exists())
            ) null else getStringIfKorean("JDK 폴더에는 bin/java와 libjli.so가 있어야 합니다.", "JDK folder should contain bin/java and libjli.so.")
            ToolchainManager.Kind.GRADLE -> if (File(dir, "lib").listFiles()
                    ?.any { file -> (file.name.startsWith("gradle-launcher") || file.name.startsWith("gradle-gradle-cli-main")) && file.extension == "jar" } == true
            ) null else getStringIfKorean("Gradle 폴더에는 lib/gradle-launcher*.jar가 있어야 합니다.", "Gradle folder should contain lib/gradle-launcher*.jar.")
            ToolchainManager.Kind.SDK -> if (
                File(dir, "platforms").isDirectory || File(dir, "android.jar").exists()
            ) null else getStringIfKorean("SDK 폴더에는 platforms/android-XX/android.jar가 있어야 합니다.", "SDK folder should contain platforms/android-XX/android.jar.")
            ToolchainManager.Kind.NDK -> if (
                File(dir, "toolchains/llvm/prebuilt").isDirectory
            ) null else getStringIfKorean("NDK 폴더에는 toolchains/llvm/prebuilt가 있어야 합니다.", "NDK folder should contain toolchains/llvm/prebuilt.")
            ToolchainManager.Kind.CMAKE -> if (
                File(dir, "bin/cmake").exists() || File(dir, "bin/cmake.exe").exists()
            ) null else getStringIfKorean("CMake 폴더에는 bin/cmake가 있어야 합니다.", "CMake folder should contain bin/cmake.")
            ToolchainManager.Kind.PYTHON -> if (
                File(dir, "bin/python3").exists() || File(dir, "bin/python").exists()
            ) null else getStringIfKorean("Python 폴더에는 bin/python3 또는 bin/python이 있어야 합니다.", "Python folder should contain bin/python3 or bin/python.")
        }
    }

    private fun isArchive(file: File): Boolean =
        file.isFile && ArchiveInspector.isArchive(file.name)

    /**
     * Lists an archive's contents without unpacking it.
     *
     * The whole point is answering "what is in here?" before deciding whether
     * to spend the space and time on extracting it, so extraction is offered
     * from inside this listing rather than being the only way to look.
     */
    private fun showArchiveContents(file: File) {
        Thread {
            val listing = runCatching { ArchiveInspector.inspect(file) }
                .getOrElse { null }
            runOnUiThread {
                if (listing == null) {
                    toast(getStringIfKorean("읽을 수 없습니다: ${file.name}", "Could not read ${file.name}"))
                    return@runOnUiThread
                }
                val body = StringBuilder()
                listing.entries.take(400).forEach { entry ->
                    body.append(if (entry.isDirectory) "d  " else "   ")
                    body.append(entry.name)
                    if (!entry.isDirectory && entry.size >= 0) {
                        body.append("   ").append(entry.humanSize)
                    }
                    body.append('\n')
                }
                if (listing.truncated) {
                    body.append(getStringIfKorean("\n… 처음 ${listing.entries.size}개 항목만 표시\n", "\n… showing the first ${listing.entries.size} entries\n"))
                }

                val text = TextView(this).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 11f
                    setTextColor(StudioUi.color(StudioUi.Text))
                    setTextIsSelectable(true)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    text = buildString {
                        append("${listing.format}  ·  ")
                        append(getStringIfKorean("${listing.fileCount}개 파일", "${listing.fileCount} files"))
                        if (listing.directoryCount > 0) {
                            append(getStringIfKorean(", ${listing.directoryCount}개 폴더", ", ${listing.directoryCount} folders"))
                        }
                        append('\n')
                        append(getStringIfKorean("내용 ", "contents "))
                        append(ArchiveInspector.humanBytes(listing.totalUncompressed))
                        append(getStringIfKorean("  ·  압축 ", "  ·  archive "))
                        append(ArchiveInspector.humanBytes(listing.totalCompressed))
                        append("\n\n")
                        append(body)
                    }
                }
                AlertDialog.Builder(this)
                    .setTitle(file.name)
                    .setView(ScrollView(this).apply { addView(text) })
                    .setPositiveButton(
                        if (AppLanguage.isKorean(this)) "여기서 압축 풀기" else "Extract here",
                    ) { _, _ -> extractArchive(file) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }.start()
    }

    /** Shows an image full size, with pinch to zoom and drag to pan. */
    private fun openImageFile(file: File) {
        Thread {
            val bitmap = runCatching { decodeScaledBitmap(file, 2048) }.getOrNull()
            runOnUiThread {
                if (bitmap == null) {
                    toast(getStringIfKorean("디코드할 수 없습니다: ${file.name}", "Could not decode ${file.name}"))
                    return@runOnUiThread
                }
                val zoom = ZoomableImageView(this).apply {
                    showBitmap(bitmap)
                    setBackgroundColor(AndroidColor.BLACK)
                }
                AlertDialog.Builder(this)
                    .setTitle("${file.name}  ·  ${bitmap.width}×${bitmap.height}")
                    .setView(zoom, dp(8), dp(8), dp(8), dp(8))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }.start()
    }

    /**
     * Decodes a bitmap capped to [maxSide].
     *
     * A phone photo can be tens of megapixels; decoding it at full size to show
     * it in a dialog is how an image viewer gets the app killed. The cap keeps
     * the decode bounded while still being sharper than the screen.
     */
    private fun decodeScaledBitmap(file: File, maxSide: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return android.graphics.BitmapFactory.decodeFile(
            file.absolutePath,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }

    private fun File.nameWithoutArchiveExtension(): String {
        val lower = name.lowercase(Locale.US)
        val suffix = listOf(".tar.gz", ".tar.xz", ".tar.zst", ".tgz", ".txz", ".zip", ".tar")
            .firstOrNull { value -> lower.endsWith(value) }
            ?: return nameWithoutExtension
        return name.dropLast(suffix.length).ifBlank { nameWithoutExtension }
    }

    private fun permissions(file: File): String {
        return buildString {
            append(if (file.isDirectory) "d" else "-")
            append(if (file.canRead()) "r" else "-")
            append(if (file.canWrite()) "w" else "-")
            append(if (file.canExecute()) "x" else "-")
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024} KB"
        bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(Locale.US, bytes / 1024.0 / 1024.0)
        else -> "%.2f GB".format(Locale.US, bytes / 1024.0 / 1024.0 / 1024.0)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
