package kr.jamsuham.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.cloud.FeedbackDesk
import kr.jamsuham.core.cloud.FeedbackItem
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 건의·문의 (클라우드 3.13.0). 웹과 연결한 폰은 사진과 함께 보내고 답을 본다. 연결하지 않았거나 이용이 정지됐으면 메일로.
 * 무엇을 보내고 무엇이 바뀌었는지는 core 의 [FeedbackDesk] 가 정하고 여기서는 그 모습을 그린다 ([render]). 쓰던 것은 [Draft] 에 있다.
 */
class FeedbackActivity : BaseActivity() {
    private lateinit var ui: Ui
    /** 쓰는 칸, 또는 메일로 보내라는 칸 */
    private lateinit var top: LinearLayout
    private lateinit var sent: View
    private lateinit var note: TextView
    private lateinit var retry: View
    private lateinit var list: LinearLayout
    private var desk: FeedbackDesk? = null
    private var form: Form? = null
    /** [top] 에 보이는 메일 안내 */
    private var mail: String? = null
    private val rows = HashMap<String, Row>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) return // 약관에 아직 동의하지 않았다 → 첫 화면으로
        ui = Ui(this)
        val root = ui.vertical()
        val header = ui.horizontal()
        header.addView(ui.button("←", "ghost") { finish() }, ui.lp(ui.dp(48), ui.dp(44)))
        header.addView(ui.title(tr("건의·문의", "Feedback")), ui.lp(0, Ui.WRAP, 1f))
        root.addView(header)

        val body = ui.vertical()
        top = ui.vertical()
        body.addView(top)
        list = ui.vertical()
        note = ui.hint("")
        retry = ui.button(tr("다시 받기", "Retry")) { CloudHub.feedback?.load() }
        sent = ui.vertical().apply {
            addView(ui.label(tr("보낸 것", "Sent")))
            addView(note)
            addView(retry, ui.gap(6))
            addView(list)
        }
        body.addView(sent)
        val scroll = ScrollView(this).apply {
            addView(body)
            // 안드로이드 8 은 화면을 열면 첫 글 칸에 초점을 줘서 키보드가 뜬다
            if (Build.VERSION.SDK_INT < 28) {
                descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                isFocusableInTouchMode = true
                defaultFocusHighlightEnabled = false
            }
        }
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f).apply { topMargin = ui.dp(8) })
        setupWindow(root, ui.p)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        CloudHub.onFeedback = ::render
        CloudHub.feedback?.load()
        render()
    }

    override fun onPause() {
        CloudHub.onFeedback = null
        CloudHub.feedback?.let { draftOf(it).save() }
        super.onPause()
    }

    private fun render() {
        val now = CloudHub.feedback
        val why = when {
            now == null -> tr("웹과 연결하면 여기서 사진과 함께 보내고 답을 볼 수 있습니다. 지금은 메일로 보낼 수 있습니다.", "Link this phone with the web to send photos and read replies here. For now, you can send an email.")
            now.unsupported -> tr("웹이 아직 여기서 보내는 것을 지원하지 않습니다. 지금은 메일로 보낼 수 있습니다.", "The web doesn't support sending from here yet. For now, you can send an email.")
            CloudHub.suspended -> tr("이용이 정지된 동안에는 여기서 보낼 수 없습니다. 하실 말씀은 메일로 보내 주세요.", "You can't send from here while your access is suspended. Please email us instead.")
            else -> null
        }
        if (now !== desk) {
            rows.clear()
            list.removeAllViews()
        }
        if (now !== desk || why != mail || top.childCount == 0) {
            desk = now
            mail = why
            form = if (now != null && why == null) Form(now, draftOf(now)) else null
            top.removeAllViews()
            top.addView(form?.card ?: mailCard(why.orEmpty()))
        }
        form?.draw()
        sent.show(now != null && !now.unsupported)
        if (now != null) drawSent(now, draftOf(now))
    }

    private fun drawSent(desk: FeedbackDesk, draft: Draft) {
        val items = desk.items
        note.setTextIfChanged(desk.problem ?: if (items == null) tr("불러오는 중…", "Loading…") else tr("아직 보낸 것이 없습니다.", "Nothing sent yet."))
        note.setTextColor(if (desk.problem != null) ui.p.err else ui.p.muted)
        note.show(desk.problem != null || items.isNullOrEmpty())
        retry.show(desk.problem != null)
        if (items == null) return
        val ids = items.map { it.id }
        draft.adds.keys.retainAll(ids.toSet())
        for (gone in rows.keys - ids.toSet()) list.removeView(rows.remove(gone)?.root)
        // 있던 칸은 떼었다 붙이지 않는다 (쓰던 글 칸의 커서와 키보드가 사라진다)
        items.forEachIndexed { at, item ->
            val row = rows.getOrPut(item.id) { Row(desk, draft, item) }
            if (row.root.parent == null) list.addView(row.root, at, ui.gap(8))
            row.draw(item)
        }
        items.firstOrNull { it.unread && rows[it.id]?.open == true }?.let { desk.seen(it.id) }
    }

    private fun mailCard(why: String) = ui.card().apply {
        addView(ui.text(why, 14f))
        addView(ui.button(tr("메일로 보내기", "Send by email"), "primary") {
            val text = CloudHub.feedback?.let { draftOf(it).text }.orEmpty()
            Reports.send(
                this@FeedbackActivity, tr("[잠수크래프트] 건의·문의", "[Jamsucraft] Feedback"), text + "\n\n\n---\n" + about(this@FeedbackActivity), tr("건의·문의", "Feedback"),
                tr("메일 앱이 없습니다. 아래 주소로 보내 주세요:", "No mail app found. Please write to:"),
            )
        }, ui.gap(12).apply { height = ui.dp(44) })
    }

    /** 새로 쓰는 칸 */
    private inner class Form(private val desk: FeedbackDesk, private val draft: Draft) {
        val card = ui.card()
        private val chips = FeedbackItem.KINDS.associateWith { kind ->
            ui.chip(FeedbackItem.kindName(kind)) {
                draft.kind = kind
                draft.problem = ""
                draw()
            }
        }
        private val area = longInput(tr("있으면 좋겠는 것, 잘 안 되는 것, 궁금한 것을 적어 주세요", "Tell us what you would like, what is not working, or what you want to know"), 4) {
            draft.text = it
            if (draft.problem.isNotEmpty()) {
                draft.problem = ""
                draw()
            }
        }
        private val pick = ui.button(tr("사진 붙이기", "Add photos")) { pickPhotos() }
        private val shots = ui.horizontal()
        private val problem = ui.text("", 13f, ui.p.err)
        private val sendButton = ui.button("", "primary") { send() }
        private var drawn = emptyList<Photos.Shot>()

        init {
            val kinds = ui.horizontal()
            for (chip in chips.values) kinds.addView(chip, ui.lp(Ui.WRAP, Ui.WRAP).apply { rightMargin = ui.dp(6) })
            card.addView(kinds)
            card.addView(area, ui.gap(10))
            val photos = ui.horizontal()
            photos.addView(pick, ui.lp(Ui.WRAP, ui.dp(40)))
            photos.addView(ui.text(tr("3장까지", "Up to 3"), 12f, ui.p.muted), ui.lp(0, Ui.WRAP, 1f).apply { leftMargin = ui.dp(10) })
            card.addView(photos, ui.gap(8))
            card.addView(shots)
            card.addView(problem, ui.gap(8))
            card.addView(ui.hint(tr("함께 보냄: ", "Sent along: ") + about(this@FeedbackActivity)))
            card.addView(ui.hint(tr("욕설·광고·장난은 기각하고 이용을 막을 수 있습니다.", "Abuse, ads and pranks are declined, and access may be blocked.")))
            card.addView(sendButton, ui.gap(10).apply { height = ui.dp(44) })
        }

        fun draw() {
            val busy = desk.sending
            for ((kind, chip) in chips) {
                val on = kind == draft.kind
                chip.isSelected = on
                chip.isEnabled = !busy
                chip.background = ui.rounded(if (on) ui.p.accent else ui.p.input, 14)
                chip.setTextColor(if (on) ui.p.onAccent else ui.p.text)
            }
            sync(area, draft.text)
            area.isEnabled = !busy
            pick.isEnabled = !busy && draft.reading == 0
            if (drawn != draft.shots) {
                drawn = draft.shots.toList()
                shots.removeAllViews()
                for (shot in drawn) shots.addView(thumb(shot), ui.lp(ui.dp(64), ui.dp(64)).apply { topMargin = ui.dp(8); rightMargin = ui.dp(8) })
            }
            problem.setTextIfChanged(if (draft.reading > 0) tr("사진을 읽는 중…", "Reading the photo…") else draft.problem)
            problem.setTextColor(if (draft.reading > 0) ui.p.muted else ui.p.err)
            problem.show(problem.text.isNotEmpty())
            sendButton.isEnabled = !busy && draft.reading == 0
            sendButton.setTextIfChanged(if (busy) tr("보내는 중…", "Sending…") else tr("보내기", "Send"))
        }

        private fun thumb(shot: Photos.Shot) = ImageView(this@FeedbackActivity).apply {
            setImageBitmap(shot.small)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = ui.rounded(ui.p.input, 10)
            clipToOutline = true
            contentDescription = tr("붙인 사진 (누르면 빼기)", "Attached photo (tap to remove)")
            setOnClickListener {
                if (!desk.sending) ask(tr("이 사진을 뺄까요?", "Remove this photo?"), tr("빼기", "Remove")) {
                    draft.shots -= shot
                    draft.problem = ""
                    draw()
                }
            }
        }

        private fun send() {
            val text = draft.text.trim()
            draft.problem = when {
                draft.kind.isEmpty() -> tr("위에서 종류를 골라 주세요", "Choose a type above")
                text.isEmpty() -> tr("내용을 적어 주세요", "Please write something")
                else -> ""
            }
            if (draft.problem.isNotEmpty()) return draw()
            hideKeyboard()
            val pics = draft.shots.map { it.jpeg }
            desk.send(draft.kind, text, about(this@FeedbackActivity), pics) { problem ->
                if (problem == null) draft.sent() else draft.problem = problem
                // 사진은 이제부터 올린다 — 다 갔다고 하면 앱을 꺼 버린다
                if (problem == null) toast(if (pics.isEmpty()) tr("보냈습니다", "Sent") else tr("글을 보냈습니다. 사진은 올리는 중입니다", "Message sent. Your photos are still uploading"))
            }
        }
    }

    /** 보낸 것 하나: 접으면 종류·상태·시각과 첫 글 한 줄, 펼치면 주고받은 글과 덧붙이는 칸 */
    private inner class Row(private val desk: FeedbackDesk, private val draft: Draft, private var item: FeedbackItem) {
        private val id = item.id
        val root = ui.card()
        var open = false
            private set
        private val info = ui.text("")
        private val fresh = ui.text(tr("새 답", "New reply"), 13f, ui.p.accent, bold = true)
        private val arrow = ui.text("", 12f, ui.p.muted)
        private val line = ui.text(item.messages[0].text, 13f, ui.p.muted).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        private val up = ui.vertical()
        private val upText = ui.text("", 13f)
        private val upButton = ui.button("") { desk.uploadOf(id)?.let { if (it.over) desk.forgetPics(id) else desk.sendPicsAgain(id) } }
        private val body = ui.vertical()
        private val talk = ui.vertical()
        private val pics = ui.hint("")
        private val area = longInput(tr("덧붙일 말", "Add a message"), 2) { if (it.isEmpty()) draft.adds -= id else draft.adds[id] = it }
        private val addButton = ui.button(tr("덧붙이기", "Add")) { add() }
        private val deleteButton = ui.button(tr("지우기", "Delete"), "danger") {
            ask(tr("이 건의·문의를 지울까요? 주고받은 글과 사진이 모두 지워집니다.", "Delete this? The whole conversation and its photos will be deleted."), tr("지우기", "Delete")) {
                desk.delete(id) { problem -> problem?.let(::toast) }
            }
        }

        init {
            val head = ui.vertical()
            val first = ui.horizontal()
            first.addView(info, ui.lp(0, Ui.WRAP, 1f))
            first.addView(fresh, ui.lp(Ui.WRAP, Ui.WRAP).apply { leftMargin = ui.dp(8) })
            first.addView(arrow, ui.lp(Ui.WRAP, Ui.WRAP).apply { leftMargin = ui.dp(8) })
            head.addView(first)
            head.addView(line, ui.gap(4))
            head.setOnClickListener {
                open = !open
                render()
                if (open) root.post { root.requestRectangleOnScreen(Rect(0, 0, root.width, root.height)) }
            }
            root.addView(head)
            up.addView(upText)
            up.addView(upButton, ui.gap(4).apply { height = ui.dp(40) })
            root.addView(up, ui.gap(6))
            body.addView(talk)
            body.addView(pics)
            body.addView(area, ui.gap(10))
            val tools = ui.horizontal()
            tools.addView(deleteButton, ui.lp(Ui.WRAP, ui.dp(40)))
            tools.addView(View(this@FeedbackActivity), ui.lp(0, 1, 1f))
            tools.addView(addButton, ui.lp(Ui.WRAP, ui.dp(40)))
            body.addView(tools, ui.gap(8))
            root.addView(body, ui.gap(10))
        }

        fun draw(now: FeedbackItem) {
            item = now
            val color = when (now.status) {
                "working" -> ui.p.warn
                "done" -> ui.p.ok
                "rejected" -> ui.p.err
                else -> ui.p.info
            }
            info.setTextIfChanged(SpannableStringBuilder().piece(FeedbackItem.kindName(now.kind), StyleSpan(Typeface.BOLD)).append(" · ").piece(FeedbackItem.statusName(now.status), ForegroundColorSpan(color))
                .piece(" · " + time(now.createdAt), ForegroundColorSpan(ui.p.muted)))
            fresh.show(now.unread && !open)
            arrow.setTextIfChanged(if (open) "▲" else "▼")
            line.show(!open)
            val upload = desk.uploadOf(id)
            up.show(upload != null)
            if (upload != null) {
                upText.setTextIfChanged(upload.why?.let { tr("사진 ${upload.left}장을 붙이지 못했습니다: $it", "${upload.left} photo(s) not attached: $it") } ?: tr("사진 ${upload.left}장을 올리는 중…", "Uploading ${upload.left} photo(s)…"))
                upText.setTextColor(if (upload.why == null) ui.p.muted else ui.p.err)
                upButton.show(upload.why != null)
                upButton.setTextIfChanged(if (upload.over) tr("확인", "OK") else tr("다시 보내기", "Send again"))
            }
            body.show(open)
            if (!open) return
            // 글은 늘기만 한다
            for (m in now.messages.drop(talk.childCount)) talk.addView(message(m), ui.gap(if (talk.childCount == 0) 0 else 10))
            pics.setTextIfChanged(tr("사진 ${now.pics}장", "${now.pics} photo(s)"))
            pics.show(now.pics > 0)
            val text = draft.adds[id].orEmpty()
            sync(area, text)
            // 쓰는 사이에 끝났으면 쓰던 글은 보이게 둔다 (누르면 서버가 까닭을 말한다)
            val more = !CloudHub.suspended && (now.open || text.isNotEmpty())
            area.show(more)
            addButton.show(more)
            area.isEnabled = !desk.adding(id)
            addButton.isEnabled = !desk.adding(id)
            deleteButton.show(!CloudHub.suspended && now.canDelete)
        }

        private fun message(m: FeedbackItem.Message) = ui.vertical().apply {
            val who = if (m.staff) tr("운영자", "Staff") else tr("나", "Me")
            addView(ui.text(SpannableStringBuilder().piece(who, StyleSpan(Typeface.BOLD), ForegroundColorSpan(if (m.staff) ui.p.accent else ui.p.text)).piece("  " + time(m.at), ForegroundColorSpan(ui.p.muted)), 12f))
            addView(ui.text(m.text))
        }

        private fun add() {
            val text = area.text.toString().trim()
            if (text.isEmpty()) return
            hideKeyboard()
            desk.add(id, text) { problem ->
                if (problem != null) return@add toast(problem)
                draft.adds -= id
                draft.save()
            }
        }
    }

    // ------------------------------------------------------------ 사진 고르기

    /** 고르는 화면이 떠 있다. 빨리 두 번 누르면 둘이 겹쳐 뜬다 */
    private var picking = false

    private fun pickPhotos() {
        if (picking) return
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQ_PHOTOS)
            picking = true
        } catch (_: Throwable) {
            toast(tr("사진을 고르는 화면을 열 수 없습니다", "Couldn't open the photo picker"))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PHOTOS) return
        picking = false
        if (resultCode != RESULT_OK || data == null) return
        val picked = data.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        CloudHub.feedback?.let { draftOf(it).take(applicationContext, picked) }
    }

    // ------------------------------------------------------------ 도우미

    /** 여러 줄을 쓰는 칸. [write] = 글이 바뀔 때마다 */
    private fun longInput(hint: String, lines: Int, write: (String) -> Unit): EditText = ui.input(hint, singleLine = false).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        minLines = lines
        gravity = Gravity.TOP or Gravity.START
        filters = arrayOf(InputFilter.LengthFilter(FeedbackItem.TEXT_MAX))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = write(s.toString())
        })
    }

    /** 같으면 건드리지 않는다 (커서와 쓰던 한글이 사라진다) */
    private fun sync(area: EditText, text: String) {
        if (area.text.toString() != text) area.setText(text)
    }

    private fun View.show(on: Boolean) {
        visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun SpannableStringBuilder.piece(s: String, vararg looks: Any): SpannableStringBuilder = apply {
        val from = length
        append(s)
        for (look in looks) setSpan(look, from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun ask(message: String, yes: String, action: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message).setPositiveButton(yes) { _, _ -> action() }.setNegativeButton(tr("취소", "Cancel"), null).show()
    }

    private fun hideKeyboard() {
        val focused = currentFocus ?: return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(focused.windowToken, 0)
        focused.clearFocus()
    }

    private fun time(at: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val year = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
        val form = when {
            year && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR) -> tr("'오늘' HH:mm", "'today' HH:mm")
            year -> tr("M월 d일 HH:mm", "MMM d HH:mm")
            else -> tr("yyyy년 M월 d일 HH:mm", "MMM d, yyyy HH:mm")
        }
        return SimpleDateFormat(form, Locale.ENGLISH).format(Date(at))
    }

    /** 쓰던 것. 화면이 아니라 연결([desk])마다 하나라서, 화면이 다시 만들어져도 남고 다른 회원으로 연결하면 새것이다. 글은 앱이 꺼져도 남는다 ([save]) */
    private class Draft(val desk: FeedbackDesk) {
        var kind = ""
        var text = ""
        /** 보낸 것에 덧붙이던 글 (건의 id → 글) */
        val adds = HashMap<String, String>()
        val shots = ArrayList<Photos.Shot>()
        /** 줄이는 중인 사진 수 */
        var reading = 0
        /** 안 된 까닭 한 줄 */
        var problem = ""

        init {
            val o = runCatching { JsonParser.parseString(CloudHub.feedbackDraft.orEmpty()) as? JsonObject }.getOrNull()
            kind = o?.str("kind")?.takeIf { it in FeedbackItem.KINDS }.orEmpty()
            text = o?.str("text").orEmpty()
            o?.obj("adds")?.let { a -> for (id in a.keySet()) a.str(id)?.let { adds[id] = it } }
        }

        fun save() {
            if (CloudHub.feedback !== desk) return
            CloudHub.feedbackDraft = if (kind.isEmpty() && text.isEmpty() && adds.isEmpty()) null else JsonObject().apply {
                addProperty("kind", kind)
                addProperty("text", text)
                add("adds", JsonObject().apply { for ((id, s) in adds) addProperty(id, s) })
            }.toString()
        }

        /** 새로 쓴 것을 보냈다 */
        fun sent() {
            kind = ""
            text = ""
            shots.clear()
            problem = ""
            save()
        }

        /** 고른 사진을 뒤에서 하나씩 줄여 붙인다 */
        fun take(app: Context, picked: List<Uri>) {
            val some = picked.take(FeedbackItem.room(shots.size + reading))
            problem = if (some.size < picked.size) tr("사진은 3장까지 붙일 수 있습니다", "You can add up to 3 photos") else ""
            reading += some.size
            val main = Handler(Looper.getMainLooper())
            Thread({
                val bad = ArrayList<Int>()
                for ((i, uri) in some.withIndex()) {
                    val shot = Photos.shrink(app, uri)
                    if (shot == null) bad += i + 1
                    val which = bad.joinToString(", ")
                    main.post {
                        reading--
                        if (shot != null) shots += shot
                        else problem = if (some.size == 1) tr("읽을 수 없는 사진입니다. 화면을 캡처해 붙여 주세요", "Can't read that photo. Please attach a screenshot of it")
                        else tr("${some.size}장 가운데 ${which}번째는 읽을 수 없는 사진입니다. 화면을 캡처해 붙여 주세요", "Can't read photo $which of ${some.size}. Please attach a screenshot of it")
                        CloudHub.onFeedback?.invoke()
                    }
                }
            }, "jamsuham-photo").apply { isDaemon = true }.start()
        }
    }

    companion object {
        private const val REQ_PHOTOS = 7302

        private var draft: Draft? = null

        private fun draftOf(desk: FeedbackDesk): Draft = draft?.takeIf { it.desk === desk } ?: Draft(desk).also { draft = it }

        /** 함께 보내는 것: 앱과 폰의 버전 */
        fun about(context: Context): String = tr("앱 ", "App ") + Updater.versionLabel(context).removePrefix("v") +
            tr(" (빌드 #", " (build #") + Updater.currentBuild(context) + (if (Flavor.PLAY) ", Play" else ", GitHub") + ") · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
    }
}
