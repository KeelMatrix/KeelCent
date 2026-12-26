package io.github.keelmatrix.keelcent.portability

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.cloud.records
import io.github.keelmatrix.keelcent.cloud.snapshot
import io.github.keelmatrix.keelcent.data.MoneyUnit
import io.github.keelmatrix.keelcent.storage.*
import java.io.*
import java.nio.charset.CodingErrorAction
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CancellationException

internal data class Archive(
    val snapshot: Snapshot, val events: List<LedgerEvent>, val createdAt: Instant, val fingerprint: String
) {
    override fun toString() = "Archive(redacted)"
}

internal class UnsupportedBackupException : IllegalArgumentException("Unsupported backup version")
internal class BackupTooLargeException : IOException("Backup exceeds the device memory budget")

/**
 * Versioned, canonical JSON. Only a fixed financial schema crosses this boundary.
 * The largest sections (entries and journal) are handled one row at a time.
 */
internal object BackupJson {
    const val FORMAT = "keelcent.profile"
    const val VERSION = 1
    const val SCHEMA = 7
    private val tables = listOf("profiles", "members", "accounts", "categories", "budgets", "favorites",
        "plans", "schedules", "skips")
    private val sections = tables + listOf("entries", "events")
    private val actors = setOf("createdBy", "updatedBy", "ownerId", "identityId")
    private val references = actors + setOf("id", "profileId", "parentId", "accountId", "toAccountId",
        "payerId", "categoryId", "seriesId", "scheduleId")
    private val codes = setOf("currency", "kind", "icon", "tint", "frequency", "period", "weekdays", "monthDays", "zone")
    private val timestamps = Instant.parse("0001-01-01T00:00:00Z")..Instant.parse("9999-12-31T23:59:59.999999999Z")

    fun write(
        output: OutputStream, snapshot: Snapshot, events: List<LedgerEvent>,
        createdAt: Instant = Instant.now(), checkActive: () -> Unit = {}
    ) {
        encode(LimitedOutput(output), snapshot, events, createdAt, checkActive)
    }

    private fun encode(
        output: OutputStream, snapshot: Snapshot, events: List<LedgerEvent>,
        createdAt: Instant, checkActive: () -> Unit
    ): String {
        checkActive()
        require(createdAt in timestamps)
        val validator = BackupValidation(snapshot)
        val pid = snapshot.row.id
        val aliases = mutableMapOf<String, String>()
        fun alias(raw: String): String {
            require(raw.isNotBlank())
            return aliases.getOrPut(raw) { aliasId(pid, "actor", aliases.size) }
        }
        // Do not construct a second copy of a large transaction collection.
        val metadata = snapshot.withEntries(emptyList()).records().entries.groupBy { it.key.substringBefore('_') }
        val counts = tables.associateWith { metadata[it].orEmpty().size } +
            mapOf("entries" to snapshot.entries.size, "events" to events.count { it.generation != -2L })
        checkCounts(counts)
        val envelope = DigestOutputStream(output, sha())
        val payload = DigestOutputStream(envelope, sha()).apply { on(false) }
        val encoder = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
        val json = JsonWriter(OutputStreamWriter(payload, encoder).buffered())
        fun record(fields: Fields) {
            json.beginObject()
            fields.forEach { (key, value) ->
                json.name(key)
                when (value) {
                    null -> json.nullValue()
                    is String -> json.value(if (key in actors) alias(value) else value)
                    is Long -> json.value(value)
                    is Boolean -> json.value(value)
                    else -> throw IllegalArgumentException("Unexpected record field")
                }
            }
            json.endObject()
        }
        json.beginObject()
        json.name("format").value(FORMAT)
        json.name("version").value(VERSION.toLong())
        json.name("schema").value(SCHEMA.toLong())
        json.name("createdAt").value(createdAt.toString())
        json.name("counts").beginObject()
        counts.forEach { (table, count) -> json.name(table).value(count.toLong()) }
        json.endObject()
        json.flush()
        payload.on(true)
        json.name("records").beginObject()
        tables.forEach { table ->
            json.name(table).beginArray()
            metadata[table].orEmpty().forEachIndexed { index, row ->
                if (index % 128 == 0) checkActive()
                record(row.value)
            }
            json.endArray()
        }
        json.name("entries").beginArray()
        snapshot.entries.forEachIndexed { index, row ->
            if (index % 128 == 0) checkActive()
            record(row.fields())
        }
        json.endArray()
        json.name("events").beginArray()
        events.forEachIndexed { index, event ->
            if (index % 128 == 0) checkActive()
            if (event.generation == -2L) return@forEachIndexed
            val before = event.beforeJson?.fields()?.entry()
            val after = event.afterJson.fields().entry()
            validator.event(event, before, after)
            json.beginObject()
            json.name("entryId").value(event.entryId)
            json.name("actor").value(alias(event.actor))
            json.name("label").value(event.label)
            json.name("at").value(event.at)
            json.name("before")
            if (before == null) json.nullValue() else record(before.fields())
            json.name("after")
            record(after.fields())
            json.endObject()
        }
        json.endArray()
        json.endObject()
        json.flush()
        payload.on(false)
        val fingerprint = payload.messageDigest.digest().hex()
        json.name("fingerprint").value(fingerprint)
        json.flush()
        envelope.on(false)
        json.name("sha256").value(envelope.messageDigest.digest().hex())
        json.endObject()
        json.flush()
        checkActive()
        return fingerprint
    }

