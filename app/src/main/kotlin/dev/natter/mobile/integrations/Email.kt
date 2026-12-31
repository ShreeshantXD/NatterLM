package dev.natter.mobile.integrations

import com.sun.mail.imap.IMAPFolder
import dev.natter.mobile.SecureTokenStore
import dev.natter.mobile.tools.Tool
import dev.natter.mobile.tools.ToolApprovalRequest
import dev.natter.mobile.tools.ToolContext
import dev.natter.mobile.tools.ToolPermission
import java.io.File
import java.io.IOException
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Part
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimeUtility
import javax.mail.search.AndTerm
import javax.mail.search.BodyTerm
import javax.mail.search.ComparisonTerm
import javax.mail.search.FlagTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.OrTerm
import javax.mail.search.ReceivedDateTerm
import javax.mail.search.SearchTerm
import javax.mail.search.SubjectTerm
import org.json.JSONObject
import org.jsoup.Jsoup

/** One mailbox, reached with the mail servers every provider has (IMAP and SMTP). */
internal data class MailAccount(val address: String, val password: String, val incoming: String, val outgoing: String)

internal object MailAccounts {
    private const val KEY = "email_account"

    fun load(store: SecureTokenStore): MailAccount? = runCatching {
        val saved = JSONObject(store.getToken(KEY))
        MailAccount(saved.getString("address"), saved.getString("password"), saved.getString("incoming"), saved.getString("outgoing"))
    }.getOrNull()

    fun save(store: SecureTokenStore, account: MailAccount?) = store.saveToken(
        KEY, account?.let { JSONObject().put("address", it.address).put("password", it.password).put("incoming", it.incoming).put("outgoing", it.outgoing).toString() }.orEmpty(),
    )

    /** The incoming and outgoing server for an address. Null when that provider does not let apps sign in this way. */
    fun servers(address: String): Pair<String, String>? = when (val domain = address.substringAfterLast('@').lowercase(Locale.ROOT)) {
        "gmail.com", "googlemail.com" -> "imap.gmail.com" to "smtp.gmail.com"
        "icloud.com", "me.com", "mac.com" -> "imap.mail.me.com" to "smtp.mail.me.com"
        "yahoo.com", "yahoo.in", "yahoo.co.in", "yahoo.co.uk", "ymail.com" -> "imap.mail.yahoo.com" to "smtp.mail.yahoo.com"
        // Microsoft only takes its own sign-in page.
        "outlook.com", "hotmail.com", "live.com", "msn.com", "outlook.in" -> null
        else -> "imap.$domain" to "smtp.$domain"
    }
}

internal class MailFailure(message: String) : IOException(message)

private val mailAddress = Regex("""[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+""")

internal fun mailAddresses(text: String): List<String> = text.split(',', ';').map { it.trim().let { one -> Regex("<([^<>]+)>$").find(one)?.groupValues?.get(1) ?: one } }.filter(String::isNotEmpty)
    .onEach { if (!mailAddress.matches(it)) throw MailFailure("\"${it.take(80)}\" is not an email address.") }.distinct()

/** The readable text of a message and the names of its attachments. */
internal fun mailText(part: Part): Pair<String, List<String>> {
    val plain = StringBuilder()
    val web = StringBuilder()
    val files = mutableListOf<String>()
    fun words(of: Part): String {
        val charset = runCatching { charset(MimeUtility.javaCharset(javax.mail.internet.ContentType(of.contentType).getParameter("charset"))) }.getOrDefault(Charsets.UTF_8)
        return of.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (out.size() < 1_000_000) { val count = input.read(buffer); if (count < 0) break; out.write(buffer, 0, count) }
            out.toByteArray().toString(charset)
        }
    }
    fun visit(of: Part, depth: Int) {
        val file = of.fileName
        when {
            file != null || Part.ATTACHMENT.equals(of.disposition, true) -> files += runCatching { MimeUtility.decodeText(file ?: "file") }.getOrDefault(file ?: "file")
            // Read straight from the source, so no lookup of content handlers is needed.
            of.isMimeType("multipart/*") && depth < 10 -> MimeMultipart(of.dataHandler.dataSource).let { parts -> for (index in 0 until parts.count) visit(parts.getBodyPart(index), depth + 1) }
            of.isMimeType("text/plain") -> plain.appendLine(words(of))
            of.isMimeType("text/html") -> web.appendLine(words(of))
        }
    }
    visit(part, 0)
    val text = plain.toString().ifBlank { Jsoup.parse(web.toString()).apply { select("style,script").remove(); select("br,p,div,tr,li").before("\n") }.wholeText() }
    return text.lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim() to files
}

