package com.aide.mobilestudio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class SupabaseCommunityActivity : AppCompatActivity() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var client: SupabaseCommunityClient
    private lateinit var roomsRow: LinearLayout
    private lateinit var messages: LinearLayout
    private lateinit var polls: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var attachStatus: TextView
    private lateinit var sendButton: Button
    private lateinit var joinButton: Button
    private lateinit var loginButton: Button

    // Attachment picker (modern Activity Result API; multiple URIs supported).
    private val attachLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != android.app.Activity.RESULT_OK || data == null) return@registerForActivityResult
            val uris = mutableListOf<Uri>()
            data.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
            } ?: data.data?.let { uris.add(it) }
            addAttachments(uris)
        }
    private var refreshJob: Job? = null
    private var selectedRoom: CommunityRoom? = null
    private var sending = false
    private var lengthToastShown = false
    private val pendingAttachments = mutableListOf<PickedAttachment>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = SupabaseCommunityClient(this)
        runCatching { intent?.data?.let { client.handleOAuthRedirect(it) } }
            .onSuccess { if (it == true) toast(getStringIfKorean("Google 로그인 성공", "Google sign-in succeeded")) }
            .onFailure { toast(it.message ?: getStringIfKorean("Google 로그인 실패", "Google login failed")) }
        setContentView(buildUi())
        refreshRooms()
        startAutoRefresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runCatching { intent.data?.let { client.handleOAuthRedirect(it) } }
            .onSuccess {
                if (it == true) {
                    toast(getStringIfKorean("Google 로그인 성공", "Google sign-in succeeded"))
                    refreshRooms()
                }
            }
            .onFailure { toast(it.message ?: getStringIfKorean("Google 로그인 실패", "Google login failed")) }
    }

    override fun onDestroy() {
        refreshJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildUi(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = StudioUi.gradient(this@SupabaseCommunityActivity, "#08111E", "#12151C")
        addView(topBar(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)))
        addView(TextView(this@SupabaseCommunityActivity).apply {
            text = getStringIfKorean("커뮤니티 방을 선택하고 메시지를 주고받으세요.", "Select a community room and exchange messages.")
            textSize = 12f
            setTextColor(c("#8B949E"))
            setPadding(dp(14), dp(8), dp(14), dp(6))
        })
        addView(roomStrip(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(92)))
        scroll = ScrollView(this@SupabaseCommunityActivity).apply {
            messages = LinearLayout(this@SupabaseCommunityActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            addView(messages)
        }
        addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        polls = LinearLayout(this@SupabaseCommunityActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        addView(polls, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        attachStatus = TextView(this@SupabaseCommunityActivity).apply {
            textSize = 11f
            setTextColor(c("#8E99AC"))
            setPadding(dp(12), 0, dp(12), 0)
        }
        addView(attachStatus)
        addView(composer(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(82)))
    }

    private fun topBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        background = StudioUi.gradient(this@SupabaseCommunityActivity, "#232D3B", "#12161F")
        addView(Button(this@SupabaseCommunityActivity).apply {
            text = "←"
            studioButton(fill = "#12161F", text = StudioUi.Text, accent = StudioUi.Border)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(42), dp(40)))
        addView(TextView(this@SupabaseCommunityActivity).apply {
            text = "◆ Community"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(c("#E6EDF3"))
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(dp(124), ViewGroup.LayoutParams.WRAP_CONTENT))
        status = TextView(this@SupabaseCommunityActivity).apply {
            text = if (client.signedIn) getStringIfKorean("온라인", "Online") else getStringIfKorean("로그인", "Login")
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(c("#46C07D"))
        }
        addView(status, LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(HorizontalScrollView(this@SupabaseCommunityActivity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(LinearLayout(this@SupabaseCommunityActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                loginButton = Button(this@SupabaseCommunityActivity).apply {
                    text = if (client.signedIn) getStringIfKorean("내 계정", "Me") else "Google"
                    textSize = 11f
                    studioButton(fill = "#202A38", text = StudioUi.Text, accent = StudioUi.Blue)
                    setOnClickListener { showAccountDialog() }
                }
                addView(loginButton, LinearLayout.LayoutParams(dp(78), dp(40)))
                joinButton = Button(this@SupabaseCommunityActivity).apply {
                    text = getStringIfKorean("참여", "Join")
                    textSize = 11f
                    studioButton(fill = "#123323", text = StudioUi.Green, accent = StudioUi.Green)
                    setOnClickListener { toggleJoinLeave() }
                }
                addView(joinButton, LinearLayout.LayoutParams(dp(66), dp(40)))
                addView(Button(this@SupabaseCommunityActivity).apply {
                    text = "+"
                    studioButton(fill = "#1F3A5F", text = StudioUi.Text, accent = StudioUi.Blue)
                    setOnClickListener { showCreateRoomDialog() }
                }, LinearLayout.LayoutParams(dp(44), dp(40)))
                addView(Button(this@SupabaseCommunityActivity).apply {
                    text = "ǥ"
                    textSize = 10f
                    studioButton(fill = "#332848", text = StudioUi.Text, accent = StudioUi.Purple)
                    setOnClickListener { showCreatePollDialog() }
                }, LinearLayout.LayoutParams(dp(58), dp(40)))
                addView(Button(this@SupabaseCommunityActivity).apply {
                    text = "SQL"
                    studioButton(fill = "#2A2416", text = StudioUi.Amber, accent = StudioUi.Amber)
                    setOnClickListener { showSqlDialog() }
                }, LinearLayout.LayoutParams(dp(56), dp(40)))
            })
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
    }

    private fun roomStrip(): View = HorizontalScrollView(this).apply {
        setBackgroundColor(c(StudioUi.Ink))
        roomsRow = LinearLayout(this@SupabaseCommunityActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(4), dp(10), dp(8))
        }
        addView(roomsRow)
    }

    private fun composer(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(8))
        background = StudioUi.gradient(this@SupabaseCommunityActivity, "#232D3B", "#12161F")
        addView(Button(this@SupabaseCommunityActivity).apply {
            text = "+"
            studioButton(fill = "#202A38", text = StudioUi.Text, accent = StudioUi.Border)
            setOnClickListener { pickAttachments() }
        }, LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.MATCH_PARENT))
        input = EditText(this@SupabaseCommunityActivity).apply {
            hint = getStringIfKorean("1000자 이내로 입력...", "Type up to 1000 characters...")
            minLines = 1
            maxLines = 3
            textSize = 14f
            setTextColor(c(StudioUi.Text))
            setHintTextColor(c(StudioUi.Muted))
            background = StudioUi.rounded(this@SupabaseCommunityActivity, fill = "#12151C", stroke = "#2F3B4D", radiusDp = 18)
            setPadding(dp(10), 0, dp(10), 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if ((s?.length ?: 0) > SupabaseCommunityClient.MAX_MESSAGE_CHARS && !lengthToastShown) {
                        lengthToastShown = true
                        toast(getStringIfKorean("메시지는 최대 1000자까지 입력할 수 있습니다.", "Messages are limited to 1000 characters."))
                    }
                    if ((s?.length ?: 0) <= SupabaseCommunityClient.MAX_MESSAGE_CHARS) lengthToastShown = false
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            leftMargin = dp(6)
            rightMargin = dp(6)
        })
        sendButton = Button(this@SupabaseCommunityActivity).apply {
            text = getStringIfKorean("보내기", "Send")
            studioButton(fill = "#1F3A5F", text = StudioUi.Text, accent = StudioUi.Blue)
            setOnClickListener { sendMessage() }
        }
        addView(sendButton, LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showAccountDialog() {
        if (!client.signedIn) {
            val loginView = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(4), dp(8), 0)
                addView(TextView(this@SupabaseCommunityActivity).apply {
                    text = "G"
                    gravity = Gravity.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = 18f
                    setTextColor(c("#4285F4"))
                    background = StudioUi.rounded(this@SupabaseCommunityActivity, fill = "#FFFFFF", stroke = "#DADCE0", radiusDp = 22)
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(TextView(this@SupabaseCommunityActivity).apply {
                    text = getStringIfKorean("로그인", "Sign in")
                    textSize = 20f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(c(StudioUi.Text))
                    setPadding(0, dp(14), 0, dp(4))
                })
                addView(TextView(this@SupabaseCommunityActivity).apply {
                    text = getStringIfKorean("Google 계정으로 로그인하면 MobileStudio Community를 이용할 수 있습니다.", "Sign in with Google to use MobileStudio Community.")
                    textSize = 13f
                    setTextColor(c(StudioUi.TextSoft))
                })
                addView(TextView(this@SupabaseCommunityActivity).apply {
                    text = getStringIfKorean("참고: Supabase Auth > URL Configuration에 mobilestudio://community-auth를 Redirect URL로 추가하세요.", "Note: add mobilestudio://community-auth as a Redirect URL in Supabase Auth > URL Configuration.")
                    textSize = 12f
                    setTextColor(c(StudioUi.Muted))
                    setPadding(0, dp(12), 0, 0)
                })
            }
            AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("Google 로그인", "Google sign-in"))
                .setView(loginView)
                .setPositiveButton(getStringIfKorean("Google 로그인", "Google sign-in")) { _, _ -> openGoogleLogin() }
                .setNeutralButton(getStringIfKorean("Supabase 설정", "Supabase setup")) { _, _ -> showSetupDialog() }
                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                .show()
            return
        }
        val inputName = EditText(this).apply {
            hint = getStringIfKorean("닉네임", "nickname")
            setText(client.displayName)
        }
        AlertDialog.Builder(this)
            .setTitle(client.userEmail.ifBlank { getStringIfKorean("내 계정", "My account") })
            .setView(inputName)
            .setPositiveButton(getStringIfKorean("저장", "Save")) { _, _ ->
                client.saveNickname(inputName.text.toString())
                refreshRooms()
            }
            .setNeutralButton(getStringIfKorean("로그아웃", "Sign out")) { _, _ ->
                client.signOut()
                selectedRoom = null
                refreshRooms()
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun openGoogleLogin() {
        loginButton.isEnabled = false
        statusText(getStringIfKorean("확인 중", "Checking"))
        scope.launch {
            val setupError = withContext(Dispatchers.IO) {
                runCatching { client.googleProviderSetupErrorOrNull() }
                    .getOrElse { it.message ?: "Google login setup check failed." }
            }
            loginButton.isEnabled = true
            statusText(if (client.signedIn) getStringIfKorean("온라인", "Online") else getStringIfKorean("로그인", "Login"))
            if (setupError != null) {
                AlertDialog.Builder(this@SupabaseCommunityActivity)
                    .setTitle(getStringIfKorean("Google 로그인 설정 필요", "Google sign-in setup needed"))
                    .setMessage(setupError)
                    .setPositiveButton(getStringIfKorean("Supabase 설정", "Supabase setup")) { _, _ -> showSetupDialog() }
                    .setNeutralButton(getStringIfKorean("SQL 안내", "SQL guide")) { _, _ -> showSqlDialog() }
                    .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                    .show()
                return@launch
            }
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(client.googleSignInUrl())))
            }.onFailure {
                toast(it.message ?: getStringIfKorean("브라우저를 열 수 없습니다", "Cannot open browser"))
            }
        }
    }

    private fun showSetupDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        val url = EditText(this).apply {
            hint = "https://xxxx.supabase.co"
            setText(client.projectUrl)
        }
        val key = EditText(this).apply {
            hint = "anon public key"
            setText(client.anonKey)
        }
        val name = EditText(this).apply {
            hint = getStringIfKorean("닉네임", "nickname")
            setText(client.displayName)
        }
        box.addView(label(getStringIfKorean("프로젝트 URL", "Project URL"))); box.addView(url)
        box.addView(label("Anon public key")); box.addView(key)
        box.addView(label(getStringIfKorean("표시 이름", "Display name"))); box.addView(name)
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("Supabase 커뮤니티 설정", "Supabase Community Setup"))
            .setMessage(getStringIfKorean("service_role/secret key는 입력하지 마세요. Google 로그인에는 Supabase Auth의 Google Provider와 Redirect URL 설정이 필요합니다.", "Do not enter the service_role/secret key. Google sign-in needs the Google Provider and Redirect URL configured in Supabase Auth."))
            .setView(box)
            .setPositiveButton(getStringIfKorean("저장", "Save")) { _, _ ->
                runCatching { client.saveConfig(url.text.toString(), key.text.toString(), name.text.toString()) }
                    .onSuccess {
                        toast(getStringIfKorean("Supabase 설정을 저장했습니다.", "Supabase settings saved."))
                        refreshRooms()
                    }
                    .onFailure { toast(it.message ?: getStringIfKorean("잘못된 Supabase 설정입니다", "Invalid Supabase settings")) }
            }
            .setNeutralButton("SQL") { _, _ -> showSqlDialog() }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun showSqlDialog() {
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("Supabase SQL 편집기에서 실행하세요", "Run this in Supabase SQL Editor"))
            .setMessage(
                getStringIfKorean("1) Supabase SQL Editor에서 SQL을 실행하세요.\n", "1) Run the SQL in the Supabase SQL Editor.\n") +
                    getStringIfKorean("2) Auth > Providers에서 Google을 활성화하세요.\n", "2) Enable Google under Auth > Providers.\n") +
                    getStringIfKorean("3) Auth > URL Configuration > Redirect URLs에 ${SupabaseCommunityClient.OAUTH_REDIRECT_URI}를 추가하세요.\n\n", "3) Add ${SupabaseCommunityClient.OAUTH_REDIRECT_URI} under Auth > URL Configuration > Redirect URLs.\n\n") +
                    SupabaseCommunityClient.setupSql
            )
            .setPositiveButton(getStringIfKorean("복사", "Copy")) { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MobileStudio Community SQL", SupabaseCommunityClient.setupSql))
                toast(getStringIfKorean("SQL을 복사했습니다", "SQL copied"))
            }
            .setNegativeButton(getStringIfKorean("닫기", "Close"), null)
            .show()
    }

    private fun showCreateRoomDialog() {
        if (!client.signedIn) {
            showAccountDialog()
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        val name = EditText(this).apply { hint = getStringIfKorean("방 이름", "Room name") }
        val desc = EditText(this).apply { hint = "" }
        box.addView(label(getStringIfKorean("이름", "Name"))); box.addView(name)
        box.addView(label(getStringIfKorean("설명", "Description"))); box.addView(desc)
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("방 만들기", "Create room"))
            .setView(box)
            .setPositiveButton(getStringIfKorean("만들기", "Create")) { _, _ ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { client.createRoom(name.text.toString(), desc.text.toString()) }
                    }
                    result.onSuccess {
                        selectedRoom = it
                        refreshRooms()
                    }.onFailure { toast(it.message ?: getStringIfKorean("방 만들기 실패", "Room create failed")) }
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun startAutoRefresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            while (true) {
                delay(20_000)
                if (!sending) refreshCurrent(silent = true)
            }
        }
    }

    private fun refreshRooms() {
        loginButton.text = if (client.signedIn) getStringIfKorean("내 계정", "Me") else "Google"
        statusText(if (client.signedIn) getStringIfKorean("온라인", "Online") else getStringIfKorean("로그인", "Login"))
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.fetchRooms() } }
            result.onSuccess { rooms ->
                renderRooms(rooms)
                val next = selectedRoom?.let { current -> rooms.firstOrNull { it.id == current.id } }
                    ?: rooms.firstOrNull { it.joined }
                    ?: rooms.firstOrNull()
                selectedRoom = next
                renderRoomState(next)
                refreshCurrent()
            }.onFailure {
                roomsRow.removeAllViews()
                renderInfo(getStringIfKorean("방 목록 불러오기 실패: ${it.message}", "Failed to load rooms: ${it.message}"))
            }
        }
    }

    private fun renderRooms(rooms: List<CommunityRoom>) {
        roomsRow.removeAllViews()
        if (rooms.isEmpty()) {
            roomsRow.addView(label(getStringIfKorean("방이 없습니다. + 버튼으로 만드세요.", "No rooms yet. Create one with +.")))
            return
        }
        rooms.forEach { room ->
            roomsRow.addView(Button(this).apply {
                text = "${room.name}\n${room.memberCount}"
                textSize = 11f
                setAllCaps(false)
                isEnabled = !room.banned
                setTextColor(c(if (room.id == selectedRoom?.id) "#46C07D" else "#E6EDF3"))
                background = StudioUi.ripple(
                    this@SupabaseCommunityActivity,
                    StudioUi.rounded(
                        this@SupabaseCommunityActivity,
                        fill = if (room.id == selectedRoom?.id) "#163A2A" else "#232D3B",
                        stroke = if (room.id == selectedRoom?.id) StudioUi.Green else StudioUi.Border,
                        radiusDp = 18
                    )
                )
                StudioUi.touchLift(this)
                setOnClickListener {
                    selectedRoom = room
                    renderRoomState(room)
                    refreshCurrent()
                }
            }, LinearLayout.LayoutParams(dp(132), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                rightMargin = dp(6)
            })
        }
    }

    private fun renderRoomState(room: CommunityRoom?) {
        if (room == null) {
            renderInfo(getStringIfKorean("방을 선택하세요.", "Select a room."))
            return
        }
        statusText(if (room.joined) room.role ?: getStringIfKorean("멤버", "member") else getStringIfKorean("미참여", "Not joined"))
        if (!::joinButton.isInitialized) return
        joinButton.text = when {
            room.banned -> getStringIfKorean("차단됨", "Banned")
            room.joined -> getStringIfKorean("나가기", "Leave")
            else -> getStringIfKorean("참여", "Join")
        }
        joinButton.isEnabled = !room.banned && client.signedIn
    }

    private fun refreshCurrent(silent: Boolean = false) {
        val room = selectedRoom ?: return
        if (!silent) statusText(getStringIfKorean("불러오는 중", "Loading"))
        scope.launch {
            val messageResult = withContext(Dispatchers.IO) {
                runCatching { if (room.joined) client.fetchMessages(room.id) else emptyList() }
            }
            messageResult.onSuccess { list ->
                messages.removeAllViews()
                if (!client.signedIn) {
                    renderInfo(getStringIfKorean("Google 로그인이 필요합니다.", "Google sign-in is required."))
                } else if (!room.joined) {
                    renderInfo(getStringIfKorean("${room.name}에 참여하려면 Join을 누르세요.", "Press Join to enter ${room.name}."))
                } else if (list.isEmpty()) {
                    renderInfo(getStringIfKorean("메시지가 없습니다. 첫 메시지를 보내세요.", "No messages yet. Send the first one."))
                } else {
                    list.forEach { messages.addView(messageBubble(it, room)) }
                }
                statusText(if (room.joined) getStringIfKorean("온라인", "Online") else getStringIfKorean("참여", "Join"))
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }.onFailure {
                statusText(getStringIfKorean("오류", "Error"))
                renderInfo(getStringIfKorean("메시지 불러오기 실패: ${it.message}", "Failed to load messages: ${it.message}"))
            }
            refreshPolls(room)
        }
    }

    private fun refreshPolls(room: CommunityRoom) {
        polls.removeAllViews()
        if (!room.joined) return
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.fetchPolls(room.id) } }
            result.onSuccess { list ->
                polls.removeAllViews()
                list.take(2).forEach { polls.addView(pollCard(it)) }
            }
        }
    }

    private fun toggleJoinLeave() {
        val room = selectedRoom ?: return
        if (!client.signedIn) {
            showAccountDialog()
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (room.joined) client.leaveRoom(room.id) else client.joinRoom(room.id)
                }
            }
            result.onSuccess { refreshRooms() }
                .onFailure { toast(it.message ?: getStringIfKorean("작업 실패", "Action failed")) }
        }
    }

    private fun sendMessage() {
        val room = selectedRoom ?: return
        val text = input.text.toString().trim()
        if (text.isBlank() && pendingAttachments.isEmpty()) return
        if (text.length > SupabaseCommunityClient.MAX_MESSAGE_CHARS) {
            toast(getStringIfKorean("메시지는 최대 1000자까지 입력할 수 있습니다.", "Messages are limited to 1000 characters."))
            return
        }
        if (!client.signedIn || !room.joined) {
            toast(getStringIfKorean("Google 로그인 후 방에 참여해야 메시지를 보낼 수 있습니다.", "Sign in with Google and join the room to send messages."))
            return
        }
        if (sending) return
        statusText(getStringIfKorean("보내는 중", "Sending"))
        sending = true
        sendButton.isEnabled = false
        val attachments = pendingAttachments.toList()
        scope.launch {
            val result = try {
                val uploaded = withContext(Dispatchers.IO) {
                    attachments.mapIndexed { index, attachment ->
                        client.uploadAttachment(attachment.uri, attachment.name, attachment.mime, attachment.size) { sent, total ->
                            val percent = if (total > 0) ((sent * 100) / total).coerceIn(0, 100) else 0
                            runOnUiThread { statusText(getStringIfKorean("업로드 ${index + 1}/${attachments.size} $percent%", "Upload ${index + 1}/${attachments.size} $percent%")) }
                        }
                    }
                }
                withContext(Dispatchers.IO) {
                    client.sendMessage(room.id, text.ifBlank { getStringIfKorean("첨부 파일", "Attachment") }, uploaded)
                }
                Result.success(Unit)
            } catch (failure: Throwable) {
                Result.failure(failure)
            }
            result.onSuccess {
                input.text.clear()
                pendingAttachments.clear()
                updateAttachmentStatus()
                refreshCurrent()
            }.onFailure {
                statusText(getStringIfKorean("오류", "Error"))
                toast(it.message ?: getStringIfKorean("보내기 실패", "Send failed"))
            }
            sending = false
            sendButton.isEnabled = true
        }
    }

    private fun showCreatePollDialog() {
        val room = selectedRoom ?: return
        if (!client.signedIn || room.role !in setOf("owner", "admin")) {
            toast("관리자 또는 방장만 투표를 만들 수 있습니다.")
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        val question = EditText(this).apply { hint = "질문을 입력하세요" }
        val optionInputs = (1..5).map { index -> EditText(this).apply { hint = "׸ $index" } }
        val durations = listOf(5 to "5분", 10 to "10분", 30 to "30분", 60 to "1시간", 300 to "5시간", 1440 to "1일", 4320 to "3일")
        var selectedDuration = 60
        box.addView(label(getStringIfKorean("질문", "Question"))); box.addView(question)
        optionInputs.forEach { box.addView(it) }
        val durationRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            durations.take(4).forEach { duration ->
                addView(Button(this@SupabaseCommunityActivity).apply {
                    text = duration.second
                    setOnClickListener {
                        selectedDuration = duration.first
                        toast("${duration.second} 선택됨")
                    }
                }, LinearLayout.LayoutParams(0, dp(42), 1f))
            }
        }
        box.addView(durationRow)
        AlertDialog.Builder(this)
            .setTitle("투표 만들기")
            .setView(box)
            .setPositiveButton(getStringIfKorean("만들기", "Create")) { _, _ ->
                val options = optionInputs.map { it.text.toString().trim() }.filter { it.isNotBlank() }.distinct().take(5)
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { client.createPoll(room.id, question.text.toString(), options, selectedDuration) }
                    }
                    result.onSuccess { refreshPolls(room) }
                        .onFailure { toast(it.message ?: getStringIfKorean("투표 만들기 실패", "Poll create failed")) }
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun pollCard(poll: CommunityPoll): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = StudioUi.rounded(this@SupabaseCommunityActivity, fill = "#232D3B", stroke = "#2F3B4D", radiusDp = 18)
        val winner = poll.options.maxByOrNull { it.votes }
        addView(TextView(this@SupabaseCommunityActivity).apply {
            text = if (poll.closed) "투표 종료 · ${poll.question}" else "투표 중 · ${poll.question}"
            setTextColor(c("#E6EDF3"))
            typeface = Typeface.DEFAULT_BOLD
            textSize = 13f
        })
        poll.options.forEach { option ->
            addView(Button(this@SupabaseCommunityActivity).apply {
                text = "${option.text}  ${option.votes}" + if (poll.myVoteOptionId == option.id) " ✓" else ""
                setAllCaps(false)
                isEnabled = !poll.closed && poll.myVoteOptionId == null
                setOnClickListener {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { client.vote(poll.id, option.id) } }
                        result.onSuccess { selectedRoom?.let { refreshPolls(it) } }
                            .onFailure { toast("이미 다른 옵션에 투표했습니다.") }
                    }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
        }
        if (poll.closed && winner != null) {
            addView(TextView(this@SupabaseCommunityActivity).apply {
                text = ": ${winner.text} (${winner.votes})"
                setTextColor(c("#46C07D"))
                textSize = 12f
            })
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        }
    }

    private fun pickAttachments() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(
                "application/zip", "text/*", "application/json", "application/xml",
                "image/jpeg", "image/png", "image/webp", "application/octet-stream"
            ))
        }
        @Suppress("DEPRECATION")
        attachLauncher.launch(intent)
    }

    private fun addAttachments(uris: List<Uri>) {
        uris.forEach { uri ->
            if (pendingAttachments.size >= SupabaseCommunityClient.MAX_ATTACHMENTS) {
                toast(getStringIfKorean("첨부는 최대 ${SupabaseCommunityClient.MAX_ATTACHMENTS}개까지 가능합니다.", "You can attach up to ${SupabaseCommunityClient.MAX_ATTACHMENTS} files."))
                return@forEach
            }
            val picked = describe(uri)
            val ext = picked.name.substringAfterLast('.', "").lowercase(Locale.US)
            when {
                picked.size <= 0L -> toast(getStringIfKorean("빈 파일은 첨부할 수 없습니다: ${picked.name}", "Cannot attach an empty file: ${picked.name}"))
                picked.size > SupabaseCommunityClient.MAX_TOTAL_BYTES -> toast(getStringIfKorean("파일이 너무 큽니다: ${picked.name}", "File is too large: ${picked.name}"))
                ext !in SupabaseCommunityClient.ALLOWED_EXTENSIONS -> toast(getStringIfKorean("지원하지 않는 파일 형식입니다: ${picked.name}", "Unsupported file type: ${picked.name}"))
                pendingAttachments.any { it.name == picked.name && it.size == picked.size } -> toast(getStringIfKorean("이미 첨부된 파일입니다: ${picked.name}", "Already attached: ${picked.name}"))
                else -> pendingAttachments.add(picked)
            }
        }
        val total = pendingAttachments.sumOf { it.size.coerceAtLeast(0L) }
        if (total > SupabaseCommunityClient.MAX_TOTAL_BYTES) {
            pendingAttachments.clear()
            toast(getStringIfKorean("첨부 파일 총량은 300MB를 초과할 수 없습니다.", "Total attachments cannot exceed 300MB."))
        }
        updateAttachmentStatus()
    }

    private fun describe(uri: Uri): PickedAttachment {
        var name = "attachment.bin"
        var size = -1L
        contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
                if (sizeIndex >= 0) size = cursor.getLong(sizeIndex)
            }
        }
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        return PickedAttachment(uri, name, size, mime)
    }

    private fun updateAttachmentStatus() {
        val totalMb = pendingAttachments.sumOf { it.size.coerceAtLeast(0L) } / 1024 / 1024
        attachStatus.text = if (pendingAttachments.isEmpty()) "" else
            getStringIfKorean("${pendingAttachments.size}/5개 파일 · ${totalMb}MB / 300MB · ${pendingAttachments.joinToString { it.name }}", "${pendingAttachments.size}/5 files · ${totalMb}MB / 300MB · ${pendingAttachments.joinToString { it.name }}")
    }

    private fun messageBubble(message: CommunityMessage, room: CommunityRoom): View {
        val mine = message.userId == client.userId
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (mine) Gravity.END else Gravity.START
            setPadding(dp(12), dp(8), dp(12), dp(8))
            val bubble = LinearLayout(this@SupabaseCommunityActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = StudioUi.rounded(
                    this@SupabaseCommunityActivity,
                    fill = if (mine) "#1F8B4C" else "#F8FAFC",
                    stroke = if (mine) "#2EA043" else "#D0D7DE",
                    radiusDp = 18
                )
                addView(TextView(this@SupabaseCommunityActivity).apply {
                    text = "${message.author}  ${message.createdAt.take(16).replace('T', ' ')}"
                    textSize = 11f
                    setTextColor(c(if (mine) "#DFFFE8" else "#57606A"))
                    typeface = Typeface.DEFAULT_BOLD
                })
                val bodyView = TextView(this@SupabaseCommunityActivity).apply {
                    text = message.body
                    textSize = 14f
                    setTextColor(c(if (mine) "#FFFFFF" else "#24292F"))
                    setPadding(0, dp(4), 0, dp(4))
                }
                addView(bodyView)
                val translatedLabel = TextView(this@SupabaseCommunityActivity).apply {
                    text = ""
                    textSize = 10f
                    setTextColor(c(if (mine) "#DFFFE8" else "#6E7781"))
                    visibility = View.GONE
                }
                addView(translatedLabel)
                message.attachments.forEach { attachment ->
                    addView(TextView(this@SupabaseCommunityActivity).apply {
                        text = "▸ ${attachment.name}  ${attachment.size / 1024 / 1024}MB"
                        textSize = 12f
                        setTextColor(c(if (mine) "#DFFFE8" else "#0969DA"))
                        setPadding(0, dp(2), 0, 0)
                        setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(attachment.url))) }
                    })
                }
                addView(LinearLayout(this@SupabaseCommunityActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    addView(TextView(this@SupabaseCommunityActivity).apply {
                        text = ""
                        textSize = 11f
                        setTextColor(c(if (mine) "#DFFFE8" else "#0969DA"))
                        setPadding(dp(8), dp(4), dp(8), 0)
                        setOnClickListener {
                            bodyView.text = translateMessageForUi(message.body)
                            translatedLabel.visibility = View.VISIBLE
                        }
                    })
                    if (mine || room.role in setOf("owner", "admin")) {
                        addView(TextView(this@SupabaseCommunityActivity).apply {
                            text = ""
                            textSize = 11f
                            setTextColor(c(if (mine) "#FFDAD6" else "#CF222E"))
                            setPadding(dp(8), dp(4), dp(8), 0)
                            setOnClickListener { confirmDeleteMessage(message) }
                        })
                    }
                })
                if (room.role in setOf("owner", "admin") && message.userId != client.userId) {
                    setOnLongClickListener {
                        showModerationDialog(room, message)
                        true
                    }
                }
            }
            addView(bubble, LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.78f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }
    private fun translateMessageForUi(body: String): String {
        return body
            .replace(":)", "☺")
            .replace(":(", "☹")
            .replace("<3", "♥")
            .replace("lol", "ㅎㅎ", ignoreCase = true)
            .replace("hello", "안녕", ignoreCase = true)
            .replace("thanks", "고마워", ignoreCase = true)
    }

    private fun confirmDeleteMessage(message: CommunityMessage) {
        AlertDialog.Builder(this)
            .setTitle("삭제")
            .setMessage("이 메시지를 삭제할까요?")
            .setPositiveButton("삭제") { _, _ ->
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { client.deleteMessage(message.id) } }
                        .onSuccess { refreshCurrent(silent = true) }
                        .onFailure { toast(it.message ?: getStringIfKorean("삭제 실패", "Delete failed")) }
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showModerationDialog(room: CommunityRoom, message: CommunityMessage) {
        val actions = arrayOf("관리자로 승격", "강퇴", "차단")
        AlertDialog.Builder(this)
            .setTitle(message.author)
            .setItems(actions) { _, which ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            when (which) {
                                0 -> client.setMemberRole(room.id, message.userId, "admin")
                                1 -> client.kickUser(room.id, message.userId)
                                2 -> client.banUser(room.id, message.userId)
                            }
                        }
                    }
                    result.onSuccess { refreshCurrent() }
                        .onFailure { toast(it.message ?: getStringIfKorean("관리 작업 실패", "Moderation failed")) }
                }
            }
            .show()
    }

    private fun renderInfo(text: String) {
        // Auto-refresh completions can land after onDestroy/recreate races.
        if (!::messages.isInitialized) return
        messages.removeAllViews()
        messages.addView(TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(c("#8B949E"))
            setPadding(dp(10), dp(14), dp(10), dp(14))
        })
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(c("#8B949E"))
        textSize = 12f
        setPadding(0, dp(8), 0, 0)
    }

    private fun statusText(text: String) {
        if (::status.isInitialized) status.text = text
    }

    private fun c(hex: String): Int = Color.parseColor(hex)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private data class PickedAttachment(val uri: Uri, val name: String, val size: Long, val mime: String)

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, SupabaseCommunityActivity::class.java))
        }
    }
}