    fun read(input: InputStream, checkActive: () -> Unit = {}): Archive {
        try {
            return decode(input, checkActive)
        } catch (ex: UnsupportedBackupException) {
            throw ex
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: SecurityException) {
            throw ex
        } catch (_: EOFException) {
            throw IllegalArgumentException("Truncated backup")
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("Invalid UTF-8")
        } catch (_: android.util.MalformedJsonException) {
            throw IllegalArgumentException("Malformed backup")
        } catch (_: RuntimeException) {
            // Parsing exceptions can contain private input fragments.
            throw IllegalArgumentException("Invalid backup")
        }
    }

    private fun decode(input: InputStream, checkActive: () -> Unit): Archive {
        checkActive()
        val source = DigestInputStream(LimitedInput(input), sha())
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        val reader = JsonReader(InputStreamReader(source, utf8))
        reader.beginObject()
        require(reader.text("format") == FORMAT)
        if (reader.number("version") != VERSION.toLong() || reader.number("schema") != SCHEMA.toLong())
            throw UnsupportedBackupException()
        val time = Instant.parse(reader.text("createdAt").also { require(it.length <= 30) })
        require(time in timestamps)
        reader.key("counts")
        reader.beginObject()
        val counts = sections.associateWith { Math.toIntExact(reader.number(it)) }
        reader.endObject()
        checkCounts(counts)
        val memory = BackupReadBudget(counts)
        reader.key("records")
        reader.beginObject()
        fun array(name: String, row: (Int) -> Unit) {
            reader.key(name)
            reader.beginArray()
            repeat(counts.getValue(name)) { index ->
                if (index % 128 == 0) checkActive()
                row(index)
            }
            reader.endArray()
        }
        val rows = linkedMapOf<String, Fields>()
        var profile: String? = null
        for (table in tables) array(table) {
            val fields = reader.record(profile)
            val id = fields.getValue("id") as String
            if (table == "profiles") profile = id
            memory.financial(fields)
            require(rows.put("${table}_$id", fields) == null)
        }
        val id = requireNotNull(profile)
        val skeleton = rows.snapshot(id)
        rows.clear()
        val entries = ArrayList<EntryRow>()
        array("entries") {
            val fields = reader.record(id)
            memory.financial(fields)
            entries.add(fields.entry())
        }
        val events = ArrayList<LedgerEvent>()
        array("events") { index ->
            reader.beginObject()
            val entry = reader.text("entryId")
            require(backupId.matches(entry))
            val actor = reader.text("actor")
            require(backupId.matches(actor))
            val label = reader.text("label")
            require(label.length <= 512)
            val at = reader.number("at")
            fun state(): String {
                val fields = reader.record(id)
                require(fields["id"] == entry)
                return fields.json()
            }
            reader.key("before")
            val before = if (reader.peek() == JsonToken.NULL) {
                reader.nextNull()
                null
            } else state()
            reader.key("after")
            val after = state()
            reader.endObject()
            memory.history(label, before, after)
            events.add(LedgerEvent(aliasId(id, "history", index), id, entry, actor, label, at, before, after, -1))
        }
        reader.endObject()
        val fingerprint = reader.text("fingerprint")
        reader.text("sha256")
        reader.endObject()
        require(reader.peek() == JsonToken.END_DOCUMENT)
        val data = skeleton.withEntries(entries)
        // Compare the entire original byte stream to a canonical rendering with freshly computed
        // counts and both digests. No second full JSON document or seekable input is necessary.
        val sink = DigestOutputStream(Discard, sha())
        val calculated = encode(sink, data, events, time, checkActive)
        require(calculated == fingerprint && MessageDigest.isEqual(
            source.messageDigest.digest(), sink.messageDigest.digest()
        ))
        return Archive(data, events, time, calculated)
    }

