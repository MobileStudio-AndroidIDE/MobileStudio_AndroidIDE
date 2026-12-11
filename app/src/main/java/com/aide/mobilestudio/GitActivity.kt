package com.aide.mobilestudio

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.MimeTypeMap
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.aide.mobilestudio.StudioUi
import kotlin.concurrent.thread
import java.io.File

/**
 * GitActivity - Android Studio-style Git tool window.
 *
 * Tabs:
 *   - Status: modified / added / deleted / untracked files, stage & commit
 *   - Log: commit history with hashes and messages
 *   - Branches: list, create, checkout
 *   - Remotes: pull, push, clone
 *   - Diff: view file diffs
 */
class GitActivity : AppCompatActivity() {

    private lateinit var projectDir: File
    private lateinit var git: GitManager
    private lateinit var rootContainer: LinearLayout
    private lateinit var tabHost: LinearLayout
    private lateinit var contentContainer: LinearLayout

    private var currentTab: String = "status"
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val projectPath = intent.getStringExtra("project_dir")
        projectDir = if (projectPath != null) File(projectPath) else filesDir
        git = GitManager(this)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        scroll.addView(rootContainer)
        setContentView(scroll)

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Git — ${projectDir.name}"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(StudioUi.color(StudioUi.Blue))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val refreshBtn = Button(this).apply {
            text = getStringIfKorean("새로고침", "Refresh")
            setOnClickListener { loadStatus() }
        }
        header.addView(refreshBtn)
        rootContainer.addView(header)

        // Tabs
        tabHost = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabs = listOf("status" to getStringIfKorean("상태", "Status"), "log" to getStringIfKorean("로그", "Log"), "branches" to getStringIfKorean("브랜치", "Branches"),
            "remotes" to getStringIfKorean("원격", "Remotes"), "diff" to "Diff")
        for ((id, label) in tabs) {
            tabHost.addView(makeTab(id, label))
        }
        rootContainer.addView(tabHost)

        contentContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rootContainer.addView(contentContainer)

        loadStatus()
        selectTab("status")
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun makeTab(id: String, label: String): Button {
        val btn = Button(this).apply {
            text = label
            textSize = 13f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            tag = id
            setOnClickListener { selectTab(id) }
        }
        return btn
    }

    private fun selectTab(id: String) {
        currentTab = id
        for (i in 0 until tabHost.childCount) {
            val child = tabHost.getChildAt(i) as Button
            val isSelected = (child.tag as? String) == id
            child.setBackgroundColor(if (isSelected) StudioUi.color(StudioUi.Surface2) else 0)
        }
        contentContainer.removeAllViews()
        when (id) {
            "status" -> buildStatusTab()
            "log" -> buildLogTab()
            "branches" -> buildBranchesTab()
            "remotes" -> buildRemotesTab()
            "diff" -> buildDiffTab()
        }
    }

    // ============================================================
    // Status Tab
    // ============================================================
    private fun loadStatus() {
        if (currentTab == "status") selectTab("status")
    }

    private fun buildStatusTab() {
        val status = git.getStatus(projectDir)

        contentContainer.addView(TextView(this).apply {
            text = getStringIfKorean("브랜치: ${status.currentBranch}", "Branch: ${status.currentBranch}")
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
            setTextColor(StudioUi.color(StudioUi.Text))
        })

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeActionBtn(getStringIfKorean("모두 스테이지", "Stage All")) {
            val r = git.addAll(projectDir)
            Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("모두 스테이지됨", "Staged all") else r.output, Toast.LENGTH_SHORT).show()
            loadStatus()
        })
        btnRow.addView(makeActionBtn(getStringIfKorean("커밋…", "Commit…")) {
            showCommitDialog()
        })
        btnRow.addView(makeActionBtn(getStringIfKorean("Git 초기화", "Init Git")) {
            val r = git.init(projectDir)
            Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("초기화됨", "Initialized") else r.output, Toast.LENGTH_SHORT).show()
            loadStatus()
        })
        contentContainer.addView(btnRow)

        val sections = listOf(
            getStringIfKorean("수정됨", "Modified") to status.modified,
            getStringIfKorean("추가됨", "Added") to status.added,
            getStringIfKorean("삭제됨", "Deleted") to status.deleted,
            getStringIfKorean("추적하지 않음", "Untracked") to status.untracked
        )
        for ((title, files) in sections) {
            if (files.isEmpty()) continue
            contentContainer.addView(TextView(this).apply {
                text = "$title (${files.size})"
                textSize = 13f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(0, dp(10), 0, dp(4))
                setTextColor(StudioUi.color(StudioUi.TextSoft))
            })
            for (f in files) {
                contentContainer.addView(makeFileRow(f))
            }
        }

        if (status.isClean) {
            contentContainer.addView(TextView(this).apply {
                text = getStringIfKorean("작업 트리가 깨끗합니다 — 변경 사항이 없습니다.", "Working tree clean — no changes.")
                textSize = 13f
                setTextColor(StudioUi.color(StudioUi.TextSoft))
                setPadding(0, dp(10), 0, 0)
            })
        }
    }

    private fun makeFileRow(fileName: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        row.addView(TextView(this).apply {
            text = fileName
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(StudioUi.color(StudioUi.Text))
        })
        row.addView(Button(this).apply {
            text = getStringIfKorean("스테이지", "Stage")
            textSize = 11f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener {
                val r = git.addFile(projectDir, fileName)
                Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("$fileName 스테이지됨", "Staged $fileName") else r.output, Toast.LENGTH_SHORT).show()
                loadStatus()
            }
        })
        return row
    }

    private fun showCommitDialog() {
        val input = EditText(this).apply {
            hint = getStringIfKorean("커밋 메시지", "Commit message")
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(dp(16), dp(16), dp(16), dp(16))
        val titleTv = TextView(this).apply {
            text = getStringIfKorean("변경 사항 커밋", "Commit changes")
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
        }
        layout.addView(titleTv)
        layout.addView(input)
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("커밋", "Commit"))
            .setView(layout)
            .setPositiveButton(getStringIfKorean("커밋", "Commit")) { _, _ ->
                val msg = input.text.toString().trim()
                if (msg.isEmpty()) {
                    Toast.makeText(this@GitActivity, getStringIfKorean("커밋 메시지를 입력하세요", "Enter a commit message"), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val r = git.commit(projectDir, msg)
                Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("커밋됨", "Committed") else r.output, Toast.LENGTH_SHORT).show()
                loadStatus()
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    // ============================================================
    // Log Tab
    // ============================================================
    private fun buildLogTab() {
        val commits = git.getLog(projectDir, 50)
        if (commits.isEmpty()) {
            contentContainer.addView(TextView(this).apply {
                text = getStringIfKorean("아직 커밋이 없습니다.", "No commits yet.")
                textSize = 13f
                setTextColor(StudioUi.color(StudioUi.TextSoft))
                setPadding(0, dp(10), 0, 0)
            })
            return
        }
        for (c in commits) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            row.addView(TextView(this).apply {
                text = c.hash
                textSize = 12f
                setTypeface(Typeface.MONOSPACE)
                setTextColor(StudioUi.color(StudioUi.Blue))
                layoutParams = LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(this).apply {
                text = "${c.date}  ${c.author}"
                textSize = 11f
                setTextColor(StudioUi.color(StudioUi.TextSoft))
                layoutParams = LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(this).apply {
                text = c.message
                textSize = 13f
                setTextColor(StudioUi.color(StudioUi.Text))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            contentContainer.addView(row)
        }
    }

    // ============================================================
    // Branches Tab
    // ============================================================
    private fun buildBranchesTab() {
        val branches = git.getBranches(projectDir)
        contentContainer.addView(TextView(this).apply {
            text = getStringIfKorean("로컬 브랜치", "Local Branches")
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
            setTextColor(StudioUi.color(StudioUi.Text))
        })
        for (b in branches) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            row.addView(TextView(this).apply {
                text = b
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setTextColor(StudioUi.color(StudioUi.Text))
            })
            row.addView(Button(this).apply {
                text = getStringIfKorean("체크아웃", "Checkout")
                textSize = 11f
                setPadding(dp(6), dp(2), dp(6), dp(2))
                setOnClickListener {
                    val r = git.checkout(projectDir, b)
                    Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("$b(으)로 전환됨", "Switched to $b") else r.output, Toast.LENGTH_SHORT).show()
                    loadStatus()
                }
            })
            contentContainer.addView(row)
        }
        contentContainer.addView(Button(this).apply {
            text = getStringIfKorean("새 브랜치 만들기…", "Create New Branch…")
            setOnClickListener {
                val input = EditText(this@GitActivity).apply {
                    hint = getStringIfKorean("브랜치 이름", "Branch name")
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }
                AlertDialog.Builder(this@GitActivity)
                    .setTitle(getStringIfKorean("브랜치 만들기", "Create Branch"))
                    .setView(input)
                    .setPositiveButton(getStringIfKorean("만들기", "Create")) { _, _ ->
                        val name = input.text.toString().trim()
                        if (name.isEmpty()) return@setPositiveButton
                        val r = git.createBranch(projectDir, name)
                        Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("$name 생성됨", "Created $name") else r.output, Toast.LENGTH_SHORT).show()
                        loadStatus()
                    }
                    .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                    .show()
            }
        })
    }

    // ============================================================
    // Remotes Tab
    // ============================================================
    private fun buildRemotesTab() {
        contentContainer.addView(TextView(this).apply {
            text = getStringIfKorean("원격", "Remotes")
            textSize = 15f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
            setTextColor(StudioUi.color(StudioUi.Text))
        })
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(Button(this).apply {
            text = getStringIfKorean("클론…", "Clone…")
            setOnClickListener { showCloneDialog() }
        })
        btnRow.addView(Button(this).apply {
            text = "Pull"
            setOnClickListener {
                val r = git.pull(projectDir)
                Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("Pull 완료", "Pulled") else r.output, Toast.LENGTH_SHORT).show()
                loadStatus()
            }
        })
        btnRow.addView(Button(this).apply {
            text = "Push"
            setOnClickListener {
                val r = git.push(projectDir)
                Toast.makeText(this@GitActivity, if (r.exitCode == 0) getStringIfKorean("Push 완료", "Pushed") else r.output, Toast.LENGTH_SHORT).show()
                loadStatus()
            }
        })
        contentContainer.addView(btnRow)
        contentContainer.addView(TextView(this).apply {
            text = getStringIfKorean("참고: 터미널에서 `git remote add`로 원격을 설정하세요.", "Note: Configure remotes via `git remote add` in Terminal.")
            textSize = 11f
            setTextColor(StudioUi.color(StudioUi.TextSoft))
            setPadding(0, dp(8), 0, 0)
        })
    }

    private fun showCloneDialog() {
        val urlInput = EditText(this).apply {
            hint = getStringIfKorean("저장소 URL (예: https://github.com/user/repo.git)", "Repository URL (e.g. https://github.com/user/repo.git)")
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val dirInput = EditText(this).apply {
            hint = getStringIfKorean("대상 디렉터리", "Destination directory")
            setText(projectDir.absolutePath)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(urlInput)
            addView(dirInput)
        }
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("저장소 클론", "Clone Repository"))
            .setView(layout)
            .setPositiveButton(getStringIfKorean("클론", "Clone")) { _, _ ->
                val url = urlInput.text.toString().trim()
                val dest = File(dirInput.text.toString().trim())
                if (url.isEmpty()) return@setPositiveButton
                thread(isDaemon = true) {
                    val r = ProcessBuilder("git", "clone", url, dest.absolutePath)
                        .redirectErrorStream(true).start()
                    val out = r.inputStream.bufferedReader().readText()
                    r.waitFor()
                    handler.post {
                        Toast.makeText(this@GitActivity, if (r.exitValue() == 0) getStringIfKorean("${dest}에 클론됨", "Cloned to $dest") else out.take(200), Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    // ============================================================
    // Diff Tab
    // ============================================================
    private fun buildDiffTab() {
        val status = git.getStatus(projectDir)
        val allFiles = status.modified + status.added + status.untracked
        if (allFiles.isEmpty()) {
            contentContainer.addView(TextView(this).apply {
                text = getStringIfKorean("Diff를 볼 변경 사항이 없습니다.", "No changes to diff.")
                textSize = 13f
                setTextColor(StudioUi.color(StudioUi.TextSoft))
                setPadding(0, dp(10), 0, 0)
            })
            return
        }
        contentContainer.addView(TextView(this).apply {
            text = getStringIfKorean("Diff를 볼 파일을 선택하세요", "Select a file to view diff")
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
            setTextColor(StudioUi.color(StudioUi.Text))
        })
        for (f in allFiles) {
            contentContainer.addView(Button(this).apply {
                text = f
                setAllCaps(false)
                setTextSize(13f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setOnClickListener {
                    val diff = git.getDiff(projectDir, f)
                    showDiffDialog(f, diff)
                }
            })
        }
    }

    private fun showDiffDialog(fileName: String, diff: String) {
        val scroll = ScrollView(this)
        val tv = TextView(this).apply {
            textSize = 12f
            setTypeface(Typeface.MONOSPACE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextColor(StudioUi.color(StudioUi.Text))
            setBackgroundColor(StudioUi.color(StudioUi.Surface))
        }
        tv.text = diff
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("변경 사항 — $fileName", "Diff — $fileName"))
            .setView(scroll)
            .setPositiveButton(getStringIfKorean("닫기", "Close"), null)
            .show()
    }

    private fun makeActionBtn(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }
    }

    companion object {
        fun start(context: Context, projectDir: String) {
            val intent = Intent(context, GitActivity::class.java)
            intent.putExtra("project_dir", projectDir)
            context.startActivity(intent)
        }
    }
}
