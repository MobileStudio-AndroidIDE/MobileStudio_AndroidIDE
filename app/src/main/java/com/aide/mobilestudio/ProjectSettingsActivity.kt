package com.aide.mobilestudio

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.aide.mobilestudio.CompatibilityChecker.RecommendedSet
import com.aide.mobilestudio.PermissionNotifier
import java.io.File

class ProjectSettingsActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_PROJECT_PATH = "project_path"

        fun start(context: Context, projectPath: String) {
            val intent = Intent(context, ProjectSettingsActivity::class.java).apply {
                putExtra(EXTRA_PROJECT_PATH, projectPath)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var projectDir: File
    private lateinit var toolchain: ToolchainManager
    private lateinit var container: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_PROJECT_PATH) ?: return finish()
        projectDir = File(path)
        toolchain = ToolchainManager(this)

        setContentView(buildLayout())
        render()
    }

    private fun buildLayout(): View {
        return ScrollView(this).apply {
            setBackgroundColor(StudioUi.color(StudioUi.InputBg))
            container = LinearLayout(this@ProjectSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 20, 20, 20)
            }
            addView(container)
        }
    }

    private fun render() {
        container.removeAllViews()

        header(getStringIfKorean("프로젝트 설정: ${projectDir.name}", "Project Settings: ${projectDir.name}"))

        section(getStringIfKorean("빌드 도구 버전", "Build Tools Versions"))
        
        versionRow(ToolchainManager.Kind.JDK)
        versionRow(ToolchainManager.Kind.GRADLE)
        versionRow(ToolchainManager.Kind.SDK)
        versionRow(ToolchainManager.Kind.NDK)
        versionRow(ToolchainManager.Kind.CMAKE)

        gap()

        section(getStringIfKorean("셸 및 알림", "Shell & Notifications"))
        
        val vibrationEnabled = PermissionNotifier.isVibrationEnabled(this)
        val vibrationRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 10)
        }
        val vibLabel = TextView(this).apply {
            text = getStringIfKorean("권한 요청 진동", "Permission Request Vibration")
            setTextColor(StudioUi.color(StudioUi.TextSoft))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val vibSwitch = androidx.appcompat.widget.SwitchCompat(this).apply {
            isChecked = vibrationEnabled
            setOnCheckedChangeListener { _, checked ->
                PermissionNotifier.setVibrationEnabled(this@ProjectSettingsActivity, checked)
            }
        }
        vibrationRow.addView(vibLabel)
        vibrationRow.addView(vibSwitch)
        container.addView(vibrationRow)

        gap()

        val btnRecommended = Button(this).apply {
            text = getStringIfKorean("권장 버전으로 모두 업데이트", "Update all to Recommended Versions")
            studioButton(StudioUi.ButtonPrimary, StudioUi.ActiveBlue)
            setOnClickListener { confirmUpdateToRecommended() }
        }
        container.addView(btnRecommended)
        
        gap()
        
        val btnSync = Button(this).apply {
            text = getStringIfKorean("지금 빌드 파일 동기화", "Sync build files now")
            studioButton(StudioUi.ButtonNormal, StudioUi.TextSoft)
            setOnClickListener { 
                syncProjectBuildFiles()
                Toast.makeText(this@ProjectSettingsActivity, getStringIfKorean("동기화 완료", "Sync complete"), Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(btnSync)
    }

    private fun versionRow(kind: ToolchainManager.Kind) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 10)
        }

        val label = TextView(this).apply {
            text = kind.displayName
            setTextColor(StudioUi.color(StudioUi.TextSoft))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val current = toolchain.activeVersion(kind) ?: getStringIfKorean("설정 안 됨", "Not set")
        val value = TextView(this).apply {
            text = current
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setPadding(20, 0, 20, 0)
        }

        val btnChange = Button(this).apply {
            text = getStringIfKorean("변경", "Change")
            studioButton(StudioUi.ButtonNormal, StudioUi.Text)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 40.dp())
            setOnClickListener { showVersionPicker(kind) }
        }

        row.addView(label)
        row.addView(value)
        row.addView(btnChange)
        container.addView(row)
    }

    private fun showVersionPicker(kind: ToolchainManager.Kind) {
        val versions = toolchain.availableVersions(kind)
        val dialog = AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("${kind.displayName} 선택", "Select ${kind.displayName}"))
            .setItems(versions.toTypedArray()) { _, which ->
                val selected = versions[which]
                if (toolchain.setActiveVersion(kind, selected)) {
                    render()
                    checkCompatibility(kind, selected)
                } else {
                    Toast.makeText(this, getStringIfKorean("${selected}이(가) 설치되어 있지 않습니다", "$selected is not installed"), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(StudioUi.color(StudioUi.TextSoft))
        }
        dialog.show()
    }

    private fun checkCompatibility(kind: ToolchainManager.Kind, version: String) {
        val recommended = CompatibilityChecker.getRecommendedSet(kind, version)
        val currentJdk = toolchain.activeVersion(ToolchainManager.Kind.JDK)
        val currentGradle = toolchain.activeVersion(ToolchainManager.Kind.GRADLE)
        val currentNdk = toolchain.activeVersion(ToolchainManager.Kind.NDK)
        
        val updates = mutableListOf<String>()
        if (recommended.jdk != currentJdk) updates.add("JDK: ${recommended.jdk}")
        if (recommended.gradle != currentGradle) updates.add("Gradle: ${recommended.gradle}")
        if (recommended.ndk != currentNdk) updates.add("NDK: ${recommended.ndk}")

        if (updates.isNotEmpty()) {
            val dialog = AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("권장 업데이트", "Recommended Updates"))
                .setMessage(getStringIfKorean(
                    "$version(으)로 변경하셨으므로 최상의 호환성을 위해 다음 버전을 권장합니다:\n\n" +
                        updates.joinToString("\n") + "\n\n지금 변경 사항을 적용하시겠습니까?",
                    "Based on your change to $version, we recommend these versions for best compatibility:\n\n" +
                        updates.joinToString("\n") + "\n\nApply these changes now?"))
                .setPositiveButton(getStringIfKorean("모두 적용", "Apply All"), null)
                .setNegativeButton(getStringIfKorean("현재 유지", "Keep Current"), null)
                .create()
                
            dialog.setOnShowListener {
                val okBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                val cancelBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                okBtn.setTextColor(StudioUi.color(StudioUi.ActiveBlue))
                cancelBtn.setTextColor(StudioUi.color(StudioUi.TextSoft))
                
                okBtn.setOnClickListener {
                    val progress = AlertDialog.Builder(this@ProjectSettingsActivity)
                        .setMessage(getStringIfKorean("프로젝트 파일 동기화 중...", "Syncing project files..."))
                        .setCancelable(false)
                        .show()

                    Thread {
                        toolchain.setActiveVersion(ToolchainManager.Kind.JDK, recommended.jdk)
                        toolchain.setActiveVersion(ToolchainManager.Kind.GRADLE, recommended.gradle)
                        toolchain.setActiveVersion(ToolchainManager.Kind.NDK, recommended.ndk)
                        toolchain.setActiveVersion(ToolchainManager.Kind.CMAKE, recommended.cmake)
                        toolchain.setActiveVersion(ToolchainManager.Kind.SDK, recommended.sdk)
                        
                        // Use recommended set directly for sync
                        ToolchainSyncManager.syncAllVersions(projectDir, recommended)

                        runOnUiThread { 
                            progress.dismiss()
                            render()
                            dialog.dismiss() 
                        }
                    }.start()
                }
            }
            dialog.show()
        }
    }

    private fun confirmUpdateToRecommended() {
        val recommended = CompatibilityChecker.getLatestSet()
        val currentGradle = toolchain.activeVersion(ToolchainManager.Kind.GRADLE)
        
        val dialog = AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("권장 스택으로 업데이트", "Update to Recommended Stack"))
            .setMessage(getStringIfKorean(
                "모든 빌드 도구를 최신 권장 안정 버전으로 업데이트합니다:\n\n" +
                    "JDK: ${recommended.jdk}\n" +
                    "Gradle: ${recommended.gradle}\n" +
                    "SDK: ${recommended.sdk}\n" +
                    "NDK: ${recommended.ndk}\n" +
                    "CMake: ${recommended.cmake}\n\n" +
                    "업데이트하시겠습니까?",
                "This will update all build tools to the latest recommended stable versions:\n\n" +
                    "JDK: ${recommended.jdk}\n" +
                    "Gradle: ${recommended.gradle}\n" +
                    "SDK: ${recommended.sdk}\n" +
                    "NDK: ${recommended.ndk}\n" +
                    "CMake: ${recommended.cmake}\n\n" +
                    "Confirm update?"))
            .setPositiveButton(getStringIfKorean("업데이트", "Update"), null)
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .create()

        dialog.setOnShowListener {
            val okBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val cancelBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            
            okBtn.setTextColor(StudioUi.color(StudioUi.ActiveBlue))
            cancelBtn.setTextColor(StudioUi.color(StudioUi.TextSoft))

            okBtn.setOnClickListener {
                val results = mutableListOf<String>()
                
                fun trySet(kind: ToolchainManager.Kind, ver: String) {
                    if (!toolchain.setActiveVersion(kind, ver)) {
                        results.add(getStringIfKorean("${kind.displayName}: $ver (설치되어 있지 않음)", "${kind.displayName}: $ver (not installed)"))
                    }
                }

                trySet(ToolchainManager.Kind.JDK, recommended.jdk)
                trySet(ToolchainManager.Kind.GRADLE, recommended.gradle)
                trySet(ToolchainManager.Kind.NDK, recommended.ndk)
                trySet(ToolchainManager.Kind.CMAKE, recommended.cmake)
                trySet(ToolchainManager.Kind.SDK, recommended.sdk)
                
                val progress = AlertDialog.Builder(this@ProjectSettingsActivity)
                    .setMessage(getStringIfKorean("프로젝트 파일 동기화 중...", "Syncing project files..."))
                    .setCancelable(false)
                    .show()

                Thread {
                    // Sync build files to the recommended versions even if not fully active on device yet
                    ToolchainSyncManager.syncAllVersions(projectDir, recommended)
                    runOnUiThread { 
                        progress.dismiss()
                        render()
                        dialog.dismiss()
                        if (results.isNotEmpty()) {
                            AlertDialog.Builder(this@ProjectSettingsActivity)
                                .setTitle(getStringIfKorean("부분 업데이트됨", "Update Partial"))
                                .setMessage(getStringIfKorean(
                                    "프로젝트 빌드 파일은 권장 스택으로 업데이트되었지만, 아직 설치되지 않은 일부 도구는 이 기기에서 활성화할 수 없습니다:\n\n" +
                                        results.joinToString("\n") + "\n\n빌드 도구에서 다운로드해 주세요.",
                                    "Project build files updated to the recommended stack, but some tools could not be activated on this device because they are not installed yet:\n\n" +
                                        results.joinToString("\n") + "\n\nPlease go to Build Tools to download them."))
                                .setPositiveButton(getStringIfKorean("확인", "OK"), null)
                                .show()
                        } else {
                            Toast.makeText(this@ProjectSettingsActivity, getStringIfKorean("프로젝트 도구가 성공적으로 업데이트되었습니다", "Project tools updated successfully"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun syncProjectBuildFiles() {
        val jdk = toolchain.activeVersion(ToolchainManager.Kind.JDK) ?: "jdk-21"
        val gradle = toolchain.activeVersion(ToolchainManager.Kind.GRADLE) ?: "gradle-9.6.1"
        val sdk = toolchain.activeVersion(ToolchainManager.Kind.SDK) ?: "android-34"
        val ndk = toolchain.activeVersion(ToolchainManager.Kind.NDK) ?: "27.0.12077973"
        val cmake = toolchain.activeVersion(ToolchainManager.Kind.CMAKE) ?: "3.22.1"
        
        val recommended = RecommendedSet(jdk, gradle, sdk, ndk, cmake)
        ToolchainSyncManager.syncAllVersions(projectDir, recommended)
    }

    private fun header(txt: String) {
        container.addView(TextView(this).apply {
            text = txt
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 30)
        })
    }

    private fun section(txt: String) {
        container.addView(TextView(this).apply {
            text = txt.uppercase()
            setTextColor(StudioUi.color(StudioUi.ActiveBlue))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 20, 0, 10)
        })
    }

    private fun gap() {
        container.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 30) })
    }

    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()

    private fun Button.studioButton(fill: String, stroke: String) {
        background = StudioUi.rounded(this@ProjectSettingsActivity, fill = fill, stroke = stroke, radiusDp = 6)
        setTextColor(Color.WHITE)
        isAllCaps = false
    }
}