internal class Mailbox(private val account: MailAccount) {
    // Apple's outgoing server only answers here, and upgrades to an encrypted connection.
    private val upgrades = account.outgoing.endsWith("mail.me.com")
    private val sending = if (upgrades) "smtp" else "smtps"
    private val session: Session = Session.getInstance(Properties().apply {
        for (kind in listOf("imaps", sending)) {
            put("mail.$kind.connectiontimeout", "15000"); put("mail.$kind.timeout", "30000"); put("mail.$kind.writetimeout", "30000")
            // The library does not check whose certificate it is unless told to.
            put("mail.$kind.ssl.checkserveridentity", "true")
        }
        put("mail.imaps.peek", "true")
        put("mail.imaps.partialfetch", "true")
        put("mail.$sending.auth", "true")
        if (upgrades) { put("mail.smtp.starttls.enable", "true"); put("mail.smtp.starttls.required", "true") }
    })

    private fun <T> attempt(work: () -> T): T = try {
        work()
    } catch (failure: MailFailure) {
        throw failure
    } catch (_: AuthenticationFailedException) {
        throw MailFailure("The mail server did not accept the address or app password. (Code: MAIL-LOGIN)")
    } catch (failure: MessagingException) {
        throw MailFailure("The mail server could not be reached or refused this. (Code: MAIL-SERVER) ${failure.message.orEmpty().lineSequence().first().take(160)}".trim())
    }

    fun <T> inbox(work: (IMAPFolder) -> T): T = attempt {
        val store = session.getStore("imaps")
        try {
            store.connect(account.incoming, 993, account.address, account.password)
            // Read-only: looking at a message never marks it as read.
            val folder = store.getFolder("INBOX").apply { open(Folder.READ_ONLY) } as IMAPFolder
            work(folder)
        } finally {
            runCatching { store.close() }
        }
    }

    fun send(to: List<String>, copy: List<String>, subject: String, body: String, file: Pair<String, File>?, answers: Long?): Unit = attempt {
        val original = answers?.let { id -> inbox { folder -> (folder.getMessageByUID(id) ?: throw MailFailure("There is no email with id $id.")).let { it.getHeader("Message-ID")?.firstOrNull() to it.getHeader("References")?.firstOrNull() } } }
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(account.address))
            setRecipients(Message.RecipientType.TO, to.map(::InternetAddress).toTypedArray())
            if (copy.isNotEmpty()) setRecipients(Message.RecipientType.CC, copy.map(::InternetAddress).toTypedArray())
            setSubject(subject, "UTF-8")
            sentDate = Date()
            original?.first?.let { id -> setHeader("In-Reply-To", id); setHeader("References", listOfNotNull(original.second, id).joinToString(" ")) }
            if (file == null) setText(body, "UTF-8") else setContent(MimeMultipart().apply {
                addBodyPart(MimeBodyPart().apply { setText(body, "UTF-8") })
                addBodyPart(MimeBodyPart().apply { attachFile(file.second); fileName = MimeUtility.encodeText(file.first, "UTF-8", null) })
            })
            saveChanges()
        }
        val transport = session.getTransport(sending)
        try {
            transport.connect(account.outgoing, if (upgrades) 587 else 465, account.address, account.password)
            transport.sendMessage(message, message.allRecipients)
        } finally {
            runCatching { transport.close() }
        }
    }

    /** Signs in to both servers, so a wrong password shows up while setting up and not while sending. */
    fun check(): Unit = attempt {
        inbox { }
        val transport = session.getTransport(sending)
        try { transport.connect(account.outgoing, if (upgrades) 587 else 465, account.address, account.password) } finally { runCatching { transport.close() } }
    }
}

private fun Message.sender() = (from?.firstOrNull() as? InternetAddress)?.let { listOfNotNull(it.personal, "<${it.address}>").joinToString(" ") } ?: "unknown sender"
private fun day(date: Date?) = date?.let { java.text.SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.US).format(it) } ?: "no date"