    private fun JsonReader.record(profile: String?): Fields {
        beginObject()
        val result = linkedMapOf<String, Any?>()
        while (hasNext()) {
            val key = nextName()
            require(key.length <= 32 && key !in result && result.size < 40)
            result[key] = when (peek()) {
                JsonToken.STRING -> nextString().also { value ->
                    when {
                        key in references -> require(backupId.matches(value))
                        key == "name" || key == "nameRu" -> require(value.length <= 36)
                        key == "note" -> require(value.length <= 500)
                        key == "quotes" -> Unit // Varying number of exact conversion records.
                        else -> require(key in codes && value.length <= 256)
                    }
                }
                JsonToken.NUMBER -> nextString().toLong()
                JsonToken.BOOLEAN -> nextBoolean()
                JsonToken.NULL -> { nextNull(); null }
                else -> throw IllegalArgumentException("Invalid field type")
            }
        }
        endObject()
        require(result["id"] is String && result["profileId"] == profile)
        require(result["createdBy"] is String && result["updatedBy"] is String)
        require(result["createdAt"] is Long && result["updatedAt"] is Long && result["revision"] is Long)
        return result
    }

    private fun JsonReader.key(key: String) = require(nextName() == key)
    private fun JsonReader.text(key: String): String {
        this.key(key)
        require(peek() == JsonToken.STRING)
        return nextString()
    }

    private fun JsonReader.number(key: String): Long {
        this.key(key)
        require(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private fun checkCounts(counts: Map<String, Int>) {
        require(counts["profiles"] == 1 && counts.values.all { it >= 0 })
        require(counts.values.sumOf { it.toLong() } <= 500_000)
    }

    private fun Snapshot.withEntries(values: List<EntryRow>) =
        Snapshot(row, accounts, members, categories, values, budgets, favorites, plans, schedules, skips)

    private fun sha() = MessageDigest.getInstance("SHA-256")
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private fun aliasId(profile: String, kind: String, index: Int) =
        UUID.nameUUIDFromBytes("keelcent/$profile/$kind/$index".toByteArray(Charsets.UTF_8)).toString()

    private object Discard : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(bytes: ByteArray, off: Int, len: Int) = Unit
    }
}

/**
 * The wire size alone cannot bound Android heap use. A metadata map temporarily coexists with
 * typed rows and their canonical round trip. Entries coexist with domain objects and indexes.
 * Charge those structures before allocating arrays, then account for variable-length payloads.
 * Keep at least a quarter of the heap for the running application and temporary parser objects.
 */
internal class BackupReadBudget(counts: Map<String, Int>, heap: Long = Runtime.getRuntime().maxMemory()) {
    private var remaining = heap / 4 * 3

    init {
        for ((name, count) in counts) {
            val perRecord = when (name) {
                "entries" -> 1_536L
                "events" -> 512L
                else -> 8_192L
            }
            consume(count * perRecord)
        }
    }

    fun financial(fields: Fields) {
        val quotes = fields["quotes"] as? String ?: return
        val pairs = if (quotes.isEmpty()) 0 else 1 + quotes.count { it == ';' }
        // Each registered code supports up to five historical scales (0..4).
        require(pairs <= MoneyUnit.entries.size * 5)
        val note = fields["note"] as? String
        consume(2L * (quotes.length + note.orEmpty().length) + 256L * pairs)
    }

    fun history(label: String, before: String?, after: String) {
        consume(2L * (label.length + before.orEmpty().length + after.length))
    }

    private fun consume(bytes: Long) {
        if (bytes !in 0..remaining) throw BackupTooLargeException()
        remaining -= bytes
    }
}

/** Apply the same bounds at creation and validation so oversized output cannot look successful. */
private class Limits {
    private var total = 0L
    private var length = 0
    private var quoted = false
    private var escaped = false
    fun checkByte(b: Int) {
        require(++total <= 512L * 1024 * 1024)
        if (quoted) {
            require(++length <= 131072)
            if (!escaped && b == 34) {
                quoted = false
                length = 0
            }
            escaped = !escaped && b == 92
        } else {
            if (b == 34) quoted = true
            if (quoted || b == 44 || b == 58) length = 0 else require(++length <= 64)
        }
    }
}

private class LimitedOutput(output: OutputStream) : FilterOutputStream(output) {
    private val limits = Limits()
    override fun write(b: Int) {
        limits.checkByte(b)
        out.write(b)
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        for (i in off until off + len) limits.checkByte(b[i].toInt())
        out.write(b, off, len)
    }
}

/** Bound untrusted input before a JSON parser can allocate one enormous string. */
private class LimitedInput(input: InputStream) : FilterInputStream(input) {
    private val limits = Limits()
    override fun read() = super.read().also { if (it >= 0) limits.checkByte(it) }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        for (i in off until off + count) limits.checkByte(b[i].toInt())
        return count
    }
}
