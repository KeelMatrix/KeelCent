package io.github.keelmatrix.keelcent.portability

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import io.github.keelmatrix.keelcent.cloud.Fields
import io.github.keelmatrix.keelcent.cloud.fields
import io.github.keelmatrix.keelcent.cloud.records
import io.github.keelmatrix.keelcent.cloud.snapshot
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
        require(createdAt.toEpochMilli() in 0..253402300799999L)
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
        val time = Instant.parse(reader.text("createdAt"))
        reader.key("counts")
        reader.beginObject()
        val counts = sections.associateWith { Math.toIntExact(reader.number(it)) }
        reader.endObject()
        checkCounts(counts)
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
        for (table in tables) array(table) {
            val fields = reader.record()
            val id = fields.getValue("id") as String
            require(rows.put("${table}_$id", fields) == null)
        }
        val id = rows.values.first().getValue("id") as String
        val skeleton = rows.snapshot(id)
        rows.clear()
        val entries = ArrayList<EntryRow>()
        array("entries") { entries.add(reader.record().entry()) }
        val events = ArrayList<LedgerEvent>()
        array("events") { index ->
            reader.beginObject()
            val entry = reader.text("entryId")
            val actor = reader.text("actor")
            val label = reader.text("label")
            val at = reader.number("at")
            reader.key("before")
            val before = if (reader.peek() == JsonToken.NULL) {
                reader.nextNull()
                null
            } else reader.record().json()
            reader.key("after")
            val after = reader.record().json()
            reader.endObject()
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

    private fun JsonReader.record(): Fields {
        beginObject()
        val result = linkedMapOf<String, Any?>()
        while (hasNext()) {
            val key = nextName()
            require(key.length <= 32 && key !in result && result.size < 40)
            result[key] = when (peek()) {
                JsonToken.STRING -> nextString()
                JsonToken.NUMBER -> nextString().toLong()
                JsonToken.BOOLEAN -> nextBoolean()
                JsonToken.NULL -> { nextNull(); null }
                else -> throw IllegalArgumentException("Invalid field type")
            }
        }
        endObject()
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