internal class EmailSearchTool(private val account: MailAccount) : Tool {
    override val name = "email_search"
    override val description = "Find emails in the user's inbox, newest first. Returns ids for email_read."
    override val permission = ToolPermission.ALLOW
    override val privateContent = true
    override val outsideContent = true
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"query":{"type":"string","description":"Words in the sender, subject or text. Left out: the newest emails"},
        "unread":{"type":"boolean","description":"Only unread emails"},"days":{"type":"integer","description":"How many days back, 30 if left out"}}}""",
    )

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String = Mailbox(account).inbox { folder ->
        val days = arguments.optInt("days", 30).coerceIn(1, 3_650)
        val query = arguments.optString("query").trim()
        val terms = listOfNotNull(
            ReceivedDateTerm(ComparisonTerm.GE, Date(System.currentTimeMillis() - days * 86_400_000L)),
            FlagTerm(Flags(Flags.Flag.SEEN), false).takeIf { arguments.optBoolean("unread") },
            OrTerm(arrayOf<SearchTerm>(SubjectTerm(query), FromStringTerm(query), BodyTerm(query))).takeIf { query.isNotEmpty() },
        )
        val found = folder.search(AndTerm(terms.toTypedArray())).sortedByDescending { it.messageNumber }
        val shown = found.take(15).toTypedArray()
        folder.fetch(shown, FetchProfile().apply { add(FetchProfile.Item.ENVELOPE); add(FetchProfile.Item.FLAGS); add(UIDFolder.FetchProfileItem.UID) })
        if (shown.isEmpty()) "No emails found in the last $days days."
        else shown.joinToString("\n") { "[id ${folder.getUID(it)}] ${day(it.receivedDate)} · ${it.sender()} · ${it.subject.orEmpty().ifBlank { "(no subject)" }}${if (it.isSet(Flags.Flag.SEEN)) "" else " · unread"}" } +
            if (found.size > shown.size) "\n${found.size - shown.size} more. Use a narrower query to see others." else ""
    }
}

internal class EmailReadTool(private val account: MailAccount) : Tool {
    override val name = "email_read"
    override val description = "Read one email by its id from email_search. It stays unread."
    override val permission = ToolPermission.ALLOW
    override val privateContent = true
    override val outsideContent = true
    override val inputSchema = JSONObject("""{"type":"object","properties":{"id":{"type":"integer"}},"required":["id"]}""")

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String = Mailbox(account).inbox { folder ->
        val message = folder.getMessageByUID(arguments.getLong("id")) ?: throw MailFailure("There is no email with that id. Find it with email_search.")
        val (text, files) = mailText(message)
        "From: ${message.sender()}\nTo: ${message.getRecipients(Message.RecipientType.TO).orEmpty().joinToString()}\nDate: ${day(message.receivedDate)}\nSubject: ${message.subject.orEmpty()}\n" +
            (if (files.isEmpty()) "" else "Attachments: ${files.joinToString()}\n") + "\n" + text.ifEmpty { "(no text)" }.take(40_000)
    }
}

internal class EmailSendTool(private val account: MailAccount, private val files: DocumentFiles) : Tool {
    override val name = "email_send"
    override val description = "Send an email from the user's address. The user sees it and confirms first. Write it completely, without placeholders."
    override val permission = ToolPermission.ASK
    override val inputSchema = JSONObject(
        """{"type":"object","properties":{"to":{"type":"string","description":"One or more addresses, separated by commas"},"cc":{"type":"string"},
        "subject":{"type":"string"},"body":{"type":"string"},
        "reply_to_id":{"type":"integer","description":"Id of the email this answers"},
        "attachment":{"type":"string","description":"Name of a file from this chat"}},"required":["to","subject","body"]}""",
    )

    private inner class Draft(arguments: JSONObject) {
        val to = mailAddresses(arguments.getString("to")).ifEmpty { throw MailFailure("Say who the email is for.") }
        val copy = mailAddresses(arguments.optString("cc"))
        val subject = arguments.getString("subject").replace(Regex("\\p{Cntrl}+"), " ").trim().take(400)
        val body = arguments.getString("body")
        val file = arguments.optString("attachment").takeIf(String::isNotBlank)?.let(files::find)?.let { files.displayName(it) to it }
    }

    override fun describeApproval(context: ToolContext, arguments: JSONObject): ToolApprovalRequest = Draft(arguments).run {
        ToolApprovalRequest(
            name, "Send this email?",
            listOfNotNull("To ${to.joinToString()}", "Cc ${copy.joinToString()}".takeIf { copy.isNotEmpty() }, "From ${account.address}", file?.let { "With ${it.first}" }).joinToString("\n"),
            "$subject\n\n$body",
        )
    }

    override suspend fun execute(context: ToolContext, arguments: JSONObject): String = Draft(arguments).run {
        Mailbox(account).send(to, copy, subject, body, file, arguments.optLong("reply_to_id", 0).takeIf { it > 0 })
        "Sent to ${(to + copy).joinToString()}."
    }
}
